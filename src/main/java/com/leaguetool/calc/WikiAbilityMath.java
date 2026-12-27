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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rechnet Wiki-Fähigkeiten mit den Werten eines Builds: Fähigkeitstempo, statische Abklingzeiten, Schadensvorschau. */
public final class WikiAbilityMath {

    private static final Pattern PER = Pattern.compile("(?i)per (\\d+) (.+)");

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

    /** @param champion Wiki-Name, damit Skalierungen wie „Ivern's AP“ als eigener Wert zählen */
    public static Preview preview(WikiLeveling l, FinalStats stats, String champion) {
        List<Double> previews = new ArrayList<>();
        boolean complete = true;
        if (!l.ratios().isEmpty()) {
            for (int rank = 0; rank < l.valuesPerRank().size(); rank++) {
                double value = l.valuesPerRank().get(rank);
                for (WikiRatio ratio : l.ratios()) {
                    // „5 % je 100 AP“: der Prozentwert wächst je 100 Punkte des Werts.
                    Matcher per = PER.matcher(ratio.stat());
                    boolean scaled = per.matches();
                    Optional<ScalingStat> stat = ScalingStat.parse(scaled ? per.group(2) : ratio.stat(), champion);
                    if (stat.isEmpty() || ratio.percentsPerRank().isEmpty()) {
                        complete = false;
                        continue;
                    }
                    double pct = ratio.percentsPerRank().get(Math.min(rank, ratio.percentsPerRank().size() - 1));
                    value += scaled ? pct * stat.get().valueFrom(stats) / Double.parseDouble(per.group(1))
                            : pct / 100.0 * stat.get().valueFrom(stats);
                }
                previews.add(value);
            }
        }
        return new Preview(previews, complete);
    }
}
