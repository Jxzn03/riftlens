package com.leaguetool.stats;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Items, die man fast nur mit Vorsprung kauft. Ihre Winrate beschreibt die Spiele, in denen sie gekauft werden, nicht
 * das Item: Die Daten kennen den Spielstand beim Kauf nicht, darum lässt sich das nicht herausrechnen. Solche Einträge
 * bleiben sichtbar, stehen aber hinter den übrigen und werden markiert (Nutzerwunsch, z. B. Mejai's als „bestes“
 * zweites Item bei Mid-Champions).
 */
public final class SnowballItems {

    /** Mejai's Soulstealer. Erweiterung nur nach Rückfrage beim Nutzer. */
    private static final Set<Integer> IDS = Set.of(3041);

    /**
     * Nur als zweites Item: Rabadon's Deathcap (Nutzerentscheidung 18.12.2026). So früh wird es vor allem mit Vorsprung
     * gekauft (im Mittel 6,4 Punkte über den übrigen zweiten Items), als spätes Item ist es ein normaler Kauf.
     */
    private static final Set<Integer> SECOND_ITEM_IDS = Set.of(3089);

    private SnowballItems() {
    }

    /** Snowballing-Item, wenn es als zweites Item (ohne Boots) gekauft wird. */
    public static boolean isAsSecond(int itemId) {
        return is(itemId) || SECOND_ITEM_IDS.contains(itemId);
    }

    public static boolean is(int itemId) {
        return IDS.contains(itemId);
    }

    /** Enthält mindestens ein Snowballing-Item. */
    public static boolean anyIn(Collection<Integer> itemIds) {
        return itemIds.stream().anyMatch(SnowballItems::is);
    }

    /**
     * Setzt Einträge mit Snowballing-Item auf die letzten der {@code shown} angezeigten Plätze, damit sie sichtbar
     * bleiben (ausgegraut), aber hinter den übrigen stehen. Gibt es weniger normale Einträge, folgen sie direkt auf
     * diese; die Reihenfolge innerhalb beider Gruppen bleibt.
     */
    public static <K> List<StatLine<K>> lastVisible(List<StatLine<K>> lines, Predicate<K> snowball, int shown) {
        Map<Boolean, List<StatLine<K>>> groups = lines.stream()
                .collect(Collectors.partitioningBy(line -> snowball.test(line.key())));
        List<StatLine<K>> marked = groups.get(true);
        List<StatLine<K>> normal = groups.get(false);
        int visible = Math.min(marked.size(), shown);
        int at = Math.max(0, Math.min(normal.size(), shown - visible));
        List<StatLine<K>> result = new ArrayList<>(normal.subList(0, at));
        result.addAll(marked.subList(0, visible));
        result.addAll(normal.subList(at, normal.size()));
        result.addAll(marked.subList(visible, marked.size()));
        return result;
    }
}
