package com.leaguetool.calc;

import com.leaguetool.model.BaseStats;
import com.leaguetool.model.Item;
import com.leaguetool.model.ItemGold;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TargetTest {

    private static final double EPS = 1e-9;
    private static final BaseStats BASE =
            new BaseStats(600, 100, 300, 40, 340, 30, 4, 30, 1, 125, 8, 1, 8, 1, 0, 0, 60, 3, 0.625, 0);

    @Test
    void reductionThenPenetrationThenLethality() {
        StatBlock bonus = StatBlock.of(StatType.TARGET_ARMOR_REDUCTION, 30).plus(StatBlock.of(StatType.ARMOR_PENETRATION, 35))
                .plus(StatBlock.of(StatType.LETHALITY, 10));
        // 100 Rüstung → 70 → 45,5 → 35,5
        assertEquals(1000 / 1.355, new Target(0, 100, 0).dealt(1000, Target.Damage.PHYSICAL, stats(bonus), List.of()), EPS);
    }

    @Test
    void magicUsesItsOwnPenetrationAndTrueDamageIgnoresResistances() {
        FinalStats stats = stats(StatBlock.of(StatType.MAGIC_PENETRATION, 80).plus(StatBlock.of(StatType.LETHALITY, 80)));
        Target target = new Target(0, 100, 60);
        assertEquals(100, target.dealt(100, Target.Damage.MAGIC, stats, List.of()), EPS, "nicht unter 0");
        assertEquals(100, target.dealt(100, Target.Damage.TRUE, stats(StatBlock.EMPTY), List.of()), EPS);
    }

    @Test
    void lordDominiksScalesWithBonusHealthUpTo15Percent() {
        FinalStats stats = stats(StatBlock.EMPTY);
        List<Item> build = List.of(item(3036));
        assertEquals(105, new Target(500, 0, 0).dealt(100, Target.Damage.PHYSICAL, stats, build), EPS);
        assertEquals(115, new Target(4000, 0, 0).dealt(100, Target.Damage.TRUE, stats, build), EPS);
    }

    @Test
    void onlyDamageNumbersGetATargetValue() {
        assertEquals(Optional.of(Target.Damage.MAGIC), Target.damageType("Magic Damage", "80 (+ 50% AP)", "Physical"));
        assertEquals(Optional.of(Target.Damage.PHYSICAL), Target.damageType("Total Damage", "80", "Physical"));
        assertEquals(Optional.empty(), Target.damageType("Damage Reduction", "25", "Magic"));
        assertEquals(Optional.empty(), Target.damageType("Magic Damage", "4% (+ 3% per 100 AP) of health", "Magic"));
        assertEquals(Optional.of(Target.Damage.MAGIC), Target.damageType("Minion Damage", "80", "Magic"));
    }

    @Test
    void spellbladeUsesBaseAdAndOnlyOnce() {
        FinalStats stats = stats(StatBlock.of(StatType.CRIT_CHANCE, 50));
        List<AttackHits.Hit> hits = AttackHits.of(List.of(item(3508), item(3078)), stats, List.of(),
                AdaptiveType.PHYSICAL, null);
        assertEquals(1, hits.size());
        assertEquals(1.25 * stats.totalAd() + 25, hits.get(0).raw(), EPS);
    }

    @Test
    void per100RatiosGrowWithTheStat() {
        var l = com.leaguetool.data.wiki.WikiLevelingParser.parse(
                "{{st|Slow|{{ap|10 to 42}}% {{as|(+ 5% per 100 AP)}}|Plus|10 {{as|(+ 0.5 per 100 AP)}}}}", 5);
        FinalStats stats = stats(StatBlock.of(StatType.ABILITY_POWER, 200));
        assertEquals(20, WikiAbilityMath.preview(l.get(0), stats, "Kalista").values().get(0), EPS);
        assertEquals(11, WikiAbilityMath.preview(l.get(1), stats, "Kalista").values().get(0), EPS);
    }

    @Test
    void ratiosInsideRatiosDoNotAddToTheValue() {
        var l = com.leaguetool.data.wiki.WikiLevelingParser.parse("{{st|Magic Damage|2 "
                + "{{as|(+ 1% {{as|(+ 0.25% per 100 AP)}} of target's maximum health)}}}}", 5).get(0);
        var preview = WikiAbilityMath.preview(l, stats(StatBlock.of(StatType.ABILITY_POWER, 200)), "Amumu");
        assertEquals(2, preview.values().get(0), EPS);
        assertEquals(false, preview.complete());
    }

    @Test
    void infinityEdgeModifierFromItemDataIsResolved() {
        var l = com.leaguetool.data.wiki.WikiLevelingParser.parse("{{st|Damage|{{ap|4*(1+"
                + "{{#expr:{{#invoke:ItemData|get|item=Infinity Edge|datatype=critdamage}}*0.3/100}}+0.3) to 16}}}}", 5);
        assertEquals(5.56, l.get(0).valuesPerRank().get(0), EPS);
        var crit = com.leaguetool.data.wiki.WikiLevelingParser.parse(
                "{{st|Damage|{{ap|22*{{#expr:{{ccd|Yone|crit_base}}/100*{{ccd|Yone|crit_mod}}}} to 30}}}}", 5);
        assertEquals(41.8, crit.get(0).valuesPerRank().get(0), EPS);
        var yone = com.leaguetool.data.wiki.WikiLevelingParser.parse("{{st|Damage|25 {{as|(+ {{critical damage|"
                + "{{ccd|Yone|crit_base}}*(105/100)|105|mod={{ccd|Yone|crit_mod}}}} AD)}}}}", 5);
        assertEquals(199.5, yone.get(0).ratios().get(0).percentsPerRank().get(0), EPS);
        assertEquals(Optional.of(Target.Damage.PHYSICAL),
                Target.damageType("Increased Damage Per Spin", "4", "Physical"));
    }

    @Test
    void healthSharesKeepTheFlatPartAndGrowWithTheStat() {
        var l = com.leaguetool.data.wiki.WikiLevelingParser.parse("{{st|Magic Damage Per Tick|5 "
                + "{{as|(+ {{ap|0.5 to 1}}% {{as|(+ {{fd|0.25}}% per 100 AP)}} of target's '''maximum''' health)}}}}", 5)
                .get(0);
        assertEquals(List.of(5.0, 5.0, 5.0, 5.0, 5.0), l.valuesPerRank());
        var share = HealthShare.of(l, 5, stats(StatBlock.of(StatType.ABILITY_POWER, 200)), "Amumu").orElseThrow();
        assertEquals(HealthShare.Health.MAXIMUM, share.parts().get(0).health());
        assertEquals(1.0, share.parts().get(0).percentPerRank().get(0), EPS);
        assertEquals(1.5, share.parts().get(0).percentPerRank().get(4), EPS);
        assertEquals(true, share.complete());
    }

    @Test
    void wholeValuesAndLevelStepsAreRecognized() {
        var whole = com.leaguetool.data.wiki.WikiLevelingParser.parse(
                "{{st|Magic Damage|{{ap|4 to 8}}% of target's '''current''' health}}", 3).get(0);
        assertEquals(HealthShare.Health.CURRENT,
                HealthShare.of(whole, 3, stats(StatBlock.EMPTY), "Camille").orElseThrow().wholeValue());
        var shen = com.leaguetool.data.wiki.WikiLevelingParser.parse("{{st|Magic Damage|{{pp|10 to 40 for 6|1 to 16}} "
                + "{{as|(+ 2% of target's '''maximum''' health)}}}}", 5).get(0);
        assertEquals(10, shen.levelValues().get(0), EPS);
        assertEquals(28, shen.levelValues().get(10), EPS);
        assertEquals(40, shen.levelValues().get(17), EPS);
        Target target = new Target(0, 0, 0, 3000, 40);
        assertEquals(1800, target.health(HealthShare.Health.MISSING), EPS);
        assertEquals(1200, target.health(HealthShare.Health.CURRENT), EPS);
    }

    @Test
    void rangesInsideFormulasAreCalculated() {
        var l = com.leaguetool.data.wiki.WikiLevelingParser.parse("{{st|Minimum Damage|{{ap|(200 to 500)*0.1}} "
                + "{{as|(+ {{ap|(25 to 35)*0.8}}% of target's '''missing''' health)}}}}", 3).get(0);
        assertEquals(List.of(20.0, 35.0, 50.0), l.valuesPerRank());
        var share = HealthShare.of(l, 3, stats(StatBlock.EMPTY), "Jinx").orElseThrow();
        assertEquals(20, share.parts().get(0).percentPerRank().get(0), EPS);
        assertEquals(28, share.parts().get(0).percentPerRank().get(2), EPS);
    }

    @Test
    void championStacksGrowSharesAndMixedDamageIsSplit() {
        var l = com.leaguetool.data.wiki.WikiLevelingParser.parse("{{st|Magic Damage|25 "
                + "{{as|(+ 1.5% {{as|(+ 1% per mark)}} of target's '''current''' health)}}}}", 5).get(0);
        var share = HealthShare.of(l, 5, stats(StatBlock.EMPTY), "Kindred", 4).orElseThrow();
        assertEquals(5.5, share.parts().get(0).percentPerRank().get(0), EPS);
        assertEquals(true, share.complete());
        assertEquals(java.util.Map.of(Target.Damage.PHYSICAL, 50.0, Target.Damage.MAGIC, 50.0),
                MixedDamage.split(100, 0, 0, "Physical Magic"));
        assertEquals(java.util.Map.of(Target.Damage.TRUE, 30.0, Target.Damage.MAGIC, 70.0),
                MixedDamage.split(100, 30, 0, "Magic"));
    }

    @Test
    void spiritVisageRaisesRegenerationAndLifeSteal() {
        var bonus = StatBlock.of(StatType.HEALTH_REGEN, 100).plus(StatBlock.of(StatType.HEAL_RECEIVED_AMP, 25))
                .plus(StatBlock.of(StatType.LIFE_STEAL, 7));
        FinalStats f = stats(bonus);
        assertEquals(stats(StatBlock.EMPTY).healthRegen() * 2.5, f.healthRegen(), EPS);
        assertEquals(8.75, f.bonus().get(StatType.LIFE_STEAL), EPS);
    }

    @Test
    void attackDamagePercentAndLevelDamageAreRead() {
        FinalStats f = stats(StatBlock.of(StatType.ATTACK_DAMAGE, 100).plus(StatBlock.of(StatType.ABILITY_POWER, 100)));
        var ad = new com.leaguetool.data.wiki.WikiLeveling("Bonus Physical Damage", List.of(40.0, 50.0), List.of(),
                "40 / 50% AD");
        assertEquals(0.4 * f.totalAd(), TextDamage.ofAttackDamage(ad, List.of(), f).orElseThrow().get(0), EPS);
        var result = TextDamage.byLevel("0 – 63 (based on level) (+ 80 – 220) (+ 120% bonus AD) (+ 70% AP)",
                java.util.Collections.nCopies(18, 30.0), 5, 11, f).orElseThrow();
        assertEquals(110, result.flat().get(0), EPS);
        assertEquals(110 + 1.2 * f.bonusAd() + 0.7 * f.abilityPower(), result.total().get(0), EPS);
    }

    @Test
    void percentPenetrationStacksMultiplicatively() {
        var both = StatBlock.of(StatType.ARMOR_PENETRATION, 30).plus(StatBlock.of(StatType.ARMOR_PENETRATION, 35));
        assertEquals(54.5, both.get(StatType.ARMOR_PENETRATION), EPS);
    }

    @Test
    void innatePassivesReadTheirNumbersFromTheWikiText() {
        var rammus = com.leaguetool.data.wiki.WikiAbilityParser.parse("{{X|skill = I|champion = Rammus"
                + "|name = Spiked Shell|description = Rammus gains bonus attack damage equal to the sum of 15% total armor"
                + " and 15% total magic resistance.}}", "Rammus", com.leaguetool.model.AbilitySlot.P, "Spiked Shell");
        var result = InnatePassives.of("Rammus", List.of(rammus), java.util.Map.of(), 11);
        assertEquals(15, result.stats().get(StatType.AD_PER_ARMOR), EPS);
        assertEquals(List.of("Spiked Shell"), result.applied());
        var changed = com.leaguetool.data.wiki.WikiAbilityParser.parse("{{X|skill = I|champion = Rammus"
                + "|name = Spiked Shell|description = Rammus rolls.}}", "Rammus", com.leaguetool.model.AbilitySlot.P,
                "Spiked Shell");
        assertEquals(List.of("Spiked Shell"),
                InnatePassives.of("Rammus", List.of(changed), java.util.Map.of(), 11).unread());
    }

    @Test
    void briarHealsMoreFromMissingHealthButHasNoBaseRegeneration() {
        var briar = passive("Briar", "I", "Crimson Curse", "Briar has no base health regeneration, but she gains "
                + "0% – 40% (based on level) (+ 0% – 2.5% (based on level) per 100 bonus health) increased "
                + "self-healing.");
        StatBlock bonus = InnatePassives.of("Briar", List.of(briar), java.util.Map.of("P1", 50), 1).stats();
        assertEquals(20, bonus.get(StatType.HEAL_RECEIVED_AMP), EPS);
        assertEquals(1.25, bonus.get(StatType.HEAL_AMP_PER_BONUS_HEALTH), EPS);
        FinalStats f = stats(bonus.plus(StatBlock.of(StatType.HEALTH, 400)).plus(StatBlock.of(StatType.LIFE_STEAL, 10))
                .plus(StatBlock.of(StatType.HEALTH_REGEN, 100)));
        assertEquals(0, f.healthRegen(), EPS);
        // 20 % + 4 × 1,25 % auf den Lebensraub
        assertEquals(12.5, f.bonus().get(StatType.LIFE_STEAL), EPS);
    }

    @Test
    void passivesChangeRangeAttackSpeedCapAndPenetration() {
        var elise = passive("Elise", "R", "Spider Form", "Spider Form: Elise transforms into a spider, gaining 25 base "
                + "movement speed, melee basic attacks with 125 range, and access to her arachnid abilities.");
        FinalStats spider = stats(InnatePassives.of("Elise", List.of(elise), java.util.Map.of("R0", 1), 1).stats());
        assertEquals(125, spider.attackRange(), EPS);

        FinalStats uncapped = stats(StatBlock.of(StatType.ATTACK_SPEED, 1000)
                .plus(StatBlock.of(StatType.ATTACK_SPEED_LIMIT, 10)));
        assertEquals(uncapped.attackSpeedRaw(), uncapped.attackSpeed(), EPS);

        FinalStats nilah = stats(StatBlock.of(StatType.ARMOR_PEN_PER_CRIT, 30)
                .plus(StatBlock.of(StatType.CRIT_CHANCE, 50)));
        assertEquals(15, nilah.bonus().get(StatType.ARMOR_PENETRATION), EPS);
    }

    @Test
    void passivesAddDamageAndHealingPerAttack() {
        var janna = passive("Janna", "I", "Tailwind", "Janna's basic attacks on-hit and Zephyr deal bonus magic damage "
                + "equal to 30% of her bonus movement speed.");
        FinalStats base = stats(StatBlock.EMPTY);
        FinalStats fast = stats(InnatePassives.of("Janna", List.of(janna), java.util.Map.of(), 1).stats()
                .plus(StatBlock.of(StatType.MOVE_SPEED, 40)));
        double expected = 0.3 * (fast.moveSpeed() - base.moveSpeed());
        assertEquals(expected, fast.bonus().get(StatType.ON_HIT_MAGIC), EPS);

        FinalStats heated = stats(StatBlock.of(StatType.ON_HIT_MAGIC, 5)
                .plus(StatBlock.of(StatType.ON_HIT_TARGET_HEALTH, 4)));
        var against = AttackHits.of(List.of(), heated, List.of(), AdaptiveType.MAGIC,
                new Target(0, 0, 0, 2000, 100));
        assertEquals(85, against.get(against.size() - 1).raw(), EPS);

        FinalStats nilah = stats(StatBlock.of(StatType.ATTACK_HEAL_PER_CRIT, 20)
                .plus(StatBlock.of(StatType.CRIT_CHANCE, 50)));
        assertEquals(10, nilah.bonus().get(StatType.ATTACK_HEAL), EPS);
    }

    private static com.leaguetool.data.wiki.WikiAbility passive(String champion, String skill, String name,
                                                                String description) {
        return com.leaguetool.data.wiki.WikiAbilityParser.parse("{{X|skill = " + skill + "|champion = " + champion
                + "|name = " + name + "|description = " + description + "}}", champion,
                com.leaguetool.model.AbilitySlot.P, name);
    }

    private static FinalStats stats(StatBlock bonus) {
        return ChampionBuildCalculator.compute(BASE, 1, bonus, 0.625, AdaptiveType.PHYSICAL);
    }

    private static Item item(int id) {
        return new Item(id, "Item " + id, "", "", new ItemGold(1, 1, 0, true), List.of(), Map.of(), List.of(), List.of(),
                Set.of(11), true, 1, "", false, "", 0);
    }

    @Test
    void cleaveOnOtherEnemiesDoesNotCountInTheFight() {
        Fight.Result r = Fight.of(10, stats(StatBlock.EMPTY), List.of(), List.of(new AttackHits.Hit(
                "Tiamat: Cleave auf Nebenziele", 100, Target.Damage.PHYSICAL)), List.of(),
                new AttackStyle(0, 0, 1, List.of()), null);
        assertEquals(0, r.hits(), 1e-9);
    }
}
