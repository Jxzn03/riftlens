package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.config.AppSettings;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Einstellungen, UI-Zustand und gesehene Versionshinweise. */
class SettingsEndpointTest extends WebServerTestBase {

    @Test
    void settingsNeverExposeTheApiKey() throws Exception {
        HttpResponse<String> response = get("/api/settings");
        assertEquals(200, response.statusCode());
        assertFalse(response.body().contains(SECRET_KEY));
        assertTrue(json.readTree(response.body()).path("hasStoredKey").asBoolean());
    }

    @Test
    void savingSettingsWithoutKeyFieldKeepsStoredKey() throws Exception {
        assertEquals(200, send("POST", "/api/settings", "{\"locale\":\"en_US\",\"riotEnabled\":true}").statusCode());
        assertEquals(SECRET_KEY, AppSettings.load(home).storedRiotApiKey());
    }

    @Test
    void savingSettingsReloadsOnlyWhenLoadingDependsOnThem() throws Exception {
        int version = ctx.dataVersion();
        int requests = fake.requests().size();
        HttpResponse<String> saved = send("POST", "/api/settings", "{\"locale\":\"en_US\",\"offline\":false,"
                + "\"wikiEnabled\":false,\"lolalyticsEnabled\":true,\"draftArchiveLimit\":50,\"fearlessSeriesLimit\":25,"
                + "\"riotEnabled\":true,\"platform\":\"na1\",\"updateCheck\":false}");
        assertEquals(200, saved.statusCode(), saved.body());
        ctx.awaitData();
        assertEquals(version, ctx.dataVersion(), "kein Neuladen für Einstellungen, die erst je Anfrage gelten");
        assertEquals(requests, fake.requests().size(), "keine Abrufe");
        assertEquals(50, AppSettings.load(home).draftArchiveLimit());

        // Gegenprobe: Das Wiki fließt in den Abgleich der Item-Passiven ein → neu laden.
        assertEquals(200, send("POST", "/api/settings", "{\"locale\":\"en_US\",\"offline\":false,\"wikiEnabled\":true}")
                .statusCode());
        ctx.awaitData();
        assertEquals(version + 1, ctx.dataVersion());
    }

    @Test
    void preReleaseChannelIsOffByDefaultAndSwitchable() throws Exception {
        assertFalse(getJson("/api/settings").path("updatePrerelease").asBoolean(true));
        HttpResponse<String> saved = send("POST", "/api/settings", "{\"offline\":true,\"updatePrerelease\":true}");
        assertEquals(200, saved.statusCode(), saved.body());
        assertTrue(json.readTree(saved.body()).path("updatePrerelease").asBoolean());
        assertTrue(AppSettings.load(home).updatePrereleaseEnabled());
        // Ohne Feld (ältere Oberfläche) bleibt der Kanal unverändert.
        send("POST", "/api/settings", "{\"offline\":true}");
        assertTrue(AppSettings.load(home).updatePrereleaseEnabled());
        send("POST", "/api/settings", "{\"offline\":true,\"updatePrerelease\":false}");
        assertFalse(AppSettings.load(home).updatePrereleaseEnabled());
    }

    @Test
    void releaseNotesOfAFreshInstallCountAsSeenAndSeenIsStored() throws Exception {
        // setUp legt die Einstellungsdatei erst nach dem Laden an: Erststart einer Neuinstallation, kein Popup.
        HttpResponse<String> response = get("/api/release-notes");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode notes = json.readTree(response.body());
        String current = notes.path("current").asText();
        assertTrue(notes.path("releases").size() > 0);
        assertEquals(0, notes.path("unseen").size());
        assertEquals(current, AppSettings.load(home).releaseNotesSeen());

        settings.setReleaseNotesSeen("1.0.0");
        assertTrue(getJson("/api/release-notes").path("unseen").size() > 0);
        assertEquals(200, send("POST", "/api/release-notes/seen", null).statusCode());
        assertEquals(current, AppSettings.load(home).releaseNotesSeen());
        assertEquals(0, getJson("/api/release-notes").path("unseen").size());
        assertEquals(404, send("POST", "/api/release-notes/other", null).statusCode());
    }

    @Test
    void uiStateRoundTrip() throws Exception {
        assertEquals("{}", get("/api/ui-state").body());
        assertEquals(200, send("PUT", "/api/ui-state", "{\"theme\":\"light\"}").statusCode());
        assertEquals("{\"theme\":\"light\"}", get("/api/ui-state").body());
    }
}
