package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class LolalyticsReportTest {

    /** Champion mit 100 000 Spielen: Counters ab 500 Spielen je Matchup, Blind-Pick erst ab 1000. */
    private static LolalyticsReport report(int gamesPerMatchup) {
        Map<Integer, LolalyticsPairs.Stat> rows = new HashMap<>();
        IntStream.rangeClosed(1, 10).forEach(i -> rows.put(i,
                new LolalyticsPairs.Stat(0.48 + i / 500.0, gamesPerMatchup, 0.01 * (i - 5), 0.01 * (i - 5))));
        LolalyticsBuild build = new LolalyticsBuild(100_000, 0.5, 0.1, 0.05, List.of(), List.of(), List.of(),
                new LolalyticsBuild.Runes(Map.of(), Map.of(), Map.of(), List.of()),
                new LolalyticsBuild.Skills(List.of(), List.of(), List.of()), List.of(),
                new LolalyticsPairs(Map.of("top", rows)), new LolalyticsBuild.Damage(0, 0, 0), List.of(), List.of());
        return LolalyticsReport.of(build, new GameData("16.22.1", false, List.of(), List.of(), List.of(), List.of()), "top");
    }

    @Test
    void blindPickNeedsMoreGamesPerMatchupThanTheCounters() {
        LolalyticsReport few = report(700);
        assertEquals(10, few.matchups().counters().delta().size());
        assertNull(few.matchups().blind(), "unter der Grenze der Ranglisten");
        assertNotNull(report(1000).matchups().blind());
    }

    private static LolalyticsBuild.Entry entry(String key, double winRate, int games) {
        return new LolalyticsBuild.Entry(key, winRate, 0, games);
    }

    /** Erstes Item 1 (50 000 Spiele, Grenze 1000), danach 2 (häufig), 3 (selten, in den Builds kaum erfasst) oder 4. */
    private static LolalyticsReport.Combos combosOfItem1(LolalyticsBuild.ItemSlot... moreSlots) {
        List<LolalyticsBuild.ItemSlot> slots = new ArrayList<>(List.of(
                new LolalyticsBuild.ItemSlot(1, List.of(entry("1", 0.5, 50_000), entry("5", 0.5, 20_000)))));
        slots.addAll(List.of(moreSlots));
        LolalyticsBuild build = new LolalyticsBuild(100_000, 0.5, 0.1, 0.05, List.of(),
                List.of(entry("5_6_7", 0.60, 15_000), entry("1_2_7", 0.52, 20_000), entry("1_3_7", 0.58, 500),
                        entry("1_4_7", 0.58, 500), entry("1_8_7", 0.58, 250)), List.of(),
                new LolalyticsBuild.Runes(Map.of(), Map.of(), Map.of(), List.of()),
                new LolalyticsBuild.Skills(List.of(), List.of(), List.of()), List.of(),
                new LolalyticsPairs(Map.of()), new LolalyticsBuild.Damage(0, 0, 0), List.of(), slots);
        return LolalyticsReport.of(build, new GameData("16.22.1", false, List.of(), List.of(), List.of(), List.of()), "top")
                .items().combos().get(1);
    }

    private static List<Integer> aboveMin(LolalyticsReport.Combos combos) {
        return combos.second().rows().stream().filter(row -> !row.belowMin()).map(row -> row.line().key()).toList();
    }

    @Test
    void secondItemsAreJudgedByTheirGamesOnTheItemSlot() {
        LolalyticsReport.Combos combos = combosOfItem1(new LolalyticsBuild.ItemSlot(2, List.of(entry("2", 0.52, 22_000),
                entry("3", 0.58, 1500), entry("4", 0.58, 600), entry("8", 0.58, 5000))));

        assertEquals(List.of(3, 2), aboveMin(combos), "3: 500 × 1500/500 über 1000; 4: 600 darunter; 8: nur 250 gemessen");
        assertEquals(500, combos.second().rows().get(0).line().games(), "angezeigt werden die gemessenen Spiele");
        assertEquals(List.of(2), aboveMin(combosOfItem1()), "ohne Liste für Platz 2 keine Hochrechnung");
    }

    @Test
    void lateItemsOfAFirstItemLeaveOutOnlyThatItem() {
        LolalyticsReport.Combos combos = combosOfItem1(new LolalyticsBuild.ItemSlot(3, List.of(entry("1", 0.6, 900),
                entry("2", 0.6, 800), entry("5", 0.6, 700), entry("6", 0.6, 600), entry("9", 0.6, 500))));

        assertEquals(List.of(2, 5, 6, 9), combos.lateItems().frequent().stream().map(LolalyticsLateItems.Line::item).toList(),
                "1 ist gewählt; 2 ist zweites Item des Builds, wird aber auch später gekauft");
    }
}
