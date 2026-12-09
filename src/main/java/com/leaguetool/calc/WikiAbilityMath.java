package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.data.wiki.WikiLeveling;
import com.leaguetool.data.wiki.WikiRatio;
import com.leaguetool.model.AbilitySlot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Rechnet Wiki-Fähigkeiten mit den Werten eines Builds: Fähigkeitstempo, statische Abklingzeiten, Schadensvorschau. */
public final class WikiAbilityMath {

    private WikiAbilityMath() {
    }

    /**
     * @param values   Wert je Rang mit den Skalierungen; leer ohne Skalierung
     * @param complete {@code false}, wenn eine Skalierung nicht gerechnet werden konnte
     */
    public record Preview(List<Double> values, boolean complete) {
    }

    /** Fähigkeitstempo des Builds je Slot, inklusive der Boni nur für bestimmte Fähigkeiten (gekappt auf 500). */
    public static Map<String, Double> hasteBySlot(List<WikiAbility> abilities, FinalStats stats) {
        Map<String, Double> haste = new LinkedHashMap<>();
        for (AbilitySlot slot : AbilitySlot.values()) {
            boolean immobilizes = abilities.stream().anyMatch(a -> a.slot() == slot && a.immobilizes());
            haste.put(slot.name(), stats.abilityHaste(slot, immobilizes));
        }
        return haste;
    }

    /**
     * Slots, deren Abklingzeit laut Wiki statisch ist (alle Wiki-Fähigkeiten des Slots nur mit {@code static}). Haste
     * verringert sie nicht.
     */
    public static List<String> staticCooldownSlots(List<WikiAbility> abilities) {
        List<String> slots = new ArrayList<>();
        for (AbilitySlot slot : AbilitySlot.values()) {
            List<WikiAbility> inSlot = abilities.stream().filter(a -> a.slot() == slot).toList();
            if (!inSlot.isEmpty() && inSlot.stream().allMatch(WikiAbility::staticCooldown)) {
                slots.add(slot.name());
            }
        }
        return slots;
    }

    public static Preview preview(WikiLeveling l, FinalStats stats) {
        List<Double> previews = new ArrayList<>();
        boolean complete = true;
        if (!l.ratios().isEmpty()) {
            for (int rank = 0; rank < l.valuesPerRank().size(); rank++) {
                double value = l.valuesPerRank().get(rank);
                for (WikiRatio ratio : l.ratios()) {
                    Optional<ScalingStat> stat = ScalingStat.parse(ratio.stat());
                    if (stat.isEmpty() || ratio.percentsPerRank().isEmpty()) {
                        complete = false;
                        continue;
                    }
                    double pct = ratio.percentsPerRank().get(Math.min(rank, ratio.percentsPerRank().size() - 1));
                    value += pct / 100.0 * stat.get().valueFrom(stats);
                }
                previews.add(value);
            }
        }
        return new Preview(previews, complete);
    }
}
