package com.leaguetool.calc;

/**
 * Effektives Leben gegen Rüstung bzw. Magieresistenz (Formeln nach dem League of Legends Wiki). Resistenz-Reduktionen
 * (Debuffs) und Durchdringung sind nicht abgebildet.
 */
public final class DamageCalculator {

    private DamageCalculator() {
    }

    /**
     * Schadensfaktor bei Resistenz {@code resist}: {@code 100 / (100 + r)} für {@code r >= 0},
     * sonst {@code 2 - 100 / (100 - r)} (100 → 0.5, 0 → 1, −50 → 1.333…).
     */
    private static double mitigationMultiplier(double resist) {
        if (resist >= 0) {
            return 100.0 / (100.0 + resist);
        }
        return 2.0 - 100.0 / (100.0 - resist);
    }

    /**
     * Effektives Leben gegen eine Schadensart mit Resistenz {@code resist}: {@code hp / Schadensfaktor},
     * für {@code resist >= 0} also {@code hp * (1 + resist/100)}.
     */
    public static double effectiveHealth(double hp, double resist) {
        return hp / mitigationMultiplier(resist);
    }
}
