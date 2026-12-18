package com.leaguetool.stats.lolalytics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LolalyticsMinGamesTest {

    @Test
    void smallChampionsKeepTheAbsoluteFloor() {
        assertEquals(100, LolalyticsMinGames.rankings(0));
        assertEquals(100, LolalyticsMinGames.rankings(9_000));
        assertEquals(100, LolalyticsMinGames.matchups(19_000));
    }

    @Test
    void largeChampionsUseTheirShareRoundedUp() {
        assertEquals(10_000, LolalyticsMinGames.rankings(1_000_000));
        assertEquals(101, LolalyticsMinGames.rankings(10_050));
        assertEquals(5_000, LolalyticsMinGames.matchups(1_000_000));
        assertEquals(101, LolalyticsMinGames.matchups(20_100));
        assertEquals(20_000, LolalyticsMinGames.combos(1_000_000));
        assertEquals(100, LolalyticsMinGames.combos(3_000));
    }
}
