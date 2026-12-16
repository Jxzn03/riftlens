package com.leaguetool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.LengthBucket;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftDataset.Stat;
import com.leaguetool.draft.LaneModel.Curve;
import com.leaguetool.draft.LaneModel.Lane;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.Fixtures;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LaneModelTest {

    private static final LaneModel MODEL = LaneModel.instance();
    private static final Pick AHRI = new Pick(103, Role.MIDDLE);
    private static final Pick KASSADIN = new Pick(38, Role.MIDDLE);
    private static final DraftDataset DATA = data(Map.of(AHRI, new Stat(5200, 10_000), KASSADIN, new Stat(4900, 10_000)));
    private static final Map<Pick, LolalyticsBuild> BUILDS = Map.of(
            AHRI, build(38, 0.02, 560, 550, 530, 520, 510, 500, 490),
            KASSADIN, build(103, -0.01, 440, 450, 470, 490, 510, 530, 550));

    private static DraftDataset data(Map<Pick, Stat> full) {
        return new DraftDataset(0.51, 0.51, full, full, Map.of(), Map.of());
    }

    private static LolalyticsBuild build(int opponent, double delta, int... winsPerThousand) {
        return new LolalyticsBuild(10_000, 0.5, 0.1, 0.1, List.of(), List.of(), List.of(),
                new LolalyticsBuild.Runes(Map.of(), Map.of(), Map.of(), List.of()), new LolalyticsBuild.Skills(List.of(), List.of(), List.of()),
                List.of(), new LolalyticsPairs(Map.of("middle", Map.of(opponent, new LolalyticsPairs.Stat(0.5, 3000, null, delta)))),
                new LolalyticsBuild.Damage(1, 1, 0),
                Arrays.stream(winsPerThousand).mapToObj(w -> new LengthBucket(w, 1000)).toList(), List.of());
    }

    /** Nur das direkte Duell, alle anderen Lanes stehen noch nicht fest. */
    private static Lane lane(Pick ally, Pick enemy, DraftDataset data, Map<Pick, LolalyticsBuild> builds) {
        return MODEL.lane(ally.role(), Map.of(ally.role(), ally.champion()), Map.of(enemy.role(), enemy.champion()), data, builds);
    }

    @Test
    void matchesTheCalibrationScript() throws Exception {
        JsonNode expected = new ObjectMapper().readTree(Fixtures.read("lane-model-reference.json"));
        // Beide Jungler und der eigene ADC stehen fest, der gegnerische noch nicht.
        Lane lane = MODEL.lane(Role.MIDDLE, Map.of(Role.MIDDLE, 103, Role.JUNGLE, 64, Role.BOTTOM, 222),
                Map.of(Role.MIDDLE, 38, Role.JUNGLE, 254), DATA, BUILDS);
        assertArrayEquals(numbers(expected.path("total")), lane.curve().total(), 1e-3);
        assertArrayEquals(numbers(expected.path("duel")), lane.duel(), 1e-3);
    }

    private static double[] numbers(JsonNode values) {
        return StreamSupport.stream(values.spliterator(), false).mapToDouble(JsonNode::asDouble).toArray();
    }

    @Test
    void swappingTheSidesMirrorsEverything() {
        Lane lane = lane(AHRI, KASSADIN, DATA, BUILDS);
        Lane mirrored = lane(KASSADIN, AHRI, DATA, BUILDS);
        for (int i = 0; i < 14; i++) {
            assertEquals(lane.curve().total()[i], -mirrored.curve().total()[i], 1e-9);
        }
        for (int i = 0; i < LaneModel.DUEL_PHASES; i++) {
            assertEquals(1, lane.duel()[i] + mirrored.duel()[i], 1e-9);
        }
        assertEquals(lane.curve().late().get(6), -mirrored.curve().late().get(6), 1e-9);
    }

    @Test
    void otherLanesCountInDuelsButNotInTheBotlane() {
        Map<Role, Integer> allies = Map.of(Role.BOTTOM, 222, Role.UTILITY, 412);
        Map<Role, Integer> enemies = Map.of(Role.BOTTOM, 51, Role.UTILITY, 111);
        Lane alone = lane(new Pick(222, Role.BOTTOM), new Pick(51, Role.BOTTOM), DATA, Map.of());
        Lane supported = MODEL.lane(Role.BOTTOM, allies, enemies, DATA, Map.of());
        Lane mirrored = MODEL.lane(Role.BOTTOM, enemies, allies, DATA, Map.of());
        assertArrayEquals(new double[14], alone.curve().others(), 1e-9);
        assertTrue(Arrays.stream(supported.curve().others()).anyMatch(v -> v != 0), "Die Supports verändern das Duell der ADCs");
        for (int i = 0; i < 14; i++) {
            assertEquals(alone.curve().total()[i] + supported.curve().others()[i], supported.curve().total()[i], 1e-9);
            assertEquals(-supported.curve().others()[i], mirrored.curve().others()[i], 1e-9);
        }
        assertArrayEquals(alone.duel(), supported.duel(), 1e-9);
        assertArrayEquals(new double[14], MODEL.botlane(allies, enemies, DATA, Map.of()).others(), 1e-9);
    }

    @Test
    void lateGameOfADuelIsTheDifferenceOfBothChampions() {
        Curve curve = lane(AHRI, KASSADIN, DATA, BUILDS).curve();
        List<Double> mine = curve.shares().get(0).late();
        List<Double> theirs = curve.shares().get(1).late();
        assertEquals(7, mine.size());
        for (int i = 0; i < mine.size(); i++) {
            assertEquals(curve.late().get(i), mine.get(i) - theirs.get(i), 1e-9);
        }
        assertTrue(lane(AHRI, KASSADIN, DATA, Map.of(AHRI, BUILDS.get(AHRI))).curve().late().isEmpty());
    }

    @Test
    void lateGameOfTheBotlaneIsTheMeanOfBothDuels() {
        Pick adc = new Pick(222, Role.BOTTOM);
        Pick support = new Pick(412, Role.UTILITY);
        Pick enemyAdc = new Pick(51, Role.BOTTOM);
        Pick enemySupport = new Pick(111, Role.UTILITY);
        LolalyticsBuild early = BUILDS.get(AHRI);
        LolalyticsBuild late = BUILDS.get(KASSADIN);
        Map<Pick, LolalyticsBuild> builds = Map.of(adc, early, support, late, enemyAdc, late, enemySupport, late);
        Curve duo = MODEL.botlane(Map.of(Role.BOTTOM, 222, Role.UTILITY, 412), Map.of(Role.BOTTOM, 51, Role.UTILITY, 111), DATA, builds);
        List<Double> duel = lane(adc, enemyAdc, DATA, builds).curve().late();
        for (int i = 0; i < duel.size(); i++) {
            assertEquals(duel.get(i) / 2, duo.late().get(i), 1e-9);
        }
    }

    @Test
    void theReportHasTheBotlaneOnlyWithAllFourChampions() {
        Map<Role, Integer> allies = Map.of(Role.TOP, 1, Role.BOTTOM, 222, Role.UTILITY, 412);
        LaneReport part = LaneReport.of(allies, Map.of(Role.BOTTOM, 51), DATA, Map.of(), key -> "C" + key, key -> 500);
        assertEquals(List.of(Role.BOTTOM), part.duels().stream().map(d -> d.lane().role()).toList());
        assertTrue(part.botlane().isEmpty());
        LaneReport full = LaneReport.of(allies, Map.of(Role.BOTTOM, 51, Role.UTILITY, 111), DATA, Map.of(), key -> "C" + key, key -> 500);
        assertEquals(2, full.duels().size());
        assertEquals(4, full.botlane().orElseThrow().curve().shares().size());
    }

    @Test
    void unknownChampionsWithoutDataAreEven() {
        Lane lane = lane(new Pick(9001, Role.TOP), new Pick(9002, Role.TOP), data(Map.of()), Map.of());
        assertArrayEquals(new double[14], lane.curve().total(), 1e-9);
        assertArrayEquals(new double[]{0.5, 0.5, 0.5}, lane.duel(), 1e-9);
        assertTrue(lane.curve().late().isEmpty());
        assertTrue(lane.curve().shares().get(0).thin());
        assertTrue(LaneTips.of(lane, "Gegner", 125, 125).isEmpty(), "Ohne Vorteil kein Hinweis");
    }

    @Test
    void everyRoleHasACompleteCurve() {
        for (Role role : Role.values()) {
            Curve curve = lane(new Pick(1, role), new Pick(2, role), data(Map.of()), Map.of()).curve();
            assertEquals(11, curve.levelMinutes().size());
            assertEquals(14, curve.spread().size());
            for (int i = 1; i < 11; i++) {
                assertTrue(curve.levelMinutes().get(i) > curve.levelMinutes().get(i - 1), role + " Level " + (i + 1));
            }
        }
    }

    @Test
    void botlaneIsTheSumOfItsFourChampionsAndTwoMatchups() {
        Curve curve = MODEL.botlane(Map.of(Role.BOTTOM, 222, Role.UTILITY, 412), Map.of(Role.BOTTOM, 51, Role.UTILITY, 111),
                data(Map.of()), Map.of());
        assertEquals(4, curve.shares().size());
        assertEquals(2, curve.pairs().size());
        double sum = curve.shares().stream().mapToDouble(s -> s.value()[13]).sum() + curve.pairs().stream().mapToDouble(p -> p.value()[13]).sum();
        assertEquals(sum, curve.total()[13], 1e-9);
        assertFalse(curve.shares().get(0).thin(), "Jinx ist in der Eichung häufig");
    }

    @Test
    void tipsNameTheRange() {
        List<LaneTips.Tip> tips = LaneTips.of(lane(AHRI, KASSADIN, DATA, BUILDS), "Kassadin", 550, 150);
        assertTrue(tips.stream().anyMatch(t -> t.good() && t.text().contains("400 weiter")), tips.toString());
    }
}
