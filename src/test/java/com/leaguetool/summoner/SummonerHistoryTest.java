package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SummonerHistoryTest {

    private static final String ME = "p1";

    /** Match mit {@code ME} in Team 100; {@code teammates} im selben Team, {@code enemies} in Team 200. */
    static ObjectNode info(long creation, List<String> teammates, List<String> enemies) {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameMode", "CLASSIC")
                .put("gameDuration", 1800).put("gameCreation", creation).put("gameEndTimestamp", creation + 1_800_000);
        ArrayNode participants = info.putArray("participants");
        participants.addObject().put("puuid", ME).put("teamId", 100).put("championId", 103).put("win", true);
        teammates.forEach(p -> participants.addObject().put("puuid", p).put("teamId", 100)
                .put("riotIdGameName", "Name-" + p).put("riotIdTagline", "EUW"));
        enemies.forEach(p -> participants.addObject().put("puuid", p).put("teamId", 200)
                .put("riotIdGameName", "Name-" + p).put("riotIdTagline", "EUW"));
        return info;
    }

    @Test
    void storesOwnRowAndOnlyTeammates() throws Exception {
        SummonerHistory history = new SummonerHistory(ME);
        assertTrue(history.add("M1", info(1, List.of("duo", "BOT"), List.of("foe"))));
        var match = history.match("M1").orElseThrow();
        assertEquals(103, match.path("p").path("championId").asInt());
        assertFalse(match.path("p").has("puuid"), "die eigene PUUID steht nur einmal in der Datei");
        assertEquals(1, match.path("mates").size(), "Gegner und KI-Spieler zählen nicht");
        assertEquals("duo", history.mate(match.path("mates").get(0).asInt()).puuid());
        assertFalse(history.add("M2", info(2, List.of(), List.of()).set("participants", Json.MAPPER.createArrayNode())),
                "Spieler fehlt im Match");
    }

    @Test
    void arenaPairsBySubteamAndLegacyByParticipantOrder() {
        ObjectNode arena = Json.MAPPER.createObjectNode();
        ObjectNode own = arena.objectNode().put("playerSubteamId", 3).put("teamId", 0);
        assertTrue(SummonerHistory.sameTeam(own, 0, arena.objectNode().put("playerSubteamId", 3).put("teamId", 0), 5, 16));
        assertFalse(SummonerHistory.sameTeam(own, 0, arena.objectNode().put("playerSubteamId", 4).put("teamId", 0), 1, 16));

        ObjectNode legacy = arena.objectNode();
        assertTrue(SummonerHistory.sameTeam(legacy, 1, legacy, 4, 10));
        assertFalse(SummonerHistory.sameTeam(legacy, 1, legacy, 5, 10));
        assertFalse(SummonerHistory.sameTeam(legacy, 1, legacy, 2, 16), "ohne teamId nur bei 5 gegen 5");
    }

    @Test
    void gzipRoundTripKeepsNewestMatchesAndReferencedMates() throws Exception {
        SummonerHistory history = new SummonerHistory(ME);
        for (int i = 0; i < SummonerHistory.MAX_STORED + 5; i++) {
            history.add("M" + i, info(i, List.of("duo", "solo-" + i), List.of()));
        }
        history.markGone("WEG");
        byte[] gzip = history.changedGzip();
        assertNotNull(gzip);
        assertEquals(0x1f, gzip[0] & 0xff, "gzip-Kennung");
        assertNull(history.changedGzip(), "unverändert wird nicht erneut geschrieben");

        SummonerHistory read = SummonerHistory.read(ME, gzip);
        assertEquals(SummonerHistory.MAX_STORED, read.size());
        assertFalse(read.contains("M0"), "älteste fallen weg");
        assertTrue(read.contains("M" + (SummonerHistory.MAX_STORED + 4)));
        assertTrue(read.contains("WEG"));
        var newest = read.match("M" + (SummonerHistory.MAX_STORED + 4)).orElseThrow();
        assertEquals("duo", read.mate(newest.path("mates").get(0).asInt()).puuid());
        assertEquals("solo-" + (SummonerHistory.MAX_STORED + 4), read.mate(newest.path("mates").get(1).asInt()).puuid());
    }

    @Test
    void storesEnemyChampionsOnlyForFiveVsFive() throws Exception {
        SummonerHistory history = new SummonerHistory(ME);
        ObjectNode full = info(1, List.of("a", "b", "c", "d"), List.of("e", "f", "g", "h", "i"));
        for (int i = 0; i < 10; i++) {
            ((ObjectNode) full.path("participants").get(i)).put("championId", 100 + i);
        }
        assertTrue(history.add("M1", full));
        var enemies = history.match("M1").orElseThrow().path("e");
        assertEquals(List.of(105, 106, 107, 108, 109), java.util.stream.StreamSupport.stream(enemies.spliterator(), false).map(n -> n.asInt()).toList());
        assertTrue(history.add("M2", info(2, List.of("a"), List.of("e"))));
        assertFalse(history.match("M2").orElseThrow().has("e"), "kein 5 gegen 5: kein Gegnerteam");
    }

    @Test
    void schema2EntriesAreReloadedForEnemyChampionsButStayReadable() throws Exception {
        SummonerHistory history = new SummonerHistory(ME);
        assertTrue(history.add("OLD", info(1, List.of("a"), List.of("e")), SummonerHistory.DETAILS_SCHEMA));
        assertFalse(history.contains("OLD"), "Schema 2 kennt das Gegnerteam nicht: neu laden");
        assertTrue(history.match("OLD").isPresent(), "bis dahin lesbar");
        assertEquals(2, MatchRow.of("OLD", history.match("OLD").orElseThrow()).details() == null ? 0 : 2, "Details bleiben");
        assertTrue(history.add("NEW", info(2, List.of("a"), List.of("e"))));
        assertTrue(history.contains("NEW"));
    }

    @Test
    void storesSpellCastsAndReloadsEntriesWithoutThem() {
        SummonerHistory history = new SummonerHistory(ME);
        ObjectNode info = info(1, List.of("a"), List.of("e"));
        ((ObjectNode) info.path("participants").get(0)).put("spell1Casts", 11).put("spell2Casts", 12)
                .put("spell3Casts", 13).put("spell4Casts", 4);
        assertTrue(history.add("NEW", info));
        assertEquals(List.of(11, 12, 13, 4), MatchRow.of("NEW", history.match("NEW").orElseThrow()).details().casts());

        assertTrue(history.add("OLD", info(2, List.of("a"), List.of("e")), 3));
        assertFalse(history.contains("OLD"), "Schema 3 kennt keine Casts: neu laden");
        assertNull(MatchRow.of("OLD", history.match("OLD").orElseThrow()).details().casts(), "ohne Werte nicht 0");
    }

    @Test
    void storesRecordValuesAndReloadsEntriesWithoutThem() {
        SummonerHistory history = new SummonerHistory(ME);
        ObjectNode info = info(1, List.of("a"), List.of("e")).put("gameDuration", 1514).put("gameEndTimestamp", 1L);
        ObjectNode own = ((ObjectNode) info.path("participants").get(0)).put("deaths", 2).put("baronKills", 1)
                .put("dragonKills", 4).put("largestKillingSpree", 9).put("largestCriticalStrike", 966)
                .put("totalHeal", 28_178).put("longestTimeSpentLiving", 700).put("gameEndedInSurrender", true);
        assertTrue(history.add("NEW", info));
        assertEquals(new MatchRow.Records(1, 4, 9, 966, 28_178, 700),
                MatchRow.of("NEW", history.match("NEW").orElseThrow()).details().records());

        assertEquals(true, MatchRow.of("NEW", history.match("NEW").orElseThrow()).details().surrender());

        own.put("deaths", 0).put("longestTimeSpentLiving", 0);
        assertTrue(history.add("ALIVE", info));
        assertEquals(1514, MatchRow.of("ALIVE", history.match("ALIVE").orElseThrow()).details().records().alive(),
                "ohne Tod die ganze Spieldauer");

        assertTrue(history.add("OLD", info(2, List.of("a"), List.of("e")), 4));
        assertFalse(history.contains("OLD"), "Schema 4 kennt die Werte nicht: neu laden");
        assertNull(MatchRow.of("OLD", history.match("OLD").orElseThrow()).details().records(), "ohne Werte nicht 0");
        assertNull(MatchRow.of("OLD", history.match("OLD").orElseThrow()).details().surrender(), "unbekannt, nicht „nein“");
    }

    @Test
    void laneOpponentNeedsExactlyOneEnemyOnTheSamePosition() {
        ObjectNode info = info(1, List.of("a", "b", "c", "d"), List.of("e", "f", "g", "h", "i"));
        ArrayNode p = (ArrayNode) info.path("participants");
        String[] positions = {"MIDDLE", "TOP", "JUNGLE", "BOTTOM", "UTILITY", "MIDDLE", "TOP", "JUNGLE", "BOTTOM", "UTILITY"};
        for (int i = 0; i < 10; i++) {
            ((ObjectNode) p.get(i)).put("teamPosition", positions[i]).put("championId", 100 + i);
        }
        assertEquals(105, SummonerHistory.laneOpponent(p, p.get(0), 0).orElseThrow().path("championId").asInt());

        ((ObjectNode) p.get(6)).put("teamPosition", "MIDDLE");
        assertTrue(SummonerHistory.laneOpponent(p, p.get(0), 0).isEmpty(), "zwei Gegner auf Mid: kein eindeutiger Gegner");
        ((ObjectNode) p.get(0)).put("teamPosition", "");
        assertTrue(SummonerHistory.laneOpponent(p, p.get(0), 0).isEmpty(), "ohne Position (ARAM, Arena)");
    }

    @Test
    void oldFormatStaysReadableButCountsAsStale() throws Exception {
        SummonerHistory history = new SummonerHistory(ME);
        history.add("ALT", info(1, List.of(), List.of()), 1);
        history.add("NEU", info(2, List.of(), List.of()));
        SummonerHistory read = SummonerHistory.read(ME, history.changedGzip());
        assertFalse(read.contains("ALT"), "Schema 1 wird neu geladen");
        assertTrue(read.match("ALT").isPresent(), "bleibt bis dahin lesbar");
        assertTrue(read.contains("NEU"));
        assertEquals(0, read.match("NEU").orElseThrow().path("tk").asInt(), "Team-Kills werden gezählt (hier 0)");
    }

    @Test
    void newestRiotIdWinsAndForeignFilesAreIgnored() throws Exception {
        SummonerHistory history = new SummonerHistory(ME);
        ObjectNode later = info(200, List.of("duo"), List.of());
        ((ObjectNode) later.path("participants").get(1)).put("riotIdGameName", "Neu");
        history.add("M2", later);
        history.add("M1", info(100, List.of("duo"), List.of()));
        int ref = history.match("M1").orElseThrow().path("mates").get(0).asInt();
        assertEquals("Neu", history.mate(ref).name(), "ein älteres Match überschreibt den neueren Namen nicht");

        byte[] gzip = history.changedGzip();
        assertEquals(0, SummonerHistory.read("jemand-anders", gzip).size());
    }

    @Test
    void profileOfAnOlderFileIsReadWithoutTimeAndLists() throws Exception {
        String json = "{\"v\":2,\"puuid\":\"" + ME + "\",\"profile\":{\"name\":\"Ich\",\"tag\":\"EUW\",\"level\":30,\"icon\":7}}";
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream out = new java.util.zip.GZIPOutputStream(bytes)) {
            out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        StoredProfile profile = SummonerHistory.read(ME, bytes.toByteArray()).profile().orElseThrow();

        assertEquals(new StoredProfile("Ich", "EUW", 30, 7, 0, List.of(), List.of()), profile);
    }
}
