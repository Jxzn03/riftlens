package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.calc.BattleSim;
import com.leaguetool.calc.StatType;
import com.leaguetool.util.Json;
import com.leaguetool.util.Text;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Was jeder aktive Buff, Testwert und Stapel eines Setups gerade bringt: dieselbe Rechnung einmal ohne ihn, der
 * Unterschied steht als Text da. So gibt es keine zweite Formel, die von der Rechnung abweichen kann.
 */
final class BuffGains {

    /** Die Drachen in der Reihenfolge des Anfragefelds {@code drakes}. */
    private static final List<String> DRAKES = List.of("Infernal", "Mountain", "Ocean", "Cloud", "Hextech", "Chemtech");
    private static final int MAX_LINES = 6;
    /** Die Buffs stehen in der Oberfläche auf Englisch, die Werte-Tabelle führt deutsche Namen. */
    private static final Map<String, String> ENGLISH = Map.ofEntries(Map.entry("Leben", "HP"),
            Map.entry("Lebensreg. (5 s)", "HP Regen (5s)"), Map.entry("Ressource", "Resource"),
            Map.entry("Angriffsschaden", "AD"), Map.entry("Fähigkeitsstärke", "AP"),
            Map.entry("Angriffstempo", "Attack Speed"), Map.entry("Rüstung", "Armor"), Map.entry("Magieresistenz", "MR"),
            Map.entry("Reichweite", "Range"), Map.entry("Lauftempo", "MS"), Map.entry("Krit-Chance", "Crit Chance"),
            Map.entry("Tödlichkeit", "Lethality"), Map.entry("Rüstungsdurchdringung", "Armor Pen"),
            Map.entry("Magiedurchdringung", "Magic Pen"), Map.entry("Magiedurchdringung (%)", "Magic Pen %"),
            Map.entry("Lebensraub", "Life Steal"), Map.entry("Omnivampir", "Omnivamp"), Map.entry("Zähigkeit", "Tenacity"),
            Map.entry("Slow-Resistenz", "Slow Resist"));

    /** Stat-Schlüssel der Werte mit Goldpreis (wie bei den Items); die Oberfläche rechnet daraus den Goldwert. */
    private static final Map<String, StatType> GOLD_STATS = Map.ofEntries(Map.entry("Leben", StatType.HEALTH),
            Map.entry("Mana", StatType.MANA), Map.entry("Angriffsschaden", StatType.ATTACK_DAMAGE),
            Map.entry("Fähigkeitsstärke", StatType.ABILITY_POWER), Map.entry("Angriffstempo", StatType.ATTACK_SPEED),
            Map.entry("Rüstung", StatType.ARMOR), Map.entry("Magieresistenz", StatType.MAGIC_RESIST),
            Map.entry("Lauftempo", StatType.MOVE_SPEED), Map.entry("Ability Haste", StatType.ABILITY_HASTE),
            Map.entry("Krit-Chance", StatType.CRIT_CHANCE), Map.entry("Tödlichkeit", StatType.LETHALITY),
            Map.entry("Rüstungsdurchdringung", StatType.ARMOR_PENETRATION),
            Map.entry("Magiedurchdringung", StatType.MAGIC_PENETRATION),
            Map.entry("Magiedurchdringung (%)", StatType.MAGIC_PENETRATION_PERCENT),
            Map.entry("Lebensraub", StatType.LIFE_STEAL), Map.entry("Omnivampir", StatType.OMNIVAMP),
            Map.entry("Zähigkeit", StatType.TENACITY));

    private BuffGains() {
    }

    /** Werte- und Effektzeilen einer Seite, wie die Antwort sie zeigt. */
    record Sheet(List<Map<String, Object>> values, List<Map<String, Object>> effects) {
    }

    interface Calculator {
        Sheet sheet(JsonNode setup) throws IOException;
    }

    /** Schlüssel wie in der Oberfläche: {@code baron}, {@code spell:ignite}, {@code drake:Ocean}, {@code stack:…}. */
    static Map<String, List<Map<String, Object>>> of(JsonNode setup, Sheet current, Calculator calculator) throws IOException {
        Map<String, Consumer<ObjectNode>> removals = removals(setup);
        Map<String, List<Map<String, Object>>> gains = new LinkedHashMap<>();
        for (var removal : removals.entrySet()) {
            ObjectNode without = setup.deepCopy();
            removal.getValue().accept(without);
            gains.put(removal.getKey(), difference(current, calculator.sheet(without)));
        }
        return gains;
    }

    /** Dasselbe Setup ohne den Eintrag {@code key}, wie es für seinen Unterschied gerechnet wird. */
    static JsonNode without(JsonNode setup, String key) {
        ObjectNode changed = setup.deepCopy();
        removals(setup).get(key).accept(changed);
        return changed;
    }

    private static Map<String, Consumer<ObjectNode>> removals(JsonNode setup) {
        Map<String, Consumer<ObjectNode>> removals = new LinkedHashMap<>();
        for (String buff : List.of("baron", "elder", "champStacks")) {
            if (setup.path(buff).asInt(0) > 0) {
                removals.put(buff, s -> s.put(buff, 0));
            }
        }
        setup.path("spells").forEach(spell -> removals.put("spell:" + spell.asText(), s -> {
            ArrayNode kept = s.putArray("spells");
            setup.path("spells").forEach(other -> {
                if (!other.asText().equals(spell.asText())) {
                    kept.add(other.asText());
                }
            });
        }));
        for (int i = 0; i < DRAKES.size(); i++) {
            int index = i;
            if (setup.path("drakes").path(i).asInt(0) > 0) {
                removals.put("drake:" + DRAKES.get(i), s -> ((ArrayNode) s.get("drakes")).set(index, s.numberNode(0)));
            }
        }
        for (var group : Map.of("extra", "extra:", "stacks", "stack:", "passives", "passive:").entrySet()) {
            setup.path(group.getKey()).fields().forEachRemaining(entry -> {
                if (entry.getValue().asInt(0) > 0) {
                    removals.put(group.getValue() + entry.getKey(),
                            s -> ((ObjectNode) s.get(group.getKey())).remove(entry.getKey()));
                }
            });
        }
        // Runen und Items nach Leben: „aus“ ist eine 0, ohne Eintrag rechnen sie wieder von selbst.
        for (int key : BattleSim.healthStacks(100, 100).keySet()) {
            String id = String.valueOf(key);
            JsonNode own = setup.path("stacks").path(id);
            if (contains(setup.path(key < 2000 || key > 3000 ? "runes" : "items"), id)
                    && (own.isMissingNode() || own.asInt() > 0)) {
                removals.put("stack:" + id, s -> (s.get("stacks") instanceof ObjectNode stacks
                        ? stacks : s.putObject("stacks")).put(id, 0));
            }
        }
        return removals;
    }

    private static boolean contains(JsonNode list, String id) {
        for (JsonNode value : list) {
            if (value.asText().equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** Zuerst geänderte Werte und neue Effekte; nur wenn es keine gibt, die geänderten Effekte. */
    private static List<Map<String, Object>> difference(Sheet with, Sheet without) {
        List<Map<String, Object>> lines = new ArrayList<>();
        Map<String, Map<String, Object>> before = without.values().stream()
                .collect(Collectors.toMap(r -> (String) r.get("label"), r -> r));
        for (Map<String, Object> row : with.values()) {
            String label = (String) row.get("label");
            Map<String, Object> old = before.get(label);
            if (old == null || label.startsWith("Eff. Leben")) {
                continue;
            }
            double scale = label.equals("Angriffstempo") ? 1000 : 10;
            double change = Math.round(((double) row.get("value") - (double) old.get("value")) * scale) / scale;
            if (change != 0) {
                String unit = ((String) row.get("total")).endsWith(" %") ? " %" : "";
                Map<String, Object> line = Json.obj("text",
                        (change > 0 ? "+" : "") + Text.num(change) + unit + " " + ENGLISH.getOrDefault(label, label));
                StatType stat = GOLD_STATS.get(label);
                if (stat != null) {
                    line.put("stat", stat.name());
                    // Angriffstempo hat seinen Goldpreis je Prozent Bonus, nicht je Angriff pro Sekunde.
                    line.put("amount", stat == StatType.ATTACK_SPEED
                            ? (double) row.get("bonusPercent") - (double) old.get("bonusPercent") : change);
                }
                lines.add(line);
            }
        }
        Map<Object, Object> old = new LinkedHashMap<>();
        without.effects().forEach(r -> old.put(r.get("label"), r.get("total")));
        List<Map<String, Object>> changed = new ArrayList<>();
        for (Map<String, Object> row : with.effects()) {
            Object previous = old.get(row.get("label"));
            if (previous == null) {
                lines.add(Json.obj("text", row.get("label") + ": " + english(row.get("total"))));
            } else if (!previous.equals(row.get("total"))) {
                changed.add(Json.obj("text",
                        row.get("label") + ": " + english(previous) + " → " + english(row.get("total"))));
            }
        }
        List<Map<String, Object>> result = lines.isEmpty() ? changed : lines;
        return result.subList(0, Math.min(MAX_LINES, result.size()));
    }

    /** Schadensart hinter der Zahl, siehe {@code BuildDto.hitRows}. */
    private static String english(Object total) {
        return String.valueOf(total).replace(" absolut", " True DMG").replace(" physisch", " physical")
                .replace(" magisch", " magic").replace(" vom Schaden", " of damage");
    }
}
