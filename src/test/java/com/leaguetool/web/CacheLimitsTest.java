package com.leaguetool.web;

import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.MatchTimeline;
import com.leaguetool.summoner.RiotIdIndex;
import com.leaguetool.summoner.SummonerHistory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CacheLimitsTest {

    @TempDir
    Path home;

    @Test
    void everyGrowingGlobalFolderHasALimit() {
        List<String> dirs = CachePruning.GLOBAL_LIMITS.stream().map(FileCache.Limit::dir).toList();
        assertTrue(dirs.containsAll(List.of(MatchParticipants.DIR, MatchTimeline.DIR, "riot/history", "riot/match",
                "lolalytics", "img", "wiki")));
        CachePruning.GLOBAL_LIMITS.forEach(l -> assertTrue(l.maxFiles() > 0 && l.maxBytes() > 0, l.dir()));
    }

    @Test
    void oldestTimelinesAreRemovedAboveTheLimit() throws Exception {
        AppSettings settings = AppSettings.load(home);
        FileCache cache = new FileCache(home.resolve("cache"));
        Instant base = Instant.parse("2026-12-01T00:00:00Z");
        for (int i = 0; i < 502; i++) {
            Path p = cache.writeBytes(FileCache.GLOBAL, MatchTimeline.cacheKey("EUW1_" + i), new byte[10]);
            Files.setLastModifiedTime(p, FileTime.from(base.plusSeconds(i)));
        }

        CachePruning.pruneGlobal(cache, settings);

        assertEquals(500, cache.list(FileCache.GLOBAL, MatchTimeline.DIR).size());
        assertFalse(cache.contains(FileCache.GLOBAL, MatchTimeline.cacheKey("EUW1_1")));
        assertTrue(cache.contains(FileCache.GLOBAL, MatchTimeline.cacheKey("EUW1_2")));
    }

    @Test
    void historiesOfOwnAccountsSurviveTheLimit() throws Exception {
        AppSettings settings = AppSettings.load(home);
        settings.setOwnAccounts(List.of(new AppSettings.OwnAccount("Ich#EUW", "euw1", "own")));
        FileCache cache = new FileCache(home.resolve("cache"));
        Instant base = Instant.parse("2026-12-01T00:00:00Z");
        int players = 45;
        for (int i = 0; i < players; i++) {
            Path p = cache.writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey("p" + i), new byte[10]);
            Files.setLastModifiedTime(p, FileTime.from(base.plusSeconds(100 + i)));
        }
        Path own = cache.writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey("own"), new byte[10]);
        Files.setLastModifiedTime(own, FileTime.from(base));

        CachePruning.pruneGlobal(cache, settings);

        assertTrue(cache.contains(FileCache.GLOBAL, SummonerHistory.cacheKey("own")), "eigenes Konto bleibt, auch wenn es das älteste ist");
        assertTrue(cache.contains(FileCache.GLOBAL, SummonerHistory.cacheKey("p44")));
        assertFalse(cache.contains(FileCache.GLOBAL, SummonerHistory.cacheKey("p0")));
        assertEquals(40, cache.list(FileCache.GLOBAL, "riot/history").size() - 1);
    }

    @Test
    void historiesOfSummonerFavoritesSurviveTheLimit() throws Exception {
        AppSettings settings = AppSettings.load(home);
        Files.createDirectories(settings.uiStateFile().getParent());
        Files.writeString(settings.uiStateFile(), """
                {"summonerFavorites":[{"riotId":"Freund#EUW","platform":"euw1"},{"riotId":"Unbekannt#EUW","platform":"euw1"},{"riotId":"kaputt","platform":"euw1"}]}""");
        FileCache cache = new FileCache(home.resolve("cache"));
        Instant base = Instant.parse("2026-12-01T00:00:00Z");
        RiotIdIndex.put(cache, "euw1", "freund", "euw", "fav", base.toEpochMilli());
        for (int i = 0; i < 45; i++) {
            Path p = cache.writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey("p" + i), new byte[10]);
            Files.setLastModifiedTime(p, FileTime.from(base.plusSeconds(100 + i)));
        }
        Path fav = cache.writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey("fav"), new byte[10]);
        Files.setLastModifiedTime(fav, FileTime.from(base));

        CachePruning.pruneGlobal(cache, settings);

        assertTrue(cache.contains(FileCache.GLOBAL, SummonerHistory.cacheKey("fav")), "Favorit bleibt, auch wenn er der älteste ist");
        assertFalse(cache.contains(FileCache.GLOBAL, SummonerHistory.cacheKey("p0")));
        assertEquals(40, cache.list(FileCache.GLOBAL, "riot/history").size() - 1);
    }
}
