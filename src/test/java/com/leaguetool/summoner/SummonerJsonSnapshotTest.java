package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.node.ArrayNode;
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

/** Hält das JSON der Summoner-Auswertungen fest, das die Oberfläche liest (Empfehlungen, eigene Bilanz, Teilnehmer). */
class SummonerJsonSnapshotTest {

    private static void same(String name, String expected, Object actual) {
        String json = Json.write(actual);
        assertEquals(Json.tree(expected), Json.tree(json), name + ": " + json);
    }

    private static MatchRow row(Role role, int champion, boolean win, Integer opponent) {
        MatchRow.Details details = new MatchRow.Details("blue", null, 0, null, 0, 0, 0, 0, 0, 0, List.of(), null, null,
                opponent == null ? null : new MatchRow.Opponent(opponent, "Gegner"));
        return new MatchRow("", 420, "", false, champion, "", win, 3, 1, 2, 0, 1800, 0, 7, role, List.of(), List.of(),
                details, null, null, null);
    }

    private static LolalyticsFullTierList.Row tier(double winRate, double pickRate, double banRate, double laneShare) {
        return new LolalyticsFullTierList.Row(1, "S", "jungle", laneShare, winRate, pickRate, banRate, 0, 10_000);
    }

    @Test
    void recommendations() {
        List<MatchRow> rows = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            rows.add(row(Role.JUNGLE, 1, i >= 4, i < 4 ? 9 : null));
        }
        rows.add(row(Role.TOP, 2, false, null));
        rows.add(row(Role.TOP, 2, true, null));
        Map<Integer, LolalyticsFullTierList.Row> jungle = new HashMap<>();
        jungle.put(1, tier(0.55, 0.10, 0.10, 0.9));
        jungle.put(3, tier(0.53, 0.05, 0.01, 0.9));
        jungle.put(4, tier(0.47, 0.05, 0.20, 0.9));
        jungle.put(9, tier(0.54, 0.08, 0.30, 0.9));
        for (int key = 20; key < 30; key++) {
            jungle.put(key, tier(0.48 + key / 1000.0, 0.03, 0.02 + key / 200.0, 0.9));
        }
        Map<Integer, LolalyticsFullTierList.Row> top = new HashMap<>();
        top.put(3, tier(0.51, 0.02, 0.01, 0.2));
        top.put(5, tier(0.52, 0.04, 0.02, 0.9));
        Map<Integer, List<String>> tags = Map.of(1, List.of("Assassin"), 3, List.of("Assassin", "Fighter"), 4, List.of("Tank"),
                5, List.of("Fighter"), 9, List.of("Mage"));
        Map<Role, LolalyticsFullTierList> lists = Map.of(
                Role.JUNGLE, new LolalyticsFullTierList("16.23", 1_000_000, 0.5, jungle, Map.of()),
                Role.TOP, new LolalyticsFullTierList("16.23", 1_000_000, 0.5, top, Map.of()));

        same("recommendations", RECOMMENDATIONS, SummonerRecommendations.compute(rows, Map.of(3, 6), tags, lists));
        same("no-meta", NO_META, SummonerRecommendations.compute(rows, Map.of(), tags, Map.of()));
        same("no-games", NO_GAMES, SummonerRecommendations.compute(List.of(), Map.of(), tags, lists));
    }

    @Test
    void ownMatchups() {
        same("own", OWN, OwnMatchups.of(List.of(row(Role.MIDDLE, 7, true, 9), row(Role.MIDDLE, 7, false, 9),
                row(Role.MIDDLE, 8, true, 9), row(Role.MIDDLE, 8, true, null), row(Role.TOP, 2, false, 4))));
    }

    @Test
    void participants() {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameMode", "CLASSIC")
                .put("gameDuration", 1800).put("gameEndTimestamp", 1L);
        ArrayNode teams = info.putArray("teams");
        for (int teamId : List.of(100, 200)) {
            ObjectNode team = teams.addObject().put("teamId", teamId).put("win", teamId == 200);
            team.putArray("bans").addObject().put("championId", teamId);
            team.putObject("objectives").putObject("baron").put("kills", teamId / 100);
        }
        ArrayNode participants = info.putArray("participants");
        for (int i = 0; i < 4; i++) {
            ObjectNode p = participants.addObject().put("puuid", i == 3 ? "BOT" : "p" + i).put("riotIdGameName", "S" + i)
                    .put("riotIdTagline", "EUW").put("teamId", i < 2 ? 200 : 100).put("championId", 10 + i)
                    .put("championName", "C" + i).put("champLevel", 12).put("win", i < 2).put("kills", i).put("deaths", 1)
                    .put("assists", 2).put("totalMinionsKilled", 100).put("goldEarned", 9000 + i)
                    .put("totalDamageDealtToChampions", 500).put("item0", 3031).put("summoner1Id", 4);
            if (i == 0) {
                p.putObject("challenges").put("killParticipation", 1.4);
            }
        }
        same("rift", RIFT, MatchParticipants.view("EUW1_1", MatchParticipants.compact(info), Set.of("p0"), Set.of("p2")));

        ObjectNode arena = Json.MAPPER.createObjectNode().put("queueId", 1700).put("gameMode", "CHERRY")
                .put("gameDuration", 1200).put("gameEndTimestamp", 1L);
        ArrayNode players = arena.putArray("participants");
        int[][] duos = {{1, 0}, {1, 0}, {2, 1}, {2, 1}};
        for (int[] duo : duos) {
            players.addObject().put("puuid", "a" + players.size()).put("teamId", 100)
                    .put("playerSubteamId", duo[0]).put("placement", duo[1]).put("win", duo[1] == 1);
        }
        same("arena", ARENA, MatchParticipants.view("EUW1_2", MatchParticipants.compact(arena), Set.of(), Set.of()));
    }

    private static final String RECOMMENDATIONS = """
            {"status":"ok","mainRole":"JUNGLE","mainRoleLabel":"Jungle","subRole":"TOP","patch":"16.23","items":[{"championKey":3,"rank":1,"tags":[{"code":"main_position_match","label":"Hauptposition passt","tip":"Entspricht deiner Hauptposition: Jungle.","tone":"neutral"},{"code":"archetype_fit","label":"Spielstil passt","tip":"Ähnlich zu Champions, die du viel und erfolgreich spielst (Klassen: Assassinen, Kämpfer).","tone":"neutral"},{"code":"familiar","label":"Schon vertraut","tip":"Meisterschaft 6, in der Auswahl aber nur 0 Spiele: ein bekannter Champion, der gerade gut passt.","tone":"positive"},{"code":"honey_champion","label":"Starker Pick #3","tip":"Platz 3 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"},{"code":"low_ban_rate","label":"Geringer Bann-Druck","tip":"Niedrige Bannrate, der Champion ist also meist wählbar.","tone":"positive"}],"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.53,"pickRate":0.05,"banRate":0.01},{"role":"TOP","label":"Top","tier":"S","winRate":0.51,"pickRate":0.02,"banRate":0.01}],"mastery":6,"games":0},{"championKey":29,"rank":2,"tags":[{"code":"main_position_match","label":"Hauptposition passt","tip":"Entspricht deiner Hauptposition: Jungle.","tone":"neutral"},{"code":"new_for_summoner","label":"Neu für dich","tip":"Du hast diesen Champion bisher nur wenig gespielt (0 Spiele in der Auswahl, Meisterschaft 0), daher lohnt sich ein Versuch.","tone":"neutral"},{"code":"honey_champion","label":"Starker Pick #4","tip":"Platz 4 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.509,"pickRate":0.03,"banRate":0.16499999999999998}],"mastery":0,"games":0},{"championKey":28,"rank":3,"tags":[{"code":"main_position_match","label":"Hauptposition passt","tip":"Entspricht deiner Hauptposition: Jungle.","tone":"neutral"},{"code":"new_for_summoner","label":"Neu für dich","tip":"Du hast diesen Champion bisher nur wenig gespielt (0 Spiele in der Auswahl, Meisterschaft 0), daher lohnt sich ein Versuch.","tone":"neutral"},{"code":"honey_champion","label":"Starker Pick #5","tip":"Platz 5 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.508,"pickRate":0.03,"banRate":0.16}],"mastery":0,"games":0},{"championKey":27,"rank":4,"tags":[{"code":"main_position_match","label":"Hauptposition passt","tip":"Entspricht deiner Hauptposition: Jungle.","tone":"neutral"},{"code":"new_for_summoner","label":"Neu für dich","tip":"Du hast diesen Champion bisher nur wenig gespielt (0 Spiele in der Auswahl, Meisterschaft 0), daher lohnt sich ein Versuch.","tone":"neutral"},{"code":"honey_champion","label":"Starker Pick #6","tip":"Platz 6 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.507,"pickRate":0.03,"banRate":0.155}],"mastery":0,"games":0},{"championKey":26,"rank":5,"tags":[{"code":"main_position_match","label":"Hauptposition passt","tip":"Entspricht deiner Hauptposition: Jungle.","tone":"neutral"},{"code":"new_for_summoner","label":"Neu für dich","tip":"Du hast diesen Champion bisher nur wenig gespielt (0 Spiele in der Auswahl, Meisterschaft 0), daher lohnt sich ein Versuch.","tone":"neutral"},{"code":"honey_champion","label":"Starker Pick #7","tip":"Platz 7 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.506,"pickRate":0.03,"banRate":0.15}],"mastery":0,"games":0},{"championKey":5,"rank":6,"tags":[{"code":"sub_position_match","label":"Nebenposition passt","tip":"Entspricht deiner Nebenposition: Top.","tone":"neutral"},{"code":"new_for_summoner","label":"Neu für dich","tip":"Du hast diesen Champion bisher nur wenig gespielt (0 Spiele in der Auswahl, Meisterschaft 0), daher lohnt sich ein Versuch.","tone":"neutral"},{"code":"honey_champion","label":"Starker Pick #1","tip":"Platz 1 der Stärke auf Top (Lolalytics, gecacht).","tone":"honey"},{"code":"low_ban_rate","label":"Geringer Bann-Druck","tip":"Niedrige Bannrate, der Champion ist also meist wählbar.","tone":"positive"}],"positions":[{"role":"TOP","label":"Top","tier":"S","winRate":0.52,"pickRate":0.04,"banRate":0.02}],"mastery":0,"games":0},{"championKey":25,"rank":7,"tags":[{"code":"main_position_match","label":"Hauptposition passt","tip":"Entspricht deiner Hauptposition: Jungle.","tone":"neutral"},{"code":"new_for_summoner","label":"Neu für dich","tip":"Du hast diesen Champion bisher nur wenig gespielt (0 Spiele in der Auswahl, Meisterschaft 0), daher lohnt sich ein Versuch.","tone":"neutral"},{"code":"honey_champion","label":"Starker Pick #8","tip":"Platz 8 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.505,"pickRate":0.03,"banRate":0.145}],"mastery":0,"games":0},{"championKey":24,"rank":8,"tags":[{"code":"main_position_match","label":"Hauptposition passt","tip":"Entspricht deiner Hauptposition: Jungle.","tone":"neutral"},{"code":"new_for_summoner","label":"Neu für dich","tip":"Du hast diesen Champion bisher nur wenig gespielt (0 Spiele in der Auswahl, Meisterschaft 0), daher lohnt sich ein Versuch.","tone":"neutral"},{"code":"honey_champion","label":"Starker Pick #9","tip":"Platz 9 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.504,"pickRate":0.03,"banRate":0.13999999999999999}],"mastery":0,"games":0},{"championKey":4,"rank":9,"tags":[{"code":"main_position_match","label":"Hauptposition passt","tip":"Entspricht deiner Hauptposition: Jungle.","tone":"neutral"},{"code":"new_for_summoner","label":"Neu für dich","tip":"Du hast diesen Champion bisher nur wenig gespielt (0 Spiele in der Auswahl, Meisterschaft 0), daher lohnt sich ein Versuch.","tone":"neutral"},{"code":"honey_champion","label":"Starker Pick #14","tip":"Platz 14 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.47,"pickRate":0.05,"banRate":0.2}],"mastery":0,"games":0}],"bans":[{"championKey":9,"rank":1,"tags":[{"code":"ban_record","label":"Deine Bilanz 0:4","tip":"Deine Spiele gegen diesen Lane-Gegner auf Jungle: 0 Siege, 4 Niederlagen.","tone":"negative"},{"code":"ban_strong","label":"Starker Gegner #2","tip":"Platz 2 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"},{"code":"ban_popular","label":"Häufig gebannt","tip":"Bannrate 30 %.","tone":"neutral"}],"losing":true,"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.54,"pickRate":0.08,"banRate":0.3}]},{"championKey":23,"rank":2,"tags":[{"code":"ban_strong","label":"Starker Gegner #10","tip":"Platz 10 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"losing":false,"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.503,"pickRate":0.03,"banRate":0.135}]},{"championKey":22,"rank":3,"tags":[{"code":"ban_strong","label":"Starker Gegner #11","tip":"Platz 11 der Stärke auf Jungle (Lolalytics, gecacht).","tone":"honey"}],"losing":false,"positions":[{"role":"JUNGLE","label":"Jungle","tier":"S","winRate":0.502,"pickRate":0.03,"banRate":0.13}]}]}""";
    private static final String NO_META = """
            {"status":"no-meta","mainRole":"JUNGLE","mainRoleLabel":"Jungle","items":[]}""";
    private static final String NO_GAMES = """
            {"status":"no-games","items":[]}""";
    private static final String OWN = """
            {"games":4,"newest":7,"vs":{"4":{"games":1,"wins":0,"champions":[{"key":2,"games":1,"wins":0,"kills":3,"deaths":1,"assists":2}]},"9":{"games":3,"wins":2,"champions":[{"key":7,"games":2,"wins":1,"kills":6,"deaths":2,"assists":4},{"key":8,"games":1,"wins":1,"kills":3,"deaths":1,"assists":2}]}},"any":{"4":{"games":1,"wins":0,"champions":[{"key":2,"games":1,"wins":0,"kills":3,"deaths":1,"assists":2}]},"9":{"games":3,"wins":2,"champions":[{"key":7,"games":2,"wins":1,"kills":6,"deaths":2,"assists":4},{"key":8,"games":1,"wins":1,"kills":3,"deaths":1,"assists":2}]}},"own":{"2":{"games":1,"wins":0},"7":{"games":2,"wins":1},"8":{"games":2,"wins":2}}}""";
    private static final String RIFT = """
            {"id":"EUW1_1","mode":"Ranked Solo/Duo","durationSec":1800,"arena":false,"detailed":true,"remake":false,"teams":[{"side":"blue","placement":null,"win":false,"kills":5,"gold":18005,"bans":[100],"objectives":{"baron":1},"players":[{"slot":2,"bot":false,"name":"S2","tag":"EUW","championKey":12,"championName":"C2","level":12,"position":"","kills":2,"deaths":1,"assists":2,"kp":null,"cs":100,"gold":9002,"damage":500,"taken":0,"vision":0,"wardsPlaced":0,"wardsKilled":0,"controlWards":0,"items":[3031],"spells":[4],"runes":[],"self":false,"own":true,"adv":{"damagePhysical":null,"damageMagic":null,"damageTrue":null,"damageShare":0.5,"damageObjectives":null,"damageTurrets":null,"turretTakedowns":null,"mitigated":null,"healTeam":null,"shieldTeam":null,"ccTime":null,"deadTime":null,"csAt10":null,"maxCsAdvantage":null,"plates":null,"soloKills":null,"visionPerMinute":null,"largestMultiKill":null,"firstBlood":null,"casts":null,"pings":null,"runePage":null},"afk":false,"gold15":null},{"slot":3,"bot":true,"name":"S3","tag":"EUW","championKey":13,"championName":"C3","level":12,"position":"","kills":3,"deaths":1,"assists":2,"kp":null,"cs":100,"gold":9003,"damage":500,"taken":0,"vision":0,"wardsPlaced":0,"wardsKilled":0,"controlWards":0,"items":[3031],"spells":[4],"runes":[],"self":false,"own":false,"adv":{"damagePhysical":null,"damageMagic":null,"damageTrue":null,"damageShare":0.5,"damageObjectives":null,"damageTurrets":null,"turretTakedowns":null,"mitigated":null,"healTeam":null,"shieldTeam":null,"ccTime":null,"deadTime":null,"csAt10":null,"maxCsAdvantage":null,"plates":null,"soloKills":null,"visionPerMinute":null,"largestMultiKill":null,"firstBlood":null,"casts":null,"pings":null,"runePage":null},"afk":false,"gold15":null}]},{"side":"red","placement":null,"win":true,"kills":1,"gold":18001,"bans":[200],"objectives":{"baron":2},"players":[{"slot":0,"bot":false,"name":"S0","tag":"EUW","championKey":10,"championName":"C0","level":12,"position":"","kills":0,"deaths":1,"assists":2,"kp":1.0,"cs":100,"gold":9000,"damage":500,"taken":0,"vision":0,"wardsPlaced":0,"wardsKilled":0,"controlWards":0,"items":[3031],"spells":[4],"runes":[],"self":true,"own":false,"adv":{"damagePhysical":null,"damageMagic":null,"damageTrue":null,"damageShare":0.5,"damageObjectives":null,"damageTurrets":null,"turretTakedowns":null,"mitigated":null,"healTeam":null,"shieldTeam":null,"ccTime":null,"deadTime":null,"csAt10":null,"maxCsAdvantage":null,"plates":null,"soloKills":null,"visionPerMinute":null,"largestMultiKill":null,"firstBlood":null,"casts":null,"pings":null,"runePage":null},"afk":false,"gold15":null},{"slot":1,"bot":false,"name":"S1","tag":"EUW","championKey":11,"championName":"C1","level":12,"position":"","kills":1,"deaths":1,"assists":2,"kp":null,"cs":100,"gold":9001,"damage":500,"taken":0,"vision":0,"wardsPlaced":0,"wardsKilled":0,"controlWards":0,"items":[3031],"spells":[4],"runes":[],"self":false,"own":false,"adv":{"damagePhysical":null,"damageMagic":null,"damageTrue":null,"damageShare":0.5,"damageObjectives":null,"damageTurrets":null,"turretTakedowns":null,"mitigated":null,"healTeam":null,"shieldTeam":null,"ccTime":null,"deadTime":null,"csAt10":null,"maxCsAdvantage":null,"plates":null,"soloKills":null,"visionPerMinute":null,"largestMultiKill":null,"firstBlood":null,"casts":null,"pings":null,"runePage":null},"afk":false,"gold15":null}]}],"ratings":{}}""";
    private static final String ARENA = """
            {"id":"EUW1_2","mode":"Arena","durationSec":1200,"arena":true,"detailed":true,"remake":false,"teams":[{"side":"","placement":1,"win":true,"kills":0,"gold":0,"bans":[],"objectives":{},"players":[{"slot":2,"bot":false,"name":"","tag":"","championKey":0,"championName":"","level":0,"position":"","kills":0,"deaths":0,"assists":0,"kp":null,"cs":0,"gold":0,"damage":0,"taken":0,"vision":0,"wardsPlaced":0,"wardsKilled":0,"controlWards":0,"items":[],"spells":[],"runes":[],"self":false,"own":false,"adv":{"damagePhysical":null,"damageMagic":null,"damageTrue":null,"damageShare":null,"damageObjectives":null,"damageTurrets":null,"turretTakedowns":null,"mitigated":null,"healTeam":null,"shieldTeam":null,"ccTime":null,"deadTime":null,"csAt10":null,"maxCsAdvantage":null,"plates":null,"soloKills":null,"visionPerMinute":null,"largestMultiKill":null,"firstBlood":null,"casts":null,"pings":null,"runePage":null},"afk":false,"gold15":null},{"slot":3,"bot":false,"name":"","tag":"","championKey":0,"championName":"","level":0,"position":"","kills":0,"deaths":0,"assists":0,"kp":null,"cs":0,"gold":0,"damage":0,"taken":0,"vision":0,"wardsPlaced":0,"wardsKilled":0,"controlWards":0,"items":[],"spells":[],"runes":[],"self":false,"own":false,"adv":{"damagePhysical":null,"damageMagic":null,"damageTrue":null,"damageShare":null,"damageObjectives":null,"damageTurrets":null,"turretTakedowns":null,"mitigated":null,"healTeam":null,"shieldTeam":null,"ccTime":null,"deadTime":null,"csAt10":null,"maxCsAdvantage":null,"plates":null,"soloKills":null,"visionPerMinute":null,"largestMultiKill":null,"firstBlood":null,"casts":null,"pings":null,"runePage":null},"afk":false,"gold15":null}]},{"side":"","placement":0,"win":false,"kills":0,"gold":0,"bans":[],"objectives":{},"players":[{"slot":0,"bot":false,"name":"","tag":"","championKey":0,"championName":"","level":0,"position":"","kills":0,"deaths":0,"assists":0,"kp":null,"cs":0,"gold":0,"damage":0,"taken":0,"vision":0,"wardsPlaced":0,"wardsKilled":0,"controlWards":0,"items":[],"spells":[],"runes":[],"self":false,"own":false,"adv":{"damagePhysical":null,"damageMagic":null,"damageTrue":null,"damageShare":null,"damageObjectives":null,"damageTurrets":null,"turretTakedowns":null,"mitigated":null,"healTeam":null,"shieldTeam":null,"ccTime":null,"deadTime":null,"csAt10":null,"maxCsAdvantage":null,"plates":null,"soloKills":null,"visionPerMinute":null,"largestMultiKill":null,"firstBlood":null,"casts":null,"pings":null,"runePage":null},"afk":false,"gold15":null},{"slot":1,"bot":false,"name":"","tag":"","championKey":0,"championName":"","level":0,"position":"","kills":0,"deaths":0,"assists":0,"kp":null,"cs":0,"gold":0,"damage":0,"taken":0,"vision":0,"wardsPlaced":0,"wardsKilled":0,"controlWards":0,"items":[],"spells":[],"runes":[],"self":false,"own":false,"adv":{"damagePhysical":null,"damageMagic":null,"damageTrue":null,"damageShare":null,"damageObjectives":null,"damageTurrets":null,"turretTakedowns":null,"mitigated":null,"healTeam":null,"shieldTeam":null,"ccTime":null,"deadTime":null,"csAt10":null,"maxCsAdvantage":null,"plates":null,"soloKills":null,"visionPerMinute":null,"largestMultiKill":null,"firstBlood":null,"casts":null,"pings":null,"runePage":null},"afk":false,"gold15":null}]}],"ratings":{}}""";
}
