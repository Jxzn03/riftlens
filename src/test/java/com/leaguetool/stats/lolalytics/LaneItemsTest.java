package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.Entry;
import com.leaguetool.data.lolalytics.LolalyticsBuild.ItemSlot;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LaneItemsTest {

    private static final int STEELCAPS = 3047;
    private static final int MERCURYS = 3111;

    private static Entry item(int id, int games) {
        return new Entry(String.valueOf(id), 0.5, 0, games);
    }

    private static LolalyticsBuild build(int games, List<Entry> boots, ItemSlot... slots) {
        return new LolalyticsBuild(games, 0.5, 0.1, 0.1, List.of(), List.of(), boots,
                new LolalyticsBuild.Runes(Map.of(), Map.of(), Map.of(), List.of()),
                new LolalyticsBuild.Skills(List.of(), List.of(), List.of()), List.of(), new LolalyticsPairs(Map.of()),
                new LolalyticsBuild.Damage(1, 1, 0), List.of(), List.of(slots));
    }

    private static final LolalyticsBuild GENERAL = build(100_000,
            List.of(item(1001, 90_000), item(MERCURYS, 50_000), item(STEELCAPS, 40_000)),
            new ItemSlot(1, List.of(item(6692, 70_000), item(3071, 20_000))),
            new ItemSlot(2, List.of(item(6692, 60_000), item(3071, 40_000), item(3161, 10_000))));

    @Test
    void theSameHabitsKeepTheStandardWithoutRepeatingAnItem() {
        LaneItems.Items items = LaneItems.of(GENERAL, GENERAL).orElseThrow();
        assertEquals(List.of(MERCURYS, 6692, 3071), items.build());
        assertTrue(items.added().isEmpty() && items.removed().isEmpty() && items.more().isEmpty());
    }

    @Test
    void aClearChangeOfHabitsReplacesTheStandardAndIsListed() {
        LolalyticsBuild matchup = build(2000, List.of(item(STEELCAPS, 1400), item(MERCURYS, 400)));
        LaneItems.Items items = LaneItems.of(GENERAL, matchup).orElseThrow();
        assertEquals(List.of(STEELCAPS, 6692, 3071), items.build());
        assertEquals(List.of(STEELCAPS), items.added());
        assertEquals(List.of(MERCURYS), items.removed());
        assertEquals(List.of(new LaneItems.More(STEELCAPS, 0.7, 0.4)), items.more());
    }

    @Test
    void aFewGamesChangeNothing() {
        LolalyticsBuild matchup = build(20, List.of(item(STEELCAPS, 11), item(MERCURYS, 8)));
        LaneItems.Items items = LaneItems.of(GENERAL, matchup).orElseThrow();
        assertEquals(MERCURYS, items.build().get(0));
        assertTrue(items.more().isEmpty());
    }

    @Test
    void withoutGamesInTheMatchupTheStandardStays() {
        assertEquals(List.of(MERCURYS, 6692, 3071), LaneItems.of(GENERAL, build(0, List.of())).orElseThrow().build());
    }

    @Test
    void withoutItemSlotsThereIsNoAdvice() {
        assertTrue(LaneItems.of(build(1000, List.of(item(STEELCAPS, 900))), GENERAL).isEmpty());
    }
}
