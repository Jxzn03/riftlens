package com.leaguetool.draft;

import com.leaguetool.draft.DraftAnalyzer.Config;
import com.leaguetool.draft.DraftAnalyzer.Result;
import com.leaguetool.draft.DraftAnalyzer.Suggestion;
import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftDataset.Stat;
import com.leaguetool.model.Role;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DraftAnalyzerTest {

    private static final double AVERAGE = 0.52;
    private static final Config CONFIG = new Config(false, 1000, 0, 0);
    private static final int A = 1;
    private static final int B = 2;
    private static final int E = 9;
    private static final Pick A_MID = new Pick(A, Role.MIDDLE);
    private static final Pick B_MID = new Pick(B, Role.MIDDLE);
    private static final Pick B_TOP = new Pick(B, Role.TOP);
    private static final Pick E_MID = new Pick(E, Role.MIDDLE);

    private final Map<Pick, Stat> base = new HashMap<>();
    private final Map<Pick, Map<Pick, Stat>> matchups = new HashMap<>();
    private final Map<Pick, Map<Pick, Stat>> synergies = new HashMap<>();

    private static Stat stat(double winRate, double games) {
        return new Stat(winRate * games, games);
    }

    private DraftDataset dataset() {
        return new DraftDataset(AVERAGE, AVERAGE, base, base, matchups, synergies);
    }

    private DraftAnalyzer analyzer() {
        return new DraftAnalyzer(dataset(), CONFIG);
    }

    @Nested
    @DisplayName("Champion-Wert aus Winrate, Zeitraum und Stichprobe")
    class ChampionRating {

        @Test
        void ratingAndWinRateAreInverse() {
            assertEquals(0, DraftAnalyzer.rating(0.5), 1e-9);
            assertEquals(0.57, DraftAnalyzer.winRate(DraftAnalyzer.rating(0.57)), 1e-9);
        }

        @Test
        void emptyDraftIsEven() {
            assertEquals(0.5, analyzer().analyze(Map.of(), Map.of()).winRate(), 1e-9);
        }

        @Test
        void championWithAverageWinRateIsWorthNothing() {
            base.put(A_MID, stat(AVERAGE, 50_000));
            assertEquals(0.5, analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of()).winRate(), 1e-9);
        }

        @Test
        void onlyTheSelectedPeriodMovesTheChampionRating() {
            base.put(A_MID, stat(0.55, 1_000_000));
            Map<Pick, Stat> patch = Map.of(A_MID, stat(0.50, 1_000_000));
            DraftDataset data = new DraftDataset(AVERAGE, AVERAGE, patch, base, Map.of(), Map.of());
            Result result = new DraftAnalyzer(data, CONFIG).analyze(Map.of(Role.MIDDLE, A), Map.of());
            assertTrue(result.winRate() < 0.5, "Der Patch-Wert liegt unter dem Durchschnitt");
        }

        @Test
        void smallChampionSamplesAreShrunkEvenWhenBothPeriodsAreTheSame() {
            base.put(A_MID, stat(0.75, 30));
            double winRate = analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of()).winRate();
            assertTrue(winRate < 0.51, "30 Spiele dürfen kaum zählen: " + winRate);
        }

        @Test
        void patchPriorIsCenteredOnThePatchAverage() {
            base.put(A_MID, stat(0.51, 1_000_000));
            DraftDataset empty = new DraftDataset(0.53, 0.51, Map.of(), base, Map.of(), Map.of());
            assertEquals(0.5, new DraftAnalyzer(empty, CONFIG).analyze(Map.of(Role.MIDDLE, A), Map.of()).winRate(), 1e-6);
            DraftDataset withPatch = new DraftDataset(0.53, 0.51, Map.of(A_MID, stat(0.53, 3_000)), base, Map.of(), Map.of());
            assertEquals(0.5, new DraftAnalyzer(withPatch, CONFIG).analyze(Map.of(Role.MIDDLE, A), Map.of()).winRate(), 1e-6);
        }

        @Test
        void smallPatchSamplesStayCloseToThirtyDays() {
            base.put(A_MID, stat(AVERAGE, 1_000_000));
            Map<Pick, Stat> patch = Map.of(A_MID, stat(0.60, 3_000));
            DraftDataset data = new DraftDataset(AVERAGE, AVERAGE, patch, base, Map.of(), Map.of());
            double winRate = new DraftAnalyzer(data, CONFIG).analyze(Map.of(Role.MIDDLE, A), Map.of()).winRate();
            assertTrue(winRate > 0.5 && winRate < 0.51, "3.000 Patch-Spiele verschieben den Champion kaum: " + winRate);
        }

        @Test
        void largeChampionSamplesKeepTheirWinRate() {
            base.put(A_MID, stat(0.56, 1_000_000));
            double expected = DraftAnalyzer.winRate(DraftAnalyzer.rating(0.56) - DraftAnalyzer.rating(AVERAGE));
            assertEquals(expected, analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of()).winRate(), 1e-3);
        }

        @Test
        void patchDriftIsEstimatedFromTheData() {
            Map<Pick, Stat> patch = new HashMap<>();
            for (int champion = 10; champion < 110; champion++) {
                Pick pick = new Pick(champion, Role.MIDDLE);
                double shift = champion % 2 == 0 ? 0.03 : -0.03;
                patch.put(pick, stat(AVERAGE + shift, 200_000));
                base.put(pick, new Stat((AVERAGE + shift) * 200_000 + AVERAGE * 800_000, 1_000_000));
            }
            DraftPriors priors = DraftPriors.estimate(new DraftDataset(AVERAGE, AVERAGE, patch, base, Map.of(), Map.of()));
            assertTrue(priors.patchDrift() > 5, "Starke Patch-Verschiebung: " + priors.patchDrift());
            assertTrue(priors.patchPriorGames() < DraftPriors.defaults(AVERAGE).patchPriorGames());
            assertEquals(DraftPriors.DEFAULT_PATCH_DRIFT, DraftPriors.estimate(dataset()).patchDrift(), 1e-9,
                    "Ohne eigenen Patch-Zeitraum gilt der Standard");
        }

        @Test
        void ignoringChampionWinRatesKeepsOnlyPairs() {
            base.put(A_MID, stat(0.60, 50_000));
            Result result = new DraftAnalyzer(dataset(), new Config(true, 0, 0, 0)).analyze(Map.of(Role.MIDDLE, A), Map.of());
            assertTrue(result.champions().isEmpty());
            assertEquals(0.5, result.winRate(), 1e-9);
        }
    }

    @Nested
    @DisplayName("Matchups und Synergien")
    class Pairs {

        @Test
        void expectedMatchupHasNoEffect() {
            base.put(A_MID, stat(0.54, 50_000));
            base.put(E_MID, stat(0.52, 50_000));
            double expected = DraftAnalyzer.winRate(DraftAnalyzer.rating(0.54) - DraftAnalyzer.rating(0.52) + DraftAnalyzer.rating(AVERAGE));
            matchups.put(A_MID, Map.of(E_MID, stat(expected, 5_000)));
            Result result = analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of(Role.MIDDLE, E));
            assertEquals(0, result.matchupRating(), 1e-6);
        }

        @Test
        void matchupFromTheOpponentsDataCountsWithOppositeSign() {
            base.put(A_MID, stat(AVERAGE, 50_000));
            base.put(E_MID, stat(AVERAGE, 50_000));
            matchups.put(E_MID, Map.of(A_MID, stat(0.60, 10_000)));
            Result seen = analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of(Role.MIDDLE, E));
            assertTrue(seen.matchupRating() < -20, "Der Gegner gewinnt diese Paarung deutlich: " + seen.matchupRating());

            matchups.clear();
            matchups.put(A_MID, Map.of(E_MID, stat(0.60, 10_000)));
            Result own = analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of(Role.MIDDLE, E));
            assertEquals(-seen.matchupRating(), own.matchupRating(), 1e-9);
        }

        @Test
        void bothMatchupSourcesAreAveraged() {
            base.put(A_MID, stat(AVERAGE, 50_000));
            base.put(E_MID, stat(AVERAGE, 50_000));
            matchups.put(A_MID, Map.of(E_MID, stat(0.60, 10_000)));
            double single = analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of(Role.MIDDLE, E)).matchupRating();
            matchups.put(E_MID, Map.of(A_MID, stat(AVERAGE, 10_000)));
            double both = analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of(Role.MIDDLE, E)).matchupRating();
            assertEquals(single / 2, both, 1e-9, "Die zweite Quelle sieht keinen Vorsprung und halbiert das Mittel");
        }

        @Test
        void smallSamplesAreShrunk() {
            base.put(A_MID, stat(AVERAGE, 50_000));
            base.put(E_MID, stat(AVERAGE, 50_000));
            matchups.put(A_MID, Map.of(E_MID, stat(0.80, 20)));
            double small = analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of(Role.MIDDLE, E)).matchupRating();
            matchups.put(A_MID, Map.of(E_MID, stat(0.60, 20_000)));
            double large = analyzer().analyze(Map.of(Role.MIDDLE, A), Map.of(Role.MIDDLE, E)).matchupRating();
            assertTrue(small < large, "20 Spiele mit 80 % zählen weniger als 20.000 mit 60 %");
        }

        @Test
        void synergyAddsToTheTeam() {
            base.put(A_MID, stat(AVERAGE, 50_000));
            base.put(B_TOP, stat(AVERAGE, 50_000));
            synergies.put(A_MID, Map.of(B_TOP, stat(0.60, 10_000)));
            Result result = analyzer().analyze(Map.of(Role.MIDDLE, A, Role.TOP, B), Map.of());
            // Top + Mid: 10.000 Spiele werden mit rund 25.000 Prior-Spielen stark gedämpft (Übertragungsfaktor 3).
            assertTrue(result.duoRating() > 10, "Duo: " + result.duoRating());
            assertTrue(result.winRate() > 0.5);
        }

        @Test
        void botlaneDuoCountsMoreThanAnOffLaneDuoWithTheSameData() {
            Pick bot = new Pick(3, Role.BOTTOM);
            Pick sup = new Pick(4, Role.UTILITY);
            Pick top = new Pick(5, Role.TOP);
            for (Pick p : List.of(A_MID, bot, sup, top)) {
                base.put(p, stat(AVERAGE, 50_000));
            }
            synergies.put(bot, Map.of(sup, stat(0.57, 3_000)));
            synergies.put(A_MID, Map.of(top, stat(0.57, 3_000)));
            double botlane = analyzer().analyze(Map.of(Role.BOTTOM, 3, Role.UTILITY, 4), Map.of()).duoRating();
            double offLane = analyzer().analyze(Map.of(Role.MIDDLE, A, Role.TOP, 5), Map.of()).duoRating();
            assertTrue(botlane > 2 * offLane, "Botlane " + botlane + " gegenüber Top+Mid " + offLane);
            assertTrue(offLane > 0);
        }
    }

    @Nested
    @DisplayName("Vorschläge und ihre Filter")
    class Suggestions {

        /**
         * Zufälliger, aber fester Datensatz mit Seiten für gewählte Champions und einige Kandidaten (dann gibt es beide
         * Quellen einer Paarung), Paarungen unter der Schätzschwelle und auf Wunsch einen eigenen Patch-Zeitraum.
         */
        private DraftDataset randomDataset(boolean ownPatch) {
            Random random = new Random(7);
            Map<Pick, Stat> patch = new HashMap<>();
            for (int c = 1; c <= 30; c++) {
                for (Role r : Role.values()) {
                    Pick pick = new Pick(c, r);
                    base.put(pick, stat(0.46 + random.nextDouble() * 0.08, 500 + random.nextInt(60_000)));
                    if (random.nextInt(4) > 0) {
                        patch.put(pick, stat(0.45 + random.nextDouble() * 0.1, 50 + random.nextInt(8_000)));
                    }
                }
            }
            for (int c = 1; c <= 10; c++) {
                for (Role r : Role.values()) {
                    Map<Pick, Stat> against = new HashMap<>();
                    Map<Pick, Stat> with = new HashMap<>();
                    for (int o = 1; o <= 30; o++) {
                        for (Role role : Role.values()) {
                            Pick other = new Pick(o, role);
                            if (random.nextInt(10) > 0) {
                                against.put(other, stat(0.4 + random.nextDouble() * 0.2, 5 + random.nextInt(3_000)));
                            }
                            if (random.nextInt(10) > 0) {
                                with.put(other, stat(0.4 + random.nextDouble() * 0.2, 5 + random.nextInt(3_000)));
                            }
                        }
                    }
                    matchups.put(new Pick(c, r), against);
                    synergies.put(new Pick(c, r), with);
                }
            }
            return new DraftDataset(AVERAGE, ownPatch ? 0.515 : AVERAGE, ownPatch ? patch : base, base, matchups, synergies);
        }

        private static void assertSuggestionsMatchFreshAnalyses(DraftDataset data, Config config, PairTable table,
                                                                Map<Role, Integer> team, Map<Role, Integer> enemy) {
            DraftAnalyzer shared = new DraftAnalyzer(data, config, table);
            List<Suggestion> suggestions = shared.suggestions(team, enemy, Set.of(9));
            assertFalse(suggestions.isEmpty());
            Result baseline = new DraftAnalyzer(data, config, table).analyze(team, enemy);
            for (Suggestion s : suggestions) {
                Map<Role, Integer> candidate = new EnumMap<>(Role.class);
                candidate.putAll(team);
                candidate.put(s.pick().role(), s.pick().champion());
                Result fresh = new DraftAnalyzer(data, config, table).analyze(candidate, enemy);
                // Records vergleichen double-Felder bitgenau (Double.compare).
                assertEquals(fresh, s.result(), s.pick().toString());
                assertEquals(Double.doubleToLongBits(fresh.winRate() - baseline.winRate()), Double.doubleToLongBits(s.delta()),
                        s.pick().toString());
            }
            assertEquals(baseline, shared.analyze(team, enemy), "Analyse nach den Vorschlägen");
        }

        @Test
        void defaultMinGamesFollowsTheSampleSize() {
            assertEquals(4300, DraftAnalyzer.defaultMinGames(57_802_290L));
            assertEquals(1075, DraftAnalyzer.defaultMinGames(57_802_290L / 4));
            assertEquals(100, DraftAnalyzer.defaultMinGames(1_000L), "Untergrenze für sehr kleine Rang-Bereiche");
        }

        @Test
        void championsWithoutGamesAreNeverSuggested() {
            base.put(A_MID, stat(0.40, 5_000));
            List<Pick> picks = new DraftAnalyzer(dataset(), new Config(false, 0, 0, 0)).suggestions(Map.of(), Map.of(), Set.of())
                    .stream().map(Suggestion::pick).toList();
            assertEquals(List.of(A_MID), picks, "A hat nur auf Mid Spiele");
        }

        @Test
        void pickRateAndLaneShareFollowLolalytics() {
            base.put(A_MID, stat(0.5, 9_000));
            base.put(new Pick(A, Role.TOP), stat(0.5, 1_000));
            base.put(B_MID, stat(0.5, 1_000));
            DraftDataset data = dataset();
            // 10.000 Mid-Picks = 5.000 Spiele; die Pickrates einer Rolle ergeben 200 %.
            assertEquals(1.8, data.pickRate(A_MID), 1e-9);
            assertEquals(0.2, data.pickRate(B_MID), 1e-9);
            assertEquals(0.9, data.laneShare(A_MID), 1e-9);
            assertEquals(1.0, data.laneShare(B_MID), 1e-9);
            assertEquals(0, data.pickRate(E_MID), 1e-9);
        }

        @Test
        void offRolePicksAreOnlySuggestedWhenRarePicksAreAllowed() {
            // Wie Tahm Kench ADC: viele Spiele und hohe Winrate, aber nur 2 % seiner Spiele auf dieser Rolle.
            base.put(B_TOP, stat(0.50, 980_000));
            base.put(B_MID, stat(0.60, 20_000));
            base.put(A_MID, stat(0.53, 100_000));
            for (int champion = 10; champion < 100; champion++) {
                base.put(new Pick(champion, Role.MIDDLE), stat(0.5, 10_000));
            }
            Config common = new Config(false, 0, DraftAnalyzer.COMMON_MIN_PICK_RATE, DraftAnalyzer.COMMON_MIN_LANE_SHARE);
            List<Pick> commonPicks = new DraftAnalyzer(dataset(), common).suggestions(Map.of(Role.TOP, E), Map.of(), Set.of())
                    .stream().map(Suggestion::pick).toList();
            assertFalse(commonPicks.contains(B_MID), "Off-Role-Pick ausgefiltert");
            assertEquals(A_MID, commonPicks.get(0));

            List<Pick> allPicks = new DraftAnalyzer(dataset(), new Config(false, 0, 0, 0))
                    .suggestions(Map.of(Role.TOP, E), Map.of(), Set.of()).stream().map(Suggestion::pick).toList();
            assertTrue(allPicks.contains(B_MID), "Bisheriges Verhalten zeigt ihn");
        }

        @Test
        void secondaryRolesNeedTenPercentOfTheChampionsGames() {
            // Wie Malzahar Top: genug Spiele und Pickrate, aber nur 7 % seiner Spiele auf dieser Rolle.
            base.put(B_TOP, stat(0.50, 930_000));
            base.put(B_MID, stat(0.60, 70_000));
            for (int champion = 10; champion < 100; champion++) {
                base.put(new Pick(champion, Role.MIDDLE), stat(0.5, 10_000));
            }
            Config common = new Config(false, 0, DraftAnalyzer.COMMON_MIN_PICK_RATE, DraftAnalyzer.COMMON_MIN_LANE_SHARE);
            DraftAnalyzer analyzer = new DraftAnalyzer(dataset(), common);
            assertTrue(dataset().pickRate(B_MID) > DraftAnalyzer.COMMON_MIN_PICK_RATE);
            assertFalse(analyzer.suggestions(Map.of(Role.TOP, E), Map.of(), Set.of()).stream().anyMatch(s -> s.pick().equals(B_MID)));
        }

        @Test
        void autoPickRateRemovesRarelyPlayedChampions() {
            base.put(A_MID, stat(0.53, 100_000));
            base.put(B_MID, stat(0.60, 1_000));
            for (int champion = 10; champion < 100; champion++) {
                base.put(new Pick(champion, Role.MIDDLE), stat(0.5, 10_000));
            }
            Config common = new Config(false, 0, DraftAnalyzer.COMMON_MIN_PICK_RATE, DraftAnalyzer.COMMON_MIN_LANE_SHARE);
            List<Pick> picks = new DraftAnalyzer(dataset(), common).suggestions(Map.of(), Map.of(), Set.of())
                    .stream().map(Suggestion::pick).toList();
            assertFalse(picks.contains(B_MID), "0,2 % Pickrate liegt unter der Schwelle");
            assertTrue(picks.contains(A_MID));
        }

        @Test
        void bestCounterPickRanksFirst() {
            base.put(A_MID, stat(AVERAGE, 50_000));
            base.put(B_MID, stat(0.54, 50_000));
            base.put(E_MID, stat(AVERAGE, 50_000));
            // Die Seite des Gegners enthält alle möglichen Picks: A schlägt ihn deutlich, B verliert gegen ihn.
            matchups.put(E_MID, Map.of(A_MID, stat(0.42, 20_000), B_MID, stat(0.58, 20_000)));

            List<Suggestion> suggestions = analyzer().suggestions(Map.of(), Map.of(Role.MIDDLE, E), Set.of());

            assertEquals(A_MID, suggestions.get(0).pick());
            assertEquals(B_MID, suggestions.get(1).pick());
            assertTrue(suggestions.get(0).delta() > 0);
        }

        @Test
        void suggestionsSkipBansPicksFilledRolesAndRareChampions() {
            base.put(A_MID, stat(AVERAGE, 50_000));
            base.put(new Pick(A, Role.TOP), stat(AVERAGE, 500));
            base.put(B_MID, stat(AVERAGE, 50_000));
            base.put(B_TOP, stat(AVERAGE, 50_000));
            base.put(E_MID, stat(AVERAGE, 50_000));
            base.put(new Pick(7, Role.TOP), stat(AVERAGE, 50_000));
            base.put(new Pick(8, Role.TOP), stat(AVERAGE, 50_000));

            List<Pick> picks = analyzer().suggestions(Map.of(Role.MIDDLE, A), Map.of(Role.JUNGLE, E), Set.of(7)).stream()
                    .map(Suggestion::pick).toList();

            assertFalse(picks.contains(A_MID), "bereits gewählt");
            assertFalse(picks.contains(E_MID), "vom Gegner gewählt");
            assertFalse(picks.contains(B_MID), "Rolle ist besetzt");
            assertFalse(picks.contains(new Pick(7, Role.TOP)), "gebannt");
            assertEquals(List.of(B_TOP, new Pick(8, Role.TOP)), picks, "A auf Top hat zu wenige Spiele");
        }

        /**
         * Bitgenau: Jeder Vorschlag ist dasselbe Ergebnis wie eine frische Analyse seines Drafts, und die Analyse nach den
         * Vorschlägen bleibt unverändert. Verglichen wird innerhalb eines Laufs mit demselben Datensatz, weil die
         * Iterationsreihenfolge der Maps (und damit die letzten Bits der Streuungen) von JVM-Lauf zu JVM-Lauf wechselt.
         */
        @Test
        void suggestionsEqualAFreshAnalysisBitForBit() {
            for (boolean ownPatch : List.of(false, true)) {
                base.clear();
                matchups.clear();
                synergies.clear();
                DraftDataset data = randomDataset(ownPatch);
                Map<Role, Integer> team = Map.of(Role.TOP, 1, Role.JUNGLE, 2, Role.MIDDLE, 3);
                Map<Role, Integer> enemy = Map.of(Role.TOP, 4, Role.JUNGLE, 5, Role.MIDDLE, 6, Role.BOTTOM, 7);
                for (Config config : List.of(new Config(false, 1, 0, 0), new Config(true, 1, 0, 0),
                        new Config(false, 0, DraftAnalyzer.COMMON_MIN_PICK_RATE, DraftAnalyzer.COMMON_MIN_LANE_SHARE))) {
                    for (PairTable table : Arrays.asList(null, PairTable.instance())) {
                        assertSuggestionsMatchFreshAnalyses(data, config, table, team, enemy);
                        assertSuggestionsMatchFreshAnalyses(data, config, table, enemy, team);
                        assertSuggestionsMatchFreshAnalyses(data, config, table, Map.of(), Map.of(Role.UTILITY, 8));
                    }
                }
            }
        }
    }
}
