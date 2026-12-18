package com.leaguetool.stats;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Dieselben Statistik-Zeilen in zwei Sortierungen.
 *
 * @param mostFrequent alle Zeilen, häufigste zuerst ({@link StatLine#mostFrequent})
 * @param best         nur Zeilen mit mindestens {@code minGames} Spielen, höchste Bayes-Untergrenze zuerst
 *                     ({@link BayesScore#best})
 * @param minGames     Mindest-Stichprobe für {@code best}
 */
public record StatRanking<K>(List<StatLine<K>> mostFrequent, List<StatLine<K>> best, int minGames) {

    public StatRanking {
        mostFrequent = List.copyOf(mostFrequent);
        best = List.copyOf(best);
    }

    public static <K> StatRanking<K> of(Collection<StatLine<K>> lines, int minGames) {
        return new StatRanking<>(StatLine.mostFrequent(lines), BayesScore.best(lines, minGames), minGames);
    }

    /**
     * Wie {@link #of(Collection, int)}, aber Ausreißer (z. B. Builds mit Snowballing-Item) stehen in {@code best} hinter
     * allen übrigen und verschieben den Bayes-Prior der übrigen Zeilen nicht.
     */
    public static <K> StatRanking<K> of(Collection<StatLine<K>> lines, int minGames, Predicate<K> outlier) {
        Map<Boolean, List<StatLine<K>>> groups = lines.stream()
                .collect(Collectors.partitioningBy(line -> outlier.test(line.key())));
        List<StatLine<K>> best = new ArrayList<>(BayesScore.best(groups.get(false), minGames));
        best.addAll(BayesScore.best(groups.get(true), minGames));
        return new StatRanking<>(StatLine.mostFrequent(lines), best, minGames);
    }

    /** Häufigste Zeile. */
    public Optional<StatLine<K>> top() {
        return mostFrequent.isEmpty() ? Optional.empty() : Optional.of(mostFrequent.get(0));
    }

    /** Beste Zeile nach Bayes-Untergrenze (mit Mindest-Stichprobe). */
    public Optional<StatLine<K>> topBest() {
        return best.isEmpty() ? Optional.empty() : Optional.of(best.get(0));
    }

    /** Die beste Zeile; erreicht keine die Mindest-Stichprobe, die häufigste. */
    public Optional<StatLine<K>> preferred() {
        return topBest().or(this::top);
    }
}
