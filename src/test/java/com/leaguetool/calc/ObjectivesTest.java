package com.leaguetool.calc;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ObjectivesTest {

    @Test
    void onlyOneElementRepeatsAndGivesTheSoul() {
        Objectives o = Objectives.of(List.of(2, 2, 2), 0, 0);
        assertEquals(List.of(2, 1, 1, 0, 0, 0), o.drakes());
        assertEquals(Objectives.Drake.INFERNAL, o.soul());
    }

    @Test
    void noSoulBelowFourAndNoFourthElement() {
        Objectives o = Objectives.of(List.of(1, 1, 1, 1), 0, 0);
        assertEquals(List.of(1, 1, 1, 0, 0, 0), o.drakes());
        assertNull(o.soul());
    }
}
