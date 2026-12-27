package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.data.wiki.WikiLeveling;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Passiven von Fähigkeiten, die Champion-Werte geben (Pantheon R, Mordekaiser E). Die Zahlen je Rang stehen in den
 * Wertezeilen des Wikis, hier steht nur, welche Zeile welchen Wert ändert. Der Nutzer wählt den Rang. Nicht erfasst
 * sind Grundfähigkeiten-Passiven (Innate) und Passiven ohne Wertezeile.
 */
public final class ChampionPassives {

    /**
     * Ein Regler.
     *
     * @param key Schlüssel in {@code passives=}
     * @param max höchster Wert
     */
    public record Info(String key, String label, int max) {
    }

    private record Def(String slot, String condition, Map<String, List<StatType>> rows) {
    }

    private static final List<StatType> ATTACK_SPEED = List.of(StatType.ATTACK_SPEED);
    private static final List<StatType> MOVE_SPEED_PERCENT = List.of(StatType.MOVE_SPEED_PERCENT);
    private static final Map<String, Def> DEFS = defs();

    private ChampionPassives() {
    }

    private static Map<String, Def> defs() {
        Map<String, Def> m = new LinkedHashMap<>();
        for (String champion : List.of("Pantheon", "Ambessa", "Zaahen")) {
            m.put(champion, new Def("R", "", Map.of("Armor Penetration", List.of(StatType.ARMOR_PENETRATION))));
        }
        m.put("Darius", new Def("E", "", Map.of("Armor Penetration", List.of(StatType.ARMOR_PENETRATION))));
        m.put("Mordekaiser", new Def("E", "",
                Map.of("Magic Penetration", List.of(StatType.MAGIC_PENETRATION_PERCENT))));
        m.put("Annie", new Def("R", "", Map.of("Magic Penetration", List.of(StatType.MAGIC_PENETRATION_PERCENT))));
        m.put("JarvanIV", new Def("E", "", Map.of("Bonus Attack Speed", ATTACK_SPEED)));
        m.put("KogMaw", new Def("Q", "", Map.of("Bonus Attack Speed", ATTACK_SPEED)));
        m.put("TwistedFate", new Def("E", "", Map.of("Bonus Attack Speed", ATTACK_SPEED)));
        m.put("Nocturne", new Def("W", "", Map.of("Bonus Attack Speed", ATTACK_SPEED)));
        m.put("Olaf", new Def("R", "", Map.of("Bonus Resistances", List.of(StatType.ARMOR, StatType.MAGIC_RESIST))));
        m.put("Malphite", new Def("W", "ohne Schild", Map.of("Bonus Armor", List.of(StatType.ARMOR_PERCENT))));
        m.put("Taric", new Def("W", "", Map.of("Bonus Armor", List.of(StatType.ARMOR_PERCENT))));
        m.put("Quinn", new Def("W", "nach Angriff auf Markiertes",
                Map.of("Bonus Attack Speed", ATTACK_SPEED, "Bonus Movement Speed", MOVE_SPEED_PERCENT)));
        m.put("Warwick", new Def("W", "gegen verwundete Ziele",
                Map.of("Bonus Attack Speed", ATTACK_SPEED, "Bonus Movement Speed", MOVE_SPEED_PERCENT)));
        m.put("Janna", new Def("W", "", Map.of("Bonus Movement Speed", MOVE_SPEED_PERCENT)));
        m.put("Teemo", new Def("W", "5 s ohne Schaden", Map.of("Bonus Movement Speed", MOVE_SPEED_PERCENT)));
        m.put("MissFortune", new Def("W", "4 s ohne Schaden",
                Map.of("Bonus Movement Speed", List.of(StatType.MOVE_SPEED))));
        m.put("DrMundo", new Def("E", "", Map.of("Bonus Attack Damage", List.of(StatType.AD_PER_MAX_HEALTH))));
        m.put("Tryndamere", new Def("Q", "bei maximal fehlendem Leben",
                Map.of("Maximum Bonus Attack Damage", List.of(StatType.ATTACK_DAMAGE))));
        return Map.copyOf(m);
    }

    /** {@code true}, wenn für den Champion eine Passive erfasst ist. */
    public static boolean has(String champion) {
        return DEFS.containsKey(champion);
    }

    public static Optional<Info> info(String champion, List<WikiAbility> abilities) {
        Def def = DEFS.get(champion);
        if (def == null) {
            return Optional.empty();
        }
        for (WikiAbility a : abilities) {
            int max = a.slot().name().equals(def.slot()) ? a.levelings().stream()
                    .filter(l -> def.rows().containsKey(l.label())).mapToInt(l -> l.valuesPerRank().size())
                    .max().orElse(0) : 0;
            if (max > 0) {
                String condition = def.condition().isEmpty() ? "" : ", " + def.condition();
                return Optional.of(new Info("R", "Passive " + def.slot() + " (" + a.name() + condition + "), Rang", max));
            }
        }
        return Optional.empty();
    }

    /** Werte der Passive auf diesem Rang; Rang 0 gibt nichts. */
    public static StatBlock stats(String champion, List<WikiAbility> abilities, int rank) {
        Def def = DEFS.get(champion);
        StatBlock result = StatBlock.EMPTY;
        if (def == null || rank <= 0) {
            return result;
        }
        for (WikiAbility a : abilities) {
            if (!a.slot().name().equals(def.slot())) {
                continue;
            }
            for (WikiLeveling l : a.levelings()) {
                List<StatType> types = def.rows().get(l.label());
                if (types == null || l.valuesPerRank().isEmpty()) {
                    continue;
                }
                double value = l.valuesPerRank().get(Math.min(rank, l.valuesPerRank().size()) - 1);
                for (StatType type : types) {
                    result = result.plus(StatBlock.of(type, value));
                }
            }
            // Gleichnamige Fähigkeiten eines Platzes (Formen) nicht doppelt zählen.
            if (!result.isEmpty()) {
                return result;
            }
        }
        return result;
    }
}
