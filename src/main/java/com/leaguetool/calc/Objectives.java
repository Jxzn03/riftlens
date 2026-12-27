package com.leaguetool.calc;

import java.util.ArrayList;
import java.util.List;

/**
 * Buffs der Ziele auf Summoner's Rift: Drachen-Stacks, Drachenseele, Baron und Ältester Drache. Werte laut Wiki,
 * ohne Abgleich je Patch.
 *
 * @param drakes      Stacks in der Reihenfolge {@link Drake}
 * @param soul        Drachenseele oder {@code null}; ab vier Drachen die mehrfach getötete Art
 * @param baronMinute Spielminute des Baron-Kills, 0 = kein Buff
 * @param elderMinute Spielminute des Ältesten Drachen, 0 = kein Buff
 */
public record Objectives(List<Integer> drakes, Drake soul, int baronMinute, int elderMinute) {

    public enum Drake { INFERNAL, MOUNTAIN, OCEAN, CLOUD, HEXTECH, CHEMTECH }

    /** Baron-Werte je zwei Minuten von Minute 20 bis 40; das Wiki nennt keine Werte dazwischen. */
    private static final int[] BARON_AD = {12, 14, 16, 19, 22, 26, 30, 34, 39, 43, 48};
    private static final int[] BARON_AP = {20, 23, 27, 32, 37, 43, 50, 57, 65, 72, 80};

    /**
     * Auf das im Spiel Mögliche gekürzt: höchstens vier Drachen aus drei Arten, und nur eine Art (die des Rifts)
     * mehrfach. Mit vier Drachen gehört dem Team deren Seele.
     */
    public static Objectives of(List<Integer> drakes, int baronMinute, int elderMinute) {
        List<Integer> stacks = new ArrayList<>();
        int total = 0;
        int elements = 0;
        Drake repeated = null;
        for (Drake drake : Drake.values()) {
            int wanted = drake.ordinal() < drakes.size() ? drakes.get(drake.ordinal()) : 0;
            int count = Math.max(0, Math.min(4 - total, wanted));
            if (count > 0 && elements == 3) {
                count = 0;
            }
            if (count > 1 && repeated != null) {
                count = 1;
            }
            if (count > 1) {
                repeated = drake;
            }
            total += count;
            elements += count > 0 ? 1 : 0;
            stacks.add(count);
        }
        return new Objectives(List.copyOf(stacks), total == 4 ? repeated : null,
                baronMinute <= 0 ? 0 : Math.max(20, Math.min(40, baronMinute)),
                elderMinute <= 0 ? 0 : Math.max(25, Math.min(45, elderMinute)));
    }

    /** Der Wert steigt im Spiel laufend: ungerade Minuten liegen in der Mitte der beiden Nachbarwerte. */
    private static double baron(int[] values, int minute) {
        int low = (minute - 20) / 2;
        int high = Math.min(values.length - 1, (minute - 19) / 2);
        return Math.round((values[low] + values[high]) / 2.0);
    }

    private int stacks(Drake drake) {
        return drakes.get(drake.ordinal());
    }

    public StatBlock stats() {
        StatBlock block = StatBlock.of(StatType.ATTACK_DAMAGE_AMP, 3 * stacks(Drake.INFERNAL))
                .plus(StatBlock.of(StatType.ABILITY_POWER_AMP, 3 * stacks(Drake.INFERNAL)))
                .plus(StatBlock.of(StatType.RESIST_PERCENT, 5 * stacks(Drake.MOUNTAIN)))
                .plus(StatBlock.of(StatType.SLOW_RESIST, 5 * stacks(Drake.CLOUD)))
                .plus(StatBlock.of(StatType.ABILITY_HASTE, 5 * stacks(Drake.HEXTECH)))
                .plus(StatBlock.of(StatType.ATTACK_SPEED, 5 * stacks(Drake.HEXTECH)))
                .plus(StatBlock.of(StatType.TENACITY, 6 * stacks(Drake.CHEMTECH)))
                .plus(StatBlock.of(StatType.HEAL_SHIELD_POWER, 6 * stacks(Drake.CHEMTECH)));
        if (baronMinute > 0) {
            block = block.plus(StatBlock.of(StatType.ATTACK_DAMAGE, baron(BARON_AD, baronMinute)))
                    .plus(StatBlock.of(StatType.ABILITY_POWER, baron(BARON_AP, baronMinute)));
        }
        if (soul == Drake.CHEMTECH) {
            block = block.plus(StatBlock.of(StatType.DAMAGE_AMP, 13));
        }
        if (soul == Drake.CLOUD) {
            block = block.plus(StatBlock.of(StatType.MOVE_SPEED_PERCENT, 15));
        }
        return block;
    }

    /** Treffer aus Seele und Ältestem Drachen, für die Tabelle und die Kampf-Rechnung. */
    public List<AttackHits.Hit> hits(FinalStats f, AdaptiveType adaptiveType) {
        List<AttackHits.Hit> hits = new ArrayList<>();
        if (soul == Drake.INFERNAL) {
            boolean magic = f.abilityPower() > f.bonusAd()
                    || (f.abilityPower() == f.bonusAd() && adaptiveType == AdaptiveType.MAGIC);
            hits.add(new AttackHits.Hit("Infernal Soul: explosion", 100 + 0.225 * f.bonusAd()
                    + 0.135 * f.abilityPower() + 0.0275 * f.bonusHealth(),
                    magic ? Target.Damage.MAGIC : Target.Damage.PHYSICAL, 3));
        }
        if (soul == Drake.HEXTECH) {
            hits.add(new AttackHits.Hit("Hextech Soul: lightning", RuneEffects.byLevel(25, 50, f.level()),
                    Target.Damage.TRUE, 8));
        }
        if (elderMinute > 0) {
            // Ein Brennen, das jeder Treffer erneuert: alle 2,25 s einmal voll.
            double burn = 75 + 7.5 * (elderMinute - 25);
            hits.add(new AttackHits.Hit("Elder Drake: burn over 2.25s", Math.min(225, burn),
                    Target.Damage.TRUE, 2.25));
        }
        return hits;
    }

    /** Heilung und Schild aus Seele, Ocean-Stacks und Baron-Hinweis. */
    public List<SupportEffects.Support> support(FinalStats f) {
        List<SupportEffects.Support> result = new ArrayList<>();
        double power = 1 + f.healShieldPower() / 100;
        if (stacks(Drake.OCEAN) > 0) {
            result.add(new SupportEffects.Support("Ocean Drakes: heal every 5s (at half HP)",
                    0.02 * stacks(Drake.OCEAN) * f.maxHealth() / 2, false));
        }
        if (soul == Drake.OCEAN) {
            result.add(new SupportEffects.Support("Ocean Soul: heal over 4s",
                    (150 + 0.26 * f.bonusAd() + 0.17 * f.abilityPower() + 0.07 * f.bonusHealth()) * power, false));
        }
        if (soul == Drake.MOUNTAIN) {
            result.add(new SupportEffects.Support("Mountain Soul: shield after 5s without damage",
                    (220 + 0.16 * f.bonusAd() + 0.12 * f.abilityPower() + 0.12 * f.bonusHealth()) * power, true));
        }
        return result;
    }

    /** Wirkungen ohne eigene Zahl in den Werten. */
    public List<RuneNotes.Note> notes() {
        List<RuneNotes.Note> notes = new ArrayList<>();
        if (soul == Drake.CHEMTECH) {
            notes.add(new RuneNotes.Note("Chemtech Soul: damage reduction", "13 %", "below 50 % HP, damage +13 %"));
        }
        if (soul == Drake.CLOUD) {
            notes.add(new RuneNotes.Note("Cloud Soul: MS after ultimate", "60 %", "6s, every 30s"));
        }
        if (elderMinute > 0) {
            notes.add(new RuneNotes.Note("Elder Drake: Execute", "below 20 % HP", ""));
        }
        return notes;
    }
}
