package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.riot.RiotAccount;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.summoner.MatchDetails;
import com.leaguetool.summoner.SummonerLookup;

import java.io.IOException;

/** Betriebsadapter für {@link MatchDetails}: ruft Match, Timeline und Konto über den Riot-Client der Match-Plattform ab. */
final class MatchRiotPort implements MatchDetails.Riot {

    private final RiotApiClient client;

    MatchRiotPort(RiotApiClient client) {
        this.client = client;
    }

    @Override
    public boolean throttled(int requests) {
        return client.nanosUntilAvailable(requests) >= SummonerLookup.RATE_LIMIT_NOTICE_SECONDS * 1_000_000_000L;
    }

    @Override
    public JsonNode match(String id, boolean retry) throws IOException {
        return client.match(id, retry);
    }

    @Override
    public JsonNode timeline(String id, boolean retry) throws IOException {
        return client.matchTimeline(id, retry);
    }

    @Override
    public RiotAccount accountByPuuid(String puuid) throws IOException {
        return client.accountByPuuid(puuid);
    }
}
