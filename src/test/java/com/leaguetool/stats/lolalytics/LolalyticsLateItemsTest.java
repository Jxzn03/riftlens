package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsPairs;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LolalyticsLateItemsTest {

    private static LolalyticsBuild withSlots(LolalyticsBuild.ItemSlot... slots) {
        return new LolalyticsBuild(CHAMPION_GAMES, 0.5, 0.1, 0.1, List.of(), List.of(), List.of(),
                new LolalyticsBuild.Runes(java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), List.of()),
                new LolalyticsBuild.Skills(List.of(), List.of(), List.of()), List.of(),
                new LolalyticsPairs(java.util.Map.of()), null, List.of(), List.of(slots));
    }

    private static LolalyticsBuild.Entry timed(int item, int games, int minute) {
        return new LolalyticsBuild.Entry(String.valueOf(item), 0.5, 0, games, minute);
    }

    @Test
    void averageMinuteWeighsLateSlotsByGames() {
        LolalyticsBuild b = withSlots(slot(2, timed(9, 5000, 10)), slot(3, timed(1, 300, 20)), slot(4, timed(2, 100, 24), timed(3, 50, 0)));
        assertEquals(List.of(3, 4), LolalyticsLateItems.lateSlots(b).stream().map(LolalyticsBuild.ItemSlot::slot).toList());
        assertEquals(21, LolalyticsLateItems.averageMinute(b), "(300·20 + 100·24) / 400; Platz 2 und Minute 0 zählen nicht");
    }

    @Test
    void averageMinuteIsMissingWithoutTimes() {
        assertNull(LolalyticsLateItems.averageMinute(withSlots(slot(3, timed(1, 300, 0)))));
    }

    private static final int CHAMPION_GAMES = 10_000;

    private static LolalyticsBuild.Entry entry(int item, double winRate, int games) {
        return new LolalyticsBuild.Entry(String.valueOf(item), winRate, 0, games);
    }

    private static LolalyticsBuild.ItemSlot slot(int slot, LolalyticsBuild.Entry... entries) {
        return new LolalyticsBuild.ItemSlot(slot, List.of(entries));
    }

    private static List<LolalyticsLateItems.Line> merge(List<LolalyticsBuild.ItemSlot> slots) {
        return LolalyticsLateItems.of(slots, List.of(), 100, 10, CHAMPION_GAMES);
    }

    @Test
    void sumsGamesAndWeightsTheWinRateAcrossAllSlots() {
        LolalyticsLateItems.Line line = merge(List.of(
                slot(3, entry(1, 0.50, 1000)),
                slot(4, entry(1, 0.60, 500)),
                slot(5, entry(1, 0.70, 500)))).get(0);

        assertEquals(2000, line.games());
        assertEquals((500 + 300 + 350) / 2000.0, line.winRate(), 1e-12);
        assertEquals(0.2, line.pickRate(), 1e-12);
        assertEquals(List.of(new LolalyticsLateItems.SlotGames(3, 1000), new LolalyticsLateItems.SlotGames(4, 500),
                new LolalyticsLateItems.SlotGames(5, 500)), line.slots());
    }

    @Test
    void anItemInSeveralSlotsCanOvertakeTheTopOfOneSlot() {
        List<LolalyticsLateItems.Line> lines = merge(List.of(
                slot(3, entry(1, 0.5, 1000), entry(2, 0.5, 800)),
                slot(4, entry(2, 0.5, 400))));

        assertEquals(List.of(2, 1), lines.stream().map(LolalyticsLateItems.Line::item).toList());
    }

    @Test
    void slotsWithoutTheItemAreNotListed() {
        assertEquals(List.of(new LolalyticsLateItems.SlotGames(4, 300)),
                merge(List.of(slot(3), slot(4, entry(1, 0.5, 300)), slot(5))).get(0).slots());
    }

    @Test
    void theMinimumCountsAllSlotsTogether() {
        List<LolalyticsLateItems.Line> lines = merge(List.of(
                slot(3, entry(1, 0.5, 60), entry(2, 0.5, 99)),
                slot(4, entry(1, 0.5, 40))));

        assertEquals(List.of(1), lines.stream().map(LolalyticsLateItems.Line::item).toList());
    }

    @Test
    void excludedItemsAndUnknownKeysAreDropped() {
        LolalyticsBuild.ItemSlot slots = slot(3, entry(1, 0.5, 500), entry(2, 0.5, 400), new LolalyticsBuild.Entry("x", 0.5, 0, 900));

        assertEquals(List.of(2), LolalyticsLateItems.of(List.of(slots), List.of(1), 100, 10, CHAMPION_GAMES).stream()
                .map(LolalyticsLateItems.Line::item).toList());
    }

    @Test
    void theLimitKeepsTheMostFrequentItems() {
        List<LolalyticsLateItems.Line> lines = LolalyticsLateItems.of(List.of(
                slot(3, entry(1, 0.5, 300), entry(2, 0.5, 500), entry(3, 0.5, 400))), List.of(), 100, 2, CHAMPION_GAMES);

        assertEquals(List.of(2, 3), lines.stream().map(LolalyticsLateItems.Line::item).toList());
    }

    @Test
    void noSlotsGiveNoLines() {
        assertTrue(merge(List.of()).isEmpty());
        assertTrue(merge(List.of(slot(3), slot(4), slot(5))).isEmpty());
    }

    @Test
    void noChampionGamesDoNotDivideByZero() {
        assertEquals(0, LolalyticsLateItems.of(List.of(slot(3, entry(1, 0.5, 200))), List.of(), 100, 10, 0).get(0).pickRate());
    }

    private static List<Integer> items(List<LolalyticsLateItems.Line> lines) {
        return lines.stream().map(LolalyticsLateItems.Line::item).toList();
    }

    @Test
    void liftComparesWithTheAverageOfTheSameSlots() {
        List<LolalyticsLateItems.Line> lines = merge(List.of(
                slot(3, entry(1, 0.50, 1000), entry(2, 0.60, 1000)),
                slot(4, entry(1, 0.70, 1000), entry(3, 0.70, 1000))));

        assertEquals(List.of(1, 2, 3), items(lines));
        assertEquals(-0.025, lines.get(0).lift(), 1e-9, "Platz 3: 5 Punkte unter 55 %, Platz 4: genau im Schnitt");
        assertEquals(0.05, lines.get(1).lift(), 1e-9);
        assertEquals(0, lines.get(2).lift(), 1e-9, "70 % sind auf Platz 4 normal");
    }

    @Test
    void snowballingItemsDoNotRaiseTheAverage() {
        List<LolalyticsLateItems.Line> lines = merge(List.of(
                slot(3, entry(1, 0.50, 3000), entry(2, 0.54, 1000), entry(3041, 0.80, 2000))));

        assertEquals(List.of(1, 3041, 2), items(lines));
        assertEquals(0.03, lines.get(2).lift(), 1e-9, "Schnitt ohne Mejai's 51 %, mit Mejai's wären es 60,7 %");
    }

    @Test
    void rareStrongItemsNeedGamesAndAClearLeadAndAreNotSnowballing() {
        LolalyticsLateItems.Selection s = LolalyticsLateItems.select(List.of(slot(3,
                entry(1, 0.56, 50_000), entry(2, 0.55, 40_000),
                entry(3, 0.60, 5000), entry(4, 0.57, 4000), entry(5, 0.62, 3000), entry(3041, 0.80, 1000),
                entry(6, 0.60, 400), entry(7, 0.80, 299))), List.of(), 100, 2, 4, CHAMPION_GAMES);

        assertEquals(List.of(1, 2), items(s.frequent()));
        assertEquals(List.of(5, 3), items(s.rareStrong()),
                "4: Vorsprung zu klein; 3041: Snowballing; 6: zu unsicher; 7: unter 300 Spielen");
        assertEquals(List.of(5), items(LolalyticsLateItems.select(List.of(slot(3,
                entry(1, 0.56, 50_000), entry(2, 0.55, 40_000), entry(3, 0.60, 5000), entry(5, 0.62, 3000))),
                List.of(), 100, 2, 1, CHAMPION_GAMES).rareStrong()), "höchstens so viele wie verlangt, stärkste zuerst");
    }
}
