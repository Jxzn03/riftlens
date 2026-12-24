package com.leaguetool.web;

import com.leaguetool.log.AppLog;
import com.leaguetool.log.TestLog;
import com.leaguetool.testutil.MovableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fehler der Oberfläche: stehen lesbar im Protokoll, Namen, Kennungen, Key und Champions nie. */
class ClientErrorEndpointTest extends WebServerTestBase {

    private static final String PATH = "/api/client-errors";
    private static final String ENTRY = "WARNING ui: Fehler in der Oberfläche";
    private static final String DROPPED = "Zu viele Fehlermeldungen aus der Oberfläche";
    private static final String PUUID = "Xy7_kQ2mNp-9aBcDeFgHiJkLmNoPqRsTuVwXyZ0123456789abcdefghijklmnopqrstuvwx";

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

    private String body(Object kind, Object view, Object name, Object message, Object stack) throws Exception {
        return json.writeValueAsString(Map.of("kind", kind, "view", view, "name", name, "message", message,
                "stack", stack));
    }

    /** Gültige Meldung; {@code line} macht die oberste Stapelzeile und damit den Eintrag unterscheidbar. */
    private String error(int line) throws Exception {
        return body("render", "draft", "TypeError", "Cannot read properties of undefined (reading 'role')",
                "TypeError: Cannot read properties of undefined (reading 'role')\n"
                        + "    at DraftView (" + server.baseUrl() + "/js/draft.js:" + line + ":34)\n"
                        + "    at " + server.baseUrl() + "/js/main.js:2:3");
    }

    private void assertReported(String body) throws Exception {
        HttpResponse<String> response = send("POST", PATH, body);
        assertEquals(200, response.statusCode(), response.body());
        assertTrue(json.readTree(response.body()).path("ok").asBoolean());
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test
    void errorIsReadableInTheLog() throws Exception {
        assertReported(error(12));

        String text = log.text();
        assertTrue(text.contains(ENTRY + " (render, draft): TypeError: Cannot read properties of undefined "
                + "(reading 'role')\n    at DraftView (/js/draft.js:12:34)\n    at /js/main.js:2:3"), text);
        assertFalse(text.contains("127.0.0.1"), text);
    }

    @Test
    void emptyAndNonTextFieldsCountAsEmpty() throws Exception {
        assertReported("{}");
        assertReported("{\"kind\":[\"render\"],\"view\":7,\"name\":{\"a\":\"Faker\"},\"message\":[\"Faker\"],"
                + "\"stack\":null,\"extra\":\"Faker\"}");

        String text = log.text();
        assertTrue(text.contains(ENTRY + " (unbekannt, unbekannt): Fehler: (Text ausgelassen)"), text);
        assertFalse(text.contains("Faker"), text);
    }

    @Test
    void needsSessionAndOwnOrigin() throws Exception {
        URI uri = URI.create(server.baseUrl() + PATH);
        HttpRequest anonymous = request(uri).POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        HttpRequest foreign = request(uri).header("Cookie", server.sessionCookie()).header("Origin", "http://evil.test")
                .POST(HttpRequest.BodyPublishers.ofString("{}")).build();

        assertEquals(401, http.send(anonymous, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(403, http.send(foreign, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertFalse(log.text().contains(ENTRY), log.text());
    }

    @Test
    void tooLargeBodiesAreRejected() throws Exception {
        String start = "{\"message\":\"";
        String fits = start + "a".repeat(ClientErrorEndpoint.MAX_BODY - start.length() - 2) + "\"}";

        assertReported(fits);
        assertEquals(413, send("POST", PATH, fits.replace("\"}", "a\"}")).statusCode());
        assertEquals(1, count(log.text(), ENTRY));
    }

    @Test
    void brokenJsonIsRejectedWithoutLoggingIt() throws Exception {
        for (String body : new String[] {"{\"name\":\"Faker", "[\"Faker\"]", "\"Faker\"", "", "\u0000\u0000\u0000{"}) {
            assertEquals(400, send("POST", PATH, body).statusCode(), body);
        }
        assertFalse(log.text().contains("Faker"), log.text());
        assertFalse(log.text().contains("WARNING"), log.text());
    }

    @Test
    void floodIsCutOffButStillAnswered() throws Exception {
        for (int i = 1; i <= ClientErrorEndpoint.PER_MINUTE + 5; i++) {
            assertReported(error(i));
        }

        assertEquals(ClientErrorEndpoint.PER_MINUTE, count(log.text(), ENTRY + " (render"));
        assertEquals(1, count(log.text(), DROPPED), log.text());
    }

    @Test
    void nextMinuteAcceptsAgain() throws Exception {
        MovableClock clock = new MovableClock(Instant.parse("2026-12-24T12:00:00Z"));
        ClientErrorEndpoint endpoint = new ClientErrorEndpoint(clock);
        for (int i = 1; i <= ClientErrorEndpoint.PER_MINUTE + 3; i++) {
            endpoint.report(error(i).getBytes(StandardCharsets.UTF_8));
        }
        clock.advance(Duration.ofSeconds(59));
        endpoint.report(error(100).getBytes(StandardCharsets.UTF_8));
        assertFalse(log.text().contains("/js/draft.js:100:"), log.text());

        clock.advance(Duration.ofSeconds(1));
        endpoint.report(error(101).getBytes(StandardCharsets.UTF_8));

        assertTrue(log.text().contains("/js/draft.js:101:"), log.text());
        assertEquals(1, count(log.text(), DROPPED), log.text());
    }

    @Test
    void rejectedBodiesThrowWithTheirStatus() {
        ClientErrorEndpoint endpoint = new ClientErrorEndpoint(new MovableClock(Instant.EPOCH));

        assertEquals(413, assertThrows(ApiException.class,
                () -> endpoint.report(new byte[ClientErrorEndpoint.MAX_BODY + 1])).status());
        assertEquals(400, assertThrows(ApiException.class, () -> endpoint.report(new byte[0])).status());
    }

    @Test
    void repetitionsAreSummarized() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertReported(error(12));
        }
        assertReported(error(13)); // andere oberste Stapelzeile: eigener Eintrag
        assertEquals(2, count(log.text(), ENTRY), log.text());

        ctx.awaitData();
        log.close(); // schreibt die offenen Zähler

        assertTrue(log.text().contains("(reading 'role') … 4-mal wiederholt"), log.text());
    }

    @Test
    void withoutLogNothingHappens() throws Exception {
        ctx.awaitData();
        log.close();

        assertReported(error(12));

        assertFalse(log.text().contains(ENTRY), log.text());
        assertFalse(log.console().contains("Oberfläche"), log.console());
    }

    @Test
    void namesIdentifiersKeyAndChampionsNeverAppear() throws Exception {
        List<String> secrets = List.of("Faker", "faker", "Hide on bush", "Hide%20on%20bush", "Name#TAG", "KR1", "Aatrox",
                "aatrox", SECRET_KEY, "secret-test-key", PUUID, PUUID.substring(0, 20));
        String base = server.baseUrl();
        int line = 0;
        // Je Anfrage ein neuer Endpunkt, damit die Häufigkeitsgrenze nichts verschluckt.
        for (String secret : List.of("Faker", "faker", "Hide on bush", "Name#TAG", "Aatrox", "aatrox", SECRET_KEY,
                PUUID)) {
            ClientErrorEndpoint endpoint = new ClientErrorEndpoint(new MovableClock(Instant.EPOCH));
            List<String> messages = List.of(secret,
                    "Cannot read properties of undefined (reading '" + secret + "')",
                    "Cannot set properties of " + secret + " (setting 'role')",
                    secret + " is not a function", "data." + secret + ".map is not a function",
                    secret + " is not defined", secret + " is not iterable", secret + " is not a constructor",
                    "Cannot access '" + secret + "' before initialization",
                    "Cannot destructure property '" + secret + "' of '" + secret + "' as it is undefined.",
                    "Failed to fetch dynamically imported module: " + base + "/js/" + secret + ".js",
                    "The requested module '/js/" + secret + ".js' does not provide an export named '" + secret + "'",
                    "Uncaught " + secret + ": Failed to fetch", "Failed to fetch\n" + secret,
                    "Failed to fetch " + secret,
                    "Unexpected token 'N', \"" + secret + "\"... is not valid JSON");
            for (String message : messages) {
                String stack = "TypeError: " + message + "\n"
                        + "    at " + secret + " (" + base + "/js/draft.js:" + ++line + ":1)\n"
                        + "    at DraftView (" + base + "/js/" + secret + ".js:1:1)\n"
                        + "    at DraftView (http://" + secret + "/js/draft.js:2:2)\n"
                        + "    at " + base + "/js/draft.js:3:3?" + secret + "\n"
                        + secret;
                assertNotRejected(endpoint, body("render", "draft", "TypeError", message, stack));
            }
            assertNotRejected(endpoint, body(secret, secret, secret, secret, secret));
            assertReported(body(secret, secret + "\n" + secret, "TypeError\n" + secret, secret + "\r\n" + secret,
                    "at /js/draft.js:4:4\n" + secret));
        }

        ctx.awaitData();
        String written = log.text();
        assertTrue(written.contains(ENTRY), written);
        log.close();
        for (String text : new String[] {written, log.text(), log.console()}) {
            for (String secret : secrets) {
                assertFalse(text.contains(secret), () -> secret + " steht im Protokoll:\n" + text);
            }
        }
    }

    private static void assertNotRejected(ClientErrorEndpoint endpoint, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        assertTrue(bytes.length <= ClientErrorEndpoint.MAX_BODY, body);
        endpoint.report(bytes);
    }
}
