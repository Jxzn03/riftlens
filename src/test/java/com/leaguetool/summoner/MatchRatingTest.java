package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", positions ? 420 : 450).put("gameDuration", 1136);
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

    /** Alle gleich: Für jede Rolle üblich heißt ungefähr 5, ohne Rollen genau 5. */
    @Test
    void identicalPlayersWithoutRolesAllGetFive() {
        int[][] rows = new int[10][];
        java.util.Arrays.fill(rows, new int[]{3, 3, 3, 10_000, 100, 8_000, 20, 1_000});

        Map<Integer, MatchRating.Rating> ratings = view(info(rows, false)).ratings();

        assertEquals(10, ratings.size());
        ratings.values().forEach(r -> assertEquals(5.0, r.score(), 0.11));
    }

    /**
     * Beide Teams gleich, jede Rolle mit für sie typischen Werten: Alle liegen nahe 5, auch der Support mit wenig Schaden
     * und CS und der Jungler mit wenig Sicht.
     */
    @Test
    void typicalValuesOfEachRoleGiveAboutFive() {
        int[][] team = {
                {4, 5, 6, 20_700, 189, 10_900, 21, 100, 25_800}, {5, 4, 11, 17_350, 182, 11_660, 25, 50, 23_600},
                {5, 5, 8, 21_450, 189, 11_000, 19, 50, 16_600}, {7, 5, 6, 21_650, 198, 12_430, 17, 30, 13_600},
                {1, 5, 15, 10_700, 32, 8_360, 64, 3_000, 16_600}};
        int[][] rows = new int[10][];
        for (int i = 0; i < 10; i++) {
            rows[i] = team[i % 5];
        }

        Map<Integer, MatchRating.Rating> ratings = view(info(rows, true)).ratings();

        ratings.forEach((slot, r) -> assertEquals(5.0, r.score(), 0.5, ROLES[slot % 5] + ": " + r));
        assertEquals(1.46, ratings.get(4).scale(), 0.001, "Support-Wertungen streuen sonst weniger");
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
        ratings.values().forEach(r -> {
            assertTrue(r.score() >= 0 && r.score() <= 10);
            assertEquals(100, r.weights().values().stream().mapToInt(Integer::intValue).sum());
        });
    }

    @Test
    void remakesHaveNoRating() {
        ObjectNode info = info(LOPSIDED, true);
        ((ObjectNode) info.path("participants").get(0)).put("gameEndedInEarlySurrender", true);

        assertTrue(view(info).ratings().isEmpty());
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
}
