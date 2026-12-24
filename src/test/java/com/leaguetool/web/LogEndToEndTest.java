package com.leaguetool.web;

import com.leaguetool.data.http.HttpResult;
import com.leaguetool.log.AppLog;
import com.leaguetool.log.TestLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Vom Aufruf über HTTP bis in die Protokolldatei: Fehler stehen darin, Key und Spielername nie. */
class LogEndToEndTest extends WebServerTestBase {

    private static final String PLAYER = "Hide on bush";
    private static final String ACCOUNT =
            "https://europe.api.riotgames.com/riot/account/v1/accounts/by-riot-id/Hide%20on%20bush/KR1";
    private static final String SUMMONER = "/api/summoner?riotId=Hide%20on%20bush%23KR1&platform=euw1";

    private TestLog log;

    @BeforeEach
    void installLog() {
        log = TestLog.install(home);
        AppLog.secret(settings::riotApiKey);
    }

    @AfterEach
    void closeLog() {
        ctx.awaitData(); // ein laufendes Laden soll nicht nach dem Test noch schreiben
        log.close();
    }

    private void assertNothingPrivate() {
        for (String text : new String[] {log.text(), log.console()}) {
            for (String secret : new String[] {SECRET_KEY, "secret-test-key", PLAYER, "Hide%20on%20bush", "KR1"}) {
                assertFalse(text.contains(secret), () -> secret + " steht im Protokoll:\n" + text);
            }
        }
    }

    @Test
    void localFileErrorsAreLogged() throws Exception {
        Files.writeString(home.resolve("modern-ui"), "Datei statt Ordner");

        assertEquals(500, send("PUT", "/api/ui-state", "{\"theme\":\"light\"}").statusCode());

        String text = log.text();
        assertTrue(text.contains("WARNING web.ApiRoutes: Lokale Datei konnte nicht gelesen oder gespeichert werden"), text);
        assertTrue(text.contains("java.nio.file.FileAlreadyExistsException: "), text);
        assertTrue(text.contains("at com.leaguetool.web."), text);
        assertFalse(text.contains(home.toString()), text);
        assertNothingPrivate();
    }

    @Test
    void failedRiotLookupIsLoggedWithoutNameAndKey() throws Exception {
        settings.setRiotEnabled(true);
        fake.respond(ACCOUNT, new HttpResult(400, ("Fehler zu " + PLAYER).getBytes(StandardCharsets.UTF_8), Map.of()));

        HttpResponse<String> response = get(SUMMONER);

        assertEquals(502, response.statusCode(), response.body());
        String text = log.text();
        assertTrue(text.contains("INFO web.SummonerEndpoint: Riot-Abfrage fehlgeschlagen (Status 400)"), text);
        assertTrue(text.contains("com.leaguetool.data.riot.RiotApiException: (Text ausgelassen)"), text);
        assertNothingPrivate();
    }

    @Test
    void unreadableAnswersAreLoggedAs502WithTheShortRequest() throws Exception {
        settings.setRiotEnabled(true);
        fake.respond(ACCOUNT, "{\"gameName\":\"" + PLAYER);

        assertEquals(502, get(SUMMONER).statusCode());

        String text = log.text();
        assertTrue(text.contains("Abruf externer Daten fehlgeschlagen (502): GET /api/summoner\n"), text);
        assertNothingPrivate();
    }

    @Test
    void notFoundAtRiotIsNotLogged() throws Exception {
        settings.setRiotEnabled(true);

        assertEquals(404, get(SUMMONER).statusCode()); // der Fake antwortet auf Unbekanntes mit 404

        assertFalse(log.text().contains("web."), log.text());
    }

    @Test
    void offlineModeIsNotLogged() throws Exception {
        settings.setRiotEnabled(true);
        settings.setOffline(true);

        assertEquals(502, get(SUMMONER).statusCode());

        assertFalse(log.text().contains("WARNING"), log.text());
        assertFalse(log.text().contains("502"), log.text());
    }

    @Test
    void damagedArchiveEntriesAreReported() throws Exception {
        Files.writeString(settings.draftArchiveFile(), "{\"version\":1,\"entries\":[{\"id\":\"" + PLAYER + "\"}]}");

        assertEquals(200, get("/api/draft-archive").statusCode());

        assertTrue(log.text().contains("Draft-Archiv: 1 beschädigte Einträge übersprungen"), log.text());
        assertNothingPrivate();
    }

    @Test
    void shortRequestKeepsOnlyMethodAndFirstPart() {
        assertEquals("GET /api/summoner", WebServer.shortRequest("GET /api/summoner/match/EUW1_1/player/2"));
        assertEquals("POST /api/draft-archive", WebServer.shortRequest("POST /api/draft-archive"));
        assertEquals("GET /img", WebServer.shortRequest("GET /img/16.1.1/champion/Aatrox.png"));
        assertEquals("eine Anfrage", WebServer.shortRequest("GET test"));
    }
}
