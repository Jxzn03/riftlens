package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import com.leaguetool.model.Role;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LolalyticsBlindPickTest {

    private static LolalyticsPairs lane(String lane, Map<Integer, LolalyticsPairs.Stat> rows) {
        return new LolalyticsPairs(Map.of(lane, rows));
    }

    /** Zehn Matchups mit gleich vielen Spielen und den Deltas ±{@code delta} im Wechsel. */
    private static Map<Integer, LolalyticsPairs.Stat> alternating(double delta, int games) {
        Map<Integer, LolalyticsPairs.Stat> rows = new HashMap<>();
        for (int i = 1; i <= 10; i++) {
            double d = i % 2 == 0 ? delta : -delta;
            rows.put(i, new LolalyticsPairs.Stat(0.5 + d, games, d, d));
        }
        return rows;
    }

    @Test
    void noiseOfSmallSamplesIsRemovedFromTheSpread() {
        // Deltas ±3 Punkte bei 1 Mio. Spielen: Rauschen vernachlässigbar, Streuung 3 Punkte.
        LolalyticsBlindPick large = LolalyticsBlindPick.of(lane("top", alternating(0.03, 1_000_000)), "top", 100, 0.5);
        assertEquals(0.03, large.spread(), 1e-4);
        // Gleiche Deltas bei 400 Spielen: Das Binomialrauschen (≈ 2,5 Punkte) erklärt fast alles.
        LolalyticsBlindPick small = LolalyticsBlindPick.of(lane("top", alternating(0.03, 400)), "top", 100, 0.5);
        assertTrue(small.spread() < 0.018, "rauschbereinigt deutlich kleiner: " + small.spread());
    }

    @Test
    void theStrongestCountersAreDampedAndAveraged() {
        Map<Integer, LolalyticsPairs.Stat> rows = alternating(0.0, 1400);
        rows.put(1, new LolalyticsPairs.Stat(0.44, 1400, -0.06, -0.06));
        rows.put(2, new LolalyticsPairs.Stat(0.46, 1400, -0.04, -0.04));
        rows.put(3, new LolalyticsPairs.Stat(0.48, 1400, -0.02, -0.02));
        LolalyticsBlindPick blind = LolalyticsBlindPick.of(lane("top", rows), "top", 100, 0.52);

        assertEquals(List.of(1, 2, 3), blind.counters().stream().map(LolalyticsBlindPick.Counter::champion).toList());
        // Top dämpft mit 1400 Spielen: bei 1400 Spielen zählt die Hälfte.
        assertEquals(-0.02, blind.counterEffect(), 1e-12);
        assertEquals(0.50, blind.counterWinRate(), 1e-12, "Winrate des Champions plus Effekt der Konter");
    }

    @Test
    void levelsFollowTheLane() {
        assertEquals(LolalyticsBlindPick.Level.STABLE, LolalyticsBlindPick.level("top", 0.015));
        assertEquals(LolalyticsBlindPick.Level.POLARIZED, LolalyticsBlindPick.level("jungle", 0.016),
                "Jungle-Matchups streuen weniger, dieselbe Streuung ist dort auffällig");
        assertEquals(LolalyticsBlindPick.Level.MEDIUM, LolalyticsBlindPick.level("top", 0.02));
    }

    @Test
    void tooFewMatchupsGiveNoValue() {
        Map<Integer, LolalyticsPairs.Stat> rows = new HashMap<>();
        for (int i = 1; i < LolalyticsBlindPick.MIN_MATCHUPS; i++) {
            rows.put(i, new LolalyticsPairs.Stat(0.5, 5000, 0.0, 0.0));
        }
        rows.put(99, new LolalyticsPairs.Stat(0.5, 5000, 0.0, null));
        assertNull(LolalyticsBlindPick.of(lane("middle", rows), "middle", 100, 0.5), "ohne Delta 2 zählt ein Matchup nicht");
    }

    @Test
    void everyRoleHasItsOwnTuning() {
        for (Role role : Role.values()) {
            assertNotEquals(LaneTuning.of(""), LaneTuning.of(LolalyticsClient.lane(role)), role.name());
        }
    }

    @Test
    void countersDampByLane() {
        assertEquals(1400, LolalyticsCounters.gamesDamping("top"));
        assertEquals(2800, LolalyticsCounters.gamesDamping("jungle"));
        assertEquals(1400, LolalyticsCounters.gamesDamping("unbekannt"));
        LolalyticsCounters.Line jungle = LolalyticsCounters.of(lane("jungle", Map.of(
                1, new LolalyticsPairs.Stat(0.5, 2800, null, 0.04))), "jungle", 100, 0.5).delta().get(0);
        assertEquals(-0.02, jungle.rating(), 1e-12, "bei 2800 Spielen zählt im Jungle die Hälfte");
    }
}
