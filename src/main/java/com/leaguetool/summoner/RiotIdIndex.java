package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Lokale Zuordnung Riot-ID → PUUID aus früheren Abfragen ({@code cache/_global/riot/ids.json}). Damit lässt sich ein
 * schon gespeicherter Summoner ohne account-v1-Aufruf aus dem Cache zeigen, wenn Riots Rate-Limit gerade bremst.
 * Höchstens {@value #MAX_ENTRIES} Einträge, die ältesten fallen zuerst heraus, angeheftete Favoriten nie ({@link #pin}).
 */
public final class RiotIdIndex {

    private static final System.Logger LOG = System.getLogger(RiotIdIndex.class.getName());

    static final String KEY = "riot/ids.json";
    static final int MAX_ENTRIES = 300;
    /** Markierung angehefteter Einträge (Summoner-Favoriten), die beim Kürzen bleiben. */
    private static final String PINNED = "f";
    private static final Object LOCK = new Object();

    private RiotIdIndex() {
    }

    static String key(String platform, String name, String tag) {
        return (platform + "|" + name.trim() + "#" + tag.trim()).toLowerCase(Locale.ROOT);
    }

    /** Bekannte PUUID zur Riot-ID (Groß-/Kleinschreibung egal) oder leer. */
    public static Optional<String> puuid(FileCache cache, String platform, String name, String tag) {
        synchronized (LOCK) {
            JsonNode entry = read(cache).path(key(platform, name, tag));
            String puuid = entry.path("p").asText("");
            return puuid.isEmpty() ? Optional.empty() : Optional.of(puuid);
        }
    }

    /** Merkt die Zuordnung; ein Fehler beim Speichern ist unkritisch (dann eben ohne Cache-Abkürzung). */
    public static void put(FileCache cache, String platform, String name, String tag, String puuid, long now) {
        if (name == null || name.isBlank() || tag == null || tag.isBlank() || puuid == null || puuid.isBlank()) {
            return;
        }
        synchronized (LOCK) {
            ObjectNode root = read(cache);
            String key = key(platform, name, tag);
            boolean pinned = root.path(key).path(PINNED).asBoolean(false);
            ObjectNode entry = root.putObject(key).put("p", puuid).put("t", now);
            if (pinned) {
                entry.put(PINNED, true);
            }
            if (root.size() > MAX_ENTRIES) {
                // Angeheftete Favoriten (höchstens SummonerFavorites.MAX) fallen nie heraus.
                List<Map.Entry<String, JsonNode>> entries = new ArrayList<>();
                root.fields().forEachRemaining(e -> {
                    if (!e.getValue().path(PINNED).asBoolean(false)) {
                        entries.add(e);
                    }
                });
                entries.sort(Comparator.comparingLong(e -> e.getValue().path("t").asLong()));
                int excess = root.size() - MAX_ENTRIES;
                for (int i = 0; i < Math.min(excess, entries.size()); i++) {
                    root.remove(entries.get(i).getKey());
                }
            }
            write(cache, root);
        }
    }

    /**
     * Heftet genau diese Favoriten an (alte Markierungen fallen weg) und liefert die PUUIDs der bekannten. Schreibt nur
     * bei einer Änderung.
     */
    static List<String> pin(FileCache cache, List<SummonerFavorites.Favorite> favorites) {
        synchronized (LOCK) {
            ObjectNode root = read(cache);
            Set<String> wanted = new HashSet<>();
            favorites.forEach(f -> wanted.add(key(f.platform(), f.name(), f.tag())));
            List<String> puuids = new ArrayList<>();
            boolean changed = false;
            for (Map.Entry<String, JsonNode> e : root.properties()) {
                if (!(e.getValue() instanceof ObjectNode entry)) {
                    continue;
                }
                boolean pin = wanted.contains(e.getKey());
                if (pin && !entry.path("p").asText("").isEmpty()) {
                    puuids.add(entry.path("p").asText());
                }
                if (pin != entry.path(PINNED).asBoolean(false)) {
                    changed = true;
                    if (pin) {
                        entry.put(PINNED, true);
                    } else {
                        entry.remove(PINNED);
                    }
                }
            }
            if (changed) {
                write(cache, root);
            }
            return puuids;
        }
    }

    private static void write(FileCache cache, ObjectNode root) {
        try {
            cache.writeText(FileCache.GLOBAL, KEY, Json.MAPPER.writeValueAsString(root));
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Riot-ID-Index nicht gespeichert", e); // nächste Abfrage schreibt erneut
        }
    }

    private static ObjectNode read(FileCache cache) {
        try {
            Optional<String> text = cache.readText(FileCache.GLOBAL, KEY);
            if (text.isPresent() && Json.MAPPER.readTree(text.get()) instanceof ObjectNode root) {
                return root;
            }
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Riot-ID-Index unlesbar, er beginnt neu", e);
        }
        return Json.MAPPER.createObjectNode();
    }
}
