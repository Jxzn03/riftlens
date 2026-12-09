package com.leaguetool.summoner;

import com.leaguetool.cache.FileCache;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiotIdIndexTest {

    @TempDir
    Path home;

    @Test
    void pinnedFavoritesStayInTheRiotIdIndex() {
        FileCache cache = new FileCache(home.resolve("cache"));
        RiotIdIndex.put(cache, "euw1", "Freund", "EUW", "fav", 0);
        List<String> known = RiotIdIndex.pin(cache, List.of(new SummonerFavorites.Favorite("euw1", "freund", "euw"),
                new SummonerFavorites.Favorite("euw1", "Neu", "EUW")));
        assertEquals(List.of("fav"), known);
        RiotIdIndex.put(cache, "euw1", "Freund", "EUW", "fav", 1); // erneute Abfrage behält die Markierung
        for (int i = 0; i < RiotIdIndex.MAX_ENTRIES + 20; i++) {
            RiotIdIndex.put(cache, "euw1", "Spieler" + i, "EUW", "p" + i, 10 + i);
        }
        assertEquals("fav", RiotIdIndex.puuid(cache, "euw1", "Freund", "EUW").orElseThrow());
        assertTrue(RiotIdIndex.puuid(cache, "euw1", "Spieler0", "EUW").isEmpty());

        RiotIdIndex.pin(cache, List.of()); // kein Favorit mehr: fällt wieder als ältester heraus
        RiotIdIndex.put(cache, "euw1", "Letzter", "EUW", "last", 10_000);
        assertTrue(RiotIdIndex.puuid(cache, "euw1", "Freund", "EUW").isEmpty());
    }
}
