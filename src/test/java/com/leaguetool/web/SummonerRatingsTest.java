package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.RiotIdIndex;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Gespeicherte Wertungen für Match-Zeile und Kachel „Ø Wertung“. */
class SummonerRatingsTest {

    @TempDir
    Path home;

    @Test
    void scoresOnlyTheViewedPlayerFromStoredMatches() throws IOException {
        FileCache cache = new FileCache(home);
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameDuration", 1800)
                .put("gameEndTimestamp", 1_700_000_000_000L); // ohne Endzeit wären es Millisekunden
        ArrayNode participants = info.putArray("participants");
        for (int i = 0; i < 10; i++) {
            participants.addObject().put("puuid", "p" + i).put("teamId", i < 5 ? 100 : 200).put("championId", i + 1)
                    .put("kills", i).put("deaths", 3).put("assists", 4);
        }
        cache.writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey("EUW1_1"), Json.gzip(MatchParticipants.compact(info)));
        JsonNode request = Json.MAPPER.readTree("""
                {"matches":[{"id":"EUW1_1","champion":3},{"id":"EUW1_2","champion":3},{"id":"../x","champion":3}]}""");

        JsonNode scores = Json.MAPPER.valueToTree(SummonerRatings.ratings(cache, request, Set.of("p2"), Set.of()))
                .path("ratings");

        assertEquals(1, scores.size());
        assertTrue(scores.path("EUW1_1:3").path("score").asDouble() > 0);
        assertEquals(7, scores.path("EUW1_1:3").path("steps").path("points").size());
        assertEquals(0, scores.path("EUW1_1:3").path("steps").path("checks").size(), "Kennzahlen nur im aufgeklappten Match");
    }

    @Test
    void afkMatchesAreListedWithoutARating() throws IOException {
        FileCache cache = new FileCache(home);
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameDuration", 1800)
                .put("gameEndTimestamp", 1_700_000_000_000L);
        ArrayNode participants = info.putArray("participants");
        for (int i = 0; i < 10; i++) {
            participants.addObject().put("puuid", "p" + i).put("teamId", i < 5 ? 100 : 200).put("championId", i + 1)
                    .put("kills", i).put("deaths", 3).put("assists", 4)
                    .putObject("challenges").put("hadAfkTeammate", i < 5 && i != 2 ? 1 : 0);
        }
        cache.writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey("EUW1_1"), Json.gzip(MatchParticipants.compact(info)));
        JsonNode request = Json.MAPPER.readTree("{\"matches\":[{\"id\":\"EUW1_1\",\"champion\":3}]}");

        JsonNode answer = Json.MAPPER.valueToTree(SummonerRatings.ratings(cache, request, Set.of("p2"), Set.of()));

        assertEquals(0, answer.path("ratings").size());
        assertEquals("EUW1_1:3", answer.path("afk").path(0).asText());
    }

    @Test
    void profileComesFromTheRequestNotFromTheLastLookup() throws IOException {
        FileCache cache = new FileCache(home);
        RiotIdIndex.put(cache, "euw1", "Spieler", "EUW", "p2", 0);
        Set<String> own = Set.of("own");
        Set<String> last = Set.of("other");

        assertEquals(Set.of("p2"), SummonerRatings.profile(cache,
                Json.MAPPER.readTree("{\"riotId\":\"spieler#euw\",\"platform\":\"euw1\"}"), own, last));
        assertEquals(own, SummonerRatings.profile(cache, Json.MAPPER.readTree("{\"combined\":true}"), own, last));
        assertEquals(last, SummonerRatings.profile(cache,
                Json.MAPPER.readTree("{\"riotId\":\"Fremd#EUW\",\"platform\":\"euw1\"}"), own, last));
    }
}
