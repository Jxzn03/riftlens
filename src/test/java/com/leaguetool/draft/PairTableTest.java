package com.leaguetool.draft;

import com.leaguetool.draft.DraftAnalyzer.Config;
import com.leaguetool.draft.DraftAnalyzer.Result;
import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftDataset.Stat;
import com.leaguetool.draft.DraftPriors.Kind;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Vorwissen aus ähnlichen Champions: die mitgelieferte Tabelle und ihre Wirkung im {@link DraftAnalyzer}. */
class PairTableTest {

    private static final double AVERAGE = 0.52;
    private static final double AVERAGE_RATING = DraftAnalyzer.rating(AVERAGE);
    private static final Config CONFIG = new Config(false, 1000, 0, 0);
    private static final Pick TOP = new Pick(1, Role.TOP);
    private static final Pick JUNGLE = new Pick(2, Role.JUNGLE);
    private static final Pick ENEMY_TOP = new Pick(3, Role.TOP);
    private static final Pick UNKNOWN_TOP = new Pick(4, Role.TOP);

    private final Map<Pick, Stat> base = new HashMap<>();
    private final Map<Pick, Map<Pick, Stat>> matchups = new HashMap<>();
    private final Map<Pick, Map<Pick, Stat>> synergies = new HashMap<>();

    /** Zwei Zahlen je Champion; alle Beziehungen gleich: Matchup {@code 10·(a1·b2 − a2·b1)}, Duo {@code 10·(a1·b1 + a2·b2)}. */
    private static PairTable table() throws Exception {
        StringBuilder matchupRows = new StringBuilder();
        StringBuilder duoRows = new StringBuilder();
        for (Role a : Role.values()) {
            for (Role b : Role.values()) {
                String key = "\"" + a.name() + "-" + b.name() + "\":{\"spread\":5,\"weights\":";
                if (a.ordinal() <= b.ordinal()) {
                    matchupRows.append(matchupRows.isEmpty() ? "" : ",").append(key).append("[[0,10],[-10,0]]}");
                }
                if (a.ordinal() < b.ordinal()) {
                    duoRows.append(duoRows.isEmpty() ? "" : ",").append(key).append("[[10,0],[0,10]]}");
                }
            }
        }
        return new PairTable(Json.MAPPER.readTree("""
                {"patch":"1.1","champions":{"TOP":{"1":[4,1,0],"3":[-2,0,2]},"JUNGLE":{"2":[1,3,1]}},
                 "matchups":{%s},"duos":{%s}}""".formatted(matchupRows, duoRows)));
    }

    private static Stat stat(double winRate, double games) {
        return new Stat(winRate * games, games);
    }

    private Result analyze(PairTable table, Map<Role, Integer> ally, Map<Role, Integer> enemy) {
        for (Pick pick : new Pick[] {TOP, JUNGLE, ENEMY_TOP, UNKNOWN_TOP}) {
            base.putIfAbsent(pick, stat(AVERAGE, 1_000_000));
        }
        return new DraftAnalyzer(new DraftDataset(AVERAGE, AVERAGE, base, base, matchups, synergies), CONFIG, table).analyze(ally, enemy);
    }

    @Test
    void expectedExcessFollowsVectorsAndDirection() throws Exception {
        PairTable table = table();
        assertEquals(20, table.expectedExcess(Kind.MATCHUP, TOP, ENEMY_TOP), 1e-12);
        assertEquals(-20, table.expectedExcess(Kind.MATCHUP, ENEMY_TOP, TOP), 1e-12, "Der Gegner sieht dasselbe Duell umgekehrt");
        assertEquals(30, table.expectedExcess(Kind.DUO, TOP, JUNGLE), 1e-12);
        assertEquals(30, table.expectedExcess(Kind.DUO, JUNGLE, TOP), 1e-12, "Ein Duo hat keine Richtung");
        assertEquals(0, table.expectedExcess(Kind.MATCHUP, TOP, UNKNOWN_TOP), 0, "Neuer Champion: kein Vorwissen");
        assertEquals(0, table.correction(UNKNOWN_TOP), 0);
        assertThrows(IllegalArgumentException.class, () -> table.priorGames(Kind.DUO, Role.TOP, Role.TOP, 0.5));
    }

    @Test
    void fewGamesFollowSimilarChampionsAndManyGamesTheirOwnResult() throws Exception {
        synergies.put(TOP, Map.of(JUNGLE, stat(AVERAGE, 20)));
        double few = analyze(table(), Map.of(Role.TOP, 1, Role.JUNGLE, 2), Map.of()).duoRating();
        assertEquals(30, few, 0.5, "20 Spiele sagen fast nichts, es zählt das Vorwissen");

        synergies.put(TOP, Map.of(JUNGLE, stat(AVERAGE, 5_000_000)));
        double many = analyze(table(), Map.of(Role.TOP, 1, Role.JUNGLE, 2), Map.of()).duoRating();
        assertEquals(0, many, 0.1, "Millionen Spiele ohne Vorteil überstimmen das Vorwissen");
    }

    /** Nachgerechnet: halb Spiele, halb Vorwissen, wenn die Stichprobe so viele Spiele hat wie der Prior. */
    @Test
    void priorGamesWeighTheSampleAgainstTheExpectation() throws Exception {
        PairTable table = table();
        // Der Gegner ist um seine Korrektur (−2) stärker, als seine eigene Seite sagt.
        double expected = AVERAGE_RATING - 2;
        double games = table.priorGames(Kind.MATCHUP, Role.TOP, Role.TOP, DraftAnalyzer.winRate(expected));
        matchups.put(TOP, Map.of(ENEMY_TOP, stat(0.5, games)));

        double smoothed = (0.5 + DraftAnalyzer.winRate(expected + 20)) / 2;
        assertEquals(DraftAnalyzer.rating(smoothed) - expected,
                analyze(table, Map.of(Role.TOP, 1), Map.of(Role.TOP, 3)).matchupRating(), 1e-9);
    }

    @Test
    void aLoadedPageWithoutGamesCountsButAMissingPageDoesNot() throws Exception {
        assertEquals(0, analyze(table(), Map.of(Role.TOP, 1), Map.of(Role.TOP, 3)).matchupRating(), 0);
        matchups.put(ENEMY_TOP, Map.of());
        assertEquals(20, analyze(table(), Map.of(Role.TOP, 1), Map.of(Role.TOP, 3)).matchupRating(), 1e-9);
        assertEquals(0, analyze(null, Map.of(Role.TOP, 1), Map.of(Role.TOP, 3)).matchupRating(), 0, "Ohne Tabelle wie bisher");
    }

    /** Was die Korrektur dem Champion nimmt, darf nicht als schwaches Matchup ein zweites Mal zählen. */
    @Test
    void correctionMovesTheChampionAndTheExpectationAgainstIt() throws Exception {
        PairTable table = table();
        assertEquals(-4, analyze(table, Map.of(Role.TOP, 1), Map.of()).championRating(), 1e-9);
        // Die Seite des Gegners sieht Top 1 um 4 Punkte schwächer als dessen eigene Seite: genau die Erwartung.
        double seen = DraftAnalyzer.winRate(AVERAGE_RATING + 4);
        matchups.put(new Pick(4, Role.TOP), Map.of(TOP, stat(seen, 50_000)));
        assertEquals(0, analyze(table, Map.of(Role.TOP, 1), Map.of(Role.TOP, 4)).matchupRating(), 1e-9);
    }

    @Test
    void bundledTableIsCompleteAndPlausible() {
        PairTable table = PairTable.instance();
        assertFalse(table.patch().isEmpty());
        double largest = 0;
        int known = 0;
        for (Role a : Role.values()) {
            for (Role b : Role.values()) {
                assertTrue(table.priorGames(Kind.MATCHUP, a, b, 0.5) > 100, a + " gegen " + b);
                for (int first = 1; first < 1000; first++) {
                    // Je Champion genügt ein fester Partner.
                    double excess = table.expectedExcess(Kind.MATCHUP, new Pick(first, a), new Pick(first % 100 + 1, b));
                    largest = Math.max(largest, Math.abs(excess));
                    known += excess != 0 ? 1 : 0;
                }
            }
        }
        assertTrue(known > 2_000, "Paare mit Vorwissen: " + known);
        assertTrue(largest > 5 && largest < 80, "Größter erwarteter Überschuss: " + largest);
    }
}
