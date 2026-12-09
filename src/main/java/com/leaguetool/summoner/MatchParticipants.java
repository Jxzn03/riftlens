package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.IOException;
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

/**
 * Alle Teilnehmer eines Matches (wie op.gg beim Aufklappen), je Match eine eigene gzip-Datei unter
 * {@code riot/participants/<matchId>.json.gz}. Getrennt von der Historie, damit diese klein bleibt: Statistik und
 * Empfehlungen lesen sie ständig, die Teilnehmer braucht nur das Aufklappen eines Matches.
 *
 * <p>Die PUUIDs bleiben in der Datei und im Backend; die Anzeige bekommt Platznummern ({@code slot}).
 */
public final class MatchParticipants {

    private static final System.Logger LOG = System.getLogger(MatchParticipants.class.getName());
    static final int VERSION = 1;
    public static final String DIR = "riot/participants";
    /** Riot-Match-ID, z. B. {@code EUW1_7012345678}. */
    private static final Pattern MATCH_ID = Pattern.compile("[A-Z0-9]{2,6}_\\d{1,15}");
    /** Ziele je Team aus {@code teams[].objectives}, jeweils die Anzahl ({@code kills}). */
    private static final List<String> OBJECTIVES = List.of("champion", "tower", "inhibitor", "dragon", "baron", "horde",
            "riftHerald", "atakhan");

    /** Ein Spieler in der Anzeige, ohne PUUID; {@code slot} ist sein Platz in der gespeicherten Liste. */
    public record Player(int slot, boolean bot, String name, String tag, int championKey, String championName, int level,
                         String position, int kills, int deaths, int assists, Double kp, int cs, int gold, int damage,
                         int taken, int vision, int wardsPlaced, int wardsKilled, int controlWards, List<Integer> items,
                         List<Integer> spells, List<Integer> runes, boolean self, boolean own) {
    }

    /**
     * Ein Team, in der Arena ein Duo.
     *
     * @param side      {@code blue}, {@code red}, in der Arena leer
     * @param placement Platz in der Arena, sonst {@code null}
     */
    public record Team(String side, Integer placement, boolean win, int kills, int gold, List<Integer> bans,
                       Map<String, Integer> objectives, List<Player> players) {
    }

    public record View(String id, String mode, long durationSec, boolean arena, List<Team> teams) {
    }

    private MatchParticipants() {
    }

    public static String cacheKey(String matchId) {
        return DIR + "/" + matchId + ".json.gz";
    }

    public static boolean isMatchId(String id) {
        return id != null && MATCH_ID.matcher(id).matches();
    }

    // ------------------------------------------------------------------ Speichern / Lesen

    /** Kompakte Form aus dem {@code info}-Teil eines MatchDto: alle Teilnehmer mit den Werten der Anzeige. */
    public static ObjectNode compact(JsonNode info) {
        ObjectNode out = Json.MAPPER.createObjectNode().put("v", VERSION);
        RiotMatch.copy(info, out, RiotMatch.INFO_FIELDS);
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

    /**
     * Teilnehmer aus derselben Antwort ohne weiteren Aufruf speichern (zum Aufklappen in der Match-Liste). Ein Fehler
     * wird nur protokolliert: Beim Aufklappen wird das Match dann nachgeladen.
     */
    public static void tryStore(FileCache cache, String matchId, JsonNode info) {
        try {
            store(cache, matchId, info);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Teilnehmer von " + matchId + " nicht gespeichert: " + e.getMessage());
        }
    }

    /** Speichert die Teilnehmer eines frisch geladenen Matches. */
    static void store(FileCache cache, String matchId, JsonNode info) throws IOException {
        if (isMatchId(matchId) && info.path("participants").size() > 0) {
            cache.writeBytes(FileCache.GLOBAL, cacheKey(matchId), Json.gzip(compact(info)));
        }
    }

    static boolean contains(FileCache cache, String matchId) {
        return cache.contains(FileCache.GLOBAL, cacheKey(matchId));
    }

    /** Gespeicherte Teilnehmer oder leer (fehlt, beschädigt oder anderes Format). */
    public static Optional<JsonNode> read(FileCache cache, String matchId) {
        Optional<Path> file = cache.file(FileCache.GLOBAL, cacheKey(matchId));
        if (file.isEmpty()) {
            return Optional.empty();
        }
        try {
            JsonNode root = Json.gunzip(Files.readAllBytes(file.get()));
            return root != null && root.path("v").asInt() == VERSION ? Optional.of(root) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** PUUID des Spielers auf Platz {@code slot} oder leer (Bot, unbekannt). */
    public static Optional<String> puuid(JsonNode stored, int slot) {
        JsonNode players = stored.path("players");
        if (slot < 0 || slot >= players.size()) {
            return Optional.empty();
        }
        String puuid = players.get(slot).path("puuid").asText("");
        return RiotMatch.isPlayer(puuid) ? Optional.of(puuid) : Optional.empty();
    }

    // ------------------------------------------------------------------ Anzeige

    /**
     * Teams mit Spielern für die Anzeige, ohne PUUIDs. {@code viewed}: angezeigte Konten (hervorgehoben), {@code own}:
     * eigene Konten. Arena gruppiert nach Duo ({@code playerSubteamId}) und Platzierung, sonst nach Team (blau zuerst).
     */
    public static View view(String matchId, JsonNode stored, Set<String> viewed, Set<String> own) {
        JsonNode players = stored.path("players");
        boolean arena = false;
        for (JsonNode p : players) {
            arena |= p.path("subteam").asInt(0) > 0;
        }
        Map<Integer, List<Player>> groups = new LinkedHashMap<>();
        Map<Integer, Integer> placement = new LinkedHashMap<>();
        Map<Integer, Boolean> wins = new LinkedHashMap<>();
        for (int slot = 0; slot < players.size(); slot++) {
            JsonNode p = players.get(slot);
            int group = arena ? p.path("subteam").asInt() : p.path("teamId").asInt();
            String puuid = p.path("puuid").asText("");
            boolean bot = !RiotMatch.isPlayer(puuid);
            List<Integer> items = ids(p.path("items"));
            List<Integer> spells = ids(p.path("spells"));
            List<Integer> runes = ids(List.of(p.path("keystone"), p.path("subStyle")));
            groups.computeIfAbsent(group, g -> new ArrayList<>()).add(new Player(slot, bot,
                    p.path("name").asText(""), p.path("tag").asText(""),
                    p.path("championId").asInt(), p.path("championName").asText(""),
                    p.path("level").asInt(), p.path("position").asText(""),
                    p.path("kills").asInt(), p.path("deaths").asInt(), p.path("assists").asInt(),
                    p.path("kp").isNumber() ? Double.valueOf(Math.min(1, p.path("kp").asDouble())) : null,
                    p.path("cs").asInt(), p.path("gold").asInt(), p.path("damage").asInt(),
                    p.path("taken").asInt(), p.path("vision").asInt(),
                    p.path("wardsPlaced").asInt(), p.path("wardsKilled").asInt(), p.path("controlWards").asInt(),
                    items, spells, runes, !bot && viewed.contains(puuid), !bot && own.contains(puuid)));
            placement.putIfAbsent(group, p.path("placement").asInt(0));
            wins.putIfAbsent(group, p.path("win").asBoolean());
        }
        Map<Integer, JsonNode> teamInfo = new LinkedHashMap<>();
        stored.path("teams").forEach(t -> teamInfo.put(t.path("teamId").asInt(), t));
        List<Integer> order = new ArrayList<>(groups.keySet());
        order.sort(arena ? Comparator.comparingInt((Integer g) -> placement.get(g) <= 0 ? 99 : placement.get(g)) : Comparator.naturalOrder());
        List<Team> teams = new ArrayList<>();
        for (int group : order) {
            List<Player> members = groups.get(group);
            int kills = members.stream().mapToInt(Player::kills).sum();
            int gold = members.stream().mapToInt(Player::gold).sum();
            JsonNode info = arena ? null : teamInfo.get(group);
            List<Integer> bans = new ArrayList<>();
            Map<String, Integer> objectives = new LinkedHashMap<>();
            if (info != null) {
                info.path("bans").forEach(b -> bans.add(b.asInt()));
                info.path("objectives").properties().forEach(e -> objectives.put(e.getKey(), e.getValue().asInt()));
            }
            teams.add(new Team(arena ? "" : RiotMatch.side(group),
                    arena ? placement.get(group) : null, wins.get(group), kills, gold, bans, objectives, members));
        }
        long duration = Math.max(0, MatchRow.durationSeconds(stored));
        int queue = stored.path("queueId").asInt();
        return new View(matchId, MatchRow.modeLabel(queue, stored.path("gameMode").asText("")), duration, arena, teams);
    }

    /** Gesetzte IDs (Items, Zauber, Runen); 0 steht für einen leeren Platz. */
    private static List<Integer> ids(Iterable<JsonNode> values) {
        List<Integer> out = new ArrayList<>();
        values.forEach(v -> {
            if (v.asInt() > 0) {
                out.add(v.asInt());
            }
        });
        return out;
    }
}
