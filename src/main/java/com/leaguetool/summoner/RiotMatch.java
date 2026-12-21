package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Regeln für Riots MatchDto, die Historie ({@link SummonerHistory}) und Teilnehmer ({@link MatchParticipants}) teilen,
 * dazu das Lesen der gzip-Dateien je Match.
 */
final class RiotMatch {

    /** Felder aus {@code info}, die beide speichern. */
    static final List<String> INFO_FIELDS = List.of("queueId", "gameMode", "gameDuration", "gameEndTimestamp",
            "gameCreation");
    /** Riot meldet KI-Gegner und -Mitspieler mit dieser PUUID. */
    private static final String BOT_PUUID = "BOT";

    private RiotMatch() {
    }

    /** Ein echter Spieler: PUUID vorhanden und kein Bot. */
    static boolean isPlayer(String puuid) {
        return puuid != null && !puuid.isBlank() && !BOT_PUUID.equals(puuid);
    }

    /** Seite wie bei op.gg: Team 100 blau, 200 rot, sonst (Arena) leer. */
    static String side(int teamId) {
        return teamId == 100 ? "blue" : teamId == 200 ? "red" : "";
    }

    /**
     * Gzip-JSON aus dem globalen Cache, dessen Version ({@code v}) zwischen {@code oldest} und {@code newest} liegt;
     * sonst leer (fehlt, beschädigt oder anderes Format).
     */
    static Optional<JsonNode> readVersioned(FileCache cache, String key, int oldest, int newest) {
        Optional<Path> file = cache.file(FileCache.GLOBAL, key);
        if (file.isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode root = Json.gunzip(Files.readAllBytes(file.get()));
            int version = root == null ? 0 : root.path("v").asInt();
            return version >= oldest && version <= newest ? Optional.of(root) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Übernimmt die vorhandenen Felder. */
    static void copy(JsonNode from, ObjectNode to, List<String> fields) {
        for (String field : fields) {
            if (from.has(field)) {
                to.set(field, from.get(field));
            }
        }
    }
}
