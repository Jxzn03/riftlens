package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.Entry;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import com.leaguetool.model.Rune;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LaneAdviceTest {

    /** Testrunen: 8112 und 8230 sind Keystones, sonst steht die Reihe in der letzten Ziffer. */
    private static Optional<Rune> rune(int id) {
        int slot = id == 8112 || id == 8230 ? 0 : id % 10;
        return Optional.of(new Rune(id, "", "", "", "", "", id / 100 * 100, slot));
    }

    private static Entry played(int id, int games) {
        return new Entry(String.valueOf(id), 0.5, 0.1, games);
    }

    private static Map<Integer, Entry> stats(Entry... entries) {
        return Arrays.stream(entries).collect(Collectors.toMap(e -> Integer.valueOf(e.key()), e -> e));
    }

    @Test
    void aKeystoneWithoutItsOwnPageGetsTheMostPlayedRunesOfItsTree() {
        LolalyticsBuild.RunePage usual = new LolalyticsBuild.RunePage(List.of(8112, 8101), List.of(8411), List.of(5008), 0.5, 900, true);
        LolalyticsBuild base = build(100_000, 0.5);
        Map<Integer, Entry> secondary = stats(played(8411, 900), played(8412, 300), played(8413, 800), played(8501, 500), played(8211, 5000));
        LolalyticsBuild general = withRunes(base, stats(played(8112, 90_000), played(8230, 10_000), played(8211, 50), played(8221, 70),
                played(8212, 60), played(8213, 40), played(8111, 9000)), secondary, usual);
        LolalyticsBuild matchup = withRunes(build(5000, 0.5), Map.of(8112, new Entry("8112", 0.48, 0.5, 2500),
                8230, new Entry("8230", 0.56, 0.5, 2500)), Map.of(), usual);
        LaneAdvice.Advice advice = LaneAdvice.of(general, matchup, LaneAdviceTest::rune);
        assertEquals(8230, advice.keystone().orElseThrow().best());
        assertTrue(advice.assembled());
        assertEquals(List.of(8230, 8221, 8212, 8213), advice.page().orElseThrow().primary());
        assertEquals(List.of(8411, 8413), advice.page().orElseThrow().sub());
        assertEquals(usual, advice.standardPage().orElseThrow());
    }

    private static LolalyticsBuild build(int games, double winRate, Entry... orders) {
        return new LolalyticsBuild(games, winRate, 0.1, 0.1, List.of(), List.of(), List.of(),
                new LolalyticsBuild.Runes(Map.of(8112, new Entry("8112", winRate, 1, games)), Map.of(), Map.of(), List.of()),
                new LolalyticsBuild.Skills(List.of(orders), List.of(), List.of()), List.of(), new LolalyticsPairs(Map.of()),
                new LolalyticsBuild.Damage(1, 1, 0), List.of(), List.of());
    }

    private static LolalyticsBuild withPages(LolalyticsBuild b, LolalyticsBuild.RunePage... pages) {
        return withRunes(b, b.runes().primary(), Map.of(), pages);
    }

    private static LolalyticsBuild withRunes(LolalyticsBuild b, Map<Integer, Entry> primary, Map<Integer, Entry> secondary,
                                             LolalyticsBuild.RunePage... pages) {
        return new LolalyticsBuild(b.games(), b.winRate(), b.pickRate(), b.banRate(), b.starters(), b.coreBuilds(), b.boots(),
                new LolalyticsBuild.Runes(primary, secondary, Map.of(), List.of(pages)), b.skills(), b.spells(),
                b.matchups(), b.damage(), b.gameLength(), b.itemSlots());
    }

    @Test
    void runesTakenMoreOftenAgainstThisEnemyAreListedUnlessOnThePage() {
        LolalyticsBuild.RunePage page = new LolalyticsBuild.RunePage(List.of(8112, 8101), List.of(8401), List.of(), 0.5, 900, true);
        LolalyticsBuild general = withRunes(build(100_000, 0.5), stats(played(8112, 90_000)), stats(played(8401, 20_000), played(8402, 10_000)), page);
        LolalyticsBuild matchup = withRunes(build(2000, 0.5), stats(played(8112, 1800)), stats(played(8401, 800), played(8402, 600)), page);
        assertEquals(List.of(new LaneItems.More(8402, 0.3, 0.1)), LaneAdvice.of(general, matchup, LaneAdviceTest::rune).moreRunes());
    }

    private static final LolalyticsBuild.RunePage USUAL = new LolalyticsBuild.RunePage(List.of(8112, 8139, 8105), List.of(8210, 8237), List.of(5008), 0.5, 900, true);
    private static final LolalyticsBuild.RunePage HERE = new LolalyticsBuild.RunePage(List.of(8112, 8143, 8106), List.of(8444, 8451), List.of(5008), 0.5, 90, true);

    private static LaneAdvice.Advice minorRunes(Map<Integer, Entry> primary, Map<Integer, Entry> secondary) {
        return LaneAdvice.of(withPages(build(1000, 0.5), USUAL), withRunes(build(200, 0.5), primary, secondary, HERE), LaneAdviceTest::rune);
    }

    @Test
    void minorRunesAreOnlySwappedWhenClearlyMorePlayedInTheMatchup() {
        // 8143 liegt klar vor 8139, 8106 nur knapp vor 8105; der Zweitbaum liegt ebenfalls nur knapp vorne.
        LaneAdvice.Advice advice = minorRunes(stats(played(8112, 200), played(8143, 130), played(8139, 70), played(8106, 105), played(8105, 95)),
                stats(played(8444, 52), played(8451, 52), played(8210, 48), played(8237, 48)));
        assertEquals(List.of(8112, 8143, 8105), advice.page().orElseThrow().primary());
        assertEquals(USUAL.sub(), advice.page().orElseThrow().sub());
        assertEquals(USUAL, advice.standardPage().orElseThrow());
    }

    @Test
    void theSecondaryTreeIsSwappedAsAWhole() {
        LaneAdvice.Advice advice = minorRunes(stats(played(8112, 200)), stats(played(8444, 90), played(8451, 85), played(8210, 50), played(8237, 45)));
        assertEquals(USUAL.primary(), advice.page().orElseThrow().primary());
        assertEquals(HERE.sub(), advice.page().orElseThrow().sub());
    }

    @Test
    void withoutAClearLeadTheUsualPageStays() {
        assertEquals(USUAL, minorRunes(stats(played(8112, 200)), Map.of()).page().orElseThrow());
    }

    private static LaneAdvice.Choice<String> skills(LolalyticsBuild matchup) {
        LolalyticsBuild general = build(100_000, 0.5, new Entry("QWE", 0.5, 0.8, 80_000), new Entry("QEW", 0.5, 0.2, 20_000));
        return LaneAdvice.of(general, matchup, LaneAdviceTest::rune).skills().orElseThrow();
    }

    @Test
    void aClearlyBetterOrderWithManyGamesIsRecommended() {
        LaneAdvice.Choice<String> choice = skills(build(5000, 0.5, new Entry("QWE", 0.49, 0.6, 3000), new Entry("QEW", 0.54, 0.4, 2000)));
        assertEquals("QWE", choice.standard());
        assertEquals("QEW", choice.best());
        assertTrue(choice.gain() > 0.03 && choice.gain() < 0.05, "gedämpfter Gewinn: " + choice.gain());
    }

    @Test
    void aLuckySmallSampleKeepsTheStandard() {
        LaneAdvice.Choice<String> choice = skills(build(1000, 0.5, new Entry("QWE", 0.5, 0.97, 970), new Entry("QEW", 0.8, 0.03, 30)));
        assertEquals("QWE", choice.best());
        assertEquals(0, choice.gain());
    }

    @Test
    void withoutDataInTheMatchupTheStandardStays() {
        assertEquals("QWE", skills(build(0, 0.5)).best());
    }

    @Test
    void missingListsGiveNoAdvice() {
        LaneAdvice.Advice advice = LaneAdvice.of(build(10, 0.5), build(10, 0.5), LaneAdviceTest::rune);
        assertTrue(advice.skills().isEmpty());
        assertTrue(advice.page().isEmpty());
        assertEquals(8112, advice.keystone().orElseThrow().best());
    }
}
