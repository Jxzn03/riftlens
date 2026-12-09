package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.data.riot.RiotApiException;

import java.io.IOException;

/**
 * Bilanz eines Spielers mit einem Champion in einer Queue.
 *
 * @param games      Spiele mit dem Champion
 * @param wins       davon Siege
 * @param recent     alle gewerteten Spiele der Auswahl (ohne Remakes)
 * @param recentWins davon Siege
 */
public record ChampionStats(int games, int wins, int recent, int recentWins) {

    /** So viele letzte Spiele zählt {@link #recent(RiotApiClient, String, int, int)}. */
    public static final int RECENT_MATCHES = 20;

    /**
     * Die letzten {@value #RECENT_MATCHES} Spiele der Queue (ein Aufruf je Spiel). Kennt Riot ein Match nicht mehr (404),
     * wird es übersprungen; das Ergebnis kommt dann aus den übrigen.
     */
    public static ChampionStats recent(RiotApiClient api, String puuid, int champion, int queue) throws IOException {
        ChampionStats stats = new ChampionStats(0, 0, 0, 0);
        for (String id : api.matchIdsByPuuid(puuid, queue, 0, RECENT_MATCHES)) {
            JsonNode info;
            try {
                info = api.match(id).path("info");
            } catch (RiotApiException e) {
                if (e.isNotFound()) {
                    continue;
                }
                throw e;
            }
            for (JsonNode p : info.path("participants")) {
                if (puuid.equals(p.path("puuid").asText()) && !MatchRow.isRemake(info, p)) {
                    stats = stats.plus(p.path("championId").asInt() == champion, p.path("win").asBoolean());
                }
            }
        }
        return stats;
    }

    /** Alle gespeicherten Spiele der Queue (ohne Abruf). */
    public static ChampionStats stored(SummonerHistory history, int champion, int queue) {
        ChampionStats stats = new ChampionStats(0, 0, 0, 0);
        for (MatchRow m : MatchOverview.rows(history)) {
            if (m.queueId() == queue && !m.remake()) {
                stats = stats.plus(m.championKey() == champion, m.win());
            }
        }
        return stats;
    }

    private ChampionStats plus(boolean withChampion, boolean win) {
        return new ChampionStats(games + (withChampion ? 1 : 0), wins + (withChampion && win ? 1 : 0),
                recent + 1, recentWins + (win ? 1 : 0));
    }
}
