package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchRatingTest {

    private static final String[] ROLES = {"TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY"};

    /**
     * Kills, Tode, Assists, Schaden, CS, Gold, Sicht, Heilung+Schild, wahlweise erlittener Schaden (sonst 15.000) je
     * Spieler; erst Team 100, dann Team 200.
     */
    private static final int[][] LOPSIDED = {
            {4, 4, 1, 13_454, 134, 7_671, 15, 0}, {2, 6, 1, 5_657, 152, 7_401, 18, 0},
            {2, 5, 0, 10_273, 124, 6_334, 12, 0}, {2, 5, 2, 7_899, 136, 6_906, 11, 0},
            {1, 6, 3, 4_146, 28, 4_792, 30, 0},
            {4, 4, 2, 12_725, 166, 8_158, 14, 0}, {1, 2, 6, 5_735, 139, 7_763, 16, 0},
            {6, 3, 3, 16_903, 165, 9_142, 13, 0}, {14, 0, 1, 25_070, 171, 12_055, 15, 0},
            {1, 2, 15, 3_376, 14, 6_213, 35, 9_000}};

    private static ObjectNode info(int[][] rows, boolean positions) {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", positions ? 420 : 450)
                .put("gameDuration", 1136).put("gameEndTimestamp", 1_700_000_000_000L); // ohne Endzeit wären es Millisekunden
        ArrayNode teams = info.putArray("teams");
        teams.addObject().put("teamId", 100).put("win", false);
        teams.addObject().put("teamId", 200).put("win", true);
        ArrayNode participants = info.putArray("participants");
        for (int i = 0; i < rows.length; i++) {
            int[] r = rows[i];
            participants.addObject().put("puuid", "p" + i).put("teamId", i < 5 ? 100 : 200).put("win", i >= 5)
                    .put("teamPosition", positions ? ROLES[i % 5] : "")
                    .put("kills", r[0]).put("deaths", r[1]).put("assists", r[2]).put("totalDamageDealtToChampions", r[3])
                    .put("totalMinionsKilled", r[4]).put("goldEarned", r[5]).put("visionScore", r[6])
                    .put("totalHealsOnTeammates", r[7]).put("totalDamageTaken", r.length > 8 ? r[8] : 15_000);
        }
        return info;
    }

    private static MatchParticipants.View view(ObjectNode info) {
        return MatchParticipants.view("EUW1_1", MatchParticipants.compact(info), Set.of(), Set.of());
    }

    /**
     * Gewichtete Summe vor dem Angleichen der Streuung. Bei gleichen oder typischen Werten ohne Ausreißer liegt sie nicht
     * genau bei 5, weil der Schnitt aller zehn tiefer liegt als in echten Spielen. Den echten Schnitt je Rolle und Modus
     * prüft {@link MatchRatingCacheTest}.
     */
    private static double sum(MatchRating.Rating r) {
        boolean bonus = weightSum(r) > 100; // Mid, ADC und Support: „frontline“ zählt nur über 5
        return r.parts().entrySet().stream().mapToDouble(e -> (bonus && "frontline".equals(e.getKey())
                ? Math.max(0, e.getValue() - 5) : e.getValue()) * r.weights().get(e.getKey())).sum() / 100;
    }

    private static int weightSum(MatchRating.Rating r) {
        return r.weights().values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Alle gleich und keine Rollen: Alle bekommen dieselbe Wertung nahe 5. */
    @Test
    void identicalPlayersWithoutRolesAllGetTheSame() {
        int[][] rows = new int[10][];
        java.util.Arrays.fill(rows, new int[]{3, 3, 3, 10_000, 100, 8_000, 20, 1_000});

        Map<Integer, MatchRating.Rating> ratings = view(info(rows, false)).ratings();

        assertEquals(10, ratings.size());
        ratings.values().forEach(r -> {
            assertEquals(ratings.get(0).score(), r.score());
            assertEquals(5.0, sum(r), 0.5, r.toString());
        });
    }

    /**
     * Beide Teams gleich, jede Rolle mit für sie typischen Werten: Alle liegen nahe 5, auch der Support mit wenig Schaden
     * und CS und der Jungler mit wenig Sicht.
     */
    @Test
    void typicalValuesOfEachRoleGiveAboutFive() {
        // Mediane je Rolle aus 773 gespeicherten Spielen, jeder Spieler gleich gewichtet (14.12.2026).
        int[][] team = {
                {5, 6, 5, 22_960, 199, 12_410, 17, 0, 30_600}, {7, 6, 7, 19_700, 188, 12_900, 22, 0, 33_900},
                {6, 6, 6, 24_040, 196, 12_280, 17, 0, 23_900}, {7, 6, 7, 24_350, 207, 13_330, 15, 0, 21_640},
                {2, 6, 15, 10_200, 28, 8_780, 63, 2_980, 21_080}};
        int[][] rows = new int[10][];
        for (int i = 0; i < 10; i++) {
            rows[i] = team[i % 5];
        }

        Map<Integer, MatchRating.Rating> ratings = view(info(rows, true)).ratings();

        // Support weiter gefasst: Seine KDA liegt hier über dem Schnitt und wird nicht durch die Tode gedämpft.
        ratings.forEach((slot, r) -> assertEquals(5.0, sum(r), slot % 5 == 4 ? 0.7 : 0.5, ROLES[slot % 5] + ": " + r));
        assertTrue(ratings.get(4).scale() > ratings.get(3).scale(), "Support-Wertungen streuen sonst weniger");
    }

    @Test
    void ranksAndBadgesFollowThePerformance() {
        Map<Integer, MatchRating.Rating> ratings = view(info(LOPSIDED, true)).ratings();

        assertEquals(1, ratings.get(8).rank(), "14/0/1 mit dem meisten Schaden führt");
        assertEquals("MVP", ratings.get(8).badge());
        assertTrue(ratings.get(9).rank() <= 4, "Support mit 15 Assists und Heilung zählt ohne Schaden: " + ratings.get(9));
        assertEquals(1, ratings.values().stream().filter(r -> "ACE".equals(r.badge())).count());
        int ace = ratings.entrySet().stream().filter(e -> "ACE".equals(e.getValue().badge())).findFirst().orElseThrow().getKey();
        assertTrue(ace < 5, "ACE gehört zum Verliererteam");
        for (int loser = 0; loser < 5; loser++) {
            assertTrue(ratings.get(loser).score() < ratings.get(8).score());
        }
        ratings.forEach((slot, r) -> {
            assertTrue(r.score() >= 0 && r.score() <= 10);
            assertEquals(new int[]{100, 100, 105, 105, 110}[slot % 5], weightSum(r), ROLES[slot % 5]);
            assertEquals(slot % 5 == 4 ? 10 : 0, r.weights().get("vision"), "Vision zählt nur beim Support");
        });
    }

    /**
     * Niemand wird mit seinem direkten Gegner verglichen: Tauschen die Gegner nur ihre Werte untereinander, bleiben alle
     * Wertungen des eigenen Teams gleich.
     */
    @Test
    void theDirectOpponentDoesNotMatter() {
        int[][] swapped = LOPSIDED.clone();
        for (int i = 5; i < 10; i++) {
            swapped[i] = LOPSIDED[5 + (i + 1) % 5];
        }

        Map<Integer, MatchRating.Rating> before = view(info(LOPSIDED, true)).ratings();
        Map<Integer, MatchRating.Rating> after = view(info(swapped, true)).ratings();

        for (int slot = 0; slot < 5; slot++) {
            assertEquals(before.get(slot).parts(), after.get(slot).parts(), ROLES[slot]);
            assertEquals(before.get(slot).score(), after.get(slot).score(), ROLES[slot]);
        }
    }

    /** In jeder Rolle wiegt die KDA am meisten. */
    @Test
    void kdaWeighsMostInEveryRole() {
        Map<Integer, MatchRating.Rating> ratings = view(info(LOPSIDED, true)).ratings();

        ratings.forEach((slot, r) -> r.weights().forEach((part, weight) ->
                assertTrue("kda".equals(part) || weight < r.weights().get("kda"), ROLES[slot % 5] + " " + part)));
    }

    /** Ein Kill zählt im Teilwert „kda“ nie weniger als ein Assist: 14/6/1 steht besser da als 1/6/14. */
    @Test
    void killsAreNotWorthLessThanAssists() {
        int[][] kills = LOPSIDED.clone();
        kills[2] = new int[]{14, 6, 1, 25_070, 171, 12_055, 15, 0};
        int[][] assists = LOPSIDED.clone();
        assists[2] = new int[]{1, 6, 14, 25_070, 171, 12_055, 15, 0};

        double carry = view(info(kills, true)).ratings().get(2).parts().get("kda");
        assertTrue(carry > view(info(assists, true)).ratings().get(2).parts().get("kda"), "" + carry);
    }

    /** Ein weiterer Tod kostet den Support weniger als den ADC. */
    @Test
    void deathsCostTheSupportLessThanTheCarry() {
        double[] lost = new double[2];
        for (int i = 0; i < 2; i++) {
            int slot = 3 + i;
            // Gleiche Werte für alle: Nur die Rolle und der Tod machen den Unterschied.
            int[][] rows = new int[10][];
            java.util.Arrays.setAll(rows, p -> new int[]{5, 6, 9, 15_000, 150, 11_000, 25, 1_000});
            MatchRating.Rating before = view(info(rows, true)).ratings().get(slot);
            rows[slot][1] = 10;
            MatchRating.Rating after = view(info(rows, true)).ratings().get(slot);
            lost[i] = (sum(before) - sum(after)) * after.scale();
        }
        assertTrue(lost[1] > 0 && lost[1] < lost[0], "ADC " + lost[0] + ", Support " + lost[1]);
    }

    /**
     * Die Kill-Bilanz macht die Hälfte des Teilwerts „kda“ aus: (3 × Kills + 1,5 × Assists − 5 × Tode) / √(Kills je
     * Spieler + 1), beim Support 3,5 je Tod. In Swiftplay und ohne Positionen fehlt sie.
     */
    @Test
    void theKillBalanceIsHalfOfTheKdaPart() {
        MatchParticipants.View match = view(detailed(DETAILED, 420, "CLASSIC", true));
        MatchRating.Check adc = check(match, 8, "BALANCE").orElseThrow();
        MatchRating.Check support = check(match, 9, "BALANCE").orElseThrow();

        // 37 Kills von zehn Spielern: √4,7 = 2,168. ADC 14/0/1: 43,5 / 2,168; Support 1/2/15: (3 + 22,5 − 7) / 2,168.
        assertEquals(20.07, adc.value(), 0.011);
        assertEquals((20.07 - 0.7) / 8.9, adc.deviation(), 0.011);
        assertEquals(8.53, support.value(), 0.011);
        assertEquals((8.53 - 2.4) / 6.4, support.deviation(), 0.011);
        assertEquals(0.5, adc.share(), 0.001);
        assertEquals(0.5, support.share(), 0.001);
        assertEquals(5.0, match.ratings().get(8).steps().deathCost());
        assertEquals(3.5, match.ratings().get(9).steps().deathCost());
        MatchParticipants.View swiftplay = view(detailed(DETAILED, 480, "SWIFTPLAY", true));
        assertTrue(check(swiftplay, 8, "BALANCE").isEmpty());
        assertEquals(0.0, swiftplay.ratings().get(8).steps().deathCost());
        assertTrue(check(view(detailed(DETAILED, 450, "ARAM", false)), 8, "BALANCE").isEmpty());
    }

    private static Optional<MatchRating.Check> check(MatchParticipants.View match, int slot, String metric) {
        return match.ratings().get(slot).steps().checks().stream().filter(c -> c.metric().equals(metric)).findFirst();
    }

    /** Beim einzigen Kill des Teams zu assistieren sagt wenig aus: 100 % Beteiligung zählen dann kaum. */
    @Test
    void participationCountsLessWithFewTeamKills() {
        int[][] rows = new int[10][];
        java.util.Arrays.setAll(rows, p -> new int[]{5, 5, 5, 15_000, 150, 11_000, 25, 1_000});
        for (int slot = 0; slot < 5; slot++) {
            rows[slot] = new int[]{slot == 0 ? 1 : 0, 5, slot == 3 ? 1 : 0, 15_000, 150, 11_000, 25, 1_000};
        }

        double carry = view(info(rows, true)).ratings().get(3).parts().get("participation");

        assertTrue(carry > 5 && carry <= 6, "1 Assist bei 1 Team-Kill: " + carry);
    }

    @Test
    void remakesHaveNoRating() {
        ObjectNode info = info(LOPSIDED, true);
        ((ObjectNode) info.path("participants").get(0)).put("gameEndedInEarlySurrender", true);

        assertTrue(view(info).ratings().isEmpty());
    }

    /** Abbrüche auf der Kluft zählen nicht; im ARAM sind 8 Minuten ein ganzes Spiel, unter 5 Minuten ist es ein Remake. */
    @Test
    void abortedGamesHaveNoRating() {
        assertTrue(view(info(LOPSIDED, true).put("gameDuration", 599)).ratings().isEmpty());
        assertEquals(10, view(info(LOPSIDED, true).put("gameDuration", 600)).ratings().size());
        assertEquals(10, view(info(LOPSIDED, false).put("gameDuration", 480)).ratings().size());
        assertTrue(view(info(LOPSIDED, false).put("gameDuration", 299)).ratings().isEmpty());
    }

    @Test
    void curveStartsAtFiveAndEndsWithTheMatchRating() {
        MatchParticipants.View match = view(info(LOPSIDED, true));
        List<MatchTimeline.Player> players = new ArrayList<>();
        for (int slot = 0; slot < 10; slot++) {
            int[] r = LOPSIDED[slot];
            players.add(new MatchTimeline.Player(slot, List.of(500, r[5]), List.of(0, 9_000), List.of(0, r[4]),
                    List.of(1, 12), List.of(0, r[3]), List.of(0, 15_000), List.of(0, r[0]), List.of(0, r[1]),
                    List.of(0, r[2]), List.of(0, 1), List.of(0, r[6]), List.of(), List.of()));
        }
        MatchTimeline.View timeline = new MatchTimeline.View("EUW1_1", List.of(0, 1136), players, List.of());

        Map<Integer, List<Double>> curve = MatchRating.curve(match, timeline);

        assertEquals(10, curve.size());
        curve.forEach((slot, values) -> assertEquals(List.of(5.0, match.ratings().get(slot).score()), values));
    }

    /** Die Kurve nähert sich der Match-Wertung an, statt am letzten Punkt zu springen. */
    @Test
    void curveReachesTheMatchRatingWithoutAJump() {
        MatchParticipants.View match = view(info(LOPSIDED, true));
        List<MatchTimeline.Player> players = new ArrayList<>();
        for (int slot = 0; slot < 10; slot++) {
            int[] r = LOPSIDED[slot];
            // Kurz vor Schluss fast der Endstand, nur ohne Sichtwert, Heilung und Objective-Schaden.
            players.add(new MatchTimeline.Player(slot, List.of(500, r[5] - 100, r[5]), List.of(0, 8_900, 9_000),
                    List.of(0, r[4], r[4]), List.of(1, 12, 12), List.of(0, r[3], r[3]), List.of(0, 15_000, 15_000),
                    List.of(0, r[0], r[0]), List.of(0, r[1], r[1]), List.of(0, r[2], r[2]), List.of(0, 1, 1),
                    List.of(0, r[6] / 2, r[6] / 2), List.of(), List.of()));
        }
        MatchTimeline.View timeline = new MatchTimeline.View("EUW1_1", List.of(0, 1100, 1136), players, List.of());

        Map<Integer, List<Double>> curve = MatchRating.curve(match, timeline);

        curve.forEach((slot, values) -> {
            assertEquals(match.ratings().get(slot).score(), values.get(2));
            assertEquals(values.get(2), values.get(1), 0.4, "Platz " + slot + ": " + values);
        });
    }

    /**
     * Kills, Tode, Assists, Schaden, CS, Gold, Sicht, Heilung, erlittener Schaden, Objective-Schaden, Türme, verhinderter
     * Schaden, CC-Zeit. Die Sollwerte der Tests darunter stammen aus einer zweiten Rechnung in Python, nicht aus Java.
     */
    private static final int[][] DETAILED = {
            {4, 4, 1, 13_454, 134, 7671, 15, 0, 21_000, 3200, 1, 18_000, 14},
            {2, 6, 1, 5657, 152, 7401, 18, 0, 24_000, 5400, 0, 21_000, 22},
            {2, 5, 0, 10_273, 124, 6334, 12, 0, 12_000, 900, 0, 7000, 6},
            {2, 5, 2, 7899, 136, 6906, 11, 0, 11_000, 1500, 1, 5000, 4},
            {1, 6, 3, 4146, 28, 4792, 30, 900, 14_000, 300, 0, 16_000, 31},
            {4, 4, 2, 12_725, 166, 8158, 14, 0, 26_000, 2800, 1, 35_000, 27},
            {1, 2, 6, 5735, 139, 7763, 16, 0, 19_000, 28_000, 1, 17_000, 9},
            {6, 3, 3, 16_903, 165, 9142, 13, 0, 13_000, 4100, 2, 8000, 11},
            {14, 0, 1, 25_070, 171, 12_055, 15, 0, 8000, 14_000, 4, 4000, 3},
            {1, 2, 15, 3376, 14, 6213, 35, 9000, 7000, 1200, 1, 5000, 12}};
    private static final int[][] STOMP = {
            {0, 9, 0, 2100, 60, 4100, 4, 0, 16_000, 0, 0, 9000, 3},
            {1, 11, 0, 1500, 41, 3600, 5, 0, 17_000, 0, 0, 8000, 2},
            {0, 12, 0, 900, 38, 3300, 2, 0, 15_000, 0, 0, 6000, 1},
            {1, 10, 0, 2600, 70, 4300, 3, 0, 14_000, 0, 0, 5000, 2},
            {0, 10, 1, 700, 9, 2900, 8, 100, 13_000, 0, 0, 7000, 4},
            {5, 1, 9, 16_000, 150, 10_400, 15, 0, 14_000, 9000, 3, 15_000, 20},
            {9, 0, 12, 15_000, 160, 11_800, 25, 0, 17_000, 38_000, 4, 19_000, 18},
            {11, 0, 8, 21_000, 155, 11_900, 14, 0, 9000, 5000, 3, 6000, 9},
            {24, 0, 6, 39_000, 190, 17_500, 18, 0, 8000, 21_000, 7, 5000, 6},
            {3, 1, 28, 5000, 20, 8200, 40, 7000, 8000, 2500, 2, 9000, 25}};

    private static ObjectNode detailed(int[][] rows, int queue, String mode, boolean positions) {
        int[][] basic = new int[rows.length][];
        for (int i = 0; i < rows.length; i++) {
            basic[i] = java.util.Arrays.copyOf(rows[i], 9);
        }
        ObjectNode info = info(basic, positions).put("queueId", queue).put("gameMode", mode);
        for (int i = 0; i < rows.length; i++) {
            ((ObjectNode) info.path("participants").get(i)).put("damageDealtToObjectives", rows[i][9])
                    .put("turretTakedowns", rows[i][10]).put("damageSelfMitigated", rows[i][11])
                    .put("timeCCingOthers", rows[i][12]);
        }
        return info;
    }

    private static void assertScores(ObjectNode info, double... expected) {
        Map<Integer, MatchRating.Rating> ratings = view(info).ratings();
        for (int slot = 0; slot < expected.length; slot++) {
            assertEquals(expected[slot], ratings.get(slot).score(), 0.001, "Platz " + slot + ": " + ratings.get(slot));
        }
    }

    private static void assertParts(ObjectNode info, int slot, Double... expected) {
        assertEquals(List.of(expected), List.copyOf(view(info).ratings().get(slot).parts().values()), "Platz " + slot);
    }

    @Test
    void riftScoresMatchTheSecondCalculation() {
        ObjectNode info = detailed(DETAILED, 420, "CLASSIC", true);

        assertScores(info, 5.0, 3.0, 3.0, 3.4, 2.4, 5.1, 5.0, 6.7, 10.0, 7.7);
        // Viel erlittener Schaden, aber auch die meisten Tode: „frontline“ zählt gekürzt (ohne Kürzung 6,8).
        assertParts(info, 1, 2.0, 3.7, 2.4, 3.9, 6.5, 3.0, 6.0);
        assertParts(info, 5, 4.8, 4.3, 5.7, 5.8, 6.1, 4.5, 9.3);
        // Support: Tode über die KDA und billiger in der Kill-Bilanz, wenig Schaden ist keine Schwäche (5,0 statt 2,8).
        assertParts(info, 9, 7.2, 8.0, 5.0, 6.1, 4.2, 5.4, 4.7);
    }

    /** In Swiftplay verdient der Support viel Gold, das ist dort nichts Besonderes. Die Kill-Bilanz fehlt dort. */
    @Test
    void swiftplayHasItsOwnGoldExpectation() {
        assertScores(detailed(DETAILED, 480, "SWIFTPLAY", true), 4.7, 3.0, 2.7, 3.3, 1.8, 4.8, 5.3, 6.5, 10.0, 7.3);
    }

    /**
     * In langen Spielen sind höhere Werte üblich: Dieselben Zahlen ergeben nach 40 Minuten eine
     * niedrigere Wertung als nach 19. In Swiftplay ist das nicht so.
     */
    @Test
    void theUsualLevelDependsOnTheGameLength() {
        ObjectNode longGame = detailed(DETAILED, 420, "CLASSIC", true).put("gameDuration", 2400);

        assertScores(longGame, 4.8, 2.9, 2.7, 2.9, 2.1, 4.9, 4.9, 6.4, 10.0, 7.3);
        assertEquals(5.10, view(longGame).ratings().get(0).typical(), 0.001);
        assertScores(detailed(DETAILED, 480, "SWIFTPLAY", true).put("gameDuration", 2400),
                4.7, 3.0, 2.7, 3.3, 1.8, 4.8, 5.3, 6.5, 10.0, 7.3);
    }

    @Test
    void modesWithoutPositionsHaveTheirOwnExpectations() {
        ObjectNode aram = detailed(DETAILED, 450, "ARAM", false);

        assertScores(aram, 5.9, 1.6, 1.1, 1.9, 0.6, 5.4, 3.3, 6.9, 10.0, 4.8);
        assertParts(aram, 1, 2.0, 3.9, 2.1, 4.6, 5.0, 3.9, 6.5);
        assertParts(aram, 5, 3.9, 2.4, 6.3, 5.8, 3.5, 4.8, 10.0);
        assertScores(detailed(DETAILED, 900, "URF", false), 5.6, 2.8, 2.4, 3.0, 2.1, 5.2, 3.9, 6.3, 10.0, 4.9);
    }

    @Test
    void missingTurretTakedownsDoNotCostTheJunglerHisObjectiveDamage() {
        ObjectNode info = detailed(DETAILED, 420, "CLASSIC", true);
        for (int slot : new int[]{0, 1}) {
            ((ObjectNode) info.path("participants").get(slot)).put("damageDealtToObjectives", 40_000).put("turretTakedowns", 0);
        }
        Map<Integer, MatchRating.Rating> ratings = view(info).ratings();

        assertEquals(List.of(1.0, 0.0), objectiveShares(ratings.get(1)), "Jungler: nur der Objective-Schaden");
        assertEquals(List.of(0.5, 0.5), objectiveShares(ratings.get(0)), "Toplaner: Türme zählen weiter");
        assertTrue(ratings.get(1).parts().get("objectives") > ratings.get(0).parts().get("objectives"));
    }

    /** Drachen, Grubs und Herolde je Team. */
    private static ObjectNode withMonsters(int queue, String mode, int[]... teams) {
        ObjectNode info = detailed(DETAILED, queue, mode, true);
        for (int team = 0; team < teams.length; team++) {
            ObjectNode objectives = ((ObjectNode) info.path("teams").get(team)).putObject("objectives");
            objectives.putObject("dragon").put("kills", teams[team][0]);
            objectives.putObject("horde").put("kills", teams[team][1]);
            objectives.putObject("riftHerald").put("kills", teams[team][2]);
        }
        return info;
    }

    /**
     * Beim Jungler zählt zur Hälfte der Anteil seines Teams an Drachen, Grubs (je ein Drittel) und Herolden, in beide
     * Richtungen: hier 1 zu 5. Die anderen Rollen betrifft er nicht, ohne solche Monster zählt nur die eigene Leistung.
     */
    @Test
    void monstersOfTheTeamCountHalfForItsJungler() {
        ObjectNode info = withMonsters(420, "CLASSIC", new int[]{1, 0, 0}, new int[]{3, 3, 1});
        MatchParticipants.View match = view(info);

        assertScores(info, 5.0, 3.0, 3.0, 3.4, 2.4, 5.1, 5.0, 6.7, 10.0, 7.7);
        assertParts(info, 1, 2.0, 3.7, 2.4, 3.9, 6.5, 2.8, 6.0);
        assertParts(info, 6, 5.1, 3.0, 2.5, 4.5, 5.8, 7.7, 3.5);
        MatchRating.Check behind = check(match, 1, "MONSTERS").orElseThrow();
        MatchRating.Check ahead = check(match, 6, "MONSTERS").orElseThrow();
        assertEquals(List.of(0.17, 0.83), List.of(behind.value(), ahead.value()));
        assertEquals(List.of(0.5, 0.5, 0.5, 0.5), List.of(behind.average(), behind.expected(), behind.share(), ahead.share()));
        assertEquals(-behind.deviation(), ahead.deviation(), 0.001);
        assertEquals((5 / 6.0 - 0.5) / 0.28, ahead.deviation(), 0.011);
        assertEquals(2, match.ratings().values().stream().flatMap(r -> r.steps().checks().stream())
                .filter(c -> "MONSTERS".equals(c.metric())).count(), "nur bei den Junglern");

        assertTrue(check(view(withMonsters(420, "CLASSIC", new int[]{0, 0, 0}, new int[]{0, 0, 0})), 1, "MONSTERS").isEmpty());
        assertTrue(check(view(withMonsters(480, "SWIFTPLAY", new int[]{1, 0, 0}, new int[]{2, 0, 0})), 1, "MONSTERS").isPresent());
    }

    private static List<Double> objectiveShares(MatchRating.Rating rating) {
        return rating.steps().checks().stream().filter(c -> "objectives".equals(c.part())).map(MatchRating.Check::share).toList();
    }

    @Test
    void frontlineOnlyEverHelpsMidAdcAndSupport() {
        ObjectNode info = detailed(DETAILED, 420, "CLASSIC", true);
        ((ObjectNode) info.path("participants").get(2)).put("timeCCingOthers", 0).put("damageSelfMitigated", 0);
        ((ObjectNode) info.path("participants").get(4)).put("timeCCingOthers", 0).put("damageSelfMitigated", 0)
                .put("totalHealsOnTeammates", 0);
        ((ObjectNode) info.path("participants").get(3)).put("timeCCingOthers", 90).put("damageSelfMitigated", 40_000);
        Map<Integer, MatchRating.Rating> ratings = view(info).ratings();

        for (int slot : new int[]{2, 4}) {
            assertTrue(ratings.get(slot).parts().get("frontline") < 5);
            assertEquals(0.0, ratings.get(slot).steps().points().get("frontline"), "ohne CC kein Abzug");
        }
        assertTrue(ratings.get(3).steps().points().get("frontline") > 0, "mit viel CC ein Bonus");
    }

    /** Der Rechenweg im Tooltip führt genau zur Wertung, und die Kennzahlen ergeben die Teilwerte. */
    @Test
    void theStepsAddUpToTheScore() {
        for (ObjectNode info : List.of(detailed(DETAILED, 420, "CLASSIC", true), detailed(STOMP, 420, "CLASSIC", true),
                detailed(DETAILED, 450, "ARAM", false), detailed(DETAILED, 480, "SWIFTPLAY", true), info(LOPSIDED, true),
                withMonsters(420, "CLASSIC", new int[]{1, 0, 0}, new int[]{3, 3, 1}))) {
            view(info).ratings().forEach((slot, r) -> {
                MatchRating.Steps steps = r.steps();
                double points = steps.points().values().stream().mapToDouble(Double::doubleValue).sum();
                assertEquals(steps.total(), steps.base() + points + steps.length() + steps.high(), 0.06, "Platz " + slot + ": " + r);
                assertEquals(r.score(), Math.max(0, Math.min(10, steps.total())), 0.051);
                r.parts().forEach((part, value) -> {
                    List<MatchRating.Check> checks = steps.checks().stream().filter(c -> c.part().equals(part)).toList();
                    if (checks.isEmpty()) {
                        assertEquals(5, value, "ohne Kennzahlen zählt der Teilwert als üblich");
                        return;
                    }
                    assertEquals(1, checks.stream().mapToDouble(MatchRating.Check::share).sum(), 0.011, part);
                    double mean = checks.stream().mapToDouble(c -> c.deviation() * c.share()).sum();
                    if ("frontline".equals(part)) {
                        mean = (mean - steps.frontOffset()) / steps.frontSpread();
                    }
                    double expected = Math.max(0, Math.min(10, 5 + 2 * mean));
                    if ("participation".equals(part)) {
                        expected = 5 + (expected - 5) * steps.certainty();
                    } else if ("damage".equals(part) && r.weights().get("vision") == 10) {
                        expected = Math.max(5, expected); // Support
                    }
                    assertEquals(value, expected, 0.15, "Platz " + slot + " " + part + ": " + checks);
                });
            });
        }
    }

    /** Über 7 zählt jeder Punkt 1,3-fach, über 9,5 nur 0,44-fach; darunter und ohne Positionen ändert sich nichts. */
    @Test
    void veryGoodScoresAreSpreadOnlyWithPositions() {
        int spread = 0;
        int nearTen = 0;
        for (int[][] rows : List.of(DETAILED, STOMP)) {
            for (MatchRating.Rating r : view(detailed(rows, 420, "CLASSIC", true)).ratings().values()) {
                double before = r.steps().total() - r.steps().high();
                double high = before <= 7 ? 0 : before <= 7 + 2.5 / 1.3 ? 0.3 * (before - 7) : 2.5 + 0.44 * (before - 7 - 2.5 / 1.3) - (before - 7);
                assertEquals(high, r.steps().high(), 0.02, r.toString());
                spread += r.steps().high() > 0 ? 1 : 0;
                nearTen += before > 7 + 2.5 / 1.3 ? 1 : 0;
            }
            view(detailed(rows, 450, "ARAM", false)).ratings().values().forEach(r -> assertEquals(0.0, r.steps().high()));
        }
        assertTrue(spread >= 3 && nearTen >= 2, "Beide Abschnitte kommen vor: " + spread + ", " + nearTen);
    }

    /** {@code reports}: Plätze, bei denen Riot einen AFK-Mitspieler meldet. */
    private static ObjectNode withAfk(int... reports) {
        ObjectNode info = detailed(DETAILED, 420, "CLASSIC", true);
        info.path("participants").forEach(p -> ((ObjectNode) p).putObject("challenges").put("hadAfkTeammate", 0));
        for (int slot : reports) {
            ((ObjectNode) info.path("participants").get(slot).path("challenges")).put("hadAfkTeammate", 1);
        }
        return info;
    }

    /** Wer AFK war, bekommt weder Wertung noch Platz; die Wertungen der anderen bleiben gleich. */
    @Test
    void theAfkPlayerHasNoRating() {
        Map<Integer, MatchRating.Rating> all = view(withAfk()).ratings();
        int ace = all.entrySet().stream().filter(e -> "ACE".equals(e.getValue().badge())).findFirst().orElseThrow().getKey();
        int[] mates = java.util.stream.IntStream.range(0, 5).filter(slot -> slot != ace).toArray();

        MatchParticipants.View match = view(withAfk(mates));

        assertEquals(9, match.ratings().size());
        assertTrue(!match.ratings().containsKey(ace) && match.teams().get(0).players().get(ace).afk());
        match.ratings().forEach((slot, r) -> assertEquals(all.get(slot).score(), r.score()));
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9),
                match.ratings().values().stream().map(MatchRating.Rating::rank).sorted().toList());
        assertEquals(1, match.ratings().entrySet().stream().filter(e -> "ACE".equals(e.getValue().badge()) && e.getKey() < 5).count());
    }

    /** Melden alle fünf einen AFK-Mitspieler, waren es zwei oder mehr: Wer, sagt Riot nicht. */
    @Test
    void severalAfkPlayersStayUnknown() {
        assertEquals(10, view(withAfk(0, 1, 2, 3, 4)).ratings().size());
    }

    @Test
    void theAfkPlayerHasNoCurve() {
        MatchParticipants.View match = view(withAfk(0, 1, 2, 3));
        List<MatchTimeline.Player> players = new ArrayList<>();
        for (int slot = 0; slot < 10; slot++) {
            List<Integer> two = List.of(0, 1);
            players.add(new MatchTimeline.Player(slot, two, two, two, two, two, two, two, two, two, two, two, List.of(), List.of()));
        }

        Map<Integer, List<Double>> curve = MatchRating.curve(match,
                new MatchTimeline.View("EUW1_1", List.of(0, 1136), players, List.of()));

        assertEquals(match.ratings().keySet(), curve.keySet());
        assertEquals(9, curve.size());
    }

    /** Riot lässt selten eine Position offen: Die fehlende Rolle ist eindeutig, die Wertungen ändern sich nicht. */
    @Test
    void oneMissingPositionPerTeamIsFilledIn() {
        ObjectNode info = detailed(DETAILED, 440, "CLASSIC", true);
        Map<Integer, MatchRating.Rating> complete = view(info).ratings();
        ((ObjectNode) info.path("participants").get(2)).put("teamPosition", "");
        ((ObjectNode) info.path("participants").get(9)).put("teamPosition", "");

        assertEquals(complete, view(info).ratings());
    }

    /** Mehrere Zehnen: Der Platz folgt der ungekappten Wertung, nicht der Reihenfolge in der Liste. */
    @Test
    void cappedScoresKeepTheirOrder() {
        assertScores(detailed(STOMP, 420, "CLASSIC", true), 0.3, 1.4, 0.3, 1.2, 0.4, 7.8, 9.8, 9.8, 10.0, 10.0);
        int[][] twoCarries = STOMP.clone();
        twoCarries[7] = new int[]{16, 0, 10, 30_000, 175, 15_000, 16, 0, 9000, 8000, 4, 6000, 9};
        Map<Integer, MatchRating.Rating> ratings = view(detailed(twoCarries, 420, "CLASSIC", true)).ratings();

        assertEquals(List.of(10.0, 10.0), List.of(ratings.get(7).score(), ratings.get(8).score()));
        assertEquals(List.of(2, 1), List.of(ratings.get(7).rank(), ratings.get(8).rank()));
    }

    /** Zwischenstand der Kurve mit den eigenen Kennzahlen des Verlaufs (Wards, Beteiligungen, erlittener Schaden). */
    @Test
    void curveMatchesTheSecondCalculation() {
        MatchParticipants.View match = view(detailed(DETAILED, 420, "CLASSIC", true));
        List<MatchTimeline.Player> players = new ArrayList<>();
        for (int slot = 0; slot < 10; slot++) {
            int[] r = DETAILED[slot];
            int share = 40 + 3 * slot;
            int objectives = r[10] + slot % 3;
            players.add(new MatchTimeline.Player(slot, List.of(r[5] * share / 100, r[5]), List.of(0, 9_000),
                    List.of(0, r[4]), List.of(1, 12), List.of(r[3] * share / 100, r[3]), List.of(r[8] * share / 100, r[8]),
                    List.of(r[0] * share / 100, r[0]), List.of(r[1] * share / 100, r[1]), List.of(r[2] * share / 100, r[2]),
                    List.of(objectives * share / 100, objectives), List.of(r[6] * share / 200, r[6] / 2), List.of(), List.of()));
        }

        Map<Integer, List<Double>> curve = MatchRating.curve(match,
                new MatchTimeline.View("EUW1_1", List.of(480, 1136), players, List.of()));

        double[] expected = {3.9, 2.8, 2.9, 2.9, 2.9, 5.2, 4.5, 6.9, 9.0, 8.1};
        for (int slot = 0; slot < 10; slot++) {
            assertEquals(expected[slot], curve.get(slot).get(0), 0.001, "Platz " + slot);
        }
    }
}
