package com.leaguetool.stats;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RankingBoxTest {

    /** Boots von Aatrox: nur drei erreichen die Mindest-Stichprobe von 3.685 Spielen. */
    private static final StatRanking<Integer> BOOTS = StatRanking.of(List.of(
            line(3047, 230_698, 0.5171), line(3111, 102_527, 0.5328), line(3008, 8_059, 0.5754),
            line(3009, 3_604, 0.5669), line(3158, 2_278, 0.5575), line(3006, 40, 0.50), line(3020, 0, 0)), 3_685);

    @Test
    void fillsFreeSlotsWithMostFrequentBelowMinimum() {
        List<RankingBox.Row<Integer>> rows = RankingBox.of(BOOTS, 6, true).rows();
        assertEquals(6, rows.size());
        assertTrue(rows.subList(0, 3).stream().noneMatch(RankingBox.Row::belowMin));
        assertEquals(List.of(3009, 3158, 3006), rows.subList(3, 6).stream().map(r -> r.line().key()).toList());
        assertTrue(rows.subList(3, 6).stream().allMatch(RankingBox.Row::belowMin));
    }

    @Test
    void withoutFillOnlyEntriesAboveMinimum() {
        assertEquals(3, RankingBox.of(BOOTS, 6, false).rows().size());
    }

    @Test
    void withoutAnEntryAboveTheMinimumTheMostFrequentAreShown() {
        RankingBox<Integer> box = RankingBox.of(StatRanking.of(List.of(line(1, 10, 0.5), line(2, 20, 0.5)), 100), 6, true);
        assertFalse(box.best());
        assertEquals(List.of(2, 1), box.rows().stream().map(r -> r.line().key()).toList());
        assertTrue(box.rows().stream().noneMatch(RankingBox.Row::belowMin));
        assertTrue(box.dimmedWithoutBest().rows().stream().allMatch(RankingBox.Row::belowMin));
        assertEquals(RankingBox.of(BOOTS, 6, true), RankingBox.of(BOOTS, 6, true).dimmedWithoutBest(), "nur ohne beste Zeilen");
    }

    @Test
    void theGivenOrderAppliesWhileMostPlayedStaysAndSnowballRowsAreMarked() {
        List<StatLine<Integer>> reversed = BOOTS.best().reversed();
        RankingBox<Integer> box = RankingBox.of(BOOTS, reversed, 3, false, key -> key == 3047);
        assertEquals(reversed, box.rows().stream().map(RankingBox.Row::line).toList());
        assertEquals(3047, box.mostPlayed().orElseThrow().line().key());
        assertTrue(box.mostPlayed().orElseThrow().snowball());
        assertEquals(1, box.rows().stream().filter(RankingBox.Row::snowball).count());
    }

    @Test
    void outliersRankBehindTheOthersWithoutChangingTheirOrder() {
        List<StatLine<Integer>> lines = List.of(line(1, 10_000, 0.52), line(2, 300, 0.56), line(3041, 500, 0.81));
        StatRanking<Integer> ranking = StatRanking.of(lines, 100, key -> key == 3041);
        assertEquals(3041, ranking.best().get(2).key());
        assertEquals(StatRanking.of(lines.subList(0, 2), 100).best(), ranking.best().subList(0, 2));
        assertEquals(1, ranking.top().orElseThrow().key());
    }

    private static StatLine<Integer> line(int id, int games, double winRate) {
        return new StatLine<>(id, games, (int) Math.round(games * winRate), games / 368_644.0);
    }
}
