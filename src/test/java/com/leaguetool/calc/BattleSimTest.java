package com.leaguetool.calc;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ablauf mit glatten Zahlen: 100 AD, ein Angriff je Sekunde, keine Resistenzen. */
class BattleSimTest {

    private static final double EPS = 1e-6;
    private static final BattleSim.Skill Q = new BattleSim.Skill("Q", "Test-Q", 200, Target.Damage.MAGIC, 4, 0.5, 60);

    private static FinalStats stats(StatBlock bonus) {
        return new FinalStats(11, 1000, 0, 0, 100, 0, 0, 100, 0, 0, 0, 0, 0, 0, 0, 1, 1, 550, 0, 0, 0, 0, 0, bonus);
    }

    private static BattleSim.Side fighter(BattleSim.Body body, StatBlock bonus, List<Integer> runes, List<AttackHits.Hit> hits,
                                          BattleSim.Skill... skills) {
        FinalStats stats = stats(bonus);
        AttackStyle style = new AttackStyle(100, 0, 1, List.of());
        return new BattleSim.Side((stacks, percent) -> new BattleSim.Snapshot(stats, style, hits, List.of(skills), 0,
                new Target(0, 0, 0, 1000, percent)), body, List.of(), runes, Map.of());
    }

    private static BattleSim.Side attacker(BattleSim.Skill... skills) {
        return fighter(body(0, 0, List.of()), StatBlock.EMPTY, List.of(), List.of(), skills);
    }

    private static BattleSim.Body body(double plating, double wounds, List<BattleSim.Rescue> lifelines) {
        return new BattleSim.Body(1000, 100, 0, 100, 0, 0, 0, plating, plating > 0 ? 3 : 0, wounds, lifelines, List.of());
    }

    private static BattleSim.Side dummy(double health) {
        return new BattleSim.Side(null, BattleSim.Body.dummy(health, 100), List.of(), List.of(), Map.of());
    }

    private static BattleSim.Plan plan(BattleSim.Mode mode, double seconds, String... combo) {
        return new BattleSim.Plan(mode, seconds, List.of(combo), false);
    }

    @Test
    void attacksRepeatWithAttackSpeedUntilTheTimeIsUp() {
        BattleSim.Result r = BattleSim.run(attacker(), dummy(5000), plan(BattleSim.Mode.TIME, 3));
        assertEquals(4, r.mine().attacks()); // bei 0, 1, 2 und 3 s
        assertEquals(400, r.mine().damage(), EPS);
        assertEquals(3, r.duration(), EPS);
        assertNull(r.mine().killTime());
        assertEquals(4600, r.enemy().healthLeft(), EPS);
    }

    @Test
    void killTimeIsTheHitThatTakesTheLastHealth() {
        BattleSim.Result r = BattleSim.run(attacker(), dummy(250), plan(BattleSim.Mode.TIME, 10));
        assertEquals(2, r.mine().killTime(), EPS);
        assertEquals(0, r.enemy().healthLeft(), EPS);
        assertEquals(2, r.duration(), EPS); // mit dem Tod ist der Kampf zu Ende
        assertEquals(3, r.mine().attacks());
    }

    @Test
    void comboWaitsForCastTimesAndCooldowns() {
        BattleSim.Result r = BattleSim.run(attacker(Q), dummy(5000), plan(BattleSim.Mode.COMBO, 10, "Q", "A", "W", "Q"));
        assertEquals(List.of("Q", "Angriff", "Q"), r.events().stream().map(BattleSim.Event::action).toList());
        assertEquals(0.5, r.events().get(1).time(), EPS); // nach der Zauberzeit
        assertEquals(4, r.events().get(2).time(), EPS); // nach der Abklingzeit
        assertEquals(500, r.mine().damage(), EPS);
    }

    @Test
    void missingManaIsReportedButDoesNotStopTheFight() {
        BattleSim.Result r = BattleSim.run(attacker(Q), dummy(5000), plan(BattleSim.Mode.TIME, 5));
        assertEquals(2, r.mine().casts());
        assertEquals(120, r.mine().manaUsed(), EPS);
        assertEquals(4, r.mine().manaOut(), EPS);
    }

    @Test
    void theStarterWinsAnEvenDuelAndItEndsThere() {
        BattleSim.Result mine = BattleSim.run(attacker(), attacker(), plan(BattleSim.Mode.DUEL, 60));
        assertEquals(9, mine.mine().killTime(), EPS);
        assertEquals(9, mine.duration(), EPS);
        assertNull(mine.enemy().killTime());
        BattleSim.Result theirs = BattleSim.run(attacker(), attacker(), new BattleSim.Plan(BattleSim.Mode.DUEL, 60, List.of(), true));
        assertEquals(9, theirs.enemy().killTime(), EPS);
        assertNull(theirs.mine().killTime());
    }

    @Test
    void platingReducesTheHitsAfterTheFirst() {
        BattleSim.Side plated = fighter(body(30, 0, List.of()), StatBlock.EMPTY, List.of(), List.of());
        BattleSim.Result r = BattleSim.run(attacker(), plated, plan(BattleSim.Mode.TIME, 4));
        assertEquals(100 + 3 * 70 + 100, r.mine().damage(), EPS);
    }

    @Test
    void lifelineShieldTriggersOnceAtLowHealth() {
        BattleSim.Side saved = fighter(body(0, 0, List.of(new BattleSim.Rescue("Lifeline", 250, true, false))), StatBlock.EMPTY,
                List.of(), List.of());
        BattleSim.Result r = BattleSim.run(attacker(), saved, plan(BattleSim.Mode.TIME, 20));
        assertEquals(250, r.enemy().shielded(), EPS);
        assertEquals(12, r.mine().killTime(), EPS); // 1250 Leben samt Schild
    }

    @Test
    void woundsCutHealing() {
        StatBlock lifeSteal = StatBlock.of(StatType.LIFE_STEAL, 50);
        BattleSim.Side healer = fighter(body(0, 0, List.of()), lifeSteal, List.of(), List.of());
        BattleSim.Side wounding = fighter(body(0, 40, List.of()), StatBlock.EMPTY, List.of(), List.of());
        double full = BattleSim.run(healer, attacker(), plan(BattleSim.Mode.DUEL, 5)).mine().healed();
        double cut = BattleSim.run(healer, wounding, plan(BattleSim.Mode.DUEL, 5)).mine().healed();
        assertTrue(full > 0);
        assertEquals(full * 0.6, cut, EPS);
    }

    @Test
    void conquerorGrowsDuringTheFight() {
        BattleSim.Side conqueror = fighter(body(0, 0, List.of()), StatBlock.EMPTY, List.of(RuneProcs.CONQUEROR), List.of());
        BattleSim.Result r = BattleSim.run(conqueror, dummy(5000), plan(BattleSim.Mode.TIME, 3));
        assertEquals(4, r.mine().stacks().get(RuneProcs.CONQUEROR)); // Fernkampf: 1 je Angriff
    }

    @Test
    void effectsTriggerAsTheirLabelSays() {
        BattleSim.Side side = fighter(body(0, 0, List.of()), StatBlock.EMPTY, List.of(), List.of(
                new AttackHits.Hit("Wit's End: je Angriff", 10, Target.Damage.MAGIC),
                new AttackHits.Hit("Kraken Slayer: jeder 3. Angriff", 50, Target.Damage.PHYSICAL),
                new AttackHits.Hit("Electrocute", 70, Target.Damage.MAGIC, 20),
                new AttackHits.Hit("Sunfire Aegis: Immolate je Sekunde", 5, Target.Damage.MAGIC)));
        Map<String, Double> sources = BattleSim.run(side, dummy(5000), plan(BattleSim.Mode.TIME, 6)).mine().sources();
        assertEquals(70, sources.get("Wit's End"), EPS);
        assertEquals(100, sources.get("Kraken Slayer"), EPS);
        assertEquals(70, sources.get("Electrocute"), EPS);
        assertEquals(30, sources.get("Sunfire Aegis"), EPS);
    }

    @Test
    void healthRunesFollowTheHealth() {
        assertEquals(Map.of(8014, 1, 8017, 0, 8299, 70, 2501, 70), BattleSim.healthStacks(30, 39));
        assertEquals(Map.of(8014, 0, 8017, 1, 8299, 0, 2501, 0), BattleSim.healthStacks(100, 61));
    }
}
