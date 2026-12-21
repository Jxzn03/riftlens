package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsPages;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.testutil.Fixtures;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Erfolgreiche Antworten von {@code POST /api/draft} mit Testseiten; abgelehnte Anfragen prüft {@link WebServerTest}. */
class DraftEndpointTest {

    private static final String BASE = "https://dd.test";
    private static final String TIER = "diamond_plus";
    private static final int AHRI = 103;
    private static final int AATROX = 266;
    private static final int WUKONG = 62;
    private static final String BOARD = "\"ally\":[{\"champion\":103,\"role\":\"MIDDLE\"}],\"enemy\":[{\"champion\":266,\"role\":\"TOP\"}]";

    @TempDir
    Path home;

    private FakeHttpFetcher lolalytics;
    private LolalyticsClient client;
    private WebContext ctx;
    private DraftEndpoint endpoint;

    @BeforeEach
    void setUp() throws IOException {
        AppSettings settings = AppSettings.load(home);
        settings.setWikiEnabled(false);
        settings.setLolalyticsEnabled(false);
        String data = BASE + "/cdn/16.22.1/data/en_US/";
        ctx = new WebContext(settings, new FakeHttpFetcher()
                .respond(BASE + "/api/versions.json", Fixtures.read("ddragon/versions.json"))
                .respond(data + "champion.json", Fixtures.read("ddragon/champion.json"))
                .respond(data + "item.json", Fixtures.read("ddragon/item.json"))
                .respond(data + "runesReforged.json", Fixtures.read("ddragon/runesReforged.json"))
                .respond(data + "summoner.json", Fixtures.read("ddragon/summoner.json")), BASE);
        ctx.reload().join();

        lolalytics = new FakeHttpFetcher();
        client = new LolalyticsClient(lolalytics, new FileCache(home.resolve("lolalytics-test")), Duration.ZERO);
        client.setRefreshExecutor(Runnable::run);
        double[][] champions = {{AHRI, 53, 80_000}, {AATROX, 51, 60_000}, {WUKONG, 52, 70_000}, {4, 50, 50_000}, {5, 54, 300}};
        for (Role role : Role.values()) {
            String lane = LolalyticsClient.lane(role);
            lolalytics.respond("https://lolalytics.com/lol/tierlist/?tier=" + TIER + "&lane=" + lane + "&patch=30",
                    LolalyticsPages.laneTierList(lane, 52, champions));
        }
        lolalytics.respond(buildUrl(AHRI, "middle"), LolalyticsPages.build());
        lolalytics.respond(buildUrl(AATROX, "top"), LolalyticsPages.build());
        lolalytics.respond(teamUrl(AHRI, "middle"), LolalyticsPages.team(WUKONG, 55, 9000));
        lolalytics.respond(teamUrl(AATROX, "top"), LolalyticsPages.team(WUKONG, 50, 8000));
        endpoint = new DraftEndpoint(ctx);
    }

    @AfterEach
    void tearDown() {
        ctx.awaitData();
        ctx.close();
    }

    private static String buildUrl(int champion, String lane) {
        return "https://lolalytics.com/lol/c" + champion + "/build/?tier=" + TIER + "&lane=" + lane + "&patch=30";
    }

    private static String teamUrl(int champion, String lane) {
        return "https://a1.lolalytics.com/mega/?ep=build-team&v=1&patch=30&c=c" + champion + "&lane=" + lane + "&tier=" + TIER
                + "&queue=ranked&region=all";
    }

    JsonNode draft(String fields) throws IOException {
        return Json.MAPPER.valueToTree(endpoint.handle(client, Json.MAPPER.readTree("{" + fields + "}"),
                LolalyticsSegment.global(TIER), LolalyticsPeriod.LAST_30_DAYS));
    }

    List<String> requests() {
        return lolalytics.requests();
    }

    private static List<JsonNode> suggestions(JsonNode response, int champion) {
        return StreamSupport.stream(response.path("suggestions").spliterator(), false)
                .filter(s -> s.path("champion").asInt() == champion).toList();
    }

    @Test
    void fullAnswerCarriesSlotsAnalysisAndSuggestions() throws IOException {
        JsonNode response = draft(BOARD);

        assertTrue(response.path("complete").asBoolean());
        assertEquals("ally", response.path("side").asText());
        assertEquals("16.22", response.path("patch").asText());
        JsonNode slot = response.path("slots").path("ally").get(0);
        assertEquals("MIDDLE", slot.path("role").asText());
        assertFalse(slot.path("auto").asBoolean());
        assertEquals(0.2, slot.path("shares").path("TOP").asDouble(), 1e-9, "Gleich viele Spiele auf allen Rollen");
        assertEquals(1, response.path("analysis").path("matchups").size());
        assertEquals(1, response.path("profiles").path("ally").path("champions").asInt());
        assertEquals(4, response.path("openRoles").size());
        assertEquals(41, response.path("scaling").size(), "Teamvorteil je Minute 0 bis 40");
        assertFalse(response.path("openRoles").toString().contains("MIDDLE"));
        assertEquals(0, response.path("warnings").size(), response.path("warnings").toString());
    }

    @Test
    void suggestionSumsContainOnlyWhatThePickContributes() throws IOException {
        JsonNode wukongTop = suggestions(draft(BOARD), WUKONG).stream()
                .filter(s -> "TOP".equals(s.path("role").asText())).findFirst().orElseThrow();

        double duo = 0;
        double matchup = 0;
        for (JsonNode detail : wukongTop.path("details")) {
            if ("duo".equals(detail.path("kind").asText())) {
                assertEquals(AHRI, detail.path("champion").asInt());
                duo += detail.path("rating").asDouble();
            } else {
                assertEquals(AATROX, detail.path("champion").asInt());
                matchup += detail.path("rating").asDouble();
            }
        }
        assertEquals(2, wukongTop.path("details").size());
        assertTrue(duo > 0, "55 % Synergie mit Ahri");
        assertEquals(duo, wukongTop.path("duoRating").asDouble(), 1e-12);
        assertEquals(matchup, wukongTop.path("matchupRating").asDouble(), 1e-12);
        assertEquals(0.52, wukongTop.path("championWinRate").asDouble(), 1e-9);
    }

    @Test
    void enemySideGetsSuggestionsForItsOpenRoles() throws IOException {
        JsonNode response = draft(BOARD + ",\"side\":\"enemy\"");

        assertEquals("enemy", response.path("side").asText());
        assertFalse(response.path("openRoles").toString().contains("TOP"));
        assertTrue(response.path("openRoles").toString().contains("MIDDLE"));
        assertTrue(suggestions(response, WUKONG).stream().noneMatch(s -> "TOP".equals(s.path("role").asText())));
    }

    @Test
    void thresholdsFollowRarePicksAndAreClamped() throws IOException {
        JsonNode common = draft(BOARD + ",\"minGames\":5,\"minPickRate\":0.9");
        assertTrue(common.path("minGames").asInt() >= 100, "Mindestspiele nur mit seltenen Picks wählbar");
        assertEquals(0.2, common.path("minPickRate").asDouble(), 1e-12);
        assertEquals(0.1, common.path("minLaneShare").asDouble(), 1e-12);
        assertEquals(0.0075, draft(BOARD).path("minPickRate").asDouble(), 1e-12);
        assertTrue(suggestions(draft(BOARD), 5).isEmpty(), "300 Spiele sind unter der Pickrate");

        JsonNode rare = draft(BOARD + ",\"rarePicks\":true,\"minGames\":5,\"minPickRate\":0.1");
        assertEquals(5, rare.path("minGames").asInt());
        assertEquals(0, rare.path("minPickRate").asDouble());
        assertEquals(0, rare.path("minLaneShare").asDouble());
        assertFalse(suggestions(rare, 5).isEmpty());
        assertEquals(0, draft(BOARD + ",\"rarePicks\":true,\"minGames\":-3").path("minGames").asInt());
    }

    @Test
    void bansAndLocksAreNotSuggestedAndLockedPicksAreReported() throws IOException {
        assertFalse(suggestions(draft(BOARD), WUKONG).isEmpty());
        assertTrue(suggestions(draft(BOARD + ",\"bans\":[62]"), WUKONG).isEmpty());

        JsonNode locked = draft(BOARD + ",\"locked\":[62,103]");
        assertTrue(suggestions(locked, WUKONG).isEmpty());
        assertEquals(1, locked.path("warnings").size());
        assertTrue(locked.path("warnings").get(0).asText().startsWith("Ahri wurde in dieser Fearless-Serie schon gespielt"));
    }

    /** Abrufe sind eine Nutzervorgabe: schnell nur das Nötige, danach nur der Rest, kein Abruf doppelt. */
    @Test
    void quickAnswerDefersRequestsAndTheFullOneFetchesOnlyTheRest() throws IOException {
        JsonNode quick = draft(BOARD + ",\"quick\":true");
        assertFalse(quick.path("complete").asBoolean());
        assertEquals(7, requests().size(), "5 Tierlisten, Team-Werte von Ahri, Seite von Aatrox");
        assertTrue(requests().containsAll(List.of(teamUrl(AHRI, "middle"), buildUrl(AATROX, "top"))));

        assertTrue(draft(BOARD).path("complete").asBoolean());
        assertEquals(9, requests().size());
        assertEquals(9, requests().stream().distinct().count());
    }

    @Test
    void sameFixedRoleTwiceIsRejected() {
        ApiException e = assertThrows(ApiException.class, () -> draft(
                "\"ally\":[{\"champion\":103,\"role\":\"MIDDLE\"},{\"champion\":266,\"role\":\"MIDDLE\"}],\"enemy\":[]"));
        assertEquals(400, e.status());
    }
}
