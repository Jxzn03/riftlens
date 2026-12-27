package com.leaguetool.data.wiki;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WikiValuesTest {

    @AfterEach
    void reset() {
        WikiValues.readItems("");
    }

    @Test
    void numbersFollowTheModuleAndMissingOnesKeepTheStoredValue() {
        WikiValues.readItems("""
                return {
                    ["Infinity Edge"] = {
                        ["stats"] = {
                            ["critdamage"]  = 40,
                        },
                    },
                    ["Trinity Force"] = {
                        ["description"] = "deals {{as|150% '''base''' AD}}",
                    },
                }
                """);
        assertEquals(40, WikiValues.get(WikiValues.Value.IE_CRIT_DAMAGE));
        assertEquals(150, WikiValues.get(WikiValues.Value.TRINITY_BASE_AD));
        assertEquals(125, WikiValues.get(WikiValues.Value.REAVER_BASE_AD));
        assertTrue(WikiValues.unconfirmed().contains("Essence Reaver"));
        assertTrue(!WikiValues.unconfirmed().contains("Trinity Force"));
        assertEquals("40", WikiMarkup.toPlain("{{#invoke:ItemData|get|item=Infinity Edge|datatype=critdamage}}"));
    }

    @Test
    void critModifiersComeFromTheChampionModule() {
        WikiValues.readChampions("""
                return {
                  ["Yasuo"] = {
                    ["stats"] = {
                      ["crit_mod"] = 0.9,
                    },
                  },
                }
                """);
        assertEquals("0.9", WikiMarkup.toPlain("{{ccd|Yasuo|crit_mod}}"));
        assertEquals("1", WikiMarkup.toPlain("{{ccd|Garen|crit_mod}}"));
        WikiValues.readChampions("  [\"Yasuo\"] = {\n [\"crit_mod\"] = 0.95,\n  [\"Yone\"] = {\n [\"crit_mod\"] = 0.95,");
    }
}
