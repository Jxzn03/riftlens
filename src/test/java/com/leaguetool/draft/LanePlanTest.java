package com.leaguetool.draft;

import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.LaneModel.Curve;
import com.leaguetool.draft.LaneModel.Lane;
import com.leaguetool.draft.LaneModel.PairShare;
import com.leaguetool.draft.LaneModel.Share;
import com.leaguetool.model.Role;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LanePlanTest {

    private static final List<Double> NO_LATE = List.of();

    /** Gleichbleibender Vorsprung in Streuungen, eine Streuung = 2000 Gold. */
    private static Lane lane(Role role, double lead, double duel, List<Double> late) {
        double[] value = new double[14];
        Arrays.fill(value, lead);
        Pick ally = new Pick(1, role);
        Pick enemy = new Pick(2, role);
        Curve curve = new Curve(List.of(), Collections.nCopies(14, 2000), List.of(new Share(ally, true, value, late, false)),
                List.of(new PairShare(ally, enemy, new double[14])), new double[14]);
        return new Lane(role, ally, enemy, curve, new double[]{duel, duel, duel});
    }

    private static LanePlan plan(Role role, double lead, double duel, List<Double> late) {
        return LanePlan.of(lane(role, lead, duel, late), "Jarvan IV");
    }

    @Test
    void weakEarlyAndStrongLateMeansPlayingSafe() {
        LanePlan plan = plan(Role.JUNGLE, -0.1, 0.45, List.of(-2.0, -2.2, -1.1, -0.1, 0.8, 1.8, 1.0));
        assertEquals("Sicher spielen, auf später setzen", plan.title());
        assertEquals("Früh keine Duelle suchen, sicher farmen und das Spiel lang werden lassen. Ab etwa Minute 30 bist du im Vorteil, "
                + "wenn auch nur leicht (+0,8 bis +1,8 Punkte). Ein Rückstand von rund 200 Gold ist normal und kein Grund, etwas zu erzwingen.", plan.text());
    }

    @Test
    void strongEarlyAndWeakLateMeansPressure() {
        LanePlan plan = plan(Role.MIDDLE, 0.3, 0.55, List.of(1.0, 2.0, 8.0, 1.0, -4.5, -3.8, -2.3));
        assertEquals("Früh Druck machen", plan.title());
        assertTrue(plan.text().contains("Ab etwa Minute 30 ist Jarvan IV im Vorteil (+2,3 bis +4,5 Punkte)."), plan.text());
        assertTrue(plan.text().contains("Vorsprung von rund 600 Gold"), plan.text());
    }

    @Test
    void sameSideThroughoutOrNoDifference() {
        assertEquals("Offensiv spielen", plan(Role.TOP, 0.2, 0.5, NO_LATE).title());
        assertEquals("Defensiv spielen, Hilfe holen", plan(Role.TOP, -0.2, 0.5, NO_LATE).title());
        assertEquals("Ausgeglichen spielen", plan(Role.TOP, 0, 0.5, NO_LATE).title());
        assertTrue(plan(Role.TOP, 0.2, 0.4, NO_LATE).text().contains("1 gegen 1 meiden"));
    }

    @Test
    void openLaneIgnoresTheEarlyLead() {
        LanePlan even = LanePlan.ofOpen(lane(Role.JUNGLE, 0.4, 0.6, NO_LATE), "Rek'Sai");
        assertEquals("Vorsichtig abtasten", even.title());
        LanePlan late = LanePlan.ofOpen(lane(Role.JUNGLE, 0.4, 0.6, List.of(0.0, 0.0, 0.0, 0.0, 0.0, 0.7, 1.7)), "Rek'Sai");
        assertEquals("Ruhig spielen, auf später setzen", late.title());
        assertEquals("Früh nichts erzwingen, sicher farmen und das Spiel lang werden lassen. Ab etwa Minute 35 bist du im Vorteil, "
                + "wenn auch nur leicht (+0,7 bis +1,7 Punkte).", late.text());
        LanePlan early = LanePlan.ofOpen(lane(Role.TOP, -0.4, 0.4, List.of(0.0, 0.0, 0.0, 0.0, 0.0, -1.0, -3.0)), "Rek'Sai");
        assertEquals("Nur klare Chancen nutzen", early.title());
        assertTrue(early.text().contains("Ab etwa Minute 35 ist Rek'Sai im Vorteil (+1,0 bis +3,0 Punkte)."), early.text());
    }

    @Test
    void supportAndDuoDoNotFarm() {
        assertTrue(plan(Role.UTILITY, -0.2, 0.5, NO_LATE).text().contains("den ADC schützen"));
        List<Double> late = List.of(0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 3.0);
        Lane bottom = lane(Role.BOTTOM, -0.2, 0.5, late);
        LanePlan duo = LanePlan.ofDuo(bottom.curve());
        assertTrue(duo.text().contains("Ab etwa Minute 35 seid ihr im Vorteil (+1,0 bis +3,0 Punkte)"), duo.text());
        assertTrue(!duo.text().contains("farmen"), duo.text());
    }
}
