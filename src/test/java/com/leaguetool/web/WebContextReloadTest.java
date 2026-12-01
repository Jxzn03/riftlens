package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.calc.ItemPassives;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.GameData;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.data.wiki.WikiTestPages;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.testutil.Fixtures;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ladevorgänge des {@link WebContext}: Reihenfolge, Snapshot und Wiki-Abgleich ohne Warten. */
class WebContextReloadTest {

    private static final String BASE = "https://dd.test";
    private static final String OLD = "16.22.1";
    private static final String NEW = "16.23.1";
    private static final String ZHONYA = "Zhonya's Hourglass";

    @TempDir
    Path home;

    private final List<WebContext> contexts = new ArrayList<>();
    private AppSettings settings;
    private FakeHttpFetcher fake;

    @BeforeEach
    void setUp() throws Exception {
        settings = AppSettings.load(home);
        settings.setWikiEnabled(false);
        settings.setLolalyticsEnabled(false);
        settings.setOffline(false);
        settings.save();
        fake = new FakeHttpFetcher().respond(BASE + "/api/versions.json", "[\"" + OLD + "\"]");
        serve(OLD);
    }

    @AfterEach
    void tearDown() {
        for (WebContext ctx : contexts) {
            try {
                ctx.awaitData();
            } catch (RuntimeException e) {
                // nur aufräumen
            }
            ctx.close();
        }
        ItemPassives.install(ItemPassives.baseline());
    }

    private void serve(String patch) {
        String data = BASE + "/cdn/" + patch + "/data/en_US/";
        fake.respond(data + "champion.json", Fixtures.read("ddragon/champion.json"))
                .respond(data + "item.json", Fixtures.read("ddragon/item.json"))
                .respond(data + "runesReforged.json", Fixtures.read("ddragon/runesReforged.json"))
                .respond(data + "summoner.json", Fixtures.read("ddragon/summoner.json"));
    }

    private WebContext context() {
        WebContext ctx = new WebContext(settings, fake, BASE);
        contexts.add(ctx);
        return ctx;
    }

    private static void waitFor(BooleanSupplier condition, String what) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("Zeitüberschreitung: " + what);
            }
            Thread.sleep(10);
        }
    }

    private JsonNode bootstrap(WebContext ctx) throws Exception {
        return Json.MAPPER.readTree(ctx.awaitSnapshot().bootstrap().get(10, TimeUnit.SECONDS));
    }

    @Test
    void overtakenReloadChangesNothingAndFollowsTheNewestOne() throws Exception {
        String heldItems = BASE + "/cdn/" + OLD + "/data/en_US/item.json";
        CountDownLatch latch = fake.hold(heldItems);
        WebContext ctx = context();
        CompletableFuture<GameData> first = ctx.reload();
        waitFor(() -> fake.requests().contains(heldItems), "erster Lauf hängt in item.json");

        // Währenddessen erscheint ein neuer Patch (z. B. nach dem Umschalten auf online) und es wird neu geladen.
        serve(NEW);
        fake.respond(BASE + "/api/versions.json", "[\"" + NEW + "\",\"" + OLD + "\"]");
        CompletableFuture<GameData> second = ctx.reload();
        latch.countDown();

        assertEquals(NEW, second.get(10, TimeUnit.SECONDS).patch());
        assertEquals(NEW, first.get(10, TimeUnit.SECONDS).patch(), "der überholte Lauf endet mit dem neuesten Stand");
        assertEquals(NEW, ctx.itemPassives().latest().patch(), "Item-Passiven nicht vom überholten Lauf");
        assertEquals(NEW, ctx.runeEffects().latest().patch(), "Runenwerte nicht vom überholten Lauf");
        assertEquals(1, ctx.dataVersion(), "nur der neueste Lauf setzt einen Datenstand");
        JsonNode boot = bootstrap(ctx);
        assertEquals(NEW, boot.path("patch").asText());
        assertEquals(ctx.dataVersion(), boot.path("version").asInt());
        assertEquals(NEW, boot.path("itemPassives").path("patch").asText());
    }

    @Test
    void simultaneousFirstAccessesStartOnlyOneLoad() throws Exception {
        WebContext ctx = context();
        int threads = 16;
        java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(threads);
        List<CompletableFuture<GameData>> results = new ArrayList<>();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                results.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        start.await(10, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    return ctx.awaitData();
                }, pool));
            }
            for (CompletableFuture<GameData> result : results) {
                assertEquals(OLD, result.get(10, TimeUnit.SECONDS).patch());
            }
        }
        assertEquals(1, fake.requests().stream().filter((BASE + "/api/versions.json")::equals).count(),
                "ein einziger Ladevorgang fragt die Versionen einmal ab");
        assertEquals(1, ctx.dataVersion());
    }

    @Test
    void snapshotKeepsDataVersionAndReportsTogether() throws Exception {
        WebContext ctx = context();
        ctx.reload().join();
        ctx.reload().join();
        WebContext.Snapshot s = ctx.awaitSnapshot();
        assertEquals(2, s.version());
        JsonNode boot = bootstrap(ctx);
        assertEquals(s.version(), boot.path("version").asInt());
        assertEquals(s.data().patch(), boot.path("patch").asText());
        assertEquals(s.passives().patch(), boot.path("itemPassives").path("patch").asText());
    }

    // ------------------------------------------------------------------ Wiki-Stand der Item-Passiven (ItemData)

    private String itemDataUrl() {
        return new WikiClient(fake, new FileCache(settings.cacheDir())).queryUrl(List.of("Module:ItemData/data"));
    }

    /** Wiki-Modul mit einer Passive für Zhonya's Hourglass (in Data Dragon ohne auswertbaren Wert). */
    private void wikiSays(int percent) throws Exception {
        String lua = "return { [\"" + ZHONYA +"\"] = { [\"id\"] = 3157, [\"effects\"] = { [\"pass\"] = { "
                + "[\"name\"] = \"Test Passive\", [\"description\"] = \"Increases AP by " + percent + "%.\" } } } }";
        fake.respond(itemDataUrl(), WikiTestPages.queryResponse("Module:ItemData/data", lua));
    }

    private long itemDataRequests() {
        return fake.requests().stream().filter(itemDataUrl()::equals).count();
    }

    private void ageItemData() throws Exception {
        Path file = new FileCache(settings.cacheDir()).pathFor(FileCache.GLOBAL, "wiki/itemdata.json");
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(2))));
    }

    private static double zhonyaValue(JsonNode boot) {
        for (JsonNode item : boot.path("items")) {
            if (item.path("id").asInt() == 3157) {
                return item.path("passives").path(0).path("value").asDouble(-1);
            }
        }
        return -1;
    }

    @Test
    void outdatedWikiItemDataDoesNotDelayLoadingAndIsRefreshedOnceInTheBackground() throws Exception {
        settings.setWikiEnabled(true);
        wikiSays(30);
        WebContext start = context();
        start.reload().get(10, TimeUnit.SECONDS);
        assertEquals(30, zhonyaValue(bootstrap(start)));
        assertEquals(1, itemDataRequests());

        // Nächster Tag, derselbe Patch: Das Wiki hat einen neuen Wert und antwortet langsam.
        ageItemData();
        wikiSays(35);
        CountDownLatch wikiAnswers = fake.hold(itemDataUrl());
        WebContext ctx = context();
        List<Object> events = Collections.synchronizedList(new ArrayList<>());
        ctx.setEvents((name, data) -> {
            if ("data-changed".equals(name)) {
                events.add(data);
            }
        });
        GameData data = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> ctx.reload().get(),
                "Laden wartet nicht auf das Wiki");
        assertEquals(OLD, data.patch());
        assertEquals(30, zhonyaValue(bootstrap(ctx)), "bis zur Erneuerung gilt der vorhandene Stand");
        assertEquals(1, ctx.dataVersion());

        wikiAnswers.countDown();
        waitFor(() -> ctx.dataVersion() == 2, "neuer Datenstand nach der Erneuerung");
        assertEquals(35, zhonyaValue(bootstrap(ctx)));
        assertEquals(2, bootstrap(ctx).path("version").asInt());
        assertTrue(ctx.awaitSnapshot().passives().changes().stream().anyMatch(c -> c.contains("30 % → 35 %")),
                ctx.awaitSnapshot().passives().changes().toString());
        assertEquals(2, itemDataRequests(), "genau ein Abruf für die Erneuerung");
        waitFor(() -> events.size() == 2, "zwei data-changed");

        // Danach ist der Stand frisch: erneutes Laden ohne Abruf und ohne weiteren Wechsel im Ergebnis.
        ctx.reload().get(10, TimeUnit.SECONDS);
        assertEquals(35, zhonyaValue(bootstrap(ctx)));
        assertEquals(2, itemDataRequests());
    }

    @Test
    void patchChangeStillLoadsTheWikiStateBeforeTheData() throws Exception {
        settings.setWikiEnabled(true);
        wikiSays(30);
        WebContext start = context();
        start.reload().get(10, TimeUnit.SECONDS);

        // Neuer Patch: Der Abgleich wartet wie bisher auf das Wiki (Werte ändern sich mit dem Patch).
        serve(NEW);
        fake.respond(BASE + "/api/versions.json", "[\"" + NEW + "\",\"" + OLD + "\"]");
        wikiSays(35);
        WebContext ctx = context();
        ctx.reload().get(10, TimeUnit.SECONDS);
        assertEquals(35, zhonyaValue(bootstrap(ctx)));
        assertEquals(2, itemDataRequests());
        assertFalse(ctx.awaitSnapshot().passives().changes().isEmpty());
    }
}
