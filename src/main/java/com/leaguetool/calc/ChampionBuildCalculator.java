package com.leaguetool.calc;

import com.leaguetool.model.BaseStats;

import java.util.Objects;

/**
 * Gesamtwerte eines Champions aus Basiswerten, Level und Bonus-Werten (z. B. {@link BuildTotals#stats()}).
 *
 * <p>Formeln nach dem League of Legends Wiki (Stand V26.08):
 * <ul>
 *   <li>Angriffstempo: {@code basisAS + ratio * (wachstum% * m(n) + bonusAS%) / 100}; bei
 *       {@code ratio == basisAS} gleich {@code basisAS * (1 + (…)/100)}. Obergrenze 1/0.333 ≈ 3.003
 *       (seit V25.S1.3, vorher 2.5), Untergrenze 0.2.</li>
 *   <li>Lauftempo: {@code (basis + flach) * (1 + prozent/100)}, danach Soft-Caps
 *       (siehe {@link #applyMoveSpeedCaps(double)}).</li>
 *   <li>Effektives Leben: {@code hp * (1 + resist/100)} (für negative Resistenzen siehe
 *       {@link DamageCalculator#effectiveHealth}).</li>
 *   <li>Fähigkeitsstärke: Umrechnungen aus Leben und Mana zählen mit, danach der Multiplikator
 *       ({@link StatType#ABILITY_POWER_AMP}).</li>
 *   <li>Adaptive Kraft: 1 Punkt ergibt 0.6 Bonus-AD oder 1 AP, je nachdem, was höher ist; bei Gleichstand
 *       entscheidet der adaptive Typ des Champions.</li>
 * </ul>
 * Runen und Shards kommen über {@link RuneEffects} als Bonus-Werte dazu. Nicht berücksichtigt: bedingte
 * Item-Passiven und Stacks, Champion-Passiven, Verlangsamungen und die alte Abklingzeitverringerung
 * ({@link StatType#COOLDOWN_REDUCTION}).
 */
public final class ChampionBuildCalculator {

    /** Standard-Obergrenze für das Angriffstempo: 1 Angriff pro 0.333 s (seit V25.S1.3). */
    public static final double ATTACK_SPEED_CAP = 1.0 / 0.333;
    /** Untergrenze für das Angriffstempo: 1 Angriff pro 5 s. */
    public static final double ATTACK_SPEED_FLOOR = 0.2;
    /** Obergrenze der kritischen Trefferchance in Prozent. */
    public static final double CRIT_CHANCE_CAP = 100.0;
    /** Größte Angriffsreichweite eines Nahkämpfers. */
    private static final double MELEE_MAX_RANGE = 325;

    private ChampionBuildCalculator() {
    }

    /**
     * Gesamtwerte auf Level {@code level} (wird auf 1..20 begrenzt; {@link FinalStats#level()} höchstens 18).
     *
     * @param bonus            Bonus-Werte; ohne Boni {@link StatBlock#EMPTY}
     * @param attackSpeedRatio Angriffstempo-Ratio des Champions (meist gleich der Basis-AS); Werte
     *                         {@code <= 0} oder NaN werden durch die Basis-AS ersetzt
     * @param adaptiveType     entscheidet über adaptive Kraft, solange Bonus-AD und AP gleich sind
     */
    public static FinalStats compute(BaseStats base, int level, StatBlock bonus, double attackSpeedRatio,
                                     AdaptiveType adaptiveType) {
        return compute(base, level, bonus, attackSpeedRatio, adaptiveType, true);
    }

    /**
     * {@code true}, wenn der Champion Mana nutzt. In Data Dragon und Wiki wächst allein Mana je Level; Energie, Wut und
     * die übrigen Ressourcen bleiben gleich.
     */
    public static boolean usesMana(BaseStats base) {
        return base.mpPerLevel() > 0;
    }

    /**
     * Wie oben. Champions ohne Mana ({@code usesMana == false}) haben laut Wiki „Manaless“ nichts von Mana und
     * Manaregeneration aus Items, ihre Ressource behält den Grundwert.
     */
    public static FinalStats compute(BaseStats base, int level, StatBlock bonus, double attackSpeedRatio,
                                     AdaptiveType adaptiveType, boolean usesMana) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(adaptiveType, "adaptiveType");
        StatBlock b = Objects.requireNonNull(bonus, "bonus");
        ChampionLevelStats lvl = StatCalculator.atLevel(base, level);
        double ratio = attackSpeedRatio > 0 && Double.isFinite(attackSpeedRatio)
                ? attackSpeedRatio : base.attackSpeed();

        double bonusMana = usesMana ? b.get(StatType.MANA) : 0;
        double maxMana = lvl.mp() + bonusMana;
        double manaPool = usesMana ? maxMana : 0;
        double manaRegen = usesMana ? lvl.mpRegen() * (1 + b.get(StatType.MANA_REGEN) / 100.0)
                + b.get(StatType.MANA_REGEN_FLAT) : lvl.mpRegen();
        // Warmog's verstärkt nur Leben aus Items; Runen-Leben kommt danach dazu, Overgrowth wirkt aufs gesamte Leben.
        double maxHealth = (lvl.hp() + b.get(StatType.HEALTH) * (1 + b.get(StatType.ITEM_HEALTH_AMP) / 100.0)
                + b.get(StatType.RUNE_HEALTH)
                + b.get(isMelee(lvl.attackRange()) ? StatType.RUNE_HEALTH_MELEE : StatType.RUNE_HEALTH_RANGED)
                + bonusMana * b.get(StatType.HEALTH_PER_BONUS_MANA) / 100.0)
                * (1 + b.get(StatType.MAX_HEALTH_PERCENT) / 100.0);
        maxHealth = lvl.hp() + (maxHealth - lvl.hp()) * (1 + b.get(StatType.BONUS_HEALTH_AMP) / 100.0);
        // Pyke: Leben aus Items wird zu Angriffsschaden, das maximale Leben wächst nur mit dem Level.
        double adFromLostHealth = 0;
        if (b.get(StatType.HEALTH_TO_AD) > 0) {
            adFromLostHealth = (maxHealth - lvl.hp()) * b.get(StatType.HEALTH_TO_AD) / 100.0;
            maxHealth = lvl.hp();
        }
        double bonusHealth = maxHealth - lvl.hp();
        double healFactor = 1 + (b.get(StatType.HEAL_RECEIVED_AMP)
                + bonusHealth * b.get(StatType.HEAL_AMP_PER_BONUS_HEALTH) / 100.0) / 100.0;
        // Briar hat keine Grundregeneration, auch keine Prozente darauf.
        double baseHealthRegen = b.get(StatType.NO_BASE_HEALTH_REGEN) > 0 ? 0 : lvl.hpRegen();
        double healthRegen = (baseHealthRegen * (1 + b.get(StatType.HEALTH_REGEN) / 100.0)
                + b.get(StatType.HEALTH_REGEN_FLAT)) * healFactor;

        double moveBonusFactor = 1 + b.get(StatType.MOVE_BONUS_AMP) / 100.0;
        double baseRange = b.get(StatType.BASE_ATTACK_RANGE) > 0 ? b.get(StatType.BASE_ATTACK_RANGE) : lvl.attackRange();
        // Bonus-Angriffstempo ohne den Anteil aus Fähigkeitsstärke, die erst nach dem Lauftempo feststeht.
        double bonusAsBeforeAp = StatCalculator.bonusAttackSpeedPercent(base.attackSpeedPerLevel(), lvl.level())
                + b.get(StatType.ATTACK_SPEED)
                + b.get(isMelee(baseRange) ? StatType.ATTACK_SPEED_MELEE : StatType.ATTACK_SPEED_RANGED);
        double moveFlat = b.get(StatType.MOVE_SPEED)
                + b.get(StatType.MOVE_SPEED_PER_BONUS_AS) * bonusAsBeforeAp / 100.0;
        double moveSpeedRaw = rawMoveSpeed(base.moveSpeed(), moveFlat * moveBonusFactor,
                (b.get(StatType.MOVE_SPEED_PERCENT) + b.get(isMelee(baseRange) ? StatType.MOVE_SPEED_PERCENT_MELEE
                        : StatType.MOVE_SPEED_PERCENT_RANGED)) * moveBonusFactor);
        double moveSpeed = applyMoveSpeedCaps(moveSpeedRaw);
        double adaptiveForce = b.get(StatType.ADAPTIVE_FORCE)
                + moveSpeed * b.get(StatType.ADAPTIVE_PER_MOVE_SPEED) / 100.0;

        // Ohne Mana zählt Manaregeneration auch für Dawncore nicht (Practice Tool: Akali).
        double baseManaRegenFactor = usesMana ? b.get(StatType.MANA_REGEN) / 100.0 : 0;
        double apFromRegen = baseManaRegenFactor * b.get(StatType.AP_PER_100_BASE_MANA_REGEN);
        double apBeforeAmp = b.get(StatType.ABILITY_POWER) + apFromRegen
                + bonusHealth * b.get(StatType.AP_PER_BONUS_HEALTH) / 100.0
                + bonusMana * b.get(StatType.AP_PER_BONUS_MANA) / 100.0;
        double ampFactor = b.get(StatType.ABILITY_POWER_AMP) / 100.0;

        // Laut Wiki zählen die Awe-Passiven und Void Infusion nicht zur Wahl der adaptiven Kraft, Rabadon's Bonus schon.
        double adForChoice = b.get(StatType.ATTACK_DAMAGE)
                + lvl.attackDamage() * b.get(StatType.AD_PER_BASE_AD) / 100.0
                + bonusHealth * b.get(StatType.AD_PER_BONUS_HEALTH) / 100.0;
        double apForChoice = b.get(StatType.ABILITY_POWER) + apFromRegen + apBeforeAmp * ampFactor;
        boolean adaptiveToAp = apForChoice > adForChoice
                || (apForChoice == adForChoice && adaptiveType == AdaptiveType.MAGIC);

        double critRaw = lvl.critChance() + b.get(StatType.CRIT_CHANCE);
        double critExcessAd = 0;
        if (b.get(StatType.CRIT_DOUBLE) > 0) {
            critRaw *= 2;
            // Laut Wiki je 1 % über 100 % ein halber Angriffsschaden.
            critExcessAd = Math.max(0, critRaw - CRIT_CHANCE_CAP) * 0.5;
        }
        double crit = clamp(critRaw, 0, CRIT_CHANCE_CAP);
        double bonusAd = adForChoice + manaPool * b.get(StatType.AD_PER_MAX_MANA) / 100.0
                + (adaptiveToAp ? 0 : adaptiveForce * AdaptiveType.AD_PER_POINT) + adFromLostHealth + critExcessAd;
        bonusAd += (lvl.attackDamage() + bonusAd) * b.get(StatType.ATTACK_DAMAGE_AMP) / 100.0;
        double abilityPower = (apBeforeAmp + (adaptiveToAp ? adaptiveForce : 0)) * (1 + ampFactor);
        double healShieldPower = b.get(StatType.HEAL_SHIELD_POWER)
                + bonusMana * b.get(StatType.HSP_PER_BONUS_MANA) / 100.0
                + baseManaRegenFactor * b.get(StatType.HSP_PER_100_BASE_MANA_REGEN);
        double resistFactor = 1 + b.get(StatType.RESIST_PERCENT) / 100.0;
        double bonusResistFactor = 1 + b.get(StatType.BONUS_RESIST_AMP) / 100.0;
        double bonusArmor = ((lvl.armor() + b.get(StatType.ARMOR)) * resistFactor
                * (1 + b.get(StatType.ARMOR_PERCENT) / 100.0) - lvl.armor()) * bonusResistFactor
                + b.get(StatType.RESIST_FLAT);
        double armor = lvl.armor() + bonusArmor;
        double bonusMr = ((lvl.magicResist() + b.get(StatType.MAGIC_RESIST)) * resistFactor - lvl.magicResist())
                * bonusResistFactor + b.get(StatType.RESIST_FLAT);
        if (b.get(StatType.SHOCK_RESIST_FLAT) > 0) {
            double share = b.get(StatType.SHOCK_RESIST_PERCENT) / 100.0;
            double cap = b.get(StatType.SHOCK_RESIST_CAP);
            double fromArmor = Math.min(cap, b.get(StatType.SHOCK_RESIST_FLAT) + bonusArmor * share);
            double fromMr = Math.min(cap, b.get(StatType.SHOCK_RESIST_FLAT) + bonusMr * share);
            bonusArmor += fromArmor;
            armor += fromArmor;
            bonusMr += fromMr;
        }
        double magicResist = lvl.magicResist() + bonusMr;

        double bonusAs = bonusAsBeforeAp + b.get(StatType.AS_PER_100_AP) * abilityPower / 100.0;

        // Passiven, die Angriffsschaden aus anderen Werten ziehen; Prozente zuletzt auf den gesamten Angriffsschaden.
        bonusAd += armor * b.get(StatType.AD_PER_ARMOR) / 100.0
                + magicResist * b.get(StatType.AD_PER_MAGIC_RESIST) / 100.0
                + Math.max(0, moveSpeed - base.moveSpeed()) * b.get(StatType.AD_PER_BONUS_MOVE_SPEED) / 100.0
                + maxHealth * b.get(StatType.AD_PER_MAX_HEALTH) / 100.0;
        double adPercent = b.get(StatType.AD_PERCENT) + crit * b.get(StatType.AD_PERCENT_PER_CRIT)
                + bonusAs * b.get(StatType.AD_PERCENT_PER_BONUS_AS);
        bonusAd += (lvl.attackDamage() + bonusAd) * adPercent / 100.0;
        // Varus: aus dem gesamten Bonus-Angriffstempo.
        double fromAs = bonusAs * b.get(StatType.AD_AP_PER_BONUS_AS) / 100.0;
        bonusAd += fromAs;
        abilityPower += fromAs * (1 + ampFactor);
        // Ryze und Vladimir: aus Fähigkeitsstärke, erst nach allen Umrechnungen in Fähigkeitsstärke.
        maxMana *= 1 + b.get(StatType.MANA_PERCENT_PER_100_AP) * abilityPower / 100.0 / 100.0;
        double healthFromAp = abilityPower * b.get(StatType.HEALTH_PER_AP) / 100.0;
        maxHealth += healthFromAp;
        bonusHealth += healthFromAp;
        double attackSpeedRaw = StatCalculator.attackSpeed(base.attackSpeed(), ratio, bonusAs)
                * (1 + b.get(StatType.TOTAL_ATTACK_SPEED) / 100.0);
        double onHit = abilityPower * b.get(StatType.ON_HIT_MAGIC_PER_AP) / 100.0
                + Math.max(0, moveSpeed - base.moveSpeed()) * b.get(StatType.ON_HIT_MAGIC_PER_BONUS_MOVE_SPEED) / 100.0;

        StatType hastePerBonusAd = isMelee(baseRange)
                ? StatType.HASTE_PER_BONUS_AD_MELEE : StatType.HASTE_PER_BONUS_AD_RANGED;
        double haste = b.get(StatType.ABILITY_HASTE) + bonusAd * b.get(hastePerBonusAd) / 100.0;

        return new FinalStats(
                StatCalculator.clampLevel(lvl.level()),
                maxHealth, bonusHealth, healthRegen,
                maxMana, bonusMana, manaRegen,
                lvl.attackDamage() + bonusAd, bonusAd,
                abilityPower,
                armor, bonusArmor, magicResist, bonusMr,
                bonusAs, attackSpeedRaw, clamp(attackSpeedRaw, ATTACK_SPEED_FLOOR,
                        b.get(StatType.ATTACK_SPEED_LIMIT) > 0 ? b.get(StatType.ATTACK_SPEED_LIMIT) : ATTACK_SPEED_CAP),
                baseRange + b.get(StatType.ATTACK_RANGE),
                moveSpeedRaw, moveSpeed,
                haste,
                crit,
                healShieldPower,
                b.plus(StatBlock.of(StatType.LIFE_STEAL, b.get(StatType.LIFE_STEAL) * (healFactor - 1)))
                        .plus(StatBlock.of(StatType.ARMOR_PENETRATION,
                                crit * b.get(StatType.ARMOR_PEN_PER_CRIT) / 100.0))
                        .plus(StatBlock.of(StatType.ON_HIT_MAGIC, onHit))
                        .plus(StatBlock.of(StatType.ATTACK_HEAL,
                                crit * b.get(StatType.ATTACK_HEAL_PER_CRIT) / 100.0)));
    }

    /** Nahkampf nach der Grundreichweite. */
    public static boolean isMelee(double attackRange) {
        return attackRange <= MELEE_MAX_RANGE;
    }

    /** Begrenzt das Angriffstempo auf {@link #ATTACK_SPEED_FLOOR}..{@link #ATTACK_SPEED_CAP}. */
    public static double capAttackSpeed(double rawAttackSpeed) {
        return clamp(rawAttackSpeed, ATTACK_SPEED_FLOOR, ATTACK_SPEED_CAP);
    }

    /** Lauftempo vor den Soft-Caps: {@code (basis + flach) * (1 + prozent/100)}. */
    public static double rawMoveSpeed(double baseMoveSpeed, double flatBonus, double percentBonus) {
        return (baseMoveSpeed + flatBonus) * (1 + percentBonus / 100.0);
    }

    /**
     * Soft-Caps des Lauftempos (Wiki "Movement speed"):
     * <ul>
     *   <li>über 490: {@code x * 0.5 + 230}</li>
     *   <li>über 415 bis 490: {@code x * 0.8 + 83}</li>
     *   <li>220 bis 415: unverändert</li>
     *   <li>0 bis unter 220: {@code x * 0.5 + 110}</li>
     *   <li>unter 0: {@code x * 0.01 + 110}</li>
     * </ul>
     * Die Abschnitte gehen stetig ineinander über (415 → 415, 490 → 475, 220 → 220, 0 → 110).
     */
    public static double applyMoveSpeedCaps(double raw) {
        if (raw > 490) {
            return raw * 0.5 + 230;
        }
        if (raw > 415) {
            return raw * 0.8 + 83;
        }
        if (raw >= 220) {
            return raw;
        }
        if (raw >= 0) {
            return raw * 0.5 + 110;
        }
        return raw * 0.01 + 110;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
