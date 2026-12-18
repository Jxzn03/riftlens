package com.leaguetool.stats;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Was eine Box der Match-Statistik aus einer {@link StatRanking} zeigt: die besten Einträge, ohne einen über der
 * Mindest-Stichprobe die häufigsten, und darunter den meistgespielten.
 *
 * @param best       {@code false}, wenn keine Zeile die Mindest-Stichprobe erreicht und die häufigsten gezeigt werden
 * @param rows       angezeigte Zeilen in Anzeige-Reihenfolge
 * @param mostPlayed meistgespielter Eintrag unabhängig von der Winrate; leer ohne Zeilen
 * @param minGames   Mindest-Stichprobe der Rangliste
 */
public record RankingBox<K>(boolean best, List<Row<K>> rows, Optional<Row<K>> mostPlayed, int minGames) {

    /**
     * @param belowMin füllt einen freien Platz, obwohl unter der Mindest-Stichprobe; die Oberfläche graut die Zeile aus
     * @param snowball enthält ein Snowballing-Item; die Oberfläche graut die Zeile aus und zeigt einen Hinweis
     */
    public record Row<K>(StatLine<K> line, boolean belowMin, boolean snowball) {
    }

    public RankingBox {
        rows = List.copyOf(rows);
    }

    /** Beste Zeilen in der Reihenfolge der Rangliste, ohne Snowballing-Markierung. */
    public static <K> RankingBox<K> of(StatRanking<K> ranking, int limit, boolean fill) {
        return of(ranking, ranking.best(), limit, fill, key -> false);
    }

    /**
     * Graut alle Zeilen aus, wenn keine die Mindest-Stichprobe erreicht. Für Boxen mit oft nur einer Handvoll Spiele
     * (Kombinationen nach einem ersten Item), deren Winrates sonst wie belastbare Werte aussähen.
     */
    public RankingBox<K> dimmedWithoutBest() {
        return best ? this : new RankingBox<>(false, rows.stream().map(RankingBox::dimmed).toList(),
                mostPlayed.map(RankingBox::dimmed), minGames);
    }

    private static <K> Row<K> dimmed(Row<K> row) {
        return new Row<>(row.line(), true, row.snowball());
    }

    /**
     * @param order    die Zeilen aus {@link StatRanking#best} in Anzeige-Reihenfolge
     * @param limit    höchstens so viele Zeilen
     * @param fill     füllt freie Plätze hinter den besten mit den häufigsten Einträgen unter der Mindest-Stichprobe auf
     * @param snowball erkennt Schlüssel mit Snowballing-Item
     */
    public static <K> RankingBox<K> of(StatRanking<K> ranking, List<StatLine<K>> order, int limit, boolean fill,
                                       Predicate<K> snowball) {
        boolean best = !ranking.best().isEmpty();
        List<StatLine<K>> lines = best ? order : ranking.mostFrequent();
        List<Row<K>> rows = new ArrayList<>(lines.stream().limit(limit)
                .map(line -> new Row<>(line, false, snowball.test(line.key()))).toList());
        if (fill && best) {
            Set<K> listed = lines.stream().map(StatLine::key).collect(Collectors.toSet());
            ranking.mostFrequent().stream()
                    .filter(line -> line.games() > 0 && !listed.contains(line.key()))
                    .limit(Math.max(0, limit - rows.size()))
                    .forEach(line -> rows.add(new Row<>(line, true, snowball.test(line.key()))));
        }
        return new RankingBox<>(best, rows,
                ranking.top().map(line -> new Row<>(line, false, snowball.test(line.key()))), ranking.minGames());
    }
}
