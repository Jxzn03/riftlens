package com.leaguetool.data.lolalytics;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pairings eines Champions mit Mitspielern einer Lane: mit wem gewinnt er am häufigsten?
 *
 * <p>Quelle sind die Team-Werte ({@link LolalyticsClient#teammates}), alle Werte aus Sicht des Champions; die Winrate
 * einer Paarung gilt für beide, darum wird nichts gespiegelt. Sortiert wird nach Duo-WR: Erwartung aus der Stärke
 * beider Champions plus gedämpfte Synergie ({@code Delta 2}), also die Paarungs-WR zur Erwartung hin gezogen. Auf
 * disjunkten Spielen trifft das die besten und schlechtesten Pairings besser als die rohe Winrate und besser als die
 * Synergie allein, siehe {@code docs/statistik-pairings.md}.
 *
 * @param lane     Lane der Mitspieler, wie in {@link LolalyticsPairs#byLane()}
 * @param minGames Mindestzahl an Spielen je Paarung
 * @param damping  Spiele, bei denen die Synergie nur noch halb zählt ({@link #gamesDamping(String, String)})
 * @param best     beste Mitspieler nach Duo-WR, ohne Deltas nach Winrate
 * @param worst    schlechteste Mitspieler, gleiche Sortierung
 * @param all          alle Mitspieler mit genug Spielen, stärkste Synergie zuerst
 * @param synergyBest  stärkste gedämpfte Synergie unabhängig von der Stärke des Mitspielers (wer passt zum Champion?);
 *                     leer ohne Deltas
 * @param synergyWorst schwächste gedämpfte Synergie, gleiche Rechnung
 */
public record LolalyticsPairings(String lane, int minGames, double damping, List<Line> best, List<Line> worst, List<Line> all,
                                 List<Line> synergyBest, List<Line> synergyWorst) {

    static final int MAX_LISTED = 7;
    /**
     * Dämpfung der Synergie zwischen Botlane und Support: Ihre Effekte halten sich auf neuen Spielen (Korrelation
     * innerhalb des Champions etwa 0,5), bestes Ergebnis bei 4000 Spielen.
     */
    static final double DUO_DAMPING = 4000;
    /**
     * Dämpfung aller übrigen Paarungen: Ihre Synergie überträgt sich kaum (Korrelation etwa 0,1), sie verschiebt die
     * Reihenfolge nur bei sehr vielen Spielen; bestes Ergebnis bei 9000 bis 25000 Spielen.
     */
    static final double OTHER_DAMPING = 15000;
    private static final Set<String> DUO_LANES = Set.of("bottom", "support");

    public LolalyticsPairings {
        best = List.copyOf(best);
        worst = List.copyOf(worst);
        all = List.copyOf(all);
        synergyBest = List.copyOf(synergyBest);
        synergyWorst = List.copyOf(synergyWorst);
    }

    /**
     * Ein Mitspieler, alle Werte aus Sicht des Champions.
     *
     * @param champion Riot-Champion-Key des Mitspielers
     * @param winRate  Winrate der Paarung (0..1)
     * @param delta1   laut Lolalytics: Paarungs-WR minus Mittel der Winrates beider Champions; {@code null}, wenn die
     *                 Quelle keines liefert
     * @param delta2   Synergie laut Lolalytics: Paarungs-WR minus Erwartung aus beiden Champions; {@code null}, wenn
     *                 die Quelle keines liefert
     * @param synergy  gedämpfte Synergie (Prozentpunkte/100); {@code null}, wenn Delta 2 fehlt
     * @param duo      geschätzte Winrate der Paarung, Erwartung plus Synergie (0..1); {@code null}, wenn Delta 2 fehlt
     */
    public record Line(int champion, double winRate, int games, Double delta1, Double delta2, Double synergy, Double duo) {
    }

    /** Dämpfung für den Champion auf {@code lane} mit einem Mitspieler auf {@code mateLane}. */
    public static double gamesDamping(String lane, String mateLane) {
        return DUO_LANES.contains(lane) && DUO_LANES.contains(mateLane) && !lane.equals(mateLane) ? DUO_DAMPING : OTHER_DAMPING;
    }

    /**
     * @param lane     Lane des Champions
     * @param mateLane Lane der Mitspieler
     */
    public static LolalyticsPairings of(LolalyticsPairs teammates, String lane, String mateLane, int minGames) {
        Map<Integer, LolalyticsPairs.Stat> stats = teammates.byLane().getOrDefault(mateLane, Map.of());
        double damping = gamesDamping(lane, mateLane);
        List<Line> lines = stats.entrySet().stream()
                .filter(e -> e.getValue().games() >= minGames)
                .map(e -> line(e.getKey(), e.getValue(), damping))
                .sorted(Comparator.comparingInt(Line::champion))
                .toList();
        // Bei wenigen Mitspielern teilen sich beide Listen die Zeilen, damit niemand zugleich gut und schlecht ist.
        int bestCount = Math.min(MAX_LISTED, (lines.size() + 1) / 2);
        int worstCount = Math.min(MAX_LISTED, lines.size() / 2);
        Comparator<Line> byDuo = Comparator.comparingDouble(LolalyticsPairings::listScore);
        // Synergie-Listen nur aus Zeilen mit Delta 2, ebenfalls ohne Überschneidung.
        List<Line> withSynergy = lines.stream().filter(l -> l.synergy() != null).toList();
        Comparator<Line> bySynergy = Comparator.comparingDouble(Line::synergy);
        return new LolalyticsPairings(mateLane, minGames, damping,
                lines.stream().sorted(byDuo.reversed()).limit(bestCount).toList(),
                lines.stream().sorted(byDuo).limit(worstCount).toList(),
                lines.stream().sorted(Comparator.comparing(Line::synergy, Comparator.nullsLast(Comparator.reverseOrder()))).toList(),
                withSynergy.stream().sorted(bySynergy.reversed()).limit(Math.min(MAX_LISTED, (withSynergy.size() + 1) / 2)).toList(),
                withSynergy.stream().sorted(bySynergy).limit(Math.min(MAX_LISTED, withSynergy.size() / 2)).toList());
    }

    /** Sortierwert der Listen: Duo-WR, ohne Deltas die Winrate. */
    static double listScore(Line line) {
        return line.duo() != null ? line.duo() : line.winRate();
    }

    /**
     * Duo-WR = Erwartung + gedämpfte Synergie = {@code WR − Delta 2 × k / (n + k)}: Die Erwartung ({@code WR − Delta 2})
     * enthält die Stärke beider Champions, die Synergie zählt nach ihrer Spielzahl.
     */
    private static Line line(int champion, LolalyticsPairs.Stat stat, double damping) {
        Double delta2 = stat.delta2();
        Double synergy = delta2 == null ? null : delta2 * stat.games() / (stat.games() + damping);
        Double duo = delta2 == null ? null : stat.winRate() - delta2 + synergy;
        return new Line(champion, stat.winRate(), stat.games(), stat.delta1(), delta2, synergy, duo);
    }
}
