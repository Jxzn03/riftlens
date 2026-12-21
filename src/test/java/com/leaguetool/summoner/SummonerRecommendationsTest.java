package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SummonerRecommendationsTest {


    private static MatchRow row(int champion, String position, boolean win) {
        return row(420, champion, position, win, null);
    }

    private static MatchRow row(int queue, int champion, String position, boolean win, Integer opponent) {
        Role role = java.util.Arrays.stream(Role.values()).filter(r -> r.label().equals(position)).findFirst().orElseThrow();
        MatchRow.Details details = opponent == null ? null : new MatchRow.Details("", null, 0, null, 0, 0, 0, 0, 0, 0,
                List.of(), null, null, new MatchRow.Opponent(opponent, "Gegner"));
        return new MatchRow("", queue, "", false, champion, "", win, 0, 0, 0, 0, 1800, 0, 0, role, List.of(), List.of(),
                details, null, null, null);
    }

    private static LolalyticsFullTierList.Row tier(double winRate, double pickRate, double banRate) {
        return new LolalyticsFullTierList.Row(1, "S", "jungle", 0.9, winRate, pickRate, banRate, 0, 10_000);
    }

    private static List<Integer> keys(SummonerRecommendations.Result result) {
        return result.items().stream().map(SummonerRecommendations.Pick::championKey).toList();
    }

    private static List<String> codes(SummonerRecommendations.Pick pick) {
        return pick.tags().stream().map(SummonerRecommendations.Tag::code).toList();
    }

    @Test
    void recommendsUnplayedStrongChampionsOfTheMainPosition() {
        List<MatchRow> rows = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            rows.add(row(1, "Jungle", i < 7)); // Assassine, viel gespielt und erfolgreich
        }
        rows.add(row(2, "Top", false));
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        list.put(1, tier(0.55, 0.10, 0.10)); // gespielt: fällt weg
        list.put(3, tier(0.53, 0.05, 0.01)); // stark, Assassine, kaum gebannt
        list.put(4, tier(0.47, 0.05, 0.01)); // schwach
        Map<Integer, List<String>> tags = Map.of(1, List.of("Assassin"), 3, List.of("Assassin"), 4, List.of("Tank"));
        Map<Role, LolalyticsFullTierList> lists = Map.of(Role.JUNGLE,
                new LolalyticsFullTierList("16.23", 1_000_000, 0.5, list, Map.of()));

        SummonerRecommendations.Result result = SummonerRecommendations.compute(rows, Map.of(3, 2), tags, lists);

        assertEquals(SummonerRecommendations.Status.OK, result.status());
        assertEquals("JUNGLE", result.mainRole());
        assertEquals(List.of(3, 4), keys(result), "gespielter Champion fehlt");
        List<String> codes = codes(result.items().getFirst());
        assertEquals(List.of("main_position_match", "archetype_fit", "new_for_summoner", "honey_champion", "low_ban_rate"), codes);
        assertEquals(2, result.items().getFirst().mastery());
    }

    @Test
    void familiarChampionsSubPositionAndClassMixAreConsidered() {
        List<MatchRow> rows = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            rows.add(row(1, "Jungle", i < 6));
        }
        for (int i = 0; i < 4; i++) {
            rows.add(row(2, "Top", true));
        }
        Map<Integer, LolalyticsFullTierList.Row> jungle = new HashMap<>();
        Map<Integer, List<String>> tags = new HashMap<>(Map.of(1, List.of("Assassin"), 2, List.of("Fighter")));
        for (int k = 10; k < 20; k++) {
            jungle.put(k, tier(0.53, 0.05, 0.05));
            tags.put(k, List.of("Assassin"));
        }
        jungle.put(20, tier(0.50, 0.05, 0.05));
        tags.put(20, List.of("Tank"));
        Map<Integer, LolalyticsFullTierList.Row> top = Map.of(30, new LolalyticsFullTierList.Row(1, "S", "top", 0.9, 0.53, 0.05, 0.05, 0, 10_000));
        tags.put(30, List.of("Fighter"));
        Map<Role, LolalyticsFullTierList> lists = Map.of(
                Role.JUNGLE, new LolalyticsFullTierList("16.23", 1_000_000, 0.5, jungle, Map.of()),
                Role.TOP, new LolalyticsFullTierList("16.23", 1_000_000, 0.5, top, Map.of()));

        SummonerRecommendations.Result result = SummonerRecommendations.compute(rows, Map.of(20, 7), tags, lists);

        List<Integer> keys = keys(result);
        assertEquals(SummonerRecommendations.COUNT, keys.size());
        assertTrue(keys.contains(20), "schwächerer Tank kommt dank Klassen-Mix trotz zehn Assassinen hinein");
        assertTrue(keys.contains(30), "Kandidat der Nebenposition");
        List<String> codes = codes(result.items().stream().filter(i -> i.championKey() == 20).findFirst().orElseThrow());
        assertTrue(codes.contains("familiar") && !codes.contains("new_for_summoner"), codes.toString());
    }

    @Test
    void otherOwnAccountsCountAsPlayedButWeighLess() {
        List<MatchRow> rows = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            rows.add(row(1, "Jungle", true));
        }
        List<MatchRow> other = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            other.add(row(3, "Top", true)); // Zweitkonto: Champion 3 oft gespielt, andere Position
        }
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        list.put(3, tier(0.53, 0.05, 0.01));
        list.put(4, tier(0.52, 0.05, 0.01));
        Map<Integer, List<String>> tags = Map.of(1, List.of("Assassin"), 3, List.of("Assassin"), 4, List.of("Tank"));
        Map<Role, LolalyticsFullTierList> lists = Map.of(Role.JUNGLE, new LolalyticsFullTierList("16.23", 1_000_000, 0.5, list, Map.of()));

        SummonerRecommendations.Result alone = SummonerRecommendations.compute(rows, Map.of(), tags, lists);
        SummonerRecommendations.Result together = SummonerRecommendations.compute(rows, other, Map.of(), tags, lists);

        assertTrue(keys(alone).contains(3));
        assertFalse(keys(together).contains(3), "auf dem Zweitkonto schon gespielt");
        assertEquals("JUNGLE", together.mainRole(), "10 halb gewichtete Top-Spiele (5) überwiegen 6 Jungle-Spiele nicht");
    }

    @Test
    void bansFavourLaneOpponentsYouLoseAgainstAndNeverRepeatPicks() {
        List<MatchRow> rows = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            rows.add(row(420, 1, "Jungle", false, 7));
        }
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        for (int k = 10; k < 22; k++) {
            list.put(k, tier(0.52, 0.05, 0.01));
        }
        list.put(7, tier(0.49, 0.05, 0.01)); // schwach laut Meta, aber 0:4 gegen dich
        list.put(1, tier(0.55, 0.05, 0.01)); // eigener Champion: nie als Bann
        Map<Role, LolalyticsFullTierList> lists = Map.of(Role.JUNGLE, new LolalyticsFullTierList("16.23", 1_000_000, 0.5, list, Map.of()));

        SummonerRecommendations.Result result = SummonerRecommendations.compute(rows, Map.of(), Map.of(), lists);

        List<SummonerRecommendations.Ban> bans = result.bans();
        assertEquals(SummonerRecommendations.BAN_COUNT, bans.size());
        assertEquals(7, bans.getFirst().championKey());
        assertEquals(SummonerRecommendations.COUNT, result.items().size());
        List<Integer> picks = keys(result);
        assertTrue(bans.stream().noneMatch(b -> picks.contains(b.championKey()) || b.championKey() == 1));
    }

    @Test
    void aLongLosingRecordOutweighsAShortOne() {
        List<MatchRow> rows = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            rows.add(vs(8, false)); // 0:3
        }
        for (int i = 0; i < 11; i++) {
            rows.add(vs(9, i < 3)); // 3:8
        }
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        for (int k = 8; k < 22; k++) {
            list.put(k, tier(0.51, 0.05, 0.01));
        }
        Map<Role, LolalyticsFullTierList> lists = Map.of(Role.JUNGLE, new LolalyticsFullTierList("16.23", 1_000_000, 0.5, list, Map.of()));

        List<SummonerRecommendations.Ban> bans = SummonerRecommendations.compute(rows, Map.of(), Map.of(), lists).bans();

        assertEquals(List.of(9, 8), bans.stream().limit(2).map(SummonerRecommendations.Ban::championKey).toList(), "3:8 wiegt schwerer als 0:3");
    }

    private static MatchRow vs(int opponent, boolean win) {
        return row(420, 1, "Jungle", win, opponent);
    }
    @Test
    void withoutCachedTierListThereIsAHintInsteadOfAFetch() {
        SummonerRecommendations.Result result = SummonerRecommendations.compute(List.of(row(1, "Mid", true)), Map.of(), Map.of(), Map.of());
        assertEquals(SummonerRecommendations.Status.NO_META, result.status());
        assertEquals("Mid", result.mainRoleLabel());
        assertEquals(SummonerRecommendations.Status.NO_GAMES, SummonerRecommendations.compute(List.of(), Map.of(), Map.of(), Map.of()).status());
    }

    private static MatchRow stored(int champion, int opponent, boolean win, int queue) {
        ObjectNode m = Json.MAPPER.createObjectNode().put("x", SummonerHistory.SCHEMA).put("queueId", queue).put("gameDuration", 1800)
                .put("gameEndTimestamp", 1L).put("gameCreation", 1L);
        m.putObject("p").put("championId", champion).put("win", win).put("kills", 3).put("deaths", 1).put("assists", 2);
        if (opponent > 0) {
            m.putObject("o").put("championId", opponent);
        }
        return MatchRow.of("", m);
    }

    @Test
    void teamRankedCountsAsRiftQueue() {
        OwnMatchups.Result result = OwnMatchups.of(List.of(stored(91, 163, false, 710), stored(91, 163, true, 420)));
        assertEquals(2, result.games(), "5v5 Teamranked (710) läuft auf Summoner's Rift mit festen Positionen");
        assertEquals(2, result.vs().get(163).games());

        List<MatchRow> rows = List.of(
                row(710, 1, "Top", true, null),
                row(710, 1, "Top", true, null),
                row(2, "Jungle", true));
        assertEquals("TOP", SummonerRecommendations.compute(rows, Map.of(), Map.of(), Map.of()).mainRole());
    }
    @Test
    void ownMatchupsAnyCountsEnemiesOnEveryPosition() {
        MatchRow.Details team = new MatchRow.Details("", null, 0, null, 0, 0, 0, 0, 0, 0, List.of(), null, null,
                new MatchRow.Opponent(163, "Taliyah"), List.of(163, 5, 9), null, null, null);
        MatchRow won = new MatchRow("", 420, "", false, 91, "", true, 0, 0, 0, 0, 1800, 0, 0, Role.MIDDLE, List.of(), List.of(),
                team, null, null, null);
        OwnMatchups.Result result = OwnMatchups.of(List.of(won, stored(91, 5, false, 420)));
        assertEquals(1, result.vs().get(163).games(), "Lane-Bilanz unverändert");
        assertFalse(result.vs().containsKey(9));
        assertEquals(1, result.any().get(9).games(), "Gegner auf anderer Position zählt");
        assertEquals(1, result.any().get(9).wins());
        assertEquals(1, result.any().get(163).games(), "Lane-Gegner nicht doppelt");
        assertEquals(2, result.any().get(5).games(), "auch Eintrag ohne Gegnerteam zählt über den Lane-Gegner");
    }

    @Test
    void ownMatchupsCountOnlyRiftGamesWithALaneOpponent() {
        List<MatchRow> matches = List.of(stored(91, 163, false, 420), stored(91, 163, false, 400), stored(7, 163, true, 420),
                stored(91, 0, true, 420), stored(91, 163, true, 450));
        OwnMatchups.Result result = OwnMatchups.of(matches);
        assertEquals(3, result.games());
        OwnMatchups.Versus vs = result.vs().get(163);
        assertEquals(3, vs.games());
        assertEquals(1, vs.wins());
        OwnMatchups.Line first = vs.champions().getFirst();
        assertEquals(91, first.key(), "Talon gegen Taliyah: 0:2");
        assertEquals(2, first.games());
        assertEquals(0, first.wins());
        assertEquals(3, result.own().get(91).games(), "eigene Spiele zählen auch ohne Lane-Gegner, ARAM nicht");
        assertFalse(result.vs().containsKey(0));
        assertTrue(result.own().containsKey(7));
    }
}
