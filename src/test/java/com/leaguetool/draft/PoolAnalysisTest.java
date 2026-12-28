package com.leaguetool.draft;

import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.IntToDoubleFunction;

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

    private static Map<Integer, Double> deltas(int count, IntToDoubleFunction delta) {
        Map<Integer, Double> map = new HashMap<>();
        for (int c = 100; c < 100 + count; c++) {
            map.put(c, delta.applyAsDouble(c));
        }
        return map;
    }

    private static LolalyticsFullTierList tierList(Map<Integer, LolalyticsFullTierList.Row> rows) {
        Map<Integer, String> slugs = new HashMap<>();
        rows.keySet().forEach(champion -> slugs.put(champion, "c" + champion));
        return new LolalyticsFullTierList("16.22", 1000, 0.5, rows, slugs);
    }

    private static LolalyticsFullTierList.Row row(String lane, double laneShare, double pickRate, double banRate, int games) {
        return new LolalyticsFullTierList.Row(1, "S", lane, laneShare, 0.5, pickRate, banRate, 0, games);
    }

    @Test
    void opponentsAreCommonOnTheLaneAndWeightedWithoutBans() {
        List<PoolAnalysis.Opponent> found = PoolAnalysis.opponents(tierList(Map.of(
                1, row("top", 0.10, 0.0075, 0.5, 100),
                2, row("top", 0.0999, 0.05, 0, 100),
                3, row("top", 0.5, 0.0074, 0, 100),
                4, row("middle", 0.5, 0.05, 0, 100),
                5, row("top", 0.5, 0.01, 0.99, 100))), "top");

        Map<Integer, Double> presence = new HashMap<>();
        found.forEach(o -> presence.put(o.champion(), o.presence()));
        assertEquals(Set.of(1, 5), presence.keySet());
        assertEquals(0.015, presence.get(1), 1e-12);
        assertEquals(0.01 / 0.05, presence.get(5), 1e-12, "Banrate zählt höchstens bis 95 %");
    }

    @Test
    void eligibilityNeedsGamesAndWithoutFixedRoleAlsoTheLaneShare() {
        LolalyticsFullTierList list = tierList(Map.of(
                1, row("top", 0.10, 0.01, 0, 50),
                2, row("top", 0.0999, 0.01, 0, 50),
                3, row("top", 0.5, 0.01, 0, 49),
                4, row("middle", 0.5, 0.01, 0, 500)));

        assertEquals(PoolAnalysis.Eligibility.PLAYED, PoolAnalysis.eligibility(list, 1, "top", false));
        assertEquals(PoolAnalysis.Eligibility.SKIPPED, PoolAnalysis.eligibility(list, 2, "top", false));
        assertEquals(PoolAnalysis.Eligibility.PLAYED, PoolAnalysis.eligibility(list, 2, "top", true));
        for (int champion : new int[] {3, 4, 9}) {
            assertEquals(PoolAnalysis.Eligibility.SKIPPED, PoolAnalysis.eligibility(list, champion, "top", false));
            assertEquals(PoolAnalysis.Eligibility.TOO_FEW_GAMES, PoolAnalysis.eligibility(list, champion, "top", true));
        }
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

    /** Gleichzeitig gerechnete Zufalls-Pools ergeben dasselbe wie eine Folge nacheinander, egal in welcher Größe gefragt wird. */
    @Test
    void randomPoolsMatchTheSequentialModel() {
        int[][] sizes = {{2, 1, 2}, {5, 5, 4, 5, 3, 5, 5}, {1}, {8, 7, 8, 8}, {2, 1, 2}};
        for (int[] size : sizes) {
            double[] rates = new double[size.length];
            double weight = 0;
            for (int i = 0; i < size.length; i++) {
                rates[i] = 0.03 + 0.007 * i;
                weight += rates[i];
            }
            for (int topX = 1; topX <= 3; topX++) {
                double score = 0.01 * topX / size.length;
                assertEquals(sequential(rates, size, topX, 0.02, weight, score),
                        PoolAnalysis.worse(rates, size, topX, 0.02, weight, score));
            }
        }
    }

    private static int sequential(double[] rates, int[] sizes, int topX, double spread, double weight, double score) {
        Random random = new Random(42);
        int worse = 0;
        for (int pool = 0; pool < PoolAnalysis.RANDOM_POOLS; pool++) {
            double total = 0;
            for (int row = 0; row < sizes.length; row++) {
                double[] draws = new double[sizes[row]];
                for (int k = 0; k < draws.length; k++) {
                    draws[k] = random.nextGaussian() * spread;
                }
                Arrays.sort(draws);
                double best = 0;
                int count = Math.min(topX, draws.length);
                for (int k = 0; k < count; k++) {
                    best += draws[draws.length - 1 - k];
                }
                total += rates[row] * best / count;
            }
            if (total / weight < score) {
                worse++;
            }
        }
        return worse;
    }
}
