package com.leaguetool.draft;

import com.leaguetool.stats.lolalytics.LolalyticsBlindPick;
import com.leaguetool.stats.lolalytics.LolalyticsCounters;
import com.leaguetool.data.lolalytics.LolalyticsPairs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * Bewertet einen Champion-Pool auf einer Rolle gegen die gängigen Lane-Gegner, nach dem Champion Pool Designer von
 * Machine LoLing (nur Lane-Matchups; Synergien bräuchten die Team-Werte, die nur der Draft laden darf).
 *
 * <p>Je Gegner zählen nur die {@code topX} besten Antworten des Pools (gedämpfte Matchup-Effekte wie in den Counters).
 * Ein Gegner ist abgedeckt, wenn diese Antwort mindestens ausgeglichen ist. Gewichtet wird nach der Pickrate des
 * Gegners (so oft trifft man ihn). Bann-Vorschläge: {@code Ban(X) = w(X) / (W − w(X)) · (μ − r(X))} mit {@code w} =
 * Pickrate ohne Bann-Effekt, {@code r} = beste Antwort des Pools und {@code μ} ihr gewichteter Mittelwert.
 */
public final class PoolAnalysis {

    /** Höchstens so viele Champions je Pool (wie im Pool Designer). */
    public static final int MAX_POOL = 8;
    /** Matchups mit weniger Spielen zählen nicht. */
    static final int MIN_MATCHUP_GAMES = 30;
    static final int MAX_GAPS = 8;
    static final int MAX_BANS = 5;
    /** Ab dieser Korrelation der Matchup-Profile gelten zwei Pool-Champions als ähnlich (decken dieselben Gegner ab). */
    static final double SIMILAR_CORRELATION = 0.5;
    static final int MIN_COMMON_OPPONENTS = 8;
    static final int RANDOM_POOLS = 2000;

    /**
     * @param pickRate Pickrate auf der Rolle (0..1), Gewicht der Abdeckung
     * @param presence Pickrate ohne Bann-Effekt, Gewicht der Bann-Vorschläge
     */
    public record Opponent(int champion, double pickRate, double presence) {
    }

    /** @param minGames Mindestspiele je Matchup für die Blind-Pick-Sicherheit (wie im Champions-Report) */
    public record Member(int champion, double winRate, int games, int minGames, LolalyticsPairs matchups) {
    }

    /**
     * @param effects  gedämpfter Effekt je Gegner in der Reihenfolge von {@link Result#opponents()}; {@code null} ohne Daten
     * @param contribution wie viel schlechter die Matchup-Wertung des Pools ohne diesen Champion wäre (Prozentpunkte/100)
     * @param bestAgainst  gegen so viele Gegner ist er die beste Antwort des Pools
     */
    public record MemberResult(int champion, double winRate, int games, List<Double> effects, double contribution,
                               int bestAgainst, LolalyticsBlindPick blind) {
    }

    /** @param best Mittel der besten Antworten; {@code null}, wenn kein Pool-Champion Daten hat */
    public record OpponentResult(int champion, double pickRate, Double best, Integer bestBy, boolean covered) {
    }

    public record Ban(int champion, double score, double best, double share) {
    }

    public record Similar(int first, int second, double correlation) {
    }

    /**
     * @param coverage   Anteil der Gegner (nach Pickrate), gegen die der Pool mindestens ausgeglichen steht
     * @param score      nach Pickrate gewichtetes Mittel der besten Antworten (Prozentpunkte/100)
     * @param percentile Anteil zufälliger Pools gleicher Größe mit schlechterer Wertung (Modell, siehe {@link #percentile})
     * @param blindPick  Pool-Champion mit der höchsten Winrate gegen seine stärksten Konter; {@code null} ohne Werte
     */
    public record Result(String lane, int topX, List<OpponentResult> opponents, List<MemberResult> members, double coverage,
                         double score, Double percentile, List<OpponentResult> gaps, List<Ban> bans, List<Similar> similar,
                         Integer blindPick) {
    }

    private PoolAnalysis() {
    }

    /**
     * @param lane      Lane der Rolle, wie in {@link LolalyticsPairs#byLane()}
     * @param opponents gängige Gegner auf dieser Lane
     * @param pool      Pool-Champions mit ihren Matchups
     * @param topX      beste Antworten je Gegner (1 = Solo Queue, höher = Tiefe)
     */
    public static Result analyze(String lane, List<Opponent> opponents, List<Member> pool, int topX) {
        List<Opponent> sorted = opponents.stream()
                .filter(o -> pool.stream().noneMatch(m -> m.champion() == o.champion()))
                .sorted(Comparator.comparingDouble(Opponent::pickRate).reversed().thenComparingInt(Opponent::champion))
                .toList();
        Map<Integer, List<Double>> effects = new LinkedHashMap<>();
        for (Member m : pool) {
            Map<Integer, LolalyticsPairs.Stat> stats = m.matchups().byLane().getOrDefault(lane, Map.of());
            List<Double> row = new ArrayList<>();
            for (Opponent o : sorted) {
                LolalyticsPairs.Stat s = stats.get(o.champion());
                row.add(s == null || s.delta2() == null || s.games() < MIN_MATCHUP_GAMES ? null : LolalyticsCounters.dampedEffect(s, lane));
            }
            effects.put(m.champion(), row);
        }
        List<OpponentResult> results = opponentResults(sorted, effects, topX);
        double score = score(results);
        double coverage = coverage(results);

        List<MemberResult> members = new ArrayList<>();
        for (Member m : pool) {
            double without = score;
            if (pool.size() > 1) {
                Map<Integer, List<Double>> rest = new LinkedHashMap<>(effects);
                rest.remove(m.champion());
                without = score(opponentResults(sorted, rest, topX));
            }
            int bestAgainst = (int) results.stream().filter(r -> r.bestBy() != null && r.bestBy() == m.champion()).count();
            members.add(new MemberResult(m.champion(), m.winRate(), m.games(), effects.get(m.champion()), score - without,
                    bestAgainst, LolalyticsBlindPick.of(m.matchups(), lane, m.minGames(), m.winRate())));
        }

        List<OpponentResult> gaps = results.stream().filter(r -> r.best() != null && !r.covered())
                .sorted(Comparator.comparingDouble((OpponentResult r) -> r.pickRate() * r.best()))
                .limit(MAX_GAPS).toList();
        Integer blindPick = members.stream().filter(m -> m.blind() != null)
                .max(Comparator.comparingDouble(m -> m.blind().counterWinRate()))
                .map(MemberResult::champion).orElse(null);
        return new Result(lane, topX, results, members, coverage, score, percentile(effects, sorted, topX, score),
                gaps, bans(sorted, results), similar(effects), blindPick);
    }

    private static List<OpponentResult> opponentResults(List<Opponent> opponents, Map<Integer, List<Double>> effects, int topX) {
        List<OpponentResult> results = new ArrayList<>();
        for (int i = 0; i < opponents.size(); i++) {
            int index = i;
            List<Map.Entry<Integer, Double>> answers = new ArrayList<>();
            effects.forEach((champion, row) -> {
                if (row.get(index) != null) {
                    answers.add(Map.entry(champion, row.get(index)));
                }
            });
            answers.sort(Map.Entry.<Integer, Double>comparingByValue().reversed());
            Opponent o = opponents.get(i);
            if (answers.isEmpty()) {
                results.add(new OpponentResult(o.champion(), o.pickRate(), null, null, false));
                continue;
            }
            double best = answers.stream().limit(topX).mapToDouble(Map.Entry::getValue).average().orElse(0);
            results.add(new OpponentResult(o.champion(), o.pickRate(), best, answers.get(0).getKey(), best >= 0));
        }
        return results;
    }

    private static double score(List<OpponentResult> results) {
        double weight = 0;
        double total = 0;
        for (OpponentResult r : results) {
            if (r.best() != null) {
                weight += r.pickRate();
                total += r.pickRate() * r.best();
            }
        }
        return weight > 0 ? total / weight : 0;
    }

    private static double coverage(List<OpponentResult> results) {
        double weight = results.stream().filter(r -> r.best() != null).mapToDouble(OpponentResult::pickRate).sum();
        double covered = results.stream().filter(OpponentResult::covered).mapToDouble(OpponentResult::pickRate).sum();
        return weight > 0 ? covered / weight : 0;
    }

    private static List<Ban> bans(List<Opponent> opponents, List<OpponentResult> results) {
        double total = 0;
        for (int i = 0; i < opponents.size(); i++) {
            if (results.get(i).best() != null) {
                total += opponents.get(i).presence();
            }
        }
        if (total <= 0) {
            return List.of();
        }
        double mean = 0;
        for (int i = 0; i < opponents.size(); i++) {
            if (results.get(i).best() != null) {
                mean += opponents.get(i).presence() / total * results.get(i).best();
            }
        }
        List<Ban> bans = new ArrayList<>();
        for (int i = 0; i < opponents.size(); i++) {
            OpponentResult r = results.get(i);
            double share = opponents.get(i).presence() / total;
            if (r.best() == null || share >= 1 || r.best() >= mean) {
                continue;
            }
            bans.add(new Ban(r.champion(), share / (1 - share) * (mean - r.best()), r.best(), share));
        }
        bans.sort(Comparator.comparingDouble(Ban::score).reversed().thenComparingInt(Ban::champion));
        return bans.subList(0, Math.min(MAX_BANS, bans.size()));
    }

    /** Paare mit ähnlichem Matchup-Profil (Pearson-Korrelation der Effekte über gemeinsame Gegner). */
    private static List<Similar> similar(Map<Integer, List<Double>> effects) {
        List<Integer> champions = new ArrayList<>(effects.keySet());
        List<Similar> similar = new ArrayList<>();
        for (int i = 0; i < champions.size(); i++) {
            for (int j = i + 1; j < champions.size(); j++) {
                Double r = correlation(effects.get(champions.get(i)), effects.get(champions.get(j)));
                if (r != null && r >= SIMILAR_CORRELATION) {
                    similar.add(new Similar(champions.get(i), champions.get(j), r));
                }
            }
        }
        similar.sort(Comparator.comparingDouble(Similar::correlation).reversed());
        return similar;
    }

    static Double correlation(List<Double> a, List<Double> b) {
        List<double[]> pairs = new ArrayList<>();
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) != null && b.get(i) != null) {
                pairs.add(new double[] {a.get(i), b.get(i)});
            }
        }
        if (pairs.size() < MIN_COMMON_OPPONENTS) {
            return null;
        }
        double ma = pairs.stream().mapToDouble(p -> p[0]).average().orElse(0);
        double mb = pairs.stream().mapToDouble(p -> p[1]).average().orElse(0);
        double sab = 0;
        double saa = 0;
        double sbb = 0;
        for (double[] p : pairs) {
            sab += (p[0] - ma) * (p[1] - mb);
            saa += (p[0] - ma) * (p[0] - ma);
            sbb += (p[1] - mb) * (p[1] - mb);
        }
        return saa <= 0 || sbb <= 0 ? null : sab / Math.sqrt(saa * sbb);
    }

    /**
     * Anteil zufälliger Pools gleicher Größe, die schlechter abschneiden. Für zufällige Champions fehlen die Seiten (sie
     * zu laden wären Dutzende Abrufe), darum ein Modell: Jeder Effekt eines zufälligen Champions ist unabhängig
     * normalverteilt mit Mittel 0 und der Streuung der Effekte dieses Pools. Ein Pool aus Champions, die sich gegenseitig
     * ergänzen, liegt dann hoch; ein Pool aus ähnlichen Champions nahe der Mitte. Fester Startwert, damit gleiche Eingaben
     * gleiche Zahlen ergeben.
     */
    static Double percentile(Map<Integer, List<Double>> effects, List<Opponent> opponents, int topX, double score) {
        List<Double> all = effects.values().stream().flatMap(List::stream).filter(Objects::nonNull).toList();
        if (all.size() < MIN_COMMON_OPPONENTS || opponents.isEmpty()) {
            return null;
        }
        double mean = all.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double spread = Math.sqrt(all.stream().mapToDouble(v -> (v - mean) * (v - mean)).sum() / all.size());
        if (spread <= 0) {
            return null;
        }
        // Je Gegner so viele zufällige Antworten, wie der echte Pool Daten gegen ihn hat, und Gegner ohne Antwort wie in
        // score auslassen. Sonst hätten die Zufalls-Pools mehr Antworten als der echte Pool, und ein Champion ohne Daten
        // senkte das Perzentil. Bei vollständigen Daten zieht der Zufallsgenerator in derselben Reihenfolge wie zuvor.
        int[] answers = new int[opponents.size()];
        double weight = 0;
        for (int i = 0; i < opponents.size(); i++) {
            for (List<Double> row : effects.values()) {
                if (row.get(i) != null) {
                    answers[i]++;
                }
            }
            if (answers[i] > 0) {
                weight += opponents.get(i).pickRate();
            }
        }
        if (weight <= 0) {
            return null;
        }
        Random random = new Random(42);
        int worse = 0;
        double[] draws = new double[effects.size()];
        for (int pool = 0; pool < RANDOM_POOLS; pool++) {
            double total = 0;
            for (int i = 0; i < opponents.size(); i++) {
                int size = answers[i];
                if (size == 0) {
                    continue;
                }
                for (int k = 0; k < size; k++) {
                    draws[k] = random.nextGaussian() * spread;
                }
                Arrays.sort(draws, 0, size);
                double best = 0;
                int count = Math.min(topX, size);
                for (int k = 0; k < count; k++) {
                    best += draws[size - 1 - k];
                }
                total += opponents.get(i).pickRate() * best / count;
            }
            if (total / weight < score) {
                worse++;
            }
        }
        return (double) worse / RANDOM_POOLS;
    }
}
