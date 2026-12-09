package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.model.Role;

import java.util.Map;

/**
 * Je Lane geeichte Werte für Counters und Blind-Pick. Echte Matchup-Effekte streuen je Lane verschieden stark (Top am
 * stärksten, siehe {@code DraftPriors}).
 *
 * @param counterDamping Spiele, bei denen die Bewertung eines Matchups nur noch halb zählt. Top: 0,25 / τ² mit
 *                       τ = 1,34 Prozentpunkten. Innerhalb eines Rang-Bereichs schätzt sich τ auf 1,67 (k ≈ 900);
 *                       Matchup-Effekte übertragen sich aber nur zum Teil auf andere Spiele (Rang-Bereich, Zeitraum),
 *                       darum stärker gedämpft. Wo die Effekte kleiner sind, braucht ein Wert mehr Spiele: Auf
 *                       disjunkten Spielen (alle bzw. Platin+ minus Emerald+) gewinnen Jungle, Bot und Support mit 2800
 *                       in der Korrelation, Mid mit 2000, siehe {@code docs/statistik-counters.md}.
 * @param stableBelow    Blind-Pick: Streuung darunter ist stabil (Prozentpunkte/100). Beide Grenzen sind das untere
 *                       und obere Drittel der rauschbereinigten Streuung, gemessen an 171 Champion-Seiten (Emerald+,
 *                       30 Tage, Nov. 2026)
 * @param polarizedAbove Blind-Pick: Streuung darüber ist polarisiert
 */
record LaneTuning(double counterDamping, double stableBelow, double polarizedAbove) {

    private static final Map<Role, LaneTuning> BY_ROLE = Map.of(
            Role.TOP, new LaneTuning(1400, 0.018, 0.023),
            Role.JUNGLE, new LaneTuning(2800, 0.012, 0.015),
            Role.MIDDLE, new LaneTuning(2000, 0.015, 0.021),
            Role.BOTTOM, new LaneTuning(2800, 0.0105, 0.0135),
            Role.UTILITY, new LaneTuning(2800, 0.0125, 0.015));
    /** Ohne erkannte Lane (Champion ohne Zeile in der Tierliste): gedämpft wie Top, mittlere Grenzen. */
    private static final LaneTuning UNKNOWN = new LaneTuning(1400, 0.014, 0.018);

    /** @param lane Lane wie in den URLs von Lolalytics */
    static LaneTuning of(String lane) {
        return LolalyticsClient.role(lane).map(BY_ROLE::get).orElse(UNKNOWN);
    }
}
