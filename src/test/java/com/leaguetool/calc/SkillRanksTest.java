package com.leaguetool.calc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class SkillRanksTest {

    @Test
    void levelFiveHasNoUltimateAndFivePoints() {
        assertArrayEquals(new int[] {3, 2, 0, 0}, SkillRanks.limit("Ahri", 5, new int[] {5, 5, 5, 3}));
    }

    @Test
    void ultimateRanksFollowTheLevel() {
        assertArrayEquals(new int[] {5, 4, 0, 2}, SkillRanks.limit("Ahri", 11, new int[] {5, 4, 3, 3}));
    }

    @Test
    void specialChampions() {
        assertArrayEquals(new int[] {1, 0, 0, 1}, SkillRanks.limit("Karma", 1, new int[] {5, 5, 5, 4}));
        assertArrayEquals(new int[] {3, 2, 0, 1}, SkillRanks.limit("Jayce", 5, new int[] {6, 6, 6, 3}));
        assertArrayEquals(new int[] {2, 0, 0, 3}, SkillRanks.limit("Udyr", 5, new int[] {6, 6, 6, 6}));
    }
}
