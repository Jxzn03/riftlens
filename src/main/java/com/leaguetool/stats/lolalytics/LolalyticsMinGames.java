package com.leaguetool.stats.lolalytics;

/**
 * Mindest-Stichproben für Lolalytics-Auswertungen (Report, Counters, Pairing, Pool-Analyse), an einer Stelle, damit
 * Champions-Tab und Pool-Analyse dieselben Grenzen nutzen.
 */
public final class LolalyticsMinGames {

    /** Untergrenze aller Listen, auch für Champions mit wenigen Spielen. */
    public static final int ABSOLUTE = 100;
    /**
     * Mindestanteil an den Spielen des Champions für Ranglisten und Blind-Pick. Die Bayes-Untergrenze allein reicht bei
     * Millionen Spielen nicht: Sonst stehen Nischen-Builds oben, die nur in ohnehin gewonnenen Spielen entstehen.
     */
    static final double SHARE = 0.01;
    /**
     * Mindestanteil je Matchup (Counters) und Pairing: Ein Gegner oder Mitspieler mit Pickrate p auf seiner Lane steht
     * nur in etwa p / 2 der Spiele des Champions; 0,5 % entspricht also rund 1 % Pickrate auf der Rolle (1 % hätte z. B.
     * Sion Jungle mit 17,5 % seiner Spiele dort oder Ryze gegen Ahri ausgeschlossen). Auf disjunkten Spielen leicht
     * besser als 1 %, Off-Role-Picks bleiben selten.
     */
    static final double MATCHUP_SHARE = 0.005;

    private LolalyticsMinGames() {
    }

    /** Ranglisten des Reports und Blind-Pick (Einstufung darauf geeicht): {@code max(100, 1 %)}. */
    public static int rankings(int championGames) {
        return of(championGames, SHARE);
    }

    /** Matchups (Counters) und Pairings: {@code max(100, 0,5 %)}. */
    public static int matchups(int championGames) {
        return of(championGames, MATCHUP_SHARE);
    }

    private static int of(int championGames, double share) {
        return Math.max(ABSOLUTE, (int) Math.ceil(championGames * share));
    }
}
