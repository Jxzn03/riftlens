package com.leaguetool.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TextTest {

    @Test
    void convertsDataDragonMarkupToPlainText() {
        String html = "<mainText><stats><attention>130</attention> Ability Power</stats><br><br>"
                + "<passive>Magical Opus</passive><br>Increases your total <scaleAP>Ability Power by 30%</scaleAP>.</mainText>";
        assertEquals("130 Ability Power\n\nMagical Opus\nIncreases your total Ability Power by 30%.",
                Text.htmlToPlain(html));
        assertEquals("a & b", Text.htmlToPlain("a &amp; b"));
        assertEquals("", Text.htmlToPlain(null));
    }

    @Test
    void formatsNumbers() {
        assertEquals("7", Text.num(7.0));
        assertEquals("0.668", Text.num(0.668));
        assertEquals("2.5", Text.num(2.50));
        assertEquals("52.3 %", Text.percent(0.5234));
        assertEquals("7", Text.perRank(List.of(7.0, 7.0, 7.0)));
        assertEquals("12 / 11 / 10", Text.perRank(List.of(12.0, 11.0, 10.0)));
    }

    @Test
    void tinyNegativeValuesNeverShowMinusZero() {
        assertEquals("0", Text.num(-0.0004));
        assertEquals("0", Text.num(-0.0));
        assertEquals("-0.001", Text.num(-0.0006));
        assertEquals("-2.5", Text.num(-2.5));
    }
}
