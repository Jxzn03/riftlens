package com.leaguetool.data.wiki;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Einzelne Zahlen, mit denen gerechnet wird, obwohl sie in keinem Wertefeld stehen. {@link WikiClient} liest sie bei
 * jedem Laden der Wiki-Module neu aus deren Rohtext, sie folgen also jedem Patch. Passt ein Muster nicht mehr, gilt
 * der hier hinterlegte Stand (Patch 16.24) und die Zahl wird in {@link #unconfirmed()} genannt.
 */
public final class WikiValues {

    public enum Value {
        WORLD_ATLAS_HP5("World Atlas", "\\[\"hp5\"\\]\\s*=\\s*N", 50),
        WORLD_ATLAS_MP5("World Atlas", "\\[\"mp5\"\\]\\s*=\\s*N", 25),
        IE_CRIT_DAMAGE("Infinity Edge", "\\[\"critdamage\"\\]\\s*=\\s*N", 30),
        DARK_SEAL_AP("Dark Seal", "every stack, gain \\{\\{as\\|N ability power", 4),
        DARK_SEAL_STACKS("Dark Seal", "maximum''' of N stacks", 10),
        MEJAI_AP("Mejai's Soulstealer", "every stack, gain \\{\\{as\\|N ability power", 5),
        MEJAI_STACKS("Mejai's Soulstealer", "maximum''' of N stacks", 25),
        MEJAI_MOVE_SPEED("Mejai's Soulstealer", "also gain \\{\\{as\\|N% '''bonus''' movement", 10),
        MEJAI_MOVE_SPEED_AT("Mejai's Soulstealer", "at least N stacks", 10),
        BLACKFIRE_AP_PERCENT("Blackfire Torch", "ability power\\}\\} by N%", 4),
        YUN_TAL_CRIT_CAP("Yun Tal Wildarrows", "capped at \\{\\{as\\|N% critical", 25),
        CLEAVER_REDUCTION("Black Cleaver", "N% armor reduction", 6),
        CLEAVER_STACKS("Black Cleaver", "stacking up to N times", 5),
        TRINITY_BASE_AD("Trinity Force", "deals \\{\\{as\\|N% '''base''' AD", 200),
        REAVER_BASE_AD("Essence Reaver", "deals \\{\\{as\\|N% '''base''' AD", 125),
        REAVER_PER_CRIT("Essence Reaver", "formula=N damage for every 1%", 0.5),
        DOMINIK_PERCENT("Lord Dominik's Regards", "formula=N% per \\d+ bonus health", 1),
        DOMINIK_HEALTH("Lord Dominik's Regards", "formula=\\d+% per N bonus health", 100),
        DOMINIK_CAP("Lord Dominik's Regards", "up to a maximum of N%", 15);

        private final String item;
        private final Pattern pattern;
        private final double fallback;

        Value(String item, String regex, double fallback) {
            this.item = item;
            this.pattern = Pattern.compile(regex.replace("N", "(\\d+(?:\\.\\d+)?)"));
            this.fallback = fallback;
        }
    }

    private static final Pattern CHAMPION = Pattern.compile("^ {2}\\[\"(.+)\"\\] = \\{");
    private static final Pattern CRIT_MOD = Pattern.compile("\\[\"crit_mod\"\\]\\s*=\\s*(\\d+(?:\\.\\d+)?)");

    private static final Pattern DESCRIPTION =
            Pattern.compile("\\[\"(?:description\\d*|consume)\"\\]\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*+)\"");

    private static volatile String items = "";
    private static final Map<String, String> TEXTS = new java.util.concurrent.ConcurrentHashMap<>();
    /** Abklingzeiten je Name, auch 0 für Namen ohne Item: Jede Suche läuft sonst durch das ganze Modul. */
    private static final Map<String, Double> COOLDOWNS = new java.util.concurrent.ConcurrentHashMap<>();
    static final int MAX_COOLDOWNS = 1000;
    private static volatile Map<Value, Double> values = Map.of();
    private static volatile List<String> unconfirmed = List.of();
    private static volatile Map<String, Double> critMods = Map.of("Yasuo", 0.95, "Yone", 0.95);

    private WikiValues() {
    }

    public static double get(Value value) {
        return values.getOrDefault(value, value.fallback);
    }

    /** Faktor auf den Krit-Schaden eines Champions (Wiki-Name), 1 ohne eigenen. */
    public static double critMod(String champion) {
        return critMods.getOrDefault(champion, 1.0);
    }

    /** Items (je einmal), deren Zahlen beim letzten Lesen nicht gefunden wurden. */
    public static List<String> unconfirmed() {
        return unconfirmed;
    }

    /** @param lua Inhalt von {@code Module:ItemData/data} */
    public static void readItems(String lua) {
        items = lua;
        TEXTS.clear();
        COOLDOWNS.clear();
        Map<Value, Double> found = new EnumMap<>(Value.class);
        List<String> missing = new ArrayList<>();
        for (Value v : Value.values()) {
            Matcher m = v.pattern.matcher(block(lua, v.item));
            if (m.find()) {
                found.put(v, Double.parseDouble(m.group(1)));
            } else if (!missing.contains(v.item)) {
                missing.add(v.item);
            }
        }
        values = found;
        unconfirmed = List.copyOf(missing);
    }

    private static final Pattern DEFINE = Pattern.compile("\\{\\{#vardefineecho:([\\w]+)\\|([^{}]*)}}");

    /** {@code {{#vardefineecho:name|15}}} zeigt den Wert und merkt ihn für {@code {{#var:name}}} (Hollow Radiance). */
    private static String resolveVariables(String block) {
        Matcher m = DEFINE.matcher(block);
        Map<String, String> variables = new java.util.HashMap<>();
        while (m.find()) {
            variables.put(m.group(1), m.group(2));
        }
        String result = DEFINE.matcher(block).replaceAll("$2");
        for (var v : variables.entrySet()) {
            result = result.replace("{{#var:" + v.getKey() + "}}", v.getValue());
        }
        return result;
    }

    /** Beschreibungen aller Passiven und Aktiven eines Items als Klartext; leer ohne Wiki-Daten. */
    public static String itemText(String item) {
        return TEXTS.computeIfAbsent(item, name -> {
            StringBuilder text = new StringBuilder();
            Matcher m = DESCRIPTION.matcher(resolveVariables(block(items, name)));
            while (m.find()) {
                String raw = m.group(1).replace("\\\"", "\"").replace("\\'", "'");
                text.append(WikiMarkup.toPlain(raw).replace('\n', ' ')).append(' ');
            }
            return text.toString().strip();
        });
    }

    private static final Pattern COOLDOWN = Pattern.compile("\\[\"cd\"\\]\\s*=\\s*\"(\\d+(?:\\.\\d+)?)");

    /** Erste Abklingzeit eines Items in Sekunden (Feld {@code cd}); 0 = keine oder keine feste Zahl. */
    public static double itemCooldown(String item) {
        if (COOLDOWNS.size() >= MAX_COOLDOWNS) {
            COOLDOWNS.clear();
        }
        return COOLDOWNS.computeIfAbsent(item, name -> {
            Matcher m = COOLDOWN.matcher(block(items, name));
            return m.find() ? Double.parseDouble(m.group(1)) : 0.0;
        });
    }

    /** @param lua Inhalt von {@code Module:ChampionData/data} */
    static void readChampions(String lua) {
        Map<String, Double> found = new LinkedHashMap<>();
        String champion = "";
        for (String line : lua.split("\n")) {
            Matcher name = CHAMPION.matcher(line);
            if (name.find()) {
                champion = name.group(1);
            }
            Matcher mod = CRIT_MOD.matcher(line);
            if (mod.find()) {
                found.put(champion, Double.parseDouble(mod.group(1)));
            }
        }
        if (!found.isEmpty()) {
            critMods = found;
        }
    }

    /** Eintrag eines Items bis zum nächsten auf gleicher Ebene; leer, wenn es fehlt. */
    private static String block(String lua, String item) {
        int start = lua.indexOf("[\"" + item + "\"] = {");
        if (start < 0) {
            return "";
        }
        int end = lua.indexOf("\n    },", start);
        return lua.substring(start, end < 0 ? lua.length() : end);
    }
}
