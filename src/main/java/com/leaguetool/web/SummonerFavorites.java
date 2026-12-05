package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Summoner-Favoriten der Oberfläche (Feld {@value #FIELD} in {@code ui-state.json}, gepflegt von {@code summoner.js}).
 * Das Backend liest sie nur, um ihre Match-Historien vor dem Cache-Aufräumen zu schützen (Nutzerwunsch 05.12.2026),
 * wie bei eigenen Konten. Die PUUID kommt aus dem lokalen {@link RiotIdIndex}, nie aus einer Riot-Abfrage; dort sind
 * die Favoriten ebenfalls angeheftet, damit ihre Zuordnung nicht herausfällt.
 */
final class SummonerFavorites {

    static final String FIELD = "summonerFavorites";
    /** Wie {@code MAX_SUMMONER_FAVORITES} in {@code core.js}; mehr werden nicht geschützt. */
    static final int MAX = 30;

    /** Ein Favorit: Plattform wie {@code euw1}, Riot-ID als Name und Tag. */
    record Favorite(String platform, String name, String tag) {
    }

    private SummonerFavorites() {
    }

    /** Favoriten aus {@code ui-state.json}; fehlt die Datei oder ist sie beschädigt, keine. */
    static List<Favorite> read(Path uiStateFile) {
        List<Favorite> favorites = new ArrayList<>();
        try {
            if (!Files.isRegularFile(uiStateFile)) {
                return favorites;
            }
            for (JsonNode f : Json.MAPPER.readTree(uiStateFile.toFile()).path(FIELD)) {
                String platform = f.path("platform").asText("");
                String riotId = f.path("riotId").asText("");
                int hash = riotId.lastIndexOf('#');
                if (platform.isBlank() || hash <= 0 || hash == riotId.length() - 1) {
                    continue;
                }
                favorites.add(new Favorite(platform, riotId.substring(0, hash), riotId.substring(hash + 1)));
                if (favorites.size() >= MAX) {
                    break;
                }
            }
        } catch (IOException | RuntimeException e) {
            // beschädigter Zustand: dann eben ohne Schutz, die Oberfläche schreibt ihn neu
        }
        return favorites;
    }

    /**
     * Heftet die Favoriten im {@link RiotIdIndex} an und liefert die Cache-Schlüssel ihrer Historien. Favoriten ohne
     * bekannte PUUID (noch nie abgefragt) bleiben ungeschützt, bis sie einmal abgefragt wurden.
     */
    static Set<String> protectedHistoryKeys(FileCache cache, Path uiStateFile) {
        Set<String> keys = new HashSet<>();
        RiotIdIndex.pin(cache, read(uiStateFile)).forEach(puuid -> keys.add(SummonerHistory.cacheKey(puuid)));
        return keys;
    }
}
