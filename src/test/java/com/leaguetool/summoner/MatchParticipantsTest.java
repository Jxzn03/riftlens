package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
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

        MatchParticipants.View view = MatchParticipants.view("EUW1_1", stored, Set.of("p6"), Set.of("p7"));

        List<MatchParticipants.Team> teams = view.teams();
        assertEquals("blue", teams.get(0).side());
        assertTrue(teams.get(0).win());
        assertEquals(List.of(1), teams.get(0).bans());
        assertEquals(List.of(), teams.get(1).bans(), "leere Bans (-1) fallen weg");
        assertEquals(Map.of("dragon", 3), teams.get(0).objectives());
        assertEquals(5 + 6 + 7 + 8 + 9, teams.get(0).kills());
        List<MatchParticipants.Player> blue = teams.get(0).players();
        MatchParticipants.Player self = blue.get(1);
        assertEquals(6, self.slot());
        assertTrue(self.self());
        assertTrue(blue.get(2).own());
        assertTrue(blue.get(4).bot());
        assertEquals(160, self.cs());
        assertEquals(List.of(3031, 3363), self.items(), "leere Slots fallen weg");
        assertEquals(List.of(8005, 8100), self.runes());
        assertEquals(0.5, self.kp());
        assertFalse(Json.MAPPER.writeValueAsString(view).contains("\"puuid\""), "PUUIDs bleiben im Backend");
        assertFalse(Json.MAPPER.writeValueAsString(view).contains("\"p6\""));
    }

    @Test
    void viewCarriesAdvancedValues() {
        ObjectNode info = riftInfo();
        ObjectNode p = (ObjectNode) info.path("participants").get(0);
        p.put("physicalDamageDealtToChampions", 100).put("magicDamageDealtToChampions", 200)
                .put("trueDamageDealtToChampions", 30).put("damageDealtToObjectives", 4000).put("damageDealtToTurrets", 2000)
                .put("turretTakedowns", 3).put("damageSelfMitigated", 5000).put("totalHealsOnTeammates", 600)
                .put("totalDamageShieldedOnTeammates", 700).put("timeCCingOthers", 25).put("totalTimeSpentDead", 90)
                .put("largestMultiKill", 2).put("firstBloodKill", true).put("gameEndedInEarlySurrender", true)
                .put("spell1Casts", 11).put("spell2Casts", 12).put("spell3Casts", 13).put("summoner1Casts", 2)
                .put("summoner2Casts", 0).put("onMyWayPings", 5).put("basicPings", 0).put("enemyMissingPings", 1);
        ((ObjectNode) p.path("challenges")).put("teamDamagePercentage", 0.31).put("laneMinionsFirst10Minutes", 61)
                .put("jungleCsBefore10Minutes", 4.6).put("maxCsAdvantageOnLaneOpponent", 23.0).put("turretPlatesTaken", 4)
                .put("soloKills", 1).put("visionScorePerMinute", 1.25);

        MatchParticipants.View view = MatchParticipants.view("EUW1_1", MatchParticipants.compact(info), Set.of(), Set.of());

        assertTrue(view.detailed());
        assertTrue(view.remake());
        MatchParticipants.Advanced adv = player(view, 0).adv();
        assertEquals(new MatchParticipants.Advanced(100, 200, 30, 0.31, 4000, 2000, 3, 5000, 600, 700, 25, 90, 66, 23.0,
                4, 1, 1.25, 2, true, Arrays.asList(11, 12, 13, null, 2, 0), Map.of("onMyWay", 5, "enemyMissing", 1),
                new MatchParticipants.RunePage(8000, 8100, List.of(8005), null)), adv);
    }

    @Test
    void viewCarriesTheWholeRunePage() {
        ObjectNode info = riftInfo();
        ObjectNode perks = (ObjectNode) info.path("participants").get(0).path("perks");
        ArrayNode primary = (ArrayNode) perks.path("styles").get(0).path("selections");
        primary.addObject().put("perk", 9111);
        primary.addObject().put("perk", 9104);
        primary.addObject().put("perk", 8014);
        ArrayNode secondary = ((ObjectNode) perks.path("styles").get(1)).putArray("selections");
        secondary.addObject().put("perk", 8139);
        secondary.addObject().put("perk", 8135);
        perks.putObject("statPerks").put("defense", 5001).put("flex", 5008).put("offense", 5005);
        ((ObjectNode) info.path("participants").get(1)).remove("perks");

        MatchParticipants.View view = MatchParticipants.view("EUW1_1", MatchParticipants.compact(info), Set.of(), Set.of());

        assertEquals(new MatchParticipants.RunePage(8000, 8100, List.of(8005, 9111, 9104, 8014, 8139, 8135),
                List.of(5005, 5008, 5001)), player(view, 0).adv().runePage());
        assertEquals(List.of(8005, 8100), player(view, 0).runes(), "bisheriges Feld bleibt");
        assertNull(player(view, 1).adv().runePage());
    }

    @Test
    void missingValuesStayNullAndDamageShareFallsBackToTheTeam() {
        ObjectNode info = riftInfo();
        ((ObjectNode) info.path("participants").get(1)).remove("challenges");
        ((ObjectNode) info.path("participants").get(2).path("challenges")).put("jungleCsBefore10Minutes", 40);

        MatchParticipants.View view = MatchParticipants.view("EUW1_1", MatchParticipants.compact(info), Set.of(), Set.of());

        assertFalse(view.remake());
        MatchParticipants.Advanced adv = player(view, 1).adv();
        // Team der Plätze 0..4: 0 + 1000 + 2000 + 3000 + 4000 Schaden.
        assertEquals(0.1, adv.damageShare(), 1e-9);
        assertNull(adv.damagePhysical());
        assertNull(adv.csAt10());
        assertNull(adv.maxCsAdvantage());
        assertNull(adv.plates());
        assertNull(adv.soloKills());
        assertNull(adv.visionPerMinute());
        assertNull(adv.firstBlood());
        assertNull(adv.casts());
        assertNull(adv.pings());
        assertEquals(40, player(view, 2).adv().csAt10(), "ein fehlender Teil zählt als 0");
    }

    @Test
    void versionOneFilesStayReadableWithoutAdvancedValues() throws Exception {
        FileCache cache = new FileCache(home);
        ObjectNode old = MatchParticipants.compact(riftInfo()).put("v", 1);
        old.remove("remake");
        old.path("players").forEach(p -> ((ObjectNode) p).remove("adv"));
        cache.writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey("EUW1_1"), com.leaguetool.util.Json.gzip(old));

        JsonNode stored = MatchParticipants.read(cache, "EUW1_1").orElseThrow();
        MatchParticipants.View view = MatchParticipants.view("EUW1_1", stored, Set.of(), Set.of());

        assertFalse(MatchParticipants.isDetailed(stored));
        assertFalse(view.detailed());
        assertFalse(view.remake());
        assertNull(player(view, 0).adv());
        assertEquals(160, player(view, 0).cs());

        cache.writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey("EUW1_1"),
                com.leaguetool.util.Json.gzip(old.put("v", MatchParticipants.VERSION + 1)));
        assertEquals(Optional.empty(), MatchParticipants.read(cache, "EUW1_1"), "unbekanntes Format");
    }

    private static MatchParticipants.Player player(MatchParticipants.View view, int slot) {
        return view.teams().stream().flatMap(t -> t.players().stream()).filter(p -> p.slot() == slot)
                .findFirst().orElseThrow();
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

        MatchParticipants.View view = MatchParticipants.view("EUW1_2", MatchParticipants.compact(info), Set.of(), Set.of());

        assertTrue(view.arena());
        assertEquals("Arena", view.mode());
        List<MatchParticipants.Team> teams = view.teams();
        assertEquals(1, teams.get(0).placement());
        assertEquals(2, teams.get(0).players().get(0).slot());
        assertEquals("", teams.get(0).side(), "Arena hat keine Seiten");
    }
}
