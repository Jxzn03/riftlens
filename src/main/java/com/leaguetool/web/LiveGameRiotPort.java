package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.riot.LeagueEntry;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.summoner.ChampionStats;
import com.leaguetool.summoner.LiveGame;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/** Betriebsadapter für {@link LiveGame}: Spiel, Ränge und Bilanz über den Riot-Client der Plattform. */
final class LiveGameRiotPort implements LiveGame.Riot {

    private final RiotApiClient client;

    LiveGameRiotPort(RiotApiClient client) {
        this.client = client;
    }

    @Override
    public Optional<JsonNode> activeGame(String puuid) throws IOException {
        return client.activeGame(puuid);
    }

    @Override
    public List<LeagueEntry> leagueEntries(String puuid) throws IOException {
        return client.leagueEntriesByPuuid(puuid);
    }

    @Override
    public ChampionStats recentStats(String puuid, int champion, int queue) throws IOException {
        return ChampionStats.recent(client, puuid, champion, queue);
    }
}
