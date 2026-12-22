package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.riot.RiotAccount;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Die Match-Ansicht an ihrer Schnittstelle: echter Cache im Temp-Ordner, Riot nur als Attrappe, nie live. */
class MatchDetailsTest {

    private static final String ID = "EUW1_1";
    private static final String PLATFORM = "euw1";
    private static final String MATCH_GONE = "Riot kennt dieses Match nicht mehr.";
    private static final String PLAYER_GONE = "Riot kennt diesen Spieler nicht mehr.";
    private static final String NO_TIMELINE = "Riot hat für dieses Match keine Timeline.";

    @TempDir
    Path home;

    private FileCache cache;
    private final FakeRiot riot = new FakeRiot();

    private FileCache cache() {
        if (cache == null) {
            cache = new FileCache(home);
        }
        return cache;
    }

    private MatchDetails details() {
        return MatchDetails.of(cache(), PLATFORM, riot);
    }

    private MatchDetails withoutRiot() {
        return MatchDetails.of(cache(), PLATFORM, null);
    }

    // ------------------------------------------------------------------ Attrappe und Hilfen

    /** Riot als Attrappe: feste Antworten oder Fehler, dazu das Protokoll der Aufrufe. */
    private static final class FakeRiot implements MatchDetails.Riot {
        boolean throttled;
        JsonNode match;
        JsonNode timeline;
        RiotAccount account;
        IOException matchFailure;
        IOException timelineFailure;
        IOException accountFailure;
        final List<String> calls = new ArrayList<>();
        /** {@code retry} der letzten Anfrage nach Match oder Timeline. */
        Boolean retry;

        @Override
        public boolean throttled(int requests) {
            calls.add("throttled:" + requests);
            return throttled;
        }

        @Override
        public JsonNode match(String id, boolean retry) throws IOException {
            this.retry = retry;
            calls.add("match:" + id);
            if (matchFailure != null) {
                throw matchFailure;
            }
            return match;
        }

        @Override
        public JsonNode timeline(String id, boolean retry) throws IOException {
            this.retry = retry;
            calls.add("timeline:" + id);
            if (timelineFailure != null) {
                throw timelineFailure;
            }
            return timeline;
        }

        @Override
        public RiotAccount accountByPuuid(String puuid) throws IOException {
            calls.add("account:" + puuid);
            if (accountFailure != null) {
                throw accountFailure;
            }
            return account;
        }

        /** Aufrufe an Riot ohne die Frage nach dem Rate-Limit. */
        List<String> requests() {
            return calls.stream().filter(c -> !c.startsWith("throttled")).toList();
        }
    }

    /** Slot 0 und 1 sind Spieler, Slot 2 ein KI-Spieler. */
    private static ObjectNode info() {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameDuration", 1800);
        ArrayNode participants = info.putArray("participants");
        participants.addObject().put("puuid", "p0").put("teamId", 100).put("riotIdGameName", "Alt").put("riotIdTagline", "EUW")
                .put("physicalDamageDealtToChampions", 7);
        participants.addObject().put("puuid", "p1").put("teamId", 200);
        participants.addObject().put("puuid", "BOT").put("teamId", 200);
        return info;
    }

    private static ObjectNode matchBody() {
        ObjectNode body = Json.MAPPER.createObjectNode();
        body.set("info", info());
        return body;
    }

    private static ObjectNode timelineBody() {
        return (ObjectNode) Json.tree("""
                {"metadata":{"participants":["p0"]},"info":{"participants":[{"participantId":1,"puuid":"p0"}],
                 "frames":[{"timestamp":0,"participantFrames":{"1":{"totalGold":500}},"events":[]}]}}""");
    }

    private void storeParticipants(int version) throws IOException {
        ObjectNode stored = MatchParticipants.compact(info()).put("v", version);
        if (version == 1) {
            stored.path("players").forEach(p -> ((ObjectNode) p).remove("adv"));
        }
        cache().writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey(ID), com.leaguetool.util.Json.gzip(stored));
    }

    private boolean storedIsDetailed() {
        return MatchParticipants.isDetailed(MatchParticipants.read(cache(), ID).orElseThrow());
    }

    private static RiotApiException riotStatus(int status) {
        return new RiotApiException(status, "HTTP " + status);
    }

    private MatchParticipants.View expand(MatchDetails details) throws IOException {
        return details.participants(ID, Set.of(), Set.of(), true, () -> false);
    }

    /** Setzt die Änderungszeit der Datei weit zurück, damit {@code touch} sichtbar wird. */
    private Path age(String key) throws IOException {
        Path file = cache().file(FileCache.GLOBAL, key).orElseThrow();
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_000_000L));
        return file;
    }

    // ------------------------------------------------------------------ Teilnehmer

    @Test
    void storedParticipantsAnswerWithoutRiotAndCountAsUsed() throws Exception {
        storeParticipants(2);
        Path file = age(MatchParticipants.cacheKey(ID));

        MatchParticipants.View view = expand(details());

        assertEquals(ID, view.id());
        assertEquals(3, view.teams().stream().mapToInt(t -> t.players().size()).sum());
        assertEquals(List.of(), riot.calls);
        assertTrue(Files.getLastModifiedTime(file).toMillis() > 1_000_000L, "touch");
        // Auch ohne eingerichtete Riot-API.
        assertEquals(view, expand(withoutRiot()));
    }

    @Test
    void viewedAndOwnAccountsAreMarked() throws Exception {
        storeParticipants(2);

        MatchParticipants.View view = details().participants(ID, Set.of("p0"), Set.of("p1"), false, () -> false);

        List<MatchParticipants.Player> players = view.teams().stream().flatMap(t -> t.players().stream()).toList();
        assertTrue(players.get(0).self());
        assertFalse(players.get(0).own());
        assertTrue(players.get(1).own());
    }

    @Test
    void missingParticipantsAreFetchedOnceAndStored() throws Exception {
        riot.match = matchBody();

        MatchParticipants.View view = expand(details());

        assertTrue(view.detailed());
        assertEquals(7, view.teams().get(0).players().get(0).adv().damagePhysical());
        assertTrue(storedIsDetailed());
        assertEquals(List.of("match:" + ID), riot.requests());
        // Beim zweiten Mal kommt es aus dem Cache.
        expand(details());
        assertEquals(List.of("match:" + ID), riot.requests());
    }

    /** Ein bewertbares Ranked-Spiel 5 gegen 5; in der Timeline hat Platz n nach 15 Minuten 5000 + 100 n Gold. */
    private void storeRatedMatch(String id) throws IOException {
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameMode", "CLASSIC").put("gameDuration", 1800)
                .put("gameEndTimestamp", 1_700_000_000_000L);
        ArrayNode participants = info.putArray("participants");
        ObjectNode frames = Json.MAPPER.createObjectNode();
        ArrayNode list = frames.putObject("info").putArray("frames");
        List.of(0, 900_020, 1_800_000).forEach(t -> list.addObject().put("timestamp", t).putObject("participantFrames"));
        for (int i = 0; i < 10; i++) {
            participants.addObject().put("puuid", "p" + i).put("teamId", i < 5 ? 100 : 200).put("win", i < 5)
                    .put("teamPosition", List.of("TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY").get(i % 5))
                    .put("kills", 3).put("deaths", 3).put("assists", 3).put("goldEarned", 10_000);
            for (int f = 0; f < 3; f++) {
                ((ObjectNode) list.get(f).path("participantFrames")).putObject(String.valueOf(i + 1))
                        .put("totalGold", f == 0 ? 500 : f == 1 ? 5_000 + 100 * i : 10_000);
            }
        }
        riot.timeline = frames;
        cache().writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey(id), com.leaguetool.util.Json.gzip(MatchParticipants.compact(info)));
    }

    private Optional<MatchMoments> moments(int slot) {
        return MatchMoments.stored(cache(), ID, Set.of("p" + slot), 0);
    }

    @Test
    void momentsForTheRecordsAreStoredWithTheParticipants() throws Exception {
        storeRatedMatch(ID);
        details().participants(ID, Set.of(), Set.of(), false, () -> false);
        assertEquals(List.of(), riot.calls, "nur beim Aufklappen");
        assertEquals(Optional.empty(), moments(1), "ohne Timeline");
        ArrayNode events = ((ObjectNode) riot.timeline.path("info").path("frames").get(2)).putArray("events");
        for (int t : new int[]{143, 599, 600, 1_199, 1_200}) {
            events.addObject().put("type", "CHAMPION_KILL").put("timestamp", t * 1000L).put("killerId", 2).put("victimId", 7);
        }
        events.addObject().put("type", "ELITE_MONSTER_KILL").put("timestamp", 346_593).put("killerId", 1).put("killerTeamId", 100)
                .put("monsterType", "DRAGON").put("monsterSubType", "FIRE_DRAGON").putArray("assistingParticipantIds").add(2);
        events.addObject().put("type", "ELITE_MONSTER_KILL").put("timestamp", 924_498).put("killerId", 1).put("killerTeamId", 100)
                .put("monsterType", "RIFTHERALD");
        events.addObject().put("type", "ELITE_MONSTER_KILL").put("timestamp", 1_237_734).put("killerId", 2).put("killerTeamId", 100)
                .put("monsterType", "BARON_NASHOR");

        expand(details());

        MatchMoments jungler = new MatchMoments(143, null, null, 1_237, 346, 2, 4, 0);
        assertEquals(Optional.of(jungler), moments(1), "Assist am Drachen zählt, fremder Herald nicht");
        assertEquals(Optional.of(new MatchMoments(null, 143, null, null, null, 0, 0, 2)), moments(6));

        Files.delete(cache().file(FileCache.GLOBAL, MatchTimeline.cacheKey(ID)).orElseThrow());
        ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420);
        ArrayNode participants = info.putArray("participants");
        for (int i = 0; i < 10; i++) {
            participants.addObject().put("puuid", "p" + i);
        }
        MatchParticipants.store(cache(), ID, info);
        assertEquals(Optional.of(jungler), moments(1), "bleibt ohne Timeline und nach neuem Laden des Matches");
        expand(withoutRiot());
        assertEquals(List.of("timeline:" + ID), riot.requests(), "nur einmal geladen");
    }

    /** Der Spielstand vor dem Drachen kommt beim Aufklappen in die Teilnehmer-Datei und verändert die Wertung des Junglers. */
    @Test
    void laneGoldBeforeMonstersIsStoredForTheRating() throws Exception {
        storeRatedMatch(ID);
        ObjectNode stored = (ObjectNode) MatchParticipants.read(cache(), ID).orElseThrow();
        stored.putArray("teams").addObject().put("teamId", 100).put("win", true).putObject("objectives").put("dragon", 1);
        write(stored);
        ((ObjectNode) riot.timeline.path("info").path("frames").get(2)).putArray("events").addObject()
                .put("type", "ELITE_MONSTER_KILL").put("timestamp", 924_498).put("killerId", 2).put("killerTeamId", 100)
                .put("monsterType", "DRAGON").put("monsterSubType", "FIRE_DRAGON");
        assertEquals(null, jungler(false).monsterExpected(), "noch keine Timeline");

        MatchRating.Steps known = jungler(true);

        // Stand nach 15 Minuten ohne Jungler: 20.900 gegen 22.900 Gold, also −4,57 %: 1 / (1 + e^0,648) = 0,343.
        assertEquals(0.34, known.monsterExpected(), 0.001);
        assertEquals(6.57, known.monsterBonus(), 0.011);
        assertEquals(known, jungler(false), "gespeichert, auch für die Match-Liste");

        ObjectNode older = (ObjectNode) MatchParticipants.read(cache(), ID).orElseThrow();
        older.remove(MonsterChances.FIELD);
        write(older);
        assertEquals(known, jungler(true), "aus der gespeicherten Timeline nachgetragen");
        write(older);
        Files.delete(cache().file(FileCache.GLOBAL, MatchTimeline.cacheKey(ID)).orElseThrow());
        assertEquals(null, jungler(true).monsterExpected());
        assertEquals(List.of("timeline:" + ID), riot.requests(), "nur dafür kein neuer Abruf");
    }

    /** Lässt Riot die Position des Junglers offen, ergänzt die Wertung sie; der Spielstand muss dann ebenso ankommen. */
    @Test
    void laneGoldIsAlsoStoredIfRiotOmitsTheJunglersPosition() throws Exception {
        storeRatedMatch(ID);
        ObjectNode stored = (ObjectNode) MatchParticipants.read(cache(), ID).orElseThrow();
        stored.putArray("teams").addObject().put("teamId", 100).put("win", true).putObject("objectives").put("dragon", 1);
        ((ObjectNode) stored.path("players").get(1)).put("position", "");
        write(stored);
        ((ObjectNode) riot.timeline.path("info").path("frames").get(2)).putArray("events").addObject()
                .put("type", "ELITE_MONSTER_KILL").put("timestamp", 924_498).put("killerId", 2).put("killerTeamId", 100)
                .put("monsterType", "DRAGON").put("monsterSubType", "FIRE_DRAGON");

        assertTrue(details().loadMoments(List.of(ID), () -> false));
        assertEquals(0.34, jungler(false).monsterExpected(), 0.001);
        assertFalse(details().loadMoments(List.of(ID), () -> false), "nichts Neues");
    }

    /** Ohne eindeutigen Jungler gibt es keinen Spielstand; das darf nicht jedes Mal als neu gelten. */
    @Test
    void aMatchWithoutAClearJunglerIsOnlyWrittenOnce() throws Exception {
        storeRatedMatch(ID);
        ObjectNode stored = (ObjectNode) MatchParticipants.read(cache(), ID).orElseThrow();
        ((ObjectNode) stored.path("players").get(0)).put("position", "JUNGLE");
        write(stored);

        assertTrue(details().loadMoments(List.of(ID), () -> false), "Zeitpunkte");
        assertFalse(details().loadMoments(List.of(ID), () -> false), "nichts Neues");
        assertFalse(MatchParticipants.read(cache(), ID).orElseThrow().has(MonsterChances.FIELD));
    }

    private void write(ObjectNode stored) throws IOException {
        cache().writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey(ID), com.leaguetool.util.Json.gzip(stored));
    }

    private MatchRating.Steps jungler(boolean expand) throws IOException {
        return details().participants(ID, Set.of(), Set.of(), expand, () -> false).ratings().get(1).steps();
    }

    @Test
    void momentsOfAnUnratedMatchComeOnlyFromAStoredTimeline() throws Exception {
        storeRatedMatch(ID);
        ObjectNode swiftplay = (ObjectNode) MatchParticipants.read(cache(), ID).orElseThrow();
        cache().writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey(ID),
                com.leaguetool.util.Json.gzip(swiftplay.put("gameMode", "SWIFTPLAY")));

        expand(details());
        assertEquals(List.of(), riot.requests(), "nur für die Rekorde kein Abruf");
        details().timeline(ID);
        assertTrue(moments(0).isPresent(), "aus der gespeicherten Timeline");
        expand(details());
        Files.delete(cache().file(FileCache.GLOBAL, MatchTimeline.cacheKey(ID)).orElseThrow());
        assertTrue(moments(0).isPresent(), "jetzt bei den Teilnehmern");
    }

    /** Was schon gespeichert ist, darf beim Aufklappen nicht auf Riots Rate-Limit warten. */
    @Test
    void onlyRequestsThatAreNeededAreRetried() throws Exception {
        storeRatedMatch(ID);
        expand(details());
        assertEquals(false, riot.retry, "Zeitpunkte für die Rekorde");

        storeParticipants(1);
        riot.match = matchBody();
        riot.throttled = false;
        riot.matchFailure = riotStatus(429);
        expand(details());
        assertEquals(false, riot.retry, "erweiterte Werte nachladen");
        riot.matchFailure = null;

        details().participants("EUW1_2", Set.of(), Set.of(), false, () -> false);
        assertEquals(true, riot.retry, "nichts gespeichert");
        Files.deleteIfExists(cache().file(FileCache.GLOBAL, MatchTimeline.cacheKey(ID)).orElseThrow());
        details().timeline(ID);
        assertEquals(true, riot.retry, "Reiter Timeline");
    }

    @Test
    void withoutATimelineTheMatchOpensAnyway() throws Exception {
        storeRatedMatch(ID);
        assertEquals(10, expand(withoutRiot()).ratings().size());
        riot.throttled = true;
        assertEquals(10, expand(details()).ratings().size());
        assertEquals(List.of(), riot.requests());
        riot.throttled = false;
        for (IOException failure : List.of(riotStatus(404), riotStatus(500), new IOException("offline"))) {
            riot.timelineFailure = failure;
            assertEquals(10, expand(details()).ratings().size());
        }
        assertEquals(Optional.empty(), moments(1));
        IOException aborted = new IOException("abgebrochen");
        riot.timelineFailure = aborted;
        assertSame(aborted, assertThrows(IOException.class, () -> details().participants(ID, Set.of(), Set.of(), true, () -> true)));
    }

    @Test
    void momentsAreFetchedForSeveralMatchesUntilSomethingStopsIt() throws Exception {
        List<String> ids = List.of("EUW1_1", "EUW1_2", "EUW1_3");
        for (String id : ids) {
            storeRatedMatch(id);
        }
        assertFalse(details().loadMoments(ids, () -> true));
        riot.throttled = true;
        details().loadMoments(ids, () -> false);
        assertEquals(List.of(), riot.requests());

        riot.throttled = false;
        riot.timelineFailure = new IOException("offline");
        details().loadMoments(ids, () -> false);
        assertEquals(List.of("timeline:EUW1_1"), riot.requests(), "nach einem Fehler ist Schluss");

        riot.timelineFailure = null;
        assertTrue(details().loadMoments(ids, () -> false));
        assertFalse(details().loadMoments(ids, () -> false), "nichts mehr offen");
        assertEquals(4, riot.requests().size(), "jedes Match nur einmal");
    }

    @Test
    void missingParticipantsNeedRiotAndRiotMayNotKnowThem() {
        assertThrows(MatchDetails.RiotNotConfigured.class, () -> expand(withoutRiot()));

        riot.matchFailure = riotStatus(404);
        MatchDetails.NotFound gone = assertThrows(MatchDetails.NotFound.class, () -> expand(details()));
        assertEquals(MATCH_GONE, gone.getMessage());

        riot.matchFailure = riotStatus(500);
        assertSame(riot.matchFailure, assertThrows(RiotApiException.class, () -> expand(details())));
        assertFalse(MatchParticipants.read(cache(), ID).isPresent());
    }

    @Test
    void versionOneIsUpgradedOnlyWhenExpanded() throws Exception {
        storeParticipants(1);
        riot.match = matchBody();

        assertFalse(details().participants(ID, Set.of(), Set.of(), false, () -> false).detailed());
        assertEquals(List.of(), riot.calls);
        assertFalse(storedIsDetailed());

        MatchParticipants.View view = expand(details());

        assertTrue(view.detailed());
        assertTrue(storedIsDetailed());
        assertEquals(List.of("throttled:1", "match:" + ID), riot.calls);
    }

    @Test
    void oldStateRemainsWithoutMessageWhenUpgradeIsNotPossible() throws Exception {
        storeParticipants(1);
        riot.match = matchBody();

        assertFalse(expand(withoutRiot()).detailed(), "nicht eingerichtet");

        riot.throttled = true;
        assertFalse(expand(details()).detailed(), "Rate-Limit");
        assertEquals(List.of("throttled:1"), riot.calls);
        riot.throttled = false;

        for (IOException failure : new IOException[]{riotStatus(404), riotStatus(403), riotStatus(400), new IOException("offline")}) {
            riot.matchFailure = failure;
            assertFalse(expand(details()).detailed(), failure.getMessage());
        }
        riot.matchFailure = null;

        riot.match = Json.MAPPER.createObjectNode().set("info", Json.MAPPER.createObjectNode());
        assertFalse(expand(details()).detailed(), "Antwort ohne Teilnehmer");
        assertFalse(storedIsDetailed());
    }

    @Test
    void cancellationPassesTheUpgradeFailureOn() throws Exception {
        storeParticipants(1);
        riot.matchFailure = new IOException("unterbrochen");

        IOException e = assertThrows(IOException.class,
                () -> details().participants(ID, Set.of(), Set.of(), true, () -> true));

        assertSame(riot.matchFailure, e);
        assertFalse(storedIsDetailed());
    }

    // ------------------------------------------------------------------ Riot-ID eines Teilnehmers

    @Test
    void playerRiotIdComesFromAccountAndIsIndexed() throws Exception {
        storeParticipants(1);
        riot.account = new RiotAccount("p1", "Neu", "NA1");

        MatchDetails.RiotIdRef ref = details().playerRiotId(ID, 1);

        assertEquals(new MatchDetails.RiotIdRef("Neu#NA1", PLATFORM), ref);
        assertEquals(List.of("throttled:1", "account:p1"), riot.calls);
        assertEquals(Optional.of("p1"), RiotIdIndex.puuid(cache(), PLATFORM, "Neu", "NA1"));
        assertFalse(storedIsDetailed(), "kein Aufrüsten beim Name-Klick");
    }

    @Test
    void playerRiotIdFetchesMissingMatchOnceWithoutUpgradeRules() throws Exception {
        riot.match = matchBody();
        riot.account = new RiotAccount("p0", "Neu", "EUW");

        assertEquals("Neu#EUW", details().playerRiotId(ID, 0).riotId());

        assertEquals(List.of("match:" + ID, "throttled:1", "account:p0"), riot.calls);
        assertTrue(MatchParticipants.read(cache(), ID).isPresent());
    }

    @Test
    void rateLimitUsesTheNameFromTheMatchWithoutAccountCall() throws Exception {
        storeParticipants(2);
        riot.throttled = true;

        MatchDetails.RiotIdRef ref = details().playerRiotId(ID, 0);

        assertEquals(new MatchDetails.RiotIdRef("Alt#EUW", PLATFORM), ref);
        assertEquals(List.of("throttled:1"), riot.calls);
        assertEquals(Optional.of("p0"), RiotIdIndex.puuid(cache(), PLATFORM, "Alt", "EUW"));
    }

    @Test
    void rateLimitPrefersTheStoredProfile() throws Exception {
        storeParticipants(2);
        SummonerHistory history = new SummonerHistory("p0");
        history.setProfile(new StoredProfile("Gespeichert", "XYZ", 30, 1, 1L, List.of(), List.of()));
        cache().writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey("p0"), history.changedGzip());
        riot.throttled = true;

        assertEquals("Gespeichert#XYZ", details().playerRiotId(ID, 0).riotId());

        assertEquals(List.of("throttled:1"), riot.calls);
        assertEquals(Optional.of("p0"), RiotIdIndex.puuid(cache(), PLATFORM, "Gespeichert", "XYZ"));
    }

    @Test
    void rateLimitWithoutAnyKnownNameStillAsksAccount() throws Exception {
        storeParticipants(2);
        riot.throttled = true;
        riot.account = new RiotAccount("p1", "Neu", "NA1");

        // Slot 1 hat im Match weder Name noch Tag.
        assertEquals("Neu#NA1", details().playerRiotId(ID, 1).riotId());

        assertEquals(List.of("throttled:1", "account:p1"), riot.calls);
    }

    @Test
    void botAndUnknownSlotsHaveNoProfileEvenWithoutRiot() throws Exception {
        storeParticipants(2);

        assertEquals("Für KI-Spieler gibt es kein Profil.",
                assertThrows(MatchDetails.BotPlayer.class, () -> withoutRiot().playerRiotId(ID, 2)).getMessage());
        assertThrows(MatchDetails.BotPlayer.class, () -> details().playerRiotId(ID, 9));
        assertThrows(MatchDetails.BotPlayer.class, () -> details().playerRiotId(ID, -1));
        assertEquals(List.of(), riot.calls);
    }

    @Test
    void playerRiotIdNeedsRiotOnlyAfterTheSlotIsKnown() throws Exception {
        storeParticipants(2);

        assertThrows(MatchDetails.RiotNotConfigured.class, () -> withoutRiot().playerRiotId(ID, 0));
        assertThrows(MatchDetails.RiotNotConfigured.class, () -> withoutRiot().playerRiotId("EUW1_2", 0));
    }

    @Test
    void blankGameNameIsNotFound() throws Exception {
        storeParticipants(2);
        riot.account = new RiotAccount("p1", "", "");

        MatchDetails.NotFound e = assertThrows(MatchDetails.NotFound.class, () -> details().playerRiotId(ID, 1));

        assertEquals("Für diesen Spieler kennt Riot keine Riot-ID.", e.getMessage());
    }

    @Test
    void riotNotKnowingThePlayerOrTheMatchIsNotFound() throws Exception {
        riot.matchFailure = riotStatus(404);
        assertEquals(PLAYER_GONE,
                assertThrows(MatchDetails.NotFound.class, () -> details().playerRiotId(ID, 0)).getMessage());

        riot.matchFailure = null;
        storeParticipants(2);
        riot.accountFailure = riotStatus(404);
        assertEquals(PLAYER_GONE,
                assertThrows(MatchDetails.NotFound.class, () -> details().playerRiotId(ID, 0)).getMessage());

        riot.accountFailure = riotStatus(500);
        assertSame(riot.accountFailure, assertThrows(RiotApiException.class, () -> details().playerRiotId(ID, 0)));
    }

    // ------------------------------------------------------------------ Timeline

    @Test
    void storedTimelineAnswersWithoutRiotAndKeyAndCountsAsUsed() throws Exception {
        riot.timeline = timelineBody();
        MatchDetails.Timeline first = details().timeline(ID);
        assertEquals(List.of(500), first.players().get(0).gold());
        Path file = age(MatchTimeline.cacheKey(ID));

        MatchDetails.Timeline second = withoutRiot().timeline(ID);

        assertEquals(first, second);
        assertEquals(List.of("timeline:" + ID), riot.calls);
        assertTrue(Files.getLastModifiedTime(file).toMillis() > 1_000_000L, "touch");
    }

    @Test
    void olderTimelineWithoutBountiesIsReloadedOnceWhenOpened() throws Exception {
        riot.timeline = timelineBody();
        ((ObjectNode) riot.timeline.path("info").path("frames").get(0)).putArray("events").addObject().put("type", "CHAMPION_KILL")
                .put("timestamp", 0).put("killerId", 0).put("victimId", 1).put("bounty", 300).put("shutdownBounty", 500);
        details().timeline(ID);
        ObjectNode old = (ObjectNode) com.leaguetool.util.Json.gunzip(
                Files.readAllBytes(cache().file(FileCache.GLOBAL, MatchTimeline.cacheKey(ID)).orElseThrow()));
        old.put("v", 4);
        ((ObjectNode) old.path("events").get(0)).remove(List.of("bounty", "shutdown"));
        cache().writeBytes(FileCache.GLOBAL, MatchTimeline.cacheKey(ID), com.leaguetool.util.Json.gzip(old));
        riot.calls.clear();

        assertEquals(null, withoutRiot().timeline(ID).events().get(0).shutdown(), "ohne Key bleibt der alte Stand");
        riot.timelineFailure = riotStatus(500);
        assertEquals(null, details().timeline(ID).events().get(0).shutdown(), "ebenso bei einem Fehler");
        riot.timelineFailure = null;
        riot.calls.clear();
        assertEquals(500, details().timeline(ID).events().get(0).shutdown());
        assertEquals(500, details().timeline(ID).events().get(0).shutdown());
        assertEquals(List.of("timeline:" + ID), riot.requests(), "nur einmal geladen");
    }

    @Test
    void missingTimelineIsReported() {
        assertThrows(MatchDetails.RiotNotConfigured.class, () -> withoutRiot().timeline(ID));

        riot.timelineFailure = riotStatus(404);
        assertEquals(NO_TIMELINE, assertThrows(MatchDetails.NotFound.class, () -> details().timeline(ID)).getMessage());

        riot.timelineFailure = null;
        riot.timeline = Json.MAPPER.createObjectNode();
        assertEquals(NO_TIMELINE, assertThrows(MatchDetails.NotFound.class, () -> details().timeline(ID)).getMessage());

        riot.timelineFailure = riotStatus(500);
        assertSame(riot.timelineFailure, assertThrows(RiotApiException.class, () -> details().timeline(ID)));
        assertFalse(MatchTimeline.read(cache(), ID).isPresent());
    }

    @Test
    void timelineHasNoScoresWithoutStoredParticipants() throws Exception {
        riot.timeline = timelineBody();

        MatchDetails.Timeline timeline = details().timeline(ID);

        assertEquals(Map.of(), timeline.scores());
        assertEquals(null, timeline.chances());
        assertEquals(ID, timeline.id());
        assertEquals(List.of(0), timeline.times());
    }

    @Test
    void chancesOnlyForRatedGamesWithLanes() throws Exception {
        storeRatedMatch(ID);
        List<Integer> blue = details().timeline(ID).chances().blue();
        assertEquals(500, blue.get(0));
        assertTrue(blue.get(1) < 450, "Rot hat nach 15 Minuten mehr Gold");
        assertEquals(500, blue.get(2));

        ObjectNode swiftplay = (ObjectNode) MatchParticipants.read(cache(), ID).orElseThrow();
        swiftplay.put("gameMode", "SWIFTPLAY");
        cache().writeBytes(FileCache.GLOBAL, MatchParticipants.cacheKey(ID), com.leaguetool.util.Json.gzip(swiftplay));
        assertEquals(null, details().timeline(ID).chances());
    }

    @Test
    void timelineScoresComeFromTheStoredParticipants() throws Exception {
        storeParticipants(2);
        riot.timeline = timelineBody();

        MatchDetails.Timeline timeline = details().timeline(ID);

        MatchTimeline.View view = MatchTimeline.read(cache(), ID).orElseThrow();
        JsonNode stored = MatchParticipants.read(cache(), ID).orElseThrow();
        assertEquals(MatchRating.curve(MatchParticipants.view(ID, stored, Set.of(), Set.of()), view), timeline.scores());
    }
}
