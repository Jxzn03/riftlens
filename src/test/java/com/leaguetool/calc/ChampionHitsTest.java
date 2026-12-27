package com.leaguetool.calc;

import com.leaguetool.model.BaseStats;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ChampionHitsTest {

    /** Level 18: 111 AD (60 Grund-AD + 51), 100 AP. */
    private static final FinalStats STATS = ChampionBuildCalculator.compute(
            new BaseStats(600, 0, 300, 0, 330, 30, 0, 30, 0, 550, 8, 0, 8, 0, 0, 0, 60, 3, 0.65, 0), 18,
            StatBlock.of(StatType.ABILITY_POWER, 100), 0.65, AdaptiveType.MAGIC);
    private static final Target TARGET = new Target(0, 0, 0, 2000, 100);

    @Test
    void formulaWithLevelRangeAndRatios() {
        ChampionHits.Parsed p = ChampionHits.parse("20 – 180 (based on level) (+ 50% AP) bonus magic damage.",
                List.of(), STATS, TARGET);
        assertEquals(230, p.raw(), 1e-9);
        assertEquals(Target.Damage.MAGIC, p.type());
    }

    @Test
    void shareOfTheTargetsHealth() {
        assertEquals(100, ChampionHits.parse("5% of the target's maximum health", List.of(), STATS, TARGET).raw(), 1e-9);
    }

    @Test
    void unknownTermsGiveNothingInsteadOfAWrongNumber() {
        assertNull(ChampionHits.parse("20 (+ 50% of something new) magic damage", List.of(), STATS, TARGET));
        assertNull(ChampionHits.parse("30 to 80 by 10 magic damage", List.of(), STATS, TARGET));
    }
}
