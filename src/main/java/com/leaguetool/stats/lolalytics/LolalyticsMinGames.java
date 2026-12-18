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

    /**
     * Kombinationen nach einem ersten Item: Mindestanteil an den Spielen mit diesem Item. Darunter streuen die Winrates
     * um mehr als 4 Punkte (ab 2 % etwa 3, ab 10 % unter 2), gemessen an 211 gespeicherten Seiten.
     */
    static final double COMBO_SHARE = 0.02;

    /**
     * Zweite Items, die ihre Grenze nur hochgerechnet erreichen: so viele Spiele müssen gemessen sein. Mit 100 stand ein
     * Item mit 120 Spielen (Winrate auf 9 Punkte genau) auf dem ersten Platz.
     */
    static final int PROJECTED = 300;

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

    /** Kombinationen nach einem ersten Item: {@code max(100, 2 %)} der Spiele mit diesem Item. */
    public static int combos(int firstItemGames) {
        return of(firstItemGames, COMBO_SHARE);
    }

    private static int of(int championGames, double share) {
        return Math.max(ABSOLUTE, (int) Math.ceil(championGames * share));
    }
}
