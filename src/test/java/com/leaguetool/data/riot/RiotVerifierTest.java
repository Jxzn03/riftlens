package com.leaguetool.data.riot;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.GameData;
import com.leaguetool.data.ddragon.DDragonParser;
import com.leaguetool.testutil.Fixtures;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ConnectException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiotVerifierTest {

    private static final String EUW = "https://euw1.api.riotgames.com";
    private static final String EUROPE = "https://europe.api.riotgames.com";
    private static final String STATUS = EUW + "/lol/status/v4/platform-data";
    private static final String LEAGUE = EUW + "/lol/league/v4/challengerleagues/by-queue/RANKED_SOLO_5x5";
    private static final String MATCH_ID = "EUW1_7000000001";

    private static GameData data;

    private final RiotVerifier verifier = new RiotVerifier();
    private final FakeTimeSource time = new FakeTimeSource();
    private final ScriptedFetcher http = new ScriptedFetcher();

    @BeforeAll
    static void loadGameData() throws IOException {
        DDragonParser p = new DDragonParser();
        data = new GameData("16.22.1", false,
                p.parseChampions(Fixtures.read("ddragon/champion.json")),
                p.parseItems(Fixtures.read("ddragon/item.json")),
                p.parseRuneTrees(Fixtures.read("ddragon/runesReforged.json")),
                p.parseSummonerSpells(Fixtures.read("ddragon/summoner.json")));
    }

    private static JsonNode json(String fixture) throws IOException {
        return Json.MAPPER.readTree(Fixtures.read(fixture));
    }

    private static String ids(String puuid) {
        return EUROPE + "/lol/match/v5/matches/by-puuid/" + puuid + "/ids?queue=420&start=0&count=1";
    }

    private static String match(String id) {
        return EUROPE + "/lol/match/v5/matches/" + id;
    }

    /** Challenger-Liste mit diesen PUUIDs ({@code null} = Eintrag ohne PUUID), LP absteigend in Listenreihenfolge. */
    private static String league(String... puuids) {
        StringBuilder entries = new StringBuilder();
        for (int i = 0; i < puuids.length; i++) {
            entries.append(i == 0 ? "" : ",").append("{")
                    .append(puuids[i] == null ? "" : "\"puuid\":\"" + puuids[i] + "\",")
                    .append("\"leaguePoints\":").append(2000 - i).append("}");
        }
        return "{\"tier\":\"CHALLENGER\",\"queue\":\"RANKED_SOLO_5x5\",\"entries\":[" + entries + "]}";
    }

    /** Status, Liga und das Match {@link #MATCH_ID} antworten; weitere Antworten legt der Test fest. */
    private ScriptedFetcher withLeague(String... puuids) throws IOException {
        return http.respond(STATUS, "{}")
                .respond(LEAGUE, league(puuids))
                .respond(match(MATCH_ID), Fixtures.read("riot/match-ok.json"));
    }

    private VerificationReport verify() {
        RiotApiClient api = new RiotApiClient(http, () -> Optional.of("RGAPI-test"), Platform.EUW1,
                RateLimiter.riotDevKey(time), time);
        return verifier.verify(api, data);
    }

    /** Abgerufene URLs ohne Wiederholungen derselben URL. */
    private List<String> distinctUrls() {
        return http.urls().stream().distinct().collect(Collectors.toList());
    }

    @Test
    void allChecksPassForKnownIds() throws IOException {
        withLeague("p-1").respond(ids("p-1"), "[\"" + MATCH_ID + "\"]");

        VerificationReport report = verify();
        assertEquals(List.of(RiotVerifier.CHECK_KEY, RiotVerifier.CHECK_MATCH, RiotVerifier.CHECK_PATCH,
                        RiotVerifier.CHECK_CHAMPIONS, RiotVerifier.CHECK_ITEMS, RiotVerifier.CHECK_SPELLS,
                        RiotVerifier.CHECK_RUNES),
                report.checks().stream().map(VerificationReport.Check::name).toList());
        assertTrue(report.allOk(), report.toString());
        assertTrue(report.check(RiotVerifier.CHECK_MATCH).orElseThrow().detail().contains(MATCH_ID));
        assertEquals("Match 16.22 (16.22.712.5432), Daten 16.22 (16.22.1)",
                report.check(RiotVerifier.CHECK_PATCH).orElseThrow().detail());
        assertEquals(List.of(STATUS, LEAGUE, ids("p-1"), match(MATCH_ID)), http.urls());
        assertTrue(time.sleeps().isEmpty());
    }

    @Test
    void unknownIdsAndPatchMismatchAreListed() throws IOException {
        List<VerificationReport.Check> checks = verifier.verifyMatch(json("riot/match-unknown-ids.json"), data);
        Map<String, VerificationReport.Check> byName = new HashMap<>();
        checks.forEach(c -> byName.put(c.name(), c));

        assertFalse(byName.get(RiotVerifier.CHECK_PATCH).ok());
        assertEquals("Match 16.21 (16.21.705.1234), Daten 16.22 (16.22.1)", byName.get(RiotVerifier.CHECK_PATCH).detail());
        assertEquals("Unbekannte IDs: 999", byName.get(RiotVerifier.CHECK_CHAMPIONS).detail());
        assertEquals("Unbekannte IDs: 3364, 9999", byName.get(RiotVerifier.CHECK_ITEMS).detail());
        assertEquals("Unbekannte IDs: 99", byName.get(RiotVerifier.CHECK_SPELLS).detail());
        assertEquals("Unbekannte IDs: Bäume 8400; Runen 1234; Shards 5999", byName.get(RiotVerifier.CHECK_RUNES).detail());
        assertTrue(checks.stream().noneMatch(VerificationReport.Check::ok));
    }

    @Test
    void authProblemStopsFurtherChecks() {
        http.respond(STATUS, ScriptedFetcher.status(403));
        VerificationReport report = verify();
        assertEquals(1, report.checks().size());
        VerificationReport.Check key = report.checks().get(0);
        assertEquals(RiotVerifier.CHECK_KEY, key.name());
        assertFalse(key.ok());
        assertTrue(key.detail().contains("abgelaufen"), key.detail());
        assertFalse(report.allOk());
        assertEquals(List.of(STATUS), http.urls());
    }

    @Test
    void networkErrorStopsFurtherChecks() {
        http.fail(STATUS, new ConnectException("offline"), new ConnectException("offline"),
                new ConnectException("offline"), new ConnectException("offline"));
        VerificationReport report = verify();
        assertEquals(1, report.checks().size());
        assertTrue(report.checks().get(0).detail().startsWith("Riot-API nicht erreichbar"));
    }

    @Test
    void skipsPlayersWithoutPuuidOrMatches() throws IOException {
        withLeague(null, "p-1", "p-2")
                .respond(ids("p-1"), "[]")
                .respond(ids("p-2"), "[\"" + MATCH_ID + "\"]");

        VerificationReport report = verify();
        assertTrue(report.allOk(), report.toString());
        assertEquals(List.of(STATUS, LEAGUE, ids("p-1"), ids("p-2"), match(MATCH_ID)), http.urls());
    }

    @Test
    void emptyLeagueFailsMatchCheck() {
        http.respond(STATUS, "{}").respond(LEAGUE, league());
        VerificationReport r1 = verify();
        assertEquals(2, r1.checks().size());
        assertTrue(r1.checks().get(0).ok());
        assertFalse(r1.checks().get(1).ok());
        assertEquals(RiotVerifier.CHECK_MATCH, r1.checks().get(1).name());
    }

    @Test
    void matchErrorFailsMatchCheck() throws IOException {
        withLeague("p-1").respond(ids("p-1"), "[\"EUW1_X\"]");
        VerificationReport r2 = verify();
        assertEquals(2, r2.checks().size());
        assertTrue(r2.checks().get(1).detail().contains("nicht gefunden"), r2.checks().get(1).detail());
    }

    @Test
    void errorForOnePlayerTriesTheNext() throws IOException {
        withLeague("p-kaputt", "p-3", "p-4")
                .respond(ids("p-kaputt"), ScriptedFetcher.status(503))
                .respond(ids("p-3"), "[\"" + MATCH_ID + "\"]");

        VerificationReport report = verify();
        assertTrue(report.allOk(), report.toString());
        assertEquals(List.of(STATUS, LEAGUE, ids("p-kaputt"), ids("p-3"), match(MATCH_ID)), distinctUrls());
    }

    @Test
    void allPlayersFailingReportsLastErrorAndAuthProblemAborts() throws IOException {
        withLeague("p-1", "p-2", "p-3", "p-4")
                .respond(ids("p-1"), ScriptedFetcher.status(500))
                .respond(ids("p-2"), ScriptedFetcher.status(502))
                .respond(ids("p-3"), ScriptedFetcher.status(504));
        VerificationReport report = verify();
        assertEquals(2, report.checks().size());
        assertTrue(report.checks().get(1).detail().contains("HTTP 504"), report.checks().get(1).detail());
        assertFalse(http.urls().contains(ids("p-4")));
    }

    @Test
    void authProblemForPlayerAbortsSearch() throws IOException {
        withLeague("p-1", "p-2")
                .respond(ids("p-1"), ScriptedFetcher.status(403))
                .respond(ids("p-2"), "[\"" + MATCH_ID + "\"]");
        VerificationReport report = verify();
        assertEquals(2, report.checks().size());
        assertTrue(report.checks().get(1).detail().contains("abgelaufen"), report.checks().get(1).detail());
        assertEquals(List.of(STATUS, LEAGUE, ids("p-1")), http.urls());
    }

    @Test
    void matchWithoutParticipants() throws IOException {
        List<VerificationReport.Check> checks = verifier.verifyMatch(
                Json.MAPPER.readTree("{\"metadata\":{\"matchId\":\"EUW1_1\"},\"info\":{\"participants\":[]}}"), data);
        assertEquals(5, checks.size());
        assertEquals("Match enthält keine gameVersion", checks.get(0).detail());
        assertTrue(checks.stream().noneMatch(VerificationReport.Check::ok));
    }
}
