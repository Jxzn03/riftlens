package com.leaguetool.stats;

import com.leaguetool.model.AbilitySlot;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Skillung aller 18 Level. Lolalytics liefert nur die ersten sechs Skill-Punkte; die folgenden Level ergeben sich aus
 * der Max-Reihenfolge und den Rangbegrenzungen im Spiel (Ultimate auf 6, 11 und 16).
 */
public final class SkillPath {

    public static final int LEVELS = 18;
    private static final int MAX_RANK = 5;

    private SkillPath() {
    }

    /**
     * @param start    bekannte erste Skill-Punkte
     * @param maxOrder Reihenfolge, in der die Grundfähigkeiten maximiert werden
     * @return genau {@link #LEVELS} Einträge, oder leer, wenn die Daten dafür nicht reichen
     */
    public static List<AbilitySlot> firstLevels(List<AbilitySlot> start, List<AbilitySlot> maxOrder) {
        if (start.isEmpty() || start.size() > LEVELS || maxOrder.isEmpty()) {
            return List.of();
        }
        List<AbilitySlot> path = new ArrayList<>(start);
        Map<AbilitySlot, Integer> ranks = new EnumMap<>(AbilitySlot.class);
        start.forEach(slot -> ranks.merge(slot, 1, Integer::sum));
        for (int level = start.size() + 1; level <= LEVELS; level++) {
            AbilitySlot next = next(ranks, maxOrder, level);
            if (next == null) {
                return List.of();
            }
            path.add(next);
            ranks.merge(next, 1, Integer::sum);
        }
        return List.copyOf(path);
    }

    /** Skillung aller Level und wie viele davon gemessen sind (der Rest ist abgeleitet). */
    public record Choice(List<AbilitySlot> levels, int measured) {

        public Choice {
            levels = List.copyOf(levels);
        }

        static final Choice NONE = new Choice(List.of(), 0);
    }

    /**
     * Beste komplette Skillung der ersten 15 Level (gleiche Rangliste wie die übrigen Boxen), Level 16–18 aus der besten
     * Max-Reihenfolge abgeleitet. Fehlt sie (älterer Cache-Eintrag), wie bisher die besten ersten sechs Punkte.
     *
     * @param orders Rangliste der Max-Reihenfolgen
     * @param paths  Rangliste der kompletten Skillungen
     * @param starts Rangliste der ersten sechs Punkte
     */
    public static Choice best(StatRanking<List<AbilitySlot>> orders, StatRanking<List<AbilitySlot>> paths,
                              StatRanking<List<AbilitySlot>> starts) {
        Optional<StatLine<List<AbilitySlot>>> order = orders.preferred();
        if (order.isEmpty()) {
            return Choice.NONE;
        }
        Optional<StatLine<List<AbilitySlot>>> start = paths.preferred().or(starts::preferred);
        if (start.isEmpty()) {
            return Choice.NONE;
        }
        List<AbilitySlot> levels = firstLevels(start.get().key(), order.get().key());
        return new Choice(levels, levels.isEmpty() ? 0 : start.get().key().size());
    }

    private static AbilitySlot next(Map<AbilitySlot, Integer> ranks, List<AbilitySlot> maxOrder, int level) {
        // Die Ultimate erreicht Rang 1/2/3 frühestens auf Level 6/11/16.
        int ultimateLimit = level >= 16 ? 3 : level >= 11 ? 2 : level >= 6 ? 1 : 0;
        if (ranks.getOrDefault(AbilitySlot.R, 0) < ultimateLimit) {
            return AbilitySlot.R;
        }
        // Grundfähigkeiten erreichen Rang n frühestens auf Level 2n − 1.
        int limit = Math.min(MAX_RANK, (level + 1) / 2);
        return maxOrder.stream().filter(slot -> ranks.getOrDefault(slot, 0) < limit).findFirst().orElse(null);
    }
}
