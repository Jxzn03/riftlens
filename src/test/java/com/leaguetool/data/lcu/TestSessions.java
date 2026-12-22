package com.leaguetool.data.lcu;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.testutil.Json;

/** Antworten des League-Clients auf die Abfrage der Champion-Auswahl. */
final class TestSessions {

    /**
     * Ranked-Draft, Pick-Phase: Ahri (eigener Platz 2) gesperrt, Lee Sin zeigt gerade Jarvan, Platz 3 hat Thresh
     * angesagt. Beim Gegner ist Aatrox gesperrt, Platz 6 hovert gerade (für uns unsichtbar). Namen und Kennungen stehen
     * absichtlich darin: Sie dürfen nicht übernommen werden.
     */
    static final String DRAFT = """
            {
              "gameId": 7001, "localPlayerCellId": 2, "isSpectating": false,
              "timer": {"phase": "BAN_PICK"},
              "bans": {"myTeamBans": [], "theirTeamBans": [], "numBans": 4},
              "actions": [
                [{"actorCellId": 0, "championId": 157, "completed": true, "isAllyAction": true, "isInProgress": false, "type": "ban"},
                 {"actorCellId": 5, "championId": 238, "completed": true, "isAllyAction": false, "isInProgress": false, "type": "ban"},
                 {"actorCellId": 6, "championId": 0, "completed": true, "isAllyAction": false, "isInProgress": false, "type": "ban"}],
                [{"actorCellId": 2, "championId": 103, "completed": true, "isAllyAction": true, "isInProgress": false, "type": "pick"}],
                [{"actorCellId": 5, "championId": 266, "completed": true, "isAllyAction": false, "isInProgress": false, "type": "pick"},
                 {"actorCellId": 6, "championId": 64, "completed": false, "isAllyAction": false, "isInProgress": true, "type": "pick"}],
                [{"actorCellId": 1, "championId": 59, "completed": false, "isAllyAction": true, "isInProgress": true, "type": "pick"},
                 {"actorCellId": 3, "championId": 0, "completed": false, "isAllyAction": true, "isInProgress": false, "type": "pick"}],
                [{"actorCellId": 7, "championId": 0, "completed": false, "isAllyAction": false, "isInProgress": false, "type": "pick"}]
              ],
              "myTeam": [
                {"cellId": 1, "championId": 59, "championPickIntent": 0, "assignedPosition": "jungle", "summonerId": 111,
                 "puuid": "puuid-ally-1", "gameName": "Mitspieler", "tagLine": "EUW", "nameVisibilityType": "HIDDEN"},
                {"cellId": 2, "championId": 103, "championPickIntent": 0, "assignedPosition": "middle", "summonerId": 222,
                 "puuid": "puuid-self", "gameName": "Ich", "tagLine": "EUW"},
                {"cellId": 3, "championId": 0, "championPickIntent": 412, "assignedPosition": "utility", "summonerId": 333,
                 "puuid": "puuid-ally-3", "gameName": "Supporter", "tagLine": "EUW"}
              ],
              "theirTeam": [
                {"cellId": 5, "championId": 266, "championPickIntent": 0, "assignedPosition": "top", "summonerId": 555,
                 "puuid": "puuid-enemy-5", "gameName": "Gegner", "obfuscatedPuuid": "x"},
                {"cellId": 6, "championId": 64, "championPickIntent": 64, "assignedPosition": "jungle", "summonerId": 666},
                {"cellId": 7, "championId": 0, "championPickIntent": 0, "assignedPosition": "", "summonerId": 0}
              ]
            }
            """;

    private TestSessions() {
    }

    static JsonNode draft() {
        return Json.tree(DRAFT);
    }
}
