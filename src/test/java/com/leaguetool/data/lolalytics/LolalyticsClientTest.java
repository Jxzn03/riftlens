package com.leaguetool.data.lolalytics;

import com.leaguetool.cache.FileCache;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.data.lolalytics.LolalyticsClient.Read;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.Await;
import com.leaguetool.testutil.FakeHttpFetcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LolalyticsClientTest {

    private static final Duration INTERVAL = Duration.ofMillis(400);

    @TempDir
    Path tmp;

    private static String buildUrl(String slug) {
        return "https://lolalytics.com/lol/" + slug + "/build/?tier=emerald_plus&patch=30";
    }

    @Test
    void waitingRequestGoesBeforeAPendingBackgroundRefreshWithTheSameSpacing() throws Exception {
        List<Long> starts = new ArrayList<>();
        FakeHttpFetcher fake = new FakeHttpFetcher();
        for (String slug : List.of("ahri", "zed", "lux")) {
            fake.respond(buildUrl(slug), LolalyticsPages.build());
        }
        // Zeitpunkt jedes Abrufs mitschreiben, um den Mindestabstand zu prüfen.
        HttpFetcher timed = (url, headers) -> {
            synchronized (starts) {
                starts.add(System.nanoTime());
            }
            return fake.get(url, headers);
        };
        FileCache cache = new FileCache(tmp);
        LolalyticsClient client = new LolalyticsClient(timed, cache, INTERVAL);

        // Zed liegt veraltet im Cache, Ahri wird gerade abgerufen (belegt den Platz der Drosselung).
        client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.FETCH);
        Files.setLastModifiedTime(cache.pathFor(FileCache.GLOBAL, "lolalytics/build_v4_zed_emerald_plus_main_30d.json"),
                FileTime.from(Instant.now().minus(Duration.ofDays(2))));
        Thread.sleep(INTERVAL.toMillis() + 50);
        client.build("ahri", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.FETCH);

        // Der alte Eintrag kommt sofort, seine Erneuerung wartet auf den nächsten Platz.
        client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.STALE_THEN_REFRESH);
        // Die Erneuerung wartet jetzt schon in der Drosselung (der Platz wird erst 400 ms nach Ahri frei).
        Thread.sleep(150);
        // Lux braucht jemand jetzt: bekommt den nächsten Platz vor der Erneuerung.
        client.build("lux", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.FETCH);

        Await.until("Zed erneuert", () -> fake.requests().stream().filter(buildUrl("zed")::equals).count() >= 2);
        Thread.sleep(100);
        assertEquals(List.of(buildUrl("zed"), buildUrl("ahri"), buildUrl("lux"), buildUrl("zed")), fake.requests());
        synchronized (starts) {
            for (int i = 1; i < starts.size(); i++) {
                long gapMs = (starts.get(i) - starts.get(i - 1)) / 1_000_000;
                assertTrue(gapMs >= INTERVAL.toMillis() - 5, "Abstand " + i + ": " + gapMs + " ms");
            }
        }
    }

    @Test
    void staleEntryIsReturnedAtOnceWhileAnotherRequestIsThrottled() throws Exception {
        Duration interval = Duration.ofMillis(1000);
        List<Long> starts = new ArrayList<>();
        FakeHttpFetcher fake = new FakeHttpFetcher();
        for (String slug : List.of("ahri", "zed")) {
            fake.respond(buildUrl(slug), LolalyticsPages.build());
        }
        HttpFetcher timed = (url, headers) -> {
            synchronized (starts) {
                starts.add(System.nanoTime());
            }
            return fake.get(url, headers);
        };
        FileCache cache = new FileCache(tmp);
        LolalyticsClient client = new LolalyticsClient(timed, cache, interval);
        client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.FETCH);
        Files.setLastModifiedTime(cache.pathFor(FileCache.GLOBAL, "lolalytics/build_v4_zed_emerald_plus_main_30d.json"),
                FileTime.from(Instant.now().minus(Duration.ofDays(2))));

        // Ahri wartet in der Drosselung auf den nächsten Platz (eine Sekunde nach Zed).
        Thread waiting = Thread.ofPlatform().daemon().start(() -> {
            try {
                client.build("ahri", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.FETCH);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        // Drosselung und Einplanung nutzen nicht den Monitor des Clients: Auch wenn ihn jemand hält, wartet keiner.
        CountDownLatch held = new CountDownLatch(1);
        Thread holder = Thread.ofPlatform().daemon().start(() -> {
            synchronized (client) {
                held.countDown();
                try {
                    Thread.sleep(interval.toMillis() * 2);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        held.await();
        Thread.sleep(100);

        long before = System.nanoTime();
        assertTrue(client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.STALE_THEN_REFRESH) != null);
        long tookMs = (System.nanoTime() - before) / 1_000_000;
        assertTrue(tookMs < interval.toMillis() / 2, "veralteter Eintrag kam erst nach " + tookMs + " ms");

        waiting.join(10_000);
        Await.until("dritter Abruf", () -> fake.requests().size() >= 3);
        holder.interrupt();
        // Abrufzahl und Abstand bleiben: Zed, Ahri (wartend), dann die Erneuerung von Zed.
        assertEquals(List.of(buildUrl("zed"), buildUrl("ahri"), buildUrl("zed")), fake.requests());
        synchronized (starts) {
            for (int i = 1; i < starts.size(); i++) {
                long gapMs = (starts.get(i) - starts.get(i - 1)) / 1_000_000;
                assertTrue(gapMs >= interval.toMillis() - 5, "Abstand " + i + ": " + gapMs + " ms");
            }
        }
    }

    @Test
    void buildEntriesFromBeforeTheItemSlotFormatCountAsStale() throws Exception {
        FakeHttpFetcher fake = new FakeHttpFetcher().respond(buildUrl("zed"), LolalyticsPages.build());
        FileCache cache = new FileCache(tmp);
        LolalyticsClient client = new LolalyticsClient(fake, cache, INTERVAL);
        client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.FETCH);
        Path file = cache.pathFor(FileCache.GLOBAL, "lolalytics/build_v4_zed_emerald_plus_main_30d.json");
        assertTrue(client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.CACHED_FRESH) != null, "neuer Eintrag ist frisch");

        Files.setLastModifiedTime(file, FileTime.from(LolalyticsClient.BUILD_FORMAT_SINCE.minusSeconds(60)));
        assertNull(client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.CACHED_FRESH),
                "Eintrag ohne Itemplätze 1–2 gilt als veraltet");
        assertTrue(client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.CACHED_THEN_REFRESH) != null,
                "mit staleOk weiter sofort sichtbar");
    }

    @Test
    void backgroundRefreshNeverBlocksAWaitingRequestForTheSameEntry() throws Exception {
        FakeHttpFetcher fake = new FakeHttpFetcher().respond(buildUrl("zed"), LolalyticsPages.build());
        FileCache cache = new FileCache(tmp);
        LolalyticsClient client = new LolalyticsClient(fake, cache, INTERVAL);
        client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.FETCH);
        Path file = cache.pathFor(FileCache.GLOBAL, "lolalytics/build_v4_zed_emerald_plus_main_30d.json");
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(2))));

        // Erneuerung angestoßen, dann derselbe Eintrag ohne alte Werte: höchstens ein weiterer Abruf.
        client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.STALE_THEN_REFRESH);
        client.build("zed", LolalyticsSegment.global("emerald_plus"), LolalyticsLane.MAIN, LolalyticsPeriod.LAST_30_DAYS, Read.FETCH);
        Thread.sleep(INTERVAL.toMillis() * 3);
        assertEquals(2, fake.requests().size(), "der Eintrag wird nur einmal erneuert");
        assertTrue(Files.getLastModifiedTime(file).toInstant().isAfter(Instant.now().minusSeconds(60)));
    }

    @Test
    void pruneRemovesOldFormatsAndEntriesOlderThanThirtyDaysWithoutFetching() throws Exception {
        FakeHttpFetcher fake = new FakeHttpFetcher();
        FileCache cache = new FileCache(tmp);
        LolalyticsClient client = new LolalyticsClient(fake, cache, INTERVAL);
        Instant now = Instant.now();
        List<String> keep = List.of("build_v4_ahri_emerald_plus_middle_30d.json", "full_v4_emerald_plus_all_30d.json",
                "team_v2_ahri_emerald_plus_middle_30d.json");
        List<String> oldFormats = List.of("build_v3_ahri_all_middle_30d.json", "team_v1_ahri_emerald_plus_middle_30d.json", "build_ahri_emerald_plus_middle.json",
                "full_emerald_plus_all.json", "tierlist_emerald_plus_all.html");
        for (String name : concat(keep, oldFormats)) {
            cache.writeText(FileCache.GLOBAL, "lolalytics/" + name, "{}");
        }
        String expired = "build_v4_zed_emerald_plus_top_30d.json";
        cache.writeText(FileCache.GLOBAL, "lolalytics/" + expired, "{}");
        Files.setLastModifiedTime(cache.pathFor(FileCache.GLOBAL, "lolalytics/" + expired),
                FileTime.from(now.minus(LolalyticsClient.CACHE_RETENTION).minusSeconds(60)));
        // Knapp innerhalb der 30 Tage: bleibt (veraltet, aber Rückfall ohne Netz).
        Files.setLastModifiedTime(cache.pathFor(FileCache.GLOBAL, "lolalytics/" + keep.get(0)),
                FileTime.from(now.minus(LolalyticsClient.CACHE_RETENTION).plusSeconds(3600)));
        cache.writeText(FileCache.GLOBAL, "wiki/x.json", "{}");

        assertEquals(oldFormats.size() + 1, client.pruneCache(now));
        assertEquals(keep.stream().sorted().toList(),
                cache.list(FileCache.GLOBAL, "lolalytics").stream().sorted().toList());
        assertTrue(cache.contains(FileCache.GLOBAL, "wiki/x.json"), "andere Ordner bleiben");
        assertEquals(List.of(), fake.requests(), "kein Abruf");
        assertEquals(0, client.pruneCache(now));
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    @Test
    void lanesAreTheFiveRoles() {
        assertTrue(LolalyticsClient.isLane("middle"));
        assertTrue(LolalyticsClient.isLane("support"));
        assertFalse(LolalyticsClient.isLane("all"));
        assertFalse(LolalyticsClient.isLane(""));
        assertFalse(LolalyticsClient.isLane(null));
    }

    /** URLs und Cache-Schlüssel je Lane-Variante: Eine Änderung verwürfe den Cache und fragte andere Seiten ab. */
    @Test
    void everyLaneVariantKeepsItsUrlAndCacheKey() throws IOException {
        String base = "https://lolalytics.com/lol/";
        String tier = "?tier=emerald_plus";
        List<String> urls = List.of(
                base + "tierlist/" + tier + "&lane=all&patch=30",
                base + "tierlist/" + tier + "&lane=support&patch=30",
                base + "ahri/build/" + tier + "&patch=30",
                base + "ahri/build/" + tier + "&lane=bottom&patch=30",
                base + "ahri/vs/zed/build/" + tier + "&lane=middle&vslane=jungle&patch=30",
                "https://a1.lolalytics.com/mega/?ep=build-team&v=1&patch=30&c=ahri&lane=top&tier=emerald_plus"
                        + "&queue=ranked&region=all");
        FakeHttpFetcher fake = new FakeHttpFetcher()
                .respond(urls.get(0), LolalyticsPages.tierList())
                .respond(urls.get(1), LolalyticsPages.tierList())
                .respond(urls.get(2), LolalyticsPages.build())
                .respond(urls.get(3), LolalyticsPages.build())
                .respond(urls.get(4), LolalyticsPages.matchup(238))
                .respond(urls.get(5), LolalyticsPages.team(777, 52.69, 10_694));
        FileCache cache = new FileCache(tmp);
        LolalyticsClient client = new LolalyticsClient(fake, cache, Duration.ZERO);
        LolalyticsSegment segment = LolalyticsSegment.global("emerald_plus");
        LolalyticsPeriod days = LolalyticsPeriod.LAST_30_DAYS;

        client.fullTierList(segment, LolalyticsLane.ALL, days, Read.FETCH);
        client.fullTierList(segment, LolalyticsLane.of(Role.UTILITY), days, Read.FETCH);
        client.build("ahri", segment, LolalyticsLane.MAIN, days, Read.FETCH);
        client.build("ahri", segment, LolalyticsLane.of(Role.BOTTOM), days, Read.FETCH);
        client.matchup("ahri", "zed", segment, LolalyticsLane.of(Role.MIDDLE), LolalyticsLane.of(Role.JUNGLE), Read.FETCH);
        client.teammates("ahri", segment, LolalyticsLane.of(Role.TOP), Read.FETCH);

        assertEquals(urls, fake.requests());
        for (String key : List.of("full_v4_emerald_plus_all_30d", "full_v4_emerald_plus_support_30d",
                "build_v4_ahri_emerald_plus_main_30d", "build_v4_ahri_emerald_plus_bottom_30d",
                "vs_v1_ahri_middle_zed_jungle_emerald_plus_30d", "team_v2_ahri_emerald_plus_top_30d")) {
            assertTrue(cache.lastModified(FileCache.GLOBAL, "lolalytics/" + key + ".json").isPresent(), key);
        }
    }

    @Test
    void matchupPageIsRequestedOnceAndCached() throws IOException {
        FakeHttpFetcher fake = new FakeHttpFetcher();
        String url = "https://lolalytics.com/lol/ahri/vs/kassadin/build/?tier=emerald_plus&lane=middle&vslane=middle&patch=30";
        fake.respond(url, LolalyticsPages.matchup(38));
        LolalyticsClient client = new LolalyticsClient(fake, new FileCache(tmp), Duration.ZERO);
        LolalyticsSegment segment = LolalyticsSegment.global("emerald_plus");
        assertNull(client.matchup("ahri", "kassadin", segment, LolalyticsLane.MIDDLE, LolalyticsLane.MIDDLE, Read.CACHED_FRESH));
        assertEquals(579_664, client.matchup("ahri", "kassadin", segment, LolalyticsLane.MIDDLE, LolalyticsLane.MIDDLE, Read.FETCH).games());
        client.matchup("ahri", "kassadin", segment, LolalyticsLane.MIDDLE, LolalyticsLane.MIDDLE, Read.FETCH);
        assertEquals(List.of(url), fake.requests());
    }
}
