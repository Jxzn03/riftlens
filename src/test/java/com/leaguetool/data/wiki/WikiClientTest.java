package com.leaguetool.data.wiki;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.testutil.Await;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.testutil.Fixtures;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WikiClientTest {

    private static final String API = "https://wiki.test/api.php";
    private static final String QUERY = API + "?action=query&prop=revisions&rvprop=ids%7Ccontent&rvslots=main"
            + "&format=json&formatversion=2&redirects=1&titles=";
    private static final String INFO = API + "?action=query&prop=info&format=json&formatversion=2&redirects=1&titles=";
    private static final String CHAMPION_INFO_URL = INFO + "Module%3AChampionData%2Fdata";
    private static final String CHAMPION_URL = QUERY + "Module%3AChampionData%2Fdata";
    private static final String AHRI_URL = QUERY
            + "Template%3AData_Ahri%2FEssence%20Theft%7CTemplate%3AData_Ahri%2FOrb%20of%20Deception"
            + "%7CTemplate%3AData_Ahri%2FFox-Fire%7CTemplate%3AData_Ahri%2FCharm%7CTemplate%3AData_Ahri%2FSpirit%20Rush";
    private static final String AATROX_URL = QUERY
            + "Template%3AData_Aatrox%2FDeathbringer%20Stance%7CTemplate%3AData_Aatrox%2FThe%20Darkin%20Blade"
            + "%7CTemplate%3AData_Aatrox%2FThe%20Darkin%20Blade%202%7CTemplate%3AData_Aatrox%2FThe%20Darkin%20Blade%203"
            + "%7CTemplate%3AData_Aatrox%2FInfernal%20Chains%7CTemplate%3AData_Aatrox%2FUmbral%20Dash"
            + "%7CTemplate%3AData_Aatrox%2FWorld%20Ender";
    private static final String WUKONG_URL = QUERY
            + "Template%3AData_Wukong%2FStone%20Skin%7CTemplate%3AData_Wukong%2FCrushing%20Blow"
            + "%7CTemplate%3AData_Wukong%2FWarrior%20Trickster%7CTemplate%3AData_Wukong%2FNimbus%20Strike"
            + "%7CTemplate%3AData_Wukong%2FCyclone";

    @TempDir
    Path tmp;

    private FileCache cache;
    private FakeHttpFetcher http;

    /** Antwort für Wukong: zwei fehlende Seiten, eine ohne Template, zwei gültige. */
    private static final String WUKONG_RESPONSE = """
                {"batchcomplete":true,"query":{
                 "normalized":[
                  {"fromencoded":false,"from":"Template:Data_Wukong/Stone Skin","to":"Template:Data Wukong/Stone Skin"},
                  {"fromencoded":false,"from":"Template:Data_Wukong/Crushing Blow","to":"Template:Data Wukong/Crushing Blow"},
                  {"fromencoded":false,"from":"Template:Data_Wukong/Warrior Trickster","to":"Template:Data Wukong/Warrior Trickster"},
                  {"fromencoded":false,"from":"Template:Data_Wukong/Nimbus Strike","to":"Template:Data Wukong/Nimbus Strike"},
                  {"fromencoded":false,"from":"Template:Data_Wukong/Cyclone","to":"Template:Data Wukong/Cyclone"}],
                 "pages":[
                  {"ns":10,"title":"Template:Data Wukong/Crushing Blow","missing":true},
                  {"ns":10,"title":"Template:Data Wukong/Cyclone","missing":true},
                  {"pageid":1,"ns":10,"title":"Template:Data Wukong/Nimbus Strike","revisions":[{"slots":{"main":{
                   "content":"{{{{{1<noinclude>|Ability data</noinclude>}}}|Nimbus Strike|{{{2|}}}\\n|champion = Wukong\\n|skill = E\\n|cooldown = {{ap|10 to 6}}\\n}}"}}}]},
                  {"pageid":2,"ns":10,"title":"Template:Data Wukong/Warrior Trickster","revisions":[{"slots":{"main":{
                   "content":"kein Template"}}}]},
                  {"pageid":3,"ns":10,"title":"Template:Data Wukong/Stone Skin","revisions":[{"slots":{"main":{
                   "content":"{{{{{1<noinclude>|Ability data</noinclude>}}}|Stone Skin|{{{2|}}}\\n|champion = Wukong\\n|skill = I\\n}}"}}}]}
                 ]}}
                """;

    private static final String PATCH_URL = QUERY + "V26.23";
    private static final String AHRI_HISTORY_URL = QUERY + "Ahri%2FPatch%20history";

    private static final String PATCH_CONTENT = "== League of Legends V26.23 ==\n=== Champions ===\n;{{ci|Ahri}}\n* Charm range increased.\n";

    @BeforeEach
    void setUp() {
        cache = new FileCache(tmp);
        http = new FakeHttpFetcher()
                .respond(CHAMPION_URL, Fixtures.read("wiki/championdata.json"))
                .respond(AHRI_URL, Fixtures.read("wiki/abilities-Ahri.json"))
                .respond(AATROX_URL, Fixtures.read("wiki/abilities-Aatrox.json"));
    }

    private WikiClient client() {
        return new WikiClient(http, cache, API);
    }

    private static String info(String title, long lastrevid) {
        return "{\"batchcomplete\":true,\"query\":{\"pages\":[{\"pageid\":7,\"ns\":828,\"title\":\"" + title
                + "\",\"lastrevid\":" + lastrevid + "}]}}";
    }

    private void makeOld(String key) throws IOException {
        Path file = cache.pathFor(FileCache.GLOBAL, key);
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(Duration.ofDays(5))));
    }

    @Nested
    @DisplayName("Anfragen und Fehlerantworten")
    class Requests {

        @Test
        void buildsEncodedQueryUrls() {
            WikiClient c = client();
            assertEquals(CHAMPION_URL, c.queryUrl(List.of(WikiClient.CHAMPION_DATA_TITLE)));
            assertEquals(QUERY + "Template%3AData_Kai%27Sa%2FIcathian%20Rain%7CTemplate%3AData_Nunu%20%26%20Willump%2FX",
                    c.queryUrl(List.of("Template:Data_Kai'Sa/Icathian Rain", "Template:Data_Nunu & Willump/X")));
            assertEquals("Template:Data_Bel'Veth/Death in Lavender",
                    WikiClient.abilityPageTitle("Bel'Veth", "Death in Lavender"));
        }

        @Test
        void errorResponseFallsBackToStaleCacheOrFails() throws IOException {
            FakeHttpFetcher failing = new FakeHttpFetcher()
                    .respond(CHAMPION_URL, "{\"error\":{\"code\":\"maxlag\",\"info\":\"Waiting for a database server\"}}");
            IOException e = assertThrows(IOException.class, () -> new WikiClient(failing, cache, API).championData());
            assertTrue(e.getMessage().contains("Waiting for a database server"), e.getMessage());
            assertFalse(cache.contains(FileCache.GLOBAL, "wiki/championdata.json"));

            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", Fixtures.read("wiki/championdata.json"));
            makeOld("wiki/championdata.json");
            WikiClient c = new WikiClient(failing, cache, API);
            assertEquals(5, c.championData().size());
        }

        @Test
        void offlineWithoutCacheThrows() {
            http.setOffline(true);
            assertThrows(IOException.class, () -> client().championData());
            assertThrows(IOException.class, () -> client().abilities("Ahri"));
        }

        @Test
        void errorForOneChampionDoesNotAffectOthers() throws IOException {
            FakeHttpFetcher partial = new FakeHttpFetcher()
                    .respond(CHAMPION_URL, Fixtures.read("wiki/championdata.json"))
                    .respond(AHRI_URL, Fixtures.read("wiki/abilities-Ahri.json"));
            WikiClient c = new WikiClient(partial, cache, API);
            assertThrows(IOException.class, () -> c.abilities("Aatrox")); // 404 ohne Cache
            assertEquals(5, c.abilities("Ahri").size());
            assertFalse(cache.contains(FileCache.GLOBAL, "wiki/abilities/Aatrox.json"));
        }

        @Test
        void unknownOrInvalidChampion() throws IOException {
            WikiClient c = client();
            assertTrue(c.abilities("Unbekannt").isEmpty());
            assertThrows(IllegalArgumentException.class, () -> c.abilities("../x"));
            assertThrows(IllegalArgumentException.class, () -> c.abilities(null));
        }

        @Test
        void wikiRequestsAskForGzipButChampionDataStaysPlainText() throws Exception {
            List<Map<String, String>> sent = new CopyOnWriteArrayList<>();
            HttpFetcher spy = (url, headers) -> {
                sent.add(headers);
                return http.get(url, headers);
            };
            assertEquals(5, new WikiClient(spy, cache, API).championData().size());
            assertEquals(List.of(Map.of("Accept-Encoding", "gzip")), sent);
            assertEquals(Fixtures.read("wiki/championdata.json"),
                    cache.readText(FileCache.GLOBAL, "wiki/championdata.json").orElseThrow(), "Cache-Datei unverändert");
        }
    }

    @Nested
    @DisplayName("Champion-Daten: Cache und Erneuerung im Hintergrund")
    class ChampionDataCache {

        @Test
        void championDataIsKeyedByDataDragonIdAndCached() throws IOException {
            WikiClient c = client();
            Map<String, WikiChampionData> data = c.championData();
            assertEquals(List.of("Aatrox", "Ahri", "Kaisa", "Kled", "MonkeyKing"), List.copyOf(data.keySet()));
            assertEquals("Wukong", c.champion("MonkeyKing").orElseThrow().wikiName());
            assertTrue(c.champion("Unbekannt").isEmpty());
            assertSame(data, c.championData());
            assertEquals(List.of(CHAMPION_URL), http.requests());
            assertTrue(cache.contains(FileCache.GLOBAL, "wiki/championdata.json"));

            // neue Instanz: frischer Datei-Cache, kein Netz nötig
            FakeHttpFetcher offline = new FakeHttpFetcher();
            offline.setOffline(true);
            WikiClient second = new WikiClient(offline, cache, API);
            assertEquals(590, second.champion("Ahri").orElseThrow().hpBase());
            assertTrue(offline.requests().isEmpty());
        }

        @Test
        void staleCacheIsUsedWhenOffline() throws IOException {
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", Fixtures.read("wiki/championdata.json"));
            makeOld("wiki/championdata.json");
            http.setOffline(true);

            WikiClient c = client();
            assertEquals(103, c.champion("Ahri").orElseThrow().id());
            assertEquals(List.of(CHAMPION_URL), http.requests());
            // der veraltete Stand bleibt kurz im Speicher: kein erneuter Abruf und kein neues Parsen je Anfrage
            assertSame(c.championData(), c.championData());
            assertEquals(List.of(CHAMPION_URL), http.requests());
        }

        @Test
        void outdatedChampionDataIsServedAtOnceAndRefreshedInTheBackground() throws IOException {
            List<Runnable> queued = new ArrayList<>();
            WikiClient c = new WikiClient(http, cache, API, () -> Instant.EPOCH, queued::add);
            Map<String, WikiChampionData> first = c.championData();
            assertTrue(queued.isEmpty(), "der erste Aufruf lädt selbst");
            assertEquals(List.of(CHAMPION_URL), http.requests());

            makeOld("wiki/championdata.json");
            assertSame(first, c.championData(), "veralteter Stand sofort, ohne Abruf");
            assertSame(first, c.championData());
            assertEquals(1, queued.size(), "höchstens eine Erneuerung zugleich");
            assertEquals(List.of(CHAMPION_URL), http.requests());

            queued.get(0).run();
            assertEquals(List.of(CHAMPION_URL, CHAMPION_URL), http.requests());
            Map<String, WikiChampionData> renewed = c.championData();
            assertFalse(renewed == first, "nach der Erneuerung gilt der neue Stand");
            assertEquals(1, queued.size());
            assertEquals(List.of(CHAMPION_URL, CHAMPION_URL), http.requests());
        }

        @Test
        void backgroundRefreshWithoutNetworkKeepsTheChampionData() throws IOException {
            List<Runnable> queued = new ArrayList<>();
            WikiClient c = new WikiClient(http, cache, API, () -> Instant.EPOCH, queued::add);
            List<String> keys = List.copyOf(c.championData().keySet());
            makeOld("wiki/championdata.json");
            http.setOffline(true);

            c.championData();
            assertEquals(1, queued.size());
            queued.get(0).run(); // darf nicht werfen
            assertEquals(keys, List.copyOf(c.championData().keySet()));
            assertEquals(590, c.champion("Ahri").orElseThrow().hpBase());
        }

        @Test
        void staleCacheIsRefreshedWhenOnline() throws IOException {
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", """
                    {"query":{"pages":[{"title":"Module:ChampionData/data","revisions":[{"slots":{"main":{
                     "content":"return { [\\"Alt\\"] = { id = 1, apiname = \\"Alt\\", stats = { hp_base = 1 } } }"}}}]}]}}""");
            makeOld("wiki/championdata.json");
            FakeHttpFetcher offline = new FakeHttpFetcher();
            offline.setOffline(true);
            assertEquals(List.of("Alt"), List.copyOf(new WikiClient(offline, cache, API).championData().keySet()));

            WikiClient c = client();
            assertEquals(5, c.championData().size());
            assertFalse(c.championData().containsKey("Alt"));
            assertEquals(Fixtures.read("wiki/championdata.json"),
                    cache.readText(FileCache.GLOBAL, "wiki/championdata.json").orElseThrow());
        }
    }

    @Nested
    @DisplayName("Abgleich der Revision vor einem neuen Download")
    class RevisionCheck {

        /** Fixture der Championdaten mit Revisionsnummer, wie sie seit {@code rvprop=ids|content} gespeichert wird. */
        private static String championDataWithRevision(long revid) throws IOException {
            var root = (ObjectNode) Json.MAPPER
                    .readTree(Fixtures.read("wiki/championdata.json"));
            var revision = (ObjectNode) root.path("query").path("pages").path(0)
                    .path("revisions").path(0);
            revision.put("revid", revid);
            return Json.MAPPER.writeValueAsString(root);
        }

        @Test
        void unchangedPagesAreNotDownloadedAgain() throws IOException {
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", championDataWithRevision(42));
            makeOld("wiki/championdata.json");
            http.respond(CHAMPION_INFO_URL, info(WikiClient.CHAMPION_DATA_TITLE, 42));

            WikiClient c = client();
            assertEquals(5, c.championData().size());
            assertEquals(List.of(CHAMPION_INFO_URL), http.requests(), "nur die Revisionsnummer, kein Inhalt");
            assertTrue(cache.isFresh(FileCache.GLOBAL, "wiki/championdata.json", Duration.ofMinutes(1), Instant.EPOCH),
                    "Eintrag gilt wieder als frisch");
            assertEquals(5, new WikiClient(http, cache, API).championData().size());
            assertEquals(1, http.requests().size(), "neue Instanz liest den wieder frischen Eintrag ohne Abfrage");
        }

        @Test
        void changedPagesAreDownloaded() throws IOException {
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", championDataWithRevision(42));
            makeOld("wiki/championdata.json");
            http.respond(CHAMPION_INFO_URL, info(WikiClient.CHAMPION_DATA_TITLE, 43));

            assertEquals(5, client().championData().size());
            assertEquals(List.of(CHAMPION_INFO_URL, CHAMPION_URL), http.requests());
        }

        @Test
        void entriesWithoutRevisionOrUnreadableInfoAreDownloaded() throws IOException {
            // älterer Eintrag ohne Revisionsnummer: keine Prüfung, direkt der Inhalt
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", Fixtures.read("wiki/championdata.json"));
            makeOld("wiki/championdata.json");
            assertEquals(5, client().championData().size());
            assertEquals(List.of(CHAMPION_URL), http.requests());

            // Fehlerantwort der Info-Abfrage: vollständig laden
            FakeHttpFetcher failing = new FakeHttpFetcher()
                    .respond(CHAMPION_INFO_URL, "{\"error\":{\"code\":\"maxlag\",\"info\":\"lag\"}}")
                    .respond(CHAMPION_URL, Fixtures.read("wiki/championdata.json"));
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", championDataWithRevision(42));
            makeOld("wiki/championdata.json");
            assertEquals(5, new WikiClient(failing, cache, API).championData().size());
            assertEquals(List.of(CHAMPION_INFO_URL, CHAMPION_URL), failing.requests());
        }

        @Test
        void revisionCheckWithoutNetworkKeepsTheStaleEntry() throws IOException {
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", championDataWithRevision(42));
            makeOld("wiki/championdata.json");
            http.setOffline(true);

            assertEquals(5, client().championData().size());
            assertEquals(List.of(CHAMPION_INFO_URL), http.requests());
        }

        @Test
        void missingPagesCountAsUnchangedWhileStillMissing() throws IOException {
            client().championData();
            String stored = WUKONG_RESPONSE.replace("\"revisions\":[{\"slots\"", "\"revisions\":[{\"revid\":5,\"slots\"");
            cache.writeText(FileCache.GLOBAL, "wiki/abilities/MonkeyKing.json", stored);
            makeOld("wiki/abilities/MonkeyKing.json");
            // Abgefragt werden die angefragten Titel in Anfrage-Reihenfolge, nicht die gespeicherten Seiten.
            String infoUrl = INFO + WUKONG_URL.substring(WUKONG_URL.indexOf("&titles=") + "&titles=".length());
            http.respond(infoUrl, """
                    {"query":{"pages":[
                     {"ns":10,"title":"Template:Data Wukong/Crushing Blow","missing":true},
                     {"ns":10,"title":"Template:Data Wukong/Cyclone","missing":true},
                     {"pageid":1,"ns":10,"title":"Template:Data Wukong/Nimbus Strike","lastrevid":5},
                     {"pageid":2,"ns":10,"title":"Template:Data Wukong/Warrior Trickster","lastrevid":5},
                     {"pageid":3,"ns":10,"title":"Template:Data Wukong/Stone Skin","lastrevid":5}]}}""");

            WikiClient c = client();
            assertEquals(List.of("Stone Skin", "Nimbus Strike"),
                    c.abilities("MonkeyKing").stream().map(WikiAbility::name).toList());
            assertFalse(http.requests().contains(WUKONG_URL), "kein erneuter Download");
        }
    }

    @Nested
    @DisplayName("Fähigkeiten")
    class Abilities {

        @Test
        void abilitiesAreFetchedInOneQueryInSlotOrder() throws IOException {
            WikiClient c = client();
            List<WikiAbility> abilities = c.abilities("Ahri");
            assertEquals(List.of(AbilitySlot.P, AbilitySlot.Q, AbilitySlot.W, AbilitySlot.E, AbilitySlot.R),
                    abilities.stream().map(WikiAbility::slot).toList());
            assertEquals(List.of("Essence Theft", "Orb of Deception", "Fox-Fire", "Charm", "Spirit Rush"),
                    abilities.stream().map(WikiAbility::name).toList());
            assertEquals(List.of(35.0, 60.0, 85.0, 110.0, 135.0), abilities.get(1).levelings().get(0).valuesPerRank());
            assertEquals(List.of(CHAMPION_URL, AHRI_URL), http.requests());
            assertTrue(cache.contains(FileCache.GLOBAL, "wiki/abilities/Ahri.json"));

            assertSame(abilities, c.abilities("Ahri"));
            assertEquals(2, http.requests().size());

            // neue Instanz liest aus dem Datei-Cache
            FakeHttpFetcher offline = new FakeHttpFetcher();
            offline.setOffline(true);
            assertEquals(5, new WikiClient(offline, cache, API).abilities("Ahri").size());
            assertTrue(offline.requests().isEmpty());
        }

        @Test
        void redirectedFormsAreReturnedOnce() throws IOException {
            List<WikiAbility> abilities = client().abilities("Aatrox");
            assertEquals(List.of("Deathbringer Stance", "The Darkin Blade", "Infernal Chains", "Umbral Dash", "World Ender"),
                    abilities.stream().map(WikiAbility::name).toList());
            WikiAbility q = abilities.get(1);
            assertEquals(AbilitySlot.Q, q.slot());
            assertEquals(8, q.levelings().size());
        }

        @Test
        void missingAndBrokenPagesAreSkipped() throws IOException {
            http.respond(WUKONG_URL, WUKONG_RESPONSE);
            List<WikiAbility> abilities = client().abilities("MonkeyKing");
            assertEquals(List.of("Stone Skin", "Nimbus Strike"), abilities.stream().map(WikiAbility::name).toList());
            assertEquals(List.of(AbilitySlot.P, AbilitySlot.E), abilities.stream().map(WikiAbility::slot).toList());
            assertEquals(List.of(10.0, 9.0, 8.0, 7.0, 6.0), abilities.get(1).cooldownValues());
        }

        @Test
        void freshButUnreadableCacheEntriesAreReloaded() throws IOException {
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", "kaputt");
            cache.writeText(FileCache.GLOBAL, "wiki/abilities/Ahri.json", "{\"query\":{}}");
            WikiClient c = client();
            assertEquals(5, c.championData().size());
            assertEquals(5, c.abilities("Ahri").size());
            assertEquals(List.of(CHAMPION_URL, AHRI_URL), http.requests());
            assertEquals(Fixtures.read("wiki/championdata.json"),
                    cache.readText(FileCache.GLOBAL, "wiki/championdata.json").orElseThrow());
            assertTrue(cache.readText(FileCache.GLOBAL, "wiki/abilities/Ahri.json").orElseThrow()
                    .contains("Orb of Deception"));

            // ohne Netz bleibt ein unlesbarer Eintrag ein Fehler
            cache.writeText(FileCache.GLOBAL, "wiki/championdata.json", "kaputt");
            FakeHttpFetcher offline = new FakeHttpFetcher();
            offline.setOffline(true);
            assertThrows(IOException.class, () -> new WikiClient(offline, cache, API).championData());
        }

        @Test
        void cachedAbilitiesWithoutRequestedTitlesAreReloaded() throws IOException {
            client().championData(); // Championdaten in den Datei-Cache
            // frischer Eintrag von vor einer Umbenennung: enthält nur eine der fünf angefragten Seiten
            cache.writeText(FileCache.GLOBAL, "wiki/abilities/MonkeyKing.json", """
                    {"query":{"pages":[{"pageid":3,"ns":10,"title":"Template:Data Wukong/Stone Skin","revisions":[{"slots":{
                     "main":{"content":"{{X|Stone Skin\\n|champion = Wukong\\n|skill = I\\n}}"}}}]}]}}""");

            FakeHttpFetcher offline = new FakeHttpFetcher();
            offline.setOffline(true);
            WikiClient offlineClient = new WikiClient(offline, cache, API);
            assertEquals(List.of("Stone Skin"), offlineClient.abilities("MonkeyKing").stream().map(WikiAbility::name).toList());
            assertEquals(List.of(WUKONG_URL), offline.requests());

            http.respond(WUKONG_URL, WUKONG_RESPONSE);
            WikiClient online = client();
            assertEquals(List.of("Stone Skin", "Nimbus Strike"),
                    online.abilities("MonkeyKing").stream().map(WikiAbility::name).toList());
            assertTrue(cache.readText(FileCache.GLOBAL, "wiki/abilities/MonkeyKing.json").orElseThrow()
                    .contains("Nimbus Strike"));
        }
    }

    @Nested
    @DisplayName("Gleichzeitige Abrufe und Stand im Speicher")
    class ConcurrencyAndMemory {

        @Test
        void concurrentAbilityRequestsLoadAndParseOnlyOnce() throws Exception {
            WikiClient c = client();
            c.championData();
            CountDownLatch release = http.hold(AHRI_URL);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                var first = pool.submit(() -> c.abilities("Ahri"));
                Await.until("erster Abruf läuft", () -> http.requests().contains(AHRI_URL));
                var second = pool.submit(() -> c.abilities("Ahri")); // wartet auf die Sperre statt selbst abzurufen
                Thread.sleep(150);
                release.countDown();
                assertSame(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
                assertEquals(1, http.requests().stream().filter(AHRI_URL::equals).count());
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
        }

        @Test
        void concurrentPatchNotesRequestsFetchOnlyOnce() throws Exception {
            http.respond(PATCH_URL, WikiTestPages.queryResponse("V26.23", PATCH_CONTENT));
            WikiClient c = client();
            CountDownLatch release = http.hold(PATCH_URL);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                var first = pool.submit(() -> c.patchNotes("V26.23", true));
                Await.until("erster Abruf läuft", () -> http.requests().contains(PATCH_URL));
                var second = pool.submit(() -> c.patchNotes("V26.23", true));
                Thread.sleep(150);
                release.countDown();
                var a = first.get(5, TimeUnit.SECONDS);
                assertFalse(a.value().isEmpty());
                assertSame(a, second.get(5, TimeUnit.SECONDS));
                assertEquals(1, http.requests().stream().filter(PATCH_URL::equals).count());
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
        }

        @Test
        void staleStateBelongsToTheLoadAndNotToTheLastRequest() throws Exception {
            WikiClient c = client();
            c.championData();
            cache.writeText(FileCache.GLOBAL, "wiki/patch/V26.23.json", WikiTestPages.queryResponse("V26.23", PATCH_CONTENT));
            cache.writeText(FileCache.GLOBAL, "wiki/abilities/Ahri.json", Fixtures.read("wiki/abilities-Ahri.json"));
            makeOld("wiki/abilities/Ahri.json");
            http.setOffline(true);

            var notes = c.patchNotes("V26.23", true);
            assertFalse(notes.stale(), "frische Patch-Seite aus dem Cache");
            assertEquals(5, c.abilities("Ahri").size()); // veralteter Eintrag ohne Netz
            assertFalse(c.patchNotes("V26.23", true).stale(), "je Ladevorgang: weiterhin aktuell");

            // umgekehrt: veraltete Patch-Seite ohne Netz, danach ein frischer Ladevorgang
            makeOld("wiki/patch/V26.23.json");
            assertTrue(c.patchNotes("V26.23", true).stale());
            c.championData();
            assertTrue(c.patchNotes("V26.23", true).stale());
        }

        @Test
        void parsedPatchHistoryIsKeptWhileTheCacheFileIsUnchanged() throws Exception {
            http.respond(AHRI_HISTORY_URL, WikiTestPages.queryResponse("Ahri/Patch history", "\n;[[V26.06]]\n* Charm range increased.\n"));
            WikiClient c = client();
            var first = c.championPatchHistory("Ahri").value();
            assertEquals(1, first.size());
            assertSame(first, c.championPatchHistory("Ahri").value());
            assertSame(first, c.championPatchHistory("Ahri").value());
            assertEquals(1, http.requests().stream().filter(AHRI_HISTORY_URL::equals).count());

            // Datei wurde von außen ersetzt (andere Änderungszeit): neu lesen und parsen
            cache.writeText(FileCache.GLOBAL, "wiki/patchhistory/Ahri.json",
                    WikiTestPages.queryResponse("Ahri/Patch history", "\n;[[V26.07]]\n* Charm range reduced.\n"));
            Files.setLastModifiedTime(cache.pathFor(FileCache.GLOBAL, "wiki/patchhistory/Ahri.json"),
                    FileTime.from(Instant.now().minus(Duration.ofHours(1))));
            var second = c.championPatchHistory("Ahri").value();
            assertEquals("V26.07", second.get(0).patch());
            assertEquals(1, http.requests().stream().filter(AHRI_HISTORY_URL::equals).count());
        }
    }
}
