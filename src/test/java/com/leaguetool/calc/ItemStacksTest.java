package com.leaguetool.calc;

import com.leaguetool.model.Item;
import com.leaguetool.model.ItemGold;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ItemStacksTest {

    private static final double EPS = 1e-9;

    @Test
    void gloryGivesAbilityPowerUpToTheMaximum() {
        StatBlock seal = ItemStacks.stats(List.of(item(1082)), Map.of(1082, 99));
        assertEquals(40, seal.get(StatType.ABILITY_POWER), EPS);
        assertEquals(0, seal.get(StatType.MOVE_SPEED_PERCENT), EPS);
    }

    @Test
    void mejaisAddsMoveSpeedFromTenStacks() {
        assertEquals(0, ItemStacks.stats(List.of(item(3041)), Map.of(3041, 9)).get(StatType.MOVE_SPEED_PERCENT), EPS);
        StatBlock full = ItemStacks.stats(List.of(item(3041), item(3041)), Map.of(3041, 25));
        assertEquals(125, full.get(StatType.ABILITY_POWER), EPS, "doppelt im Build zählt einmal");
        assertEquals(10, full.get(StatType.MOVE_SPEED_PERCENT), EPS);
    }

    @Test
    void stacksOfItemsOutsideTheBuildDoNothing() {
        assertEquals(StatBlock.EMPTY, ItemStacks.stats(List.of(item(1001)), Map.of(3041, 25, 1001, 5)));
    }

    private static Item item(int id) {
        return new Item(id, "Item " + id, "", "", new ItemGold(1, 1, 0, true), List.of(), Map.of(), List.of(), List.of(),
                Set.of(11), true, 1, "", false, "", 0);
    }
}
