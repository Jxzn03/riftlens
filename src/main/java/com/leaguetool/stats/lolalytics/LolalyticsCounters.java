package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsPairs;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Counters eines Champions aus Sicht des Gegners: Er hat den Champion gepickt, gesucht sind die besten Picks dagegen.
 *
 * <p>Lolalytics liefert die Matchups aus Sicht des Champions. Jede Zeile wird darum gespiegelt: Winrate des Picks
 * gegen den Champion ({@code 2 × Tier-Durchschnitt − Matchup-Winrate}; beide Seiten eines Matchups ergeben zusammen das
 * Doppelte des Tier-Durchschnitts), Delta 1 aus Sicht des Picks, Delta 2 und Bewertung mit umgekehrtem Vorzeichen.
 * Die Pick-WR ist schon die Sicht des Gegners.
 *
 * @param lane     Lane der Picks, wie in {@link LolalyticsPairs#byLane()}
 * @param minGames Mindestzahl an Spielen je Matchup
 * @param damping  Spiele, bei denen die Bewertung nur noch halb zählt ({@link #gamesDamping(String)})
 * @param best     beste Picks gegen den Champion nach Pick-WR (Erwartung plus Bewertung), ohne Deltas nach Winrate
 * @param worst    schlechteste Picks gegen den Champion, gleiche Sortierung
 * @param delta    alle Picks mit genug Spielen, stärkster Counter (Bewertung) zuerst
 */
public record LolalyticsCounters(String lane, int minGames, double damping, List<Line> best, List<Line> worst,
                                 List<Line> delta) {

    static final int MAX_LISTED = 8;
    /** Tier-Durchschnitt, wenn kein Matchup Delta-Werte hat. */
    private static final double DEFAULT_TIER_AVERAGE = 0.5;

    public LolalyticsCounters {
        best = List.copyOf(best);
        worst = List.copyOf(worst);
        delta = List.copyOf(delta);
    }

    /**
     * Ein Pick gegen den Champion, alle Werte aus Sicht des Picks.
     *
     * @param champion Riot-Champion-Key des Picks
     * @param winRate  Winrate des Picks gegen den Champion (0..1)
     * @param delta1   Winrate des Picks minus (1 − Winrate des Champions); {@code null}, wenn Lolalytics es nicht liefert
     * @param delta2   Matchup-Effekt aus Sicht des Picks; {@code null}, wenn Lolalytics es nicht liefert
     * @param rating   eigene Bewertung (Prozentpunkte/100), positiv = Counter; {@code null}, wenn Delta 2 fehlt
     * @param pick     geschätzte Winrate des Picks gegen den Champion inklusive seiner Stärke (0..1); {@code null},
     *                 wenn ein Delta fehlt
     */
    public record Line(int champion, double winRate, int games, Double delta1, Double delta2, Double rating, Double pick) {
    }

    /** Dämpfung der Bewertung für Picks auf {@code lane} ({@link LaneTuning}); unbekannte Lanes wie Top. */
    public static double gamesDamping(String lane) {
        return LaneTuning.of(lane).counterDamping();
    }

    /** Gedämpfter Matchup-Effekt (Prozentpunkte/100) aus Sicht des Champions, dem die Matchups gehören. */
    public static double dampedEffect(LolalyticsPairs.Stat stat, String lane) {
        return Shrinkage.shrink(stat.delta2(), stat.games(), gamesDamping(lane));
    }

    /**
     * @param minGames        Mindestspiele der Listen und der Delta-Tabelle
     * @param championWinRate Winrate des Champions, dem die Matchups gehören (0..1)
     */
    public static LolalyticsCounters of(LolalyticsPairs matchups, String lane, int minGames, double championWinRate) {
        Map<Integer, LolalyticsPairs.Stat> stats = matchups.byLane().getOrDefault(lane, Map.of());
        double tierAverage = tierAverage(stats.values(), championWinRate);
        double damping = gamesDamping(lane);
        List<Line> lines = stats.entrySet().stream()
                .filter(e -> e.getValue().games() >= minGames)
                .map(e -> line(e.getKey(), e.getValue(), championWinRate, tierAverage, damping))
                .sorted(Comparator.comparingInt(Line::champion))
                .toList();
        BestWorst<Line> byPick = BestWorst.of(lines, Comparator.comparingDouble(LolalyticsCounters::listScore), MAX_LISTED);
        return new LolalyticsCounters(lane, minGames, damping, byPick.best(), byPick.worst(),
                lines.stream().sorted(Comparator.comparing(Line::rating, Comparator.nullsLast(Comparator.reverseOrder()))).toList());
    }

    /**
     * Sortierwert der Listen „Beste/Schlechteste Picks“: Pick-WR, also Erwartung aus der Stärke beider Champions plus
     * Bewertung. Auf disjunkten Spielen trifft sie die besten und schlechtesten Picks besser als die rohe Winrate; die
     * Pickrate verbessert nichts zusätzlich (die Spielzahl wirkt schon über die Dämpfung). Ohne Deltas die Winrate.
     */
    static double listScore(Line line) {
        return line.pick() != null ? line.pick() : line.winRate();
    }

    /**
     * Tier-Durchschnitt aus {@code Delta 1 − Delta 2 = Winrate des Champions + Durchschnitt − 1}; je Champion konstant,
     * darum der Median über alle Matchups mit beiden Deltas.
     */
    static double tierAverage(Collection<LolalyticsPairs.Stat> stats, double championWinRate) {
        double[] values = stats.stream().filter(s -> s.delta1() != null && s.delta2() != null)
                .mapToDouble(s -> 1 + s.delta1() - s.delta2() - championWinRate).sorted().toArray();
        if (values.length == 0) {
            return DEFAULT_TIER_AVERAGE;
        }
        int mid = values.length / 2;
        return values.length % 2 == 1 ? values[mid] : (values[mid - 1] + values[mid]) / 2;
    }

    private static Line line(int champion, LolalyticsPairs.Stat stat, double championWinRate, double tierAverage, double damping) {
        double pickWinRate = 2 * tierAverage - stat.winRate();
        Double delta1 = stat.delta1() == null ? null : pickWinRate - (1 - championWinRate);
        Double delta2 = stat.delta2() == null ? null : -stat.delta2();
        Double rating = delta2 == null ? null : Shrinkage.shrink(delta2, stat.games(), damping);
        return new Line(champion, pickWinRate, stat.games(), delta1, delta2, rating, pick(stat, championWinRate, damping));
    }

    /**
     * Anders als die Bewertung behält der Wert die allgemeine Stärke des Picks: Gesucht ist, mit wem man gegen den
     * Champion am häufigsten gewinnt. Die Matchup-Winrate wird dafür zum Erwartungswert hin gedämpft und auf die Sicht
     * des Picks gespiegelt; der Durchschnitt folgt aus {@code Delta 1 − Delta 2 = Winrate + Durchschnitt − 1}.
     */
    private static Double pick(LolalyticsPairs.Stat stat, double championWinRate, double damping) {
        if (stat.delta1() == null || stat.delta2() == null) {
            return null;
        }
        // Je Zeile, nicht der Median aus tierAverage(): Delta 1 und 2 dieser Zeile passen genau zu ihrer Winrate.
        double rowTierAverage = 1 + stat.delta1() - stat.delta2() - championWinRate;
        double dampedWinRate = stat.winRate() - stat.delta2() + Shrinkage.shrink(stat.delta2(), stat.games(), damping);
        return 2 * rowTierAverage - dampedWinRate;
    }
}
