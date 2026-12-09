package com.leaguetool.draft;

import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftDataset.Stat;
import com.leaguetool.draft.DraftPriors.Kind;
import com.leaguetool.model.Role;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DraftPriorsTest {

    private static final double AVERAGE = 0.52;

    @Test
    void priorGamesFollowTheSpread() {
        // 13 Punkte Streuung bei 50 % entsprechen gut 700 Spielen, wie die Bewertung im Counters-Tab.
        assertEquals(714, DraftPriors.priorGames(13, 0.5), 1);
        assertEquals(4 * DraftPriors.priorGames(13, 0.5), DraftPriors.priorGames(6.5, 0.5), 1e-6);
    }

    @Test
    void laneMatchupsAndBotlaneDuoCountFarMoreThanOffLaneDuos() {
        DraftPriors priors = DraftPriors.defaults(AVERAGE);
        double lane = priors.pairPriorGames(Kind.MATCHUP, Role.MIDDLE, Role.MIDDLE, 0.5);
        double botlane = priors.pairPriorGames(Kind.DUO, Role.BOTTOM, Role.UTILITY, 0.5);
        double topMid = priors.pairPriorGames(Kind.DUO, Role.TOP, Role.MIDDLE, 0.5);
        assertTrue(lane < 1000 && botlane < 6000, lane + " / " + botlane);
        assertTrue(topMid > 4 * botlane, "Botlane-Duo " + botlane + " gegenüber Top+Mid " + topMid);
        assertTrue(topMid > 10 * lane, "Top und Mid im selben Team wirken kaum aufeinander: " + topMid);
    }

    @Test
    void transferSmoothsEverythingExceptTopAndMidLaneMatchupsMore() {
        assertEquals(1, DraftPriors.transfer(Kind.MATCHUP, Role.TOP, Role.TOP));
        assertEquals(1, DraftPriors.transfer(Kind.MATCHUP, Role.MIDDLE, Role.MIDDLE));
        assertEquals(2, DraftPriors.transfer(Kind.MATCHUP, Role.JUNGLE, Role.JUNGLE));
        assertEquals(4, DraftPriors.transfer(Kind.MATCHUP, Role.UTILITY, Role.UTILITY));
        assertEquals(2.5, DraftPriors.transfer(Kind.MATCHUP, Role.BOTTOM, Role.UTILITY));
        assertEquals(4, DraftPriors.transfer(Kind.DUO, Role.UTILITY, Role.BOTTOM));
        assertEquals(3, DraftPriors.transfer(Kind.DUO, Role.TOP, Role.JUNGLE));
        DraftPriors priors = DraftPriors.defaults(AVERAGE);
        assertEquals(4 * DraftPriors.priorGames(DraftPriors.defaultSpread(Kind.DUO, Role.BOTTOM, Role.UTILITY), 0.5),
                priors.pairPriorGames(Kind.DUO, Role.UTILITY, Role.BOTTOM, 0.5), 1e-9);
    }

    @Test
    void rolesAreUnordered() {
        DraftPriors priors = DraftPriors.defaults(AVERAGE);
        assertEquals(priors.pairSpread(Kind.DUO, Role.UTILITY, Role.BOTTOM), priors.pairSpread(Kind.DUO, Role.BOTTOM, Role.UTILITY));
        assertEquals(priors.pairSpread(Kind.MATCHUP, Role.TOP, Role.JUNGLE), priors.pairSpread(Kind.MATCHUP, Role.JUNGLE, Role.TOP));
    }

    @Test
    void pooledEstimateFindsTheTrueSpreadAndSubtractsNoise() {
        Random random = new Random(7);
        List<DraftPriors.Observation> observations = new ArrayList<>();
        double noise = 25;
        for (int i = 0; i < 20_000; i++) {
            double effect = random.nextGaussian() * 10;
            observations.add(new DraftPriors.Observation(effect + random.nextGaussian() * noise, noise * noise));
        }
        DraftPriors.Spread spread = DraftPriors.pooled(observations, 3, DraftPriors.DEFAULT_PAIR_WEIGHT);
        assertEquals(10, spread.rating(), 0.6, "Nur die echte Streuung, nicht das Rauschen");
        assertEquals(20_000, spread.samples());
    }

    @Test
    void fewObservationsStayCloseToTheDefault() {
        List<DraftPriors.Observation> observations = List.of(new DraftPriors.Observation(40, 1), new DraftPriors.Observation(-40, 1));
        DraftPriors.Spread spread = DraftPriors.pooled(observations, 5, DraftPriors.DEFAULT_PAIR_WEIGHT);
        assertTrue(spread.rating() < 8, "Zwei Ausreißer verschieben den Standard kaum: " + spread.rating());
    }

    @Test
    void estimateUsesTheLoadedPairs() {
        Map<Pick, Stat> full = new HashMap<>();
        Map<Pick, Map<Pick, Stat>> synergies = new HashMap<>();
        Pick source = new Pick(1, Role.TOP);
        full.put(source, new Stat(AVERAGE * 100_000, 100_000));
        Map<Pick, Stat> mates = new HashMap<>();
        // 600 Mitspieler auf Mid mit großem Unterschied: ±6 Prozentpunkte bei je 50.000 Spielen.
        for (int i = 0; i < 600; i++) {
            Pick mate = new Pick(100 + i, Role.MIDDLE);
            full.put(mate, new Stat(AVERAGE * 100_000, 100_000));
            double rate = AVERAGE + (i % 2 == 0 ? 0.06 : -0.06);
            mates.put(mate, new Stat(rate * 50_000, 50_000));
        }
        synergies.put(source, mates);
        DraftDataset data = new DraftDataset(AVERAGE, AVERAGE, full, full, Map.of(), synergies);

        DraftPriors priors = DraftPriors.estimate(data);

        double measured = priors.pairSpread(Kind.DUO, Role.MIDDLE, Role.TOP);
        assertTrue(measured > 3 * DraftPriors.defaultSpread(Kind.DUO, Role.TOP, Role.MIDDLE),
                "Die geladenen Daten zeigen große Duo-Effekte: " + measured);
        assertEquals(DraftPriors.defaultSpread(Kind.DUO, Role.BOTTOM, Role.UTILITY),
                priors.pairSpread(Kind.DUO, Role.BOTTOM, Role.UTILITY), 1e-9, "ohne Daten gilt der Standard");
    }

    /**
     * Bitgenau gegen eine Referenzrechnung (Beobachtungen je Rollenpaar in der Reihenfolge der Quell-Maps gesammelt,
     * wie bisher). Verglichen wird im selben Lauf, weil die Map-Reihenfolge von JVM-Lauf zu JVM-Lauf wechselt.
     */
    @Test
    void pairSpreadsMatchAReferenceComputationBitForBit() {
        Random random = new Random(11);
        Map<Pick, Stat> full = new HashMap<>();
        for (int c = 1; c <= 25; c++) {
            for (Role r : Role.values()) {
                if (random.nextInt(6) > 0) {
                    double games = random.nextInt(5) == 0 ? 0 : 100 + random.nextInt(50_000);
                    full.put(new Pick(c, r), new Stat((0.45 + random.nextDouble() * 0.1) * games, games));
                }
            }
        }
        Map<Pick, Map<Pick, Stat>> matchups = new HashMap<>();
        Map<Pick, Map<Pick, Stat>> synergies = new HashMap<>();
        for (int c = 1; c <= 12; c++) {
            for (Role r : Role.values()) {
                for (Map<Pick, Map<Pick, Stat>> target : List.of(matchups, synergies)) {
                    Map<Pick, Stat> side = new HashMap<>();
                    for (int o = 1; o <= 25; o++) {
                        for (Role role : Role.values()) {
                            if (random.nextInt(8) > 0) {
                                double games = 10 + random.nextInt(4_000);
                                side.put(new Pick(o, role), new Stat((0.4 + random.nextDouble() * 0.2) * games, games));
                            }
                        }
                    }
                    target.put(new Pick(c, r), side);
                }
            }
        }
        DraftDataset data = new DraftDataset(AVERAGE, AVERAGE, full, full, matchups, synergies);
        DraftPriors priors = DraftPriors.estimate(data);

        Map<String, List<DraftPriors.Observation>> reference = new HashMap<>();
        referenceCollect(data, data.matchups(), Kind.MATCHUP, reference);
        referenceCollect(data, data.synergies(), Kind.DUO, reference);
        int compared = 0;
        for (Kind kind : Kind.values()) {
            for (Role a : Role.values()) {
                for (Role b : Role.values()) {
                    if (kind == Kind.DUO && a == b) {
                        continue;
                    }
                    List<DraftPriors.Observation> observations = reference.get(referenceKey(kind, a, b));
                    double expected = observations == null ? DraftPriors.defaultSpread(kind, a, b)
                            : DraftPriors.pooled(observations, DraftPriors.defaultSpread(kind, a, b), DraftPriors.DEFAULT_PAIR_WEIGHT).rating();
                    assertEquals(expected, priors.pairSpread(kind, a, b), 0.0, kind + " " + a + "/" + b);
                    assertEquals(DraftPriors.priorGames(expected, 0.53) * DraftPriors.transfer(kind, a, b), priors.pairPriorGames(kind, a, b, 0.53), 0.0);
                    compared++;
                }
            }
        }
        assertEquals(45, compared);
        assertTrue(reference.size() > 20, "Die meisten Rollenpaare sind geschätzt: " + reference.size());
    }

    private static String referenceKey(Kind kind, Role a, Role b) {
        Role first = a.ordinal() <= b.ordinal() ? a : b;
        Role second = first == a ? b : a;
        return kind + ":" + first + ":" + second;
    }

    /** Referenz: sammelt wie {@code DraftPriors.estimate} die Beobachtungen je ungeordnetem Rollenpaar. */
    private static void referenceCollect(DraftDataset data, Map<Pick, Map<Pick, Stat>> source, Kind kind,
                                         Map<String, List<DraftPriors.Observation>> target) {
        double averageRating = DraftAnalyzer.rating(data.fullAverage());
        double logitPerRating = Math.log(10) / 400;
        source.forEach((pick, others) -> {
            Stat own = data.full(pick);
            if (own.games() <= 0) {
                return;
            }
            double ownRating = DraftAnalyzer.rating(own.wins() / own.games());
            others.forEach((other, stat) -> {
                Stat base = data.full(other);
                if (base.games() <= 0 || stat.games() < DraftPriors.MIN_GAMES_FOR_ESTIMATE
                        || pick.role() == other.role() && kind == Kind.DUO) {
                    return;
                }
                boolean otherFirst = other.champion() != pick.champion() ? other.champion() < pick.champion()
                        : other.role().ordinal() < pick.role().ordinal();
                if (source.getOrDefault(other, Map.of()).containsKey(pick) && otherFirst) {
                    return;
                }
                double otherRating = DraftAnalyzer.rating(base.wins() / base.games());
                double expected = kind == Kind.MATCHUP
                        ? ownRating - otherRating + averageRating
                        : ownRating + otherRating - averageRating;
                double p = DraftAnalyzer.winRate(expected);
                double deviation = DraftAnalyzer.rating(stat.wins() / stat.games()) - expected;
                double noise = 1 / (stat.games() * p * (1 - p)) / (logitPerRating * logitPerRating);
                target.computeIfAbsent(referenceKey(kind, pick.role(), other.role()), k -> new ArrayList<>())
                        .add(new DraftPriors.Observation(deviation, noise));
            });
        });
    }
}
