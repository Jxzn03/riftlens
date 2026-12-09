package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsPairs;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pairings aus Sicht des Champions: Duo-WR = Erwartung (WR − Delta 2) plus gedämpfte Synergie. */
class LolalyticsPairingsTest {

    private static LolalyticsPairs.Stat stat(double winRate, int games, Double delta2) {
        return new LolalyticsPairs.Stat(winRate, games, delta2 == null ? null : 0.0, delta2);
    }

    private static List<Integer> champions(List<LolalyticsPairings.Line> lines) {
        return lines.stream().map(LolalyticsPairings.Line::champion).toList();
    }

    @Test
    void theClosestPartnerLaneIsShownFirst() {
        assertEquals("support", LolalyticsPairings.partnerLane("bottom"));
        assertEquals("bottom", LolalyticsPairings.partnerLane("support"));
        assertEquals("middle", LolalyticsPairings.partnerLane("jungle"));
        assertEquals("jungle", LolalyticsPairings.partnerLane("top"));
        assertEquals("jungle", LolalyticsPairings.partnerLane("middle"));
    }

    @Test
    void dampingIsSmallOnlyBetweenBotlaneAndSupport() {
        assertEquals(LolalyticsPairings.DUO_DAMPING, LolalyticsPairings.gamesDamping("bottom", "support"));
        assertEquals(LolalyticsPairings.DUO_DAMPING, LolalyticsPairings.gamesDamping("support", "bottom"));
        assertEquals(LolalyticsPairings.OTHER_DAMPING, LolalyticsPairings.gamesDamping("support", "jungle"));
        assertEquals(LolalyticsPairings.OTHER_DAMPING, LolalyticsPairings.gamesDamping("middle", "jungle"));
    }

    @Test
    void bestPairingsFollowTheDuoWinRateWhileTheTableFollowsTheSynergy() {
        // Support mit Botlane, Dämpfung 4000. Erwartung = WR − Delta 2.
        // 1: 56 % roh, Erwartung 50 %, Synergie +6 bei 1000 Spielen → 6 × 1000/5000 = +1,2 → Duo-WR 51,2 %.
        // 2: 54 % roh, Erwartung 53 %, Synergie +1 bei 20 000 Spielen → +0,83 → Duo-WR 53,83 %.
        // 3: 49 % roh, Erwartung 50 %, Synergie −1 → schlechteste.
        Map<Integer, LolalyticsPairs.Stat> rows = Map.of(
                1, stat(0.56, 1000, 0.06), 2, stat(0.54, 20_000, 0.01), 3, stat(0.49, 20_000, -0.01));
        LolalyticsPairings p = LolalyticsPairings.of(new LolalyticsPairs(Map.of("bottom", rows)), "support", "bottom", 100);

        assertEquals(List.of(2, 1), champions(p.best()));
        assertEquals(List.of(3), champions(p.worst()), "bei wenigen Mitspielern steht niemand in beiden Listen");
        assertEquals(List.of(1, 2, 3), champions(p.all()), "Tabelle: stärkste Synergie zuerst");
        LolalyticsPairings.Line first = p.all().get(0);
        assertEquals(0.012, first.synergy(), 1e-9);
        assertEquals(0.512, first.duo(), 1e-9);
        assertEquals(0.53 + 0.01 * 20_000 / 24_000.0, p.best().get(0).duo(), 1e-9);
    }

    @Test
    void listsHoldAtMostSevenAndSkipRarePairings() {
        Map<Integer, LolalyticsPairs.Stat> rows = new HashMap<>();
        IntStream.rangeClosed(1, 20).forEach(i -> rows.put(i, stat(0.45 + i / 100.0, 5000, 0.0)));
        rows.put(99, stat(0.9, 50, 0.3));
        LolalyticsPairings p = LolalyticsPairings.of(new LolalyticsPairs(Map.of("jungle", rows)), "top", "jungle", 100);

        assertEquals(7, p.best().size());
        assertEquals(7, p.worst().size());
        assertEquals(20, p.all().size(), "unter den Mindestspielen fällt die Paarung weg");
        assertEquals(20, p.best().get(0).champion());
        assertEquals(1, p.worst().get(0).champion());
        assertTrue(p.all().stream().noneMatch(l -> l.champion() == 99));
    }

    @Test
    void withoutDeltasTheListsUseTheRawWinRate() {
        Map<Integer, LolalyticsPairs.Stat> rows = Map.of(1, stat(0.48, 1000, null), 2, stat(0.53, 1000, null));
        LolalyticsPairings p = LolalyticsPairings.of(new LolalyticsPairs(Map.of("middle", rows)), "jungle", "middle", 100);

        assertEquals(List.of(2), champions(p.best()));
        assertEquals(List.of(1), champions(p.worst()));
        assertNull(p.all().get(0).duo());
        assertNull(p.all().get(0).synergy());
        assertTrue(p.synergyBest().isEmpty() && p.synergyWorst().isEmpty(), "ohne Delta 2 keine Synergie-Listen");
    }

    @Test
    void synergyListsIgnoreTheStrengthOfTheTeammate() {
        // 1: schwacher Mitspieler (Erwartung 49 %) mit starker Synergie +3; 2: starker Mitspieler (Erwartung 55 %) ohne Synergie.
        Map<Integer, LolalyticsPairs.Stat> rows = new HashMap<>();
        rows.put(1, stat(0.52, 15_000, 0.03));
        rows.put(2, stat(0.55, 15_000, 0.0));
        rows.put(3, stat(0.50, 15_000, -0.02));
        IntStream.rangeClosed(10, 25).forEach(i -> rows.put(i, stat(0.5, 15_000, 0.001 * (i - 18))));
        LolalyticsPairings p = LolalyticsPairings.of(new LolalyticsPairs(Map.of("jungle", rows)), "middle", "jungle", 100);

        assertEquals(2, p.best().get(0).champion(), "Duo-WR: der starke Mitspieler gewinnt am häufigsten");
        assertEquals(1, p.synergyBest().get(0).champion(), "Synergie: der schwache passt am besten");
        assertEquals(3, p.synergyWorst().get(0).champion());
        assertEquals(7, p.synergyBest().size());
        assertEquals(7, p.synergyWorst().size());
        assertTrue(p.synergyBest().stream().noneMatch(p.synergyWorst()::contains));
    }
}
