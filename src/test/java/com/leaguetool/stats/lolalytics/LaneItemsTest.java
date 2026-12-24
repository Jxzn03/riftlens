package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.Entry;
import com.leaguetool.data.lolalytics.LolalyticsBuild.ItemSlot;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import com.leaguetool.model.Role;
import com.leaguetool.stats.ItemContext;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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

    private static final int SORAKA = 16;
    private static final int LANE = 238;
    private static final int JINX = 222;
    private static final int MORTAL = 3033;
    private static final int DOMINIK = 3036;
    /** Soraka hebt Mortal Reminder stark, Lord Dominik's und Mortal Reminder schließen sich aus. */
    private static final ItemContext CONTEXT = context("""
            {"items":{"3033":{"lane":{},"enemy":{"16":1.5},"ally":{"99":0.5}}},"alias":{},"exclusive":[[3033,3036]],"situational":{"3033":{"BOTTOM":[222]}}}""");
    private static final ItemContext.Teams OPEN = new ItemContext.Teams(JINX, Role.BOTTOM, LANE, Set.of(), Set.of());

    private static ItemContext context(String json) {
        try {
            return ItemContext.of(Json.MAPPER.readTree(json));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Optional<LaneItems.Items> items(LolalyticsBuild matchup) {
        return LaneItems.of(GENERAL, matchup, CONTEXT, OPEN);
    }

    private static LolalyticsBuild marksman(int dominik, int mortal) {
        return build(10_000, List.of(item(3006, 9000)), new ItemSlot(1, List.of(item(3031, 8000))),
                new ItemSlot(2, List.of(item(DOMINIK, dominik), item(MORTAL, mortal))), new ItemSlot(3, List.of(item(3072, 2000), item(MORTAL, 500))));
    }

    @Test
    void theDraftReplacesAnItemOnceItIsClearlyMoreLikely() {
        LolalyticsBuild general = marksman(3000, 1500);
        LaneItems.Items open = LaneItems.of(general, build(0, List.of()), CONTEXT, OPEN).orElseThrow();
        assertEquals(List.of(3006, 3031, DOMINIK, 3072), open.build());
        assertTrue(open.team().isEmpty());

        ItemContext.Teams soraka = new ItemContext.Teams(JINX, Role.BOTTOM, LANE, Set.of(SORAKA), Set.of());
        LaneItems.Items items = LaneItems.of(general, build(0, List.of()), CONTEXT, soraka).orElseThrow();
        assertEquals(List.of(3006, 3031, MORTAL, 3072), items.build());
        assertEquals(List.of(MORTAL), items.added());
        assertEquals(List.of(DOMINIK), items.removed());
    }

    @Test
    void anItemRaisedByTheDraftReplacesTheLeastLikelyOneAndNamesTheEnemies() {
        ItemContext.Teams soraka = new ItemContext.Teams(JINX, Role.BOTTOM, LANE, Set.of(SORAKA), Set.of());
        LolalyticsBuild general = build(10_000, List.of(item(3006, 1000)), new ItemSlot(1, List.of(item(3031, 8000))),
                new ItemSlot(2, List.of(item(3094, 6000), item(MORTAL, 500))), new ItemSlot(3, List.of(item(3072, 2000), item(MORTAL, 500))));
        LaneItems.Items items = LaneItems.of(general, build(0, List.of()), CONTEXT, soraka).orElseThrow();
        // 3006 ist seltener, aber Boots; 3072 (20 %) fällt für Mortal Reminder (33 %) weg.
        assertEquals(List.of(3006, 3031, 3094, MORTAL), items.build());
        assertEquals(List.of(3072), items.removed());
        LaneItems.Fit fit = items.team().get(0);
        assertEquals(MORTAL, fit.item());
        assertEquals(List.of(SORAKA), fit.because());
        assertEquals(0.1, fit.usual(), 1e-9);
        assertEquals(0.332, fit.share(), 0.001);
    }

    @Test
    void theBuildStaysWhenItsItemsAreMoreLikelyOrTheAlternativeIsHardlyEverBought() {
        ItemContext.Teams soraka = new ItemContext.Teams(JINX, Role.BOTTOM, LANE, Set.of(SORAKA), Set.of());
        LolalyticsBuild settled = build(10_000, List.of(), new ItemSlot(1, List.of(item(3031, 8000))),
                new ItemSlot(2, List.of(item(3094, 6000), item(MORTAL, 1000))));
        assertEquals(List.of(3031, 3094), LaneItems.of(settled, build(0, List.of()), CONTEXT, soraka).orElseThrow().build());

        LolalyticsBuild rare = build(10_000, List.of(), new ItemSlot(1, List.of(item(3031, 8000))),
                new ItemSlot(2, List.of(item(3072, 700), item(MORTAL, 100))));
        assertEquals(List.of(3031, 3072), LaneItems.of(rare, build(0, List.of()), CONTEXT, soraka).orElseThrow().build());
    }

    @Test
    void aRareItemIsOnlyHintedAtForChampionsThatReallyBuyIt() {
        LolalyticsBuild general = build(10_000, List.of(), new ItemSlot(1, List.of(item(3031, 8000))),
                new ItemSlot(2, List.of(item(3072, 3000), item(MORTAL, 150))));
        LaneItems.Items items = LaneItems.of(general, build(0, List.of()), CONTEXT, new ItemContext.Teams(JINX, Role.BOTTOM, LANE, Set.of(SORAKA), Set.of())).orElseThrow();
        assertEquals(List.of(3031, 3072), items.build());
        LaneItems.Fit hint = items.situational().get(0);
        assertEquals(MORTAL, hint.item());
        assertEquals(List.of(SORAKA), hint.because());
        assertEquals(0.064, hint.share(), 0.001);

        ItemContext.Teams otherRole = new ItemContext.Teams(JINX, Role.MIDDLE, LANE, Set.of(SORAKA), Set.of());
        assertTrue(LaneItems.of(general, build(0, List.of()), CONTEXT, otherRole).orElseThrow().situational().isEmpty());
        assertTrue(LaneItems.of(general, build(0, List.of()), CONTEXT, OPEN).orElseThrow().situational().isEmpty());
    }

    /** Was sich ausschließt, steht nie nebeneinander: Dann muss genau dieses Item weichen oder der Build bleibt. */
    @Test
    void anExcludedItemIsOnlySwappedForItsCounterpart() {
        ItemContext.Teams soraka = new ItemContext.Teams(JINX, Role.BOTTOM, LANE, Set.of(SORAKA), Set.of());
        LaneItems.Items items = LaneItems.of(marksman(6000, 500), build(0, List.of()), CONTEXT, soraka).orElseThrow();
        assertEquals(List.of(3006, 3031, DOMINIK, 3072), items.build());
        assertTrue(items.team().isEmpty());
    }

    @Test
    void theSameHabitsKeepTheStandardWithoutRepeatingAnItem() {
        LaneItems.Items items = items(GENERAL).orElseThrow();
        assertEquals(List.of(MERCURYS, 6692, 3071), items.build());
        assertTrue(items.added().isEmpty() && items.removed().isEmpty() && items.more().isEmpty());
    }

    @Test
    void aClearChangeOfHabitsReplacesTheStandard() {
        LolalyticsBuild matchup = build(2000, List.of(item(STEELCAPS, 1400), item(MERCURYS, 400)));
        LaneItems.Items items = items(matchup).orElseThrow();
        assertEquals(List.of(STEELCAPS, 6692, 3071), items.build());
        assertEquals(List.of(STEELCAPS), items.added());
        assertEquals(List.of(MERCURYS), items.removed());
        assertTrue(items.more().isEmpty(), "steht schon im Build");
    }

    @Test
    void onlyItemsOutsideTheBuildAreListedAsBoughtMoreOften() {
        // Beide werden hier öfter gekauft: Mercury's Treads stehen im Build, Plated Steelcaps liegen weiter dahinter.
        LolalyticsBuild matchup = build(2000, List.of(item(MERCURYS, 1150), item(STEELCAPS, 1000)));
        LaneItems.Items items = items(matchup).orElseThrow();
        assertEquals(MERCURYS, items.build().get(0));
        assertEquals(List.of(new LaneItems.More(STEELCAPS, 0.5, 0.4)), items.more());
    }

    @Test
    void aFewGamesChangeNothing() {
        LolalyticsBuild matchup = build(20, List.of(item(STEELCAPS, 11), item(MERCURYS, 8)));
        LaneItems.Items items = items(matchup).orElseThrow();
        assertEquals(MERCURYS, items.build().get(0));
        assertTrue(items.more().isEmpty());
    }

    @Test
    void withoutGamesInTheMatchupTheStandardStays() {
        assertEquals(List.of(MERCURYS, 6692, 3071), items(build(0, List.of())).orElseThrow().build());
    }

    @Test
    void withoutItemSlotsThereIsNoAdvice() {
        assertTrue(LaneItems.of(build(1000, List.of(item(STEELCAPS, 900))), GENERAL, CONTEXT, OPEN).isEmpty());
    }
}
