package com.leaguetool.calc;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ScalingStatTest {

    @Test
    void scalingStatParsesPrefixAndParentheses() {
        assertEquals(Optional.of(ScalingStat.BONUS_AD), ScalingStat.parse("(bonus AD)"));
        assertEquals(Optional.of(ScalingStat.AP), ScalingStat.parse("of AP"));
    }

    @Test
    void manaRatiosAreRecognized() {
        assertEquals(Optional.of(ScalingStat.BONUS_MANA), ScalingStat.parse("bonus mana"));
        assertEquals(Optional.of(ScalingStat.MAX_MANA), ScalingStat.parse("maximum mana"));
    }

    @Test
    void theOwnNameDoesNotHideTheStat() {
        assertEquals(Optional.of(ScalingStat.AP), ScalingStat.parse("sona's AP", "Sona"));
        assertEquals(Optional.empty(), ScalingStat.parse("target's maximum health", "Sona"));
    }
}
