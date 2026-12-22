package com.leaguetool.web;

import com.leaguetool.config.AppSettings;
import com.leaguetool.data.lcu.ChampSelect;
import com.leaguetool.data.lcu.LcuSync;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Abgleich mit dem League-Client: Datenschutz der Antwort, Schalter und Ordner. */
class ClientSyncEndpointTest extends WebServerTestBase {

    /** Echte Sitzung mit Namen, PUUIDs und Summoner-IDs: Nichts davon darf in der Antwort an das Fenster stehen. */
    @Test
    void responseContainsNoNamesOrAccountIds() throws Exception {
        String session = """
                {"gameId": 5, "localPlayerCellId": 0, "timer": {"phase": "BAN_PICK"}, "bans": {},
                 "actions": [[{"actorCellId": 0, "championId": 103, "completed": true, "type": "pick"}]],
                 "myTeam": [{"cellId": 0, "championId": 103, "assignedPosition": "middle", "summonerId": 424242,
                             "puuid": "puuid-geheim", "gameName": "Spielername", "tagLine": "EUW1"}],
                 "theirTeam": [{"cellId": 5, "championId": 0, "summonerId": 777777, "puuid": "puuid-gegner",
                                "obfuscatedPuuid": "verschleiert", "gameName": "Gegnername"}]}
                """;
        ChampSelect cs = ChampSelect.parse(Json.tree(session));
        String json = Json.write(
                ClientSyncEndpoint.json(new LcuSync.State(LcuSync.Status.CHAMP_SELECT, "läuft", cs)));

        assertTrue(json.contains("\"champion\":103"), json);
        assertTrue(json.contains("\"role\":\"MIDDLE\""), json);
        for (String secret : List.of("puuid", "Spielername", "Gegnername", "424242", "777777", "verschleiert", "EUW1", "summoner")) {
            assertFalse(json.contains(secret), "Darf nicht enthalten sein: " + secret + " in " + json);
        }
    }

    @Test
    void clientSyncIsOffByDefault() throws Exception {
        HttpResponse<String> state = get("/api/lcu");
        assertEquals(200, state.statusCode());
        assertTrue(state.body().contains("\"status\":\"OFF\""), state.body());

        assertEquals(400, send("POST", "/api/lcu", "{\"enabled\":\"ja\"}").statusCode());
        assertEquals(401, getAnonymous("/api/lcu").statusCode(), "nur mit Sitzungs-Cookie");
        assertTrue(get("/api/settings").body().contains("\"lcuFolder\":\"\""), "Standard: automatisch suchen");
    }

    @Test
    void clientSyncSwitchIsSaved() throws Exception {
        HttpResponse<String> on = send("POST", "/api/lcu", "{\"enabled\":true}");
        assertEquals(200, on.statusCode());
        assertFalse(on.body().contains("\"status\":\"OFF\""), on.body());
        assertTrue(AppSettings.load(home).lcuSyncEnabled(), "Der nächste Start übernimmt den Schalter");

        send("POST", "/api/lcu", "{\"enabled\":false}");
        assertFalse(AppSettings.load(home).lcuSyncEnabled());
        assertTrue(get("/api/lcu").body().contains("\"status\":\"OFF\""));
    }

    @Test
    void leagueFolderMustContainTheClient() throws Exception {
        HttpResponse<String> response = send("POST", "/api/settings", "{\"lcuFolder\":\"C:/gibt/es/nicht\"}");
        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("LeagueClient.exe"), response.body());
    }
}
