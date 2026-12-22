package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.riot.LeagueEntry;
import com.leaguetool.data.riot.Platform;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiveGameTest {

    private static final String GAME = """
            {"gameId":5,"gameQueueConfigId":440,"gameMode":"CLASSIC","gameStartTime":7,"gameLength":60,
             "participants":[
              {"puuid":"me","teamId":100,"championId":103,"riotId":"Ich#EUW","spell1Id":4,"spell2Id":14},
              {"puuid":"","bot":true,"teamId":100,"championId":1,"riotId":"Annie Bot","spell1Id":4,"spell2Id":7}],
             "bannedChampions":[{"championId":157,"teamId":100},{"championId":-1,"teamId":100}]}""";

    @TempDir
    Path tmp;

    /** Attrappe: merkt sich die Ranglisten-Abrufe. */
    private static final class FakeRiot implements LiveGame.Riot {
        private final String game;
        final List<String> ranked = new ArrayList<>();

        FakeRiot(String game) {
            this.game = game;
        }

        @Override
        public Optional<JsonNode> activeGame(String puuid) throws IOException {
            return game == null ? Optional.empty() : Optional.of(Json.MAPPER.readTree(game));
        }

        @Override
        public List<LeagueEntry> leagueEntries(String puuid) {
            ranked.add(puuid);
            return List.of();
        }

        @Override
        public ChampionStats recentStats(String puuid, int champion, int queue) {
            return new ChampionStats(champion == 103 && queue == 440 ? 3 : 0, 2, 20, 11);
        }
    }

    @Test
    void botsHaveNoPuuidAndNoRankAndOwnAccountsBringTheirStoredRecord() throws IOException {
        FakeRiot riot = new FakeRiot(GAME);

        LiveGame.Snapshot snapshot = LiveGame.load(riot, new FileCache(tmp), Platform.EUW1, "me", "Ich#EUW",
                "me"::equals).orElseThrow();

        assertEquals(List.of("me"), riot.ranked);
        assertEquals(List.of("me", ""), snapshot.session().puuids());
        assertEquals(1, snapshot.view().teams().size(), "nur Team 100");
        LiveGame.Team blue = snapshot.view().teams().get(0);
        assertEquals("blue", blue.side());
        assertEquals(List.of(157), blue.bans(), "Ban -1 zählt nicht");
        LiveGame.Player me = blue.players().get(0);
        assertTrue(me.self());
        assertEquals("Ich", me.name());
        assertEquals("EUW", me.tag());
        assertEquals(new LiveGame.OwnStats(0, 0, "history", "Flex"), me.champion());
        LiveGame.Player bot = blue.players().get(1);
        assertTrue(bot.bot());
        assertFalse(bot.self());
        assertEquals("Annie Bot", bot.name());
        assertEquals("", bot.tag());
        assertNull(bot.champion());
        String json = Json.MAPPER.writeValueAsString(snapshot.view());
        assertFalse(json.contains("\"me\""), "PUUIDs gehen nicht an die Oberfläche");
        assertTrue(json.contains("\"solo\":null"));

        assertEquals(new LiveGame.ChampionRecord(0, 3, 2, 20, 11, "recent", "Flex"),
                LiveGame.championRecord(riot, snapshot.session(), 0));
    }

    @Test
    void withoutARunningGameThereIsNoSnapshot() throws IOException {
        assertTrue(LiveGame.load(new FakeRiot(null), new FileCache(tmp), Platform.EUW1, "me", "Ich#EUW", p -> false)
                .isEmpty());
    }
}
