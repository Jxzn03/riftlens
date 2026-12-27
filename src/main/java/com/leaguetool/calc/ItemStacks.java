package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.data.wiki.WikiValues.Value;
import com.leaguetool.model.Item;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Items, die Stapel sammeln: Der Nutzer wählt, wie viele zählen. Die Zahlen kommen aus dem Wiki ({@link WikiValues}, zugeordnet nach Item-ID
 * und damit unabhängig von der Sprache).
 */
public final class ItemStacks {

    /**
     * @param label      Beschriftung des Reglers
     * @param max        größte Stapelzahl
     * @param type       Wert, den jeder Stapel gibt
     * @param bonusType  zusätzlicher Wert ab {@code bonusAt} Stapeln ({@code null} = keiner)
     */
    public record Stacking(int itemId, String name, String label, int max, StatType type, double perStack,
                           StatType bonusType, double bonus, int bonusAt) {
    }

    /** Zahlen aus {@link WikiValues}, folgen damit dem Patch. */
    private static List<Stacking> all() {
        return List.of(
                new Stacking(1082, "Dark Seal", "Glory-Stacks", count(Value.DARK_SEAL_STACKS), StatType.ABILITY_POWER,
                        WikiValues.get(Value.DARK_SEAL_AP), null, 0, 0),
                new Stacking(3041, "Mejai's Soulstealer", "Glory-Stacks", count(Value.MEJAI_STACKS),
                        StatType.ABILITY_POWER, WikiValues.get(Value.MEJAI_AP), StatType.MOVE_SPEED_PERCENT,
                        WikiValues.get(Value.MEJAI_MOVE_SPEED), count(Value.MEJAI_MOVE_SPEED_AT)),
                // Eine Obergrenze nennt das Wiki nicht; 5 Ziele entsprechen einem ganzen Gegnerteam.
                new Stacking(2503, "Blackfire Torch", "brennende Champions und große Monster", 5,
                        StatType.ABILITY_POWER_AMP, WikiValues.get(Value.BLACKFIRE_AP_PERCENT), null, 0, 0),
                new Stacking(3032, "Yun Tal Wildarrows", "gesammelte Krit-Chance in %", count(Value.YUN_TAL_CRIT_CAP),
                        StatType.CRIT_CHANCE, 1, null, 0, 0),
                new Stacking(3071, "Black Cleaver", "Carve-Stacks auf dem Ziel", count(Value.CLEAVER_STACKS),
                        StatType.TARGET_ARMOR_REDUCTION, WikiValues.get(Value.CLEAVER_REDUCTION), null, 0, 0));
    }

    private static int count(Value value) {
        return (int) WikiValues.get(value);
    }

    private ItemStacks() {
    }

    /** Die stapelnden Items des Builds, jedes einmal. */
    public static List<Stacking> of(List<Item> build) {
        return build.stream().map(Item::id).distinct()
                .map(id -> all().stream().filter(s -> s.itemId() == id).findFirst().orElse(null))
                .filter(Objects::nonNull).toList();
    }

    /** Werte der Stapel; {@code stacks} je Item-ID, fehlend = 0. */
    public static StatBlock stats(List<Item> build, Map<Integer, Integer> stacks) {
        StatBlock block = StatBlock.EMPTY;
        for (Stacking s : of(build)) {
            int count = Math.max(0, Math.min(s.max(), stacks.getOrDefault(s.itemId(), 0)));
            if (count > 0) {
                block = block.plus(StatBlock.of(s.type(), count * s.perStack()));
                if (s.bonusType() != null && count >= s.bonusAt()) {
                    block = block.plus(StatBlock.of(s.bonusType(), s.bonus()));
                }
            }
        }
        return block;
    }
}
