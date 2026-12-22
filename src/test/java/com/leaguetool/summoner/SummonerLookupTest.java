package com.leaguetool.summoner;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.http.HttpResult;
import com.leaguetool.data.riot.Platform;
import com.leaguetool.data.riot.RateLimiter;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.testutil.Await;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SummonerLookupTest {

    private static final String EUROPE = "https://europe.api.riotgames.com";
    private static final String MATCHES = EUROPE + "/lol/match/v5/matches/";
    private static final String IDS = MATCHES + "by-puuid/p1/ids";
    private static final String PLATFORM = "https://euw1.api.riotgames.com/lol/";

    @TempDir
    Path home;

    private final FakeHttpFetcher http = new FakeHttpFetcher();
    // Fortschritt kommt aus mehreren Download-Threads gleichzeitig.
    private final List<int[]> progress = Collections.synchronizedList(new ArrayList<>());

    private SummonerLookup lookup() {
        // Ohne Drosselung: das echte Rate-Limit testet RiotApiClientTest.
        RateLimiter unlimited = new RateLimiter(List.of(new RateLimiter.Window(100_000, Duration.ofSeconds(1))));
        RiotApiClient api = new RiotApiClient(http, () -> Optional.of("RGAPI-test"), Platform.EUW1, unlimited);
        return new SummonerLookup(api, cache(), "16.22.1", (done, total, cached, wait) -> progress.add(new int[] {done, total, cached}));
    }

    private FileCache cache() {
        return new FileCache(home);
    }

    private void respondProfile() {
        http.respond(EUROPE + "/riot/account/v1/accounts/by-riot-id/Ich/EUW", "{\"puuid\":\"p1\",\"gameName\":\"Ich\",\"tagLine\":\"EUW\"}")
                .respond(PLATFORM + "summoner/v4/summoners/by-puuid/p1", "{\"summonerLevel\":30,\"profileIconId\":1}")
                .respond(PLATFORM + "league/v4/entries/by-puuid/p1", "[]")
                .respond(PLATFORM + "champion-mastery/v4/champion-masteries/by-puuid/p1", "[]");
    }

    private void respondIds(int start, int count, String... ids) throws Exception {
        http.respond(IDS + "?start=" + start + "&count=" + count, Json.MAPPER.writeValueAsString(ids));
    }

    /** MatchDto mit p1 und {@code teammates} in Team 100, vier Gegnern in Team 200. */
    private static String match(String id, boolean win, int seconds, String... teammates) throws Exception {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameMode", "CLASSIC").put("gameDuration", seconds)
                .put("gameCreation", 1_700_000_000_000L + id.hashCode()).put("gameEndTimestamp", 1_700_000_000_000L);
        ArrayNode participants = info.putArray("participants");
        participants.addObject().put("puuid", "p1").put("teamId", 100).put("championId", 103).put("championName", "Ahri")
                .put("win", win).put("kills", 5).put("deaths", 1).put("assists", 3);
        for (String mate : teammates) {
            participants.addObject().put("puuid", mate).put("teamId", 100)
                    .put("riotIdGameName", Character.toUpperCase(mate.charAt(0)) + mate.substring(1)).put("riotIdTagline", "EUW");
        }
        for (int i = 0; i < 4; i++) {
            participants.addObject().put("puuid", "foe-" + i).put("teamId", 200).put("riotIdGameName", "Foe").put("riotIdTagline", "X");
        }
        ObjectNode root = Json.MAPPER.createObjectNode();
        root.set("info", info);
        return Json.MAPPER.writeValueAsString(root);
    }

    private long requests(String suffix) {
        return http.requests().stream().filter(u -> u.endsWith(suffix)).count();
    }

    /** Antwort so, wie sie als JSON an die Oberfläche geht, dazu die PUUID für den Aufrufer. */
    private static Map<String, Object> json(SummonerLookup.Result result) {
        Map<String, Object> json = json((Object) result.data());
        json.put("puuid", result.puuid());
        return json;
    }

    private static Map<String, Object> json(Object value) {
        return Json.MAPPER.convertValue(value, new TypeReference<LinkedHashMap<String, Object>>() { });
    }

    private static List<Map<String, Object>> list(SummonerLookup.Result result, String key) {
        return list(json(result), key);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> result, String key) {
        return (List<Map<String, Object>>) result.get(key);
    }

    /** Volles 5-gegen-5-Match: p1 Ahri (Mid, Team 100) gegen Talon (Mid, Team 200), dazu je vier weitere Spieler. */
    private static String fullMatch(boolean win) throws Exception {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameMode", "CLASSIC").put("gameDuration", 1800)
                .put("gameCreation", 1_700_000_000_000L).put("gameEndTimestamp", 1_700_001_800_000L);
        ArrayNode participants = info.putArray("participants");
        ObjectNode own = participants.addObject().put("puuid", "p1").put("teamId", 100).put("teamPosition", "MIDDLE")
                .put("championId", 103).put("championName", "Ahri").put("win", win).put("kills", 6).put("deaths", 2)
                .put("assists", 4).put("totalDamageDealtToChampions", 30000).put("visionScore", 25).put("goldEarned", 12000)
                .put("doubleKills", 2).put("visionWardsBoughtInGame", 3);
        own.putObject("challenges").put("killParticipation", 0.5).put("teamDamagePercentage", 0.31)
                .put("laningPhaseGoldExpAdvantage", 1).put("soloKills", 2);
        String[] positions = {"TOP", "JUNGLE", "BOTTOM", "UTILITY"};
        for (int i = 0; i < 4; i++) {
            participants.addObject().put("puuid", "ally-" + i).put("teamId", 100).put("teamPosition", positions[i])
                    .put("championId", 10 + i).put("kills", 3);
        }
        participants.addObject().put("puuid", "foe-mid").put("teamId", 200).put("teamPosition", "MIDDLE")
                .put("championId", 91).put("championName", "Talon").put("kills", 4);
        for (int i = 0; i < 4; i++) {
            participants.addObject().put("puuid", "foe-" + i).put("teamId", 200).put("teamPosition", positions[i])
                    .put("championId", 20 + i);
        }
        ObjectNode root = Json.MAPPER.createObjectNode();
        root.set("info", info);
        return Json.MAPPER.writeValueAsString(root);
    }

    /** Gespeicherte Historie für {@code puuid} aus Matches im Format von {@link #match}. */
    private void storeHistory(String puuid, Map<String, String> matches) throws Exception {
        SummonerHistory history = new SummonerHistory(puuid);
        for (Map.Entry<String, String> e : matches.entrySet()) {
            assertTrue(history.add(e.getKey(), Json.MAPPER.readTree(e.getValue().replace("\"p1\"", "\"" + puuid + "\"")).path("info")));
        }
        cache().writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey(puuid), history.changedGzip());
    }

    private static Mastery mastery(int champion, int level, long points, long lastPlayed, long untilNext) {
        return new Mastery(champion, level, points, lastPlayed, 0, untilNext, 0, 0, List.of(), Map.of(), 0, null);
    }

    @Nested
    @DisplayName("Matches laden und im Verlauf speichern")
    class Loading {

        @Test
        void matchIdsArePagedInStepsOfHundred() throws Exception {
            respondProfile();
            String[] first = IntStream.range(0, 100).mapToObj(i -> "EUW1_" + i).toArray(String[]::new);
            respondIds(0, 100, first);
            respondIds(100, 50, "EUW1_100");
            http.respond(MATCHES + "EUW1_100", match("EUW1_100", true, 1800));

            Map<String, Object> result = json(lookup().lookup("Ich#EUW", 150, true));

            assertEquals(1, list(result, "matches").size(), "unbekannte Matches (404) fallen weg");
            assertEquals(1, requests("?start=100&count=50"));
            assertEquals(2, http.requests().stream().filter(u -> u.startsWith(IDS)).count(), "kürzere Seite beendet das Blättern");
            assertEquals(101, progress.getLast()[1]);

            int before = http.requests().size();
            lookup().lookup("Ich#EUW", 150, true);
            assertEquals(before + 6, http.requests().size(), "zweiter Abruf: 4 Profil-Aufrufe und 2 Seiten, keine Matches");
        }

        @Test
        void loadedMatchesStoreAllParticipantsInTheirOwnFile() throws Exception {
            respondProfile();
            respondIds(0, 2, "EUW1_1", "EUW1_2");
            http.respond(MATCHES + "EUW1_1", match("EUW1_1", true, 1800, "mate"));

            lookup().lookup("Ich#EUW", 2, true);

            assertEquals(6, MatchParticipants.read(cache(), "EUW1_1").orElseThrow().path("players").size(),
                    "aus derselben Antwort, ohne weiteren Aufruf");
            assertEquals(1, requests("EUW1_1"));
            assertFalse(MatchParticipants.contains(cache(), "EUW1_2"), "unbekanntes Match (404) hinterlässt keine Datei");
        }

        @Test
        void remakesAreReplacedByOlderMatchesUpToTheRequestedCount() throws Exception {
            respondProfile();
            respondIds(0, 3, "EUW1_1", "EUW1_2", "EUW1_3");
            respondIds(3, 1, "EUW1_4");
            http.respond(MATCHES + "EUW1_1", match("EUW1_1", true, 1800))
                    .respond(MATCHES + "EUW1_2", match("EUW1_2", false, 120))
                    .respond(MATCHES + "EUW1_3", match("EUW1_3", true, 1800))
                    .respond(MATCHES + "EUW1_4", match("EUW1_4", false, 1700));

            List<Map<String, Object>> rows = list(lookup().lookup("Ich#EUW", 3, true), "matches");

            assertEquals(4, rows.size(), "Remake bleibt in der Liste, ein älteres Spiel kommt dazu");
            assertEquals(3, rows.stream().filter(r -> !(Boolean) r.get("remake")).count());
            assertEquals(1, requests("?start=3&count=1"));
        }

        @Test
        void thousandMatchesNeedTenPagesAndFitIntoTheHistory() throws Exception {
            respondProfile();
            for (int page = 0; page < 10; page++) {
                int base = page * 100;
                respondIds(base, 100, IntStream.range(base, base + 100).mapToObj(i -> "EUW1_" + i).toArray(String[]::new));
            }
            lookup().lookup("Ich#EUW", SummonerLookup.MAX_MATCHES, true);

            assertEquals(1000, SummonerLookup.MAX_MATCHES);
            assertEquals(10, http.requests().stream().filter(u -> u.startsWith(IDS)).count());
            assertEquals(1000, progress.getLast()[1]);
            assertTrue(SummonerHistory.MAX_STORED > SummonerLookup.MAX_MATCHES,
                    "sonst fielen bei der größten Abfrage gespeicherte Matches weg und würden neu geladen");
        }

        @Test
        void secondLookupOnlyLoadsNewMatchesFromCompressedHistory() throws Exception {
            respondProfile();
            respondIds(0, 3, "EUW1_A", "EUW1_B", "EUW1_C");
            for (String id : List.of("EUW1_A", "EUW1_B", "EUW1_C", "EUW1_D")) {
                http.respond(MATCHES + id, match(id, true, 1800));
            }
            lookup().lookup("Ich#EUW", 3, true);
            Path file = cache().file(FileCache.GLOBAL, SummonerHistory.cacheKey("p1")).orElseThrow();
            assertEquals(0x1f, Files.readAllBytes(file)[0] & 0xff, "gzip-komprimiert");

            respondIds(0, 3, "EUW1_D", "EUW1_A", "EUW1_B");
            Map<String, Object> second = json(lookup().lookup("Ich#EUW", 3, true));

            assertEquals(List.of("EUW1_D", "EUW1_A", "EUW1_B", "EUW1_C"), list(second, "matches").stream().map(m -> m.get("id")).toList(),
                    "abgefragte in Riots Reihenfolge, das übrige gespeicherte Match C dahinter");
            assertEquals(1, requests("/EUW1_A"));
            assertEquals(1, requests("/EUW1_D"));
            int[] last = progress.getLast();
            assertEquals(List.of(1, 1, 2), List.of(last[0], last[1], last[2]), "1 neues Match, 2 aus dem Cache");
            assertFalse(cache().contains(FileCache.GLOBAL, SummonerHistory.LEGACY_PREFIX + "EUW1_A.json"),
                    "der alte Cache je Match wird nicht mehr geschrieben");
        }

        @Test
        void smallerCountStillShowsAllCachedMatchesWithoutLoadingThem() throws Exception {
            respondProfile();
            respondIds(0, 4, "O1", "O2", "O3", "O4");
            for (String id : List.of("O1", "O2", "O3", "O4")) {
                http.respond(MATCHES + id, match(id, true, 1800));
            }
            lookup().lookup("Ich#EUW", 4, true);
            respondIds(0, 2, "O1", "O2");
            int before = http.requests().size();

            Map<String, Object> result = json(lookup().lookup("Ich#EUW", 2, true));

            assertEquals(4, list(result, "matches").size(), "auch bei 2 alle 4 gespeicherten Matches");
            assertEquals(List.of("O1", "O2"), list(result, "matches").stream().limit(2).map(m -> m.get("id")).toList());
            assertEquals(before + 5, http.requests().size(), "nur 4 Profil-Aufrufe und eine ID-Seite, kein Match neu geladen");
        }

        @Test
        void staleMatchesFromTheOldFormatAreReloadedOnce() throws Exception {
            respondProfile();
            respondIds(0, 1, "F1");
            http.respond(MATCHES + "F1", fullMatch(true));
            // Historie im alten Format: Match ohne Schema, Lane-Gegner und Details.
            SummonerHistory old = new SummonerHistory("p1");
            old.add("F1", Json.MAPPER.readTree(fullMatch(true)).path("info"), 1);
            cache().writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey("p1"), old.changedGzip());

            Map<String, Object> first = json(lookup().lookup("Ich#EUW", 1, true));
            lookup().lookup("Ich#EUW", 1, true);

            assertEquals(1, requests("/F1"), "einmal neu geladen, danach aus dem Cache");
            assertTrue(list(first, "matches").getFirst().containsKey("opponent"));
        }

        @Test
        void loadedMatchesSurviveAnExpiredKey() throws Exception {
            respondProfile();
            respondIds(0, 2, "OK1", "BAD");
            http.respond(MATCHES + "OK1", match("OK1", true, 1800))
                    .respond(MATCHES + "BAD", new HttpResult(403, new byte[0], Map.of()));

            RiotApiException error = assertThrows(RiotApiException.class, () -> lookup().lookup("Ich#EUW", 2, true));
            assertTrue(error.isAuthProblem());

            Path file = cache().file(FileCache.GLOBAL, SummonerHistory.cacheKey("p1")).orElseThrow();
            assertTrue(SummonerHistory.read("p1", Files.readAllBytes(file)).contains("OK1"));
        }

        @Test
        void championStatsSkipMatchesRiotNoLongerKnows() throws Exception {
            http.respond(EUROPE + "/lol/match/v5/matches/by-puuid/p1/ids?queue=420&start=0&count=20", "[\"A\",\"B\",\"C\"]")
                    .respond(MATCHES + "A", match("A", true, 1800))
                    .respond(MATCHES + "C", match("C", false, 1800));
            RateLimiter unlimited = new RateLimiter(List.of(new RateLimiter.Window(100_000, Duration.ofSeconds(1))));
            RiotApiClient api = new RiotApiClient(http, () -> Optional.of("RGAPI-test"), Platform.EUW1, unlimited);

            ChampionStats stats = ChampionStats.recent(api, "p1", 103, 420);

            assertEquals(List.of(2, 1, 2, 1), List.of(stats.games(), stats.wins(), stats.recent(), stats.recentWins()), "B (404) fällt weg, der Rest zählt");
        }

        @Test
        void readOnlyHistoryIsCachedByFileStateAndNeverMutatedByLookups() throws Exception {
            storeHistory("p1", Map.of("EUW1_A", match("EUW1_A", true, 1800)));
            SummonerHistory first = HistoryStore.shared(cache(), "p1");
            assertSame(first, HistoryStore.shared(cache(), "p1"), "unveränderte Datei: dieselbe Instanz");

            respondProfile();
            respondIds(0, 2, "EUW1_A", "EUW1_B");
            http.respond(MATCHES + "EUW1_B", match("EUW1_B", false, 1800));
            lookup().lookup("Ich#EUW", 2, true);

            assertEquals(1, first.size(), "ein Abruf mutiert die gelesene Instanz nicht");
            SummonerHistory second = HistoryStore.shared(cache(), "p1");
            assertNotSame(first, second, "neuer Dateistand: neu gelesen");
            assertEquals(2, second.size());
        }

        @Test
        void failingFinalSaveStillReturnsTheResult() throws Exception {
            respondProfile();
            respondIds(0, 1, "K1");
            http.respond(MATCHES + "K1", match("K1", true, 1800));
            // Ziel ist ein gefülltes Verzeichnis: das atomare Ersetzen der Historiendatei schlägt fehl.
            Path target = cache().pathFor(FileCache.GLOBAL, SummonerHistory.cacheKey("p1"));
            Files.createDirectories(target);
            Files.writeString(target.resolve("blockiert"), "x");

            Map<String, Object> result = json(lookup().lookup("Ich#EUW", 1, true));

            assertEquals(1, list(result, "matches").size());
        }
    }

    @Nested
    @DisplayName("Mitspieler und ihre Namen")
    class Mates {

        @Test
        void frequentTeammatesAreListedWithReferencesPerMatch() throws Exception {
            respondProfile();
            respondIds(0, 5, "M1", "M2", "M3", "M4", "M5");
            http.respond(MATCHES + "M1", match("M1", true, 1800, "duo", "pair"))
                    .respond(MATCHES + "M2", match("M2", true, 1800, "duo", "pair"))
                    .respond(MATCHES + "M3", match("M3", false, 1800, "duo"))
                    .respond(MATCHES + "M4", match("M4", false, 120, "duo", "pair"))
                    .respond(MATCHES + "M5", match("M5", false, 1800, "solo"));

            Map<String, Object> result = json(lookup().lookup("Ich#EUW", 5, true));

            List<Map<String, Object>> mates = list(result, "mates");
            assertEquals(1, mates.size(), "pair hat ohne das Remake nur 2 Spiele, Gegner zählen nie");
            assertEquals("Duo", mates.getFirst().get("name"));
            assertEquals("EUW", mates.getFirst().get("tag"));
            assertFalse(mates.getFirst().containsKey("puuid"), "PUUIDs gehen nicht an die Oberfläche");
            assertEquals(MatchOverview.MIN_SHARED_GAMES, result.get("minSharedGames"));
            List<Object> refs = list(result, "matches").stream().map(m -> m.get("mates")).collect(Collectors.toList());
            assertEquals(List.of(List.of(0), List.of(0), List.of(0), List.of(0), List.of()), refs);
        }

        @Test
        void legacyMatchesAreAdoptedAndMissingNamesResolved() throws Exception {
            respondProfile();
            respondIds(0, 3, "L1", "L2", "L3");
            for (String id : List.of("L1", "L2", "L3")) {
                // Alter Cache: alle zehn Teilnehmer ohne teamId und Riot-ID, Team 100 zuerst.
                ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameDuration", 1800)
                        .put("gameEndTimestamp", 1L).put("gameCreation", 1L);
                ArrayNode participants = info.putArray("participants");
                for (int i = 0; i < 10; i++) {
                    String puuid = i == 2 ? "p1" : i == 4 ? "old-duo" : id + "-" + i;
                    participants.addObject().put("puuid", puuid).put("win", true);
                }
                cache().writeText(FileCache.GLOBAL, SummonerHistory.LEGACY_PREFIX + id + ".json", Json.MAPPER.writeValueAsString(info));
            }
            http.respond(EUROPE + "/riot/account/v1/accounts/by-puuid/old-duo", "{\"puuid\":\"old-duo\",\"gameName\":\"Alt\",\"tagLine\":\"DE\"}");

            Map<String, Object> result = json(lookup().lookup("Ich#EUW", 3, true));

            assertEquals(3, list(result, "matches").size());
            assertEquals(1, requests("/L1"), "erst Riot fragen: der alte Cache kennt keine Positionen und Gegner");
            assertFalse(list(result, "matches").getFirst().containsKey("opponent"), "Ersatz aus dem alten Cache ohne Details");
            assertEquals("Alt", list(result, "mates").getFirst().get("name"));
            lookup().lookup("Ich#EUW", 3, true);
            assertEquals(1, requests("/L1"), "Riot kennt das Match nicht mehr: kein zweiter Versuch");
            assertEquals(1, requests("/by-puuid/old-duo"), "nachgetragener Name wird gespeichert");
        }

        @Test
        void ownAccountIsRecognisedByPuuidAfterARename() throws Exception {
            OwnAccountBook book = OwnAccountBook.of(List.of(new AppSettings.OwnAccount("Alt#EUW", "euw1", "p1")), cache(), null);
            assertTrue(book.isOwn("p1"), "Riot-ID hat sich geändert, die PUUID nicht");
            assertFalse(book.isOwn("p2"));
            assertFalse(book.isOwn(""));
            assertFalse(book.isOwn(null));

            respondProfile();
            respondIds(0, 1);
            assertEquals("p1", json(lookup().lookup("Ich#EUW", 1, true)).get("puuid"), "PUUID für den Aufrufer; der Endpunkt entfernt sie");
        }

        @Test
        void unresolvableMateNamesAreNotRequestedAgain() throws Exception {
            MateNames.forget();
            respondProfile();
            respondIds(0, 3, "G1", "G2", "G3");
            for (String id : List.of("G1", "G2", "G3")) {
                http.respond(MATCHES + id, match(id, true, 1800, "ghost-e7")
                        .replace("\"riotIdGameName\":\"Ghost-e7\"", "\"riotIdGameName\":\"\""));
            }
            // account-v1 kennt den Mitspieler nicht (404).
            lookup().lookup("Ich#EUW", 3, true);
            assertEquals(1, requests("/by-puuid/ghost-e7"));
            lookup().lookup("Ich#EUW", 3, true);
            assertEquals(1, requests("/by-puuid/ghost-e7"), "nicht auflösbar: eine Zeit lang nicht erneut fragen");
            MateNames.forget();
        }

        @Test
        void cachedSummonerNeverAsksRiotForMissingMateNames() throws Exception {
            MateNames.forget();
            SummonerHistory history = new SummonerHistory("p1");
            for (String id : List.of("N1", "N2", "N3")) {
                String unnamed = match(id, true, 1800, "nameless").replace("\"riotIdGameName\":\"Nameless\"", "\"riotIdGameName\":\"\"");
                assertTrue(history.add(id, Json.MAPPER.readTree(unnamed).path("info")));
            }
            history.setProfile(new StoredProfile("Ich", "EUW", 0, 0, 0, List.of(), List.of()));
            cache().writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey("p1"), history.changedGzip());

            Map<String, Object> result = json(lookup().cachedLookup("p1").orElseThrow());

            assertEquals(1, list(result, "mates").size());
            assertEquals(List.of(), http.requests(), "aus dem Cache heißt: kein einziger Riot-Aufruf");
        }
    }

    @Nested
    @DisplayName("Mastery und gemeinsame Sicht auf eigene Konten")
    class MasteryAndCombinedAccounts {

        @Test
        void allMasteriesKeepGradesAndProgress() throws Exception {
            var rows = Mastery.of(Json.MAPPER.readTree("[{\"championId\":412,\"championLevel\":20,\"championPoints\":236876,"
                    + "\"lastPlayTime\":1,\"championPointsSinceLastLevel\":51276,\"championPointsUntilNextLevel\":-40276,"
                    + "\"milestoneGrades\":[\"A-\",\"S\"],\"championSeasonMilestone\":2,"
                    + "\"nextSeasonMilestone\":{\"requireGradeCounts\":{\"A-\":1},\"rewardMarks\":1}}]"));
            Map<String, Object> row = json(rows.getFirst());
            assertEquals(412, row.get("championKey"));
            assertEquals(List.of("A-", "S"), row.get("grades"));
            assertEquals(-40276L, row.get("untilNext"));
            assertEquals(2, row.get("seasonMilestone"));
            assertEquals(Map.of("A-", 1), row.get("required"));
        }

        @Test
        @SuppressWarnings("unchecked")
        void combinedViewMergesAllOwnAccountsFromTheCache() throws Exception {
            storeHistory("p1", Map.of("EUW1_A1", match("EUW1_A1", true, 1800, "duo"), "EUW1_A2", match("EUW1_A2", false, 1800, "duo"),
                    "EUW1_S", match("EUW1_S", true, 1800, "duo", "p2")));
            // Zweitkonto: ein eigenes Spiel mit dem Duo und dasselbe Spiel wie oben aus seiner Sicht (mit p1 im Team).
            storeHistory("p2", Map.of("EUW1_B1", match("EUW1_B1", true, 1800, "duo"), "EUW1_S", match("EUW1_S", true, 1800, "own1")
                    .replace("\"own1\"", "\"p1\"").replace("\"Own1\"", "\"Ich\"")));

            Map<String, Object> result = json(MatchOverview.combined(
                    List.of(HistoryStore.shared(cache(), "p1"), HistoryStore.shared(cache(), "p2")), List.of("p1", "p2")));

            List<Map<String, Object>> rows = list(result, "matches");
            assertEquals(5, rows.size(), "gemeinsames Spiel zählt für beide Konten");
            assertEquals(5, rows.stream().map(r -> r.get("id")).distinct().count(), "eindeutige Zeilen-IDs");
            assertEquals(List.of(0, 1), rows.stream().map(r -> r.get("account")).distinct().sorted().toList());
            assertTrue(rows.stream().map(r -> ((Number) r.get("startedAt")).longValue()).toList()
                    .equals(rows.stream().map(r -> ((Number) r.get("startedAt")).longValue()).sorted(Collections.reverseOrder()).toList()));
            List<Map<String, Object>> mates = list(result, "mates");
            assertEquals(List.of("Duo"), mates.stream().map(m -> m.get("name")).toList(), "eigene Konten sind keine Mitspieler");
            assertEquals(4, rows.stream().filter(r -> ((List<Integer>) r.get("mates")).contains(0)).count());
        }

        @Test
        void combinedMasterySumsPointsAndKeepsTheHighestLevel() {
            Mastery main = mastery(157, 12, 150_000L, 10L, -5L);
            Mastery smurf = mastery(157, 4, 20_000L, 99L, 1_000L);
            Mastery other = mastery(1, 5, 30_000L, 5L, 0L);

            List<Mastery> merged = Mastery.combine(List.of(List.of(main, other), List.of(smurf)));

            assertEquals(List.of(157, 1), merged.stream().map(Mastery::championKey).toList());
            assertEquals(170_000L, merged.getFirst().points());
            assertEquals(12, merged.getFirst().level());
            assertEquals(-5L, merged.getFirst().untilNext(), "Fortschritt vom Konto mit der höchsten Stufe");
            assertEquals(99L, merged.getFirst().lastPlayed());
            assertEquals(2, merged.getFirst().accounts());
        }
    }

    @Nested
    @DisplayName("Gleichzeitige Abfragen, Zwischenstand, Abbruch")
    class ConcurrencyAndCancel {

        @Test
        void concurrentLookupsOfTheSamePlayerLoadEachMatchOnce() throws Exception {
            respondProfile();
            respondIds(0, 3, "C1", "C2", "C3");
            for (String id : List.of("C1", "C2", "C3")) {
                http.respond(MATCHES + id, match(id, true, 1800));
            }
            CountDownLatch release = http.hold(MATCHES + "C1");
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<SummonerLookup.Result> first = pool.submit(() -> lookup().lookup("Ich#EUW", 3, true));
                Future<SummonerLookup.Result> second = pool.submit(() -> lookup().lookup("Ich#EUW", 3, true));
                // Beide haben ihr Profil geholt (der Mastery-Aufruf ist der letzte vor den Matches); die erste hängt an C1.
                Await.until("beide Profile geholt", () -> requests("/champion-masteries/by-puuid/p1") >= 2);
                assertEquals(2, requests("/champion-masteries/by-puuid/p1"));
                release.countDown();

                assertEquals(3, list(first.get(10, TimeUnit.SECONDS), "matches").size());
                assertEquals(3, list(second.get(10, TimeUnit.SECONDS), "matches").size());
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
            for (String id : List.of("C1", "C2", "C3")) {
                assertEquals(1, requests("/" + id), "Match " + id + " nur einmal geladen");
            }
            Path file = cache().file(FileCache.GLOBAL, SummonerHistory.cacheKey("p1")).orElseThrow();
            assertEquals(3, SummonerHistory.read("p1", Files.readAllBytes(file)).size());
        }

        @Test
        void intermediateStateIsSavedByTimeWhileTheDownloadStillRuns() throws Exception {
            respondProfile();
            respondIds(0, 3, "S1", "S2", "S3");
            for (String id : List.of("S1", "S2", "S3")) {
                http.respond(MATCHES + id, match(id, true, 1800));
            }
            CountDownLatch release = http.hold(MATCHES + "S3");
            // Jede Abfrage der Uhr vergeht 10 s: nach jedem fertigen Match ist der Speicherabstand überschritten.
            AtomicLong now = new AtomicLong();
            RateLimiter unlimited = new RateLimiter(List.of(new RateLimiter.Window(100_000, Duration.ofSeconds(1))));
            RiotApiClient api = new RiotApiClient(http, () -> Optional.of("RGAPI-test"), Platform.EUW1, unlimited);
            SummonerLookup timed = new SummonerLookup(api, cache(), "16.22.1", (done, total, cached, wait) -> { },
                    () -> now.addAndGet(10_000_000_000L), SummonerLookup.SAVE_INTERVAL_NANOS);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<SummonerLookup.Result> running = pool.submit(() -> timed.lookup("Ich#EUW", 3, true));
                // Der Abruf hängt an S3 (wie ein Beenden mitten im Laden): S1 und S2 müssen schon in der Datei stehen.
                long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
                SummonerHistory saved = new SummonerHistory("p1");
                while ((!saved.contains("S1") || !saved.contains("S2")) && System.nanoTime() < deadline) {
                    Thread.sleep(20);
                    Optional<Path> file = cache().file(FileCache.GLOBAL, SummonerHistory.cacheKey("p1"));
                    if (file.isPresent()) {
                        saved = SummonerHistory.read("p1", Files.readAllBytes(file.get()));
                    }
                }
                assertTrue(saved.contains("S1") && saved.contains("S2"), "Zwischenstand gespeichert");
                assertFalse(saved.contains("S3"));
                assertFalse(running.isDone());
                release.countDown();
                assertEquals(3, list(running.get(10, TimeUnit.SECONDS), "matches").size());
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
        }

        @Test
        void cancelStopsLoadingAndReturnsTheMatchesLoadedSoFar() throws Exception {
            respondProfile();
            respondIds(0, 3, "C1", "C2", "C3");
            for (String id : List.of("C1", "C2", "C3")) {
                http.respond(MATCHES + id, match(id, true, 1800));
            }
            CountDownLatch release = http.hold(MATCHES + "C3");
            AtomicBoolean cancel = new AtomicBoolean();
            SummonerLookup cancellable = lookup().cancelWhen(cancel::get);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<SummonerLookup.Result> running = pool.submit(() -> cancellable.lookup("Ich#EUW", 3, true));
                Await.until("zwei Matches geladen", () -> progress.stream().anyMatch(p -> p[0] == 2));
                assertFalse(running.isDone(), "C3 hängt noch");
                cancel.set(true);
                Map<String, Object> result = json(running.get(10, TimeUnit.SECONDS));
                assertEquals(Boolean.TRUE, result.get("cancelled"));
                assertEquals(2, list(result, "matches").size(), "nur die fertigen Matches");
                Path file = cache().file(FileCache.GLOBAL, SummonerHistory.cacheKey("p1")).orElseThrow();
                SummonerHistory saved = SummonerHistory.read("p1", Files.readAllBytes(file));
                assertTrue(saved.contains("C1") && saved.contains("C2"), "Geladenes bleibt gespeichert");
                assertFalse(saved.contains("C3"));
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
        }

        @Test
        void lookupWithoutCancelIsNotMarkedCancelled() throws Exception {
            respondProfile();
            respondIds(0, 1, "N1");
            http.respond(MATCHES + "N1", match("N1", true, 1800));
            assertEquals(Boolean.FALSE, json(lookup().lookup("Ich#EUW", 1, true)).get("cancelled"));
        }
    }

    @Nested
    @DisplayName("Rate-Limit: Hinweis und Rückfall auf den Cache")
    class RateLimit {

        /** Limiter mit 5 Anfragen je Minute, schon ausgeschöpft: jede weitere Anfrage müsste rund 60 s warten. */
        private RiotApiClient exhaustedApi() throws InterruptedException {
            RateLimiter tight = new RateLimiter(List.of(new RateLimiter.Window(5, Duration.ofSeconds(60))));
            for (int i = 0; i < 5; i++) {
                tight.acquire();
            }
            return new RiotApiClient(http, () -> Optional.of("RGAPI-test"), Platform.EUW1, tight);
        }

        @Test
        void rateLimitWaitIsReportedWhileDownloadsAreHeldBack() throws Exception {
            respondProfile();
            respondIds(0, 2, "R1", "R2");
            http.respond(MATCHES + "R1", match("R1", true, 1800)).respond(MATCHES + "R2", match("R2", true, 1800));
            // 4 Profil-Aufrufe und eine ID-Seite passen ins Fenster, die Matches müssen dann rund 60 s warten.
            RateLimiter tight = new RateLimiter(List.of(new RateLimiter.Window(5, Duration.ofSeconds(60))));
            RiotApiClient api = new RiotApiClient(http, () -> Optional.of("RGAPI-test"), Platform.EUW1, tight);
            List<Integer> waits = Collections.synchronizedList(new ArrayList<>());
            SummonerLookup.Progress progress = (done, total, cached, waitSeconds) -> waits.add(waitSeconds);
            AtomicBoolean cancel = new AtomicBoolean();
            SummonerLookup limited = new SummonerLookup(api, cache(), "16.22.1", progress).cancelWhen(cancel::get);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<SummonerLookup.Result> running = pool.submit(() -> limited.lookup("Ich#EUW", 2, true));
                Await.until("Wartezeit gemeldet", () -> waits.stream().anyMatch(w -> w >= SummonerLookup.RATE_LIMIT_NOTICE_SECONDS));
                assertTrue(waits.stream().anyMatch(w -> w > 50), "Wartezeit auf das Rate-Limit gemeldet: " + waits);
                cancel.set(true);
                assertEquals(Boolean.TRUE, json(running.get(10, TimeUnit.SECONDS)).get("cancelled"), "Abbrechen greift auch beim Warten");
            } finally {
                cancel.set(true);
                pool.shutdownNow();
            }
        }

        @Test
        void storedSummonerComesFromTheCacheWhileRateLimited() throws Exception {
            respondProfile();
            respondIds(0, 1, "K1");
            http.respond(MATCHES + "K1", match("K1", true, 1800));
            lookup().lookup("Ich#EUW", 1, true);

            SummonerLookup limited = new SummonerLookup(exhaustedApi(), cache(), "16.22.1", (done, total, cached, wait) -> { });
            // Groß-/Kleinschreibung der Riot-ID egal; ohne Cache-Abkürzung würde die Abfrage rund 60 s warten.
            Map<String, Object> result = json(assertTimeoutPreemptively(Duration.ofSeconds(5),
                    () -> limited.lookup("ich#euw", 20, true)));
            assertEquals(Boolean.TRUE, result.get("fromCache"));
            assertEquals("Ich", result.get("gameName"));
            assertEquals(30, result.get("level"));
            assertEquals(List.of("K1"), ((List<?>) result.get("matches")).stream().map(r -> ((Map<?, ?>) r).get("id")).toList());
        }

        @Test
        void unknownSummonerIsNotServedFromTheCache() throws Exception {
            SummonerLookup limited = new SummonerLookup(exhaustedApi(), cache(), "16.22.1", (done, total, cached, wait) -> { });
            AtomicBoolean cancel = new AtomicBoolean();
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<SummonerLookup.Result> running = pool.submit(() -> limited.cancelWhen(cancel::get).lookup("Fremd#EUW", 20, true));
                Thread.sleep(300);
                assertFalse(running.isDone(), "ohne gespeicherten Stand wartet die Abfrage auf das Rate-Limit");
            } finally {
                cancel.set(true);
                pool.shutdownNow();
            }
        }

        @Test
        void cancelWhileWaitingForTheRateLimitShowsTheStoredSummoner() throws Exception {
            respondProfile();
            respondIds(0, 1, "K1");
            http.respond(MATCHES + "K1", match("K1", true, 1800));
            lookup().lookup("Ich#EUW", 1, true);

            AtomicBoolean cancel = new AtomicBoolean();
            SummonerLookup limited = new SummonerLookup(exhaustedApi(), cache(), "16.22.1", (done, total, cached, wait) -> { })
                    .cancelWhen(cancel::get);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                // „Neu abfragen“ (ohne Cache-Abkürzung) wartet auf das Rate-Limit; Abbrechen = Signal plus Unterbrechung.
                Future<SummonerLookup.Result> running = pool.submit(() -> limited.lookup("Ich#EUW", 20, false));
                Thread.sleep(300);
                cancel.set(true);
                pool.shutdownNow();
                Map<String, Object> result = json(running.get(5, TimeUnit.SECONDS));
                assertEquals(Boolean.TRUE, result.get("fromCache"));
                assertEquals(Boolean.TRUE, result.get("cancelled"));
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Nested
    @DisplayName("Match-Zeilen: Details, Dauer, Queues")
    class MatchRows {

        @Test
        void matchRowsCarryLaneOpponentAndOpggStyleDetails() throws Exception {
            respondProfile();
            respondIds(0, 1, "F1");
            http.respond(MATCHES + "F1", fullMatch(false));

            Map<String, Object> row = list(lookup().lookup("Ich#EUW", 1, true), "matches").getFirst();

            assertEquals(Map.of("key", 91, "name", "Talon"), row.get("opponent"));
            assertEquals("blue", row.get("side"));
            assertEquals(0.5, row.get("kp"));
            assertEquals(0.31, row.get("damageShare"));
            assertEquals(30000L, row.get("damage"));
            assertEquals(true, row.get("laneLead"));
            assertEquals(List.of(2, 0, 0, 0), row.get("multi"));
            assertEquals(3, row.get("controlWards"));
            assertEquals(2, row.get("soloKills"));
            assertEquals(1_700_000_000_000L, row.get("startedAt"));
        }

        @Test
        void durationIsNormalizedToSeconds() {
            ObjectNode info = Json.MAPPER.createObjectNode();
            assertEquals(-1, MatchRow.durationSeconds(info));
            info.put("gameDuration", 1_500_000);
            assertEquals(1500, MatchRow.durationSeconds(info));
            info.put("gameEndTimestamp", 123L);
            info.put("gameDuration", 1500);
            assertEquals(1500, MatchRow.durationSeconds(info));
        }

        @Test
        void matchRowJsonKeepsItsFieldNames() throws Exception {
            ObjectNode stored = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameDuration", 1800).put("gameEndTimestamp", 1L);
            stored.putObject("p").put("teamPosition", "MIDDLE");
            Set<String> base = Set.of("id", "queueId", "mode", "remake", "championKey", "championName", "win", "kills", "deaths",
                    "assists", "cs", "durationSec", "endedAt", "startedAt", "position", "items", "spells");

            Map<String, Object> old = json(MatchRow.of("M", stored));
            assertEquals(base, old.keySet(), "altes Schema: ohne Detailfelder, ohne Konto und Mitspieler");

            Set<String> full = new HashSet<>(base);
            full.addAll(List.of("side", "kp", "damage", "damageShare", "damageTaken", "gold", "vision", "wardsPlaced",
                    "wardsKilled", "controlWards", "multi", "soloKills", "laneLead", "opponent", "account", "matchId"));
            stored.put("x", SummonerHistory.SCHEMA);
            assertEquals(full, json(MatchRow.of("M", stored).forAccount(0)).keySet(), "fehlende Riot-Werte bleiben als null");
        }

        @Test
        void arenaIsRecognisedByGameModeForAnyQueueNumber() {
            assertEquals("Arena", MatchRow.modeLabel(1750, "CHERRY"));
            assertEquals("Arena", MatchRow.modeLabel(1700, "CHERRY"));
        }

        @Test
        void rankedQueuesBeyondSoloAndFlexAreLabelled() {
            assertEquals("Solo/Duo", RankedEntry.queueLabel("RANKED_SOLO_5x5"));
            assertEquals("Flex", RankedEntry.queueLabel("RANKED_FLEX_SR"));
            assertEquals("Teamranked 5v5", RankedEntry.queueLabel("RANKED_TEAM_5x5"));
            assertEquals("Flex tt", RankedEntry.queueLabel("RANKED_FLEX_TT"));
        }

        @Test
        void queue710IsShownAsTeamRanked() {
            assertEquals("5v5 Teamranked", MatchRow.modeLabel(710, "CLASSIC"));
        }

        @Test
        void practiceToolQueueIsExcluded() {
            assertTrue(MatchRow.isExcluded(3140));
            assertFalse(MatchRow.isExcluded(420));
        }

        @Test
        void customGameQueuesAreMergedToCustomGames() {
            assertEquals("Custom Games", MatchRow.modeLabel(0, "CLASSIC"));
            assertEquals("Custom Games", MatchRow.modeLabel(3100, "CLASSIC"));
            assertEquals("Custom Games", MatchRow.modeLabel(3130, "CLASSIC"));
        }

        @Test
        void undocumentedQueuesKeepModeAndNumber() {
            assertEquals("Summoner's Rift (Queue 9999)", MatchRow.modeLabel(9999, "CLASSIC"));
            assertEquals("Queue 9999", MatchRow.modeLabel(9999, ""));
        }
    }
}
