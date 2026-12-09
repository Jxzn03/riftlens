package com.leaguetool.stats;

/**
 * Wilson-Konfidenzintervall für eine Siegquote. Bei kleinen Stichproben ist die untere Grenze ein
 * vorsichtigeres Ranking-Kriterium als die rohe Winrate (2/2 Siege landen nicht vor 550/1000).
 */
public final class WilsonScore {

    /** z-Wert für ein 95-%-Intervall. */
    private static final double Z = 1.96;

    private WilsonScore() {
    }

    /** Untere Grenze des 95-%-Intervalls; 0 bei {@code games = 0}. */
    public static double lowerBound(int wins, int games) {
        return bound(wins, games, -1);
    }

    /** Obere Grenze des 95-%-Intervalls; 0 bei {@code games = 0}. */
    public static double upperBound(int wins, int games) {
        return bound(wins, games, +1);
    }
    private static double bound(int wins, int games, int sign) {
        if (wins < 0 || games < 0 || wins > games) {
            throw new IllegalArgumentException("Ungültige Werte: " + wins + " Siege bei " + games + " Spielen");
        }
        if (games == 0) {
            return 0;
        }
        double n = games;
        double p = wins / n;
        double z2 = Z * Z;
        double center = p + z2 / (2 * n);
        double margin = Z * Math.sqrt(p * (1 - p) / n + z2 / (4 * n * n));
        double value = (center + sign * margin) / (1 + z2 / n);
        return Math.min(1, Math.max(0, value));
    }
}
