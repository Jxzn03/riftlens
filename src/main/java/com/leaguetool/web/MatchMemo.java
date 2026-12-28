package com.leaguetool.web;

import com.leaguetool.cache.FileCache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Merkt sich je Match, was aus den gespeicherten Dateien gelesen wurde: Die Oberfläche fragt bei jedem Filter dieselben
 * Matches neu an. Ein Eintrag gilt, solange Änderungszeit und Größe aller Dateien gleich sind; eine fehlende Datei zählt
 * als eigener Stand. Nur im Speicher und nur für unveränderliche Ergebnisse.
 */
final class MatchMemo<T> {

    /** Dasselbe Match kann für einen anderen Champion oder andere Konten ein anderes Ergebnis haben. */
    private record Key(Path file, int champion, Set<String> puuids) {
    }

    /** {@code null}-Zeit = Datei fehlt. */
    private record Stamp(FileTime modified, long size) {
        private static final Stamp MISSING = new Stamp(null, 0);
    }

    private record Known<T>(List<Stamp> stamps, Optional<T> value) {
    }

    private final int limit;
    private final Map<Key, Known<T>> entries;

    /** @param limit höchste Zahl gemerkter Matches; die am längsten nicht gefragten fallen heraus */
    MatchMemo(int limit) {
        this.limit = limit;
        this.entries = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Known<T>> eldest) {
                return size() > MatchMemo.this.limit;
            }
        };
    }

    /**
     * @param cacheKeys alle Dateien, aus denen {@code read} liest; die erste ist die des Matches
     * @param read      liest neu; läuft außerhalb der Sperre, mehrere Matches also gleichzeitig. {@code null} = Match gerade
     *                  nicht lesbar (z. B. Datei gesperrt): leer, aber nicht gemerkt, die nächste Anfrage versucht es wieder
     */
    Optional<T> get(FileCache cache, List<String> cacheKeys, int champion, Set<String> puuids, Supplier<Optional<T>> read) {
        List<Path> files = cacheKeys.stream().map(k -> cache.pathFor(FileCache.GLOBAL, k)).toList();
        // Vor dem Lesen: Ändert sich eine Datei währenddessen, passt der Stand beim nächsten Mal nicht mehr.
        List<Stamp> stamps = new ArrayList<>();
        for (Path file : files) {
            stamps.add(stamp(file));
        }
        Key key = new Key(files.get(0), champion, puuids);
        synchronized (entries) {
            Known<T> known = entries.get(key);
            if (known != null && known.stamps().equals(stamps)) {
                return known.value();
            }
        }
        Optional<T> value = read.get();
        if (value == null) {
            return Optional.empty();
        }
        if (stamps.get(0) != Stamp.MISSING) {
            synchronized (entries) {
                entries.put(key, new Known<>(stamps, value));
            }
        }
        return value;
    }

    int size() {
        synchronized (entries) {
            return entries.size();
        }
    }

    private static Stamp stamp(Path file) {
        try {
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
            return new Stamp(attributes.lastModifiedTime(), attributes.size());
        } catch (IOException e) {
            return Stamp.MISSING;
        }
    }
}
