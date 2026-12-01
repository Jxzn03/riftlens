package com.leaguetool.draft;

import com.leaguetool.data.lolalytics.LolalyticsPairs;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PoolAnalysisTest {

    /** Viele Spiele: Die Dämpfung (Top 1400) ändert die Effekte kaum. */
    private static final int GAMES = 1_400_000;

    private static List<PoolAnalysis.Opponent> opponents(int count) {
        List<PoolAnalysis.Opponent> list = new ArrayList<>();
        for (int c = 100; c < 100 + count; c++) {
            list.add(new PoolAnalysis.Opponent(c, 0.05, 0.05));
        }
        return list;
    }

    /** Ein Pool-Champion mit Delta 2 je Gegner (Prozentpunkte/100). */
    private static PoolAnalysis.Member member(int champion, Map<Integer, Double> deltas) {
        Map<Integer, LolalyticsPairs.Stat> rows = new HashMap<>();
        deltas.forEach((opponent, d) -> rows.put(opponent, new LolalyticsPairs.Stat(0.5 + d, GAMES, d, d)));
        return new PoolAnalysis.Member(champion, 0.5, GAMES * 10, 100, new LolalyticsPairs(Map.of("top", rows)));
    }

    private static Map<Integer, Double> deltas(int count, java.util.function.IntToDoubleFunction delta) {
        Map<Integer, Double> map = new HashMap<>();
        for (int c = 100; c < 100 + count; c++) {
            map.put(c, delta.applyAsDouble(c));
        }
        return map;
    }

    @Test
    void poolMemberWithoutDataDoesNotLowerThePercentile() {
        PoolAnalysis.Member one = member(1, deltas(10, c -> c % 2 == 0 ? 0.02 : -0.02));
        PoolAnalysis.Member two = member(2, deltas(10, c -> c % 2 == 0 ? -0.01 : 0.01));
        PoolAnalysis.Member empty = member(3, Map.of());
        double without = PoolAnalysis.analyze("top", opponents(10), List.of(one, two), 1).percentile();
        double with = PoolAnalysis.analyze("top", opponents(10), List.of(one, two, empty), 1).percentile();
        assertEquals(without, with, 1e-12);
    }

    @Test
    void complementaryChampionsCoverEachOther() {
        // 1 schlägt die geraden Gegner, verliert gegen die ungeraden; 2 genau umgekehrt.
        PoolAnalysis.Member one = member(1, deltas(10, c -> c % 2 == 0 ? 0.02 : -0.02));
        PoolAnalysis.Member two = member(2, deltas(10, c -> c % 2 == 0 ? -0.02 : 0.02));

        PoolAnalysis.Result single = PoolAnalysis.analyze("top", opponents(10), List.of(one), 1);
        PoolAnalysis.Result both = PoolAnalysis.analyze("top", opponents(10), List.of(one, two), 1);

        assertEquals(0.5, single.coverage(), 1e-9);
        assertEquals(1.0, both.coverage(), 1e-9);
        assertEquals(0.02, both.score(), 1e-4);
        assertEquals(both.score() - 0.0, both.members().get(0).contribution(), 0.02 + 1e-4, "ohne 1 bliebe nur 2");
        assertEquals(5, both.members().get(0).bestAgainst());
        assertTrue(both.similar().isEmpty(), "gegenläufige Profile sind nicht ähnlich");
        assertTrue(both.percentile() > 0.5, "ergänzende Champions schlagen zufällige Pools");
        assertTrue(both.gaps().isEmpty());
    }

    @Test
    void topXAveragesTheBestAnswers() {
        PoolAnalysis.Member one = member(1, deltas(10, c -> 0.03));
        PoolAnalysis.Member two = member(2, deltas(10, c -> -0.01));
        PoolAnalysis.Result r = PoolAnalysis.analyze("top", opponents(10), List.of(one, two), 2);
        assertEquals(0.01, r.score(), 1e-4, "Mittel aus +3 und −1");
    }

    @Test
    void gapsAndBansNameTheWeakSpots() {
        // Gegner 100 ist häufig und schlägt den ganzen Pool, 101 selten und noch schlimmer.
        List<PoolAnalysis.Opponent> opponents = new ArrayList<>(opponents(10));
        opponents.set(0, new PoolAnalysis.Opponent(100, 0.20, 0.20));
        opponents.set(1, new PoolAnalysis.Opponent(101, 0.008, 0.008));
        PoolAnalysis.Member one = member(1, deltas(10, c -> c == 100 ? -0.03 : c == 101 ? -0.05 : 0.01));

        PoolAnalysis.Result r = PoolAnalysis.analyze("top", opponents, List.of(one), 1);

        assertEquals(100, r.bans().get(0).champion(), "häufig und schlecht für den Pool vor selten und schlechter");
        assertEquals(List.of(100, 101), r.gaps().stream().map(PoolAnalysis.OpponentResult::champion).toList());
        assertFalse(r.opponents().get(0).covered());
    }

    @Test
    void similarProfilesAreFlaggedAndPoolMembersAreNoOpponents() {
        PoolAnalysis.Member one = member(1, deltas(12, c -> (c % 5 - 2) / 100.0));
        PoolAnalysis.Member two = member(2, deltas(12, c -> (c % 5 - 2) / 100.0 + 0.001));
        List<PoolAnalysis.Opponent> opponents = new ArrayList<>(opponents(12));
        opponents.add(new PoolAnalysis.Opponent(2, 0.3, 0.3));

        PoolAnalysis.Result r = PoolAnalysis.analyze("top", opponents, List.of(one, two), 1);

        assertEquals(1, r.similar().size());
        assertEquals(12, r.opponents().size(), "der eigene Champion 2 ist kein Gegner");
    }

    @Test
    void opponentsWithoutDataStayOpen() {
        PoolAnalysis.Member one = member(1, deltas(3, c -> 0.01));
        PoolAnalysis.Result r = PoolAnalysis.analyze("top", opponents(10), List.of(one), 1);
        assertNull(r.opponents().get(9).best());
        assertEquals(1.0, r.coverage(), 1e-9, "Abdeckung zählt nur Gegner mit Daten");
        assertNull(r.percentile(), "zu wenige Werte für das Modell");
    }
}
