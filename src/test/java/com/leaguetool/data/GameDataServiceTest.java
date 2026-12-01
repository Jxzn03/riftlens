package com.leaguetool.data;

import com.leaguetool.cache.FileCache;
import com.leaguetool.data.ddragon.DDragonClient;
import com.leaguetool.model.ChampionDetail;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.testutil.Fixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameDataServiceTest {

    private static final String BASE = "https://dd.test";
    private static final String PATCH = "16.22.1";
    private static final String OTHER_PATCH = "16.21.1";

    @TempDir
    Path tmp;

    private FakeHttpFetcher http;
    private GameDataService service;

    private static String data(String patch) {
        return BASE + "/cdn/" + patch + "/data/en_US/";
    }

    @BeforeEach
    void setUp() {
        http = new FakeHttpFetcher()
                .respond(BASE + "/api/versions.json", Fixtures.read("ddragon/versions.json"))
                .respond(data(PATCH) + "champion.json", Fixtures.read("ddragon/champion.json"))
                .respond(data(PATCH) + "champion/Ahri.json", Fixtures.read("ddragon/champion-Ahri.json"))
                .respond(data(OTHER_PATCH) + "champion/Ahri.json", Fixtures.read("ddragon/champion-Ahri.json"))
                .respond(data(PATCH) + "item.json", Fixtures.read("ddragon/item.json"))
                .respond(data(PATCH) + "runesReforged.json", Fixtures.read("ddragon/runesReforged.json"))
                .respond(data(PATCH) + "summoner.json", Fixtures.read("ddragon/summoner.json"));
        service = new GameDataService(new DDragonClient(http, new FileCache(tmp.resolve("cache")), "en_US", BASE));
    }

    @Test
    void failedDownloadDoesNotWaitForTheOtherRunningDownloads() throws Exception {
        http.respond(data(PATCH) + "champion.json", "<html>Captive Portal</html>"); // unbrauchbar -> Fehler
        CountDownLatch neverReleased = http.hold(data(PATCH) + "item.json");
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                    assertThrows(IOException.class, () -> service.loadLatest()));
        } finally {
            neverReleased.countDown();
        }
        settle();
    }

    /**
     * Abgebrochene Downloads dürfen kurz nachlaufen (und gültige Cache-Dateien noch schreiben): warten, bis der
     * Cache-Ordner ruhig ist, damit das Aufräumen des Temp-Ordners nicht dazwischenkommt.
     */
    private void settle() throws Exception {
        List<String> before = null;
        for (int i = 0; i < 50; i++) {
            try (var files = Files.walk(tmp)) {
                List<String> now = files.map(Path::toString).sorted().toList();
                if (now.equals(before)) {
                    return;
                }
                before = now;
            }
            Thread.sleep(100);
        }
    }

    @Test
    void concurrentDetailRequestsLoadTheChampionOnlyOnce() throws Exception {
        String url = data(PATCH) + "champion/Ahri.json";
        CountDownLatch release = http.hold(url);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ChampionDetail> first = pool.submit(() -> service.championDetail(PATCH, "Ahri"));
            long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (!http.requests().contains(url)) {
                assertTrue(System.nanoTime() < end, "Zeitüberschreitung im Test");
                Thread.sleep(10);
            }
            Future<ChampionDetail> second = pool.submit(() -> service.championDetail(PATCH, "Ahri"));
            Thread.sleep(150);
            release.countDown();
            assertSame(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
            assertEquals(1, http.requests().stream().filter(url::equals).count());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void failedDetailLoadIsNotRemembered() throws IOException {
        String url = data(PATCH) + "champion/Ahri.json";
        http.respond(url, "kein JSON");
        assertThrows(IOException.class, () -> service.championDetail(PATCH, "Ahri"));
        http.respond(url, Fixtures.read("ddragon/champion-Ahri.json"));
        assertEquals("Ahri", service.championDetail(PATCH, "Ahri").champion().id());
    }

    @Test
    void detailsOfOtherPatchesAreDroppedOnPatchChange() throws IOException {
        ChampionDetail first = service.championDetail(PATCH, "Ahri");
        assertSame(first, service.championDetail(PATCH, "Ahri"));
        service.championDetail(OTHER_PATCH, "Ahri");
        assertNotSame(first, service.championDetail(PATCH, "Ahri"), "Eintrag des früheren Patches wurde verworfen");
    }
}
