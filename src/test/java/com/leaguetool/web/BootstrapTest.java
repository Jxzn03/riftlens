package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.testutil.Await;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Startdaten der Oberfläche sowie Aufräumen und Abgleich beim Programmstart. */
class BootstrapTest extends WebServerTestBase {

    @Test
    void bootstrapDeliversGameData() throws Exception {
        HttpResponse<String> response = get("/api/bootstrap");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode data = json.readTree(response.body());
        assertEquals(PATCH, data.path("patch").asText());
        // Programmversion kommt per Resource-Filtering aus der pom.xml, nie als unersetzter Platzhalter.
        assertTrue(data.path("appVersion").asText().matches("\\d+\\.\\d+\\.\\d+.*"), data.path("appVersion").asText());
        assertEquals(3, data.path("champions").size());
        assertTrue(data.path("items").size() > 0);
        assertTrue(data.path("runeTrees").size() > 0);
        assertTrue(data.path("champions").path(0).path("icon").asText().startsWith("/img/" + PATCH + "/champion/"));
    }

    @Test
    void bootstrapDescribesRuneEffectsAndShardRows() throws Exception {
        JsonNode data = getJson("/api/bootstrap");
        assertEquals(3, data.path("shardRows").size());
        boolean transcendence = false;
        for (JsonNode e : data.path("runeEffects")) {
            transcendence |= e.path("id").asInt() == 8210 && "always".equals(e.path("kind").asText());
        }
        assertTrue(transcendence);
    }

    @Test
    void bootstrapVersionMatchesTheDataVersionAfterReloads() throws Exception {
        ctx.reload().join();
        ctx.reload().join();
        JsonNode data = getJson("/api/bootstrap");
        assertEquals(ctx.dataVersion(), data.path("version").asInt());
        assertEquals(PATCH, data.path("patch").asText());
        assertEquals(PATCH, data.path("itemPassives").path("patch").asText());
    }

    @Test
    void startPrunesOldPatchesAndOutdatedLolalyticsEntriesOnce() throws Exception {
        Path root = settings.cacheDir();
        for (String patch : List.of("16.19.1", "16.20.1", "16.21.1")) {
            Files.createDirectories(root.resolve(patch).resolve("img/item"));
            Files.writeString(root.resolve(patch).resolve("img/item/1001.png"), "x");
        }
        Path oldFormat = root.resolve("_global/lolalytics/build_v3_ahri_all_middle_30d.json");
        Files.createDirectories(oldFormat.getParent());
        Files.writeString(oldFormat, "{}");

        WebContext second = new WebContext(settings, fake, BASE);
        try {
            second.reload().join();
            Await.until("16.19.1 gelöscht", () -> !Files.exists(root.resolve("16.19.1")));
            Await.until("16.20.1 gelöscht", () -> !Files.exists(root.resolve("16.20.1")));
            assertTrue(Files.isDirectory(root.resolve("16.21.1")), "ein älterer Patch bleibt als Rückfall");
            assertTrue(Files.isDirectory(root.resolve(PATCH)));
            Await.until("Lolalytics-Eintrag im alten Format gelöscht", () -> !Files.exists(oldFormat));
        } finally {
            second.awaitData();
            second.close();
        }
    }

    @Test
    void firstStartAfterAPatchChangeRefreshesOnceAndIsReported() throws Exception {
        // Letzter bekannter Patch älter als der aktuelle (16.22.1 laut Fixture): wie beim ersten Start nach einem Patch.
        Path state = settings.cacheDir().resolve("_global/patch/state.json");
        Files.writeString(state, "{\"patch\":\"16.21.1\",\"changedAt\":\"1970-01-01T00:00:00Z\"}");
        Files.deleteIfExists(settings.cacheDir().resolve("_global/rune-effects/state.json"));

        WebContext second = new WebContext(settings, fake, BASE);
        try {
            second.reload().join();
            assertTrue(second.patchChange() != null && second.patchChange().isNew());
            assertEquals("16.21.1", second.patchChange().previous());
            assertEquals(PATCH, second.runeEffects().latest().patch(), "Runenwerte für den neuen Patch abgeglichen");
            assertTrue(Files.readString(state).contains(PATCH));
        } finally {
            second.awaitData();
            second.close();
        }
        WebContext third = new WebContext(settings, fake, BASE);
        try {
            third.reload().join();
            assertEquals(null, third.patchChange(), "zweiter Start mit demselben Patch: kein erneuter Abgleich");
        } finally {
            third.awaitData();
            third.close();
        }
    }
}
