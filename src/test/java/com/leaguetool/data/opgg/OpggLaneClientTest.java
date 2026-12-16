package com.leaguetool.data.opgg;

import com.leaguetool.cache.FileCache;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.data.http.HttpResult;
import com.leaguetool.data.opgg.OpggLaneClient.Champ;
import com.leaguetool.data.opgg.OpggLaneClient.LaneGuide;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpggLaneClientTest {

    private static final Champ ORIANNA = new Champ(61, "Orianna");
    private static final Champ LEBLANC = new Champ(7, "LeBlanc");

    @TempDir
    Path dir;
    private final List<String> requests = new ArrayList<>();
    private final List<Runnable> background = new ArrayList<>();
    private Instant notBefore = Instant.EPOCH;
    private HttpResult answer;
    private OpggLaneClient client;

    @BeforeEach
    void setUp() {
        HttpFetcher http = new HttpFetcher() {
            @Override
            public HttpResult get(String url, Map<String, String> headers) throws IOException {
                throw new IOException("kein GET erwartet: " + url);
            }

            @Override
            public HttpResult post(String url, Map<String, String> headers, String body) {
                assertEquals(OpggLaneClient.URL, url);
                requests.add(body);
                return answer;
            }
        };
        client = new OpggLaneClient(http, new FileCache(dir), () -> notBefore, Duration.ZERO, background::add);
    }

    private static String answer(String lane, String solo) throws IOException {
        String guide = Json.MAPPER.writeValueAsString(Map.of("my_champion", "Orianna", "opponent_champion", "LeBlanc",
                "data", Map.of("lane_advantage_champion", lane, "lane_solo_kill_advantage_champion", solo,
                        "opponent_champion_tip", " Push the lane. ")));
        return Json.MAPPER.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1,
                "result", Map.of("content", List.of(Map.of("type", "text", "text", guide)))));
    }

    @Test
    void readsLaneFieldsFromTheViewOfTheFirstChampion() throws IOException {
        answer = HttpResult.ok(answer("LeBlanc", "EVEN"));
        LaneGuide guide = client.guide(Role.MIDDLE, ORIANNA, LEBLANC);
        assertEquals(new LaneGuide(-1, 0, "Push the lane."), guide);
        assertTrue(requests.get(0).contains("\"my_champion\":\"ORIANNA\""));
        assertTrue(requests.get(0).contains("\"position\":\"mid\""));
    }

    @Test
    void secondCallComesFromTheCache() throws IOException {
        answer = HttpResult.ok(answer("Orianna", "Orianna"));
        LaneGuide first = client.guide(Role.MIDDLE, ORIANNA, LEBLANC);
        assertEquals(first, client.guide(Role.MIDDLE, ORIANNA, LEBLANC));
        assertEquals(1, requests.size());
    }

    @Test
    void readsCacheEntriesOfEarlierVersions() throws IOException {
        new FileCache(dir).writeText(FileCache.GLOBAL, "opgg/lane_v1_mid_61_7.json",
                "{\"lane\":1,\"soloKill\":null,\"playStyle\":\"even\",\"tip\":\"Tip\",\"wins\":1,\"games\":2}");
        assertEquals(new LaneGuide(1, null, "Tip"), client.guide(Role.MIDDLE, ORIANNA, LEBLANC));
        assertTrue(requests.isEmpty());
    }

    @Test
    void anOldEntryIsShownAtOnceAndRenewedInTheBackground() throws IOException {
        answer = HttpResult.ok(answer("Orianna", "EVEN"));
        client.guide(Role.MIDDLE, ORIANNA, LEBLANC);
        notBefore = Instant.now().plusSeconds(60);
        answer = HttpResult.ok(answer("LeBlanc", "EVEN"));
        assertEquals(1, client.guide(Role.MIDDLE, ORIANNA, LEBLANC).lane());
        client.guide(Role.MIDDLE, ORIANNA, LEBLANC);
        assertEquals(1, requests.size());
        assertEquals(1, background.size());
        background.get(0).run();
        assertEquals(2, requests.size());
        assertEquals(-1, client.guide(Role.MIDDLE, ORIANNA, LEBLANC).lane());
    }

    @Test
    void aFailedRenewalKeepsTheOldEntry() throws IOException {
        answer = HttpResult.ok(answer("Orianna", "EVEN"));
        client.guide(Role.MIDDLE, ORIANNA, LEBLANC);
        notBefore = Instant.now().plusSeconds(60);
        answer = new HttpResult(500, new byte[0], Map.of());
        client.guide(Role.MIDDLE, ORIANNA, LEBLANC);
        background.get(0).run();
        assertEquals(1, client.guide(Role.MIDDLE, ORIANNA, LEBLANC).lane());
    }

    @Test
    void unknownAdvantageIsNullNotEven() throws IOException {
        assertNull(OpggLaneClient.parse(answer("", "Somebody")).lane());
        assertNull(OpggLaneClient.parse(answer("", "Somebody")).soloKill());
    }

    @Test
    void pausesAfterAFailureInsteadOfAskingAgain() {
        answer = new HttpResult(403, new byte[0], Map.of());
        assertThrows(IOException.class, () -> client.guide(Role.MIDDLE, ORIANNA, LEBLANC));
        assertThrows(IOException.class, () -> client.guide(Role.TOP, ORIANNA, LEBLANC));
        assertEquals(1, requests.size());
    }

    @Test
    void missingMatchupDoesNotPauseOtherMatchups() throws IOException {
        answer = HttpResult.ok("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"isError\":true,\"content\":[]}}");
        assertThrows(IOException.class, () -> client.guide(Role.TOP, ORIANNA, LEBLANC));
        answer = HttpResult.ok(answer("Orianna", "EVEN"));
        assertEquals(1, client.guide(Role.MIDDLE, ORIANNA, LEBLANC).lane());
        assertFalse(requests.isEmpty());
    }

    @Test
    void anUnknownChampionDoesNotPauseOtherMatchups() throws IOException {
        answer = HttpResult.ok("{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32600,\"message\":\"Invalid position or champion specified\"}}");
        assertThrows(IOException.class, () -> client.guide(Role.TOP, ORIANNA, LEBLANC));
        answer = HttpResult.ok(answer("Orianna", "EVEN"));
        assertEquals(1, client.guide(Role.MIDDLE, ORIANNA, LEBLANC).lane());
    }

    @Test
    void aChangedInterfacePauses() {
        for (String body : List.of("{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32601,\"message\":\"Tool not found\"}}",
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"data\\\":{}}\"}]}}")) {
            setUp();
            requests.clear();
            answer = HttpResult.ok(body);
            assertThrows(IOException.class, () -> client.guide(Role.MIDDLE, ORIANNA, LEBLANC));
            assertThrows(IOException.class, () -> client.guide(Role.TOP, ORIANNA, LEBLANC));
            assertEquals(1, requests.size(), body);
        }
    }

    @Test
    void rareMatchupsHaveNoOpinion() throws IOException {
        String guide = "{\"my_champion\":\"Yuumi\",\"opponent_champion\":\"Sona\",\"data\":{\"lane_advantage_champion\":null,"
                + "\"lane_solo_kill_advantage_champion\":null,\"opponent_champion_tip\":null}}";
        LaneGuide parsed = OpggLaneClient.parse(Json.MAPPER.writeValueAsString(Map.of("result",
                Map.of("content", List.of(Map.of("type", "text", "text", guide))))));
        assertNull(parsed.lane());
        assertNull(parsed.soloKill());
        assertEquals("", parsed.tip());
    }

    @Test
    void writesNamesTheWayTheInterfaceExpects() {
        assertEquals("KAISA", OpggLaneClient.apiName("Kai'Sa"));
        assertEquals("NUNU_WILLUMP", OpggLaneClient.apiName("Nunu & Willump"));
        assertEquals("DR_MUNDO", OpggLaneClient.apiName("Dr. Mundo"));
        assertEquals("TWISTED_FATE", OpggLaneClient.apiName("Twisted Fate"));
    }
}
