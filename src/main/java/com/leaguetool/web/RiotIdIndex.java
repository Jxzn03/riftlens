package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Lokale Zuordnung Riot-ID → PUUID aus früheren Abfragen ({@code cache/_global/riot/ids.json}). Damit lässt sich ein
 * schon gespeicherter Summoner ohne account-v1-Aufruf aus dem Cache zeigen, wenn Riots Rate-Limit gerade bremst.
 * Höchstens {@value #MAX_ENTRIES} Einträge, die ältesten fallen zuerst heraus.
 */
final class RiotIdIndex {

    static final String KEY = "riot/ids.json";
    static final int MAX_ENTRIES = 300;
    private static final Object LOCK = new Object();

    private RiotIdIndex() {
    }

    private static String key(String platform, String name, String tag) {
        return (platform + "|" + name.trim() + "#" + tag.trim()).toLowerCase(Locale.ROOT);
    }

    /** Bekannte PUUID zur Riot-ID (Groß-/Kleinschreibung egal) oder leer. */
    static Optional<String> puuid(FileCache cache, String platform, String name, String tag) {
        synchronized (LOCK) {
            JsonNode entry = read(cache).path(key(platform, name, tag));
            String puuid = entry.path("p").asText("");
            return puuid.isEmpty() ? Optional.empty() : Optional.of(puuid);
        }
    }

    /** Merkt die Zuordnung; ein Fehler beim Speichern ist unkritisch (dann eben ohne Cache-Abkürzung). */
    static void put(FileCache cache, String platform, String name, String tag, String puuid, long now) {
        if (name == null || name.isBlank() || tag == null || tag.isBlank() || puuid == null || puuid.isBlank()) {
            return;
        }
        synchronized (LOCK) {
            ObjectNode root = read(cache);
            root.putObject(key(platform, name, tag)).put("p", puuid).put("t", now);
            if (root.size() > MAX_ENTRIES) {
                List<Map.Entry<String, JsonNode>> entries = new ArrayList<>();
                root.fields().forEachRemaining(entries::add);
                entries.sort(Comparator.comparingLong(e -> e.getValue().path("t").asLong()));
                for (int i = 0; i < entries.size() - MAX_ENTRIES; i++) {
                    root.remove(entries.get(i).getKey());
                }
            }
            try {
                cache.writeText(FileCache.GLOBAL, KEY, Json.MAPPER.writeValueAsString(root));
            } catch (IOException e) {
                // nächste Abfrage schreibt erneut
            }
        }
    }

    private static ObjectNode read(FileCache cache) {
        try {
            Optional<String> text = cache.readText(FileCache.GLOBAL, KEY);
            if (text.isPresent() && Json.MAPPER.readTree(text.get()) instanceof ObjectNode root) {
                return root;
            }
        } catch (IOException e) {
            // beschädigt: neu beginnen
        }
        return Json.MAPPER.createObjectNode();
    }
}
