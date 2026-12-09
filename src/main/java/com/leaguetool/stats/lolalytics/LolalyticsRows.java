package com.leaguetool.stats.lolalytics;

import com.leaguetool.stats.StatLine;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** Liest die Zeilen einer Champion-Seite: Schlüssel aus IDs und Zeilen zu {@link StatLine}s. */
final class LolalyticsRows {

    private LolalyticsRows() {
    }

    /** Einzelne ID wie {@code 3047}; leer bei unbekanntem Format. */
    static OptionalInt id(String key) {
        return key.matches("\\d+") ? OptionalInt.of(Integer.parseInt(key)) : OptionalInt.empty();
    }

    /**
     * {@code 3047_6692_6610} → IDs (Builds, Startitems, Spells).
     *
     * @throws NumberFormatException bei unbekanntem Format
     */
    static List<Integer> ids(String key) {
        return Arrays.stream(key.split("_")).map(Integer::valueOf).toList();
    }

    /** Zeile mit zurückgerechneten Siegen; leer, wenn die Werte nicht zusammenpassen. */
    static <K> Optional<StatLine<K>> line(K key, double winRate, int games, double pickRate) {
        try {
            return Optional.of(StatLine.ofWinRate(key, winRate, games, pickRate));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
