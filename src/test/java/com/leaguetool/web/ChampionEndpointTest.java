package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Werte je Level, Auswertung des Builds und Scaling eines Champions. */
class ChampionEndpointTest extends WebServerTestBase {

    private static String rowValue(JsonNode rows, String label) {
        for (JsonNode row : rows) {
            if (label.equals(row.path("label").asText())) {
                return row.path("total").asText();
            }
        }
        return "";
    }

    @Test
    void levelsContainAllEighteenLevels() throws Exception {
        HttpResponse<String> response = get("/api/champions/Ahri/levels");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode data = json.readTree(response.body());
        assertEquals(18, data.path("finals").size());
        assertEquals(20, data.path("base").path(0).path("values").size());
    }

    @Test
    void levelsIncludeTheRunePage() throws Exception {
        JsonNode plain = getJson("/api/champions/Ahri/levels");
        // Ultimate Hunter mit 5 Stapeln, Shards: Ability Haste, Adaptive Force, Health (65).
        HttpResponse<String> response = get("/api/champions/Ahri/levels?runes=8106&shards=5007,5008,5011&stacks=8106:5");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode withRunes = json.readTree(response.body());
        assertEquals(4, withRunes.path("runeCount").asInt());
        JsonNode level1 = withRunes.path("finals").path(0);
        double health = level1.path(0).path("total").asDouble();
        assertEquals(plain.path("finals").path(0).path(0).path("total").asDouble() + 65, health, 0.6);
        assertTrue(rowValue(level1, "Ability Haste").startsWith("8"), level1.toString());
        assertTrue(rowValue(level1, "Haste Ultimate").startsWith("39"), "8 + 6 + 5 × 5");

        assertEquals(400, get("/api/champions/Ahri/levels?runes=abc").statusCode());
        assertEquals(400, get("/api/champions/Ahri/levels?runes=8106&stacks=8106").statusCode());
    }

    @Test
    void insightsDeliverBuildHasteAndSummonerSpellHasteEvenWithoutWiki() throws Exception {
        // Das Fixture enthält keine Haste-Items; die Auswertung der Item-Texte prüfen die calc-Tests.
        HttpResponse<String> response = get("/api/champions/Ahri/insights?level=11&items=3157");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode data = json.readTree(response.body());
        assertTrue(data.path("disabled").asBoolean(), "Wiki ist im Test aus");
        assertEquals(1, data.path("itemCount").asInt());
        assertEquals(5, data.path("haste").size(), "Haste je Slot P, Q, W, E, R auch ohne Wiki");
        assertTrue(data.path("summonerSpellHaste").isNumber());
        assertEquals(0, data.path("staticCooldowns").size());
    }

    @Test
    void scalingListsTheCurvesOfAChampion() throws Exception {
        HttpResponse<String> response = get("/api/champions/Ahri/scaling");
        assertEquals(200, response.statusCode());
        JsonNode curve = json.readTree(response.body()).path("curves").path(0);
        assertEquals("MIDDLE", curve.path("role").asText());
        assertEquals(18, curve.path("values").size());
        assertTrue(curve.path("peak").isTextual());
        assertFalse(curve.path("own").asBoolean());
    }

    @Test
    void roleIsEstimatedFromTagsWithoutWiki() throws Exception {
        assertEquals("MIDDLE", getJson("/api/champions/Ahri/role").path("role").asText());
    }

    @Test
    void unknownChampionIsNotFound() throws Exception {
        assertEquals(404, get("/api/champions/GibtEsNicht/levels").statusCode());
    }
}
