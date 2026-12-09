package com.leaguetool.stats.lolalytics;

import java.util.Comparator;
import java.util.List;

/**
 * Beste und schlechteste Zeilen einer Auswertung (Counters, Pairings). Bei wenigen Zeilen teilen sich beide Listen die
 * Zeilen, damit keine zugleich gut und schlecht ist.
 */
record BestWorst<T>(List<T> best, List<T> worst) {

    /**
     * @param score aufsteigende Sortierung; bei Gleichstand bleibt die Reihenfolge von {@code lines}
     * @param max   höchstens so viele Zeilen je Liste
     */
    static <T> BestWorst<T> of(List<T> lines, Comparator<T> score, int max) {
        return new BestWorst<>(
                lines.stream().sorted(score.reversed()).limit(Math.min(max, (lines.size() + 1) / 2)).toList(),
                lines.stream().sorted(score).limit(Math.min(max, lines.size() / 2)).toList());
    }
}
