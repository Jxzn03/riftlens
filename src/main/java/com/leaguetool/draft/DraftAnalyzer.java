package com.leaguetool.draft;

import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftDataset.Stat;
import com.leaguetool.model.Role;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bewertet einen Draft und alle möglichen nächsten Picks nach dem Modell von DraftGap (MIT-Lizenz): Winrates werden in
 * Rating-Punkte umgerechnet, Stichproben mit einem Prior geglättet, und Champions, Duos und Matchups addieren sich.
 *
 * <p>Bei Lolalytics liegt die durchschnittliche Winrate des Rang-Bereichs über 50 %. Wie DraftGaps {@code removeRankBias}
 * wird dieser Durchschnitt herausgerechnet: Ein Champion mit Durchschnitts-Winrate zählt 0 Punkte, und die erwartete
 * Winrate eines Paares enthält den Durchschnitt einmal. Ohne diese Korrektur würde ein Team mit mehr Picks systematisch
 * besser aussehen.
 *
 * <p>Wichtigste Erweiterung: Die Glättung ist nicht für alles gleich, sondern folgt je Rollenpaar der gemessenen Streuung
 * echter Effekte ({@link DraftPriors}). Lane-Matchups und das Botlane-Duo zählen damit schon bei wenigen Spielen, Duos
 * über die Map hinweg erst bei sehr vielen. Mit einer {@link PairTable} ziehen ähnliche Champions ein Paar mit wenigen
 * Spielen zu ihrem Ergebnis statt zu „keine Besonderheit“. Die übrigen Abweichungen vom Original stehen in
 * {@code docs/draft.md}.
 */
public final class DraftAnalyzer {

    /**
     * Die Glättung folgt allein den aus den Daten geschätzten Prior-Spielen ({@link DraftPriors}). DraftGaps Regler
     * „Risiko“ (Prior-Spiele ×3 bis ×¼) ist entfallen: Gemessen in allen Rang-Bereichen war jede Abweichung von ×1
     * ungenauer (docs/draft.md).
     *
     * @param ignoreChampionWinRates bewertet nur Duos und Matchups
     * @param minGames               Mindestspiele eines Vorschlags auf seiner Rolle in den letzten 30 Tagen
     * @param minPickRate            Mindest-Pickrate eines Vorschlags auf seiner Rolle (0..1, 0 = aus)
     * @param minLaneShare           Mindestanteil der Spiele des Champions auf dieser Rolle (0..1, 0 = aus)
     */
    public record Config(boolean ignoreChampionWinRates, int minGames, double minPickRate, double minLaneShare) {
    }

    public record ChampionResult(Pick pick, double rating, Stat stats) {
    }

    /** Bei Matchups gelten Rating und Werte aus Sicht von {@code first}. */
    public record PairResult(Pick first, Pick second, double rating, Stat stats) {
    }

    public record Result(List<ChampionResult> champions, List<ChampionResult> opponentChampions, List<PairResult> duos,
                         List<PairResult> opponentDuos, List<PairResult> matchups, double totalRating, double winRate) {

        public double championRating() {
            return champions.stream().mapToDouble(ChampionResult::rating).sum()
                    - opponentChampions.stream().mapToDouble(ChampionResult::rating).sum();
        }

        public double duoRating() {
            return duos.stream().mapToDouble(PairResult::rating).sum()
                    - opponentDuos.stream().mapToDouble(PairResult::rating).sum();
        }

        public double matchupRating() {
            return matchups.stream().mapToDouble(PairResult::rating).sum();
        }
    }

    /** @param delta Änderung der Winrate gegenüber dem Draft ohne diesen Pick */
    public record Suggestion(Pick pick, Result result, double delta) {
    }

    /** DraftGaps Standard von 1000 Spielen pro Woche, bezogen auf die Picks von Emerald+ in 30 Tagen. */
    private static final double DEFAULT_MIN_GAMES_SHARE = 4300.0 / 57_802_290;
    private static final int LOWEST_DEFAULT_MIN_GAMES = 100;

    /**
     * Gängige Picks: Ohne diese Schwellen landen Off-Role-Picks wie Tahm Kench ADC oben. Deren Winrate stammt fast nur von
     * Spezialisten und überschätzt den Pick; der Prior kann das bei Zehntausenden Spielen nicht ausgleichen. Mit beiden
     * Schwellen bleiben in allen Rang-Bereichen je Rolle etwa 30 bis 55 Champions.
     */
    public static final double COMMON_MIN_LANE_SHARE = 0.10;
    /** Standard-Pickrate auf der Rolle; relativ zu den Spielen der Rolle, also in jedem Rang-Bereich gleich streng. */
    public static final double COMMON_MIN_PICK_RATE = 0.0075;

    private final DraftDataset data;
    private final Config config;
    private final DraftPriors priors;
    /** Vorwissen über Paare; {@code null} = Glättung nach {@link DraftPriors}. */
    private final PairTable table;
    /** Rating des 30-Tage-Durchschnitts; steckt in jeder Paar-Erwartung. */
    private final double fullAverageRating;

    /** Geordnetes Paar: Bei Matchups zählt die Sicht von {@code first}, bei Duos die Reihenfolge im Ergebnis. */
    private record PairKey(Pick first, Pick second) {
    }

    // Zwischenspeicher für diese Instanz: In den Vorschlägen kommen dieselben Champions, Duos und Matchups in fast jedem
    // Kandidaten-Draft vor. Die Terme sind reine Funktionen von Datensatz, Priors und Config, also bitgenau gleich.
    // Nicht threadsicher: ein DraftAnalyzer je Anfrage und Thread (DraftEvaluator).
    private final Map<Pick, Double> baseRatings = new HashMap<>();
    private final Map<Pick, ChampionResult> championCache = new HashMap<>();
    private final Map<PairKey, PairResult> duoCache = new HashMap<>();
    private final Map<PairKey, PairResult> matchupCache = new HashMap<>();

    /** Schätzt die Streuungen aus {@code data}. Je Anfrage eine neue Instanz verwenden (nicht threadsicher). */
    public DraftAnalyzer(DraftDataset data, Config config) {
        this(data, config, null);
    }

    /** @param table Vorwissen aus ähnlichen Champions oder {@code null}; gilt nur für Daten desselben Rang-Bereichs */
    public DraftAnalyzer(DraftDataset data, Config config, PairTable table) {
        this.data = data;
        this.config = config;
        this.priors = DraftPriors.estimate(data);
        this.table = table;
        this.fullAverageRating = rating(data.fullAverage());
    }

    /** Standard für die Mindestspiele: wächst mit der Spielmenge, damit auch kleine Rang-Bereiche Vorschläge haben. */
    public static int defaultMinGames(long analysedPicks) {
        return Math.max(LOWEST_DEFAULT_MIN_GAMES, (int) Math.round(analysedPicks * DEFAULT_MIN_GAMES_SHARE));
    }

    /** Rating-Punkte zu einer Winrate; Elo-Skala, 0 entspricht 50 %. */
    public static double rating(double winRate) {
        double bounded = Math.max(0.0001, Math.min(0.9999, winRate));
        return -400 * Math.log10(1 / bounded - 1);
    }

    public static double winRate(double rating) {
        return 1 / (1 + Math.pow(10, -rating / 400));
    }

    public Result analyze(Map<Role, Integer> team, Map<Role, Integer> opponents) {
        List<Pick> own = picks(team);
        List<Pick> other = picks(opponents);
        List<ChampionResult> champions = champions(own);
        List<ChampionResult> opponentChampions = champions(other);
        List<PairResult> duos = duos(own);
        List<PairResult> opponentDuos = duos(other);
        List<PairResult> matchups = new ArrayList<>();
        for (Pick a : own) {
            for (Pick b : other) {
                matchups.add(matchup(a, b));
            }
        }
        double total = sum(champions) - sum(opponentChampions) + sumPairs(duos) - sumPairs(opponentDuos) + sumPairs(matchups);
        return new Result(champions, opponentChampions, duos, opponentDuos, matchups, total, winRate(total));
    }

    /**
     * Alle erlaubten nächsten Picks für {@code team}, der beste zuerst. Jeder Champion wird auf jeder freien Rolle mit
     * genug Spielen als kompletter Draft durchgerechnet.
     *
     * @param excluded gebannte Champions
     */
    public List<Suggestion> suggestions(Map<Role, Integer> team, Map<Role, Integer> opponents, Set<Integer> excluded) {
        double baseline = analyze(team, opponents).winRate();
        List<Suggestion> suggestions = new ArrayList<>();
        for (int champion : data.champions()) {
            if (excluded.contains(champion) || team.containsValue(champion) || opponents.containsValue(champion)) {
                continue;
            }
            for (Role role : Role.values()) {
                Pick pick = new Pick(champion, role);
                // Auch bei Mindestspielen 0 braucht ein Vorschlag echte Spiele auf dieser Rolle.
                if (team.containsKey(role) || !allowed(pick)) {
                    continue;
                }
                Map<Role, Integer> candidate = new EnumMap<>(Role.class);
                candidate.putAll(team);
                candidate.put(role, champion);
                Result result = analyze(candidate, opponents);
                suggestions.add(new Suggestion(pick, result, result.winRate() - baseline));
            }
        }
        suggestions.sort(Comparator.comparingDouble((Suggestion s) -> s.result().winRate()).reversed()
                .thenComparingInt(s -> s.pick().champion())
                .thenComparing(s -> s.pick().role()));
        return suggestions;
    }

    /** Ob {@code pick} als Vorschlag in Frage kommt: genug Spiele, und auf Wunsch eine gängige Rolle des Champions. */
    private boolean allowed(Pick pick) {
        return data.full(pick).games() >= Math.max(1, config.minGames())
                && data.pickRate(pick) >= config.minPickRate()
                && data.laneShare(pick) >= config.minLaneShare();
    }

    private static List<Pick> picks(Map<Role, Integer> team) {
        return team.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> new Pick(e.getValue(), e.getKey()))
                .toList();
    }

    private static double sum(List<ChampionResult> results) {
        return results.stream().mapToDouble(ChampionResult::rating).sum();
    }

    private static double sumPairs(List<PairResult> results) {
        return results.stream().mapToDouble(PairResult::rating).sum();
    }

    private List<ChampionResult> champions(List<Pick> picks) {
        if (config.ignoreChampionWinRates()) {
            return List.of();
        }
        return picks.stream().map(this::champion).toList();
    }

    private ChampionResult champion(Pick pick) {
        return championCache.computeIfAbsent(pick, this::computeChampion);
    }

    private ChampionResult computeChampion(Pick pick) {
        Stat stats = data.selected(pick);
        // Der Prior wird selbst zum Durchschnitt gezogen, so stark, wie Champion-Stärken auf dieser Rolle streuen.
        // Sonst wäre er bei 30 Tagen die eigene Winrate und wirkungslos.
        Stat full = data.full(pick);
        double championPrior = priors.championPriorGames(pick.role());
        double priorWinRate = (full.wins() + championPrior * data.fullAverage()) / (full.games() + championPrior);
        // Sind beide Zeiträume gleich, wären dieselben Spiele sonst doppelt gezählt. Der Patch-Wert wird so stark zu
        // 30 Tagen gezogen, wie Champions sich zwischen Patch und älteren Spielen verschieben (DraftPriors).
        // Jeder Zeitraum zählt relativ zu seinem eigenen Durchschnitt (wie DraftPriors.patchDrift): Ein Champion genau im
        // 30-Tage-Durchschnitt liegt auch im Patch-Zeitraum genau im Durchschnitt, sonst verschöbe der Abstand der beiden
        // Durchschnitte jeden Pick gleich und das Team mit mehr Picks sähe systematisch besser oder schlechter aus.
        if (stats.equals(full)) {
            return new ChampionResult(pick, rating(priorWinRate) - fullAverageRating - correction(pick), stats);
        }
        double priorOnSelectedScale = data.selectedAverage() == data.fullAverage() ? priorWinRate
                : winRate(rating(priorWinRate) - fullAverageRating + rating(data.selectedAverage()));
        double patchPrior = priors.patchPriorGames();
        double smoothed = (stats.wins() + patchPrior * priorOnSelectedScale) / (stats.games() + patchPrior);
        return new ChampionResult(pick, rating(smoothed) - rating(data.selectedAverage()) - correction(pick), stats);
    }

    private double correction(Pick pick) {
        return table == null ? 0 : table.correction(pick);
    }

    private double baseRating(Pick pick) {
        return baseRatings.computeIfAbsent(pick, p -> rating(data.full(p).winRate(data.fullAverage())));
    }

    private List<PairResult> duos(List<Pick> picks) {
        List<PairResult> duos = new ArrayList<>();
        for (int i = 0; i < picks.size(); i++) {
            for (int j = i + 1; j < picks.size(); j++) {
                duos.add(duo(picks.get(i), picks.get(j)));
            }
        }
        return duos;
    }

    private PairResult duo(Pick a, Pick b) {
        return duoCache.computeIfAbsent(new PairKey(a, b), key -> computeDuo(a, b));
    }

    private PairResult computeDuo(Pick a, Pick b) {
        double expected = DraftPriors.expectedRating(DraftPriors.Kind.DUO, baseRating(a), baseRating(b), fullAverageRating);
        Stat ab = data.synergy(a, b);
        Stat ba = data.synergy(b, a);
        double total = 0;
        int sources = 0;
        double priorGames = pairPriorGames(DraftPriors.Kind.DUO, a, b, expected);
        double prior = priorExcess(DraftPriors.Kind.DUO, a, b);
        if (counts(ab, data.synergies().containsKey(a))) {
            total += excessRating(ab, expected, priorGames, prior);
            sources++;
        }
        if (counts(ba, data.synergies().containsKey(b))) {
            total += excessRating(ba, expected, priorGames, prior);
            sources++;
        }
        double rating = sources == 0 ? 0 : total / sources;
        int divisor = Math.max(1, sources);
        return new PairResult(a, b, rating, new Stat((ab.wins() + ba.wins()) / divisor, (ab.games() + ba.games()) / divisor));
    }

    private PairResult matchup(Pick a, Pick b) {
        return matchupCache.computeIfAbsent(new PairKey(a, b), key -> computeMatchup(a, b));
    }

    /** Beide Quellen meinen dasselbe Spiel: Ein Sieg von {@code b} gegen {@code a} ist eine Niederlage von {@code a}. */
    private PairResult computeMatchup(Pick a, Pick b) {
        double average = fullAverageRating;
        double ratingA = baseRating(a);
        double ratingB = baseRating(b);
        Stat ab = data.matchup(a, b);
        Stat ba = data.matchup(b, a);
        double total = 0;
        int sources = 0;
        // Der Gegner ist um seine Korrektur schwächer, als seine eigene Seite sagt; die Seite der Quelle sieht das richtig.
        double expectedA = DraftPriors.expectedRating(DraftPriors.Kind.MATCHUP, ratingA, ratingB, average) + correction(b);
        double expectedB = DraftPriors.expectedRating(DraftPriors.Kind.MATCHUP, ratingB, ratingA, average) + correction(a);
        double prior = priorExcess(DraftPriors.Kind.MATCHUP, a, b);
        if (counts(ab, data.matchups().containsKey(a))) {
            total += excessRating(ab, expectedA, pairPriorGames(DraftPriors.Kind.MATCHUP, a, b, expectedA), prior);
            sources++;
        }
        if (counts(ba, data.matchups().containsKey(b))) {
            total -= excessRating(ba, expectedB, pairPriorGames(DraftPriors.Kind.MATCHUP, a, b, expectedB), -prior);
            sources++;
        }
        double rating = sources == 0 ? 0 : total / sources;
        int divisor = Math.max(1, sources);
        Stat combined = new Stat((ab.wins() + ba.games() - ba.wins()) / divisor, (ab.games() + ba.games()) / divisor);
        return new PairResult(a, b, rating, combined);
    }

    /** Prior-Spiele einer Paarung: je Rollenpaar aus der Streuung echter Effekte, mit Tabelle um deren Vorwissen herum. */
    private double pairPriorGames(DraftPriors.Kind kind, Pick a, Pick b, double expectedRating) {
        double expected = winRate(expectedRating);
        return table == null ? priors.pairPriorGames(kind, a.role(), b.role(), expected)
                : table.priorGames(kind, a.role(), b.role(), expected);
    }

    /** Überschuss, zu dem eine Paarung mit wenigen Spielen gezogen wird; ohne Tabelle 0. */
    private double priorExcess(DraftPriors.Kind kind, Pick a, Pick b) {
        return table == null ? 0 : table.expectedExcess(kind, a, b);
    }

    /** Ob eine Quelle zum Paar beiträgt: mit Tabelle auch eine geladene Seite, auf der das Paar noch keine Spiele hat. */
    private boolean counts(Stat stat, boolean loaded) {
        return stat.games() > 0 || table != null && loaded;
    }

    /** Rating-Punkte über der Erwartung; der Prior zieht kleine Stichproben zu {@code priorExcess}. */
    private static double excessRating(Stat stat, double expectedRating, double priorGames, double priorExcess) {
        double smoothed = (stat.wins() + priorGames * winRate(expectedRating + priorExcess)) / (stat.games() + priorGames);
        return rating(smoothed) - expectedRating;
    }
}
