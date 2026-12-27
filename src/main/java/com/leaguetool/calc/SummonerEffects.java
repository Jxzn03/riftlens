package com.leaguetool.calc;

import java.util.ArrayList;
import java.util.List;

/** Beschwörerzauber mit Schaden, Schild oder Heilung. Werte laut Wiki, ohne Abgleich je Patch. */
public final class SummonerEffects {

    public static final String IGNITE = "ignite";
    public static final String BARRIER = "barrier";
    public static final String HEAL = "heal";

    private SummonerEffects() {
    }

    /** Ignite als Treffer; in der Kampf-Rechnung zählt er einmal (Abklingzeit 180 s). */
    public static List<AttackHits.Hit> hits(List<String> spells, int level) {
        return spells.contains(IGNITE)
                ? List.of(new AttackHits.Hit("Ignite: Schaden über 5 s", ignite(level), Target.Damage.TRUE))
                : List.of();
    }

    /** 70 auf Level 1, je Level +20 bis Level 5, danach +25. */
    static double ignite(int level) {
        return level <= 5 ? 70 + 20 * (level - 1) : 150 + 25 * (level - 5);
    }

    public static List<SupportEffects.Support> support(List<String> spells, FinalStats f) {
        List<SupportEffects.Support> result = new ArrayList<>();
        double power = 1 + f.healShieldPower() / 100;
        if (spells.contains(BARRIER)) {
            result.add(new SupportEffects.Support("Barrier: Schild", RuneEffects.byLevel(100, 460, f.level()) * power,
                    true));
        }
        if (spells.contains(HEAL)) {
            result.add(new SupportEffects.Support("Heal: Heilung, du und ein Verbündeter",
                    RuneEffects.byLevel(80, 318, f.level()) * power, false));
        }
        return result;
    }
}
