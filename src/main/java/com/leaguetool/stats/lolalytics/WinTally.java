package com.leaguetool.stats.lolalytics;

/** Summiert Spiele und Siege mehrerer Zeilen; die Winrate ist damit nach Spielen gewichtet. */
final class WinTally {

    private long games;
    private double wins;

    void add(long games, double winRate) {
        this.games += games;
        wins += games * winRate;
    }

    void add(WinTally other) {
        games += other.games;
        wins += other.wins;
    }

    long games() {
        return games;
    }

    double wins() {
        return wins;
    }

    /** Nur bei {@code games() > 0} sinnvoll. */
    double winRate() {
        return wins / games;
    }

    boolean isEmpty() {
        return games == 0;
    }
}
