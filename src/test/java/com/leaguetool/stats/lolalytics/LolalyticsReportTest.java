package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class LolalyticsReportTest {

    /** Champion mit 100 000 Spielen: Counters ab 500 Spielen je Matchup, Blind-Pick erst ab 1000. */
    private static LolalyticsReport report(int gamesPerMatchup) {
        Map<Integer, LolalyticsPairs.Stat> rows = new HashMap<>();
        IntStream.rangeClosed(1, 10).forEach(i -> rows.put(i,
                new LolalyticsPairs.Stat(0.48 + i / 500.0, gamesPerMatchup, 0.01 * (i - 5), 0.01 * (i - 5))));
        LolalyticsBuild build = new LolalyticsBuild(100_000, 0.5, 0.1, 0.05, List.of(), List.of(), List.of(),
                new LolalyticsBuild.Runes(Map.of(), Map.of(), Map.of(), List.of()),
                new LolalyticsBuild.Skills(List.of(), List.of(), List.of()), List.of(),
                new LolalyticsPairs(Map.of("top", rows)), new LolalyticsBuild.Damage(0, 0, 0), List.of(), List.of());
        return LolalyticsReport.of(build, new GameData("16.22.1", false, List.of(), List.of(), List.of(), List.of()), "top");
    }

    @Test
    void blindPickNeedsMoreGamesPerMatchupThanTheCounters() {
        LolalyticsReport few = report(700);
        assertEquals(10, few.counters().delta().size());
        assertNull(few.blind(), "unter der Grenze der Ranglisten");
        assertNotNull(report(1000).blind());
    }
}
