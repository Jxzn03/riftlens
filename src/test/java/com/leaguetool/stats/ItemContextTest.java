package com.leaguetool.stats;

import com.leaguetool.model.Role;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Prüft die mitgelieferten Faktoren an Fällen, die aus den Item-Beschreibungen folgen. */
class ItemContextTest {

    private static final int MALZAHAR = 90;
    private static final int SORAKA = 16;
    private static final int GAREN = 86;
    private static final int LUX = 99;
    private static final int MORTAL_REMINDER = 3033;
    private static final int LORD_DOMINIKS = 3036;
    private static final int MERCURIAL = 3139;
    private static final int MIKAELS = 3222;

    private final ItemContext context = ItemContext.instance();

    private static ItemContext.Teams against(int opponent, Integer... enemies) {
        return new ItemContext.Teams(222, Role.BOTTOM, opponent, Set.of(enemies), Set.of());
    }

    @Test
    void healingEnemiesCallForGrievousWounds() {
        ItemContext.Teams teams = against(GAREN, SORAKA, LUX);
        assertTrue(context.teamShift(MORTAL_REMINDER, teams) > 0.8);
        assertEquals(List.of(SORAKA), context.reasons(MORTAL_REMINDER, teams));
    }

    /** Nur Mercurial Scimitar entfernt die Suppression seiner Ult; Mikael's hilft höchstens gegen seine Stille. */
    @Test
    void mercurialAnswersMalzaharFarMoreThanMikaels() {
        ItemContext.Teams teams = against(GAREN, MALZAHAR);
        assertEquals(List.of(MALZAHAR), context.reasons(MERCURIAL, teams));
        assertTrue(context.teamShift(MERCURIAL, teams) > 4 * context.teamShift(MIKAELS, teams));
    }

    @Test
    void theLaneOpponentCountsOnItsOwn() {
        assertEquals(0, context.teamShift(MERCURIAL, against(MALZAHAR)));
        assertTrue(context.opponentShift(MERCURIAL, against(MALZAHAR)) > 0.8);
        assertEquals(List.of(MALZAHAR), context.reasons(MERCURIAL, against(MALZAHAR)));
    }

    @Test
    void itemsOfTheSameGroupExcludeEachOther() {
        assertTrue(context.excluded(LORD_DOMINIKS, List.of(3031, MORTAL_REMINDER)));
        assertFalse(context.excluded(LORD_DOMINIKS, List.of(3031)));
    }

    /** Randuin's Omen: Yone in der Mitte kauft es gegen Crit-Champions, Pyke und Jhin nie. */
    @Test
    void hintsAreLimitedToChampionsThatBuyTheItem() {
        assertTrue(context.situational(3143, new ItemContext.Teams(777, Role.MIDDLE, GAREN, Set.of(), Set.of())));
        assertFalse(context.situational(3143, new ItemContext.Teams(555, Role.UTILITY, GAREN, Set.of(), Set.of())));
        assertFalse(context.situational(3143, new ItemContext.Teams(202, Role.BOTTOM, GAREN, Set.of(), Set.of())));
    }

    @Test
    void unknownItemsChangeNothing() {
        assertEquals(0, context.teamShift(1, against(GAREN, SORAKA)));
        assertEquals(List.of(), context.reasons(1, against(GAREN, SORAKA)));
    }
}
