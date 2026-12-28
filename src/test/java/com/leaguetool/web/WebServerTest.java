package com.leaguetool.web;

import com.leaguetool.data.lolalytics.LolalyticsPages;
import com.leaguetool.data.lolalytics.LolalyticsUrls;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sitzung, Herkunftsprüfung, statische Dateien und Fehlerantworten des {@link WebServer}. */
class WebServerTest extends WebServerTestBase {

    private static final String TIER_LIST = LolalyticsUrls.tierList("emerald_plus", "all");

    /** Getter wirft: Jackson kann die Antwort nicht serialisieren. */
    public static final class Unserializable {
        public String getValue() {
            throw new IllegalStateException("kaputt");
        }
    }

    @Test
    void requestsWithoutSessionAreRejected() throws Exception {
        assertEquals(401, getAnonymous("/api/bootstrap").statusCode());
        assertEquals(401, getAnonymous("/api/settings").statusCode());
        assertEquals(401, getAnonymous("/").statusCode());
        assertEquals(401, getAnonymous("/?t=falsches-token").statusCode());
    }

    @Test
    void entryUrlSetsStrictHttpOnlyCookieAndRedirects() throws Exception {
        HttpResponse<String> response = http.send(request(URI.create(server.entryUrl())).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(302, response.statusCode());
        String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(cookie.startsWith(server.sessionCookie()));
        assertTrue(cookie.contains("HttpOnly"));
        assertTrue(cookie.contains("SameSite=Strict"));
    }

    @Test
    void foreignHostHeaderIsRejectedEvenWithSession() throws Exception {
        URI uri = URI.create(server.baseUrl());
        try (Socket socket = new Socket(uri.getHost(), uri.getPort())) {
            OutputStream out = socket.getOutputStream();
            out.write(("GET /api/settings HTTP/1.1\r\nHost: evil.example\r\nCookie: " + server.sessionCookie()
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(response.startsWith("HTTP/1.1 403"), response);
        }
    }

    @Test
    void writesFromForeignOriginAreRejected() throws Exception {
        HttpRequest request = request(URI.create(server.baseUrl() + "/api/reload"))
                .header("Cookie", server.sessionCookie()).header("Origin", "https://evil.example")
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        assertEquals(403, http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
    }

    @Test
    void staticFilesCarryContentSecurityPolicy() throws Exception {
        HttpResponse<String> response = get("/");
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Security-Policy").orElse("").contains("script-src 'self'"));
        assertEquals(200, get("/vendor/htm-preact.js").statusCode());
        assertEquals(404, get("/js/../../secret.js").statusCode());
    }

    @Test
    void staticFilesAnswer304ForMatchingEtagWhileApiStaysUncached() throws Exception {
        for (String path : List.of("/js/core.js", "/app.css", "/", "/vendor/htm-preact.js")) {
            HttpResponse<String> first = get(path);
            assertEquals(200, first.statusCode(), path);
            assertEquals("no-cache", first.headers().firstValue("Cache-Control").orElse(""), path);
            String etag = first.headers().firstValue("ETag").orElse("");
            assertTrue(etag.matches("\"[0-9a-f]{32}\""), path + ": " + etag);

            HttpRequest again = request(URI.create(server.baseUrl() + path))
                    .header("Cookie", server.sessionCookie()).header("If-None-Match", etag).GET().build();
            HttpResponse<String> second = http.send(again, HttpResponse.BodyHandlers.ofString());
            assertEquals(304, second.statusCode(), path);
            assertEquals("", second.body(), path);
            assertEquals(etag, second.headers().firstValue("ETag").orElse(""), path);

            HttpRequest other = request(URI.create(server.baseUrl() + path))
                    .header("Cookie", server.sessionCookie()).header("If-None-Match", "\"veraltet\"").GET().build();
            HttpResponse<String> changed = http.send(other, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, changed.statusCode(), path);
            assertEquals(first.body(), changed.body(), path);
        }
        // Ohne Sitzung gibt es auch mit passendem ETag nichts.
        HttpRequest anonymous = request(URI.create(server.baseUrl() + "/js/core.js"))
                .header("If-None-Match", get("/js/core.js").headers().firstValue("ETag").orElseThrow()).GET().build();
        assertEquals(401, http.send(anonymous, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals("no-store", get("/api/settings").headers().firstValue("Cache-Control").orElse(""));
        assertEquals("no-store", get("/api/bootstrap").headers().firstValue("Cache-Control").orElse(""));
    }

    @Test
    void etagMatchingAcceptsListsWeakTagsAndWildcard() {
        assertTrue(WebServer.matchesEtag("\"a\", W/\"b\"", "\"b\""));
        assertTrue(WebServer.matchesEtag("*", "\"b\""));
        assertFalse(WebServer.matchesEtag("\"a\"", "\"b\""));
        assertFalse(WebServer.matchesEtag(null, "\"b\""));
    }

    @Test
    void failedExternalRequestReportsMessageInsteadOfDroppingConnection() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(TIER_LIST, "<html>blockiert</html>");
        HttpResponse<String> response = get("/api/stats/champions");
        assertEquals(502, response.statusCode());
        assertTrue(response.body().contains("Seitenzustand"), response.body());
    }

    @Test
    void brokenJsonIsABadRequestAndALocalWriteFailureAServerError() throws Exception {
        // Kaputtes JSON ist eine ungültige Anfrage, kein Fehler externer Daten (vorher 502).
        HttpResponse<String> broken = send("PUT", "/api/ui-state", "{kaputt");
        assertEquals(400, broken.statusCode());
        assertTrue(broken.body().contains("Ungültiges JSON"), broken.body());
        assertEquals(400, send("POST", "/api/fearless", "{\"format\":").statusCode());
        assertEquals(400, send("POST", "/api/settings", "[").statusCode());

        // Lokaler Schreibfehler (Datei statt Ordner): 500 mit Meldung statt 502.
        Files.writeString(home.resolve("modern-ui"), "Datei statt Ordner");
        HttpResponse<String> failed = send("PUT", "/api/ui-state", "{\"theme\":\"light\"}");
        assertEquals(500, failed.statusCode());
        assertTrue(failed.body().contains("Lokale Datei"), failed.body());
    }

    @Test
    void unserializableResponseIsAServerErrorWithMessage() {
        ApiException e = assertThrows(ApiException.class,
                () -> WebServer.responseBytes(new Unserializable(), "GET test"));
        assertEquals(500, e.status());
        assertTrue(e.getMessage().contains("Antwort konnte nicht erzeugt werden"), e.getMessage());
        assertEquals("[1]", new String(WebServer.responseBytes(List.of(1), "GET test"), StandardCharsets.UTF_8));
    }

    /** Nur abgelehnte Links: Ein gültiger würde beim Test wirklich den Browser öffnen. */
    @Test
    void openLinkRejectsEverythingButWebAddresses() throws Exception {
        assertEquals(400, send("POST", "/api/open-link", "{\"url\":\"file:///C:/Windows/System32/calc.exe\"}").statusCode());
        assertEquals(400, send("POST", "/api/open-link", "{}").statusCode());
        assertEquals(404, get("/api/open-link").statusCode());
    }

    /** Rückbau-Regression: keine Riot-Statistik, kein Sammler, keine globalen Gegenstandsstatistiken von Lolalytics. */
    @Test
    void removedEndpointsStayGone() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(TIER_LIST, LolalyticsPages.tierList());
        assertEquals(404, get("/api/collector").statusCode());
        assertEquals(404, get("/api/stats/items").statusCode());
        assertFalse(get("/api/stats/meta").body().contains("matchCount"));
    }

    /** Das Fenster öffnet sich, bevor die App fertig ist: Seine erste Anfrage wartet auf dem belegten Port. */
    @Test
    void requestsBeforeStartAreAnswered() throws Exception {
        WebServer.Reserved reserved = WebServer.reserve(0);
        var early = http.sendAsync(request(URI.create(reserved.entryUrl())).GET().build(), HttpResponse.BodyHandlers.ofString());
        Thread.sleep(200);
        assertFalse(early.isDone());
        try (WebServer late = WebServer.start(ctx, reserved)) {
            assertEquals(reserved.entryUrl(), late.entryUrl());
            assertEquals(302, early.get(10, java.util.concurrent.TimeUnit.SECONDS).statusCode());
        }
    }
}
