package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchParticipantsTest {

    @TempDir
    Path home;

    /** Rift-Match: Team 200 (rot) zuerst in der Liste, damit die Sortierung blau zuerst geprüft wird. */
    private static ObjectNode riftInfo() {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameMode", "CLASSIC")
                .put("gameDuration", 1800).put("gameEndTimestamp", 1_700_000_000_000L).put("gameCreation", 1_699_999_000_000L);
        ArrayNode teams = info.putArray("teams");
        for (int teamId : List.of(100, 200)) {
            ObjectNode team = teams.addObject().put("teamId", teamId).put("win", teamId == 100);
            team.putArray("bans").addObject().put("championId", teamId == 100 ? 1 : -1);
            team.putObject("objectives").putObject("dragon").put("kills", teamId == 100 ? 3 : 1);
        }
        ArrayNode participants = info.putArray("participants");
        for (int i = 0; i < 10; i++) {
            int teamId = i < 5 ? 200 : 100;
            ObjectNode p = participants.addObject().put("puuid", i == 9 ? "BOT" : "p" + i)
                    .put("riotIdGameName", "Spieler" + i).put("riotIdTagline", "EUW").put("teamId", teamId)
                    .put("championId", 100 + i).put("championName", "C" + i).put("champLevel", 15).put("win", teamId == 100)
                    .put("kills", i).put("deaths", 2).put("assists", 4).put("totalMinionsKilled", 150).put("neutralMinionsKilled", 10)
                    .put("goldEarned", 10_000).put("totalDamageDealtToChampions", 1000 * i).put("visionScore", 20)
                    .put("item0", 3031).put("item1", 0).put("item6", 3363).put("summoner1Id", 4).put("summoner2Id", 14);
            p.putObject("challenges").put("killParticipation", 0.5);
            ArrayNode styles = p.putObject("perks").putArray("styles");
            styles.addObject().put("style", 8000).putArray("selections").addObject().put("perk", 8005);
            styles.addObject().put("style", 8100);
        }
        return info;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> map, String key) {
        return (List<Map<String, Object>>) map.get(key);
    }

    @Test
    void matchIdsAreValidated() {
        assertTrue(MatchParticipants.isMatchId("EUW1_7012345678"));
        assertFalse(MatchParticipants.isMatchId("EUW1_"));
        assertFalse(MatchParticipants.isMatchId("../EUW1_1"));
        assertFalse(MatchParticipants.isMatchId(null));
    }

    @Test
    void storedFileKeepsAllPlayersAndIsReadBack() throws Exception {
        FileCache cache = new FileCache(home);
        MatchParticipants.store(cache, "EUW1_1", riftInfo());

        assertTrue(MatchParticipants.contains(cache, "EUW1_1"));
        JsonNode stored = MatchParticipants.read(cache, "EUW1_1").orElseThrow();
        assertEquals(10, stored.path("players").size());
        assertEquals("p3", MatchParticipants.puuid(stored, 3).orElseThrow());
        assertEquals(Optional.empty(), MatchParticipants.puuid(stored, 9), "KI-Spieler haben kein Profil");
        assertEquals(Optional.empty(), MatchParticipants.puuid(stored, 10));
        assertEquals(Optional.empty(), MatchParticipants.read(cache, "EUW1_2"));
    }

    @Test
    void viewSortsBlueFirstAndHidesPuuids() throws Exception {
        JsonNode stored = MatchParticipants.compact(riftInfo());

        Map<String, Object> view = MatchParticipants.view("EUW1_1", stored, Set.of("p6"), Set.of("p7"));

        List<Map<String, Object>> teams = list(view, "teams");
        assertEquals("blue", teams.get(0).get("side"));
        assertEquals(true, teams.get(0).get("win"));
        assertEquals(List.of(1), teams.get(0).get("bans"));
        assertEquals(List.of(), teams.get(1).get("bans"), "leere Bans (-1) fallen weg");
        assertEquals(Map.of("dragon", 3), teams.get(0).get("objectives"));
        assertEquals(5 + 6 + 7 + 8 + 9, teams.get(0).get("kills"));
        List<Map<String, Object>> blue = list(teams.get(0), "players");
        Map<String, Object> self = blue.get(1);
        assertEquals(6, self.get("slot"));
        assertEquals(true, self.get("self"));
        assertEquals(true, blue.get(2).get("own"));
        assertEquals(true, blue.get(4).get("bot"));
        assertEquals(160, self.get("cs"));
        assertEquals(List.of(3031, 3363), self.get("items"), "leere Slots fallen weg");
        assertEquals(List.of(8005, 8100), self.get("runes"));
        assertEquals(0.5, self.get("kp"));
        assertFalse(Json.MAPPER.writeValueAsString(view).contains("\"puuid\""), "PUUIDs bleiben im Backend");
        assertFalse(Json.MAPPER.writeValueAsString(view).contains("\"p6\""));
    }

    @Test
    void arenaGroupsDuosByPlacement() {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 1700).put("gameMode", "CHERRY").put("gameDuration", 1200)
                .put("gameEndTimestamp", 1L);
        ArrayNode participants = info.putArray("participants");
        int[][] duos = {{1, 3}, {1, 3}, {2, 1}, {2, 1}};
        for (int[] duo : duos) {
            participants.addObject().put("puuid", "p" + participants.size()).put("teamId", 100)
                    .put("playerSubteamId", duo[0]).put("placement", duo[1]).put("win", duo[1] <= 4);
        }

        Map<String, Object> view = MatchParticipants.view("EUW1_2", MatchParticipants.compact(info), Set.of(), Set.of());

        assertEquals(true, view.get("arena"));
        assertEquals("Arena", view.get("mode"));
        List<Map<String, Object>> teams = list(view, "teams");
        assertEquals(1, teams.get(0).get("placement"));
        assertEquals(2, list(teams.get(0), "players").get(0).get("slot"));
        assertNull(teams.get(0).get("side").equals("") ? null : teams.get(0).get("side"), "Arena hat keine Seiten");
    }
}
