package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.config.AppSettings;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static com.leaguetool.web.DraftFiles.ID;
import static com.leaguetool.web.DraftFiles.teams;
import static com.leaguetool.web.DraftFiles.writeArchive;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Draft-Archiv über HTTP. */
class DraftArchiveEndpointTest extends WebServerTestBase {

    @Test
    void draftArchiveListsAndDeletesLocalEntriesWithoutLolalytics() throws Exception {
        writeArchive(home, """
                {"version":1,"entries":[{"id":"%s","savedAt":"2026-11-14T12:00:00Z","patch":"16.22.1",
                 "ally":[{"champion":1,"role":"TOP"},{"champion":2},{"champion":3},{"champion":4},{"champion":5}],
                 "enemy":[{"champion":6},{"champion":7},{"champion":8},{"champion":9},{"champion":10}],"bans":[11]}]}"""
                .formatted(ID));

        JsonNode list = getJson("/api/draft-archive");
        assertEquals(100, list.path("limit").asInt(), "Standardgröße");
        assertEquals(3, list.path("minChanges").asInt());
        JsonNode entry = list.path("entries").get(0);
        assertEquals(ID, entry.path("id").asText());
        assertEquals("TOP", entry.path("ally").get(0).path("role").asText());
        assertTrue(entry.path("ally").get(1).path("role").isNull());
        assertEquals(11, entry.path("bans").get(0).asInt());

        assertEquals(404, send("DELETE", "/api/draft-archive/../settings", null).statusCode());
        assertEquals(200, send("DELETE", "/api/draft-archive/" + ID, null).statusCode());
        assertEquals(404, send("DELETE", "/api/draft-archive/" + ID, null).statusCode());
        assertEquals(0, getJson("/api/draft-archive").path("entries").size());
    }

    @Test
    void draftArchiveTakesOnlyCompleteDrafts() throws Exception {
        assertEquals(400, send("POST", "/api/draft-archive", "{\"ally\":[{\"champion\":103}],\"enemy\":[]}").statusCode(),
                "Unvollständig, ohne Lolalytics trotzdem kein 412");
        assertEquals(400, send("POST", "/api/draft-archive", "{\"ally\":[{\"champion\":999999}]}").statusCode());
        assertFalse(Files.exists(DraftFiles.archive(home)));
    }

    @Test
    void draftArchiveLimitIsASetting() throws Exception {
        JsonNode defaults = getJson("/api/settings");
        assertEquals(100, defaults.path("draftArchiveLimit").asInt(), "Ohne Einstellung 100 Drafts");
        assertEquals(100, defaults.path("draftArchiveDefault").asInt());
        assertEquals("[10,25,50,100,250,500,1000]", defaults.path("draftArchiveLimits").toString(), "Wählbare Größen");
        assertEquals(200, send("POST", "/api/settings", "{\"draftArchiveLimit\":50}").statusCode());
        assertEquals(50, getJson("/api/settings").path("draftArchiveLimit").asInt());
        assertEquals(50, getJson("/api/draft-archive").path("limit").asInt());
        assertEquals(200, send("POST", "/api/settings", "{\"draftArchiveLimit\":1000}").statusCode());
        assertEquals(1000, getJson("/api/draft-archive").path("limit").asInt());
        assertEquals(200, send("POST", "/api/settings", "{\"draftArchiveLimit\":7}").statusCode());
        assertEquals(100, AppSettings.load(home).draftArchiveLimit(), "Unbekannte Größe ergibt den Standard");
    }

    @Test
    void draftArchiveResultIsSetByHand() throws Exception {
        writeArchive(home, """
                {"version":1,"entries":[{"id":"%s","savedAt":"2026-11-14T12:00:00Z","patch":"16.22.1",
                 %s,"bans":[]}]}"""
                .formatted(ID, teams(0)));
        assertTrue(getJson("/api/draft-archive").path("entries").get(0).path("result").isNull(), "Alte Datei: offen");

        JsonNode won = sendJson("PUT", "/api/draft-archive/" + ID, "{\"result\":\"WIN\"}");
        assertEquals("WIN", won.path("entry").path("result").asText());
        assertEquals("WIN", won.path("entries").get(0).path("result").asText());
        assertEquals("WIN", getJson("/api/draft-archive").path("entries").get(0).path("result").asText());

        assertEquals(400, send("PUT", "/api/draft-archive/" + ID, "{\"result\":\"DRAW\"}").statusCode());
        assertEquals(404, send("PUT", "/api/draft-archive/" + ID.replace('0', '1'), "{\"result\":\"LOSS\"}").statusCode());
        JsonNode open = sendJson("PUT", "/api/draft-archive/" + ID, "{\"result\":null}");
        assertTrue(open.path("entry").path("result").isNull());

        // Eigene Rolle von Hand („Das bin ich“ an einem geladenen Draft).
        JsonNode jungle = sendJson("PUT", "/api/draft-archive/" + ID, "{\"ownRole\":\"JUNGLE\"}");
        assertEquals("JUNGLE", jungle.path("entry").path("ownRole").asText());
        assertEquals("JUNGLE", getJson("/api/draft-archive").path("entries").get(0).path("ownRole").asText());
        assertEquals(400, send("PUT", "/api/draft-archive/" + ID, "{\"ownRole\":\"COACH\"}").statusCode());
        assertTrue(sendJson("PUT", "/api/draft-archive/" + ID, "{\"ownRole\":null}").path("entry").path("ownRole").isNull());
    }

    @Test
    void deletedArchiveDraftCanBeRestoredOrPurgedFromTrash() throws Exception {
        writeArchive(home, """
                {"version":1,"entries":[{"id":"%s","savedAt":"2026-11-14T12:00:00Z","patch":"16.22.1",
                 %s,"bans":[]}]}"""
                .formatted(ID, teams(0)));

        JsonNode deleted = sendJson("DELETE", "/api/draft-archive/" + ID, null);
        assertEquals(0, deleted.path("entries").size());
        assertEquals(7, deleted.path("trashDays").asInt());
        assertEquals(ID, deleted.path("trash").get(0).path("id").asText());
        assertTrue(deleted.path("trash").get(0).path("expiresAt").isTextual());

        assertEquals(404, send("POST", "/api/draft-archive/" + ID + "/foo", null).statusCode());
        JsonNode restored = sendJson("POST", "/api/draft-archive/" + ID + "/restore", null);
        assertEquals(1, restored.path("entries").size());
        assertEquals(0, restored.path("trash").size());
        assertEquals(404, send("POST", "/api/draft-archive/" + ID + "/restore", null).statusCode());

        send("DELETE", "/api/draft-archive/" + ID, null);
        assertEquals(200, send("DELETE", "/api/draft-archive/trash/" + ID, null).statusCode());
        assertEquals(404, send("DELETE", "/api/draft-archive/trash/" + ID, null).statusCode());
        assertEquals(0, sendJson("DELETE", "/api/draft-archive/trash", null).path("trash").size());
    }

    @Test
    void archivedDraftsAreShownTopToSupportWithoutChangingTheFile() throws Exception {
        String stored = """
                {"version":1,"entries":[{"id":"aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11","savedAt":"2026-11-16T17:00:00Z","patch":"",
                 "ally":[{"champion":5,"role":"UTILITY"},{"champion":3,"role":"MIDDLE"},{"champion":1,"role":"TOP"},
                         {"champion":4,"role":"BOTTOM"},{"champion":2,"role":"JUNGLE"}],
                 "enemy":[{"champion":9,"role":"BOTTOM"},{"champion":6},{"champion":7},{"champion":8},{"champion":10}],"bans":[]}]}""";
        writeArchive(home, stored);

        JsonNode entry = getJson("/api/draft-archive").path("entries").get(0);
        assertEquals(List.of(1, 2, 3, 4, 5), integers(entry.path("ally").findValues("champion")),
                "Alle fünf fest: Top bis Support");
        assertEquals(List.of(9, 6, 7, 8, 10), integers(entry.path("enemy").findValues("champion")),
                "Nicht alle fest: gespeicherte Reihenfolge");
        assertEquals(stored, Files.readString(DraftFiles.archive(home)), "Nur Anzeige");
    }

    @Test
    void archivedDraftsUseShownAutoRolesForOrderingWithoutAnyLookup() throws Exception {
        writeArchive(home, """
                {"version":1,"entries":[{"id":"aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11","savedAt":"2026-11-16T17:00:00Z","patch":"",
                 "ally":[{"champion":5,"role":"UTILITY"},{"champion":3,"role":"MIDDLE"},{"champion":1,"role":"TOP"},
                         {"champion":4,"role":"BOTTOM"},{"champion":2,"role":"JUNGLE"}],
                 "enemy":[{"champion":9},{"champion":6},{"champion":7},{"champion":8},{"champion":10}],"bans":[],
                 "shownRoles":{"9":"BOTTOM","6":"TOP","7":"JUNGLE","8":"MIDDLE","10":"UTILITY"}}]}""");

        JsonNode entry = getJson("/api/draft-archive").path("entries").get(0);
        assertEquals(List.of(6, 7, 8, 9, 10), integers(entry.path("enemy").findValues("champion")), "Gegner nach angezeigten Auto-Rollen");
        assertTrue(entry.path("enemy").get(0).path("role").isNull(), "Nur zum Ordnen, keine feste Rolle");
    }
}
