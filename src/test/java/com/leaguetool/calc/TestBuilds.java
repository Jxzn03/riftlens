package com.leaguetool.calc;

import com.leaguetool.model.BaseStats;

/** Kurzformen für Tests: Basis-AS als Angriffstempo-Ratio und physischer adaptiver Typ. */
public final class TestBuilds {

    private TestBuilds() {
    }

    public static FinalStats compute(BaseStats base, int level, StatBlock bonus) {
        return compute(base, level, bonus, base.attackSpeed());
    }

    public static FinalStats compute(BaseStats base, int level, StatBlock bonus, double attackSpeedRatio) {
        return ChampionBuildCalculator.compute(base, level, bonus, attackSpeedRatio, AdaptiveType.PHYSICAL);
    }
}
