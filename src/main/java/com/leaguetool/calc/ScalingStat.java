package com.leaguetool.calc;

import com.leaguetool.util.Text;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToDoubleFunction;
import java.util.regex.Pattern;

/** Wert des Angreifers, mit dem eine Fähigkeit skaliert (z. B. "50% AP" → {@link #AP}). */
public enum ScalingStat {
    AP(FinalStats::abilityPower),
    AD(FinalStats::totalAd),
    BONUS_AD(FinalStats::bonusAd),
    MAX_HEALTH(FinalStats::maxHealth),
    BONUS_HEALTH(FinalStats::bonusHealth),
    MAX_MANA(FinalStats::maxMana),
    BONUS_MANA(FinalStats::bonusMana),
    ARMOR(FinalStats::armor),
    BONUS_ARMOR(FinalStats::bonusArmor),
    MAGIC_RESIST(FinalStats::magicResist),
    BONUS_MAGIC_RESIST(FinalStats::bonusMagicResist),
    /** Champion-Level; die Ratio ist dann ein Wert pro Level (z. B. 10 pro Level). */
    LEVEL(FinalStats::level);

    private static final Pattern LEADING_RATIO = Pattern.compile("^[+(\\s]*\\d+(?:\\.\\d+)?\\s*%?\\s*");
    private static final Map<String, ScalingStat> NAMES = buildNames();

    private final ToDoubleFunction<FinalStats> getter;

    ScalingStat(ToDoubleFunction<FinalStats> getter) {
        this.getter = getter;
    }

    /** Wert dieses Stats in den Werten des Angreifers. */
    public double valueFrom(FinalStats stats) {
        return getter.applyAsDouble(stats);
    }

    /**
     * Erkennt englische Wiki-Bezeichnungen wie "AP", "bonus AD", "AD", "maximum health", "bonus health",
     * "armor", "bonus armor", "bonus magic resistance" (Groß-/Kleinschreibung egal). Eine vorangestellte
     * Ratio ("50% AP", "(+ 60% bonus AD)") wird ignoriert. Werte des Ziels ("target's maximum health")
     * werden nicht erkannt, da sie sich nicht mit den Werten des Angreifers ausdrücken lassen.
     */
    public static Optional<ScalingStat> parse(String text) {
        return parse(text, "");
    }

    /** Wie {@link #parse(String)}; „sona's AP“ nennt bei Sona den eigenen Wert. */
    public static Optional<ScalingStat> parse(String text, String champion) {
        if (text == null) {
            return Optional.empty();
        }
        String s = Text.normalizeName(text);
        String own = Text.normalizeName(champion);
        if (!own.isEmpty()) {
            s = s.replace(own + "'s ", "");
        }
        s = LEADING_RATIO.matcher(s).replaceFirst("");
        // „his bonus health“ (Skarner, Sejuani) meint den eigenen Wert.
        s = s.replaceFirst("\\b(his|her) ", "");
        s = Text.normalizeName(s.replace("(", " ").replace(")", " ").replace("+", " "));
        if (s.startsWith("of ")) {
            s = s.substring(3).strip();
        }
        return Optional.ofNullable(NAMES.get(s));
    }

    private static Map<String, ScalingStat> buildNames() {
        Map<String, ScalingStat> m = new HashMap<>();
        put(m, AP, "ap", "ability power", "total ap", "total ability power");
        put(m, AD, "ad", "attack damage", "total ad", "total attack damage");
        put(m, BONUS_AD, "bonus ad", "bonus attack damage");
        put(m, MAX_HEALTH, "maximum health", "max health", "total health", "health", "maximum hp", "max hp");
        put(m, BONUS_HEALTH, "bonus health", "bonus hp");
        put(m, MAX_MANA, "maximum mana", "max mana", "total mana");
        put(m, BONUS_MANA, "bonus mana");
        put(m, ARMOR, "armor", "total armor", "armour", "total armour");
        put(m, BONUS_ARMOR, "bonus armor", "bonus armour");
        put(m, MAGIC_RESIST, "magic resistance", "magic resist", "mr", "total magic resistance",
                "total magic resist", "total mr");
        put(m, BONUS_MAGIC_RESIST, "bonus magic resistance", "bonus magic resist", "bonus mr");
        put(m, LEVEL, "level", "champion level", "per level");
        return Map.copyOf(m);
    }

    private static void put(Map<String, ScalingStat> m, ScalingStat stat, String... names) {
        for (String n : names) {
            m.put(n, stat);
        }
    }
}
