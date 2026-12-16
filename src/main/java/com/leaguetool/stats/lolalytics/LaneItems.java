package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.Entry;
import com.leaguetool.data.lolalytics.LolalyticsBuild.ItemSlot;
import com.leaguetool.stats.SnowballItems;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Was gegen einen bestimmten Gegner gekauft wird und wo das vom Üblichen abweicht.
 *
 * <p>Verglichen werden Kaufraten, nicht Winrates: In 13 geprüften Matchups streuten die Winrates je Item genau so stark,
 * wie es der Zufall erwarten lässt. Dazu sind sie verzerrt (spätere Plätze gibt es nur in langen Spielen, manche Items
 * kauft vor allem, wer schon vorne liegt). Wie oft ein Item gekauft wird, unterscheidet sich dagegen deutlich.
 */
public final class LaneItems {

    /** Ab diesem Unterschied der Kaufrate (0..1) und so vielen Standardfehlern gilt ein Item als „öfter“. */
    private static final double MIN_MORE = 0.05;
    private static final double MIN_MORE_ERRORS = 3;
    private static final int MORE_LIMIT = 4;
    /** So viele Standardfehler muss ein anderes Item im Matchup vor dem üblichen liegen, um es zu ersetzen. */
    private static final double SWAP_ERRORS = 2;
    /** Lolalytics führt unter den Boots auch die einfachen Boots und „keine“ (9999). */
    private static final int BASIC_BOOTS = 1001;
    private static final int NO_BOOTS = 9999;

    /**
     * @param build   Boots und Items in Kaufreihenfolge der Plätze
     * @param added   Items aus {@code build}, die im üblichen Build fehlen
     * @param removed übliche Items, die dafür wegfallen
     * @param more    deutlich öfter gekauft als sonst, größter Unterschied zuerst
     */
    public record Items(List<Integer> build, List<Integer> added, List<Integer> removed, List<More> more) {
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
    public static Optional<Items> of(LolalyticsBuild general, LolalyticsBuild matchup) {
        if (general.games() == 0 || general.itemSlots().stream().allMatch(s -> s.entries().isEmpty())) {
            return Optional.empty();
        }
        List<Integer> standard = path(general, null);
        List<Integer> build = path(general, matchup);
        return Optional.of(new Items(build, without(build, standard), without(standard, build), more(general, matchup)));
    }

    /** Je Platz das meistgekaufte Item, das noch nicht im Build steht; {@code matchup} darf das übliche ersetzen. */
    private static List<Integer> path(LolalyticsBuild general, LolalyticsBuild matchup) {
        List<Integer> path = new ArrayList<>();
        pick(boots(general), matchup == null ? Map.of() : boots(matchup), path);
        for (ItemSlot slot : general.itemSlots()) {
            pick(items(slot.entries()), matchup == null ? Map.of() : slot(matchup, slot.slot()), path);
        }
        return List.copyOf(path);
    }

    private static void pick(Map<Integer, Integer> usual, Map<Integer, Integer> here, List<Integer> path) {
        Optional<Integer> standard = mostBought(usual, path);
        if (standard.isEmpty()) {
            return;
        }
        int other = mostBought(here, path).orElse(standard.get());
        int otherGames = here.getOrDefault(other, 0);
        int standardGames = here.getOrDefault(standard.get(), 0);
        boolean swap = otherGames - standardGames > SWAP_ERRORS * Math.sqrt(otherGames + standardGames);
        path.add(swap ? other : standard.get());
    }

    private static Optional<Integer> mostBought(Map<Integer, Integer> games, List<Integer> taken) {
        return games.entrySet().stream().filter(e -> !taken.contains(e.getKey()))
                .max(Map.Entry.<Integer, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey);
    }

    private static List<More> more(LolalyticsBuild general, LolalyticsBuild matchup) {
        if (matchup.games() == 0) {
            return List.of();
        }
        Map<Integer, Integer> usual = perGame(general);
        List<More> more = new ArrayList<>();
        perGame(matchup).forEach((item, games) -> {
            double share = (double) games / matchup.games();
            double before = (double) usual.getOrDefault(item, 0) / general.games();
            double pooled = (double) (games + usual.getOrDefault(item, 0)) / (matchup.games() + general.games());
            double error = Math.sqrt(pooled * (1 - pooled) * (1.0 / matchup.games() + 1.0 / general.games()));
            if (share - before >= MIN_MORE && share - before >= MIN_MORE_ERRORS * error) {
                more.add(new More(item, share, before));
            }
        });
        return more.stream().sorted(Comparator.comparingDouble((More m) -> m.usual() - m.share()).thenComparingInt(More::item))
                .limit(MORE_LIMIT).toList();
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
