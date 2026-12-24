package com.leaguetool.web;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.leaguetool.config.AppSettings;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.testutil.Fixtures;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Grundlage der Tests über HTTP: je Test ein eigener Server mit leerem Home und geladenen Spieldaten aus den
 * Fixtures. Wiki und Lolalytics sind aus, externe Antworten kommen nur aus {@link #fake}.
 */
abstract class WebServerTestBase {

    static final String BASE = "https://dd.test";
    static final String PATCH = "16.22.1";
    static final String SECRET_KEY = "RGAPI-secret-test-key";

    @TempDir
    Path home;

    final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    final ObjectMapper json = Json.MAPPER;
    AppSettings settings;
    FakeHttpFetcher fake;
    WebContext ctx;
    WebServer server;

    @BeforeEach
    void startServer() throws IOException {
        settings = AppSettings.load(home);
        settings.setWikiEnabled(false);
        settings.setLolalyticsEnabled(false);
        settings.setStoredRiotApiKey(SECRET_KEY);
        fake = new FakeHttpFetcher()
                .respond(BASE + "/api/versions.json", Fixtures.read("ddragon/versions.json"))
                .respondDataDragon(BASE, PATCH);
        ctx = new WebContext(settings, fake, BASE);
        // Kein Test darf wirklich ein Fenster des Dateimanagers öffnen.
        ctx.setFolderOpener(folder -> {
            throw new IOException("im Test gesperrt");
        });
        server = WebServer.start(ctx, 0);
        settings.save();
        ctx.reload().join();
    }

    @AfterEach
    void stopServer() {
        // Ein noch laufendes Neuladen darf nicht mehr in das Temp-Verzeichnis schreiben, während es gelöscht wird.
        ctx.awaitData();
        server.close();
        ctx.close();
    }

    /** Anfrage mit Frist: Bleibt eine Antwort aus, scheitert der Test, statt den Lauf ewig zu blockieren. */
    static HttpRequest.Builder request(URI uri) {
        return HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60));
    }

    /** GET mit Sitzungs-Cookie. */
    HttpResponse<String> get(String path) throws Exception {
        return http.send(request(URI.create(server.baseUrl() + path)).header("Cookie", server.sessionCookie()).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** GET ohne Sitzung. */
    HttpResponse<String> getAnonymous(String path) throws Exception {
        return http.send(request(URI.create(server.baseUrl() + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Anfrage mit Sitzungs-Cookie; {@code body == null} sendet keinen Inhalt. */
    HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest request = request(URI.create(server.baseUrl() + path))
                .header("Cookie", server.sessionCookie()).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    JsonNode getJson(String path) throws Exception {
        return json.readTree(get(path).body());
    }

    JsonNode sendJson(String method, String path, String body) throws Exception {
        return json.readTree(send(method, path, body).body());
    }

    /** Zahlen aus einem JSON-Array oder einer Liste von Knoten. */
    List<Integer> integers(Object nodes) {
        return json.convertValue(nodes, new TypeReference<List<Integer>>() { });
    }

    /** Texte aus einem JSON-Array oder einer Liste von Knoten. */
    List<String> strings(Object nodes) {
        return json.convertValue(nodes, new TypeReference<List<String>>() { });
    }
}
