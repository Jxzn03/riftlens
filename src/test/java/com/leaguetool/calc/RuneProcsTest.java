package com.leaguetool.calc;

import com.leaguetool.model.BaseStats;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RuneProcsTest {

    private static final double EPS = 1e-9;

    @BeforeEach
    void defaults() {
        RuneEffects.install(RuneEffects.defaults(), RuneEffects.DEFAULT_SHARD_ROWS);
    }

    @Test
    void fullStacksHealAndFireABolt() {
        List<RuneProcs.Proc> melee = procs(125, 6, 1);
        assertEquals(9 * 1.36, melee.get(0).value(), EPS);
        assertEquals(30 * 0.667 * (1 + stats(550, 6, 18).bonusAttackSpeed() / 100), procs(550, 6, 18).get(0).value(), EPS);
        assertEquals(8, RuneProcs.of(page(8010, 12), stats(125, 0, 1), 1).get(0).value(), EPS);
        assertEquals(5, RuneProcs.of(page(8010, 12), stats(550, 0, 1), 1).get(0).value(), EPS);
    }

    @Test
    void nothingBelowFullStacks() {
        assertEquals(List.of(), procs(125, 5, 1));
        assertEquals(List.of(), RuneProcs.of(page(8010, 11), stats(125, 0, 1), 1));
    }

    private static List<RuneProcs.Proc> procs(double range, int stacks, int level) {
        return RuneProcs.of(page(8008, stacks), stats(range, stacks, level), level);
    }

    private static RunePage page(int rune, int stacks) {
        return RunePage.of(List.of(rune), List.of(), Map.of(rune, stacks), List.of());
    }

    /** Champion ohne Angriffstempo-Zuwachs, damit nur die Rune zählt. */
    private static FinalStats stats(double range, int tempoStacks, int level) {
        BaseStats base = new BaseStats(600, 100, 300, 40, 340, 30, 4, 30, 1, range, 8, 1, 8, 1, 0, 0, 60, 3, 0.625, 0);
        return ChampionBuildCalculator.compute(base, level, page(8008, tempoStacks).at(level), 0.625, AdaptiveType.PHYSICAL);
    }
}
