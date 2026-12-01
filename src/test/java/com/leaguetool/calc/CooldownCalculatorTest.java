package com.leaguetool.calc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CooldownCalculatorTest {

    private static final double EPS = 1e-9;

    @Test
    void cooldownReductionFollowsHasteFormula() {
        assertEquals(0, CooldownCalculator.cooldownReduction(0), EPS);
        assertEquals(0.5, CooldownCalculator.cooldownReduction(100), EPS);
        assertEquals(2.0 / 3, CooldownCalculator.cooldownReduction(200), EPS);
    }

    @Test
    void negativeHasteIsTreatedAsZero() {
        assertEquals(0, CooldownCalculator.cooldownReduction(-20), EPS);
    }

    @Test
    void hasteIsCappedAt500() {
        assertEquals(500.0 / 600, CooldownCalculator.cooldownReduction(500), EPS, "Wiki: 83,33 %");
        assertEquals(500.0 / 600, CooldownCalculator.cooldownReduction(800), EPS);
        assertEquals(500, CooldownCalculator.capped(1000), EPS);
    }
}
