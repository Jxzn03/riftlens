package com.leaguetool.stats;

import com.leaguetool.model.Role;
import com.leaguetool.stats.ChampionScaling.Curve;
import com.leaguetool.stats.ChampionScaling.Peak;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChampionScalingTest {

    private static final ChampionScaling SCALING = ChampionScaling.instance();
    private static final int KAYLE = 10;
    private static final int DARIUS = 122;
    private static final int JINX = 222;
    private static final int DRAVEN = 119;

    @Test
    void everyRoleHasCompleteCurves() {
        for (Role role : Role.values()) {
            List<Curve> curves = IntStream.range(1, 1000).boxed().flatMap(c -> SCALING.curve(c, role).stream()).toList();
            assertTrue(curves.size() > 40, role + ": " + curves.size());
            curves.forEach(c -> {
                assertEquals(role == Role.TOP ? 20 : 18, c.values().size(), role + " " + c.champion());
                assertTrue(c.values().stream().allMatch(v -> Math.abs(v) < 5), role + " " + c.champion());
            });
            // 0 ist der Durchschnitt der Rolle: Die üblichen Picks dürfen nicht alle auf einer Seite liegen. Seltene (own) sind oft
            // Champions auf fremder Rolle und im Schnitt schwächer, sie zählen hier nicht mit.
            assertEquals(0, curves.stream().filter(c -> !c.own()).mapToDouble(c -> c.values().get(9)).average().orElseThrow(), 0.25);
        }
    }

    @Test
    void topCurvesGoUpToLevel20() {
        List<Double> kayle = SCALING.curve(KAYLE, Role.TOP).orElseThrow().values();
        assertTrue(kayle.get(19) > kayle.get(18) && kayle.get(18) > kayle.get(17), "Kayle wird bis Level 20 stärker: " + kayle);
    }

    @Test
    void knownChampionsPeakWhereExpected() {
        assertEquals(Peak.LATE, SCALING.curve(KAYLE, Role.TOP).orElseThrow().peak());
        assertEquals(Peak.LATE, SCALING.curve(JINX, Role.BOTTOM).orElseThrow().peak());
        assertEquals(Peak.EARLY, SCALING.curve(DRAVEN, Role.BOTTOM).orElseThrow().peak());
    }

    @Test
    void rareRolesUseTheOwnCurve() {
        Curve own = IntStream.range(1, 1000).boxed()
                .flatMap(c -> SCALING.curves(c).stream()).filter(Curve::own).findFirst().orElseThrow();
        assertEquals(ChampionScaling.levels(own.role()), own.values().size());
        assertTrue(!SCALING.curve(JINX, Role.BOTTOM).orElseThrow().own());
    }

    @Test
    void curvesStartWithTheMostPlayedRole() {
        assertEquals(Role.BOTTOM, SCALING.curves(JINX).get(0).role());
        assertEquals(List.of(), SCALING.curves(99_999));
    }

    @Test
    void edgeIsSymmetricAndAddsUpOverTheTeam() {
        Map<Role, Integer> late = Map.of(Role.TOP, KAYLE, Role.BOTTOM, JINX);
        Map<Role, Integer> early = Map.of(Role.TOP, DARIUS, Role.BOTTOM, DRAVEN);
        List<Double> edge = SCALING.edge(late, early);
        List<Double> other = SCALING.edge(early, late);
        List<Double> top = SCALING.edge(Map.of(Role.TOP, KAYLE), Map.of(Role.TOP, DARIUS));
        List<Double> bottom = SCALING.edge(Map.of(Role.BOTTOM, JINX), Map.of(Role.BOTTOM, DRAVEN));
        for (int m = 0; m < edge.size(); m++) {
            assertEquals(-edge.get(m), other.get(m), 1e-9);
            assertEquals(top.get(m) + bottom.get(m), edge.get(m), 1e-9);
        }
        assertTrue(edge.get(3) < 0 && edge.get(30) > 0, "früh das eine, spät das andere Team");
    }

    @Test
    void outlookIsTheSumOfTheNextMinutes() {
        Map<Role, Integer> ally = Map.of(Role.BOTTOM, JINX);
        Map<Role, Integer> enemy = Map.of(Role.BOTTOM, DRAVEN);
        List<Double> edge = SCALING.edge(ally, enemy);
        assertEquals(edge.subList(10, 35).stream().mapToDouble(Double::doubleValue).sum(), SCALING.outlook(ally, enemy, 10), 1e-9);
    }

    @Test
    void unknownChampionsCountAsAverage() {
        assertEquals(SCALING.edge(Map.of(Role.TOP, KAYLE), Map.of()), SCALING.edge(Map.of(Role.TOP, KAYLE), Map.of(Role.TOP, 99_999)));
    }
}
