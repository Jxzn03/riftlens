package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.ShardRow;
import com.leaguetool.model.Rune;
import com.leaguetool.stats.StatLine;
import com.leaguetool.stats.StatRanking;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/**
 * Schätzt Winrate und Spiele einer kompletten Runenseite. Lolalytics liefert für die beiden Seiten (meistgespielt,
 * erfolgreichste) nur Winrate und Spiele des Keystones, sodass Seiten mit gleichem Keystone sonst gleich aussehen.
 * Die Schätzung nimmt je Rune (Keystone, drei Reihen, zwei Sekundär-Runen) und je Shard (drei Reihen) die Abweichung der
 * Winrate von der des Champions in Log-Odds und schlägt den gewichteten Mittelwert auf die Champion-Winrate auf
 * (Keystone 1,5, Runen 1, Shards je 1/3). Der Mittelwert statt der Summe, weil die Runen einer Seite meist zusammen
 * gewählt werden: Eine Summe zählte denselben Effekt mehrfach. Die Spielzahl ist die kleinste der Runen und Shards
 * (Obergrenze für die Seite).
 */
public final class LolalyticsRunePages {

    /** Kleinster Abstand von 0 und 1, damit Log-Odds endlich bleiben. */
    private static final double EPSILON = 1e-4;
    /**
     * Gewichte im Mittelwert (Nutzerwunsch): Der Keystone prägt die Spielweise am stärksten, die drei Shards zusammen
     * zählen so viel wie eine Rune. Anteile bei voller Seite: Keystone 20 %, fünf Runen 67 %, drei Shards 13 %.
     */
    static final double KEYSTONE_WEIGHT = 1.5;
    static final double RUNE_WEIGHT = 1.0;
    static final double SHARD_WEIGHT = 1.0 / 3;

    private LolalyticsRunePages() {
    }

    /** Winrate und Spiele einer Rune (oder eines Shards) an ihrer Stelle der Seite, mit Gewicht in der Schätzung. */
    public record RuneStat(int id, double winRate, int games, double weight) {
    }

    /**
     * @param estimated {@code false}, wenn eine Rune ohne Werte ist; dann gelten Winrate und Spiele des Keystones laut
     *                  Lolalytics
     * @param runes     Werte der Runen mit Daten, in Seitenreihenfolge (Hauptbaum, Sekundärbaum, Shards)
     */
    public record Estimate(double winRate, int games, boolean estimated, List<RuneStat> runes) {

        public Estimate {
            runes = List.copyOf(runes);
        }
    }

    /**
     * Empfohlene Variante der meistgespielten Seite.
     *
     * @param estimate geschätzte Werte der Variante
     * @param swaps    ersetzte Runen und Shards, in Seitenreihenfolge
     * @param delta    geschätzte Winrate der Variante minus die der meistgespielten Seite (Anteil, nicht Punkte)
     */
    public record Recommendation(LolalyticsBuild.RunePage page, Estimate estimate, List<Swap> swaps, double delta) {

        public Recommendation {
            swaps = List.copyOf(swaps);
        }
    }

    /**
     * Neue Wahl {@code id} statt {@code replaces} in derselben Reihe, mit den Winrates beider an dieser Stelle.
     *
     * @param shard Shard-Reihe oder leer bei einer Rune; nötig, weil derselbe Shard in zwei Reihen stehen kann
     *              (5008, 5001)
     */
    public record Swap(int id, int replaces, double winRate, double replacedWinRate, Optional<ShardRow> shard) {
    }

    public static Estimate of(LolalyticsBuild build, LolalyticsBuild.RunePage page) {
        List<RuneStat> runes = new ArrayList<>();
        boolean complete = !page.primary().isEmpty() && !page.sub().isEmpty();
        complete &= collect(page.primary(), build.runes().primary(), runes, KEYSTONE_WEIGHT, RUNE_WEIGHT);
        complete &= collect(page.sub(), build.runes().secondary(), runes, RUNE_WEIGHT, RUNE_WEIGHT);
        for (ShardRow row : shardRows(page)) {
            // Fehlt ein Shard in den Daten, bleibt die Schätzung aus den übrigen Werten gültig.
            collect(List.of(page.shards().get(row.ordinal())), build.runes().shards(row), runes, SHARD_WEIGHT, SHARD_WEIGHT);
        }
        if (!complete || build.winRate() <= 0 || build.winRate() >= 1) {
            return new Estimate(page.winRate(), page.games(), false, runes);
        }
        double base = logit(build.winRate());
        double weights = runes.stream().mapToDouble(RuneStat::weight).sum();
        double shift = runes.stream().mapToDouble(r -> r.weight() * (logit(r.winRate()) - base)).sum() / weights;
        int games = runes.stream().mapToInt(RuneStat::games).min().orElse(page.games());
        return new Estimate(1 / (1 + Math.exp(-(base + shift))), games, true, runes);
    }

    /**
     * Variante der meistgespielten Seite: Keystone und Bäume bleiben, je Reihe (Hauptbaum Reihe 1–3, die beiden Reihen
     * im Sekundärbaum) und je Shard-Reihe wird nur ersetzt, wenn eine andere Wahl derselben Reihe in der Rangliste
     * (Bayes-Untergrenze ab {@code minGames}) vorn liegt. Leer, wenn
     * nichts ersetzt wird, die Variante einer gelieferten Seite gleicht oder eine Rune unbekannt ist.
     *
     * @param runeInfo Rune zu einer ID (Baum und Reihe)
     */
    public static Optional<Recommendation> recommend(LolalyticsBuild build, IntFunction<Optional<Rune>> runeInfo,
                                                     int minGames) {
        Optional<LolalyticsBuild.RunePage> base = build.runes().pages().stream()
                .filter(LolalyticsBuild.RunePage::mostPlayed).findFirst();
        if (base.isEmpty() || base.get().primary().isEmpty()) {
            return Optional.empty();
        }
        LolalyticsBuild.RunePage page = base.get();
        List<Swap> swaps = new ArrayList<>();
        List<Integer> primary = new ArrayList<>(page.primary());
        List<Integer> sub = new ArrayList<>(page.sub());
        // Ab Index 1: Der Keystone bleibt.
        if (!swapRunes(primary, 1, build.runes().primary(), runeInfo, minGames, swaps)
                || !swapRunes(sub, 0, build.runes().secondary(), runeInfo, minGames, swaps)) {
            return Optional.empty();
        }
        List<Integer> shards = new ArrayList<>(page.shards());
        for (ShardRow row : shardRows(page)) {
            swapIfBetter(shards, row.ordinal(), build.runes().shards(row), id -> true, minGames, Optional.of(row), swaps);
        }
        LolalyticsBuild.RunePage variant = new LolalyticsBuild.RunePage(primary, sub, shards, page.winRate(),
                page.games(), false);
        if (swaps.isEmpty() || build.runes().pages().stream().anyMatch(p -> samePage(p, variant))) {
            return Optional.empty();
        }
        Estimate estimate = of(build, variant);
        return Optional.of(new Recommendation(variant, estimate, swaps, estimate.winRate() - of(build, page).winRate()));
    }

    /**
     * Ersetzt ab {@code from} jede Rune durch eine bessere derselben Reihe desselben Baums.
     *
     * @return {@code false}, wenn eine Rune der Seite unbekannt ist
     */
    private static boolean swapRunes(List<Integer> ids, int from, Map<Integer, LolalyticsBuild.Entry> stats,
                                     IntFunction<Optional<Rune>> runeInfo, int minGames, List<Swap> swaps) {
        for (int i = from; i < ids.size(); i++) {
            Optional<Rune> rune = runeInfo.apply(ids.get(i));
            if (rune.isEmpty()) {
                return false;
            }
            int tree = rune.get().treeId();
            int slot = rune.get().slot();
            IntPredicate sameRow = id -> runeInfo.apply(id).filter(r -> r.treeId() == tree && r.slot() == slot).isPresent();
            swapIfBetter(ids, i, stats, sameRow, minGames, Optional.empty(), swaps);
        }
        return true;
    }

    /** Setzt an {@code index} die beste Wahl aus {@code include}, falls sie in der Rangliste vor der jetzigen liegt. */
    private static void swapIfBetter(List<Integer> ids, int index, Map<Integer, LolalyticsBuild.Entry> stats,
                                     IntPredicate include, int minGames, Optional<ShardRow> shard, List<Swap> swaps) {
        int current = ids.get(index);
        best(stats, include, minGames).filter(id -> id != current).ifPresent(id -> {
            LolalyticsBuild.Entry before = stats.get(current);
            ids.set(index, id);
            swaps.add(new Swap(id, current, stats.get(id).winRate(), before == null ? Double.NaN : before.winRate(), shard));
        });
    }

    /** Shard-Reihen, für die {@code page} einen Shard hat (die Liste kann kürzer sein, Reihenfolge wie {@link ShardRow}). */
    private static List<ShardRow> shardRows(LolalyticsBuild.RunePage page) {
        return Arrays.stream(ShardRow.values()).limit(page.shards().size()).toList();
    }

    private static Optional<Integer> best(Map<Integer, LolalyticsBuild.Entry> stats, IntPredicate include, int minGames) {
        List<StatLine<Integer>> lines = new ArrayList<>();
        stats.forEach((id, e) -> {
            if (include.test(id) && e.games() > 0) {
                lines.add(StatLine.ofWinRate(id, e.winRate(), e.games(), e.pickRate()));
            }
        });
        return StatRanking.of(lines, minGames).topBest().map(StatLine::key);
    }

    /** Gleiche Seite; die Reihenfolge der Sekundär-Runen zählt nicht (Riot garantiert sie nicht). */
    private static boolean samePage(LolalyticsBuild.RunePage a, LolalyticsBuild.RunePage b) {
        return a.primary().equals(b.primary()) && a.shards().equals(b.shards())
                && new HashSet<>(a.sub()).equals(new HashSet<>(b.sub()));
    }

    /**
     * @param firstWeight Gewicht des ersten Eintrags (Keystone im Hauptbaum), {@code weight} das der übrigen
     * @return {@code false}, wenn eine Rune keine Werte hat
     */
    private static boolean collect(List<Integer> ids, Map<Integer, LolalyticsBuild.Entry> stats, List<RuneStat> out,
                                   double firstWeight, double weight) {
        boolean complete = true;
        for (int i = 0; i < ids.size(); i++) {
            int id = ids.get(i);
            LolalyticsBuild.Entry e = stats.get(id);
            if (e == null || e.games() <= 0) {
                complete = false;
            } else {
                out.add(new RuneStat(id, e.winRate(), e.games(), i == 0 ? firstWeight : weight));
            }
        }
        return complete;
    }

    private static double logit(double p) {
        double clamped = Math.min(1 - EPSILON, Math.max(EPSILON, p));
        return Math.log(clamped / (1 - clamped));
    }
}
