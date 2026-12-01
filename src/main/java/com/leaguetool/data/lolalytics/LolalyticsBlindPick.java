package com.leaguetool.data.lolalytics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Wie sicher sich ein Champion blind picken lässt, aus seinen Lane-Matchups (Delta 2, eigene Sicht). Idee nach
 * Machine LoLing („Blindability“): Streuen die Matchups kaum, kostet ein Konter wenig.
 *
 * <p>Die beobachtete Streuung enthält das Zufallsrauschen kleiner Stichproben. Es wird wie bei der Momentenmethode
 * abgezogen: wahre Varianz = gewichtete Varianz der Deltas − gewichtetes Rauschen {@code p(1−p)/n}. Gewichtet wird
 * nach Spielen, also danach, wie oft man dem Gegner begegnet. Weil reine Streuung die Stärke übersieht, steht daneben
 * die geschätzte Winrate gegen die drei stärksten Konter (Winrate des Champions plus gedämpfte Deltas).
 *
 * @param matchups       ausgewertete Matchups (mit Delta 2 und genug Spielen)
 * @param spread         rauschbereinigte Streuung der Matchup-Effekte (Prozentpunkte/100)
 * @param counters       die {@link #TOP_COUNTERS} stärksten Konter, stärkster zuerst
 * @param counterEffect  mittlerer gedämpfter Effekt dieser Konter aus Sicht des Champions (negativ = Nachteil)
 * @param counterWinRate geschätzte Winrate gegen diese Konter (Winrate des Champions plus {@code counterEffect})
 * @param level          Einstufung gegenüber anderen Champions derselben Lane
 */
public record LolalyticsBlindPick(int matchups, double spread, List<Counter> counters, double counterEffect,
                                  double counterWinRate, Level level) {

    public LolalyticsBlindPick {
        counters = List.copyOf(counters);
    }

    /** Wie viele der stärksten Konter zählen (Top-X im Pool Designer von Machine LoLing). */
    public static final int TOP_COUNTERS = 3;
    /** Darunter ist die Streuung zu unsicher geschätzt. */
    static final int MIN_MATCHUPS = 8;

    public enum Level { STABLE, MEDIUM, POLARIZED }

    /** @param effect gedämpfter Matchup-Effekt aus Sicht des Champions (negativ = der Gegner kontert) */
    public record Counter(int champion, int games, double effect) {
    }

    /**
     * Grenzen der Einstufung je Lane (Prozentpunkte/100): unteres und oberes Drittel der rauschbereinigten Streuung,
     * gemessen an 171 Champion-Seiten (Emerald+, 30 Tage, Nov. 2026). Top-Matchups streuen am stärksten.
     */
    private static final Map<String, double[]> LEVEL_LIMITS = Map.of(
            "top", new double[] {0.018, 0.023},
            "middle", new double[] {0.015, 0.021},
            "jungle", new double[] {0.012, 0.015},
            "bottom", new double[] {0.0105, 0.0135},
            "support", new double[] {0.0125, 0.015});
    private static final double[] DEFAULT_LIMITS = {0.014, 0.018};

    /**
     * @param matchups        Matchups des Champions, wie {@link LolalyticsBuild#matchups()}
     * @param lane            Lane der Gegner
     * @param minGames        Mindestspiele je Matchup
     * @param championWinRate Winrate des Champions (0..1)
     * @return {@code null} bei weniger als {@link #MIN_MATCHUPS} Matchups mit Delta 2
     */
    public static LolalyticsBlindPick of(LolalyticsPairs matchups, String lane, int minGames, double championWinRate) {
        List<Map.Entry<Integer, LolalyticsPairs.Stat>> rows = new ArrayList<>();
        matchups.byLane().getOrDefault(lane, Map.of()).entrySet().stream()
                .filter(e -> e.getValue().delta2() != null && e.getValue().games() >= minGames)
                .forEach(rows::add);
        if (rows.size() < MIN_MATCHUPS) {
            return null;
        }
        double totalGames = rows.stream().mapToDouble(e -> e.getValue().games()).sum();
        double mean = rows.stream().mapToDouble(e -> e.getValue().games() * e.getValue().delta2()).sum() / totalGames;
        double variance = 0;
        double noise = 0;
        for (Map.Entry<Integer, LolalyticsPairs.Stat> e : rows) {
            LolalyticsPairs.Stat s = e.getValue();
            double weight = s.games() / totalGames;
            variance += weight * Math.pow(s.delta2() - mean, 2);
            noise += weight * s.winRate() * (1 - s.winRate()) / s.games();
        }
        double spread = Math.sqrt(Math.max(0, variance - noise));
        List<Counter> counters = rows.stream()
                .map(e -> new Counter(e.getKey(), e.getValue().games(), LolalyticsCounters.dampedEffect(e.getValue(), lane)))
                .sorted(Comparator.comparingDouble(Counter::effect).thenComparingInt(Counter::champion))
                .limit(TOP_COUNTERS)
                .toList();
        double effect = counters.stream().mapToDouble(Counter::effect).average().orElse(0);
        return new LolalyticsBlindPick(rows.size(), spread, counters, effect, championWinRate + effect, level(lane, spread));
    }

    static Level level(String lane, double spread) {
        double[] limits = LEVEL_LIMITS.getOrDefault(lane, DEFAULT_LIMITS);
        return spread < limits[0] ? Level.STABLE : spread <= limits[1] ? Level.MEDIUM : Level.POLARIZED;
    }
}
