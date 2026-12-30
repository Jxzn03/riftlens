package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.http.HttpResult;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.leaguetool.web.DraftFiles.ID;
import static com.leaguetool.web.DraftFiles.teams;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Summoner-Suche, eigene Konten und Live-Spiel über HTTP. */
class SummonerEndpointTest extends WebServerTestBase {

    private static final String ACCOUNT = "https://europe.api.riotgames.com/riot/account/v1/accounts/by-riot-id/Test%20Name/EUW";
    private static final String MATCHES = "https://europe.api.riotgames.com/lol/match/v5/matches/";
    private static final String PLATFORM = "https://euw1.api.riotgames.com/lol/";

    private static final String SUMMONER_URL = "/api/summoner?riotId=Test%20Name%23EUW&platform=euw1&count=3";

    private static String match(int queue, String mode, boolean win, int seconds) {
        return "{\"info\":{\"queueId\":" + queue + ",\"gameMode\":\"" + mode + "\",\"gameDuration\":" + seconds
                + ",\"gameEndTimestamp\":1700000000000,\"gameCreation\":1699999000000,\"participants\":["
                + "{\"puuid\":\"andere\",\"championId\":1,\"win\":" + !win + "},"
                + "{\"puuid\":\"p1\",\"championId\":103,\"championName\":\"Ahri\",\"teamPosition\":\"MIDDLE\",\"win\":" + win
                + ",\"kills\":7,\"deaths\":2,\"assists\":5,\"totalMinionsKilled\":180,\"neutralMinionsKilled\":4,"
                + "\"summoner1Id\":4,\"summoner2Id\":14,\"item0\":3089,\"item1\":0}]}}";
    }

    private void respondSummoner() {
        settings.setRiotEnabled(true);
        fake.respond(ACCOUNT, "{\"puuid\":\"p1\",\"gameName\":\"Test Name\",\"tagLine\":\"EUW\"}")
                .respond(PLATFORM + "summoner/v4/summoners/by-puuid/p1", "{\"summonerLevel\":321,\"profileIconId\":29}")
                .respond(PLATFORM + "league/v4/entries/by-puuid/p1", "[{\"queueType\":\"RANKED_SOLO_5x5\",\"tier\":\"EMERALD\","
                        + "\"rank\":\"II\",\"leaguePoints\":55,\"wins\":60,\"losses\":40},{\"queueType\":\"CHERRY\",\"wins\":1,\"losses\":1}]")
                .respond(PLATFORM + "champion-mastery/v4/champion-masteries/by-puuid/p1",
                        "[{\"championId\":103,\"championLevel\":12,\"championPoints\":250000,\"lastPlayTime\":1700000000000}]")
                .respond(MATCHES + "by-puuid/p1/ids?start=0&count=3", "[\"EUW1_1\",\"EUW1_2\",\"EUW1_3\"]")
                .respond(MATCHES + "EUW1_1", match(420, "CLASSIC", true, 1800))
                .respond(MATCHES + "EUW1_2", match(450, "ARAM", false, 1200))
                .respond(MATCHES + "EUW1_3", match(99999, "NEWMODE", false, 1200));
    }

    /** Ein gewertetes Spiel 5 gegen 5 mit Timeline; liefert deren URL. */
    private String respondRatedMatch() throws Exception {
        respondSummoner();
        String[] roles = {"TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY"};
        StringBuilder players = new StringBuilder();
        StringBuilder gold = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            players.append(i == 0 ? "" : ",").append("{\"puuid\":\"p").append(i).append("\",\"championId\":103,\"teamId\":")
                    .append(i < 5 ? 100 : 200).append(",\"win\":").append(i < 5).append(",\"teamPosition\":\"").append(roles[i % 5])
                    .append("\",\"kills\":3,\"deaths\":3,\"assists\":3,\"goldEarned\":10000}");
            gold.append(i == 0 ? "" : ",").append("\"").append(i + 1).append("\":{\"totalGold\":").append(5000 + 100 * i).append("}");
        }
        fake.respond(MATCHES + "EUW1_1", "{\"info\":{\"queueId\":420,\"gameMode\":\"CLASSIC\",\"gameDuration\":1800,"
                + "\"gameEndTimestamp\":1700000000000,\"gameCreation\":1699999000000,\"participants\":[" + players + "]}}");
        String timeline = MATCHES + "EUW1_1/timeline";
        fake.respond(timeline, "{\"info\":{\"frames\":[{\"timestamp\":900000,\"participantFrames\":{" + gold + "},\"events\":[]}]}}");
        return timeline;
    }

    /** Wartet, bis die Zeitpunkte aus der Timeline im Hintergrund gespeichert sind. */
    private JsonNode awaitMoments(String ratings) throws Exception {
        long end = System.nanoTime() + 20_000_000_000L;
        JsonNode moments;
        do {
            Thread.sleep(20);
            moments = sendJson("POST", "/api/summoner/moments", ratings).path("moments");
        } while (moments.isEmpty() && System.nanoTime() < end);
        assertEquals(1, moments.size(), moments.toString());
        return moments;
    }

    @Test
    void summonerLookupDeliversProfileRanksMasteryAndMatches() throws Exception {
        respondSummoner();
        HttpResponse<String> response = get(SUMMONER_URL);
        assertEquals(200, response.statusCode(), response.body());
        assertFalse(response.body().contains(SECRET_KEY));
        JsonNode r = json.readTree(response.body());
        assertEquals("Test Name", r.path("gameName").asText());
        assertEquals(321, r.path("level").asInt());
        assertTrue(r.path("icon").asText().endsWith("/profileicon/29.png"));
        assertEquals(1, r.path("ranked").size(), "nur Solo und Flex");
        assertEquals("Emerald", r.path("ranked").path(0).path("tier").asText());
        assertEquals(0.6, r.path("ranked").path(0).path("winRate").asDouble(), 1e-9);
        assertEquals(250000, r.path("mastery").path(0).path("points").asLong());

        JsonNode first = r.path("matches").path(0);
        assertEquals(3, r.path("matches").size());
        assertEquals("Ranked Solo/Duo", first.path("mode").asText());
        assertEquals(103, first.path("championKey").asInt());
        assertEquals(184, first.path("cs").asInt());
        assertEquals("Mid", first.path("position").asText());
        assertEquals(1, first.path("items").size(), "leere Slots fallen weg");
        assertFalse(first.path("remake").asBoolean());
        assertEquals("ARAM", r.path("matches").path(1).path("mode").asText());
        assertEquals("NEWMODE (Queue 99999)", r.path("matches").path(2).path("mode").asText(), "unbekannte Queue wird nicht geraten");

        JsonNode rec = r.path("recommendations");
        assertEquals("no-meta", rec.path("status").asText(), rec.toString());
        assertEquals("Mid", rec.path("mainRoleLabel").asText());
        assertTrue(rec.has("lolalytics"));
        assertFalse(rec.has("bans"), "ohne Tierliste keine Bans, auch nicht als null");
    }

    @Test
    void repeatedSummonerLookupTakesMatchesFromCache() throws Exception {
        respondSummoner();
        assertEquals(200, get(SUMMONER_URL).statusCode());
        long before = fake.requests().stream().filter(u -> u.endsWith("EUW1_1")).count();
        assertEquals(200, get(SUMMONER_URL).statusCode());
        assertEquals(before, fake.requests().stream().filter(u -> u.endsWith("EUW1_1")).count());
    }

    @Test
    void summonerErrorsAreExplained() throws Exception {
        assertEquals(412, get(SUMMONER_URL).statusCode(), "ohne aktivierte Riot-API");
        settings.setRiotEnabled(true);

        HttpResponse<String> badFormat = get("/api/summoner?riotId=OhneTag&platform=euw1");
        assertEquals(400, badFormat.statusCode());
        assertTrue(badFormat.body().contains("Name#TAG"));

        HttpResponse<String> unknown = get(SUMMONER_URL);
        assertEquals(404, unknown.statusCode());
        assertTrue(unknown.body().contains("nicht gefunden"));

        fake.respond(ACCOUNT, new HttpResult(403, new byte[0], Map.of()));
        HttpResponse<String> expired = get(SUMMONER_URL);
        assertEquals(403, expired.statusCode());
        assertTrue(expired.body().contains("abgelaufen"));
        assertFalse(expired.body().contains(SECRET_KEY));
    }

    /** Die Zeitpunkte für die Rekorde kommen erst nach der Antwort: Die Timeline hängt hier, das Profil ist trotzdem da. */
    @Test
    void ownProfileDoesNotWaitForTheTimelines() throws Exception {
        String timeline = respondRatedMatch();
        CountDownLatch hold = fake.hold(timeline);
        assertEquals(200, send("POST", "/api/summoner/own", "{\"riotId\":\"Test Name#EUW\",\"platform\":\"euw1\"}").statusCode());
        String ratings = "{\"riotId\":\"Test Name#EUW\",\"platform\":\"euw1\",\"matches\":[{\"id\":\"EUW1_1\",\"champion\":103}]}";
        try {
            HttpResponse<String> profile = CompletableFuture.supplyAsync(() -> {
                try {
                    return get(SUMMONER_URL);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).get(20, TimeUnit.SECONDS);
            assertEquals(200, profile.statusCode(), profile.body());
            assertTrue(json.readTree(profile.body()).path("own").asBoolean());
            JsonNode before = sendJson("POST", "/api/summoner/ratings", ratings);
            assertEquals(1, before.path("ratings").size(), before.toString());
            assertEquals(0, sendJson("POST", "/api/summoner/moments", ratings).path("moments").size());
        } finally {
            hold.countDown();
        }
        JsonNode moments = awaitMoments(ratings);
        assertTrue(moments.elements().next().path("kills10").isNumber());
    }

    /** Die Evaluation liest nur den Cache: kein Riot-Aufruf, auch nicht für eine fehlende Timeline. */
    @Test
    void evaluationComparesWithTheLaneOpponentFromTheCache() throws Exception {
        String timeline = respondRatedMatch();
        String request = "{\"riotId\":\"Test Name#EUW\",\"platform\":\"euw1\"}";
        assertEquals(200, get(SUMMONER_URL).statusCode());
        int before = fake.requests().size();

        JsonNode answer = sendJson("POST", "/api/summoner/evaluation", request);

        assertEquals(before, fake.requests().size());
        assertFalse(fake.requests().contains(timeline));
        assertEquals(10, answer.path("minGames").asInt());
        JsonNode role = answer.path("roles").path(0);
        assertEquals("JUNGLE", role.path("role").asText(), answer.toString());
        assertEquals(1, role.path("games").asInt());
        assertEquals(0, role.path("focus").size(), "ein Spiel reicht für keine Empfehlung");
        assertFalse(answer.toString().contains("p6"), "keine PUUIDs");
        assertEquals(103, answer.path("champions").path(0).path("key").asInt());
        JsonNode other = sendJson("POST", "/api/summoner/evaluation", request.replace("}", ",\"champion\":1}"));
        assertEquals(0, other.path("roles").size(), "Champion-Filter");
        assertEquals(1, other.path("champions").size(), "Auswahl bleibt vollständig");
    }

    /** Favoriten bekommen die Timelines wie eigene Konten, andere fremde Profile nicht. */
    @Test
    void timelinesAreAlsoLoadedForFavorites() throws Exception {
        String timeline = respondRatedMatch();
        String ratings = "{\"riotId\":\"Test Name#EUW\",\"platform\":\"euw1\",\"matches\":[{\"id\":\"EUW1_1\",\"champion\":103}]}";
        assertEquals(200, get(SUMMONER_URL).statusCode());
        assertEquals(0, sendJson("POST", "/api/summoner/moments", ratings).path("moments").size());
        assertFalse(fake.requests().contains(timeline), "fremdes Profil");

        send("PUT", "/api/ui-state", "{\"summonerFavorites\":[{\"riotId\":\"test name#euw\",\"platform\":\"euw1\"}]}");
        JsonNode profile = getJson(SUMMONER_URL);

        assertFalse(profile.path("own").asBoolean());
        awaitMoments(ratings);
        assertTrue(fake.requests().contains(timeline));
    }

    @Test
    void ownAccountsAreStoredLocallyAndReadByTheDraftWithoutRiotCalls() throws Exception {
        assertEquals(0, getJson("/api/summoner/own").path("accounts").size());
        respondSummoner();
        assertEquals(200, get(SUMMONER_URL).statusCode());
        fake.respond("https://europe.api.riotgames.com/riot/account/v1/accounts/by-riot-id/Zweit/EUW",
                "{\"puuid\":\"p2\",\"gameName\":\"Zweit\",\"tagLine\":\"EUW\"}");

        HttpResponse<String> saved = send("POST", "/api/summoner/own", "{\"riotId\":\" Test Name#EUW \",\"platform\":\"euw1\"}");
        assertEquals(200, saved.statusCode(), saved.body());
        assertEquals("Test Name#EUW", json.readTree(saved.body()).path("accounts").path(0).path("riotId").asText(), "Riot-ID laut Riot, ohne Leerraum");
        assertFalse(saved.body().contains("p1"), "PUUID bleibt im Backend");
        send("POST", "/api/summoner/own", "{\"riotId\":\"Zweit#EUW\",\"platform\":\"euw1\"}");
        send("POST", "/api/summoner/own", "{\"riotId\":\"Test Name#EUW\",\"platform\":\"euw1\"}");

        int before = fake.requests().size();
        settings.setRiotEnabled(false);
        JsonNode own = getJson("/api/summoner/own");
        assertEquals(before, fake.requests().size(), "Draft-Abfrage ohne Riot-Aufruf, auch ohne aktivierte Riot-API");
        assertEquals(List.of("Test Name#EUW", "Zweit#EUW"), List.of(own.path("accounts").path(0).path("riotId").asText(),
                own.path("accounts").path(1).path("riotId").asText()), "zwei Konten, dasselbe Konto nur einmal");
        assertTrue(own.path("matchups").path("own").has("103"), "Bilanz über alle Konten");
        JsonNode mastery = own.path("mastery");
        assertEquals(250_000, mastery.path("champions").path(0).path("points").asLong(), "Mastery Points aus dem gespeicherten Profil");
        assertTrue(mastery.path("unknownRating").asDouble() < 0, "ohne Punkte ein Abzug");
        assertEquals("Zweit#EUW", mastery.path("missing").path(0).asText(), "Konto ohne gespeichertes Profil");

        JsonNode combined = getJson("/api/summoner/combined");
        assertTrue(combined.path("combined").asBoolean());
        assertEquals("Alle meine Konten", combined.path("gameName").asText(), "Profilfelder wie bei einem Konto");
        assertEquals(3, combined.path("matches").size());
        assertEquals(2, combined.path("accounts").size());
        assertFalse(combined.path("riotNote").asText().isEmpty(), "ohne Riot-API: Hinweis statt Rängen");
        assertFalse(combined.has("fromCache"));
        assertEquals(before, fake.requests().size(), "nur Cache");

        assertEquals(200, send("POST", "/api/summoner/own", "{\"riotId\":\"test name#euw\",\"platform\":\"euw1\",\"remove\":true}").statusCode());
        JsonNode left = getJson("/api/summoner/own");
        assertEquals(1, left.path("accounts").size());
        assertEquals("Zweit#EUW", left.path("accounts").path(0).path("riotId").asText());
    }

    @Test
    void combinedAccountsUseStoredRanksWhileRateLimited() throws Exception {
        respondSummoner();
        assertEquals(200, get(SUMMONER_URL).statusCode());
        send("POST", "/api/summoner/own", "{\"riotId\":\"Test Name#EUW\",\"platform\":\"euw1\"}");
        JsonNode fresh = getJson("/api/summoner/combined");

        ctx.riotLimiter().pauseUntil(System.nanoTime() + 60_000_000_000L);
        int before = fake.requests().size();
        JsonNode limited = getJson("/api/summoner/combined");

        assertEquals(before, fake.requests().size(), "im Rate-Limit kein Riot-Aufruf");
        assertEquals(fresh.path("ranked"), limited.path("ranked"), "Ränge aus dem gespeicherten Profil");
        assertEquals(fresh.path("mastery"), limited.path("mastery"));
        assertEquals(fresh.path("matches"), limited.path("matches"));
        assertTrue(limited.path("riotNote").asText().contains("Rate-Limit"), limited.path("riotNote").asText());
    }

    @Test
    void liveGameShowsNamesAndRanksAndLoadsChampionWinRateOnDemand() throws Exception {
        respondSummoner();
        String spectator = PLATFORM + "spectator/v5/active-games/by-summoner/p1";
        fake.respond(spectator, "{\"gameId\":5,\"gameQueueConfigId\":420,\"gameMode\":\"CLASSIC\",\"gameStartTime\":1,"
                        + "\"participants\":[{\"puuid\":\"p1\",\"teamId\":100,\"championId\":103,\"riotId\":\"Test Name#EUW\",\"spell1Id\":4,\"spell2Id\":14},"
                        + "{\"puuid\":\"foe\",\"teamId\":200,\"championId\":91,\"riotId\":\"Gegner#X1\",\"spell1Id\":4,\"spell2Id\":12}],"
                        + "\"bannedChampions\":[{\"championId\":157,\"teamId\":200,\"pickTurn\":1},{\"championId\":-1,\"teamId\":100}]}")
                .respond(PLATFORM + "league/v4/entries/by-puuid/foe", "[{\"queueType\":\"RANKED_SOLO_5x5\",\"tier\":\"GOLD\","
                        + "\"rank\":\"I\",\"leaguePoints\":10,\"wins\":5,\"losses\":5}]")
                .respond(MATCHES + "by-puuid/foe/ids?queue=420&start=0&count=20", "[\"EUW1_F\"]")
                .respond(MATCHES + "EUW1_F", "{\"info\":{\"gameDuration\":1800,\"gameEndTimestamp\":1,\"participants\":["
                        + "{\"puuid\":\"foe\",\"championId\":91,\"win\":true}]}}");

        JsonNode live = getJson("/api/summoner/live?riotId=Test%20Name%23EUW&platform=euw1");
        assertTrue(live.path("inGame").asBoolean());
        JsonNode foe = live.path("teams").path(1).path("players").path(0);
        assertEquals("Gegner", foe.path("name").asText());
        assertEquals("Gold", foe.path("solo").path("tier").asText());
        assertFalse(foe.has("champion"), "Champion-Winrate anderer Spieler nur auf Knopfdruck");
        assertEquals(List.of(157), integers(live.path("teams").path(1).path("bans")));
        assertFalse(live.toString().contains("\"foe\""), "PUUIDs gehen nicht an die Oberfläche");
        assertEquals(0, fake.requests().stream().filter(u -> u.contains("by-puuid/foe/ids")).count());

        JsonNode wr = getJson("/api/summoner/live/" + foe.path("slot").asInt() + "/champion");
        assertEquals(1, wr.path("games").asInt());
        assertEquals(1, wr.path("wins").asInt());

        fake.respond(spectator, new HttpResult(404, new byte[0], Map.of()));
        assertFalse(getJson("/api/summoner/live?riotId=Test%20Name%23EUW&platform=euw1").path("inGame").asBoolean());
        assertEquals(409, get("/api/summoner/live/1/champion").statusCode(), "nach Spielende kein alter Platz");
    }
}
