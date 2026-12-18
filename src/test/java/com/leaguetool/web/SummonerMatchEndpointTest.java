package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.http.HttpResult;
import com.leaguetool.summoner.MatchDetails;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Aufklappen eines Matches ({@code summoner/match/<id>}) und seine Timeline, ohne echtes Netz. */
class SummonerMatchEndpointTest {

    private static final String ID = "EUW1_1";
    private static final String MATCH_URL = "https://europe.api.riotgames.com/lol/match/v5/matches/" + ID;
    private static final String TIMELINE_URL = MATCH_URL + "/timeline";

    @TempDir
    Path home;

    private final FakeHttpFetcher http = new FakeHttpFetcher();
    private AppSettings settings;
    private WebContext ctx;
    private SummonerEndpoint endpoint;

    @BeforeEach
    void setUp() throws IOException {
        settings = AppSettings.load(home);
        settings.setStoredRiotApiKey("RGAPI-test");
        settings.setRiotEnabled(true);
        ctx = new WebContext(settings, http, "https://dd.test");
        endpoint = new SummonerEndpoint(ctx);
    }

    @AfterEach
    void tearDown() {
        ctx.close();
    }

    private static ObjectNode info() {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameDuration", 1800);
        ArrayNode participants = info.putArray("participants");
        participants.addObject().put("puuid", "p0").put("teamId", 100).put("physicalDamageDealtToChampions", 7);
        participants.addObject().put("puuid", "p1").put("teamId", 200);
        return info;
    }

    private static String matchBody() {
        ObjectNode body = Json.MAPPER.createObjectNode();
        body.set("info", info());
        return body.toString();
    }

    /** Gespeicherter Stand aus der Zeit vor den erweiterten Werten. */
    private void storeVersionOne() throws IOException {
        ObjectNode old = MatchParticipants.compact(info()).put("v", 1);
        old.path("players").forEach(p -> ((ObjectNode) p).remove("adv"));
        ctx.cache().writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey(ID), Json.gzip(old));
    }

    private Object get(String... rest) throws IOException {
        List<String> path = new ArrayList<>(List.of("summoner", "match", ID));
        path.addAll(List.of(rest));
        return endpoint.handle("GET", path, Map.of(), new byte[0]);
    }

    private MatchParticipants.View expand() throws IOException {
        return (MatchParticipants.View) get();
    }

    private static HttpResult status(int status) {
        return new HttpResult(status, "{}".getBytes(StandardCharsets.UTF_8), Map.of());
    }

    private boolean storedIsDetailed() {
        return MatchParticipants.isDetailed(MatchParticipants.read(ctx.cache(), ID).orElseThrow());
    }

    @Test
    void versionOneIsReloadedOnceWhenExpanded() throws Exception {
        storeVersionOne();
        http.respond(MATCH_URL, matchBody());

        MatchParticipants.View view = expand();

        assertTrue(view.detailed());
        assertEquals(7, view.teams().get(0).players().get(0).adv().damagePhysical());
        assertTrue(storedIsDetailed());
        assertTrue(expand().detailed());
        assertEquals(List.of(MATCH_URL), http.requests());
    }

    @Test
    void oldStateRemainsWhenRiotCannotDeliver() throws Exception {
        storeVersionOne();
        for (int code : new int[]{404, 403, 400}) {
            http.respond(MATCH_URL, status(code));
            assertFalse(expand().detailed(), "HTTP " + code);
        }
        settings.setOffline(true);
        assertFalse(expand().detailed(), "offline");
        settings.setOffline(false);
        settings.setRiotEnabled(false);
        int before = http.requests().size();
        assertFalse(expand().detailed(), "nicht eingerichtet");
        assertEquals(before, http.requests().size());
        assertFalse(storedIsDetailed());
    }

    @Test
    void cancelStopsTheReload() throws Exception {
        storeVersionOne();
        http.respond(MATCH_URL, matchBody()).hold(MATCH_URL);
        CompletableFuture<Throwable> failure = new CompletableFuture<>();
        Thread request = new Thread(() -> {
            try {
                expand();
                failure.complete(null);
            } catch (Throwable t) {
                failure.complete(t);
            }
        });
        request.setDaemon(true);
        request.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (http.requests().isEmpty() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }

        endpoint.handle("POST", List.of("summoner", "cancel"), Map.of(), new byte[0]);

        ApiException e = (ApiException) failure.get(5, TimeUnit.SECONDS);
        assertEquals(409, e.status());
        assertFalse(storedIsDetailed());
    }

    @Test
    void nameClickDoesNotReloadTheMatch() throws Exception {
        storeVersionOne();
        String account = "https://europe.api.riotgames.com/riot/account/v1/accounts/by-puuid/p0";
        http.respond(account, "{\"gameName\":\"Name\",\"tagLine\":\"EUW\"}");

        JsonNode answer = Json.MAPPER.valueToTree(get("player", "0"));

        assertEquals("Name#EUW", answer.path("riotId").asText());
        assertEquals(List.of(account), http.requests());
    }

    @Test
    void timelineIsLoadedOnceAndThenServedWithoutKey() throws Exception {
        http.respond(TIMELINE_URL, """
                {"metadata":{"participants":["p0"]},"info":{"participants":[{"participantId":1,"puuid":"p0"}],
                 "frames":[{"timestamp":0,"participantFrames":{"1":{"totalGold":500}},"events":[]}]}}""");

        MatchDetails.Timeline view = (MatchDetails.Timeline) get("timeline");
        assertEquals(List.of(500), view.players().get(0).gold());
        settings.setRiotEnabled(false);

        assertEquals(view, get("timeline"));
        assertEquals(List.of(TIMELINE_URL), http.requests());
    }

    @Test
    void missingTimelineIsReported() {
        ApiException missing = assertThrows(ApiException.class, () -> get("timeline"));
        assertEquals(404, missing.status());
        assertEquals("Riot hat für dieses Match keine Timeline.", missing.getMessage());

        settings.setRiotEnabled(false);
        assertEquals(412, assertThrows(ApiException.class, () -> get("timeline")).status());
    }
}
