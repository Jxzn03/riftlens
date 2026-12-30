package com.leaguetool.summoner;

import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ParticipantIndexTest {

    @TempDir
    Path home;

    private void store(FileCache cache, String id, String... puuids) throws Exception {
        String players = String.join(",", java.util.Arrays.stream(puuids).map(p -> "{\"puuid\":\"" + p + "\"}").toList());
        MatchParticipants.store(cache, id, Json.MAPPER.readTree("{\"participants\":[" + players + "]}"));
    }

    @Test
    void findsEveryStoredMatchOfThePlayerAndFollowsTheFolder() throws Exception {
        FileCache cache = new FileCache(home);
        assertEquals(List.of(), ParticipantIndex.matches(cache, "a"), "ohne Ordner");
        store(cache, "EUW1_1", "a", "b");
        store(cache, "EUW1_2", "b", "c");
        assertEquals(List.of("EUW1_1"), ParticipantIndex.matches(cache, "a"));

        store(cache, "EUW1_3", "a");
        assertEquals(List.of("EUW1_1", "EUW1_3"), ParticipantIndex.matches(cache, "a").stream().sorted().toList());

        Files.delete(cache.pathFor(FileCache.GLOBAL, MatchParticipants.cacheKey("EUW1_1")));
        assertEquals(List.of("EUW1_3"), ParticipantIndex.matches(cache, "a"));
    }
}
