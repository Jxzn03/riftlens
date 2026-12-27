package com.leaguetool.summoner;

import com.leaguetool.model.Role;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchChancesTest {

    private static final int MINUTES = 40;

    private static final List<Role> POSITIONS = List.of(Role.values());

    /** 40 Minuten, alle gleich reich; jeder Blaue hat {@code lead} Gold mehr. */
    private static MatchTimeline.View game(int lead, MatchTimeline.Event... events) {
        return game(new int[] {lead, lead, lead, lead, lead}, events);
    }

    /** Wie {@link #game(int, MatchTimeline.Event...)}, der Vorsprung je blauem Platz einzeln. */
    private static MatchTimeline.View game(int[] lead, MatchTimeline.Event... events) {
        return game(MINUTES, lead, events);
    }

    private static MatchTimeline.View game(int minutes, int[] lead, MatchTimeline.Event... events) {
        List<Integer> times = IntStream.rangeClosed(0, minutes).map(m -> m * 60).boxed().toList();
        List<Integer> zero = Collections.nCopies(times.size(), 0);
        List<MatchTimeline.Player> players = new ArrayList<>();
        for (int slot = 0; slot < 10; slot++) {
            int more = slot < 5 ? lead[slot] : 0;
            List<Integer> gold = IntStream.rangeClosed(0, minutes).map(m -> 500 + 380 * m + more).boxed().toList();
            List<Integer> xp = IntStream.rangeClosed(0, minutes).map(m -> 450 * m).boxed().toList();
            List<Integer> level = IntStream.rangeClosed(0, minutes).map(m -> Math.min(18, 1 + m / 2)).boxed().toList();
            players.add(new MatchTimeline.Player(slot, gold, xp, zero, level, zero, zero, zero, zero, zero, zero, zero, List.of(), List.of()));
        }
        return new MatchTimeline.View("EUW1_1", times, players, List.of(events));
    }

    private static MatchTimeline.Event kill(int t, int killer, int victim) {
        return kill(t, killer, victim, 300, 0);
    }

    private static MatchTimeline.Event kill(int t, int killer, int victim, Integer bounty, Integer shutdown) {
        return new MatchTimeline.Event(t, MatchTimeline.EventType.KILL, killer < 5 ? 100 : 200, killer, victim, List.of(), 1, 1, null, false, bounty, shutdown);
    }

    private static MatchTimeline.Event objective(int t, int team, MatchTimeline.EventType type, String detail) {
        return new MatchTimeline.Event(t, type, team, null, null, List.of(), 1, 1, detail, false, null, null);
    }

    @Nested
    @DisplayName("Verlauf aus Gold, Rollen und Scaling")
    class Curve {

        /** Alle Plätze mit Rolle, die Champions fehlen (durchschnittlich) bis auf die beiden ADCs. */
        private static MatchChances.View withCarries(int blue, int red) {
            Map<Integer, Role> roles = new HashMap<>();
            IntStream.range(0, 10).forEach(slot -> roles.put(slot, POSITIONS.get(slot % 5)));
            return MatchChances.of(game(0), roles, Map.of(3, blue, 8, red));
        }

        private static Map<Integer, Role> allRoles() {
            Map<Integer, Role> roles = new HashMap<>();
            IntStream.range(0, 10).forEach(slot -> roles.put(slot, POSITIONS.get(slot % 5)));
            return roles;
        }

        @Test
        void inAnEvenGameTheLaterChampionIsFavoured() {
            int jinx = 222;
            int draven = 119;
            List<Integer> scaling = withCarries(jinx, draven).blue();
            assertTrue(scaling.get(15) > 530, "Jinx hat die besseren Aussichten: " + scaling.get(15));
            assertTrue(scaling.get(0) < scaling.get(15), "am Anfang zählt auch Dravens starkes Early Game");
            List<Integer> mirrored = withCarries(draven, jinx).blue();
            IntStream.rangeClosed(0, MINUTES).forEach(m -> assertEquals(1000, scaling.get(m) + mirrored.get(m), 1));
            assertEquals(MatchChances.of(game(0)).blue(), withCarries(jinx, jinx).blue(), "gleicher Champion, kein Vorteil");
        }

        @Test
        void evenGameStandsAtHalfAndGoldMovesIt() {
            assertEquals(Collections.nCopies(MINUTES + 1, 500), MatchChances.of(game(0)).blue());
            assertTrue(MatchChances.of(game(600)).blue().get(20) > 600);
        }

        @Test
        void supportGoldCountsLessThanMidGold() {
            int mid = MatchChances.of(game(new int[] {0, 0, 2000, 0, 0}), allRoles(), Map.of()).blue().get(20);
            int support = MatchChances.of(game(new int[] {0, 0, 0, 0, 2000}), allRoles(), Map.of()).blue().get(20);
            assertTrue(support < mid - 10, "Support " + support + " gegen Mid " + mid);
            assertTrue(support > 500, "auch Support-Gold hilft");
        }

        @Test
        void oneRichPlayerCountsMoreThanTheSameLeadSpreadOut() {
            int spread = MatchChances.of(game(new int[] {0, 500, 500, 500, 500}), allRoles(), Map.of()).blue().get(20);
            int carry = MatchChances.of(game(new int[] {0, 0, 0, 2000, 0}), allRoles(), Map.of()).blue().get(20);
            assertTrue(carry > spread + 5, "ein reicher ADC " + carry + " gegen verteilt " + spread);
        }

        @Test
        void withoutRolesTheTeamGoldAloneCounts() {
            int[] lead = {0, 0, 0, 0, 2000};
            assertEquals(MatchChances.of(game(new int[] {2000, 0, 0, 0, 0})).blue(), MatchChances.of(game(lead)).blue());
        }

        /** Ab Minute 25 zählen Gold, Inhibitoren und Baron anders, ab Minute 45 bleibt alles gleich: Die Kurve darf dort nicht springen.
         * Bei gleichem Vorsprung sinkt sie nach Minute 25 um bis zu 1,7 Punkte je Minute, das ist gemessen: Spät im Spiel zählt Gold allein weniger. */
        @Test
        void curveHasNoJumpWhereTheWeightsChange() {
            for (int lead : new int[] {300, 900, 1500}) {
                List<Integer> blue = MatchChances.of(game(55, new int[] {lead, lead, lead, lead, lead}), allRoles(), Map.of(3, 222, 8, 119)).blue();
                IntStream.rangeClosed(15, 54).forEach(m -> assertTrue(Math.abs(blue.get(m + 1) - blue.get(m)) <= 20,
                        "Minute " + m + " bei " + lead + " Gold: " + blue.get(m) + " → " + blue.get(m + 1)));
            }
        }

        /** Auch spät im Spiel darf mehr Gold nie schaden, für beide Teams gleich. */
        @Test
        void moreGoldHelpsBothTeamsAtEveryMinute() {
            List<List<Integer>> rising = IntStream.of(-2000, -1000, 0, 1000, 2000)
                    .mapToObj(lead -> MatchChances.of(game(60, new int[] {lead, lead, lead, lead, lead}), allRoles(), Map.of()).blue()).toList();
            for (int m = 10; m <= 60; m++) {
                for (int i = 1; i < rising.size(); i++) {
                    assertTrue(rising.get(i).get(m) > rising.get(i - 1).get(m), "Minute " + m + ", Stufe " + i);
                }
            }
        }

        @Test
        void needsTenPlayersAndMeasurements() {
            assertNull(MatchChances.of(new MatchTimeline.View("EUW1_1", List.of(), List.of(), List.of())));
            MatchTimeline.View game = game(0);
            assertNull(MatchChances.of(new MatchTimeline.View("EUW1_1", game.times(), game.players().subList(0, 9), List.of())));
        }
    }

    @Nested
    @DisplayName("Wert einzelner Kills")
    class Kills {

        private static int gain(MatchChances.Step step) {
            return step.after() - step.before();
        }

        @Test
        void killCountsForBothSidesAlike() {
            int blue = gain(MatchChances.of(game(0, kill(610, 0, 5))).events().get(0));
            int red = gain(MatchChances.of(game(0, kill(610, 5, 0))).events().get(0));
            assertTrue(blue > 30 && blue < 80, "Kill bei 10:10: " + blue);
            assertEquals(-blue, red);
        }

        @Test
        void lateKillCountsWhileTheVictimIsDead() {
            MatchChances.View view = MatchChances.of(game(0, kill(2105, 0, 5)));
            assertTrue(gain(view.events().get(0)) > 80, "Kill bei 35:05: " + gain(view.events().get(0)));
            assertEquals(500, view.blue().get(37), "wieder da und nichts geholt");
            assertEquals(500, view.fights().get(0).after(), 10, "eine Minute danach ist er fast zurück");
        }

        @Test
        void shutdownGoldMakesAKillWorthMore() {
            int plain = gain(MatchChances.of(game(0, kill(1205, 0, 5))).events().get(0));
            int shutdown = gain(MatchChances.of(game(0, kill(1205, 0, 5, 300, 700))).events().get(0));
            int unknown = gain(MatchChances.of(game(0, kill(1205, 0, 5, null, null))).events().get(0));
            assertTrue(shutdown > plain + 20, plain + " gegen " + shutdown);
            assertTrue(unknown > plain && unknown < shutdown, "ältere Timeline: mittleres Kill-Gold");
        }

        @Test
        void everyKillHelpsTheKiller() {
            for (int t = 65; t < MINUTES * 60; t += 60) {
                int gain = gain(MatchChances.of(game(0, kill(t, 0, 5, 100, 0))).events().get(0));
                assertTrue(gain > 0, "Sekunde " + t + ": " + gain);
            }
        }

        @Test
        void aceIsTheKillThatLeavesNobodyAlive() {
            MatchChances.View view = MatchChances.of(game(0, kill(1200, 0, 5), kill(1202, 1, 6), kill(1204, 2, 7), kill(1206, 3, 8),
                    kill(1208, 4, 9), kill(1500, 0, 5), kill(1560, 1, 6)));
            assertEquals(List.of(4), view.aces());
        }

        @Test
        void killIsWorthLittleInADecidedGame() {
            MatchChances.View view = MatchChances.of(game(8000, kill(1505, 0, 5)));
            assertTrue(view.blue().get(25) > 950);
            assertTrue(gain(view.events().get(0)) < 20);
        }

        @Test
        void unknownEventsHaveNoValue() {
            assertNull(MatchChances.of(game(0, objective(1200, 100, MatchTimeline.EventType.MONSTER, "ATAKHAN"))).events().get(0));
        }
    }

    @Nested
    @DisplayName("Kämpfe zusammenfassen und benennen")
    class Fights {

        private static MatchTimeline.Event killAt(int t, int killer, int victim, int x, int y) {
            return new MatchTimeline.Event(t, MatchTimeline.EventType.KILL, killer < 5 ? 100 : 200, killer, victim, List.of(), x, y, null, false, 300, 0);
        }

        @Test
        void fightSumsUpKillsAndObjectivesUntilTheNextFight() {
            MatchChances.View view = MatchChances.of(game(0, kill(1500, 0, 5), kill(1515, 6, 1), kill(1530, 0, 7),
                    objective(1560, 100, MatchTimeline.EventType.MONSTER, "BARON_NASHOR"), kill(1600, 8, 2), objective(1700, 200, MatchTimeline.EventType.BUILDING, "TOWER_BUILDING")));

            assertEquals(List.of(0, 1, 2, 3), view.fights().get(0).events());
            assertEquals(500, view.fights().get(0).before());
            assertEquals(view.events().get(4).before(), view.fights().get(0).after(), "endet mit dem nächsten Kampf");
            assertEquals(List.of(4), view.fights().get(1).events(), "der Turm fiel zu spät");
            assertEquals(List.of(5), view.fights().get(2).events());
            assertEquals(List.of("Kampf", "Kill", "Objective"), view.fights().stream().map(MatchChances.Fight::kind).toList());
            assertEquals(3, view.fights().size());
        }

        @Test
        void killsFarApartAreSeparateFightsEvenWhenCloseInTime() {
            // Lane-Kampf (2 Kills), Gank in einer anderen Lane (2 Kills, 18 s später), danach ein einzelner Kill an der ersten Stelle
            MatchChances.View view = MatchChances.of(game(0, killAt(150, 5, 0, 3000, 3000), killAt(151, 1, 5, 3100, 3000),
                    killAt(169, 1, 6, 12000, 2500), killAt(175, 7, 1, 12100, 2600), killAt(205, 5, 2, 3000, 3200)));
            assertEquals(List.of(List.of(0, 1), List.of(2, 3), List.of(4)), view.fights().stream().map(MatchChances.Fight::events).toList());
        }

        @Test
        void longKillChainsAreSplitAfterThirtySeconds() {
            // Kills im Abstand von 12 s am selben Ort: nach 30 s seit dem ersten beginnt ein neuer Kampf
            MatchChances.View view = MatchChances.of(game(0, killAt(150, 5, 0, 3000, 3000), killAt(162, 1, 5, 3000, 3000),
                    killAt(174, 5, 2, 3000, 3000), killAt(186, 1, 6, 3000, 3000)));
            assertEquals(List.of(List.of(0, 1, 2), List.of(3)), view.fights().stream().map(MatchChances.Fight::events).toList());
        }

        @Test
        void towerJoinsOnlyKillsWithinTwentySeconds() {
            MatchTimeline.Event tower = new MatchTimeline.Event(1960, MatchTimeline.EventType.BUILDING, 100, 0, null, List.of(), 2000, 2000, "TOWER_BUILDING", false, null, null);
            MatchChances.View view = MatchChances.of(game(0, killAt(1900, 0, 5, 2200, 2100), tower));
            assertEquals(List.of(List.of(0), List.of(1)), view.fights().stream().map(MatchChances.Fight::events).toList(), "60 s Abstand");
        }

        @Test
        void objectiveJoinsTheFightAroundItAndStandsAloneWithoutKills() {
            // Kills am Baron, der Baron, ein Kill danach; ein Drache weit weg bleibt eigene Gruppe, ein Turm nahe der Lane-Kills gehört dazu
            MatchTimeline.Event baron = new MatchTimeline.Event(1530, MatchTimeline.EventType.MONSTER, 100, 0, null, List.of(), 5000, 10000, "BARON_NASHOR", false, null, null);
            MatchTimeline.Event dragon = new MatchTimeline.Event(1700, MatchTimeline.EventType.MONSTER, 200, 5, null, List.of(), 9500, 4000, "FIRE_DRAGON", false, null, null);
            MatchTimeline.Event tower = new MatchTimeline.Event(1945, MatchTimeline.EventType.BUILDING, 100, 0, null, List.of(), 2000, 2000, "TOWER_BUILDING", false, null, null);
            MatchChances.View view = MatchChances.of(game(0, killAt(1500, 0, 5, 5200, 10100), killAt(1510, 5, 1, 5000, 9800), baron,
                    killAt(1545, 6, 2, 5300, 10000), dragon, killAt(1930, 0, 5, 2200, 2100), tower));
            assertEquals(List.of(List.of(0, 1, 2, 3), List.of(4), List.of(5, 6)), view.fights().stream().map(MatchChances.Fight::events).toList());
            assertEquals(List.of("Kampf", "Objective", "Kill"), view.fights().stream().map(MatchChances.Fight::kind).toList());
        }

        @Test
        void rolesNameTheKindOfFightInTheLanePhase() {
            Map<Integer, Role> roles = new HashMap<>();
            for (int team = 0; team < 2; team++) {
                List<Role> five = List.of(Role.values());
                for (int i = 0; i < 5; i++) {
                    roles.put(team * 5 + i, five.get(i));
                }
            }
            MatchChances.View view = MatchChances.of(game(0, killAt(300, 3, 8, 8000, 1500), killAt(400, 1, 5, 1500, 8000), killAt(500, 2, 8, 8000, 1600),
                    killAt(600, 1, 7, 5000, 9500), killAt(1500, 3, 8, 8000, 1500)), roles, Map.of());
            assertEquals(List.of("2v2-Kill", "Gank", "Roam", "Jungle-Kill", "Kill"), view.fights().stream().map(MatchChances.Fight::kind).toList());
            assertEquals("Solo-Kill", MatchChances.of(game(0, killAt(300, 0, 5, 1500, 8000)), roles, Map.of()).fights().get(0).kind());
            // Tod durch Turm oder Vasallen: kein Killer, also weder Solo- noch 2v2-Kill
            MatchTimeline.Event executed = new MatchTimeline.Event(300, MatchTimeline.EventType.KILL, 100, null, 5, List.of(), 1500, 8000, null, false, null, null);
            assertEquals("Kill", MatchChances.of(game(0, executed), roles, Map.of()).fights().get(0).kind());
            // Töten sich die beiden Top-Laner gegenseitig, bleibt es eine Gruppe und ein Solo-Kill für beide Seiten
            MatchChances.Fight trade = MatchChances.of(game(0, killAt(180, 0, 5, 1500, 8000), killAt(182, 5, 0, 1500, 8100)), roles, Map.of()).fights().get(0);
            assertEquals("Solo-Kill", trade.kind());
            assertEquals(List.of(0, 1), trade.events());
            // Jungler gegen Jungler (Slot 1 gegen 6) in der Top-Lane ist kein Gank
            assertEquals("Jungle-Kill", MatchChances.of(game(0, killAt(300, 1, 6, 1500, 8000)), roles, Map.of()).fights().get(0).kind());
            // Ohne vollständige Rollen bleibt es bei Kill, Kampf und Teamfight
            roles.remove(9);
            assertEquals("Kill", MatchChances.of(game(0, killAt(300, 3, 8, 8000, 1500)), roles, Map.of()).fights().get(0).kind());
            assertEquals("Teamfight", MatchChances.of(game(0, kill(300, 0, 5), kill(302, 1, 6), kill(304, 2, 7), kill(306, 3, 8)), roles, Map.of()).fights().get(0).kind());
        }

        @Test
        void laneComesFromTheMapPosition() {
            assertEquals(FightKinds.Lane.BOT, FightKinds.lane(8000, 1500));
            assertEquals(FightKinds.Lane.TOP, FightKinds.lane(1500, 8000));
            assertEquals(FightKinds.Lane.MID, FightKinds.lane(7500, 7400));
            assertEquals(FightKinds.Lane.JUNGLE, FightKinds.lane(5000, 9500));
        }
    }
}
