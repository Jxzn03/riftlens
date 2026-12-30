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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SummonerRecommendationsTest {


    private static MatchRow row(int champion, String position, boolean win) {
        return row(420, champion, position, win, null);
    }

    private static MatchRow row(int queue, int champion, String position, boolean win, Integer opponent) {
        return row(queue, champion, position, win, opponent, 0);
    }

    private static MatchRow row(int queue, int champion, String position, boolean win, Integer opponent, long startedAt) {
        Role role = java.util.Arrays.stream(Role.values()).filter(r -> r.label().equals(position)).findFirst().orElseThrow();
        MatchRow.Details details = opponent == null ? null : new MatchRow.Details("", null, 0, null, 0, 0, 0, 0, 0, 0,
                List.of(), null, null, new MatchRow.Opponent(opponent, "Gegner"));
        return new MatchRow("", queue, "", false, champion, "", win, 0, 0, 0, 0, 1800, 0, startedAt, role, List.of(), List.of(),
                details, null, null, null);
    }

    private static List<MatchRow> games(int count, int champion, String position) {
        List<MatchRow> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            rows.add(row(champion, position, i % 2 == 0));
        }
        return rows;
    }

    private static LolalyticsFullTierList.Row tier(double winRate, double pickRate, double banRate) {
        return new LolalyticsFullTierList.Row(1, "S", "jungle", 0.9, winRate, pickRate, banRate, 0, 10_000);
    }

    /** Auf der Bot-Lane selten, wie Magier dort. */
    private static LolalyticsFullTierList.Row rare(double winRate, double pickRate) {
        return new LolalyticsFullTierList.Row(1, "S", "middle", 0.2, winRate, pickRate, 0.02, 0, 10_000);
    }

    private static Map<Role, LolalyticsFullTierList> list(Role role, Map<Integer, LolalyticsFullTierList.Row> rows) {
        return Map.of(role, new LolalyticsFullTierList("16.23", 1_000_000, 0.5, rows, Map.of()));
    }

    /** Champions derselben Zehnergruppe spielen sich fast gleich, alle anderen fremd. */
    private static final SummonerRecommendations.Similarity GROUPS = (role, a, b) -> a / 10 == b / 10 ? 0.9 : 0;

    private static final Set<Integer> MAGES = Set.of(90, 91, 92, 93, 94);

    private static SummonerRecommendations.Result compute(List<MatchRow> rows, List<MatchRow> other, List<Mastery> mastery,
                                                          Map<Role, LolalyticsFullTierList> lists, Role only) {
        return SummonerRecommendations.compute(rows, other, SummonerRecommendations.byKey(mastery), GROUPS, MAGES, lists, only);
    }

    private static SummonerRecommendations.Result compute(List<MatchRow> rows, Map<Role, LolalyticsFullTierList> lists) {
        return compute(rows, List.of(), List.of(), lists, null);
    }

    private static Mastery mastery(int champion, int level, long points) {
        return new Mastery(champion, level, points, 0, 0, 0, 0, 0, List.of(), Map.of(), 0, null);
    }

    private static List<Integer> keys(List<SummonerRecommendations.Pick> picks) {
        return picks.stream().map(SummonerRecommendations.Pick::championKey).toList();
    }

    private static List<Integer> banKeys(SummonerRecommendations.Result result) {
        return result.bans().stream().map(SummonerRecommendations.Ban::championKey).toList();
    }

    private static List<String> codes(List<SummonerRecommendations.Tag> tags) {
        return tags.stream().map(SummonerRecommendations.Tag::code).toList();
    }

    @Test
    void picksFollowThePlaystyleNotTheWinRate() {
        Map<Integer, LolalyticsFullTierList.Row> rows = new HashMap<>();
        rows.put(10, tier(0.52, 0.10, 0.10)); // gespielt: fällt weg
        rows.put(11, tier(0.51, 0.05, 0.01)); // passt
        rows.put(50, tier(0.55, 0.10, 0.01)); // am stärksten, aber fremd
        rows.put(12, tier(0.44, 0.05, 0.01)); // passt, aber klar schwach
        // passt, ist im Jungle aber ein Randpick
        rows.put(13, new LolalyticsFullTierList.Row(1, "S", "top", 0.3, 0.52, 0.008, 0.01, 0, 10_000));

        SummonerRecommendations.Result result = compute(games(10, 10, "Jungle"), list(Role.JUNGLE, rows));

        assertEquals(SummonerRecommendations.Status.OK, result.status());
        assertEquals("JUNGLE", result.mainRole());
        assertEquals(List.of(11), keys(result.items()), "lieber weniger als unpassende Vorschläge");
        SummonerRecommendations.Pick pick = result.items().getFirst();
        assertEquals(List.of("archetype_fit", "new_for_summoner", "honey_champion", "low_ban_rate"), codes(pick.tags()));
        assertEquals(List.of(10), pick.similar(), "nennt den ähnlichen eigenen Champion");
    }

    @Test
    void masteryPointsOutweighAForeignPlaystyle() {
        Map<Integer, LolalyticsFullTierList.Row> rows = Map.of(11, tier(0.51, 0.05, 0.05), 50, tier(0.51, 0.05, 0.05), 60, tier(0.51, 0.05, 0.05));

        SummonerRecommendations.Result result = compute(games(10, 10, "Jungle"), List.of(), List.of(mastery(50, 9, 200_000)),
                list(Role.JUNGLE, rows), null);

        assertEquals(List.of(11, 50), keys(result.items()));
        assertTrue(codes(result.items().get(1).tags()).contains("familiar"));
        assertEquals(9, result.items().get(1).mastery());
    }

    /** Für die Evaluation: eine feste Position, auch wenn sie nicht die meistgespielte ist. */
    @Test
    void aFixedPositionReplacesTheMainPosition() {
        List<MatchRow> rows = new ArrayList<>(games(8, 10, "Jungle"));
        rows.addAll(games(2, 20, "Top"));
        Map<Role, LolalyticsFullTierList> lists = new HashMap<>(list(Role.JUNGLE, Map.of(11, tier(0.51, 0.05, 0.01))));
        lists.putAll(list(Role.TOP, Map.of(21, tier(0.51, 0.05, 0.01))));

        SummonerRecommendations.Result result = compute(rows, List.of(), List.of(), lists, Role.TOP);

        assertEquals("TOP", result.mainRole());
        assertEquals(List.of(21), keys(result.items()));
        assertEquals(List.of(11), keys(compute(rows, lists).items()));
    }

    /** Wer Hunderte Spiele hat, hat fast alles schon dreimal gespielt; das macht einen Champion nicht zum Pool-Champion. */
    @Test
    void aFewGamesDoNotCountAsPlayedInALargePool() {
        List<MatchRow> many = new ArrayList<>(games(400, 10, "Jungle"));
        many.addAll(games(5, 11, "Jungle"));
        List<MatchRow> few = new ArrayList<>(games(20, 10, "Jungle"));
        few.addAll(games(5, 11, "Jungle"));
        Map<Role, LolalyticsFullTierList> lists = list(Role.JUNGLE, Map.of(11, tier(0.51, 0.05, 0.05), 12, tier(0.51, 0.05, 0.05)));

        assertTrue(keys(compute(many, lists).items()).contains(11), "5 von 405 Spielen");
        assertFalse(keys(compute(few, lists).items()).contains(11), "5 von 25 Spielen");
    }

    @Test
    void exoticPicksAreRareFitThePlaystyleAndAreNotWeak() {
        Map<Integer, LolalyticsFullTierList.Row> rows = new HashMap<>();
        for (int k = 20; k < 40; k++) {
            rows.put(k, tier(0.52, 0.05, 0.05)); // verbreitet
        }
        rows.put(11, new LolalyticsFullTierList.Row(1, "S", "top", 0.3, 0.515, 0.006, 0.01, 0, 10_000)); // selten und passend
        rows.put(12, tier(0.40, 0.006, 0.01)); // selten, aber klar schwach
        rows.put(13, tier(0.55, 0.001, 0.01)); // zu selten, um etwas auszusagen
        rows.put(50, tier(0.56, 0.006, 0.01)); // selten und stark, aber fremd
        List<MatchRow> played = new ArrayList<>(games(10, 10, "Jungle"));

        SummonerRecommendations.Result result = compute(played, list(Role.JUNGLE, rows));

        assertEquals(List.of(11), keys(result.exotic()));
        SummonerRecommendations.Pick pick = result.exotic().getFirst();
        assertEquals(result.items().size() + 1, pick.rank(), "Rang zählt weiter");
        assertEquals("exotic", codes(pick.tags()).getFirst());
        assertFalse(codes(pick.tags()).contains("honey_champion"));
    }

    @Test
    void otherOwnAccountsCountAsPlayedButWeighLess() {
        List<MatchRow> rows = games(6, 10, "Jungle");
        List<MatchRow> other = games(10, 12, "Top"); // Zweitkonto: Champion 12 oft gespielt, andere Position
        Map<Role, LolalyticsFullTierList> lists = list(Role.JUNGLE, Map.of(11, tier(0.51, 0.05, 0.01), 12, tier(0.51, 0.05, 0.01)));

        SummonerRecommendations.Result together = compute(rows, other, List.of(), lists, null);

        assertTrue(keys(compute(rows, lists).items()).contains(12));
        assertEquals(List.of(11), keys(together.items()), "auf dem Zweitkonto schon gespielt");
        assertEquals("JUNGLE", together.mainRole(), "10 halb gewichtete Top-Spiele (5) überwiegen 6 Jungle-Spiele nicht");
    }

    /** Häufigkeit mal Vorteil: Eine kleine schlechte Bilanz macht aus einem schwachen, seltenen Gegner keinen Bann. */
    @Test
    void bansWeighFrequencyAndStrengthAndTrustTheOwnRecordOnlySlowly() {
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        for (int k = 60; k < 80; k++) {
            list.put(k, tier(0.50, 0.05, 0.05));
        }
        list.put(80, tier(0.53, 0.10, 0.05)); // stark und häufig
        list.put(81, tier(0.53, 0.05, 0.05)); // ebenso stark, halb so häufig
        list.put(82, tier(0.53, 0.01, 0.05)); // stark, aber kaum anzutreffen
        list.put(83, tier(0.47, 0.05, 0.05)); // schwach, Bilanz 0:4
        List<MatchRow> rows = new ArrayList<>(games(40, 10, "Jungle"));
        for (int i = 0; i < 4; i++) {
            rows.add(row(420, 10, "Jungle", false, 83));
        }

        SummonerRecommendations.Result result = compute(rows, list(Role.JUNGLE, list));

        assertEquals(List.of(80, 81), banKeys(result).subList(0, 2));
        assertFalse(banKeys(result).contains(82), "zu selten");
        assertFalse(banKeys(result).contains(83), "0:4 gegen einen schwachen Champion ist noch kein Grund");
    }

    @Test
    void aClearlyLosingRecordMakesABanAndRemovesThePick() {
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        for (int k = 60; k < 80; k++) {
            list.put(k, tier(0.50, 0.05, 0.05));
        }
        list.put(11, tier(0.51, 0.05, 0.05));
        List<MatchRow> rows = new ArrayList<>(games(40, 10, "Jungle"));
        for (int i = 0; i < 14; i++) {
            rows.add(row(420, 10, "Jungle", i < 3, 11)); // 3:11
        }

        SummonerRecommendations.Result result = compute(rows, list(Role.JUNGLE, list));

        assertFalse(keys(result.items()).contains(11));
        SummonerRecommendations.Ban ban = result.bans().getFirst();
        assertEquals(11, ban.championKey());
        assertTrue(ban.losing());
        assertEquals("Deine Bilanz 3:11", ban.tags().getFirst().label());
    }

    @Test
    void ownChampionsAreNoBansUnlessPlayedLongAgo() {
        long day = 24L * 60 * 60 * 1000;
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        for (int k = 60; k < 80; k++) {
            list.put(k, tier(0.50, 0.05, 0.05));
        }
        list.put(80, tier(0.54, 0.08, 0.05));
        list.put(90, tier(0.54, 0.08, 0.05));
        List<MatchRow> rows = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            rows.add(row(420, 10, "Jungle", i % 2 == 0, null, 1000 * day));
        }
        for (int i = 0; i < 3; i++) {
            rows.add(row(420, 80, "Jungle", true, null, 990 * day)); // gerade gelernt
            rows.add(row(420, 90, "Jungle", true, null, 500 * day)); // vor über einem Jahr probiert
        }

        List<Integer> bans = banKeys(compute(rows, list(Role.JUNGLE, list)));

        assertFalse(bans.contains(80));
        assertTrue(bans.contains(90));
    }

    @Test
    void picksAndBansNeverOverlap() {
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        for (int k = 11; k < 20; k++) {
            list.put(k, tier(0.50 + k / 1000.0, 0.05, 0.05));
        }
        for (int k = 60; k < 80; k++) {
            list.put(k, tier(0.49, 0.05, 0.05));
        }

        SummonerRecommendations.Result result = compute(games(10, 10, "Jungle"), list(Role.JUNGLE, list));

        assertTrue(result.items().size() >= SummonerRecommendations.VISIBLE);
        assertFalse(result.bans().isEmpty());
        assertTrue(banKeys(result).stream().noneMatch(k -> keys(result.items()).contains(k) || keys(result.exotic()).contains(k)));
    }

    /** Für Schützen-Spieler ist alles Seltene stilfremd, auf der Bot-Lane aber oft stark: Magier, aber nicht nur. */
    @Test
    void exoticBotPicksMixMagesAndOthers() {
        Map<Integer, LolalyticsFullTierList.Row> list = new HashMap<>();
        for (int k = 20; k < 40; k++) {
            list.put(k, tier(0.51, 0.05, 0.05));
        }
        for (int k = 90; k < 95; k++) {
            list.put(k, rare(0.545 - (k - 90) / 1000.0, 0.01));
        }
        list.put(50, rare(0.53, 0.01));
        list.put(60, rare(0.53, 0.01));
        list.put(70, rare(0.49, 0.01)); // schwach
        list.put(80, rare(0.56, 0.001)); // Einzelfall
        List<MatchRow> rows = new ArrayList<>(games(20, 20, "ADC"));
        rows.addAll(games(4, 90, "ADC")); // spielt er schon auf der Bot-Lane
        rows.addAll(games(5, 91, "Mid")); // nur Mid: bleibt ein Vorschlag

        SummonerRecommendations.Result result = compute(rows, list(Role.BOTTOM, list));

        assertEquals(Set.of(91, 92, 93, 50, 60), Set.copyOf(keys(result.exotic())));
        assertTrue(codes(result.exotic().stream().filter(p -> p.championKey() == 91).findFirst().orElseThrow().tags()).contains("familiar"));

        list.remove(50);
        list.remove(60);
        assertEquals(Set.of(91, 92, 93, 94), Set.copyOf(keys(compute(rows, list(Role.BOTTOM, list)).exotic())), "ohne andere mehr Magier");
    }

    @Test
    void measuredStyleKnowsRelatedChampionsAndFallsBackToTheClass() {
        SummonerRecommendations.Similarity style = SummonerRecommendations.measured(Map.of(1, List.of("Mage"), 99999, List.of("Mage")));
        double wukongJarvan = style.of(Role.JUNGLE, 62, 59);
        double wukongNidalee = style.of(Role.JUNGLE, 62, 76);
        assertTrue(wukongJarvan > 2 * wukongNidalee, wukongJarvan + " gegen " + wukongNidalee);
        assertTrue(style.of(Role.MIDDLE, 1, 99999) > 0, "neuer Champion ohne Messung");
    }

    @Test
    void withoutCachedTierListThereIsAHintInsteadOfAFetch() {
        SummonerRecommendations.Result result = compute(List.of(row(1, "Mid", true)), Map.of());
        assertEquals(SummonerRecommendations.Status.NO_META, result.status());
        assertEquals("Mid", result.mainRoleLabel());
        assertEquals(SummonerRecommendations.Status.NO_GAMES, compute(List.of(), Map.of()).status());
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
        assertEquals("TOP", compute(rows, Map.of()).mainRole());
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
