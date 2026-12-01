package com.leaguetool.calc;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static com.leaguetool.calc.StatCalculatorTest.AHRI;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DamageCalculatorTest {

    private static final double EPS = 1e-9;

    @Test
    void everyScalingStatReadsItsInputValue() {
        DamageInput in = new DamageInput(1, 9, 1, 2, 3, 4, 5, 6, 7, 8, 10);
        assertEquals(1, ScalingStat.AP.valueFrom(in));
        assertEquals(2, ScalingStat.AD.valueFrom(in));
        assertEquals(3, ScalingStat.BONUS_AD.valueFrom(in));
        assertEquals(4, ScalingStat.MAX_HEALTH.valueFrom(in));
        assertEquals(5, ScalingStat.BONUS_HEALTH.valueFrom(in));
        assertEquals(6, ScalingStat.ARMOR.valueFrom(in));
        assertEquals(7, ScalingStat.BONUS_ARMOR.valueFrom(in));
        assertEquals(8, ScalingStat.MAGIC_RESIST.valueFrom(in));
        assertEquals(10, ScalingStat.BONUS_MAGIC_RESIST.valueFrom(in));
        assertEquals(9, ScalingStat.LEVEL.valueFrom(in));
        assertEquals(10 * 9, new Scaling(10, ScalingStat.LEVEL).contribution(in), EPS);
    }

    @Test
    void inputFromFinalStats() {
        StatBlock bonus = StatBlock.of(StatType.ABILITY_POWER, 130).with(StatType.ATTACK_DAMAGE, 10)
                .with(StatType.HEALTH, 200).with(StatType.ARMOR, 50).with(StatType.MAGIC_RESIST, 20);
        FinalStats stats = ChampionBuildCalculator.compute(AHRI, 1, bonus);
        DamageInput in = DamageInput.of(stats, 3);
        assertEquals(new DamageInput(3, 1, 130, 63, 10, 790, 200, 71, 50, 50, 20), in);
    }

    @Test
    void effectiveHealth() {
        assertEquals(2000, DamageCalculator.effectiveHealth(1000, 100), EPS);
        assertEquals(1000, DamageCalculator.effectiveHealth(1000, 0), EPS);
        assertEquals(750, DamageCalculator.effectiveHealth(1000, -50), EPS);
        assertEquals(1500, DamageCalculator.effectiveHealth(1000, 50), EPS);
        assertEquals(1000 / 1.5, DamageCalculator.effectiveHealth(1000, -100), EPS);
    }

    @Test
    void scalingRequiresAStat() {
        assertThrows(NullPointerException.class, () -> new Scaling(0.5, null));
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
