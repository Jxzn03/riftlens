package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BattleEndpointTest extends WebServerTestBase {

    private static final String DUMMY = "{\"dummy\":{\"hp\":2000,\"bonusHp\":200,\"armor\":50,\"mr\":50}}";

    private static String body(String me, String enemy, String fight) {
        return "{\"me\":" + me + ",\"enemy\":" + enemy + ",\"fight\":" + fight + "}";
    }

    private JsonNode battle(String me, String enemy, String fight) throws Exception {
        return sendJson("POST", "/api/battle", body(me, enemy, fight));
    }

    private static JsonNode value(JsonNode side, String label) {
        for (JsonNode row : side.path("values")) {
            if (row.path("label").asText().equals(label)) {
                return row;
            }
        }
        throw new AssertionError(label + " fehlt: " + side);
    }

    @Test
    void valuesSplitIntoBaseAndSetup() throws Exception {
        JsonNode r = battle("{\"champion\":\"Ahri\",\"level\":11,\"items\":[3089],\"extra\":{\"haste\":20}}", DUMMY,
                "{\"mode\":\"time\",\"seconds\":5}");
        JsonNode ap = value(r.path("me"), "Fähigkeitsstärke");
        assertEquals("0", ap.path("base").asText());
        assertTrue(ap.path("value").asDouble() > 100, ap.toString());
        assertEquals(20, value(r.path("me"), "Ability Haste").path("value").asDouble());
        assertTrue(r.path("enemy").isNull());
        assertTrue(r.path("fight").path("mine").path("damage").asDouble() > 0);
        assertEquals(2000, r.path("fight").path("enemyMax").asDouble());
        // Ohne Wiki fehlt der Schaden der Fähigkeiten sichtbar, Werte und Angriffe gehen weiter.
        assertTrue(r.path("me").path("insights").path("disabled").asBoolean());
    }

    @Test
    void activeBuffsSayWhatTheyAdd() throws Exception {
        JsonNode gains = battle("{\"champion\":\"Ahri\",\"level\":11,\"baron\":26,\"spells\":[\"ignite\"],"
                + "\"drakes\":[0,0,0,0,1,0],\"extra\":{\"ms\":20}}", DUMMY, "{\"mode\":\"time\"}").path("me").path("gains");
        assertTrue(gains.path("baron").toString().contains("+19 AD"), gains.toString());
        assertTrue(gains.path("drake:Hextech").toString().contains("+5 Ability Haste"), gains.toString());
        assertTrue(gains.path("spell:ignite").toString().contains("Ignite"), gains.toString());
        assertTrue(gains.path("extra:ms").toString().contains("MS"), gains.toString());
        assertEquals(4, gains.size(), "nur Aktives: " + gains);
    }

    @Test
    void tenacityHasAGoldStatSlowResistIsListed() throws Exception {
        JsonNode gains = battle("{\"champion\":\"Ahri\",\"level\":11,\"drakes\":[0,0,0,1,0,1]}", DUMMY,
                "{\"mode\":\"time\"}").path("me").path("gains");
        assertEquals("TENACITY", gains.path("drake:Chemtech").path(0).path("stat").asText(), gains.toString());
        assertTrue(gains.path("drake:Cloud").toString().contains("+5 % Slow Resist"), gains.toString());
    }

    @Test
    void healthRunesAreAutomaticUnlessSetByHand() throws Exception {
        String auto = "{\"champion\":\"Ahri\",\"level\":11,\"runes\":[8014]%s}";
        String dummy = "{\"dummy\":{\"hp\":1000}}";
        String time = "{\"mode\":\"time\",\"seconds\":30}";
        JsonNode automatic = battle(auto.formatted(""), dummy, time);
        JsonNode off = battle(auto.formatted(",\"stacks\":{\"8014\":0}"), dummy, time);
        String text = automatic.path("me").path("gains").path("stack:8014").toString();
        assertTrue(text.contains("DPS") || text.contains("Schaden"), automatic.path("me").path("gains").toString());
        assertTrue(off.path("me").path("gains").path("stack:8014").isMissingNode(), off.path("me").path("gains").toString());
    }

    @Test
    void bothSidesHaveTheirOwnSetupAndLevel() throws Exception {
        JsonNode r = battle("{\"champion\":\"Ahri\",\"level\":3}", "{\"champion\":\"Ahri\",\"level\":18,\"hpPct\":50}",
                "{\"mode\":\"duel\",\"seconds\":10}");
        double mine = value(r.path("me"), "Leben").path("value").asDouble();
        double theirs = value(r.path("enemy"), "Leben").path("value").asDouble();
        assertTrue(theirs > mine, theirs + " > " + mine);
        assertEquals(theirs / 2, r.path("fight").path("enemyStart").asDouble(), 1e-6);
        assertTrue(r.path("fight").path("enemy").path("damage").asDouble() > 0);
    }

    @Test
    void levelsCoverTheWholeGame() throws Exception {
        JsonNode levels = sendJson("POST", "/api/battle/levels",
                body("{\"champion\":\"Aatrox\"}", DUMMY, "{\"mode\":\"time\",\"seconds\":5}")).path("levels");
        assertEquals(18, levels.size());
        assertTrue(levels.path(17).path("damage").asDouble() > levels.path(0).path("damage").asDouble());
    }

    @Test
    void onlyTopLanersReachLevelTwentyWithoutMoreSkillPoints() throws Exception {
        String fight = "{\"mode\":\"time\",\"seconds\":5}";
        JsonNode top = battle("{\"champion\":\"Aatrox\",\"role\":\"TOP\",\"level\":20}", DUMMY, fight).path("me");
        JsonNode other = battle("{\"champion\":\"Aatrox\",\"role\":\"MIDDLE\",\"level\":20}", DUMMY, fight).path("me");
        assertEquals(20, top.path("level").asInt());
        assertEquals(18, other.path("level").asInt());
        assertEquals(other.path("ranks"), top.path("ranks"));
        assertTrue(value(top, "Leben").path("value").asDouble() > value(other, "Leben").path("value").asDouble());
        assertEquals(20, sendJson("POST", "/api/battle/levels",
                body("{\"champion\":\"Aatrox\",\"role\":\"TOP\"}", DUMMY, fight)).path("levels").size());
    }

    @Test
    void badRequestsAreRejected() throws Exception {
        String fight = "{\"mode\":\"time\"}";
        assertEquals(400, send("POST", "/api/battle", "{}").statusCode());
        assertEquals(400, send("POST", "/api/battle", body(DUMMY, DUMMY, fight)).statusCode());
        assertEquals(400, send("POST", "/api/battle", body("{\"champion\":\"Niemand\"}", DUMMY, fight)).statusCode());
        assertEquals(400, send("POST", "/api/battle", body("{\"champion\":\"Ahri\"}", DUMMY, "{\"mode\":\"krieg\"}")).statusCode());
        assertEquals(400, send("POST", "/api/battle",
                body("{\"champion\":\"Ahri\"}", DUMMY, "{\"mode\":\"combo\",\"combo\":[\"X\"]}")).statusCode());
        assertEquals(404, send("POST", "/api/battle/unbekannt", body("{\"champion\":\"Ahri\"}", DUMMY, fight)).statusCode());
    }
}
