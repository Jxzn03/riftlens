package com.leaguetool.draft;

/**
 * Übung auf einem Champion als Rating-Wert: Mastery Points → Abstand zur durchschnittlichen Winrate.
 *
 * <p>Grundlage sind die von KayLoL veröffentlichten Winrates je Mastery-Stufe in Emerald (kaylol.gg/en/champion-pool,
 * Stand 13.12.2026, Punkte vor dem Spiel gemessen). Sie vergleichen verschiedene Spieler: Wer auf einem Champion
 * verliert, hört oft auf, das überzeichnet den Effekt. Deshalb zählt nur {@link #WEIGHT} davon (vorsichtige Wahl, kein
 * Messwert).
 */
public final class MasteryCurve {

    /** Ungefähre Mitte der Stufen <5k, 5–20k, 20–50k, 50–150k, 150–300k und >300k Punkte. */
    private static final double[] POINTS = {2_000, 10_000, 32_000, 87_000, 212_000, 500_000};
    /** Winrate der Stufe minus 50 %, in Prozentpunkten. */
    private static final double[] MEASURED = {-2.68, -1.73, -1.04, -0.15, 0.72, 1.86};
    static final double WEIGHT = 0.5;
    /** Obergrenze des Bonus in Prozentpunkten, erreicht bei gut 400.000 Punkten. */
    static final double MAX_BONUS = 0.8;

    private MasteryCurve() {
    }

    /** Änderung der Winrate in Prozentpunkten; zwischen den Stufen linear im Logarithmus der Punkte. */
    static double percentagePoints(long points) {
        return Math.min(MAX_BONUS, WEIGHT * measured(points));
    }

    /** Rating-Punkte auf der Skala des {@link DraftAnalyzer}, die zur Siegchance des Teams addiert werden. */
    public static double rating(long points) {
        return DraftAnalyzer.rating(0.5 + percentagePoints(points) / 100);
    }

    private static double measured(long points) {
        if (points <= POINTS[0]) {
            return MEASURED[0];
        }
        for (int i = 1; i < POINTS.length; i++) {
            if (points <= POINTS[i]) {
                double share = Math.log(points / POINTS[i - 1]) / Math.log(POINTS[i] / POINTS[i - 1]);
                return MEASURED[i - 1] + share * (MEASURED[i] - MEASURED[i - 1]);
            }
        }
        return MEASURED[MEASURED.length - 1];
    }
}
