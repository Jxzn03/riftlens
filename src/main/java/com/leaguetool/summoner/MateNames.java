package com.leaguetool.summoner;

import com.leaguetool.data.riot.RiotAccount;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.data.riot.RiotApiException;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Fehlende Riot-IDs häufiger Mitspieler (aus dem alten Cache) über account-v1 nachtragen, höchstens wenige Aufrufe. */
final class MateNames {

    private static final int MAX_LOOKUPS = 10;
    /** Wie lange ein bei account-v1 nicht auflösbarer Mitspieler nicht erneut gefragt wird (Millisekunden). */
    static final long UNRESOLVED_MILLIS = 6L * 60 * 60 * 1000;
    private static final int MAX_UNRESOLVED = 500;
    /** Mitspieler-PUUID zu Ablaufzeitpunkt: nur im Speicher, nur um Abrufe zu sparen. */
    private static final ConcurrentMap<String, Long> UNRESOLVED = new ConcurrentHashMap<>();

    private MateNames() {
    }

    static void resolve(RiotApiClient api, SummonerHistory history, List<Integer> refs) throws IOException {
        int lookups = 0;
        for (int ref : refs) {
            SummonerHistory.Mate mate = history.mate(ref);
            if (!mate.name().isBlank() || lookups >= MAX_LOOKUPS || isUnresolved(mate.puuid())) {
                continue;
            }
            lookups++;
            try {
                RiotAccount account = api.accountByPuuid(mate.puuid());
                if (account.gameName().isBlank()) {
                    markUnresolved(mate.puuid());
                } else {
                    history.rename(ref, account.gameName(), account.tagLine());
                }
            } catch (RiotApiException e) {
                if (e.isAuthProblem()) {
                    throw e;
                }
                // Konto unbekannt (gelöscht, gesperrt): ohne Namen anzeigen und eine Zeit lang nicht erneut fragen.
                // Andere Fehler (Server, Rate-Limit) können vorübergehend sein und werden beim nächsten Mal wiederholt.
                if (e.isNotFound()) {
                    markUnresolved(mate.puuid());
                }
            }
        }
    }

    private static boolean isUnresolved(String puuid) {
        Long until = UNRESOLVED.get(puuid);
        if (until == null) {
            return false;
        }
        if (until <= System.currentTimeMillis()) {
            UNRESOLVED.remove(puuid, until);
            return false;
        }
        return true;
    }

    private static void markUnresolved(String puuid) {
        if (UNRESOLVED.size() >= MAX_UNRESOLVED) {
            long now = System.currentTimeMillis();
            UNRESOLVED.values().removeIf(until -> until <= now);
            if (UNRESOLVED.size() >= MAX_UNRESOLVED) {
                UNRESOLVED.clear();
            }
        }
        UNRESOLVED.put(puuid, System.currentTimeMillis() + UNRESOLVED_MILLIS);
    }

    /** Nur für Tests: vergessene Namenssuchen zurücksetzen. */
    static void forget() {
        UNRESOLVED.clear();
    }
}
