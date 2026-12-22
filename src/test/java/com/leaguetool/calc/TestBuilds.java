package com.leaguetool.calc;

import com.leaguetool.model.BaseStats;

/** Kurzformen für Tests: Basis-AS als Angriffstempo-Ratio und physischer adaptiver Typ. */
public final class TestBuilds {

    /** Basiswerte von Ahri. */
    public static final BaseStats AHRI = new BaseStats(
            590, 104,
            418, 25,
            330,
            21, 4.2,
            30, 1.3,
            550,
            2.5, 0.6,
            8, 0.8,
            0, 0,
            53, 3,
            0.668, 2.2);

    private TestBuilds() {
    }

    public static FinalStats compute(BaseStats base, int level, StatBlock bonus) {
        return compute(base, level, bonus, base.attackSpeed());
    }

    public static FinalStats compute(BaseStats base, int level, StatBlock bonus, double attackSpeedRatio) {
        return ChampionBuildCalculator.compute(base, level, bonus, attackSpeedRatio, AdaptiveType.PHYSICAL);
    }
}
