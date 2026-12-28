package com.leaguetool.web;

import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.data.http.HttpResult;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsPages;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.data.lolalytics.LolalyticsLane;
import com.leaguetool.data.lolalytics.LolalyticsUrls;
import com.leaguetool.log.TestLog;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.testutil.Fixtures;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Echter Server mit festen Beispieldaten für die Tests der Oberfläche. Alle Antworten von außen sind hinterlegt, Bilder
 * sind ein leerer Punkt, Spielernamen erfunden.
 */
final class UiServer implements AutoCloseable {

    static final String RIOT_ID = "Testspieler Eins#TEST";

    private static final String BASE = "https://dd.test";
    private static final String TIER = "emerald_plus";
    private static final byte[] PIXEL = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
    private static final int AHRI = 103;
    private static final int AATROX = 266;
    private static final int WUKONG = 62;
    private static final String[] ROLES = {"TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY"};

    private final WebContext ctx;
    private final WebServer server;
    private final TestLog log;

    private UiServer(WebContext ctx, WebServer server, TestLog log) {
        this.ctx = ctx;
        this.server = server;
        this.log = log;
    }

    static UiServer start(Path home) throws IOException {
        AppSettings settings = AppSettings.load(home);
        settings.setWikiEnabled(false);
        settings.setOpggEnabled(false);
        settings.setUpdateCheckEnabled(false);
        settings.setStoredRiotApiKey("RGAPI-ui-test");
        settings.setRiotEnabled(true);
        settings.save();
        FakeHttpFetcher fake = new FakeHttpFetcher()
                .respond(BASE + "/api/versions.json", Fixtures.read("ddragon/versions.json"))
                .respondDataDragon(BASE, "16.22.1");
        respondLolalytics(fake);
        respondRiot(fake);
        HttpFetcher fetcher = (url, headers) -> url.matches(".*\\.(png|jpg|webp)")
                ? new HttpResult(200, PIXEL, Map.of()) : fake.get(url, headers);
        fillLolalyticsCache(settings, fake);
        TestLog log = TestLog.install(home);
        WebContext ctx = new WebContext(settings, fetcher, BASE);
        ctx.setFolderOpener(folder -> { }); // nie ein echtes Fenster öffnen
        WebServer server = WebServer.start(ctx, 0);
        ctx.reload().join();
        return new UiServer(ctx, server, log);
    }

    private static void respondLolalytics(FakeHttpFetcher fake) {
        double[][] champions = {{AHRI, 53, 80_000}, {AATROX, 51, 60_000}, {WUKONG, 52, 70_000}};
        fake.respond(LolalyticsUrls.tierList(TIER, "all"), LolalyticsPages.laneTierList("middle", 51, champions));
        for (Role role : Role.values()) {
            String lane = LolalyticsClient.lane(role);
            fake.respond(LolalyticsUrls.tierList(TIER, lane), LolalyticsPages.laneTierList(lane, 51, champions));
            for (int c : new int[] {AHRI, AATROX, WUKONG}) {
                fake.respond(LolalyticsUrls.build("c" + c, TIER, lane), LolalyticsPages.build());
                fake.respond(LolalyticsUrls.team("c" + c, TIER, lane), LolalyticsPages.team(WUKONG, 55, 9000));
            }
        }
    }

    /**
     * Füllt den Lolalytics-Cache über einen Client ohne Drosselung. Der Server liest danach nur den Cache: Seine Pause von
     * 2 s je Abruf würde die Tests sonst um Minuten verlängern.
     */
    private static void fillLolalyticsCache(AppSettings settings, FakeHttpFetcher fake) throws IOException {
        LolalyticsClient client = new LolalyticsClient(fake, new FileCache(settings.cacheDir()), Duration.ZERO);
        LolalyticsSegment segment = LolalyticsSegment.global(TIER);
        LolalyticsPeriod period = LolalyticsPeriod.LAST_30_DAYS;
        client.fullTierList(segment, LolalyticsLane.ALL, period, LolalyticsClient.Read.FETCH);
        for (Role role : Role.values()) {
            LolalyticsLane lane = LolalyticsLane.of(role);
            client.fullTierList(segment, lane, period, LolalyticsClient.Read.FETCH);
            for (int c : new int[] {AHRI, AATROX, WUKONG}) {
                client.build("c" + c, segment, lane, period, LolalyticsClient.Read.FETCH);
                client.teammates("c" + c, segment, lane, LolalyticsClient.Read.FETCH);
            }
        }
    }

    private static void respondRiot(FakeHttpFetcher fake) {
        String region = "https://europe.api.riotgames.com/";
        String platform = "https://euw1.api.riotgames.com/lol/";
        fake.respond(region + "riot/account/v1/accounts/by-riot-id/Testspieler%20Eins/TEST",
                        "{\"puuid\":\"p2\",\"gameName\":\"Testspieler Eins\",\"tagLine\":\"TEST\"}")
                .respond(platform + "summoner/v4/summoners/by-puuid/p2", "{\"summonerLevel\":321,\"profileIconId\":29}")
                .respond(platform + "league/v4/entries/by-puuid/p2", "[{\"queueType\":\"RANKED_SOLO_5x5\",\"tier\":\"EMERALD\","
                        + "\"rank\":\"II\",\"leaguePoints\":55,\"wins\":60,\"losses\":40}]")
                .respond(platform + "champion-mastery/v4/champion-masteries/by-puuid/p2",
                        "[{\"championId\":103,\"championLevel\":12,\"championPoints\":250000,\"lastPlayTime\":1700000000000}]");
        for (int count : new int[] {10, 20, 30, 50, 100}) {
            fake.respond(region + "lol/match/v5/matches/by-puuid/p2/ids?start=0&count=" + count, "[\"EUW1_1\",\"EUW1_2\"]");
        }
        fake.respond(region + "lol/match/v5/matches/EUW1_1", match(true)).respond(region + "lol/match/v5/matches/EUW1_2", match(false));
        String gold = IntStream.range(0, 10).mapToObj(i -> "\"" + (i + 1) + "\":{\"totalGold\":" + (5000 + 100 * i) + "}")
                .collect(Collectors.joining(","));
        for (String id : List.of("EUW1_1", "EUW1_2")) {
            fake.respond(region + "lol/match/v5/matches/" + id + "/timeline",
                    "{\"info\":{\"frames\":[{\"timestamp\":900000,\"participantFrames\":{" + gold + "},\"events\":[]}]}}");
        }
    }

    private static String match(boolean win) {
        int[] champions = {AATROX, WUKONG, AHRI, AATROX, WUKONG};
        String players = IntStream.range(0, 10).mapToObj(i -> "{\"puuid\":\"p" + i + "\",\"riotIdGameName\":\"Mitspieler " + i
                + "\",\"riotIdTagline\":\"TEST\",\"championId\":" + champions[i % 5] + ",\"championName\":\"Ahri\",\"teamId\":" + (i < 5 ? 100 : 200)
                + ",\"win\":" + (i < 5 == win) + ",\"teamPosition\":\"" + ROLES[i % 5] + "\",\"kills\":7,\"deaths\":2,\"assists\":5,"
                + "\"totalMinionsKilled\":180,\"goldEarned\":10000,\"totalDamageDealtToChampions\":" + (20000 + i)
                + ",\"summoner1Id\":4,\"summoner2Id\":14,\"item0\":3089}").collect(Collectors.joining(","));
        return "{\"info\":{\"queueId\":420,\"gameMode\":\"CLASSIC\",\"gameDuration\":1800,\"gameEndTimestamp\":1700000000000,"
                + "\"gameCreation\":1699999000000,\"participants\":[" + players + "]}}";
    }

    /** Adresse einer neuen Sitzung mit frischem Zustand der Oberfläche. */
    String url() throws IOException {
        Files.deleteIfExists(ctx.settings().uiStateFile());
        return server.entryUrl();
    }

    /** Adresse einer neuen Sitzung mit dem gespeicherten Zustand der Oberfläche, wie nach einem Neustart. */
    String restartUrl() {
        return server.entryUrl();
    }

    /** Inhalt der Protokolldatei. */
    String log() {
        return log.text();
    }

    WebContext context() {
        return ctx;
    }

    @Override
    public void close() {
        ctx.awaitData();
        server.close();
        ctx.close();
        log.close();
    }
}
