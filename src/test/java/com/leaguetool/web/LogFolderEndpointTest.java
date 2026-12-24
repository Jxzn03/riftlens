package com.leaguetool.web;

import com.leaguetool.log.TestLog;
import com.leaguetool.util.FileTrees;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Protokollordner öffnen und in den Einstellungen anzeigen; der Öffner ist ersetzt, es geht nie ein Fenster auf. */
class LogFolderEndpointTest extends WebServerTestBase {

    private final List<Path> opened = new ArrayList<>();
    private TestLog log;

    @BeforeEach
    void installLog() {
        log = TestLog.install(home);
        ctx.setFolderOpener(folder -> {
            assertTrue(Files.isDirectory(folder), "Ordner muss vorher angelegt sein");
            opened.add(folder);
        });
    }

    @AfterEach
    void closeLog() {
        ctx.awaitData(); // ein laufendes Laden soll nicht nach dem Test noch schreiben
        log.close();
    }

    private String errorText(HttpResponse<String> response) throws IOException {
        assertEquals(500, response.statusCode(), response.body());
        return json.readTree(response.body()).path("error").asText();
    }

    @Test
    void opensOnlyTheLogFolderWhateverTheRequestSays() throws Exception {
        HttpResponse<String> response = send("POST", "/api/logs/open?path=C%3A%5CWindows", "{\"path\":\"C:\\\\Windows\"}");

        assertEquals(200, response.statusCode(), response.body());
        assertTrue(json.readTree(response.body()).path("ok").asBoolean());
        assertEquals(List.of(home.resolve("logs")), opened);
    }

    @Test
    void missingFolderIsCreatedFirst() throws Exception {
        ctx.awaitData();
        FileTrees.deleteQuietly(home.resolve("logs"));

        assertEquals(200, send("POST", "/api/logs/open", null).statusCode());

        assertEquals(List.of(home.resolve("logs")), opened);
    }

    @Test
    void failureNamesTheFolder() throws Exception {
        ctx.setFolderOpener(folder -> {
            throw new IOException("kein Dateimanager");
        });

        String text = errorText(send("POST", "/api/logs/open", null));

        assertTrue(text.startsWith("Der Protokollordner konnte nicht geöffnet werden."), text);
        assertTrue(text.endsWith(home.resolve("logs").toString()), text);
        assertTrue(log.text().contains("Protokollordner konnte nicht geöffnet werden"), log.text());
    }

    @Test
    void withoutLogTheAnswerSaysWhereItWouldBe() throws Exception {
        ctx.awaitData();
        log.close();

        String text = errorText(send("POST", "/api/logs/open", null));

        assertTrue(text.contains("kein Protokoll") && text.endsWith(home.resolve("logs").toString()), text);
        assertEquals(List.of(), opened);
    }

    @Test
    void onlyPostWithSessionOnTheExactPath() throws Exception {
        HttpRequest anonymous = request(URI.create(server.baseUrl() + "/api/logs/open"))
                .POST(HttpRequest.BodyPublishers.noBody()).build();

        assertEquals(401, http.send(anonymous, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(404, get("/api/logs/open").statusCode());
        assertEquals(404, send("POST", "/api/logs", null).statusCode());
        assertEquals(404, send("POST", "/api/logs/other", null).statusCode());
        assertEquals(List.of(), opened);
    }

    @Test
    void settingsShowTheLogFolder() throws Exception {
        assertEquals(home.resolve("logs").toString(), getJson("/api/settings").path("logFolder").asText());

        ctx.awaitData();
        log.close();

        assertTrue(getJson("/api/settings").path("logFolder").isNull());
    }
}
