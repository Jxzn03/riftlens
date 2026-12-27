package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.data.wiki.WikiValues.Value;
import com.leaguetool.model.Item;

import java.util.ArrayList;
import java.util.List;

/**
 * Schaden einzelner Angriffe mit dem Build: Autoangriff, Spellblade (Trinity Force, Essence Reaver) und der Bolzen von
 * Lethal Tempo und der Zusatzschaden aus Passiven. Die Item-Zahlen kommen aus {@link WikiValues}; von mehreren Spellblade-Items wirkt nur eines.
 */
public final class AttackHits {

    private static final int TRINITY_FORCE = 3078;
    private static final int ESSENCE_REAVER = 3508;

    /** @param cooldown Sekunden, nach denen der Treffer wieder wirkt; 0 = nach der Beschriftung bzw. dem Item */
    public record Hit(String label, double raw, Target.Damage type, double cooldown) {
        public Hit(String label, double raw, Target.Damage type) {
            this(label, raw, type, 0);
        }
    }

    private AttackHits() {
    }

    /**
     * @param target Ziel oder {@code null}; nur gegen ein Ziel wird der Autoangriff genannt (ohne ist er der AD)
     */
    public static List<Hit> of(List<Item> build, FinalStats stats, List<RuneProcs.Proc> procs, AdaptiveType adaptiveType,
                               Target target) {
        List<Hit> hits = new ArrayList<>();
        if (target != null) {
            hits.add(new Hit("Autoangriff", stats.totalAd(), Target.Damage.PHYSICAL));
            if (stats.critChance() > 0) {
                double crit = stats.critChance() / 100 * (1 + stats.bonus().get(StatType.CRIT_DAMAGE) / 100);
                hits.add(new Hit("Autoangriff im Schnitt mit Krits", stats.totalAd() * (1 + crit), Target.Damage.PHYSICAL));
            }
        }
        double baseAd = stats.totalAd() - stats.bonusAd();
        for (Item item : build) {
            if (item.id() == TRINITY_FORCE) {
                hits.add(new Hit("Spellblade (Trinity Force), zusätzlich", WikiValues.get(Value.TRINITY_BASE_AD) / 100 * baseAd,
                        Target.Damage.PHYSICAL));
                break;
            }
            if (ItemEffects.isSpellblade(item.id())) {
                hits.addAll(ItemEffects.spellblade(item, stats));
                break;
            }
            if (item.id() == ESSENCE_REAVER) {
                hits.add(new Hit("Spellblade (Essence Reaver), zusätzlich", WikiValues.get(Value.REAVER_BASE_AD) / 100 * baseAd
                                + WikiValues.get(Value.REAVER_PER_CRIT) * stats.critChance(),
                        Target.Damage.PHYSICAL));
                break;
            }
        }
        hits.addAll(ItemEffects.damage(build, stats, target));
        for (RuneProcs.Proc proc : procs) {
            if (!proc.heal()) {
                boolean magic = stats.abilityPower() > stats.bonusAd()
                        || (stats.abilityPower() == stats.bonusAd() && adaptiveType == AdaptiveType.MAGIC);
                hits.add(new Hit(proc.label(), proc.value(), proc.type() != null ? proc.type()
                        : magic ? Target.Damage.MAGIC : Target.Damage.PHYSICAL, proc.cooldown()));
            }
        }
        double flat = stats.bonus().get(StatType.ON_HIT_MAGIC);
        double share = stats.bonus().get(StatType.ON_HIT_TARGET_HEALTH);
        if (flat > 0 || share > 0) {
            String label = "Passive: Zusatzschaden je Angriff";
            if (share > 0 && target == null) {
                label += " (+ " + Math.round(share * 10) / 10.0 + " % Leben des Ziels)";
            }
            hits.add(new Hit(label, flat + (target == null ? 0 : target.maxHealth() * share / 100),
                    Target.Damage.MAGIC));
        }
        return hits;
    }
}
