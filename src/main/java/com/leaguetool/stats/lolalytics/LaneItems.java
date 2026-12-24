package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.Entry;
import com.leaguetool.data.lolalytics.LolalyticsBuild.ItemSlot;
import com.leaguetool.stats.ItemContext;
import com.leaguetool.stats.SnowballItems;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Was gegen einen bestimmten Gegner und in diesem Draft gekauft wird und wo das vom Üblichen abweicht.
 *
 * <p>Verglichen werden Kaufraten, nicht Winrates: In 13 geprüften Matchups streuten die Winrates je Item genau so stark,
 * wie es der Zufall erwarten lässt. Dazu sind sie verzerrt (spätere Plätze gibt es nur in langen Spielen, manche Items
 * kauft vor allem, wer schon vorne liegt). Wie oft ein Item gekauft wird, unterscheidet sich dagegen deutlich.
 *
 * <p>Den Lane-Gegner kennt die Seite des Matchups, die übrigen Champions beider Teams kommen aus {@link ItemContext}.
 */
public final class LaneItems {

    /** Ab diesem Unterschied der Kaufrate (0..1) und so vielen Standardfehlern gilt ein Item als „öfter“. */
    private static final double MIN_MORE = 0.05;
    private static final double MIN_MORE_ERRORS = 3;
    private static final int MORE_LIMIT = 4;
    /** So viele Standardfehler muss ein anderes Item im Matchup vor dem üblichen liegen, um es zu ersetzen. */
    private static final double SWAP_ERRORS = 2;
    /** Hinweis „Situativ“: so viel öfter als sonst, mindestens dieser Anteil, üblich nicht noch seltener. Gleiche Werte in items-eichen.py. */
    private static final double HINT_FACTOR = 2;
    private static final double HINT_SHARE = 0.04;
    private static final double HINT_MIN_USUAL = 0.003;
    private static final int HINT_LIMIT = 2;
    /** Lolalytics führt unter den Boots auch die einfachen Boots und „keine“ (9999). */
    private static final int BASIC_BOOTS = 1001;
    private static final int NO_BOOTS = 9999;
    /** Seltener gekaufte Items als hier (Anteil über alle Gegner) schlägt auch ein passender Draft nicht vor. */
    private static final double MIN_USUAL = 0.03;
    /** So viele Spiele zählt die Erwartung aus allen Gegnern gegenüber den Spielen des Matchups. */
    private static final double PRIOR_GAMES = 400;
    /** So viel wahrscheinlicher als das gesetzte Item muss ein anderes in diesem Draft sein, um es zu ersetzen. */
    private static final double SWAP_LEAD = 1.25;

    /**
     * @param build   Boots und Items in Kaufreihenfolge der Plätze
     * @param added   Items aus {@code build}, die im üblichen Build fehlen
     * @param removed übliche Items, die dafür wegfallen
     * @param more    außerhalb des Builds, gegen den Lane-Gegner deutlich öfter gekauft als sonst, größter Unterschied zuerst
     * @param situational Items außerhalb des Builds, die in diesem Draft ein Vielfaches ihrer üblichen Kaufrate erreichen
     * @param team    zu den Items aus {@code added}, die am ganzen Draft liegen: Anteil und Gegner als Grund
     */
    public record Items(List<Integer> build, List<Integer> added, List<Integer> removed, List<More> more, List<Fit> team,
                        List<Fit> situational) {
    }

    /**
     * @param share   erwarteter Anteil der Spiele mit diesem Item in diesem Draft
     * @param usual   Anteil über alle Gegner
     * @param because Gegner, wegen denen es öfter gekauft wird
     */
    public record Fit(int item, double share, double usual, List<Integer> because) {
    }

    /**
     * @param share Anteil der Spiele mit diesem Item in diesem Matchup
     * @param usual derselbe Anteil über alle Gegner
     */
    public record More(int item, double share, double usual) {
    }

    private LaneItems() {
    }

    /** Leer, wenn die Seite des Champions keine Itemplätze liefert. */
    public static Optional<Items> of(LolalyticsBuild general, LolalyticsBuild matchup, ItemContext context, ItemContext.Teams teams) {
        if (general.games() == 0 || general.itemSlots().stream().allMatch(s -> s.entries().isEmpty())) {
            return Optional.empty();
        }
        List<Integer> standard = path(general, null, context, teams);
        Map<Integer, Fit> fits = fits(general, matchup, context, teams);
        List<Integer> build = fitted(path(general, matchup, context, teams), standard, fits, boots(general).keySet(), context, teams);
        List<Integer> added = without(build, standard);
        List<More> more = more(perGame(general), general.games(), perGame(matchup), matchup.games(), Integer.MAX_VALUE).stream()
                .filter(m -> !build.contains(m.item())).limit(MORE_LIMIT).toList();
        List<Fit> team = added.stream().map(fits::get).filter(f -> f != null && f.share() > f.usual() && !f.because().isEmpty()).toList();
        return Optional.of(new Items(build, added, without(standard, build), more, team, situational(build, more, fits, boots(general).keySet(), context, teams)));
    }

    /** Je Platz das meistgekaufte Item, das noch nicht im Build steht; Matchup und Draft dürfen das übliche ersetzen. */
    private static List<Integer> path(LolalyticsBuild general, LolalyticsBuild matchup, ItemContext context, ItemContext.Teams teams) {
        List<Integer> path = new ArrayList<>();
        pick(boots(general), matchup == null ? null : boots(matchup), context, teams, path);
        for (ItemSlot slot : general.itemSlots()) {
            pick(items(slot.entries()), matchup == null ? null : slot(matchup, slot.slot()), context, teams, path);
        }
        return List.copyOf(path);
    }

    /** @param here Käufe im Matchup; {@code null} für den üblichen Build ohne Rücksicht auf den Draft */
    private static void pick(Map<Integer, Integer> usual, Map<Integer, Integer> here, ItemContext context, ItemContext.Teams teams,
                             List<Integer> path) {
        Predicate<Integer> free = item -> !path.contains(item) && !context.excluded(item, path);
        Optional<Integer> standard = mostBought(usual, free);
        if (standard.isEmpty()) {
            return;
        }
        if (here == null) {
            path.add(standard.get());
            return;
        }
        int other = mostBought(here, free).orElse(standard.get());
        int otherGames = here.getOrDefault(other, 0);
        int standardGames = here.getOrDefault(standard.get(), 0);
        boolean swap = otherGames - standardGames > SWAP_ERRORS * Math.sqrt(otherGames + standardGames);
        int chosen = swap ? other : standard.get();
        Map<Integer, Double> weights = weights(usual, here, context, teams);
        int fitting = weights.entrySet().stream().filter(e -> free.test(e.getKey()))
                .max(Map.Entry.<Integer, Double>comparingByValue().thenComparing(Map.Entry.comparingByKey())).map(Map.Entry::getKey).orElse(chosen);
        // Nur der Draft darf hier tauschen: Was allein am Lane-Gegner liegt, hat die Prüfung oben schon entschieden.
        boolean team = context.teamShift(fitting, teams) > context.teamShift(chosen, teams);
        path.add(team && weights.get(fitting) >= SWAP_LEAD * weights.getOrDefault(chosen, 0.0) ? fitting : chosen);
    }

    /** Erwarteter Anteil je Item eines Platzes in diesem Draft (ohne gemeinsamen Faktor). */
    private static Map<Integer, Double> weights(Map<Integer, Integer> usual, Map<Integer, Integer> here, ItemContext context, ItemContext.Teams teams) {
        double usualGames = usual.values().stream().mapToInt(Integer::intValue).sum();
        double games = here.values().stream().mapToInt(Integer::intValue).sum();
        double expected = usual.entrySet().stream().mapToDouble(e -> e.getValue() * Math.exp(context.opponentShift(e.getKey(), teams))).sum() / usualGames;
        Map<Integer, Double> weights = new HashMap<>();
        Stream.concat(usual.keySet().stream(), here.keySet().stream()).distinct().forEach(item -> {
            double prior = usual.getOrDefault(item, 0) / usualGames * Math.exp(context.opponentShift(item, teams)) / expected;
            weights.put(item, (here.getOrDefault(item, 0) + PRIOR_GAMES * prior) / (games + PRIOR_GAMES) * Math.exp(context.teamShift(item, teams)));
        });
        return weights;
    }

    private static Optional<Integer> mostBought(Map<Integer, Integer> games, Predicate<Integer> free) {
        return games.entrySet().stream().filter(e -> free.test(e.getKey()))
                .max(Map.Entry.<Integer, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey);
    }

    /** Was in {@code games} Spielen deutlich öfter gewählt wird als sonst; gilt für Items wie für Runen. */
    static List<More> more(Map<Integer, Integer> usual, int usualGames, Map<Integer, Integer> here, int games, int limit) {
        if (games == 0 || usualGames == 0) {
            return List.of();
        }
        List<More> more = new ArrayList<>();
        here.forEach((item, n) -> {
            double share = (double) n / games;
            double before = (double) usual.getOrDefault(item, 0) / usualGames;
            double pooled = (double) (n + usual.getOrDefault(item, 0)) / (games + usualGames);
            double error = Math.sqrt(pooled * (1 - pooled) * (1.0 / games + 1.0 / usualGames));
            if (share - before >= MIN_MORE && share - before >= MIN_MORE_ERRORS * error) {
                more.add(new More(item, share, before));
            }
        });
        return more.stream().sorted(Comparator.comparingDouble((More m) -> m.usual() - m.share()).thenComparingInt(More::item))
                .limit(limit).toList();
    }

    /**
     * Setzt Items ein, die der Draft um mindestens {@link #MIN_MORE} hebt, größter Unterschied zuerst. Jedes ersetzt das im
     * Draft unwahrscheinlichste Item des Builds (Boots nur Boots), aber nur, wenn es selbst wahrscheinlicher ist.
     */
    private static List<Integer> fitted(List<Integer> build, List<Integer> standard, Map<Integer, Fit> fits, Set<Integer> boots, ItemContext context,
                                        ItemContext.Teams teams) {
        List<Integer> path = new ArrayList<>(build);
        List<Fit> candidates = fits.values().stream().filter(f -> f.usual() >= MIN_USUAL && f.share() - f.usual() >= MIN_MORE && !f.because().isEmpty()
                        && context.teamShift(f.item(), teams) > 0 && !standard.contains(f.item()))
                .sorted(Comparator.comparingDouble((Fit f) -> f.usual() - f.share()).thenComparingInt(Fit::item)).toList();
        for (Fit fit : candidates) {
            if (path.contains(fit.item())) {
                continue;
            }
            path.stream().filter(item -> standard.contains(item) && boots.contains(item) == boots.contains(fit.item()))
                    .filter(item -> !context.excluded(fit.item(), without(path, List.of(item))))
                    .min(Comparator.comparingDouble(item -> share(fits, item)))
                    .filter(item -> share(fits, item) < fit.share())
                    .ifPresent(item -> path.set(path.indexOf(item), fit.item()));
        }
        return List.copyOf(path);
    }

    /** Hinweise neben dem Build, größter Anstieg zuerst; tauschen nie etwas. */
    private static List<Fit> situational(List<Integer> build, List<More> more, Map<Integer, Fit> fits, Set<Integer> boots, ItemContext context,
                                         ItemContext.Teams teams) {
        return fits.values().stream()
                .filter(f -> f.usual() >= HINT_MIN_USUAL && f.share() >= HINT_SHARE && f.share() >= HINT_FACTOR * f.usual() && !f.because().isEmpty())
                .filter(f -> !build.contains(f.item()) && !boots.contains(f.item()) && more.stream().noneMatch(m -> m.item() == f.item()))
                .filter(f -> context.situational(f.item(), teams))
                .sorted(Comparator.comparingDouble((Fit f) -> -f.share() / f.usual()).thenComparingInt(Fit::item)).limit(HINT_LIMIT).toList();
    }

    private static double share(Map<Integer, Fit> fits, int item) {
        return fits.containsKey(item) ? fits.get(item).share() : 0;
    }

    /** Erwarteter Anteil je Item in diesem Draft, mit den Gegnern als Grund. */
    private static Map<Integer, Fit> fits(LolalyticsBuild general, LolalyticsBuild matchup, ItemContext context, ItemContext.Teams teams) {
        Map<Integer, Integer> here = perGame(matchup);
        Map<Integer, Fit> fits = new HashMap<>();
        perGame(general).forEach((item, n) -> {
            double usual = Math.min(1, (double) n / general.games());
            double shift = context.teamShift(item, teams);
            double prior = shifted(usual, context.opponentShift(item, teams));
            double inMatchup = Math.min(1, (here.getOrDefault(item, 0) + PRIOR_GAMES * prior) / (matchup.games() + PRIOR_GAMES));
            fits.put(item, new Fit(item, shifted(inMatchup, shift), usual, context.reasons(item, teams)));
        });
        return fits;
    }

    /** Anteil nach einer Verschiebung seines Logits. */
    private static double shifted(double share, double shift) {
        double odds = share / (1 - share) * Math.exp(shift);
        return share >= 1 ? 1 : odds / (1 + odds);
    }

    /** Spiele je Item über alle Plätze; ein Item steht in einem Spiel auf höchstens einem Platz. */
    private static Map<Integer, Integer> perGame(LolalyticsBuild build) {
        Map<Integer, Integer> games = new HashMap<>(boots(build));
        build.itemSlots().forEach(slot -> items(slot.entries()).forEach((item, n) -> games.merge(item, n, Integer::sum)));
        return games;
    }

    private static Map<Integer, Integer> boots(LolalyticsBuild build) {
        Map<Integer, Integer> boots = items(build.boots());
        boots.remove(BASIC_BOOTS);
        boots.remove(NO_BOOTS);
        return boots;
    }

    private static Map<Integer, Integer> slot(LolalyticsBuild build, int slot) {
        return build.itemSlots().stream().filter(s -> s.slot() == slot).findFirst().map(s -> items(s.entries())).orElse(Map.of());
    }

    /** Ohne Snowball-Items: Die kauft, wer schon gewinnt. */
    private static Map<Integer, Integer> items(List<Entry> entries) {
        Map<Integer, Integer> games = new HashMap<>();
        for (Entry entry : entries) {
            OptionalInt id = LolalyticsRows.id(entry.key());
            if (id.isPresent() && entry.games() > 0 && !SnowballItems.is(id.getAsInt())) {
                games.merge(id.getAsInt(), entry.games(), Integer::sum);
            }
        }
        return games;
    }

    private static List<Integer> without(List<Integer> list, List<Integer> other) {
        return list.stream().filter(item -> !other.contains(item)).toList();
    }
}
