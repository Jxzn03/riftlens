package com.leaguetool.model;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rune-Shard (nicht in {@code runesReforged.json} enthalten). IDs wie in Match-Daten ({@code perks.statPerks}).
 *
 * @param icon relativer Icon-Pfad wie bei {@link Rune}
 */
public record StatShard(int id, String name, String icon) {

    public static final List<StatShard> ALL = List.of(
            shard(5008, "Adaptive Force", "AdaptiveForce"),
            shard(5005, "Attack Speed", "AttackSpeed"),
            shard(5007, "Ability Haste", "CDRScaling"),
            shard(5010, "Move Speed", "MovementSpeed"),
            shard(5001, "Health Scaling", "HealthScaling"),
            shard(5011, "Health", "HealthPlus"),
            shard(5013, "Tenacity and Slow Resist", "Tenacity"),
            shard(5002, "Armor", "Armor"),
            shard(5003, "Magic Resist", "MagicRes"));

    private static StatShard shard(int id, String name, String iconName) {
        return new StatShard(id, name, "perk-images/StatMods/StatMods" + iconName + "Icon.png");
    }

    private static final Map<Integer, StatShard> BY_ID =
            ALL.stream().collect(Collectors.toUnmodifiableMap(StatShard::id, Function.identity()));

    public static Optional<StatShard> byId(int id) {
        return Optional.ofNullable(BY_ID.get(id));
    }

    public static String nameOf(int id) {
        return byId(id).map(StatShard::name).orElse("Shard " + id);
    }
}
