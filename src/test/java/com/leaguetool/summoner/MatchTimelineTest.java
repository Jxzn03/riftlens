package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MatchTimelineTest {

    @TempDir
    Path home;

    /** Drei Spieler: zwei mit PUUID, der dritte ein Bot; die {@code participantId} bestimmt die Plätze. */
    private static ObjectNode timeline() {
        ObjectNode root = Json.MAPPER.createObjectNode();
        root.putObject("metadata").putArray("participants").add("puuid-a").add("puuid-b").add("BOT");
        ObjectNode info = root.putObject("info");
        ArrayNode participants = info.putArray("participants");
        participants.addObject().put("participantId", 1).put("puuid", "puuid-a");
        participants.addObject().put("participantId", 2).put("puuid", "puuid-b");
        participants.addObject().put("participantId", 3).put("puuid", "BOT");
        ArrayNode frames = info.putArray("frames");
        frame(frames, 0, 500);

        ArrayNode first = frame(frames, 60_032, 900);
        event(first, "SKILL_LEVEL_UP", 1_500).put("participantId", 1).put("skillSlot", 1).put("levelUpType", "NORMAL");
        event(first, "SKILL_LEVEL_UP", 1_600).put("participantId", 1).put("skillSlot", 4).put("levelUpType", "EVOLVE");
        event(first, "ITEM_PURCHASED", 2_500).put("participantId", 1).put("itemId", 1055);
        event(first, "ITEM_PURCHASED", 3_000).put("participantId", 1).put("itemId", 2003);
        event(first, "ITEM_UNDO", 3_500).put("participantId", 1).put("beforeId", 2003).put("afterId", 0);
        event(first, "ITEM_DESTROYED", 4_000).put("participantId", 1).put("itemId", 1055);
        event(first, "CHAMPION_KILL", 30_000).put("killerId", 1).put("victimId", 2).putArray("assistingParticipantIds").add(3);
        event(first, "WARD_PLACED", 40_000).put("creatorId", 2).put("wardType", "YELLOW_TRINKET");
        event(first, "WARD_KILL", 50_000).put("killerId", 1).put("wardType", "CONTROL_WARD");
        // Objekte aus Fähigkeiten (Jinx-E, Fallen) meldet Riot auch als Ward: zählen nicht.
        event(first, "WARD_PLACED", 51_000).put("creatorId", 1).put("wardType", "UNDEFINED");
        event(first, "WARD_KILL", 52_000).put("killerId", 2).put("wardType", "TEEMO_MUSHROOM");

        ArrayNode second = frame(frames, 120_050, 1400);
        // Hinrichtung ohne Champion (killerId 0): nur der Tod zählt.
        event(second, "CHAMPION_KILL", 70_000).put("killerId", 0).put("victimId", 1);
        event(second, "CHAMPION_KILL", 80_000).put("killerId", 1).put("victimId", 2);
        // Killer steht auch bei den Assists: nur eine Beteiligung.
        event(second, "ELITE_MONSTER_KILL", 90_000).put("killerId", 1).putArray("assistingParticipantIds").add(1).add(2);
        event(second, "BUILDING_KILL", 95_000).put("killerId", 0).putArray("assistingParticipantIds").add(2);
        event(second, "ITEM_SOLD", 100_000).put("participantId", 1).put("itemId", 1055);
        event(second, "ITEM_UNDO", 101_000).put("participantId", 1).put("beforeId", 0).put("afterId", 1055);
        event(second, "ITEM_SOLD", 110_000).put("participantId", 2).put("itemId", 3340);
        event(second, "SKILL_LEVEL_UP", 111_000).put("participantId", 1).put("skillSlot", 3).put("levelUpType", "NORMAL");
        return root;
    }

    private static ArrayNode frame(ArrayNode frames, long timestamp, int gold) {
        ObjectNode frame = frames.addObject().put("timestamp", timestamp);
        ObjectNode players = frame.putObject("participantFrames");
        for (int id = 1; id <= 3; id++) {
            ObjectNode p = players.putObject(String.valueOf(id)).put("totalGold", gold + id).put("xp", gold * 2)
                    .put("minionsKilled", frames.size() * 5).put("jungleMinionsKilled", id).put("level", frames.size());
            p.putObject("damageStats").put("totalDamageDoneToChampions", gold / 2).put("totalDamageTaken", gold / 4);
        }
        return frame.putArray("events");
    }

    private static ObjectNode event(ArrayNode events, String type, long timestamp) {
        return events.addObject().put("type", type).put("timestamp", timestamp);
    }

    @Test
    void compactsSeriesAndCumulatesEvents() {
        MatchTimeline.View view = MatchTimeline.compact("EUW1_1", timeline()).orElseThrow();

        assertEquals("EUW1_1", view.id());
        assertEquals(List.of(0, 60, 120), view.times());
        MatchTimeline.Player a = view.players().get(0);
        assertEquals(0, a.slot());
        assertEquals(List.of(501, 901, 1401), a.gold());
        assertEquals(List.of(1000, 1800, 2800), a.xp());
        assertEquals(List.of(6, 11, 16), a.cs());
        assertEquals(List.of(1, 2, 3), a.level());
        assertEquals(List.of(250, 450, 700), a.damage());
        assertEquals(List.of(125, 225, 350), a.taken());
        assertEquals(List.of(0, 1, 2), a.kills());
        assertEquals(List.of(0, 0, 1), a.deaths());
        assertEquals(List.of(0, 0, 0), a.assists());
        assertEquals(List.of(0, 0, 1), a.objectives());
        assertEquals(List.of(0, 1, 1), a.wards());
        assertEquals(List.of(1, 3), a.skills(), "nur normale Stufen");

        MatchTimeline.Player b = view.players().get(1);
        assertEquals(List.of(0, 1, 2), b.deaths());
        assertEquals(List.of(0, 0, 2), b.objectives());
        assertEquals(List.of(0, 1, 1), b.wards());
        assertEquals(List.of(new MatchTimeline.ItemEvent(110, 3340, true)), b.items());

        MatchTimeline.Player bot = view.players().get(2);
        assertEquals(2, bot.slot());
        assertEquals(List.of(0, 1, 1), bot.assists());
    }

    @Test
    void undoTakesBackPurchaseAndSale() {
        MatchTimeline.View view = MatchTimeline.compact("EUW1_1", timeline()).orElseThrow();

        assertEquals(List.of(new MatchTimeline.ItemEvent(2, 1055, false)), view.players().get(0).items());
    }

    @Test
    void slotFollowsTheParticipantIdNotTheMetadataOrder() {
        ObjectNode timeline = timeline();
        timeline.putObject("metadata").putArray("participants").add("puuid-b").add("BOT").add("puuid-a");

        MatchTimeline.View view = MatchTimeline.compact("EUW1_1", timeline).orElseThrow();

        assertEquals(List.of(0, 1, 2), view.players().stream().map(MatchTimeline.Player::slot).toList());
        assertEquals(List.of(501, 502, 503), view.players().stream().map(p -> p.gold().get(0)).toList());
    }

    /** Zehn Spieler wie im Rift: participantId 1..5 ist Team 100, 6..10 Team 200. */
    private static ObjectNode eventTimeline() {
        ObjectNode root = Json.MAPPER.createObjectNode();
        ObjectNode info = root.putObject("info");
        ArrayNode participants = info.putArray("participants");
        ArrayNode order = root.putObject("metadata").putArray("participants");
        for (int id = 1; id <= 10; id++) {
            participants.addObject().put("participantId", id).put("puuid", "p" + id);
            order.add("p" + id);
        }
        ArrayNode frames = info.putArray("frames");
        frames.addObject().put("timestamp", 0).putArray("events");
        ArrayNode events = frames.addObject().put("timestamp", 60_000).putArray("events");
        // Hinrichtung vor dem ersten Kill: kein First Blood, Erfolg für die Gegenseite.
        event(events, "CHAMPION_KILL", 10_000).put("killerId", 0).put("victimId", 2);
        ObjectNode kill = event(events, "CHAMPION_KILL", 20_000).put("killerId", 7).put("victimId", 1).put("bounty", 450).put("shutdownBounty", 300);
        kill.putArray("assistingParticipantIds").add(8).add(9);
        kill.putObject("position").put("x", 1200).put("y", 3400);
        event(events, "CHAMPION_KILL", 25_000).put("killerId", 3).put("victimId", 7);
        event(events, "WARD_PLACED", 26_000).put("creatorId", 1);
        event(events, "ELITE_MONSTER_KILL", 30_000).put("killerId", 4).put("killerTeamId", 100)
                .put("monsterType", "DRAGON").put("monsterSubType", "HEXTECH_DRAGON");
        event(events, "ELITE_MONSTER_KILL", 35_000).put("killerId", 6).put("monsterType", "BARON_NASHOR");
        event(events, "BUILDING_KILL", 40_000).put("killerId", 0).put("teamId", 100).put("buildingType", "TOWER_BUILDING");
        return root;
    }

    @Test
    void eventsCarryTeamSlotsAndFirstBlood() {
        List<MatchTimeline.Event> events = MatchTimeline.compact("EUW1_1", eventTimeline()).orElseThrow().events();

        assertEquals(List.of(
                new MatchTimeline.Event(10, MatchTimeline.EventType.KILL, 200, null, 1, List.of(), null, null, null, false, 0, 0),
                new MatchTimeline.Event(20, MatchTimeline.EventType.KILL, 200, 6, 0, List.of(7, 8), 1200, 3400, null, true, 450, 300),
                new MatchTimeline.Event(25, MatchTimeline.EventType.KILL, 100, 2, 6, List.of(), null, null, null, false, 0, 0),
                new MatchTimeline.Event(30, MatchTimeline.EventType.MONSTER, 100, 3, null, List.of(), null, null, "HEXTECH_DRAGON", false, null, null),
                new MatchTimeline.Event(35, MatchTimeline.EventType.MONSTER, 200, 5, null, List.of(), null, null, "BARON_NASHOR", false, null, null),
                new MatchTimeline.Event(40, MatchTimeline.EventType.BUILDING, 200, null, null, List.of(), null, null, "TOWER_BUILDING", false, null, null)),
                events);
    }

    @Test
    void opponentsAtAMonsterAreNoAssists() {
        ObjectNode timeline = eventTimeline();
        ArrayNode events = (ArrayNode) timeline.path("info").path("frames").get(1).path("events");
        event(events, "ELITE_MONSTER_KILL", 50_000).put("killerId", 2).put("killerTeamId", 100)
                .put("monsterType", "DRAGON").putArray("assistingParticipantIds").add(5).add(7);

        MatchTimeline.View view = MatchTimeline.compact("EUW1_1", timeline).orElseThrow();

        assertEquals(List.of(4), view.events().get(view.events().size() - 1).assists());
        assertEquals(1, view.players().get(4).objectives().get(1));
        assertEquals(0, view.players().get(6).objectives().get(1));
    }

    @Test
    void storedWithoutPuuidsAndReadBack() throws Exception {
        FileCache cache = new FileCache(home);
        MatchTimeline.View view = MatchTimeline.compact("EUW1_1", timeline()).orElseThrow();
        MatchTimeline.tryStore(cache, view);

        assertEquals(Optional.of(view), MatchTimeline.read(cache, "EUW1_1"));
        assertEquals(Optional.empty(), MatchTimeline.read(cache, "EUW1_2"));
        Path file = cache.file(FileCache.GLOBAL, MatchTimeline.cacheKey("EUW1_1")).orElseThrow();
        String stored = com.leaguetool.util.Json.gunzip(Files.readAllBytes(file)).toString();
        assertFalse(stored.contains("puuid"), "keine PUUIDs in der Datei");
        assertFalse(Json.write(view).contains("puuid"), "keine PUUIDs in der Antwort");

        Files.writeString(file, "kaputt");
        assertEquals(Optional.empty(), MatchTimeline.read(cache, "EUW1_1"));
    }

    @Test
    void timelineWithoutFramesIsEmpty() {
        assertEquals(Optional.empty(), MatchTimeline.compact("EUW1_1", Json.MAPPER.createObjectNode()));
    }
}
