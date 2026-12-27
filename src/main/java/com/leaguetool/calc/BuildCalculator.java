package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.model.Item;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Summiert Werte und Kosten von bis zu sieben Items. */
public final class BuildCalculator {

    private static final int WORLD_ATLAS = 3865;

    /** Maximale Anzahl Items in einem Build: 6 Inventarplätze ohne Trinket, beim ADC dazu der Boots-Platz. */
    public static final int MAX_ITEMS = 7;

    private record PassiveKey(String passive, StatType type) {
    }

    private BuildCalculator() {
    }

    /**
     * Summe der Item-Werte (über {@link ItemStatParser}) und der Gesamtkosten, dazu die immer aktiven
     * Passiven aus {@link ItemPassives}. Doppelte Items zählen doppelt; gleichnamige Passiven sind einzigartig
     * und zählen je Wert nur mit dem stärksten, verschieden benannte addieren sich. Andere Passiven und
     * Effekte werden nicht berücksichtigt.
     *
     * @throws IllegalArgumentException bei mehr als {@link #MAX_ITEMS} Items
     */
    public static BuildTotals totals(List<Item> items) {
        Objects.requireNonNull(items, "items");
        if (items.size() > MAX_ITEMS) {
            throw new IllegalArgumentException(
                    "Höchstens " + MAX_ITEMS + " Items erlaubt, erhalten: " + items.size());
        }
        StatBlock stats = StatBlock.EMPTY;
        int gold = 0;
        List<String> unparsed = new ArrayList<>();
        Map<PassiveKey, ItemPassive> strongest = new LinkedHashMap<>();
        for (Item item : items) {
            Objects.requireNonNull(item, "item");
            ParsedItemStats parsed = ItemStatParser.parse(item);
            stats = stats.plus(parsed.stats());
            // World Atlas hat in Data Dragon (16.24.1) keine Werte, das Wiki nennt sie.
            if (item.id() == WORLD_ATLAS && parsed.stats().get(StatType.HEALTH_REGEN) == 0) {
                stats = stats.plus(StatBlock.of(StatType.HEALTH_REGEN, WikiValues.get(WikiValues.Value.WORLD_ATLAS_HP5)))
                        .plus(StatBlock.of(StatType.MANA_REGEN, WikiValues.get(WikiValues.Value.WORLD_ATLAS_MP5)));
            }
            for (ItemPassive passive : ItemPassives.of(item.id())) {
                strongest.merge(new PassiveKey(passive.passive(), passive.type()), passive,
                        (a, b) -> a.value() >= b.value() ? a : b);
            }
            gold += item.gold().total();
            for (String u : parsed.unparsed()) {
                unparsed.add(item.name() + ": " + u);
            }
        }
        for (ItemPassive passive : strongest.values()) {
            stats = stats.plus(StatBlock.of(passive.type(), passive.value()));
        }
        return new BuildTotals(stats, gold, unparsed, items.size());
    }
}
