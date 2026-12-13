package com.leaguetool.draft;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MasteryCurveTest {

    @Test
    void halfOfTheMeasuredEffectCounts() {
        assertEquals(-1.34, MasteryCurve.percentagePoints(0), 1e-9);
        assertEquals(-0.8, MasteryCurve.percentagePoints(12_000), 0.05);
        assertEquals(-0.3, MasteryCurve.percentagePoints(50_000), 0.05);
        assertEquals(0, MasteryCurve.percentagePoints(100_000), 0.05);
        assertEquals(0.3, MasteryCurve.percentagePoints(200_000), 0.05);
        assertEquals(0.8, MasteryCurve.percentagePoints(400_000), 0.05);
    }

    @Test
    void morePointsNeverCountLessAndTheBonusIsCapped() {
        double previous = Double.NEGATIVE_INFINITY;
        for (long points = 0; points <= 1_000_000; points += 500) {
            double value = MasteryCurve.percentagePoints(points);
            assertTrue(value >= previous, "bei " + points);
            previous = value;
        }
        assertEquals(MasteryCurve.MAX_BONUS, previous, 1e-9);
    }

    @Test
    void ratingMatchesTheWinRateChange() {
        assertEquals(0.5 - 0.0134, DraftAnalyzer.winRate(MasteryCurve.rating(0)), 1e-9);
    }
}
