package com.leaguetool.calc;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DamageCalculatorTest {

    private static final double EPS = 1e-9;

    @Test
    void everyScalingStatReadsItsValue() {
        FinalStats stats = new FinalStats(9,
                4, 5, 0,
                0, 0, 0,
                2, 3,
                1,
                6, 7, 8, 10,
                0, 0, 0,
                0,
                0, 0,
                0,
                0,
                0,
                StatBlock.EMPTY);
        assertEquals(1, ScalingStat.AP.valueFrom(stats));
        assertEquals(2, ScalingStat.AD.valueFrom(stats));
        assertEquals(3, ScalingStat.BONUS_AD.valueFrom(stats));
        assertEquals(4, ScalingStat.MAX_HEALTH.valueFrom(stats));
        assertEquals(5, ScalingStat.BONUS_HEALTH.valueFrom(stats));
        assertEquals(6, ScalingStat.ARMOR.valueFrom(stats));
        assertEquals(7, ScalingStat.BONUS_ARMOR.valueFrom(stats));
        assertEquals(8, ScalingStat.MAGIC_RESIST.valueFrom(stats));
        assertEquals(10, ScalingStat.BONUS_MAGIC_RESIST.valueFrom(stats));
        assertEquals(9, ScalingStat.LEVEL.valueFrom(stats));
    }

    @Test
    void effectiveHealth() {
        assertEquals(2000, DamageCalculator.effectiveHealth(1000, 100), EPS);
        assertEquals(1000, DamageCalculator.effectiveHealth(1000, 0), EPS);
        assertEquals(750, DamageCalculator.effectiveHealth(1000, -50), EPS);
        assertEquals(1500, DamageCalculator.effectiveHealth(1000, 50), EPS);
        assertEquals(1000 / 1.5, DamageCalculator.effectiveHealth(1000, -100), EPS);
    }

    // --- Texte aus dem Wiki -------------------------------------------------------------------------

    @Test
    void parsesScalingStatNames() {
        assertEquals(Optional.of(ScalingStat.AP), ScalingStat.parse("AP"));
        assertEquals(Optional.of(ScalingStat.AP), ScalingStat.parse("ability power"));
        assertEquals(Optional.of(ScalingStat.BONUS_AD), ScalingStat.parse("bonus AD"));
        assertEquals(Optional.of(ScalingStat.BONUS_AD), ScalingStat.parse("  Bonus   Attack Damage "));
        assertEquals(Optional.of(ScalingStat.AD), ScalingStat.parse("AD"));
        assertEquals(Optional.of(ScalingStat.MAX_HEALTH), ScalingStat.parse("maximum health"));
        assertEquals(Optional.of(ScalingStat.BONUS_HEALTH), ScalingStat.parse("bonus health"));
        assertEquals(Optional.of(ScalingStat.ARMOR), ScalingStat.parse("armor"));
        assertEquals(Optional.of(ScalingStat.BONUS_ARMOR), ScalingStat.parse("bonus armor"));
        assertEquals(Optional.of(ScalingStat.MAGIC_RESIST), ScalingStat.parse("magic resistance"));
        assertEquals(Optional.of(ScalingStat.BONUS_MAGIC_RESIST), ScalingStat.parse("bonus magic resistance"));
        assertEquals(Optional.of(ScalingStat.LEVEL), ScalingStat.parse("level"));
    }

    @Test
    void scalingStatParseIgnoresLeadingRatio() {
        assertEquals(Optional.of(ScalingStat.AP), ScalingStat.parse("50% AP"));
        assertEquals(Optional.of(ScalingStat.BONUS_AD), ScalingStat.parse("(+ 60% bonus AD)"));
    }

    @Test
    void scalingStatParseRejectsUnknownAndTargetStats() {
        assertEquals(Optional.empty(), ScalingStat.parse("target's maximum health"));
        assertEquals(Optional.empty(), ScalingStat.parse("missing health"));
        assertEquals(Optional.empty(), ScalingStat.parse(""));
        assertEquals(Optional.empty(), ScalingStat.parse(null));
    }
}
