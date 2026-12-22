package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.config.AppSettings;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.file.Files;

import static com.leaguetool.web.DraftFiles.ID;
import static com.leaguetool.web.DraftFiles.teams;
import static com.leaguetool.web.DraftFiles.writeArchive;
import static com.leaguetool.web.DraftFiles.writeSeries;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fearless-Serien über HTTP, auch im Zusammenspiel mit dem Draft-Archiv. */
class FearlessEndpointTest extends WebServerTestBase {

    @Test
    void fearlessSeriesStartsRenamesAndEndsLocally() throws Exception {
        JsonNode empty = getJson("/api/fearless");
        assertTrue(empty.path("active").isNull());
        assertEquals(0, empty.path("locked").size());
        assertEquals(60, empty.path("maxLabelLength").asInt());

        assertEquals(400, send("POST", "/api/fearless", "{\"format\":\"BO7\"}").statusCode());
        assertEquals(400, send("POST", "/api/fearless", "{\"format\":\"BO3\",\"label\":\"" + "x".repeat(61) + "\"}").statusCode());
        HttpResponse<String> started = send("POST", "/api/fearless", "{\"format\":\"BO3\",\"label\":\" Scrim Dienstag \"}");
        assertEquals(200, started.statusCode());
        JsonNode active = json.readTree(started.body()).path("active");
        assertEquals("Scrim Dienstag", active.path("label").asText());
        assertEquals(1, active.path("nextGame").asInt());
        assertEquals(409, send("POST", "/api/fearless", "{\"format\":\"BO5\"}").statusCode(), "Nur eine Serie gleichzeitig");

        assertEquals(400, send("POST", "/api/fearless/game", "{\"ally\":[{\"champion\":103}],\"enemy\":[]}").statusCode(),
                "Nur vollständige Drafts");
        String id = active.path("id").asText();
        assertEquals(200, send("PUT", "/api/fearless/" + id, "{\"label\":\"Pro-Serie\"}").statusCode());
        assertEquals("Pro-Serie", getJson("/api/fearless").path("active").path("label").asText());
        assertEquals(404, send("PUT", "/api/fearless/" + ID, "{\"label\":\"x\"}").statusCode());
        assertEquals(404, send("DELETE", "/api/fearless/../settings", null).statusCode());

        JsonNode ended = sendJson("POST", "/api/fearless/end", null);
        assertTrue(ended.path("active").isNull());
        assertEquals(0, ended.path("finished").size(), "Ohne Spiel wird die Serie verworfen");

        assertEquals(400, send("POST", "/api/fearless", "{\"format\":\"OPEN\",\"maxGames\":11}").statusCode());
        assertEquals(400, send("POST", "/api/fearless", "{\"format\":\"OPEN\",\"maxGames\":\"4\"}").statusCode());
        JsonNode open = sendJson("POST", "/api/fearless", "{\"format\":\"OPEN\",\"maxGames\":4}").path("active");
        assertEquals(4, open.path("maxGames").asInt(), "Gewählte Spielzahl bei „Offen“");
        String openId = open.path("id").asText();
        assertEquals(400, send("PUT", "/api/fearless/" + openId, "{\"maxGames\":\"6\"}").statusCode());
        assertEquals(400, send("PUT", "/api/fearless/" + openId, "{\"maxGames\":0,\"label\":\"x\"}").statusCode());
        assertTrue(getJson("/api/fearless").path("active").path("label").isNull(),
                "Ungültige Spielzahl ändert auch die Bezeichnung nicht");
        assertEquals(400, send("PUT", "/api/fearless/" + openId, "{\"maxGames\":6,\"label\":\"" + "x".repeat(61) + "\"}").statusCode());
        assertEquals(4, getJson("/api/fearless").path("active").path("maxGames").asInt(),
                "Ungültige Bezeichnung ändert auch die Spielzahl nicht");
        assertEquals(400, send("PUT", "/api/fearless/" + openId, "{\"maxGames\":6,\"order\":[1]}").statusCode());
        assertEquals(4, getJson("/api/fearless").path("active").path("maxGames").asInt(),
                "Ungültige Reihenfolge: auch die Spielzahl bleibt");
        JsonNode changed = sendJson("PUT", "/api/fearless/" + openId, "{\"maxGames\":6,\"label\":\"Scrim\"}");
        assertEquals(6, changed.path("active").path("maxGames").asInt());
        assertEquals("Scrim", changed.path("active").path("label").asText());
        assertFalse(changed.path("ended").asBoolean());
        JsonNode deleted = sendJson("DELETE", "/api/fearless/" + open.path("id").asText(), null);
        assertTrue(deleted.path("active").isNull(), "Laufende Serie lässt sich löschen");
        assertEquals(0, deleted.path("trash").size(), "Ohne Spiel ohne Papierkorb");
        JsonNode bo3 = sendJson("POST", "/api/fearless", "{\"format\":\"BO3\",\"maxGames\":7}").path("active");
        assertEquals(3, bo3.path("maxGames").asInt(), "Bo3 ignoriert die Spielzahl");
    }

    @Test
    void runningOpenSeriesEndsEarlyWhenItsNumberOfGamesIsSetToThePlayedOnes() throws Exception {
        writeSeries(home, """
                {"version":2,"active":{"id":"%s","label":"Scrim","format":"OPEN","maxGames":5,"startedAt":"2026-11-16T18:00:00Z",
                 "endedAt":null,"games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"","result":null,
                 %s,"bans":[]}]},
                 "finished":[]}""".formatted(ID, teams(0)));

        JsonNode ended = sendJson("PUT", "/api/fearless/" + ID, "{\"label\":\"Scrim\",\"maxGames\":1}");
        assertTrue(ended.path("ended").asBoolean(), "„Jetzt beenden“: Anzahl Games = gespielte");
        assertTrue(ended.path("active").isNull());
        assertEquals(1, ended.path("finished").get(0).path("maxGames").asInt());
        assertEquals(0, ended.path("locked").size(), "Keine Sperren mehr");

        JsonNode reopened = sendJson("PUT", "/api/fearless/" + ID, "{\"maxGames\":3}");
        assertTrue(reopened.path("reopened").asBoolean(), "Mehr Games öffnen sie wieder");
    }

    @Test
    void finishedFearlessSeriesHaveTheirOwnLimit() throws Exception {
        JsonNode defaults = getJson("/api/settings");
        assertEquals(50, defaults.path("fearlessSeriesLimit").asInt(), "Ohne Einstellung 50 beendete Serien");
        assertEquals("[10,25,50,100]", defaults.path("fearlessSeriesLimits").toString());

        StringBuilder finished = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            finished.append(i == 0 ? "" : ",").append("""
                    {"id":"%08d-6f3c-4d39-9a52-3d2f4f0e8a11","label":"Serie %d","format":"BO3","startedAt":"2026-11-%02dT18:00:00Z",
                     "endedAt":"2026-11-%02dT19:00:00Z","games":[{"number":1,"playedAt":"2026-11-%02dT18:40:00Z","patch":"","result":null,
                     %s,"bans":[]}]}"""
                    .formatted(i, i, 28 - i, 28 - i, 28 - i, teams(0)));
        }
        writeSeries(home, "{\"version\":2,\"active\":null,\"finished\":[" + finished + "]}");
        assertEquals(12, getJson("/api/fearless").path("finished").size());

        assertEquals(200, send("POST", "/api/settings", "{\"fearlessSeriesLimit\":10,\"draftArchiveLimit\":250}").statusCode());
        assertEquals(10, getJson("/api/fearless").path("finished").size(), "Eigene Grenze für Serien");
        assertEquals(250, getJson("/api/draft-archive").path("limit").asInt(), "Draft-Archiv unabhängig");
        assertEquals(200, send("POST", "/api/settings", "{\"fearlessSeriesLimit\":7}").statusCode());
        assertEquals(50, AppSettings.load(home).fearlessSeriesLimit(), "Unbekannte Zahl ergibt den Standard");
    }

    @Test
    void fearlessLocksAccumulateAndLastGameCanBeUndone() throws Exception {
        writeSeries(home, """
                {"version":1,"active":{"id":"%s","label":"Scrim","format":"BO5","startedAt":"2026-11-16T18:00:00Z",
                 "endedAt":null,"games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"16.22.1","result":"WIN",
                 "ally":[{"champion":1,"role":"TOP"},{"champion":2},{"champion":3},{"champion":4},{"champion":5}],
                 "enemy":[{"champion":6},{"champion":7},{"champion":8},{"champion":9},{"champion":10}],"bans":[11]}]},
                 "finished":[]}""".formatted(ID));

        JsonNode state = getJson("/api/fearless");
        assertEquals(10, state.path("locked").size(), "Picks beider Teams, keine Bans");
        assertEquals(1, state.path("locked").get(0).path("game").asInt());
        assertEquals(1, state.path("active").path("wins").asInt());
        assertEquals(2, state.path("active").path("nextGame").asInt());

        assertEquals(400, send("PUT", "/api/fearless/" + ID, "{\"order\":[1,1]}").statusCode());
        assertEquals(400, send("PUT", "/api/fearless/" + ID, "{\"order\":\"1\"}").statusCode());
        assertEquals(400, send("PUT", "/api/fearless/" + ID, "{}").statusCode());
        assertEquals(200, send("PUT", "/api/fearless/" + ID, "{\"order\":[1]}").statusCode());
        assertEquals("Scrim", getJson("/api/fearless").path("active").path("label").asText(),
                "Nur die Reihenfolge, Bezeichnung bleibt");

        JsonNode undone = sendJson("DELETE", "/api/fearless/game", null);
        assertEquals("TOP", undone.path("undone").path("ally").get(0).path("role").asText(), "Der Draft geht zurück aufs Brett");
        assertEquals(0, undone.path("locked").size());
        assertEquals(409, send("DELETE", "/api/fearless/game", null).statusCode(), "Kein Spiel mehr übrig");
    }

    @Test
    void removedFearlessGameLeavesSeriesButKeepsItsDraft() throws Exception {
        writeSeries(home, """
                {"version":2,"active":{"id":"%s","label":"Scrim","format":"BO5","startedAt":"2026-11-16T18:00:00Z",
                 "endedAt":null,"games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"","result":"WIN",
                 %s,"bans":[]},
                 {"number":2,"playedAt":"2026-11-16T19:20:00Z","patch":"","result":null,
                 %s,"bans":[]}]},
                 "finished":[]}""".formatted(ID, teams(0), teams(10)));
        writeArchive(home, """
                {"version":1,"entries":[{"id":"aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11","savedAt":"2026-11-16T17:00:00Z","patch":"",
                 %s,"bans":[]}]}""".formatted(teams(0)));

        assertEquals(404, send("DELETE", "/api/fearless/" + ID + "/game/3", null).statusCode());
        assertEquals(404, send("DELETE", "/api/fearless/" + ID + "/game/x", null).statusCode());
        JsonNode removed = sendJson("DELETE", "/api/fearless/" + ID + "/game/1", null);
        assertEquals(1, removed.path("active").path("games").size());
        assertEquals(11, removed.path("active").path("games").get(0).path("ally").get(0).path("champion").asInt(),
                "Spiel 2 rückt nach vorn");
        assertEquals(10, removed.path("locked").size(), "Nur noch die Sperren des nachgerückten Spiels");
        removed.path("locked").forEach(lock -> assertTrue(lock.path("champion").asInt() > 10, "Sperren des entfernten Spiels fallen weg"));
        assertFalse(removed.path("draftRecreated").asBoolean(), "Der Draft steht schon unter „Drafts“");
        assertEquals(0, removed.path("trash").size(), "Kein Papierkorb");
        JsonNode archive = getJson("/api/draft-archive");
        assertEquals(1, archive.path("entries").size(), "Der Draft bleibt");
        assertEquals(0, archive.path("trash").size());

        String draftId = "{\"draftId\":\"aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11\"}";
        JsonNode readded = sendJson("POST", "/api/fearless/" + ID + "/game", draftId);
        assertEquals(2, readded.path("game").asInt(), "Als nächstes Spiel wieder angehängt");
        JsonNode game = readded.path("active").path("games").get(1);
        assertEquals(1, game.path("ally").get(0).path("champion").asInt());
        assertEquals("2026-11-16T17:00:00Z", game.path("playedAt").asText(), "Mit dem Speicherdatum des Drafts");
        assertTrue(game.path("result").isNull(), "Ohne Ergebnis");
        assertEquals(20, readded.path("locked").size());
        assertEquals(400, send("POST", "/api/fearless/" + ID + "/game", draftId).statusCode(), "Champions schon in der Serie");
        assertEquals(404, send("POST", "/api/fearless/" + ID + "/game", "{\"draftId\":\"unbekannt\"}").statusCode());
        assertEquals(404, send("POST", "/api/fearless/aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11/game", draftId).statusCode(), "Unbekannte Serie");
        assertEquals(1, getJson("/api/draft-archive").path("entries").size(), "Kein neuer Draft");

        JsonNode recreated = sendJson("DELETE", "/api/fearless/" + ID + "/game/1", null);
        assertTrue(recreated.path("draftRecreated").asBoolean(), "Fehlt er unter „Drafts“, wird er neu angelegt");
        assertEquals(2, getJson("/api/draft-archive").path("entries").size());
    }

    @Test
    void rolesOfStoredDraftsAndSeriesGamesCanBeOverwritten() throws Exception {
        writeArchive(home, """
                {"version":1,"entries":[{"id":"aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11","savedAt":"2026-11-16T17:00:00Z","patch":"16.22.1",
                 %s,"bans":[11]}]}""".formatted(teams(0)));
        writeSeries(home, """
                {"version":1,"active":{"id":"%s","label":null,"format":"BO3","startedAt":"2026-11-16T18:00:00Z",
                 "endedAt":null,"games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"","result":null,
                 %s,"bans":[]}]},
                 "finished":[]}""".formatted(ID, teams(0)));
        String roles = """
                {"ally":[{"champion":2,"role":"JUNGLE"},{"champion":1},{"champion":3},{"champion":4},{"champion":5}],
                 "enemy":[{"champion":6},{"champion":7},{"champion":8},{"champion":9},{"champion":10}]}""";
        String otherChampion = roles.replace("\"champion\":10", "\"champion\":12");

        JsonNode updated = sendJson("PUT", "/api/draft-archive/aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11", roles);
        assertEquals("JUNGLE", updated.path("entry").path("ally").get(0).path("role").asText(), "Reihenfolge wie auf dem Brett");
        assertEquals(2, updated.path("entry").path("ally").get(0).path("champion").asInt());
        assertEquals(1, updated.path("seriesUpdated").asInt(), "Gleiches Fearless-Spiel geht mit");
        assertEquals(1, updated.path("entries").size());
        assertEquals("2026-11-16T17:00:00Z", updated.path("entries").get(0).path("savedAt").asText());
        assertEquals(11, updated.path("entries").get(0).path("bans").get(0).asInt());
        assertEquals(400, send("PUT", "/api/draft-archive/aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11", otherChampion).statusCode(),
                "Andere Champions überschreiben nichts");
        assertEquals(404, send("PUT", "/api/draft-archive/bbbbbbbb-6f3c-4d39-9a52-3d2f4f0e8a11", roles).statusCode());

        JsonNode series = sendJson("PUT", "/api/fearless/" + ID + "/game/1", roles);
        assertEquals("JUNGLE", series.path("active").path("games").get(0).path("ally").get(0).path("role").asText());
        assertEquals(0, series.path("draftsUpdated").asInt(), "Der gleiche Draft hatte diese Rollen schon");
        JsonNode coupled = sendJson("PUT", "/api/fearless/" + ID + "/game/1",
                roles.replace("{\"champion\":1}", "{\"champion\":1,\"role\":\"TOP\"}"));
        assertEquals(1, coupled.path("draftsUpdated").asInt(), "Gleicher Draft unter „Drafts“ geht mit");
        JsonNode archived = getJson("/api/draft-archive").path("entries").get(0);
        assertEquals("JUNGLE", archived.path("ally").get(0).path("role").asText());
        assertEquals("TOP", archived.path("ally").get(1).path("role").asText());
        assertEquals(400, send("PUT", "/api/fearless/" + ID + "/game/1", otherChampion).statusCode());
        assertEquals(400, send("PUT", "/api/fearless/" + ID + "/game/2", roles).statusCode());

        // Draft eines Spiels ersetzen (geladenes Serienspiel geändert): nur vollständige Bretter mit bekannten Champions.
        assertEquals(400, send("PUT", "/api/fearless/" + ID + "/game/1",
                "{\"replace\":true,\"ally\":[{\"champion\":103}],\"enemy\":[]}").statusCode());
        assertEquals(400, send("PUT", "/api/fearless/" + ID + "/game/1", otherChampion.replaceFirst("\\{","{\"replace\":true,")).statusCode(),
                "Unbekannter Champion");
        assertEquals(1, getJson("/api/fearless").path("active").path("games").size(), "Nichts geändert, kein neues Spiel");
    }

    @Test
    void savingRolesOfASeriesGameRebuildsItsDraftWhenItIsGoneFromDrafts() throws Exception {
        writeSeries(home, """
                {"version":2,"active":null,"finished":[{"id":"%s","label":null,"format":"BO3","startedAt":"2026-11-16T18:00:00Z",
                 "endedAt":"2026-11-16T19:00:00Z","games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"16.22.1","result":null,
                 %s,"bans":[11]}]}]}"""
                .formatted(ID, teams(0)));
        String roles = """
                {"ally":[{"champion":1,"role":"TOP"},{"champion":2},{"champion":3},{"champion":4},{"champion":5}],
                 "enemy":[{"champion":6},{"champion":7},{"champion":8},{"champion":9},{"champion":10}]}""";

        JsonNode saved = sendJson("PUT", "/api/fearless/" + ID + "/game/1", roles);
        assertTrue(saved.path("draftsRecreated").asBoolean(), "Unter „Drafts“ fehlte er ganz");
        JsonNode entry = getJson("/api/draft-archive").path("entries").get(0);
        assertEquals("TOP", entry.path("ally").get(0).path("role").asText());
        assertEquals("2026-11-16T18:40:00Z", entry.path("savedAt").asText(), "Zeitpunkt des Spiels");
        assertEquals(11, entry.path("bans").get(0).asInt());

        assertFalse(sendJson("PUT", "/api/fearless/" + ID + "/game/1", roles)
                .path("draftsRecreated").asBoolean(), "Jetzt vorhanden: kein zweiter Eintrag");
        send("DELETE", "/api/draft-archive/" + entry.path("id").asText(), null);
        assertFalse(sendJson("PUT", "/api/fearless/" + ID + "/game/1", roles)
                .path("draftsRecreated").asBoolean(), "Im Papierkorb: nicht neu anlegen");
        assertEquals(0, getJson("/api/draft-archive").path("entries").size());
    }

    @Test
    void correctedFearlessResultReopensTheSeries() throws Exception {
        writeSeries(home, """
                {"version":1,"active":null,"finished":[{"id":"%s","label":null,"format":"BO3","startedAt":"2026-11-16T18:00:00Z",
                 "endedAt":"2026-11-16T19:00:00Z","games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"","result":"WIN",
                 %s,"bans":[]},
                 {"number":2,"playedAt":"2026-11-16T19:00:00Z","patch":"","result":"WIN",
                 %s,"bans":[]}]}]}"""
                .formatted(ID, teams(0), teams(10)));

        assertEquals(400, send("PUT", "/api/fearless/" + ID + "/game/2", "{\"result\":\"DRAW\"}").statusCode());
        JsonNode changed = sendJson("PUT", "/api/fearless/" + ID + "/game/2", "{\"result\":\"LOSS\"}");
        assertTrue(changed.path("reopened").asBoolean(), "2:0 → 1:1 im Best-of-3");
        assertEquals(ID, changed.path("active").path("id").asText());
        assertEquals(3, changed.path("active").path("nextGame").asInt(), "Ein drittes Spiel kann folgen");
        assertEquals(0, changed.path("finished").size());
        JsonNode cleared = sendJson("PUT", "/api/fearless/" + ID + "/game/1", "{\"result\":null}");
        assertTrue(cleared.path("active").path("games").get(0).path("result").isNull());
        assertEquals(400, send("PUT", "/api/fearless/" + ID + "/game/9", "{\"result\":\"WIN\"}").statusCode(), "Spiel gibt es nicht");
    }

    @Test
    void deletedFearlessSeriesCanBeRestoredOrPurgedFromTrash() throws Exception {
        writeSeries(home, """
                {"version":1,"active":null,"finished":[{"id":"%s","label":"Scrim","format":"BO3","startedAt":"2026-11-16T18:00:00Z",
                 "endedAt":"2026-11-16T19:00:00Z","games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"","result":null,
                 %s,"bans":[]}]}]}"""
                .formatted(ID, teams(0)));

        writeArchive(home, """
                {"version":1,"entries":[{"id":"aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11","savedAt":"2026-11-16T17:00:00Z","patch":"",
                 "ally":[{"champion":6},{"champion":7},{"champion":8},{"champion":9},{"champion":10}],
                 "enemy":[{"champion":1},{"champion":2},{"champion":3},{"champion":4},{"champion":5}],"bans":[]},
                 {"id":"bbbbbbbb-6f3c-4d39-9a52-3d2f4f0e8a11","savedAt":"2026-11-15T17:00:00Z","patch":"",
                 %s,"bans":[]}]}""".formatted(teams(10)));

        JsonNode deleted = sendJson("DELETE", "/api/fearless/" + ID, null);
        assertEquals(0, deleted.path("finished").size());
        assertEquals(1, deleted.path("draftsMoved").asInt(), "Das gleiche Spiel unter Drafts geht mit");
        JsonNode archive = getJson("/api/draft-archive");
        assertEquals(1, archive.path("entries").size());
        assertEquals("aaaaaaaa-6f3c-4d39-9a52-3d2f4f0e8a11", archive.path("trash").get(0).path("id").asText());
        assertEquals(7, deleted.path("trashDays").asInt());
        assertEquals("Scrim", deleted.path("trash").get(0).path("label").asText());
        assertTrue(deleted.path("trash").get(0).path("expiresAt").isTextual());

        assertEquals(404, send("POST", "/api/fearless/" + ID + "/foo", null).statusCode());
        JsonNode restored = sendJson("POST", "/api/fearless/" + ID + "/restore", null);
        assertEquals(1, restored.path("finished").size());
        assertEquals(1, restored.path("draftsRestored").asInt(), "Und kommt mit zurück");
        assertEquals(2, getJson("/api/draft-archive").path("entries").size());
        assertEquals(0, restored.path("trash").size());
        assertEquals(404, send("POST", "/api/fearless/" + ID + "/restore", null).statusCode());

        assertEquals(409, send("DELETE", "/api/fearless/" + ID + "/game/1", null).statusCode(),
                "Einziges Spiel einer beendeten Serie: die Serie löschen");
        send("DELETE", "/api/fearless/" + ID, null);
        assertEquals(200, send("DELETE", "/api/fearless/trash/" + ID, null).statusCode());
        assertEquals(404, send("DELETE", "/api/fearless/trash/" + ID, null).statusCode());
        assertEquals(0, sendJson("DELETE", "/api/fearless/trash", null).path("trash").size());
    }

    @Test
    void fearlessGamesAreShownTopToSupportWithoutChangingStoredRoles() throws Exception {
        writeSeries(home, """
                {"version":1,"active":{"id":"%s","label":null,"format":"BO3","startedAt":"2026-11-16T18:00:00Z","endedAt":null,
                 "games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"","result":null,
                 "ally":[{"champion":1,"role":"UTILITY"},{"champion":2,"role":"TOP"},{"champion":3,"role":"MIDDLE"},
                         {"champion":4,"role":"BOTTOM"},{"champion":5,"role":"JUNGLE"}],
                 "enemy":[{"champion":6},{"champion":7},{"champion":8},{"champion":9},{"champion":10}],"bans":[]}]},
                 "finished":[]}""".formatted(ID));

        JsonNode state = getJson("/api/fearless");
        assertEquals("[2, 5, 3, 4, 1, 6, 7, 8, 9, 10]", state.path("locked").findValuesAsText("champion").toString(),
                "Ohne Lolalytics nach festen Rollen, Gegner ohne Rolle in bisheriger Reihenfolge");
        JsonNode ally = state.path("active").path("games").get(0).path("ally");
        assertEquals("TOP", ally.get(0).path("role").asText());
        assertTrue(Files.readString(DraftFiles.series(home)).indexOf("\"UTILITY\"")
                < Files.readString(DraftFiles.series(home)).indexOf("\"TOP\""), "Datei unverändert");
    }

    @Test
    void seriesGamesOfOlderFilesAppearUnderDraftsAndFullSeriesReopensWithMoreGames() throws Exception {
        writeSeries(home, """
                {"version":1,"active":null,"finished":[{"id":"%s","label":"Scrim","format":"OPEN","maxGames":1,
                 "startedAt":"2026-11-16T18:00:00Z","endedAt":"2026-11-16T19:00:00Z",
                 "games":[{"number":1,"playedAt":"2026-11-16T18:40:00Z","patch":"16.22.1","result":"WIN",
                 %s,"bans":[]}]}]}""".formatted(ID, teams(0)));

        JsonNode drafts = getJson("/api/draft-archive");
        assertEquals(1, drafts.path("entries").size(), "Das Serienspiel steht unter „Drafts“");
        assertEquals("2026-11-16T18:40:00Z", drafts.path("entries").get(0).path("savedAt").asText(), "Mit dem Spielzeitpunkt");
        get("/api/fearless");
        assertEquals(1, getJson("/api/draft-archive").path("entries").size(), "Nur einmal nachgetragen");

        JsonNode reopened = sendJson("PUT", "/api/fearless/" + ID, "{\"maxGames\":3}");
        assertTrue(reopened.path("reopened").asBoolean(), "Volle Serie läuft mit mehr Platz wieder");
        assertEquals(ID, reopened.path("active").path("id").asText());
        assertEquals(3, reopened.path("active").path("maxGames").asInt());
    }
}
