package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiChampionData;
import com.leaguetool.model.BaseStats;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class BaseStatTest {

    /** Ezreal aus Data Dragon 16.24.1: kein Angriffsschaden je Level. */
    private static final BaseStats EZREAL_DD = new BaseStats(600, 102, 375, 70, 325, 24, 4.2, 33, 1.1, 550,
            4, 0.65, 8.5, 1, 0, 0, 60, 0, 0.625, 2.5);

    private static final WikiChampionData EZREAL_WIKI = WikiChampionData.fromLua("Ezreal", Map.of(
            "id", 81.0, "apiname", "Ezreal", "stats", Map.of(
                    "hp_base", 600.0, "hp_lvl", 102.0, "dam_base", 60.0, "dam_lvl", 3.75,
                    "as_base", 0.625, "as_lvl", 2.5)));

    @Test
    void theWikiSuppliesTheAttackDamageGrowthDataDragonOmits() {
        BaseStats merged = BaseStat.merged(EZREAL_DD, EZREAL_WIKI);
        assertEquals(3.75, merged.attackDamagePerLevel());
        // Level 18: 60 + 3,75 × 17.
        assertEquals(123.75, TestBuilds.compute(merged, 18, StatBlock.EMPTY).totalAd(), 1e-9);
    }

    @Test
    void championsWithoutManaGainNothingFromItemMana() {
        BaseStats akali = new BaseStats(600, 119, 200, 0, 345, 23, 4.7, 37, 2.05, 125,
                9, 0.9, 50, 0, 0, 0, 62, 3.3, 0.625, 3.2);
        StatBlock manamune = StatBlock.of(StatType.MANA, 500).plus(StatBlock.of(StatType.AD_PER_MAX_MANA, 2))
                .plus(StatBlock.of(StatType.MANA_REGEN, 100));
        assertFalse(ChampionBuildCalculator.usesMana(akali));
        FinalStats stats = ChampionBuildCalculator.compute(akali, 1, manamune, 0.625, AdaptiveType.PHYSICAL, false);
        assertEquals(200, stats.maxMana(), 1e-9);
        assertEquals(50, stats.manaRegen(), 1e-9);
        assertEquals(62, stats.totalAd(), 1e-9);
    }

    @Test
    void valuesMissingInTheWikiStayFromDataDragon() {
        BaseStats merged = BaseStat.merged(EZREAL_DD, EZREAL_WIKI);
        assertEquals(375, merged.mp());
        assertEquals(70, merged.mpPerLevel());
        assertEquals(550, merged.attackRange());
    }

    @Test
    void withoutWikiDataDataDragonApplies() {
        assertEquals(EZREAL_DD, BaseStat.merged(EZREAL_DD, null));
    }
}
