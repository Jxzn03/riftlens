package com.leaguetool.stats.lolalytics;

/** Dämpfung von Matchup- und Synergie-Effekten nach Spielzahl (Counters, Blind-Pick, Pairings). */
final class Shrinkage {

    private Shrinkage() {
    }

    /** {@code effect × n / (n + k)}: bei {@code k} Spielen zählt der Effekt halb, mit mehr Spielen fast ganz. */
    static double shrink(double effect, int games, double k) {
        return effect * games / (games + k);
    }
}
