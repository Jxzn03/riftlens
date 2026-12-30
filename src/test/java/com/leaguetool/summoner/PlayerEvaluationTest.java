package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.model.Role;
import com.leaguetool.summoner.EvaluationFindings.Death;
import com.leaguetool.summoner.EvaluationFindings.Detail;
import com.leaguetool.summoner.PlayerEvaluation.Game;
import com.leaguetool.summoner.PlayerEvaluation.Metric;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerEvaluationTest {

    private static final String[] ROLES = {"TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY"};

    private static Detail detail(long at, int champion, List<Death> deaths, List<Death> opponentDeaths) {
        return new Detail("EUW1_" + at, at, champion, 9002, deaths, opponentDeaths, List.of(0, 30, 58, 95, 130), List.of(0, 30, 65, 97, 130));
    }

    @Nested
    @DisplayName("Belege")
    class Findings {

        private final Death lateAlone = new Death(1900, "enemy", true, true, "MIDDLE");
        private final Death early = new Death(300, "own", false, false, "JUNGLE");

        private List<Game> games(int count) {
            List<Game> out = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                out.add(new Game(Role.JUNGLE, false, true,
                        Map.of(Metric.DEATHS, i % 2 == 0 ? 9.0 : 4.0, Metric.CS10, 58.0 - i % 2), Map.of(Metric.DEATHS, 3.0, Metric.CS10, 65.0),
                        detail(i, i % 2 == 0 ? 5 : 6, List.of(lateAlone, lateAlone, early), List.of(early, early, lateAlone))));
            }
            return out;
        }

        private PlayerEvaluation.Focus focus(String topic) {
            return PlayerEvaluation.evaluate(games(20)).get(0).focus().stream().filter(f -> f.topic().equals(topic)).findFirst().orElseThrow();
        }

        @Test
        void deathsNamePhaseCircumstancesAndChampion() {
            List<EvaluationFindings.Finding> findings = focus("SURVIVAL").findings();
            EvaluationFindings.Finding phase = findings.get(0);
            assertEquals("PHASE", phase.code());
            assertEquals("3", phase.key(), "ab Minute 30");
            assertEquals(2, phase.own());
            assertEquals(1, phase.opponent());
            assertEquals(0.667, findings.get(1).own(), findings.toString());
            assertEquals(0.333, findings.get(1).opponent());
            assertEquals("CHAMPION", findings.get(findings.size() - 1).code());
            assertEquals("5", findings.get(findings.size() - 1).key());
        }

        /** Champion 5 zuletzt vor über 90 Tagen: kein Rat mehr dazu. */
        @Test
        void championsNoLongerPlayedAreNotNamed() {
            List<Game> games = new ArrayList<>(games(20));
            games.add(new Game(Role.JUNGLE, true, false, Map.of(Metric.DEATHS, 4.0), Map.of(Metric.DEATHS, 3.0),
                    detail(100L * 24 * 60 * 60 * 1000, 6, List.of(), List.of())));
            assertTrue(PlayerEvaluation.evaluate(games).get(0).focus().stream().flatMap(f -> f.findings().stream())
                    .noneMatch(f -> f.code().equals("CHAMPION") && f.key().equals("5")));
        }

        @Test
        void csNameTheWindowWithTheLargestGap() {
            EvaluationFindings.Finding segment = focus("LANE").findings().get(0);
            assertEquals("5–10", segment.key());
            assertEquals("clear", segment.certainty());
            assertEquals(28, segment.own());
            assertEquals(35, segment.opponent());
        }

        /** Fünf Timelines mit je genau einem Tod mehr und etwas weniger CS: ohne jede Streuung, aber noch kein Beleg. */
        @Test
        void fewIdenticalTimelinesAreNotClear() {
            List<Game> games = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                games.add(new Game(Role.MIDDLE, true, i < 5, Map.of(Metric.DEATHS, 6.0, Metric.CS10, 60.0), Map.of(Metric.DEATHS, 3.0, Metric.CS10, 70.0),
                        new Detail("EUW1_" + i, i, 1, 9002, List.of(early, early), List.of(early), List.of(0, 30, 60, 95, 130), List.of(0, 30, 65, 100, 135))));
            }
            List<PlayerEvaluation.Focus> focus = PlayerEvaluation.evaluate(games).get(0).focus();
            assertEquals(2, focus.size());
            focus.forEach(f -> assertFalse(f.findings().get(0).certainty().equals("clear"), f.findings().toString()));
        }

        /** Gleich viele Tode in jedem Zeitraum: Die Zahl bleibt, einen Rat gibt es dafür nicht. */
        @Test
        void noiseIsNotClear() {
            List<Game> games = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                List<Death> one = List.of(early);
                games.add(new Game(Role.JUNGLE, true, true, Map.of(Metric.DEATHS, 1.0), Map.of(Metric.DEATHS, 1.0),
                        detail(i, 5 + i % 2, i % 2 == 0 ? one : List.of(early, early), i % 2 == 0 ? List.of(early, early) : one)));
            }
            List<EvaluationFindings.Finding> findings = PlayerEvaluation.evaluate(games).get(0).focus().get(0).findings();
            assertEquals(1, findings.size(), findings.toString());
            assertEquals("none", findings.get(0).certainty());
        }

        @Test
        void reviewsAreTheWorstRecentGames() {
            List<EvaluationFindings.Review> reviews = focus("SURVIVAL").reviews();
            assertEquals(3, reviews.size());
            assertTrue(reviews.stream().allMatch(r -> r.own() == 9 && r.deaths().size() == 3));
        }
    }

    @Nested
    @DisplayName("Auswertung")
    class Evaluating {

        /** Spiele mit Abstand {@code gap} zum Gegner, abwechselnd um {@code noise} darüber und darunter. */
        private List<Game> games(Role role, int count, Metric metric, double gap, double noise) {
            List<Game> out = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                out.add(new Game(role, i % 2 == 0, false, Map.of(metric, 10 + gap + (i % 2 == 0 ? noise : -noise)), Map.of(metric, 10.0), detail(i, 1, List.of(), List.of())));
            }
            return out;
        }

        private PlayerEvaluation.RoleResult only(List<Game> games) {
            List<PlayerEvaluation.RoleResult> roles = PlayerEvaluation.evaluate(games);
            assertEquals(1, roles.size());
            return roles.get(0);
        }

        @Test
        void moreDeathsThanTheOpponentAreAWeakness() {
            PlayerEvaluation.RoleResult result = only(games(Role.MIDDLE, 20, Metric.DEATHS, 2, 1));

            PlayerEvaluation.Value deaths = result.values().get(0);
            assertEquals("weak", deaths.verdict());
            assertEquals(12, deaths.own());
            assertEquals(10, deaths.opponent());
            assertEquals(13, deaths.wins());
            assertEquals(11, deaths.losses());
            // 2 / 4,23 Streuungen × 20 / (20 + 12) × 10,8 Punkte
            assertEquals(-2 / 4.23 * 20 / 32 * 10.8, deaths.impact(), 0.001);
            assertEquals("SURVIVAL", result.focus().get(0).topic());
        }

        @Test
        void fewerDeathsAreAStrength() {
            PlayerEvaluation.Value deaths = only(games(Role.MIDDLE, 20, Metric.DEATHS, -2, 1)).values().get(0);
            assertEquals("strong", deaths.verdict());
            assertTrue(deaths.impact() > 0);
        }

        @Test
        void aGapWithinTheUsualNoiseIsNoWeakness() {
            assertEquals("even", only(games(Role.MIDDLE, 20, Metric.DEATHS, 0.5, 4)).values().get(0).verdict());
        }

        @Test
        void identicalGamesDoNotPretendCertainty() {
            assertEquals("tendency", only(games(Role.MIDDLE, 10, Metric.DEATHS, 1.5, 0)).values().get(0).verdict());
        }

        /** Erfahrung bei Minute 15 liegt nur aus wenigen Timelines vor und schwankt stark; die belegte CS-Schwäche geht vor. */
        @Test
        void aProvenWeaknessComesBeforeAnUncertainOne() {
            List<Game> games = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                Map<Metric, Double> own = i < 10 ? Map.of(Metric.CS10, 60.0 + i % 2, Metric.XP15, 7000.0 + (i % 2 == 0 ? 3000 : -4500)) : Map.of(Metric.CS10, 60.0 + i % 2);
                games.add(new Game(Role.MIDDLE, true, i < 10, own, Map.of(Metric.CS10, 70.0, Metric.XP15, 7000.0), detail(i, 1, List.of(), List.of())));
            }
            PlayerEvaluation.RoleResult result = only(games);
            assertTrue(result.values().stream().anyMatch(v -> v.metric().equals("XP15") && v.verdict().equals("even") && v.impact() < -3));
            assertEquals("CS10", result.focus().get(0).metric());
        }

        @Test
        void tooFewGamesGiveNoVerdict() {
            PlayerEvaluation.RoleResult result = only(games(Role.MIDDLE, PlayerEvaluation.MIN_GAMES - 1, Metric.DEATHS, 5, 1));
            assertTrue(result.focus().isEmpty());
            assertNull(result.values().get(0).verdict());
            assertNull(result.values().get(0).impact());
        }

        @Test
        void eachTopicNamesItsMostExpensiveMetricAndTheWorstTopicComesFirst() {
            List<Game> games = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                int noise = i % 2 == 0 ? 1 : -1;
                games.add(new Game(Role.JUNGLE, noise > 0, false,
                        Map.of(Metric.DEATHS, 8.0 + noise, Metric.DEATHS10, 1.0 + noise, Metric.CS_LATE, 6.5 + noise, Metric.KILLS, 1.0 + noise),
                        Map.of(Metric.DEATHS, 5.0, Metric.DEATHS10, 1.0, Metric.CS_LATE, 7.0, Metric.KILLS, 9.0), detail(i, 1, List.of(), List.of())));
            }
            List<PlayerEvaluation.Focus> focus = only(games).focus();
            assertEquals(List.of("SURVIVAL", "FARM"), focus.stream().map(PlayerEvaluation.Focus::topic).toList(), "Kills lösen nichts aus");
            assertEquals("DEATHS", focus.get(0).metric());
        }

        @Test
        void allStoredGamesCountAndChampionsAreListedPerRole() {
            List<Game> games = games(Role.JUNGLE, 300, Metric.DEATHS, 3, 1);
            assertEquals(300, only(games).games());
            PlayerEvaluation.ChampionGames champion = PlayerEvaluation.champions(games).get(0);
            assertEquals(1, champion.key());
            assertEquals("JUNGLE", champion.role());
            assertEquals(300, champion.games());
        }

        /** 60 Spiele mit vier Toden mehr als der Gegner, danach 30 mit dem genannten Abstand. */
        private PlayerEvaluation.Focus afterwards(double gap, double noise) {
            List<Game> games = new ArrayList<>(games(Role.JUNGLE, 60, Metric.DEATHS, 4, 1));
            for (Game g : games(Role.JUNGLE, 30, Metric.DEATHS, gap, noise)) {
                games.add(new Game(g.role(), g.win(), false, g.own(), g.opponent(), detail(1000 + g.detail().at(), 1, List.of(), List.of())));
            }
            return only(games).focus().get(0);
        }

        @Test
        void aWeaknessIsOpenMaybeGoneOrGoneByTheLatestGames() {
            assertEquals("open", only(games(Role.JUNGLE, 60, Metric.DEATHS, 4, 1)).focus().get(0).state());
            assertEquals("open", afterwards(3, 1).state());
            assertEquals("maybe", afterwards(0, 1).state(), "gleichauf ist noch kein Beleg");
            PlayerEvaluation.Focus gone = afterwards(-1, 1);
            assertEquals("gone", gone.state());
            assertEquals("weak", gone.verdict());
            assertEquals(9, gone.latest());
        }

        /** Frühe Tode sind aufgeholt, insgesamt stirbt der Spieler weiter zu oft: Das Offene darf nicht verdeckt werden. */
        @Test
        void aSolvedWeaknessDoesNotHideAnOpenOneInTheSameTopic() {
            List<Game> games = new ArrayList<>();
            for (int i = 0; i < 90; i++) {
                int noise = i % 2 == 0 ? 1 : -1;
                games.add(new Game(Role.TOP, true, false, Map.of(Metric.DEATHS, 7.0 + noise, Metric.DEATHS10, i < 60 ? 5.0 + noise : 1.0),
                        Map.of(Metric.DEATHS, 5.0, Metric.DEATHS10, 2.0), detail(i, 1, List.of(), List.of())));
            }
            PlayerEvaluation.RoleResult result = only(games);
            assertTrue(result.values().stream().filter(v -> v.metric().equals("DEATHS10")).allMatch(v -> v.verdict().equals("weak") && v.impact() < result.focus().get(0).impact()));
            assertEquals("DEATHS", result.focus().get(0).metric());
            assertEquals("open", result.focus().get(0).state());
        }

        /** Als Support mit Soraka (16) gegen Pantheon (80) ist weniger Schaden üblich: Der Champion zählt nicht als Schwäche. */
        @Test
        void theChampionIsNotBlamedOnThePlayer() {
            double shift = ChampionEffects.shift(Role.UTILITY, Metric.DAMAGE_MINUTE, 16, 80);
            assertTrue(shift < -0.5, "gemessener Unterschied: " + shift);
            assertEquals(-shift, ChampionEffects.shift(Role.UTILITY, Metric.DAMAGE_MINUTE, 80, 16), 1e-9);
            assertEquals(0, ChampionEffects.shift(Role.UTILITY, Metric.DAMAGE_MINUTE, 16, 9002), "unbekannter Champion");
            double usual = 600 + shift * 285;
            List<Game> games = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                games.add(new Game(Role.UTILITY, true, false, Map.of(Metric.DAMAGE_MINUTE, usual + (i % 2 == 0 ? 50 : -50)), Map.of(Metric.DAMAGE_MINUTE, 600.0),
                        new Detail("EUW1_" + i, i, 16, 80, List.of(), List.of(), List.of(), List.of())));
            }
            PlayerEvaluation.Value value = only(games).values().get(0);
            assertEquals("even", value.verdict());
            assertEquals(usual, value.expected(), 0.01);
            assertEquals(600, value.opponent());
        }

        @Test
        void farmIsNoAdviceForSupports() {
            assertTrue(only(games(Role.UTILITY, 20, Metric.CS_LATE, -1, 0.2)).focus().isEmpty());
        }

        @Test
        void rolesAreSeparateAndTheMostPlayedComesFirst() {
            List<Game> games = games(Role.TOP, 10, Metric.DEATHS, 1, 1);
            games.addAll(games(Role.BOTTOM, 12, Metric.DEATHS, 1, 1));
            assertEquals(List.of("BOTTOM", "TOP"), PlayerEvaluation.evaluate(games).stream().map(PlayerEvaluation.RoleResult::role).toList());
        }
    }

    @Nested
    @DisplayName("Spiel lesen")
    class Reading {

        @TempDir
        Path home;

        private ObjectNode info(int queue, String mode) {
            ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", queue).put("gameMode", mode).put("gameDuration", 1800)
                    .put("gameEndTimestamp", 1_700_000_000_000L);
            ArrayNode players = info.putArray("participants");
            for (int i = 0; i < 10; i++) {
                players.addObject().put("puuid", "p" + i).put("teamId", i < 5 ? 100 : 200).put("championId", i + 1).put("win", i < 5)
                        .put("teamPosition", ROLES[i % 5]).put("kills", 2).put("deaths", i).put("assists", 4)
                        .put("totalMinionsKilled", 100 + 10 * i).put("goldEarned", 12000).put("visionScore", 30)
                        .putObject("challenges").put("laneMinionsFirst10Minutes", 40 + i);
            }
            return info;
        }

        private Optional<Game> read(ObjectNode info) {
            return PlayerEvaluation.game(new FileCache(home), "EUW1_1", MatchParticipants.compact(info), "p2");
        }

        @Test
        void comparesWithThePlayerOnTheSamePosition() {
            Game game = read(info(420, "CLASSIC")).orElseThrow();
            assertEquals(Role.MIDDLE, game.role());
            assertTrue(game.win());
            assertFalse(game.timeline());
            assertEquals(2, game.own().get(Metric.DEATHS));
            assertEquals(7, game.opponent().get(Metric.DEATHS));
            assertEquals(42, game.own().get(Metric.CS10));
            assertEquals((120 - 42) / 20.0, game.own().get(Metric.CS_LATE), 1e-9);
            assertEquals(1, game.own().get(Metric.VISION_MINUTE));
            assertEquals(0.6, game.own().get(Metric.PARTICIPATION), 1e-9);
            assertFalse(game.own().containsKey(Metric.DEATHS10), "ohne Timeline unbekannt, nicht 0");
            assertFalse(game.own().containsKey(Metric.SOLO_KILLS), "von Riot nicht geliefert");
        }

        @Test
        void gamesThatDoNotCountNameTheReason() throws Exception {
            FileCache cache = new FileCache(home);
            JsonNode counted = MatchParticipants.compact(info(420, "CLASSIC"));
            assertNull(PlayerEvaluation.read(cache, "EUW1_1", counted, "p2").orElseThrow().skipped());
            assertTrue(PlayerEvaluation.read(cache, "EUW1_1", counted, "fremd").isEmpty());
            assertEquals(PlayerEvaluation.Skipped.NO_LANES, PlayerEvaluation.read(cache, "EUW1_1", MatchParticipants.compact(info(450, "ARAM")), "p2").orElseThrow().skipped());
            assertEquals(PlayerEvaluation.Skipped.SWIFTPLAY, PlayerEvaluation.read(cache, "EUW1_1", MatchParticipants.compact(info(480, "SWIFTPLAY")), "p2").orElseThrow().skipped());
            ((com.fasterxml.jackson.databind.node.ObjectNode) counted).put("v", 1);
            assertEquals(PlayerEvaluation.Skipped.INCOMPLETE, PlayerEvaluation.read(cache, "EUW1_1", counted, "p2").orElseThrow().skipped());
        }

        /** Riots Feld endet beim ADC etwa eine Minute früher als in den anderen Rollen. */
        @Test
        void csAfterTheLaneStartAtMinuteNineForAdcs() {
            Game game = PlayerEvaluation.game(new FileCache(home), "EUW1_1", MatchParticipants.compact(info(420, "CLASSIC")), "p3").orElseThrow();
            assertEquals((130 - 43) / 21.0, game.own().get(Metric.CS_LATE), 1e-9);
        }

        @Test
        void otherModesAndAfkGamesDoNotCount() {
            assertTrue(read(info(450, "ARAM")).isEmpty());
            assertTrue(read(info(480, "SWIFTPLAY")).isEmpty());
            ObjectNode afk = info(420, "CLASSIC");
            for (int i = 5; i < 10; i++) {
                ((ObjectNode) afk.path("participants").get(i).path("challenges")).put("hadAfkTeammate", i == 7 ? 0 : 1);
            }
            assertTrue(read(afk).isEmpty(), "Gegner AFK");
        }

        @Test
        void timelineAddsLaneValuesAndLonelyDeaths() throws Exception {
            StringBuilder frames = new StringBuilder();
            for (int minute = 0; minute <= 16; minute++) {
                StringBuilder players = new StringBuilder();
                for (int p = 1; p <= 10; p++) {
                    players.append(p == 1 ? "" : ",").append("\"").append(p).append("\":{\"totalGold\":").append(minute * 100 + p)
                            .append(",\"xp\":").append(minute * 200 + p).append("}");
                }
                String events = minute != 6 ? "" : """
                        {"type":"CHAMPION_KILL","timestamp":300000,"killerId":8,"victimId":3,"bounty":300,"shutdownBounty":100,"position":{"x":10000,"y":10000}},
                        {"type":"CHAMPION_KILL","timestamp":340000,"killerId":8,"victimId":3,"bounty":300,"shutdownBounty":0},
                        {"type":"CHAMPION_KILL","timestamp":350000,"killerId":2,"victimId":8,"bounty":300,"shutdownBounty":0}""";
                frames.append(minute == 0 ? "" : ",").append("{\"timestamp\":").append(minute * 60_000 + 500).append(",\"participantFrames\":{")
                        .append(players).append("},\"events\":[").append(events).append("]}");
            }
            JsonNode raw = Json.MAPPER.readTree("{\"info\":{\"frames\":[" + frames + "]}}");
            FileCache cache = new FileCache(home);
            MatchTimeline.tryStore(cache, MatchTimeline.compact("EUW1_1", raw).orElseThrow());

            Game game = PlayerEvaluation.game(cache, "EUW1_1", MatchParticipants.compact(info(420, "CLASSIC")), "p2").orElseThrow();

            assertTrue(game.timeline());
            Death first = game.detail().deaths().get(0);
            assertEquals("enemy", first.zone());
            assertEquals("MIDDLE", first.killer());
            assertTrue(first.alone());
            assertFalse(game.detail().deaths().get(1).alone());
            assertEquals(1003, game.own().get(Metric.GOLD10));
            assertEquals(3008, game.opponent().get(Metric.XP15));
            assertEquals(2, game.own().get(Metric.DEATHS10));
            assertEquals(1, game.own().get(Metric.ISOLATED), "beim zweiten Tod war der Jungler dabei");
            assertEquals(1, game.own().get(Metric.SHUTDOWN));
            assertEquals(2, game.opponent().get(Metric.KILLS10));
            assertEquals(1, game.opponent().get(Metric.ISOLATED));
        }
    }
}
