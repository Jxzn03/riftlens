package com.leaguetool.calc;

import java.util.ArrayList;
import java.util.List;

/**
 * Wirkungen voll gestapelter Keystones, die kein Champion-Wert sind: die Heilung von Conqueror und der Bolzen von
 * Lethal Tempo. Ohne Ziel, also vor Rüstung und Magieresistenz.
 */
public final class RuneProcs {

    public static final int CONQUEROR = 8010;
    public static final int LETHAL_TEMPO = 8008;

    /** Bolzenschaden der Fernkämpfer als Anteil des Nahkampfwerts (Wiki; der Spieltext nennt einen zu hohen Wert). */
    private static final double RANGED_BOLT = 0.667;

    /**
     * @param percent Heilung in Prozent des verursachten Schadens ({@code true}) oder eine feste Zahl
     * @param heal    Heilung statt Schaden
     * @param type    Schadensart; {@code null} = adaptiv
     */
    public record Proc(int runeId, String label, double value, boolean percent, boolean heal, Target.Damage type,
                       double cooldown) {
    }

    private RuneProcs() {
    }

    /** Die Wirkungen der Seite auf diesem Level; Conqueror und Lethal Tempo nur voll gestapelt. */
    public static List<Proc> of(RunePage page, FinalStats stats, int level) {
        boolean melee = ChampionBuildCalculator.isMelee(stats.attackRange());
        double ad = stats.bonusAd();
        double ap = stats.abilityPower();
        List<Proc> procs = new ArrayList<>();
        if (full(page, CONQUEROR, 2)) {
            double[] p = RuneEffects.params(CONQUEROR);
            procs.add(new Proc(CONQUEROR, "Conqueror: Heilung", melee ? p[3] : p[4], true, true, null, 0));
        }
        if (full(page, LETHAL_TEMPO, 2)) {
            double[] p = RuneEffects.params(LETHAL_TEMPO);
            double base = RuneEffects.byLevel(p[3], p[4], level) * (melee ? 1 : RANGED_BOLT);
            damage(procs, LETHAL_TEMPO, "Lethal Tempo: Bolzen je Angriff",
                    base * (1 + stats.bonusAttackSpeed() / 100), null);
        }
        for (int id : page.runes()) {
            double[] p = RuneEffects.params(id);
            switch (id) {
                case 8112 -> damage(procs, id, "Electrocute",
                        RuneEffects.byLevel(p[0], p[1], level) + p[2] * ad + p[3] * ap, null);
                case 8128 -> damage(procs, id, "Dark Harvest",
                        p[0] + p[1] * page.stacks().getOrDefault(id, 0) + p[2] * ad + p[3] * ap, null);
                case 8126 -> damage(procs, id, "Cheap Shot", RuneEffects.byLevel(p[0], p[1], level), Target.Damage.TRUE);
                case 8143 -> damage(procs, id, "Sudden Impact", RuneEffects.byLevel(p[0], p[1], level),
                        Target.Damage.TRUE);
                case 8229 -> damage(procs, id, "Arcane Comet",
                        RuneEffects.byLevel(p[0], p[1], level) + p[2] * ap + p[3] * ad, null);
                case 8214 -> damage(procs, id, "Summon Aery",
                        RuneEffects.byLevel(p[0], p[1], level) + p[2] * ap + p[3] * ad, null);
                case 8237 -> damage(procs, id, "Scorch", RuneEffects.byLevel(p[0], p[1], level), Target.Damage.MAGIC);
                case 8992 -> damage(procs, id, "Deathfire Touch je Sekunde",
                        RuneEffects.byLevel(p[0], p[1], level) + p[2] / 100 * ap + p[3] / 100 * ad, Target.Damage.MAGIC);
                case 8005 -> damage(procs, id, "Press the Attack", RuneEffects.byLevel(p[0], p[1], level), null);
                case 8437 -> {
                    double share = melee ? 1 : p[3] / 100;
                    damage(procs, id, "Grasp of the Undying", p[0] / 100 * stats.maxHealth() * share,
                            Target.Damage.MAGIC);
                    heal(procs, id, "Grasp: Heilung", p[1] / 100 * stats.maxHealth() * share);
                }
                case 8439 -> damage(procs, id, "Aftershock",
                        RuneEffects.byLevel(p[2], p[3], level) + p[4] / 100 * stats.bonusHealth(), Target.Damage.MAGIC);
                case 9923 -> damage(procs, id, "Hail of Blades je Angriff",
                        RuneEffects.byLevel(p[3], p[4], level) + p[5] * ad + p[6] * ap, Target.Damage.TRUE);
                case 8401 -> damage(procs, id, "Shield Bash (ohne Schildanteil)",
                        RuneEffects.byLevel(p[0], p[1], level) + p[2] / 100 * stats.bonusHealth(), null);
                case 8139 -> heal(procs, id, "Taste of Blood: Heilung",
                        RuneEffects.byLevel(p[0], p[1], level) + p[2] * ad + p[3] * ap);
                case 8021 -> heal(procs, id, "Fleet Footwork: Heilung",
                        (RuneEffects.byLevel(p[0], p[1], level) + p[2] * ad + p[3] * ap) * (melee ? 1 : p[5] / 100));
                default -> {
                }
            }
        }
        procs.replaceAll(proc -> proc.heal() ? proc : new Proc(proc.runeId(), proc.label(), proc.value(), proc.percent(),
                false, proc.type(), cooldown(proc.runeId(), level)));
        return procs;
    }

    /** Aery hat keine Abklingzeit, sie muss zurückfliegen: angenommen 2 s. */
    private static final double AERY_RETURN = 2;
    private static final double GRASP_INTERVAL = 4;

    /** Abklingzeit des Schadens in Sekunden; 0 = die Beschriftung entscheidet (einmal, je Angriff, je Sekunde). */
    private static double cooldown(int id, int level) {
        double[] p = RuneEffects.definition(id).isPresent() ? RuneEffects.params(id) : new double[0];
        return switch (id) {
            case 8112, 8128, 8126, 8143, 8237 -> p[p.length - 1];
            case 8439 -> p[5];
            case 9923 -> p[2];
            case 8229 -> RuneEffects.byLevel(p[4], p[5], level);
            case 8214 -> AERY_RETURN;
            case 8437 -> GRASP_INTERVAL;
            default -> 0;
        };
    }

    private static void damage(List<Proc> procs, int id, String label, double value, Target.Damage type) {
        procs.add(new Proc(id, label, value, false, false, type, 0));
    }

    private static void heal(List<Proc> procs, int id, String label, double value) {
        procs.add(new Proc(id, label, value, false, true, null, 0));
    }

    private static boolean full(RunePage page, int id, int maxIndex) {
        return page.runes().contains(id) && page.stacks().getOrDefault(id, 0) >= RuneEffects.params(id)[maxIndex];
    }
}
