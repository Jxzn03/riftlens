package com.leaguetool.summoner;

import com.leaguetool.cache.FileCache;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/** Dateien der {@link SummonerHistory}: Lesen, Speichern und die Sperre je Spieler. */
public final class HistoryStore {

    private static final System.Logger LOG = System.getLogger(HistoryStore.class.getName());
    /** Eine Sperre je PUUID: Abfragen desselben Spielers laufen nacheinander und laden Matches nur einmal. */
    private static final ConcurrentMap<String, ReentrantLock> LOCKS = new ConcurrentHashMap<>();
    /** So viele gelesene Historien (nach Dateistand) bleiben für lesende Aufrufer im Speicher. */
    private static final int READ_CACHE_SIZE = 4;
    private static final Map<String, Cached> READ_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
                    return size() > READ_CACHE_SIZE;
                }
            });

    /** Gelesene Historie samt Dateistand, mit dem sie gültig bleibt. */
    private record Cached(long modified, long size, SummonerHistory history) {
    }

    /** Arbeit an der Historie eines Spielers unter seiner Sperre. */
    @FunctionalInterface
    interface Locked<T> {
        T run() throws IOException;
    }

    private HistoryStore() {
    }

    /**
     * Abfragen desselben Spielers laufen nacheinander: Die zweite liest die fertige Datei der ersten, lädt keine Matches
     * doppelt und überschreibt deren Ergebnis nicht. Andere Spieler blockieren sich nicht.
     */
    static <T> T locked(String puuid, Locked<T> work) throws IOException {
        ReentrantLock lock = LOCKS.computeIfAbsent(puuid, k -> new ReentrantLock());
        try {
            lock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Abfrage unterbrochen");
        }
        try {
            return work.run();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Gespeicherte Historie des Spielers (ohne Abruf) oder eine leere, nur für lesende Aufrufer: Die Instanz wird nach
     * Dateistand (Änderungszeit und Größe) wiederverwendet und darf nicht verändert werden. Wer Matches nachlädt,
     * nimmt {@link #read}.
     */
    public static SummonerHistory shared(FileCache cache, String puuid) {
        Optional<Path> file = cache.file(FileCache.GLOBAL, SummonerHistory.cacheKey(puuid));
        if (file.isEmpty()) {
            return new SummonerHistory(puuid);
        }
        String key = file.get().toAbsolutePath().toString();
        try {
            long modified = Files.getLastModifiedTime(file.get()).toMillis();
            long size = Files.size(file.get());
            Cached cached = READ_CACHE.get(key);
            if (cached != null && cached.modified() == modified && cached.size() == size) {
                return cached.history();
            }
            SummonerHistory history = SummonerHistory.read(puuid, Files.readAllBytes(file.get()));
            READ_CACHE.put(key, new Cached(modified, size, history));
            return history;
        } catch (IOException e) {
            // Beschädigte Datei: neu aufbauen, die Matches werden erneut geladen.
            logUnreadable(e);
            READ_CACHE.remove(key);
            return new SummonerHistory(puuid);
        }
    }

    /** Frische, private Instanz aus der Datei (ohne Lese-Cache) oder eine leere; für Abfragen, die sie verändern. */
    static SummonerHistory read(FileCache cache, String puuid) {
        Optional<Path> file = cache.file(FileCache.GLOBAL, SummonerHistory.cacheKey(puuid));
        if (file.isPresent()) {
            try {
                return SummonerHistory.read(puuid, Files.readAllBytes(file.get()));
            } catch (IOException e) {
                // Beschädigte Datei: neu aufbauen, die Matches werden erneut geladen.
                logUnreadable(e);
            }
        }
        return new SummonerHistory(puuid);
    }

    /** Gerade aufgeräumt ist kein Fehler. */
    private static void logUnreadable(IOException e) {
        if (!(e instanceof NoSuchFileException)) {
            LOG.log(System.Logger.Level.WARNING, "Gespeicherte Match-Historie unlesbar, sie wird neu aufgebaut", e);
        }
    }

    /** Speichert, ohne bei einem Fehler abzubrechen (Zwischenstand und Abschluss); der Fehler wird protokolliert. */
    static void trySave(FileCache cache, SummonerHistory history) {
        try {
            save(cache, history);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Match-Historie konnte nicht gespeichert werden", e);
        }
    }

    /** Schreibt nur geänderte Historien; scheitert das, bleibt sie als geändert markiert. */
    static void save(FileCache cache, SummonerHistory history) throws IOException {
        byte[] gzip = history.changedGzip();
        if (gzip == null) {
            return;
        }
        try {
            cache.writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey(history.puuid()), gzip);
        } catch (IOException e) {
            history.markDirty();
            throw e;
        }
    }
}
