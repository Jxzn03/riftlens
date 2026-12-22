package com.leaguetool.draft;

import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftDataset.Stat;
import com.leaguetool.model.Role;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Wie stark echte Effekte je Beziehung streuen (empirisches Bayes) und wie viele Prior-Spiele daraus folgen.
 *
 * <p>DraftGap glättet jede Paarung mit derselben Zahl an Prior-Spielen. Echte Effekte sind aber je Rollenpaar sehr
 * verschieden groß: Ein Lane-Matchup oder das Botlane-Duo entscheidet viel, Top und Mid im selben Team kaum etwas.
 * Hier wird die echte Streuung je Rollenpaar aus den geladenen Paarungen geschätzt (DerSimonian-Laird: beobachtete
 * Streuung minus erwartetes Zufallsrauschen) und mit Standardwerten verrechnet, die aus Emerald+-Daten über 30 Tage
 * stammen. Kleine echte Streuung bedeutet viele Prior-Spiele, also starkes Ziehen zur Erwartung.
 */
public final class DraftPriors {

    public enum Kind { MATCHUP, DUO }

    /** Abweichung einer Stichprobe von der Erwartung und ihr Zufallsrauschen, in Rating-Punkten bzw. Punkten². */
    record Observation(double deviation, double noise) {
    }

    /** Streuung in Rating-Punkten, {@code samples} Paarungen der Schätzung aus den geladenen Daten. */
    public record Spread(double rating, int samples) {
    }

    /** Standard-Streuung der Champion-Stärke je Rolle (Emerald+: 10 bis 12,6 Punkte). */
    static final double DEFAULT_CHAMPION_SPREAD = 11;
    /** So viele Paarungen wiegt ein Standardwert; erst darüber bestimmen die geladenen Daten das Ergebnis. */
    static final int DEFAULT_PAIR_WEIGHT = 200;
    static final int DEFAULT_CHAMPION_WEIGHT = 40;
    /**
     * Standard-Verschiebung eines Champions zwischen aktuellem Patch und älteren Spielen der 30 Tage (gemessen All Ranks,
     * Patch 16.22: 2,0 bis 2,1 Punkte, also rund 28.000 Prior-Spiele statt DraftGaps 1000).
     */
    static final double DEFAULT_PATCH_DRIFT = 2.0;
    static final int DEFAULT_PATCH_WEIGHT = 40;
    static final int MIN_PATCH_GAMES_FOR_ESTIMATE = 200;
    static final int MIN_OLDER_GAMES_FOR_ESTIMATE = 1000;
    /** Paarungen mit weniger Spielen tragen zur Schätzung kaum bei und verrauschen sie nur. */
    static final int MIN_GAMES_FOR_ESTIMATE = 30;
    static final int MIN_CHAMPION_GAMES_FOR_ESTIMATE = 200;
    private static final double MIN_SPREAD = 1;
    private static final double LOGIT_PER_RATING = Math.log(10) / 400;

    private static final int ROLES = Role.values().length;
    /** Ein Platz je Art und geordnetem Rollenpaar; genutzt wird nur die Hälfte mit erster Rolle ≤ zweiter. */
    private static final int PAIR_SLOTS = Kind.values().length * ROLES * ROLES;
    /** Standard-Streuung je Platz ({@link #index}); {@code NaN}, wo keine Beziehung definiert ist (Duo gleicher Rolle). */
    private static final double[] DEFAULT_PAIR_SPREADS = defaults();

    /** Streuung je Platz: aus den geladenen Daten geschätzt, sonst der Standard. */
    private final double[] pairSpreads;
    private final Map<Role, Spread> championSpreads;
    private final double average;
    private final Spread patchDrift;

    private DraftPriors(double[] pairSpreads, Map<Role, Spread> championSpreads, double average, Spread patchDrift) {
        this.pairSpreads = pairSpreads;
        this.championSpreads = Map.copyOf(championSpreads);
        this.average = average;
        this.patchDrift = patchDrift;
    }

    /**
     * Gemessen in Emerald+ über 30 Tage, nachgezogen mit All bis Diamond+ (Nov. 2026): Botlane-Duo, Top/Mid gegen Support
     * und Top+Mid als Duo. Das Botlane-Duo streut laut Schätzung um 7 bis 8 Punkte, für gängige Paare ist aber 10 genauer.
     */
    private static double[] defaults() {
        double[] d = new double[PAIR_SLOTS];
        Arrays.fill(d, Double.NaN);
        Role top = Role.TOP, jungle = Role.JUNGLE, mid = Role.MIDDLE, bot = Role.BOTTOM, sup = Role.UTILITY;
        d[index(Kind.MATCHUP, top, top)] = 14.5;
        d[index(Kind.MATCHUP, jungle, jungle)] = 10.0;
        d[index(Kind.MATCHUP, mid, mid)] = 13.0;
        d[index(Kind.MATCHUP, bot, bot)] = 12.0;
        d[index(Kind.MATCHUP, sup, sup)] = 12.0;
        d[index(Kind.MATCHUP, bot, sup)] = 10.0;
        d[index(Kind.MATCHUP, top, jungle)] = 6.7;
        d[index(Kind.MATCHUP, top, mid)] = 7.1;
        d[index(Kind.MATCHUP, top, bot)] = 6.9;
        d[index(Kind.MATCHUP, top, sup)] = 6.0;
        d[index(Kind.MATCHUP, jungle, mid)] = 7.8;
        d[index(Kind.MATCHUP, jungle, bot)] = 8.4;
        d[index(Kind.MATCHUP, jungle, sup)] = 7.5;
        d[index(Kind.MATCHUP, mid, bot)] = 4.8;
        d[index(Kind.MATCHUP, mid, sup)] = 7.0;
        d[index(Kind.DUO, bot, sup)] = 10.0;
        d[index(Kind.DUO, jungle, mid)] = 5.2;
        d[index(Kind.DUO, jungle, top)] = 4.6;
        d[index(Kind.DUO, jungle, sup)] = 4.6;
        d[index(Kind.DUO, jungle, bot)] = 3.9;
        d[index(Kind.DUO, mid, sup)] = 4.2;
        d[index(Kind.DUO, mid, bot)] = 4.5;
        d[index(Kind.DUO, top, bot)] = 3.6;
        d[index(Kind.DUO, top, mid)] = 3.8;
        d[index(Kind.DUO, top, sup)] = 3.2;
        return d;
    }

    /**
     * Platz einer Beziehung im Feld. Die Rollen sind ungeordnet: Top gegen Mid ist dieselbe Beziehung wie Mid gegen Top.
     * Feste Indizes statt Text-Schlüssel, weil das je Paarung in inneren Schleifen läuft.
     */
    private static int index(Kind kind, Role a, Role b) {
        int first = Math.min(a.ordinal(), b.ordinal());
        int second = Math.max(a.ordinal(), b.ordinal());
        return (kind.ordinal() * ROLES + first) * ROLES + second;
    }

    /** Wert eines Platzes; eine undefinierte Beziehung (Duo gleicher Rolle) ist ein Programmfehler. */
    private static double defined(double[] spreads, Kind kind, Role a, Role b) {
        double spread = spreads[index(kind, a, b)];
        if (Double.isNaN(spread)) {
            throw new IllegalArgumentException("Keine Streuung für " + kind + " " + a + "/" + b);
        }
        return spread;
    }

    static double defaultSpread(Kind kind, Role a, Role b) {
        return defined(DEFAULT_PAIR_SPREADS, kind, a, b);
    }

    /** Nur die Standardwerte, ohne geladene Daten. */
    public static DraftPriors defaults(double average) {
        return new DraftPriors(DEFAULT_PAIR_SPREADS, Map.of(), average, new Spread(DEFAULT_PATCH_DRIFT, 0));
    }

    /** Schätzt die Streuungen aus allen Paarungen und Champion-Werten (30 Tage) des Datensatzes. */
    public static DraftPriors estimate(DraftDataset data) {
        double average = data.fullAverage();
        // Beobachtungen je Platz, in der Reihenfolge der Quell-Maps (bestimmt die Summierreihenfolge in pooled).
        @SuppressWarnings("unchecked")
        List<Observation>[] pairs = new List[PAIR_SLOTS];
        collect(data, data.matchups(), Kind.MATCHUP, pairs);
        collect(data, data.synergies(), Kind.DUO, pairs);
        double[] pairSpreads = DEFAULT_PAIR_SPREADS.clone();
        for (int i = 0; i < PAIR_SLOTS; i++) {
            if (pairs[i] != null) {
                pairSpreads[i] = pooled(pairs[i], DEFAULT_PAIR_SPREADS[i], DEFAULT_PAIR_WEIGHT).rating();
            }
        }

        Map<Role, List<Observation>> champions = new EnumMap<>(Role.class);
        double averageRating = DraftAnalyzer.rating(average);
        data.fullStats().forEach((pick, stat) -> {
            if (stat.games() >= MIN_CHAMPION_GAMES_FOR_ESTIMATE) {
                double rate = stat.wins() / stat.games();
                champions.computeIfAbsent(pick.role(), r -> new ArrayList<>())
                        .add(observation(rate, stat.games(), averageRating));
            }
        });
        Map<Role, Spread> championSpreads = new EnumMap<>(Role.class);
        champions.forEach((role, observations) -> championSpreads.put(role,
                pooled(observations, DEFAULT_CHAMPION_SPREAD, DEFAULT_CHAMPION_WEIGHT)));
        return new DraftPriors(pairSpreads, championSpreads, average, patchDrift(data));
    }

    /**
     * Wie stark sich Champions zwischen dem gewählten Zeitraum (Patch) und den älteren Spielen der 30 Tage verschieben.
     * Der Patch steckt in den 30 Tagen; verglichen wird mit dem Rest. Ohne eigenen Patch-Zeitraum gilt der Standard.
     */
    private static Spread patchDrift(DraftDataset data) {
        Map<Pick, Stat> selected = data.selectedStats();
        Map<Pick, Stat> full = data.fullStats();
        if (selected.equals(full)) {
            return new Spread(DEFAULT_PATCH_DRIFT, 0);
        }
        double olderWins = 0;
        double olderGames = 0;
        for (Map.Entry<Pick, Stat> e : full.entrySet()) {
            Stat patch = selected.getOrDefault(e.getKey(), Stat.NONE);
            olderWins += e.getValue().wins() - patch.wins();
            olderGames += e.getValue().games() - patch.games();
        }
        if (olderGames <= 0) {
            return new Spread(DEFAULT_PATCH_DRIFT, 0);
        }
        double patchAverage = DraftAnalyzer.rating(data.selectedAverage());
        double olderAverage = DraftAnalyzer.rating(olderWins / olderGames);
        List<Observation> observations = new ArrayList<>();
        selected.forEach((pick, patch) -> {
            Stat all = full.get(pick);
            if (all == null || patch.games() < MIN_PATCH_GAMES_FOR_ESTIMATE) {
                return;
            }
            double games = all.games() - patch.games();
            double wins = all.wins() - patch.wins();
            if (games < MIN_OLDER_GAMES_FOR_ESTIMATE || wins <= 0 || wins >= games) {
                return;
            }
            double deviation = (DraftAnalyzer.rating(patch.wins() / patch.games()) - patchAverage)
                    - (DraftAnalyzer.rating(wins / games) - olderAverage);
            double noise = (1 / (patch.games() * 0.25) + 1 / (games * 0.25)) / (LOGIT_PER_RATING * LOGIT_PER_RATING);
            observations.add(new Observation(deviation, noise));
        });
        return pooled(observations, DEFAULT_PATCH_DRIFT, DEFAULT_PATCH_WEIGHT);
    }

    private static void collect(DraftDataset data, Map<Pick, Map<Pick, Stat>> source, Kind kind,
                                List<Observation>[] target) {
        double averageRating = DraftAnalyzer.rating(data.fullAverage());
        source.forEach((pick, others) -> {
            Stat own = data.full(pick);
            if (own.games() <= 0) {
                return;
            }
            double ownRating = DraftAnalyzer.rating(own.wins() / own.games());
            others.forEach((other, stat) -> {
                Stat base = data.full(other);
                if (base.games() <= 0 || stat.games() < MIN_GAMES_FOR_ESTIMATE || pick.role() == other.role() && kind == Kind.DUO) {
                    return;
                }
                // Beide Seiten einer Paarung beschreiben dieselben Spiele: nur einmal zählen.
                if (source.getOrDefault(other, Map.of()).containsKey(pick) && comesFirst(other, pick)) {
                    return;
                }
                double otherRating = DraftAnalyzer.rating(base.wins() / base.games());
                double expected = expectedRating(kind, ownRating, otherRating, averageRating);
                int slot = index(kind, pick.role(), other.role());
                if (target[slot] == null) {
                    target[slot] = new ArrayList<>();
                }
                target[slot].add(observation(stat.wins() / stat.games(), stat.games(), expected));
            });
        });
    }

    /**
     * Wertung, die für eine Paarung ohne Besonderheit zu erwarten wäre: beim Matchup gegeneinander, beim Duo
     * miteinander. Die Reihenfolge der Rechnung ist Teil der Vorgabe (Ergebnisse bitgleich).
     */
    static double expectedRating(Kind kind, double own, double other, double average) {
        return kind == Kind.MATCHUP ? own - other + average : own + other - average;
    }

    private static boolean comesFirst(Pick a, Pick b) {
        return a.champion() != b.champion() ? a.champion() < b.champion() : a.role().ordinal() < b.role().ordinal();
    }

    private static Observation observation(double winRate, double games, double expectedRating) {
        double p = DraftAnalyzer.winRate(expectedRating);
        double deviation = DraftAnalyzer.rating(winRate) - expectedRating;
        double noise = 1 / (games * p * (1 - p)) / (LOGIT_PER_RATING * LOGIT_PER_RATING);
        return new Observation(deviation, noise);
    }

    /**
     * DerSimonian-Laird-Schätzung der echten Streuung, verrechnet mit dem Standardwert, der wie
     * {@code defaultWeight} Paarungen zählt.
     */
    static Spread pooled(List<Observation> observations, double defaultSpread, int defaultWeight) {
        int k = observations.size();
        double variance = defaultSpread * defaultSpread;
        if (k >= 2) {
            double sumW = 0;
            double sumWx = 0;
            double sumW2 = 0;
            for (Observation o : observations) {
                double w = 1 / o.noise();
                sumW += w;
                sumWx += w * o.deviation();
                sumW2 += w * w;
            }
            double mean = sumWx / sumW;
            double q = 0;
            for (Observation o : observations) {
                q += (o.deviation() - mean) * (o.deviation() - mean) / o.noise();
            }
            double estimate = Math.max(0, (q - (k - 1)) / (sumW - sumW2 / sumW));
            variance = (k * estimate + defaultWeight * variance) / (k + defaultWeight);
        }
        return new Spread(Math.max(MIN_SPREAD, Math.sqrt(variance)), k);
    }

    /** Streuung echter Effekte zwischen zwei Picks in Rating-Punkten. */
    public double pairSpread(Kind kind, Role a, Role b) {
        return defined(pairSpreads, kind, a, b);
    }

    /** Streuung der Champion-Stärke auf einer Rolle in Rating-Punkten. */
    public double championSpread(Role role) {
        Spread spread = championSpreads.get(role);
        return spread != null ? spread.rating() : DEFAULT_CHAMPION_SPREAD;
    }

    /** Prior-Spiele einer Paarung: aus der Streuung innerhalb des Rang-Bereichs, mal {@link #transfer}. */
    public double pairPriorGames(Kind kind, Role a, Role b, double expectedWinRate) {
        return priorGames(pairSpread(kind, a, b), expectedWinRate) * transfer(kind, a, b);
    }

    /**
     * Übertragungsfaktor der Prior-Spiele je Beziehung. Die Streuung schätzt den Effekt innerhalb des Rang-Bereichs der
     * Daten; auf andere Spiele (Nachbar-Rang, spätere Spiele) überträgt er sich nur zum Teil. Auf disjunkten Spielen
     * (Training Emerald+, Test alle bzw. Platin+ minus Emerald+) sagt die stärkere Glättung den Überschuss einer Paarung
     * besser voraus: Lane-Matchups Top/Mid passen schon, Jungle ×2, Bot/Support-Lane ×4, übrige Matchups ×2,5, Duo
     * Botlane/Support ×4, übrige Duos ×3. Gemessen 04.12.2026, siehe {@code docs/draft.md}.
     */
    static double transfer(Kind kind, Role a, Role b) {
        if (kind == Kind.DUO) {
            return isBotlane(a, b) ? 4 : 3;
        }
        if (a == b) {
            return switch (a) {
                case TOP, MIDDLE -> 1;
                case JUNGLE -> 2;
                case BOTTOM, UTILITY -> 4;
            };
        }
        return 2.5;
    }

    private static boolean isBotlane(Role a, Role b) {
        return a == Role.BOTTOM && b == Role.UTILITY || a == Role.UTILITY && b == Role.BOTTOM;
    }

    public double championPriorGames(Role role) {
        return priorGames(championSpread(role), average);
    }

    /** Verschiebung der Champion-Stärke zwischen Patch und älteren Spielen in Rating-Punkten. */
    public double patchDrift() {
        return patchDrift.rating();
    }

    /** Prior-Spiele, mit denen der Patch-Wert eines Champions zu seinem 30-Tage-Wert gezogen wird. */
    public double patchPriorGames() {
        return priorGames(patchDrift.rating(), average);
    }

    /**
     * Prior-Spiele, bei denen eine Stichprobe halb zählt: Dort ist ihr Zufallsrauschen so groß wie die echte Streuung.
     */
    static double priorGames(double spreadRating, double winRate) {
        double logit = spreadRating * LOGIT_PER_RATING;
        double p = Math.max(0.01, Math.min(0.99, winRate));
        return 1 / (logit * logit * p * (1 - p));
    }
}
