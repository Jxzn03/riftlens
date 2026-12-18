package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.stats.SnowballItems;
import com.leaguetool.stats.StatLine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * Core-Builds nach Legendary-Pfad: Builds mit denselben Items (ohne Boots) in derselben Reihenfolge werden zu einem
 * Eintrag zusammengefasst, egal welche Boots wann gekauft wurden. Spiele und Pickrate werden addiert, die Winrate nach
 * Spielen gewichtet; angezeigt wird die häufigste konkrete Reihenfolge samt Boots.
 *
 * <p>Builds mit drei Items ohne Boots zählen zum Pfad ihrer ersten beiden Items. Als eigener Pfad stünden sie zu weit
 * oben: Wer das dritte große Item fertig hat, ist weiter im Spiel (im Mittel 2,2 Punkte mehr Winrate als Builds mit
 * Boots, Bel'Veth 65 % statt 57 %). Nur Champions, die praktisch immer ohne Boots spielen, behalten Pfade mit drei Items.
 *
 * <p>Warum: Lolalytics trennt die Builds nach Boots und Kaufreihenfolge. Die Boots-Wahl hängt vor allem vom Gegner ab
 * (eigene Box) und zerlegt denselben Pfad in viele kleine Varianten, die dann die Rangliste füllen (z. B. Darius:
 * dreimal Ghostblade › Dead Man's Plate mit anderen Boots). Auf disjunkten Testspielen (lokaler Cache, Emerald+ gegen
 * die Spiele darunter und Platin) ist der beste Pfad gleich gut wie die beste Variante, deckt aber 53 % statt 35 % der
 * Spiele ab. Details: {@code docs/statistik-ranglisten.md}.
 */
public final class LolalyticsCoreBuilds {

    private static final double BOOTLESS_SHARE = 0.8;

    private LolalyticsCoreBuilds() {
    }

    /**
     * @param isBoots erkennt Boots-IDs
     * @return ein Eintrag je Legendary-Pfad, häufigste zuerst; Schlüssel in der häufigsten konkreten Reihenfolge
     */
    public static List<StatLine<List<Integer>>> merge(List<LolalyticsBuild.Entry> builds, IntPredicate isBoots) {
        Map<List<Integer>, Totals> byPath = new LinkedHashMap<>();
        List<Build> parsed = parse(builds);
        int length = bootless(parsed, isBoots) ? 3 : 2;
        for (Build b : parsed) {
            List<Integer> items = legendaries(b.ids(), isBoots);
            List<Integer> path = items.subList(0, Math.min(length, items.size()));
            byPath.computeIfAbsent(path, Totals::new).add(b, items.size() <= length);
        }
        return byPath.values().stream().flatMap(t -> t.line().stream())
                .sorted(Comparator.<StatLine<List<Integer>>>comparingInt(StatLine::games).reversed())
                .toList();
    }

    /**
     * Ordnet die besten Pfade so, dass zuerst der beste Pfad je erstem Item steht (in der Reihenfolge der Rangliste),
     * danach die übrigen. So zeigt der Core-Build verschiedene Starts (z. B. Ghostblade, Trinity Force, Stridebreaker)
     * statt Varianten desselben ersten Items. Der erste Eintrag bleibt der beste.
     */
    static <K extends List<Integer>> List<StatLine<K>> byFirstItem(List<StatLine<K>> best, IntPredicate isBoots) {
        List<StatLine<K>> firsts = new ArrayList<>();
        List<StatLine<K>> rest = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (StatLine<K> line : best) {
            List<Integer> path = legendaries(line.key(), isBoots);
            if (!path.isEmpty() && seen.add(path.get(0))) {
                firsts.add(line);
            } else {
                rest.add(line);
            }
        }
        firsts.addAll(rest);
        return firsts;
    }

    /**
     * Reihenfolge für die Anzeige von {@code rows} Zeilen: Die Auswahl folgt {@link #byFirstItem} (verschiedene Starts),
     * der meistgespielte Pfad ist dabei, wenn er über der Mindest-Stichprobe liegt (statt der letzten Auswahl). Die
     * ausgewählten Zeilen stehen dann in der Reihenfolge der Rangliste ({@code best}), damit kein seltener Pfad mit
     * schwächerer Bewertung über einem besseren steht (z. B. Annie: Meistgespielt nicht hinter 1-%-Pfaden). Danach folgen
     * die übrigen in Auswahl-Reihenfolge.
     *
     * @param mostPlayed Schlüssel des meistgespielten Pfads oder {@code null}
     */
    public static <K extends List<Integer>> List<StatLine<K>> forDisplay(List<StatLine<K>> best, K mostPlayed,
                                                                       IntPredicate isBoots, int rows) {
        List<StatLine<K>> diverse = byFirstItem(best, isBoots);
        List<StatLine<K>> chosen = new ArrayList<>(diverse.subList(0, Math.min(rows, diverse.size())));
        StatLine<K> top = mostPlayed == null ? null
                : best.stream().filter(l -> l.key().equals(mostPlayed)).findFirst().orElse(null);
        if (top != null && !chosen.contains(top) && !chosen.isEmpty()) {
            chosen.set(chosen.size() - 1, top);
        }
        chosen.sort(Comparator.comparingInt(best::indexOf));
        List<StatLine<K>> ordered = new ArrayList<>(chosen);
        diverse.stream().filter(l -> !chosen.contains(l)).forEach(ordered::add);
        return ordered;
    }

    /**
     * Erstes ({@code index} 0) oder zweites ({@code index} 1) Item ohne Boots, aus den Core-Builds zusammengezählt.
     * Ersatz, wenn die Seite keine Liste für den Itemplatz liefert; zählt nur Spiele mit drei fertigen Items.
     *
     * @param championGames Spiele des Champions, Basis der Pickrate
     */
    public static List<StatLine<Integer>> itemAt(List<LolalyticsBuild.Entry> builds, IntPredicate isBoots, int index,
                                                 int championGames) {
        Map<Integer, double[]> byItem = new LinkedHashMap<>();
        for (Build b : parse(builds)) {
            List<Integer> path = legendaries(b.ids(), isBoots);
            if (path.size() > index) {
                add(byItem, path.get(index), b);
            }
        }
        return lines(byItem, championGames);
    }

    /**
     * Was nach einem ersten Item gebaut wird.
     *
     * @param builds   konkrete Builds samt Boots in Kaufreihenfolge
     * @param second   zweites Item ohne Boots, unabhängig von den Boots
     * @param boots    Boots dieser Builds
     * @param winRate  Winrate aller dieser Builds (ohne Snowballing-Items), Vergleichswert für die Zeilen
     */
    public record Following(List<StatLine<List<Integer>>> builds, List<StatLine<Integer>> second,
                            List<StatLine<Integer>> boots, double winRate) {
    }

    /**
     * Builds, die mit {@code firstItem} beginnen (Boots zählen nicht als erstes Item); leer ohne solche Builds.
     *
     * @param firstItemGames Spiele mit diesem ersten Item, Basis der Pickraten
     */
    public static Optional<Following> after(int firstItem, List<LolalyticsBuild.Entry> builds, IntPredicate isBoots,
                                            int firstItemGames) {
        List<Build> parsed = parse(builds);
        boolean bootless = bootless(parsed, isBoots);
        Map<List<Integer>, double[]> concrete = new LinkedHashMap<>();   // je Schlüssel: Spiele, Siege
        Map<Integer, double[]> second = new LinkedHashMap<>();
        Map<Integer, double[]> boots = new LinkedHashMap<>();
        double[] all = new double[2];
        for (Build b : parsed) {
            List<Integer> items = legendaries(b.ids(), isBoots);
            if (items.size() < 2 || items.get(0) != firstItem || b.entry().games() <= 0) {
                continue;
            }
            add(second, items.get(1), b);
            if (!isSnowball(items, isBoots)) {
                count(all, b);
            }
            // Drei Items ohne Boots: weiter fortgeschrittenes Spiel, als konkreter Build nicht vergleichbar.
            if (bootless || items.size() < 3) {
                add(concrete, b.ids(), b);
            }
            b.ids().stream().filter(isBoots::test).forEach(id -> add(boots, id, b));
        }
        if (second.isEmpty()) {
            return Optional.empty();
        }
        if (all[0] == 0) {
            second.values().forEach(t -> {
                all[0] += t[0];
                all[1] += t[1];
            });
        }
        return Optional.of(new Following(lines(concrete, firstItemGames), lines(second, firstItemGames),
                lines(boots, firstItemGames), all[1] / all[0]));
    }

    private static <K> void add(Map<K, double[]> totals, K key, Build b) {
        count(totals.computeIfAbsent(key, k -> new double[2]), b);
    }

    private static void count(double[] totals, Build b) {
        totals[0] += b.entry().games();
        totals[1] += b.entry().games() * b.entry().winRate();
    }

    /** Zeilen aus Spielen und Siegen, häufigste zuerst. */
    private static <K> List<StatLine<K>> lines(Map<K, double[]> totals, int baseGames) {
        return totals.entrySet().stream()
                .filter(en -> en.getValue()[0] > 0)
                .flatMap(en -> LolalyticsRows.line(en.getKey(), en.getValue()[1] / en.getValue()[0], (int) en.getValue()[0],
                        baseGames == 0 ? 0 : en.getValue()[0] / baseGames).stream())
                .sorted(Comparator.<StatLine<K>>comparingInt(StatLine::games).reversed())
                .toList();
    }

    /**
     * Spielt der Champion praktisch immer ohne Boots (Yuumi 99 %)? Bei gemischten Champions (Rengar 53 %, Graves 41 %)
     * stünden sonst Pfade mit zwei und drei fertigen Items nebeneinander, die nicht vergleichbar sind.
     */
    private static boolean bootless(List<Build> builds, IntPredicate isBoots) {
        long without = 0;
        long games = 0;
        for (Build b : builds) {
            games += b.entry().games();
            without += b.ids().stream().anyMatch(isBoots::test) ? 0 : b.entry().games();
        }
        return without > BOOTLESS_SHARE * games;
    }

    /** Enthält der Build ein Snowballing-Item oder eines, das als zweites Item (ohne Boots) als solches gilt? */
    static boolean isSnowball(List<Integer> ids, IntPredicate isBoots) {
        List<Integer> items = legendaries(ids, isBoots);
        return SnowballItems.anyIn(items) || items.size() > 1 && SnowballItems.isAsSecond(items.get(1));
    }

    /** Items ohne Boots in Kaufreihenfolge. */
    static List<Integer> legendaries(List<Integer> ids, IntPredicate isBoots) {
        return ids.stream().filter(id -> !isBoots.test(id)).toList();
    }

    /** Ein Build mit gelesenen IDs. */
    private record Build(List<Integer> ids, LolalyticsBuild.Entry entry) {
    }

    /** Builds in unbekanntem Format fallen weg, statt die ganze Statistik zu verlieren. */
    private static List<Build> parse(List<LolalyticsBuild.Entry> builds) {
        List<Build> parsed = new ArrayList<>();
        for (LolalyticsBuild.Entry e : builds) {
            try {
                parsed.add(new Build(LolalyticsRows.ids(e.key()), e));
            } catch (NumberFormatException unknownFormat) {
                // nur diese Zeile auslassen
            }
        }
        return parsed;
    }

    private static final class Totals {
        private final List<Integer> path;
        private Build mostPlayed;
        private int games;
        private double wins;
        private double pickRate;

        Totals(List<Integer> path) {
            this.path = path;
        }

        /** @param shown darf den Pfad in der Anzeige vertreten (enthält kein weiteres Item) */
        void add(Build b, boolean shown) {
            if (shown && (mostPlayed == null || b.entry().games() > mostPlayed.entry().games())) {
                mostPlayed = b;
            }
            games += b.entry().games();
            wins += b.entry().winRate() * b.entry().games();
            pickRate += b.entry().pickRate();
        }

        Optional<StatLine<List<Integer>>> line() {
            return games == 0 ? Optional.empty()
                    : LolalyticsRows.line(mostPlayed == null ? path : mostPlayed.ids(), wins / games, games, pickRate);
        }
    }
}
