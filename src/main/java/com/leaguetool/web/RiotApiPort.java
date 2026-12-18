package com.leaguetool.web;

import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.summoner.Mastery;
import com.leaguetool.summoner.OwnAccountBook;
import com.leaguetool.summoner.RankedEntry;

import java.io.IOException;
import java.util.function.Function;

/** Betriebsadapter für {@link OwnAccountBook}: ruft Ränge und Meisterschaft über den Riot-Client der Plattform ab. */
final class RiotApiPort implements OwnAccountBook.RiotPort {

    private final Function<String, RiotApiClient> clients;

    /** @param clients Client je Plattform-ID (alle teilen sich den Rate-Limiter) */
    RiotApiPort(Function<String, RiotApiClient> clients) {
        this.clients = clients;
    }

    @Override
    public long nanosUntilAvailable(String platformId, int requests) {
        return clients.apply(platformId).nanosUntilAvailable(requests);
    }

    @Override
    public Fetched fetch(String platformId, String puuid) throws FetchFailed {
        RiotApiClient client = clients.apply(platformId);
        try {
            return new Fetched(RankedEntry.ranked(client.leagueEntriesByPuuid(puuid)),
                    Mastery.of(client.championMasteries(puuid)));
        } catch (IOException | RuntimeException e) {
            // Meldung unverändert: Sie erscheint wörtlich im Hinweis der Übersicht.
            throw new FetchFailed(e.getMessage(), e instanceof RiotApiException r && r.isAuthProblem());
        }
    }
}
