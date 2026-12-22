package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.data.lolalytics.LolalyticsPages;
import com.leaguetool.data.lolalytics.LolalyticsUrls;
import com.leaguetool.testutil.Await;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lolalytics-Statistiken über HTTP, mit Testseiten statt echter Abrufe. */
class StatsEndpointTest extends WebServerTestBase {

    private static final String TIER_LIST = LolalyticsUrls.tierList("emerald_plus", "all");
    private static final String MID_TIER_LIST = LolalyticsUrls.tierList("emerald_plus", "middle");
    private static final String AHRI_BUILD = LolalyticsUrls.build("ahri", "emerald_plus", "middle");

    /** Lässt einen Cache-Eintrag zwei Tage alt aussehen. */
    private Path age(String key) throws IOException {
        Path file = settings.cacheDir().resolve("_global").resolve(key);
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(2))));
        return file;
    }

    private static boolean isOld(Path file) throws IOException {
        return Files.getLastModifiedTime(file).toInstant().isBefore(Instant.now().minus(Duration.ofDays(1)));
    }

    @Test
    void lolalyticsSourceDeliversAllChampionsAndReport() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(TIER_LIST, LolalyticsPages.tierList());
        fake.respond(AHRI_BUILD, LolalyticsPages.build());

        HttpResponse<String> champions = get("/api/stats/champions");
        assertEquals(200, champions.statusCode(), champions.body());
        JsonNode ahri = json.readTree(champions.body()).path("103");
        assertEquals("S", ahri.path("tier").asText());
        assertEquals("Mid", ahri.path("lane").asText());
        assertEquals(579_664, ahri.path("games").asInt());
        assertEquals(0.5311, ahri.path("winRate").asDouble(), 1e-9);
        assertEquals(14, ahri.path("pbi").asInt());
        assertFalse(ahri.has("delta"), "Delta ist bewusst nicht Teil der Daten");

        JsonNode meta = getJson("/api/stats/meta");
        assertEquals(57_802_290L, meta.path("analysed").asLong());
        assertEquals(1, fake.requests().stream().filter(TIER_LIST::equals).count(), "Liste nur einmal abrufen");

        HttpResponse<String> report = get("/api/stats/report/103");
        assertEquals(200, report.statusCode(), report.body());
        JsonNode r = json.readTree(report.body());
        assertEquals(579_664, r.path("games").asInt());
        assertEquals(List.of(3118, 3020, 4645), integers(r.path("coreBuilds").path("lines").path(0).path("key")));
        JsonNode mostPlayed = r.path("coreBuilds").path("mostPlayed");
        assertEquals(3, mostPlayed.path("key").size(), "Meistgespielter Core-Build mit 3 Items");
        for (JsonNode line : r.path("coreBuilds").path("lines")) {
            assertTrue(mostPlayed.path("games").asInt() >= line.path("games").asInt(), "mostPlayed hat die meisten Spiele");
        }
        assertEquals("Q", r.path("skillOrders").path("lines").path(0).path("key").path(0).asText());
        assertEquals(List.of("W", "Q", "E", "Q", "Q", "R", "Q", "E", "Q", "E", "R", "E", "E", "W", "W", "R", "W", "W"),
                strings(r.path("skillPath")),
                "Level 1–15 aus der kompletten Skillung, 16–18 abgeleitet");
        assertEquals(15, r.path("skillPathMeasured").asInt());
        JsonNode counters = r.path("counters");
        assertEquals("Mid", counters.path("lane").asText(), "ohne Rollenfilter gilt die Hauptlane");
        assertEquals(2899, counters.path("minGames").asInt(), "0,5 % der Spiele des Champions (Ranglisten bleiben bei 1 %)");
        assertTrue(counters.path("best").isArray(), "Sicht des Gegners: beste Picks gegen den Champion");
        assertTrue(counters.path("worst").isArray());
        assertTrue(counters.path("delta").isArray());
        JsonNode lateItems = r.path("lateItems");
        assertEquals(2, lateItems.size(), "Core-Item und zu seltene Items fallen weg (lateItems)");
        assertEquals(3157, lateItems.path(0).path("item").asInt());
        // Platz 3: 119 752 Spiele in Minute 27, Platz 4: 105 612 in Minute 31, Platz 5: 8 924 in Minute 34.
        assertEquals(29, r.path("lateItemsMinute").asInt(), "Kaufminute über Platz 3–5, nach Spielen gewichtet");
        assertFalse(lateItems.path(0).has("minute"), "nicht je Item (Nutzerwunsch)");
        assertEquals(3089, lateItems.path(1).path("item").asInt());
        assertEquals(45_562 + 8_924, lateItems.path(1).path("games").asInt(), "lateItems: Spiele über alle Plätze");
        JsonNode first = r.path("firstItems");
        assertFalse(first.path("derived").asBoolean(), "Itemplatz 1 kommt von der Seite");
        assertEquals(3118, first.path("lines").path(0).path("key").path(0).asInt());
        assertEquals(3, first.path("lines").size(), "alle Einträge der Seite");
        assertEquals(3041, first.path("lines").path(2).path("key").path(0).asInt(), "Mejai's trotz bester Winrate am Ende");
        assertTrue(first.path("lines").path(2).path("snowball").asBoolean());
        assertFalse(first.path("lines").path(0).has("snowball"));
        JsonNode second = r.path("secondItems");
        assertTrue(second.path("derived").asBoolean(), "ohne Itemplatz 2 aus den Core-Builds");
        assertEquals(4645, second.path("lines").path(0).path("key").path(0).asInt(), "Boots (3020) zählen nicht als Item");
        assertEquals(102_489, second.path("lines").path(0).path("games").asInt());
        assertEquals(5, lateItems.path(1).path("slots").path(1).path("slot").asInt(), "lateItems: Aufteilung je Platz");
    }

    @Test
    void reportWithoutRoleSharesTheEntryOfTheMainLane() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(TIER_LIST, LolalyticsPages.tierList());
        fake.respond(MID_TIER_LIST, LolalyticsPages.tierList());
        fake.respond(AHRI_BUILD, LolalyticsPages.build());

        // Ohne Rolle wird die Hauptlane laut Liste (Mid) mit Lane abgefragt, nie die Seite ohne Lane.
        String auto = get("/api/stats/report/103").body();
        assertTrue(fake.requests().stream().noneMatch(u -> u.contains("/build/") && !u.contains("&lane=")), fake.requests().toString());
        // Dieselbe Rolle von Hand (wie im Draft): derselbe Cache-Eintrag, kein zweiter Abruf der Seite.
        String chosen = get("/api/stats/report/103?role=MIDDLE").body();
        assertEquals(1, fake.requests().stream().filter(AHRI_BUILD::equals).count());
        assertEquals(json.readTree(auto).path("games"), json.readTree(chosen).path("games"));
    }

    @Test
    void strengthIsOnlyDeliveredWithRoleFilterAndSufficientLaneShare() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(TIER_LIST, LolalyticsPages.tierList());
        fake.respond(MID_TIER_LIST, LolalyticsPages.tierList());

        JsonNode all = getJson("/api/stats/champions");
        assertTrue(all.path("103").path("strength").isNull(), "ohne Rollenfilter kein Wert");

        JsonNode mid = getJson("/api/stats/champions?role=MIDDLE");
        assertTrue(mid.path("103").path("strength").isNumber());
        assertTrue(mid.path("1").path("strength").isNumber(), "30 % auf der Rolle reichen");
        assertTrue(mid.path("222").path("strength").isNull(), "0,19 % auf der Rolle reichen nicht");
    }

    @Test
    void lolalyticsTierDefaultsToEmeraldAndCanBeDiamond() throws Exception {
        settings.setLolalyticsEnabled(true);
        String emerald = TIER_LIST;
        String diamond = LolalyticsUrls.tierList("diamond_plus", "all");
        fake.respond(emerald, LolalyticsPages.tierList());
        fake.respond(diamond, LolalyticsPages.tierList());

        assertEquals(200, get("/api/stats/champions").statusCode());
        assertTrue(fake.requests().contains(emerald), "ohne Angabe gilt Emerald+");
        assertFalse(fake.requests().contains(diamond));

        assertEquals(200, get("/api/stats/champions?laTier=diamond_plus").statusCode());
        assertTrue(fake.requests().contains(diamond));

        int before = fake.requests().size();
        assertEquals(200, get("/api/stats/champions?laTier=unbekannt").statusCode());
        assertEquals(before, fake.requests().size(), "unbekannte Werte fallen auf den gecachten Standard zurück");
    }

    @Test
    void pairingsFetchTheTeamValuesOnceForTheMainLane() throws Exception {
        settings.setLolalyticsEnabled(true);
        String team = LolalyticsUrls.team("ahri", "emerald_plus", "middle");
        fake.respond(TIER_LIST, LolalyticsPages.tierList());
        fake.respond(team, LolalyticsPages.team(777, 52.69, 1_000_000));

        HttpResponse<String> response = get("/api/stats/pairings/103?period=patch");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode p = json.readTree(response.body());
        assertEquals("Mid", p.path("lane").asText(), "ohne Rolle die Hauptlane");
        assertEquals("jungle", p.path("defaultLane").asText());
        assertEquals(2899, p.path("minGames").asInt(), "0,5 % der 579 664 Spiele auf der Hauptlane");
        assertEquals(List.of("top", "jungle", "bottom", "support"),
                strings(p.path("lanes").findValues("lane")));
        JsonNode top = p.path("lanes").path(0);
        assertEquals(777, top.path("best").path(0).path("champion").asInt());
        assertEquals(-0.0033, top.path("best").path(0).path("delta2").asDouble(), 1e-9);
        assertTrue(top.path("best").path(0).path("duo").isNumber());

        get("/api/stats/pairings/103?role=MIDDLE");
        assertEquals(1, fake.requests().stream().filter(team::equals).count(), "Team-Werte kommen beim zweiten Mal aus dem Cache");
        assertTrue(fake.requests().stream().noneMatch(u -> u.contains("/build/")), "keine Build-Seite für die Pairings");
    }

    @Test
    void cachedOnlyReportNeverFetches() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(TIER_LIST, LolalyticsPages.tierList());
        fake.respond(AHRI_BUILD, LolalyticsPages.build());

        // Leerer Cache: keine Antwort aus dem Cache und kein Abruf, weder Liste noch Seite.
        HttpResponse<String> empty = get("/api/stats/report/103?cachedOnly=1");
        assertEquals(200, empty.statusCode(), empty.body());
        assertFalse(json.readTree(empty.body()).path("cached").asBoolean(true));
        assertTrue(fake.requests().stream().noneMatch(u -> u.contains("lolalytics")), "kein Lolalytics-Abruf");

        // Nur die Liste im Cache (Champions-Liste geladen): die Seite fehlt weiter, es wird nichts abgerufen.
        get("/api/stats/champions");
        int afterList = fake.requests().size();
        JsonNode listOnly = getJson("/api/stats/report/103?cachedOnly=1");
        assertFalse(listOnly.path("cached").asBoolean(true));
        assertEquals("Mid", listOnly.path("lane").asText(), "Rollen-Fallback: Hauptlane aus der gecachten Liste");
        assertEquals(afterList, fake.requests().size());
        assertFalse(fake.requests().contains(AHRI_BUILD));

        // Nach dem normalen Abruf liefert die Cache-Variante denselben Report ohne weiteren Abruf.
        String normal = get("/api/stats/report/103").body();
        int afterReport = fake.requests().size();
        assertEquals(json.readTree(normal), getJson("/api/stats/report/103?cachedOnly=1"));
        assertEquals(afterReport, fake.requests().size());
    }

    @Test
    void cachedOnlyLaneFallbackUsesOutdatedListWithoutRefresh() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(TIER_LIST, LolalyticsPages.tierList());
        get("/api/stats/champions");
        int afterList = fake.requests().size();
        age("lolalytics/full_v4_emerald_plus_all_30d.json");

        JsonNode r = getJson("/api/stats/report/103?cachedOnly=1");
        assertFalse(r.path("cached").asBoolean(true));
        assertEquals("Mid", r.path("lane").asText(), "Hauptlane aus der veralteten Liste");
        Thread.sleep(300);
        assertEquals(afterList, fake.requests().size(), "kein Abruf, keine Erneuerung im Hintergrund");
    }

    @Test
    void outdatedThirtyDayStatisticsShowAtOnceAndRefreshOnceInTheBackground() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(TIER_LIST, LolalyticsPages.tierList());
        fake.respond(AHRI_BUILD, LolalyticsPages.build());
        String fresh = get("/api/stats/report/103").body();
        Path listFile = age("lolalytics/full_v4_emerald_plus_all_30d.json");
        Path buildFile = age("lolalytics/build_v4_ahri_emerald_plus_middle_30d.json");

        // Abrufe angehalten: Müsste die Anfrage auf sie warten, liefe sie in die Zeitgrenze.
        CountDownLatch releaseList = fake.hold(TIER_LIST);
        CountDownLatch releaseBuild = fake.hold(AHRI_BUILD);
        try {
            HttpResponse<String> report = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> get("/api/stats/report/103"));
            assertEquals(200, report.statusCode(), report.body());
            ObjectNode shown = (ObjectNode) json.readTree(report.body());
            assertTrue(shown.remove("outdated").asBoolean(), "Hinweis, dass neue Werte folgen");
            assertFalse(json.readTree(fresh).has("outdated"));
            assertEquals(json.readTree(fresh), shown, "alte Werte sofort");
        } finally {
            releaseList.countDown();
            releaseBuild.countDown();
        }

        // Danach erneuert der Hintergrund jeden Eintrag genau einmal, mit der üblichen Drosselung.
        Await.until("Liste erneuert", () -> !isOld(listFile));
        Await.until("Seite erneuert", () -> !isOld(buildFile));
        assertEquals(2, fake.requests().stream().filter(TIER_LIST::equals).count());
        assertEquals(2, fake.requests().stream().filter(AHRI_BUILD::equals).count());
    }

    @Test
    void disabledLolalyticsIsReported() throws Exception {
        assertEquals(412, get("/api/stats/champions").statusCode());
    }
}
