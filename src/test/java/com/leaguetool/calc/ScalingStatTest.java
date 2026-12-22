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
}
