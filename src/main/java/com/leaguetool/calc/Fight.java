package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.model.Item;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Schaden über einen Kampf fester Dauer: Angriffe nach Angriffstempo, Treffer aus Items, Runen und Passiven und je
 * Fähigkeit eine Wirkung pro Abklingzeit. Eine Schätzung: alles trifft, ohne Laufwege, Wirkzeiten und Mana; die Werte
 * bleiben über den Kampf gleich (auch Anteile am Leben des Ziels).
 */
public final class Fight {

    /** Fähigkeit mit Schaden je Wirkung (schon am Ziel bzw. vor Resistenzen) und Abklingzeit mit Haste. */
    /** @param basic Q, W oder E: nur deren Abklingzeit verkürzt Navori */
    public record Cast(String name, double damage, double cooldown, boolean basic) {
        public Cast(String name, double damage, double cooldown) {
            this(name, damage, cooldown, true);
        }

        public int uses(double seconds) {
            return cooldown > 0 ? 1 + (int) Math.floor(seconds / cooldown) : 1;
        }
    }

    /** Spellblade wirkt laut Wiki höchstens alle 1,5 s und braucht je eine Fähigkeit und einen Angriff. */
    private static final double SPELLBLADE_COOLDOWN = 1.5;
    private static final int NAVORI = 6675;
    static final Pattern NTH = Pattern.compile("jeder (\\d+)\\. Angriff");
    static final Pattern OVER = Pattern.compile("Brennen über (\\d+) s");

    public record Result(int attacks, double autos, double hits, double abilities, double seconds) {
        public double total() {
            return autos + hits + abilities;
        }

        public double perSecond() {
            return total() / seconds;
        }
    }

    private Fight() {
    }

    public static int attacks(FinalStats f, double seconds) {
        return 1 + (int) Math.floor(seconds * f.attackSpeed());
    }

    /**
     * @param hits   Treffer aus {@link AttackHits} und {@link ChampionHits}; „Autoangriff“-Zeilen zählen hier nicht
     * @param casts  Fähigkeiten
     * @param target Ziel oder {@code null}
     */
    public static Result of(double seconds, FinalStats f, List<Item> build, List<AttackHits.Hit> hits, List<Cast> casts,
                            AttackStyle style, Target target) {
        int attacks = attacks(f, seconds);
        if (build.stream().anyMatch(i -> i.id() == NAVORI)) {
            double interval = seconds / Math.max(1, attacks);
            casts = casts.stream().map(c -> c.basic()
                    ? new Cast(c.name(), c.damage(), shortened(c.cooldown(), interval), true) : c).toList();
        }
        int abilityCasts = casts.stream().mapToInt(c -> c.uses(seconds)).sum();
        double auto = dealt(style.physical() * style.critFactor(), Target.Damage.PHYSICAL, f, build, target)
                + dealt(style.magic(), Target.Damage.MAGIC, f, build, target);
        double extra = 0;
        for (AttackHits.Hit hit : hits) {
            // Stecken schon im Schaden je Angriff.
            // Cleave auf Nebenziele trifft nicht das Ziel des Kampfs.
            if (inAutos(hit.label()) || hit.label().contains("Nebenziele")) {
                continue;
            }
            // Mit eigener Abklingzeit (Runen, Drachen) wirkt ein Treffer zu Beginn und dann nach jeder Abklingzeit.
            double times = hit.cooldown() > 0 ? 1 + Math.floor(seconds / hit.cooldown())
                    : uses(hit.label(), seconds, attacks, abilityCasts, build, f.bonus().get(StatType.ITEM_HASTE));
            // Hail of Blades: je Auslösung drei Angriffe.
            if (hit.label().startsWith("Hail of Blades")) {
                times = Math.min(3 * times, attacks);
            }
            extra += times
                    * dealt(hit.raw(), hit.type(), f, build, target);
        }
        double abilities = casts.stream().mapToDouble(c -> c.damage() * c.uses(seconds)).sum();
        // Kayn: in den ersten 3 s kommt ein Anteil des Schadens magisch dazu.
        double shadow = f.bonus().get(StatType.SHADOW_AMP) / 100 * Math.min(1, 3 / seconds);
        extra += dealt(shadow * (auto * attacks + extra + abilities), Target.Damage.MAGIC, f, build, target);
        return new Result(attacks, auto * attacks, extra, abilities, seconds);
    }

    /** Zeilen, deren Schaden schon im Angriff bzw. in der Fähigkeit steckt. */
    static boolean inAutos(String label) {
        return label.startsWith("Autoangriff") || label.contains("Krit-Magieschaden") || label.startsWith("Rhaast: ");
    }

    /** Navori Flickerblade: jeder Angriff nimmt 15 % der restlichen Abklingzeit der Grundfähigkeiten. */
    static double shortened(double cooldown, double attackInterval) {
        if (cooldown <= 0) {
            return cooldown;
        }
        double passed = 0;
        double remaining = cooldown;
        while (remaining > attackInterval) {
            passed += attackInterval;
            remaining = (remaining - attackInterval) * 0.85;
        }
        return passed + remaining;
    }

    private static double dealt(double raw, Target.Damage type, FinalStats f, List<Item> build, Target target) {
        return target == null ? raw : target.dealt(raw, type, f, build);
    }

    /** Wie oft ein Treffer im Kampf wirkt, abgelesen an seiner Beschriftung und der Abklingzeit des Items. */
    static double uses(String label, double seconds, int attacks, int abilityCasts, List<Item> build) {
        return uses(label, seconds, attacks, abilityCasts, build, 0);
    }

    private static double uses(String label, double seconds, int attacks, int abilityCasts, List<Item> build,
                               double itemHaste) {
        Matcher nth = NTH.matcher(label);
        if (nth.find()) {
            return attacks / Integer.parseInt(nth.group(1));
        }
        // Hail of Blades verstärkt drei Angriffe je Auslösung.
        if (label.startsWith("Hail of Blades")) {
            return Math.min(3, attacks);
        }
        if (label.startsWith("Spellblade")) {
            return Math.min(Math.min(attacks, abilityCasts), 1 + Math.floor(seconds / SPELLBLADE_COOLDOWN));
        }
        if (label.contains("je Angriff")) {
            return attacks;
        }
        if (label.contains("je Sekunde")) {
            return seconds;
        }
        if (label.contains("je Fähigkeit")) {
            return abilityCasts;
        }
        Matcher over = OVER.matcher(label);
        if (over.find()) {
            return Math.ceil(seconds / Integer.parseInt(over.group(1)));
        }
        int colon = label.indexOf(": ");
        double cooldown = colon > 0 && !build.isEmpty() ? WikiValues.itemCooldown(label.substring(0, colon)) : 0;
        return cooldown > 0 ? 1 + Math.floor(seconds * (1 + itemHaste / 100) / cooldown) : 1;
    }
}
