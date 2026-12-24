package com.leaguetool.summoner;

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
 * Das Backend liest sie nur, um ihre Match-Historien vor dem Cache-Aufräumen zu schützen (Nutzerwunsch 05.12.2026) und
 * nach ihrer Abfrage Timelines nachzuladen (22.12.2026), beides wie bei eigenen Konten. Die PUUID kommt aus dem lokalen
 * {@link RiotIdIndex}, nie aus einer Riot-Abfrage; dort sind die Favoriten ebenfalls angeheftet, damit ihre Zuordnung
 * nicht herausfällt.
 */
public final class SummonerFavorites {

    private static final System.Logger LOG = System.getLogger(SummonerFavorites.class.getName());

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
                if (platform.isBlank()) {
                    continue;
                }
                RiotId riotId;
                try {
                    riotId = RiotId.parse(f.path("riotId").asText(""));
                } catch (RiotId.Invalid e) {
                    continue;
                }
                favorites.add(new Favorite(platform, riotId.name(), riotId.tag()));
                if (favorites.size() >= MAX) {
                    break;
                }
            }
        } catch (IOException | RuntimeException e) {
            // beschädigter Zustand: dann eben ohne Schutz, die Oberfläche schreibt ihn neu
            LOG.log(System.Logger.Level.WARNING, "ui-state.json unlesbar, Summoner-Favoriten sind nicht geschützt", e);
        }
        return favorites;
    }

    /** Ist dieses Profil ein Favorit? Groß- und Kleinschreibung zählen nicht. */
    public static boolean contains(Path uiStateFile, String platform, String name, String tag) {
        String wanted = RiotIdIndex.key(platform, name, tag);
        return read(uiStateFile).stream().anyMatch(f -> RiotIdIndex.key(f.platform(), f.name(), f.tag()).equals(wanted));
    }

    /**
     * Heftet die Favoriten im {@link RiotIdIndex} an und liefert die Cache-Schlüssel ihrer Historien. Favoriten ohne
     * bekannte PUUID (noch nie abgefragt) bleiben ungeschützt, bis sie einmal abgefragt wurden.
     */
    public static Set<String> protectedHistoryKeys(FileCache cache, Path uiStateFile) {
        Set<String> keys = new HashSet<>();
        RiotIdIndex.pin(cache, read(uiStateFile)).forEach(puuid -> keys.add(SummonerHistory.cacheKey(puuid)));
        return keys;
    }
}
