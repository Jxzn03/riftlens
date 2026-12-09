package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/** Regeln für Riots MatchDto, die Historie ({@link SummonerHistory}) und Teilnehmer ({@link MatchParticipants}) teilen. */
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

    /** Übernimmt die vorhandenen Felder. */
    static void copy(JsonNode from, ObjectNode to, List<String> fields) {
        for (String field : fields) {
            if (from.has(field)) {
                to.set(field, from.get(field));
            }
        }
    }
}
