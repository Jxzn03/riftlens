package com.leaguetool.calc;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Teilt einen „Mixed Damage“-Wert in seine Schadensarten: Gibt es daneben eine eigene Zeile für den absoluten Anteil,
 * zählt diese; bei zwei Schadensarten ohne eigene Zeile gilt je die Hälfte (Yone, Ahri Q, Lillia Q); bei rein
 * physischen Fähigkeiten ist der AP-Anteil magisch (Twitch E).
 */
public final class MixedDamage {

    private MixedDamage() {
    }

    /**
     * @param total       ganzer Wert vor Resistenzen
     * @param trueShare   Wert der Zeile mit dem absoluten Anteil, 0 ohne eine
     * @param apShare     Anteil aus AP-Skalierungen
     * @param abilityType Schadensart der Fähigkeit laut Wiki, z. B. „Physical Magic“
     */
    public static Map<Target.Damage, Double> split(double total, double trueShare, double apShare, String abilityType) {
        String type = abilityType.toLowerCase(Locale.ROOT);
        boolean physical = type.contains("physical");
        boolean magic = type.contains("magic");
        Target.Damage primary = physical ? Target.Damage.PHYSICAL : Target.Damage.MAGIC;
        Map<Target.Damage, Double> parts = new LinkedHashMap<>();
        if (trueShare > 0) {
            parts.put(Target.Damage.TRUE, Math.min(total, trueShare));
            parts.put(primary, total - Math.min(total, trueShare));
        } else if (physical && magic) {
            parts.put(Target.Damage.PHYSICAL, total / 2);
            parts.put(Target.Damage.MAGIC, total / 2);
        } else if (magic && type.contains("true")) {
            parts.put(Target.Damage.MAGIC, total / 2);
            parts.put(Target.Damage.TRUE, total / 2);
        } else if (physical) {
            parts.put(Target.Damage.MAGIC, Math.min(total, apShare));
            parts.put(Target.Damage.PHYSICAL, total - Math.min(total, apShare));
        } else {
            parts.put(primary, total);
        }
        return parts;
    }
}
