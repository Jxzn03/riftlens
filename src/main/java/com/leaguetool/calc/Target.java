package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.data.wiki.WikiValues.Value;
import com.leaguetool.model.Item;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Ein gegnerischer Champion, gegen den der Schaden gerechnet wird. Reihenfolge laut Wiki „Armor penetration“:
 * prozentuale Rüstungsreduktion, prozentuale Durchdringung, Tödlichkeit bzw. flache Durchdringung.
 *
 * @param bonusHealth    Bonus-Leben des Ziels (für Lord Dominik's Regards und Anteile am Bonus-Leben)
 * @param maxHealth      gesamtes Leben des Ziels
 * @param currentPercent aktuelles Leben in Prozent des gesamten
 */
public record Target(double bonusHealth, double armor, double magicResist, double maxHealth, double currentPercent) {

    public Target(double bonusHealth, double armor, double magicResist) {
        this(bonusHealth, armor, magicResist, 0, 100);
    }

    /** Leben des Ziels, auf das sich ein Anteil bezieht. */
    public double health(HealthShare.Health kind) {
        double current = maxHealth * currentPercent / 100;
        return switch (kind) {
            case MAXIMUM -> maxHealth;
            case CURRENT -> current;
            case MISSING -> maxHealth - current;
            case BONUS -> bonusHealth;
        };
    }

    public enum Damage { PHYSICAL, MAGIC, TRUE }

    private static final int LORD_DOMINIKS = 3036;

    private static final Pattern NOT_A_HIT = Pattern.compile(
            "reduction|increase\\b|modifier|ratio|stored|\\bcap\\b|heal|shield|threshold|self|mana|cost");
    /** Gegen Vasallen und Monster wirkt „Giant Slayer“ nicht. */
    private static final Pattern NON_CHAMPION = Pattern.compile("minion|monster|non-champion");
    private static final Pattern GROUP = Pattern.compile("\\([^()]*\\)");

    /** Schaden, der nach Resistenzen, Durchdringung des Angreifers und Item-Boni beim Ziel ankommt. */
    public double dealt(double raw, Damage type, FinalStats attacker, List<Item> build) {
        StatBlock b = attacker.bonus();
        double multiplier = 1;
        if (type != Damage.TRUE) {
            boolean physical = type == Damage.PHYSICAL;
            double resist = physical ? armor : magicResist;
            double reduction = b.get(physical ? StatType.TARGET_ARMOR_REDUCTION : StatType.TARGET_MR_REDUCTION);
            double percent = b.get(physical ? StatType.ARMOR_PENETRATION : StatType.MAGIC_PENETRATION_PERCENT);
            double flat = b.get(physical ? StatType.LETHALITY : StatType.MAGIC_PENETRATION);
            resist *= (1 - reduction / 100) * (1 - percent / 100);
            resist = Math.max(0, resist - flat);
            multiplier = 100 / (100 + resist);
        }
        if (build.stream().anyMatch(i -> i.id() == LORD_DOMINIKS)) {
            // „Giant Slayer“: so viel Prozent je so viel Bonus-Leben, mit Obergrenze.
            double bonus = bonusHealth * WikiValues.get(Value.DOMINIK_PERCENT) / WikiValues.get(Value.DOMINIK_HEALTH);
            multiplier *= 1 + Math.min(WikiValues.get(Value.DOMINIK_CAP), bonus) / 100;
        }
        multiplier *= 1 + b.get(StatType.DAMAGE_AMP) / 100;
        if (type == Damage.MAGIC) {
            multiplier *= 1 + b.get(StatType.MAGIC_DAMAGE_AMP) / 100;
        }
        return raw * multiplier;
    }

    /** Ziel ohne Bonus-Leben für Zeilen gegen Vasallen und Monster. */
    public Target forLabel(String label) {
        return NON_CHAMPION.matcher(label.toLowerCase(Locale.ROOT)).find()
                ? new Target(0, armor, magicResist, maxHealth, currentPercent) : this;
    }

    /**
     * Schadensart eines Wiki-Werts; leer, wenn er kein Schaden an einem Champion in festen Zahlen ist (Prozentwerte,
     * Heilung, Schaden an Vasallen usw.).
     *
     * @param abilityType Schadensart der Fähigkeit laut Wiki, gilt für Werte, die keine nennen
     */
    public static Optional<Damage> damageType(String label, String text, String abilityType) {
        String l = label.toLowerCase(Locale.ROOT);
        if (!l.contains("damage") || NOT_A_HIT.matcher(l).find()) {
            return Optional.empty();
        }
        // Ein „%“ außerhalb der Skalierungen heißt: Der Wert ist ein Anteil, keine Schadenszahl.
        String value = text;
        for (String next = GROUP.matcher(value).replaceAll(""); !next.equals(value); next = GROUP.matcher(value).replaceAll("")) {
            value = next;
        }
        if (value.indexOf('%') >= 0) {
            return Optional.empty();
        }
        return named(l).or(() -> named(abilityType.toLowerCase(Locale.ROOT)));
    }

    private static Optional<Damage> named(String text) {
        if (text.contains("physical")) {
            return Optional.of(Damage.PHYSICAL);
        }
        if (text.contains("magic")) {
            return Optional.of(Damage.MAGIC);
        }
        return text.contains("true") ? Optional.of(Damage.TRUE) : Optional.empty();
    }
}
