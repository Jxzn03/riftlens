package com.leaguetool.data.lcu;

import com.leaguetool.model.Role;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChampSelectTest {

    @Test
    void takesLockedPicksBansAndOwnRoles() {
        ChampSelect cs = ChampSelect.parse(TestSessions.draft());

        assertEquals(7001, cs.gameId());
        assertEquals("BAN_PICK", cs.phase());
        assertEquals(List.of(157, 238), cs.bans(), "nur abgeschlossene Bans mit Champion");

        assertEquals(List.of(0, 103, 0), cs.ally().stream().map(ChampSelect.Member::champion).toList(),
                "Lee Sin hovert nur, Thresh ist nur angesagt");
        assertEquals(List.of(Role.JUNGLE, Role.MIDDLE, Role.UTILITY), cs.ally().stream().map(ChampSelect.Member::role).toList());
        assertTrue(cs.ally().get(1).local());
        assertFalse(cs.ally().get(0).local());
    }

    @Test
    void allyHoversAndIntentsAreHintsOnly() {
        ChampSelect cs = ChampSelect.parse(TestSessions.draft());
        assertEquals(59, cs.ally().get(0).intent(), "Hover während des eigenen Zugs");
        assertTrue(cs.ally().get(0).picking());
        assertEquals(412, cs.ally().get(2).intent(), "Ansage vor dem Zug");
        assertEquals(0, cs.ally().get(1).intent(), "Gesperrte Picks haben keine Ansage mehr");
    }

    @Test
    void enemyHoversAndRolesStayHidden() {
        ChampSelect cs = ChampSelect.parse(TestSessions.draft());
        assertEquals(List.of(266, 0, 0), cs.enemy().stream().map(ChampSelect.Member::champion).toList(),
                "Der Hover des Gegners ist im Client nicht sichtbar und wird nicht übernommen");
        cs.enemy().forEach(m -> {
            assertEquals(0, m.intent());
            assertNull(m.role(), "Rollen der Gegner zeigt der Client nicht");
            assertFalse(m.local());
        });
        assertTrue(cs.enemy().get(1).picking(), "Wer gerade wählt, zeigt der Client an");
    }

    @Test
    void modesWithoutPickActionsUseTheAssignedChampion() {
        String aram = """
                {"gameId": 9, "localPlayerCellId": 0, "actions": [], "timer": {"phase": "FINALIZATION"},
                 "bans": {"myTeamBans": [], "theirTeamBans": []},
                 "myTeam": [{"cellId": 0, "championId": 22, "assignedPosition": ""},
                            {"cellId": 1, "championId": 51, "assignedPosition": ""}],
                 "theirTeam": [{"cellId": 5, "championId": 0}]}
                """;
        ChampSelect cs = ChampSelect.parse(Json.tree(aram));
        assertEquals(List.of(22, 51), cs.ally().stream().map(ChampSelect.Member::champion).toList());
        assertNull(cs.ally().get(0).role());
        assertEquals(0, cs.enemy().get(0).champion());
    }

    @Test
    void bansFromTheBanListAreMergedWithoutDuplicates() {
        String text = """
                {"gameId": 1, "actions": [[{"actorCellId": 0, "championId": 10, "completed": true, "type": "ban"}]],
                 "bans": {"myTeamBans": [10, 11], "theirTeamBans": [0, 12]}, "myTeam": [], "theirTeam": []}
                """;
        assertEquals(List.of(10, 11, 12), ChampSelect.parse(Json.tree(text)).bans());
    }
}
