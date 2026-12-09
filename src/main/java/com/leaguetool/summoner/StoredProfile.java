package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Profil der letzten Abfrage, gespeichert in der {@link SummonerHistory}: damit lässt sich ein Summoner ohne Riot-Aufruf
 * zeigen (Rate-Limit, Abbruch) und die Riot-ID eines Teilnehmers ohne account-v1 finden.
 *
 * @param icon Nummer des Profil-Icons
 * @param at   Zeitpunkt der Abfrage (Millisekunden); 0 bei Dateien, die ihn noch nicht kennen
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record StoredProfile(String name, String tag, int level, int icon, long at, List<RankedEntry> ranked,
                            List<Mastery> mastery) {

    public StoredProfile {
        name = name == null ? "" : name;
        tag = tag == null ? "" : tag;
        ranked = ranked == null ? List.of() : List.copyOf(ranked);
        mastery = mastery == null ? List.of() : List.copyOf(mastery);
    }
}
