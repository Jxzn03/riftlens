package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.stats.SnowballItems;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * Fasst die Listen mehrerer Itemplätze je Item zusammen: Die Spiele werden addiert, die Winrate wird nach Spielen
 * gewichtet. Ein Item steht in einem Spiel auf höchstens einem Platz, die Summe zählt also jedes Spiel einmal und die
 * gewichtete Winrate ist die Winrate genau dieser Spiele.
 */
public final class LolalyticsLateItems {

    /** „Selten, aber stark“: Mindestspiele; darunter ist die Winrate auf mehr als 5 Punkte ungenau. */
    static final int STRONG_MIN_GAMES = 300;
    /** „Selten, aber stark“: so viel liegt die Untergrenze des Vorsprungs mindestens über dem Schnitt des Itemplatzes. */
    static final double STRONG_LIFT = 0.01;
    /** Untergrenze = 10-%-Quantil, wie in den Bayes-Ranglisten. */
    private static final double Z = 1.2816;

    private LolalyticsLateItems() {
    }

    /**
     * @param lift  Abstand der Winrate zum Durchschnitt der Items auf denselben Itemplätzen (ohne Snowballing), nach Spielen gewichtet. Spätere
     *              Plätze haben generell höhere Winrates, dieser Anteil fällt hier weg
     * @param slots Spiele je Itemplatz, nur Plätze mit Spielen, in der Reihenfolge der Plätze
     */
    public record Line(int item, double winRate, double pickRate, int games, double lift, List<SlotGames> slots) {

        public Line {
            slots = List.copyOf(slots);
        }

        public boolean snowball() {
            return SnowballItems.is(item);
        }

        /** Vorsprung abzüglich der statistischen Unsicherheit der Winrate. */
        double liftLowerBound() {
            return lift - Z * Math.sqrt(winRate * (1 - winRate) / games);
        }
    }

    /**
     * @param frequent   häufigste Items zuerst
     * @param rareStrong seltenere Items mit deutlichem Vorsprung auf ihren Itemplätzen, stärkste zuerst; oft leer
     */
    public record Selection(List<Line> frequent, List<Line> rareStrong) {
    }

    public record SlotGames(int slot, int games) {
    }

    /** Die {@code frequent} häufigsten Items (Parameter wie {@link #of}) und bis zu {@code strong} starke unter den übrigen. */
    public static Selection select(List<LolalyticsBuild.ItemSlot> slots, Collection<Integer> excluded, int minGames,
                                   int frequent, int strong, int championGames) {
        List<Line> all = of(slots, excluded, minGames, Integer.MAX_VALUE, championGames);
        List<Line> rareStrong = all.stream().skip(frequent)
                .filter(l -> l.games() >= STRONG_MIN_GAMES && !l.snowball() && l.liftLowerBound() >= STRONG_LIFT)
                .sorted(Comparator.comparingDouble(Line::liftLowerBound).reversed())
                .limit(strong)
                .toList();
        return new Selection(all.stream().limit(frequent).toList(), rareStrong);
    }

    /**
     * @param excluded      Items, die nicht erscheinen sollen (erstes Item)
     * @param minGames      Mindestzahl an Spielen über alle Plätze zusammen
     * @param limit         höchstens so viele Zeilen
     * @param championGames Spiele des Champions, Basis der Pickrate
     * @return häufigste Items zuerst
     */
    public static List<Line> of(List<LolalyticsBuild.ItemSlot> slots, Collection<Integer> excluded, int minGames, int limit,
                                int championGames) {
        Map<Integer, Totals> byItem = new LinkedHashMap<>();
        for (LolalyticsBuild.ItemSlot slot : slots) {
            double average = averageWinRate(slot);
            for (LolalyticsBuild.Entry entry : slot.entries()) {
                OptionalInt item = LolalyticsRows.id(entry.key());
                if (item.isPresent() && entry.games() > 0 && !excluded.contains(item.getAsInt())) {
                    byItem.computeIfAbsent(item.getAsInt(), id -> new Totals()).add(slot.slot(), entry, average);
                }
            }
        }
        return byItem.entrySet().stream()
                .filter(e -> e.getValue().games >= minGames)
                .map(e -> e.getValue().line(e.getKey(), championGames))
                .sorted(Comparator.comparingInt(Line::games).reversed().thenComparingInt(Line::item))
                .limit(limit)
                .toList();
    }

    /**
     * Nach Spielen gewichtete Winrate der Items des Platzes ohne Snowballing-Items: Mejai's (um 80 %) höbe den Schnitt bei
     * Magiern um bis zu 2,6 Punkte und ließe alle übrigen Items schwächer aussehen.
     */
    private static double averageWinRate(LolalyticsBuild.ItemSlot slot) {
        double wins = 0;
        long games = 0;
        for (LolalyticsBuild.Entry e : slot.entries()) {
            OptionalInt item = LolalyticsRows.id(e.key());
            if (item.isPresent() && !SnowballItems.is(item.getAsInt())) {
                wins += e.winRate() * e.games();
                games += e.games();
            }
        }
        return games == 0 ? 0 : wins / games;
    }

    /** Itemplätze nach dem Core-Build (3–5). */
    public static List<LolalyticsBuild.ItemSlot> lateSlots(LolalyticsBuild b) {
        return b.itemSlots().stream().filter(s -> s.slot() >= 3).toList();
    }

    /**
     * Durchschnittliche Kaufminute auf den Itemplätzen 3–5 (5. Spalte der Seite), nach Spielen gewichtet, für die
     * Überschrift von „Items nach dem Core-Build“ (Nutzerwunsch: nicht je Item); {@code null}, wenn keine Liste sie nennt.
     */
    public static Integer averageMinute(LolalyticsBuild b) {
        long weighted = 0;
        long games = 0;
        for (LolalyticsBuild.ItemSlot slot : lateSlots(b)) {
            for (LolalyticsBuild.Entry e : slot.entries()) {
                if (e.minute() > 0) {
                    weighted += (long) e.minute() * e.games();
                    games += e.games();
                }
            }
        }
        return games == 0 ? null : (int) Math.round((double) weighted / games);
    }

    private static final class Totals {
        private int games;
        private double wins;
        private double expectedWins;
        private final List<SlotGames> perSlot = new ArrayList<>();

        void add(int slot, LolalyticsBuild.Entry entry, double slotAverage) {
            games += entry.games();
            wins += entry.winRate() * entry.games();
            expectedWins += slotAverage * entry.games();
            perSlot.add(new SlotGames(slot, entry.games()));
        }

        Line line(int item, int championGames) {
            return new Line(item, wins / games, championGames == 0 ? 0 : (double) games / championGames, games,
                    (wins - expectedWins) / games, perSlot);
        }
    }
}
