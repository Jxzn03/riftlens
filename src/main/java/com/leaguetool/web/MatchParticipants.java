package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Alle Teilnehmer eines Matches (wie op.gg beim Aufklappen), je Match eine eigene gzip-Datei unter
 * {@code riot/participants/<matchId>.json.gz}. Getrennt von der Historie, damit diese klein bleibt: Statistik und
 * Empfehlungen lesen sie ständig, die Teilnehmer braucht nur das Aufklappen eines Matches.
 *
 * <p>Die PUUIDs bleiben in der Datei und im Backend; die Anzeige bekommt Platznummern ({@code slot}).
 */
final class MatchParticipants {

    static final int VERSION = 1;
    static final String DIR = "riot/participants";
    /** Riot-Match-ID, z. B. {@code EUW1_7012345678}. */
    private static final Pattern MATCH_ID = Pattern.compile("[A-Z0-9]{2,6}_\\d{1,15}");
    private static final List<String> INFO_FIELDS = List.of("queueId", "gameMode", "gameDuration", "gameEndTimestamp",
            "gameCreation");
    /** Ziele je Team aus {@code teams[].objectives}, jeweils die Anzahl ({@code kills}). */
    private static final List<String> OBJECTIVES = List.of("champion", "tower", "inhibitor", "dragon", "baron", "horde",
            "riftHerald", "atakhan");
    private static final String BOT_PUUID = "BOT";

    private MatchParticipants() {
    }

    static String cacheKey(String matchId) {
        return DIR + "/" + matchId + ".json.gz";
    }

    static boolean isMatchId(String id) {
        return id != null && MATCH_ID.matcher(id).matches();
    }

    // ------------------------------------------------------------------ Speichern / Lesen

    /** Kompakte Form aus dem {@code info}-Teil eines MatchDto: alle Teilnehmer mit den Werten der Anzeige. */
    static ObjectNode compact(JsonNode info) {
        ObjectNode out = Json.MAPPER.createObjectNode().put("v", VERSION);
        for (String field : INFO_FIELDS) {
            if (info.has(field)) {
                out.set(field, info.get(field));
            }
        }
        ArrayNode teams = out.putArray("teams");
        for (JsonNode t : info.path("teams")) {
            ObjectNode team = teams.addObject().put("teamId", t.path("teamId").asInt()).put("win", t.path("win").asBoolean());
            ArrayNode bans = team.putArray("bans");
            t.path("bans").forEach(b -> {
                if (b.path("championId").asInt() > 0) {
                    bans.add(b.path("championId").asInt());
                }
            });
            ObjectNode objectives = team.putObject("objectives");
            for (String name : OBJECTIVES) {
                JsonNode kills = t.path("objectives").path(name).path("kills");
                if (kills.isNumber()) {
                    objectives.put(name, kills.asInt());
                }
            }
        }
        ArrayNode players = out.putArray("players");
        for (JsonNode p : info.path("participants")) {
            ObjectNode player = players.addObject()
                    .put("puuid", p.path("puuid").asText(""))
                    .put("name", p.path("riotIdGameName").asText(p.path("summonerName").asText("")))
                    .put("tag", p.path("riotIdTagline").asText(""))
                    .put("championId", p.path("championId").asInt())
                    .put("championName", p.path("championName").asText(""))
                    .put("level", p.path("champLevel").asInt())
                    .put("teamId", p.path("teamId").asInt())
                    .put("subteam", p.path("playerSubteamId").asInt(0))
                    .put("placement", p.path("placement").asInt(0))
                    .put("position", p.path("teamPosition").asText(""))
                    .put("win", p.path("win").asBoolean())
                    .put("kills", p.path("kills").asInt())
                    .put("deaths", p.path("deaths").asInt())
                    .put("assists", p.path("assists").asInt())
                    .put("cs", p.path("totalMinionsKilled").asInt() + p.path("neutralMinionsKilled").asInt())
                    .put("gold", p.path("goldEarned").asInt())
                    .put("damage", p.path("totalDamageDealtToChampions").asInt())
                    .put("taken", p.path("totalDamageTaken").asInt())
                    .put("vision", p.path("visionScore").asInt())
                    .put("wardsPlaced", p.path("wardsPlaced").asInt())
                    .put("wardsKilled", p.path("wardsKilled").asInt())
                    .put("controlWards", p.path("visionWardsBoughtInGame").asInt(p.path("detectorWardsPlaced").asInt()));
            JsonNode kp = p.path("challenges").path("killParticipation");
            if (kp.isNumber()) {
                player.put("kp", kp.asDouble());
            }
            ArrayNode items = player.putArray("items");
            for (int slot = 0; slot <= 6; slot++) {
                items.add(p.path("item" + slot).asInt());
            }
            player.putArray("spells").add(p.path("summoner1Id").asInt()).add(p.path("summoner2Id").asInt());
            JsonNode styles = p.path("perks").path("styles");
            player.put("keystone", styles.path(0).path("selections").path(0).path("perk").asInt())
                    .put("subStyle", styles.path(1).path("style").asInt());
        }
        return out;
    }

    static byte[] gzip(JsonNode compact) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(bytes)) {
            Json.MAPPER.writeValue(out, compact);
        }
        return bytes.toByteArray();
    }

    /** Speichert die Teilnehmer eines frisch geladenen Matches; ein Fehler bricht die Abfrage nicht ab. */
    static void store(FileCache cache, String matchId, JsonNode info) throws IOException {
        if (isMatchId(matchId) && info.path("participants").size() > 0) {
            cache.writeBytes(FileCache.GLOBAL, cacheKey(matchId), gzip(compact(info)));
        }
    }

    static boolean contains(FileCache cache, String matchId) {
        return cache.contains(FileCache.GLOBAL, cacheKey(matchId));
    }

    /** Gespeicherte Teilnehmer oder leer (fehlt, beschädigt oder anderes Format). */
    static Optional<JsonNode> read(FileCache cache, String matchId) {
        Optional<Path> file = cache.file(FileCache.GLOBAL, cacheKey(matchId));
        if (file.isEmpty()) {
            return Optional.empty();
        }
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(Files.readAllBytes(file.get())))) {
            JsonNode root = Json.MAPPER.readTree(in);
            return root != null && root.path("v").asInt() == VERSION ? Optional.of(root) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** PUUID des Spielers auf Platz {@code slot} oder leer (Bot, unbekannt). */
    static Optional<String> puuid(JsonNode stored, int slot) {
        JsonNode players = stored.path("players");
        if (slot < 0 || slot >= players.size()) {
            return Optional.empty();
        }
        String puuid = players.get(slot).path("puuid").asText("");
        return puuid.isBlank() || BOT_PUUID.equals(puuid) ? Optional.empty() : Optional.of(puuid);
    }

    // ------------------------------------------------------------------ Anzeige

    /**
     * Teams mit Spielern für die Anzeige, ohne PUUIDs. {@code viewed}: angezeigte Konten (hervorgehoben), {@code own}:
     * eigene Konten. Arena gruppiert nach Duo ({@code playerSubteamId}) und Platzierung, sonst nach Team (blau zuerst).
     */
    static Map<String, Object> view(String matchId, JsonNode stored, Set<String> viewed, Set<String> own) {
        JsonNode players = stored.path("players");
        boolean arena = false;
        for (JsonNode p : players) {
            arena |= p.path("subteam").asInt(0) > 0;
        }
        Map<Integer, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        Map<Integer, Integer> placement = new LinkedHashMap<>();
        Map<Integer, Boolean> wins = new LinkedHashMap<>();
        for (int slot = 0; slot < players.size(); slot++) {
            JsonNode p = players.get(slot);
            int group = arena ? p.path("subteam").asInt() : p.path("teamId").asInt();
            String puuid = p.path("puuid").asText("");
            boolean bot = puuid.isBlank() || BOT_PUUID.equals(puuid);
            List<Integer> items = new ArrayList<>();
            p.path("items").forEach(i -> {
                if (i.asInt() > 0) {
                    items.add(i.asInt());
                }
            });
            List<Integer> spells = new ArrayList<>();
            p.path("spells").forEach(s -> {
                if (s.asInt() > 0) {
                    spells.add(s.asInt());
                }
            });
            List<Integer> runes = new ArrayList<>();
            for (String field : List.of("keystone", "subStyle")) {
                if (p.path(field).asInt() > 0) {
                    runes.add(p.path(field).asInt());
                }
            }
            groups.computeIfAbsent(group, g -> new ArrayList<>()).add(Dto.obj("slot", slot, "bot", bot,
                    "name", p.path("name").asText(""), "tag", p.path("tag").asText(""),
                    "championKey", p.path("championId").asInt(), "championName", p.path("championName").asText(""),
                    "level", p.path("level").asInt(), "position", p.path("position").asText(""),
                    "kills", p.path("kills").asInt(), "deaths", p.path("deaths").asInt(), "assists", p.path("assists").asInt(),
                    "kp", p.path("kp").isNumber() ? Double.valueOf(Math.min(1, p.path("kp").asDouble())) : null,
                    "cs", p.path("cs").asInt(), "gold", p.path("gold").asInt(), "damage", p.path("damage").asInt(),
                    "taken", p.path("taken").asInt(), "vision", p.path("vision").asInt(),
                    "wardsPlaced", p.path("wardsPlaced").asInt(), "wardsKilled", p.path("wardsKilled").asInt(),
                    "controlWards", p.path("controlWards").asInt(),
                    "items", items, "spells", spells, "runes", runes,
                    "self", !bot && viewed.contains(puuid), "own", !bot && own.contains(puuid)));
            placement.putIfAbsent(group, p.path("placement").asInt(0));
            wins.putIfAbsent(group, p.path("win").asBoolean());
        }
        Map<Integer, JsonNode> teamInfo = new LinkedHashMap<>();
        stored.path("teams").forEach(t -> teamInfo.put(t.path("teamId").asInt(), t));
        List<Integer> order = new ArrayList<>(groups.keySet());
        order.sort(arena ? Comparator.comparingInt((Integer g) -> placement.get(g) <= 0 ? 99 : placement.get(g)) : Comparator.naturalOrder());
        List<Map<String, Object>> teams = new ArrayList<>();
        for (int group : order) {
            List<Map<String, Object>> members = groups.get(group);
            int kills = members.stream().mapToInt(m -> (Integer) m.get("kills")).sum();
            int gold = members.stream().mapToInt(m -> (Integer) m.get("gold")).sum();
            JsonNode info = arena ? null : teamInfo.get(group);
            List<Integer> bans = new ArrayList<>();
            Map<String, Object> objectives = new LinkedHashMap<>();
            if (info != null) {
                info.path("bans").forEach(b -> bans.add(b.asInt()));
                info.path("objectives").properties().forEach(e -> objectives.put(e.getKey(), e.getValue().asInt()));
            }
            teams.add(Dto.obj("side", arena ? "" : group == 100 ? "blue" : group == 200 ? "red" : "",
                    "placement", arena ? placement.get(group) : null, "win", wins.get(group),
                    "kills", kills, "gold", gold, "bans", bans, "objectives", objectives, "players", members));
        }
        long duration = Math.max(0, SummonerLookup.durationSeconds(stored));
        int queue = stored.path("queueId").asInt();
        return Dto.obj("id", matchId, "mode", SummonerLookup.modeLabel(queue, stored.path("gameMode").asText("")),
                "durationSec", duration, "arena", arena, "teams", teams);
    }
}
