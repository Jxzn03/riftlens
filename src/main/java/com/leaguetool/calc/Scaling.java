package com.leaguetool.calc;

import java.util.Objects;

/**
 * Skalierung einer Fähigkeit mit einem Wert des Angreifers.
 *
 * @param ratio Anteil als Bruch (0.5 = 50 %); bei {@link ScalingStat#LEVEL} der Wert pro Level
 * @param stat  skalierender Wert
 */
public record Scaling(double ratio, ScalingStat stat) {

    public Scaling {
        Objects.requireNonNull(stat, "stat");
    }

    /** Beitrag zum Schaden: {@code ratio * stat}. */
    public double contribution(DamageInput input) {
        return ratio * stat.valueFrom(input);
    }
}
