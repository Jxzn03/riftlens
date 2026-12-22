package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 *
 * <p>Version 2 speichert zusätzlich die erweiterten Werte ({@link Advanced}) und {@code remake}. Version 1 bleibt
 * lesbar und wird beim Aufklappen neu geladen, wenn Riot erreichbar ist.
 */
public final class MatchParticipants {

    private static final System.Logger LOG = System.getLogger(MatchParticipants.class.getName());
    static final int VERSION = 2;
    public static final String DIR = "riot/participants";
    /** Riot-Match-ID, z. B. {@code EUW1_7012345678}. */
    private static final Pattern MATCH_ID = Pattern.compile("[A-Z0-9]{2,6}_\\d{1,15}");
    /** Ziele je Team aus {@code teams[].objectives}, jeweils die Anzahl ({@code kills}). */
    private static final List<String> OBJECTIVES = List.of("champion", "tower", "inhibitor", "dragon", "baron", "horde",
            "riftHerald", "atakhan");

    /** Erweiterte Werte aus dem Teilnehmer selbst: Name in der Anzeige und Feld bei Riot. */
    private static final Map<String, String> ADV_PARTICIPANT = Map.ofEntries(
            Map.entry("damagePhysical", "physicalDamageDealtToChampions"),
            Map.entry("damageMagic", "magicDamageDealtToChampions"),
            Map.entry("damageTrue", "trueDamageDealtToChampions"),
            Map.entry("damageObjectives", "damageDealtToObjectives"),
            Map.entry("damageTurrets", "damageDealtToTurrets"),
            Map.entry("turretTakedowns", "turretTakedowns"),
            Map.entry("mitigated", "damageSelfMitigated"),
            Map.entry("healTeam", "totalHealsOnTeammates"),
            Map.entry("shieldTeam", "totalDamageShieldedOnTeammates"),
            Map.entry("ccTime", "timeCCingOthers"),
            Map.entry("deadTime", "totalTimeSpentDead"),
            Map.entry("largestMultiKill", "largestMultiKill"));
    /** Erweiterte Werte aus {@code challenges} (fehlt in manchen Modi). */
    private static final Map<String, String> ADV_CHALLENGES = Map.of(
            "afkMate", "hadAfkTeammate",
            "damageShare", "teamDamagePercentage",
            "maxCsAdvantage", "maxCsAdvantageOnLaneOpponent",
            "plates", "turretPlatesTaken",
            "soloKills", "soloKills",
            "visionPerMinute", "visionScorePerMinute");
    /** Einsätze der vier Fähigkeiten und der zwei Beschwörerzauber, in dieser Reihenfolge. */
    private static final List<String> CASTS = List.of("spell1Casts", "spell2Casts", "spell3Casts", "spell4Casts",
            "summoner1Casts", "summoner2Casts");
    /** Ping-Arten; bei Riot jeweils mit der Endung {@code Pings}. */
    private static final List<String> PINGS = List.of("allIn", "assistMe", "basic", "command", "danger", "enemyMissing",
            "enemyVision", "getBack", "hold", "needVision", "onMyWay", "push", "retreat", "visionCleared");

    /** Werte je Spieler aus der Timeline statt aus match-v5. */
    private static final List<String> TIMELINE_FIELDS = List.of("moments");
    /** Splitter der Runenseite in dieser Reihenfolge ({@code perks.statPerks}). */
    private static final List<String> SHARDS = List.of("offense", "flex", "defense");

    /**
     * Ganze Runenseite eines Spielers.
     *
     * @param perks  gewählte Runen, erst die des Hauptpfads, dann die des Nebenpfads
     * @param shards Splitter Angriff, Flex, Verteidigung; {@code null}, wenn Riot keine liefert
     */
    public record RunePage(Integer primaryStyle, Integer subStyle, List<Integer> perks, List<Integer> shards) {
    }

    /**
     * Erweiterte Werte eines Spielers. Was Riot nicht liefert, ist {@code null} (nicht 0).
     *
     * @param damageShare Anteil am Teamschaden (0..1)
     * @param ccTime      Sekunden
     * @param deadTime    Sekunden
     * @param casts       Q, W, E, R, Zauber 1, Zauber 2
     * @param pings       Ping-Art auf Anzahl, nur Werte über 0
     */
    public record Advanced(Integer damagePhysical, Integer damageMagic, Integer damageTrue, Double damageShare,
                           Integer damageObjectives, Integer damageTurrets, Integer turretTakedowns, Integer mitigated,
                           Integer healTeam, Integer shieldTeam, Integer ccTime, Integer deadTime, Integer csAt10,
                           Double maxCsAdvantage, Integer plates, Integer soloKills, Double visionPerMinute,
                           Integer largestMultiKill, Boolean firstBlood, List<Integer> casts,
                           Map<String, Integer> pings, RunePage runePage) {
    }

    /**
     * Ein Spieler in der Anzeige, ohne PUUID; {@code slot} ist sein Platz in der gespeicherten Liste.
     *
     * @param adv erweiterte Werte, {@code null} bei einer Datei der Version 1
     * @param afk Riot meldet bei genau seinen vier Mitspielern einen AFK-Mitspieler; ältere Dateien kennen das nicht
     */
    public record Player(int slot, boolean bot, String name, String tag, int championKey, String championName, int level,
                         String position, int kills, int deaths, int assists, Double kp, int cs, int gold, int damage,
                         int taken, int vision, int wardsPlaced, int wardsKilled, int controlWards, List<Integer> items,
                         List<Integer> spells, List<Integer> runes, boolean self, boolean own, Advanced adv,
                         boolean afk) {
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

    /**
     * @param detailed die Datei hat die aktuelle Version, die Spieler tragen {@link Advanced}
     * @param remake   Spiel früh abgebrochen (bei Version 1 unbekannt, dann {@code false})
     * @param ratings  Wertung je {@code slot} ({@link MatchRating}), leer, wenn nicht bewertbar
     * @param gameMode {@code gameMode} von Riot für Wertung und Siegchance; {@code mode} ist die Beschriftung
     */
    public record View(String id, String mode, long durationSec, boolean arena, boolean detailed, boolean remake,
                       List<Team> teams, Map<Integer, MatchRating.Rating> ratings, @JsonIgnore String gameMode) {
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
        boolean remake = false;
        ArrayNode players = out.putArray("players");
        for (JsonNode p : info.path("participants")) {
            remake |= p.path("gameEndedInEarlySurrender").asBoolean(false);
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
            compactAdvanced(p, player.putObject("adv"));
        }
        out.put("remake", remake);
        return out;
    }

    /** Erweiterte Werte eines Teilnehmers; gespeichert wird nur, was Riot liefert. */
    private static void compactAdvanced(JsonNode p, ObjectNode adv) {
        JsonNode challenges = p.path("challenges");
        ADV_PARTICIPANT.forEach((name, field) -> copyNumber(p.path(field), adv, name));
        ADV_CHALLENGES.forEach((name, field) -> copyNumber(challenges.path(field), adv, name));
        JsonNode lane = challenges.path("laneMinionsFirst10Minutes");
        JsonNode jungle = challenges.path("jungleCsBefore10Minutes");
        if (lane.isNumber() || jungle.isNumber()) {
            adv.put("csAt10", (int) Math.round(lane.asDouble(0) + jungle.asDouble(0)));
        }
        if (p.path("firstBloodKill").isBoolean()) {
            adv.put("firstBlood", p.path("firstBloodKill").asBoolean());
        }
        if (CASTS.stream().anyMatch(field -> p.path(field).isNumber())) {
            ArrayNode casts = adv.putArray("casts");
            for (String field : CASTS) {
                if (p.path(field).isNumber()) {
                    casts.add(p.path(field).asInt());
                } else {
                    casts.addNull();
                }
            }
        }
        if (PINGS.stream().anyMatch(name -> p.path(name + "Pings").isNumber())) {
            ObjectNode pings = adv.putObject("pings");
            for (String name : PINGS) {
                int count = p.path(name + "Pings").asInt();
                if (count > 0) {
                    pings.put(name, count);
                }
            }
        }
        compactRunePage(p.path("perks"), adv);
    }

    /** Runenseite; ohne Hauptpfad (Modi ohne Runen) fehlt sie. */
    private static void compactRunePage(JsonNode perks, ObjectNode adv) {
        JsonNode styles = perks.path("styles");
        if (styles.path(0).path("style").asInt() <= 0) {
            return;
        }
        ObjectNode page = adv.putObject("runePage");
        copyNumber(styles.path(0).path("style"), page, "primaryStyle");
        copyNumber(styles.path(1).path("style"), page, "subStyle");
        ArrayNode selected = page.putArray("perks");
        for (JsonNode style : styles) {
            style.path("selections").forEach(s -> {
                if (s.path("perk").asInt() > 0) {
                    selected.add(s.path("perk").asInt());
                }
            });
        }
        JsonNode statPerks = perks.path("statPerks");
        if (SHARDS.stream().anyMatch(name -> statPerks.path(name).isNumber())) {
            ArrayNode shards = page.putArray("shards");
            for (String name : SHARDS) {
                if (statPerks.path(name).isNumber()) {
                    shards.add(statPerks.path(name).asInt());
                } else {
                    shards.addNull();
                }
            }
        }
    }

    private static void copyNumber(JsonNode value, ObjectNode to, String name) {
        if (value.isNumber()) {
            to.set(name, value);
        }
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
            ObjectNode fresh = compact(info);
            read(cache, matchId).ifPresent(old -> keepTimelineValues(old, fresh));
            cache.writeBytes(FileCache.GLOBAL, cacheKey(matchId), Json.gzip(fresh));
        }
    }

    /** Neu geladene Teilnehmer behalten die Werte aus der Timeline; match-v5 liefert sie nicht. */
    private static void keepTimelineValues(JsonNode old, ObjectNode fresh) {
        JsonNode players = fresh.path("players");
        for (int slot = 0; slot < players.size(); slot++) {
            JsonNode before = old.path("players").path(slot);
            if (before.path("puuid").asText("").equals(players.get(slot).path("puuid").asText())) {
                RiotMatch.copy(before, (ObjectNode) players.get(slot), TIMELINE_FIELDS);
            }
        }
        RiotMatch.copy(old, fresh, List.of(MonsterChances.FIELD));
    }

    /**
     * Ergänzt die Zeitpunkte für die Rekorde ({@link MatchMoments}) und den Spielstand vor Drachen, Grubs und Herolden
     * ({@link MonsterChances}, für die Wertung) aus der Timeline und speichert beides bei den Teilnehmern: Die Timeline
     * selbst fällt früher aus dem Cache. Passt sie nicht, bleibt alles, wie es ist.
     */
    static JsonNode withTimeline(FileCache cache, String matchId, JsonNode stored, MatchTimeline.View timeline) {
        Map<Integer, MatchMoments> moments = MatchMoments.of(timeline);
        JsonNode copy = stored.deepCopy();
        for (int slot = 0; slot < copy.path("players").size(); slot++) {
            if (!moments.containsKey(slot)) {
                return stored;
            }
            ((ObjectNode) copy.path("players").get(slot)).set("moments", Json.MAPPER.valueToTree(moments.get(slot)));
        }
        MonsterChances.states(view(matchId, stored, Set.of(), Set.of()).teams(), timeline)
                .ifPresent(states -> ((ObjectNode) copy).set(MonsterChances.FIELD, states));
        if (copy.equals(stored)) {
            return stored; // nichts Neues, z. B. ohne eindeutigen Jungler: nicht bei jedem Aufruf neu schreiben und melden
        }
        try {
            cache.writeBytes(FileCache.GLOBAL, cacheKey(matchId), Json.gzip(copy));
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Timeline-Werte von " + matchId + " nicht gespeichert: " + e.getMessage());
        }
        return copy;
    }

    static boolean contains(FileCache cache, String matchId) {
        return cache.contains(FileCache.GLOBAL, cacheKey(matchId));
    }

    /** Gespeicherte Teilnehmer (Version 1 oder 2) oder leer (fehlt, beschädigt oder anderes Format). */
    public static Optional<JsonNode> read(FileCache cache, String matchId) {
        return RiotMatch.readVersioned(cache, cacheKey(matchId), 1, VERSION);
    }

    /** Enthält der gespeicherte Stand die erweiterten Werte (aktuelle Version)? */
    public static boolean isDetailed(JsonNode stored) {
        return stored.path("v").asInt() == VERSION;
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
        boolean detailed = isDetailed(stored);
        boolean arena = false;
        for (JsonNode p : players) {
            arena |= p.path("subteam").asInt(0) > 0;
        }
        // Teamschaden für den Schadensanteil, falls Riot ihn nicht mitliefert.
        Map<Integer, Integer> teamDamage = new HashMap<>();
        for (JsonNode p : players) {
            teamDamage.merge(group(p, arena), p.path("damage").asInt(), Integer::sum);
        }
        Map<Integer, List<Player>> groups = new LinkedHashMap<>();
        Map<Integer, Integer> placement = new LinkedHashMap<>();
        Map<Integer, Boolean> wins = new LinkedHashMap<>();
        for (int slot = 0; slot < players.size(); slot++) {
            JsonNode p = players.get(slot);
            int group = group(p, arena);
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
                    items, spells, runes, !bot && viewed.contains(puuid), !bot && own.contains(puuid),
                    detailed ? advanced(p, teamDamage.get(group)) : null, !arena && slot == afk(players, group)));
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
        boolean remake = stored.path("remake").asBoolean(false);
        int queue = stored.path("queueId").asInt();
        String gameMode = stored.path("gameMode").asText("");
        return new View(matchId, MatchRow.modeLabel(queue, gameMode), duration, arena, detailed, remake, teams,
                MatchRating.rate(arena, detailed, remake, gameMode, duration, teams,
                        MonsterChances.expectedBlueShare(stored)), gameMode);
    }

    /**
     * Platz des AFK-Spielers im Team oder -1. Riot sagt nur „hatte einen AFK-Mitspieler“: Melden das vier von fünf, ist es
     * der fünfte. Bei zwei AFK-Spielern melden es alle, dann bleibt offen, wer es war.
     */
    private static int afk(JsonNode players, int team) {
        int size = 0;
        int reports = 0;
        int silent = -1;
        for (int slot = 0; slot < players.size(); slot++) {
            if (group(players.get(slot), false) == team) {
                size++;
                if (players.get(slot).path("adv").path("afkMate").asInt() > 0) {
                    reports++;
                } else {
                    silent = slot;
                }
            }
        }
        return size == 5 && reports == 4 ? silent : -1;
    }

    /** Gruppe eines Spielers: Team, in der Arena das Duo. */
    private static int group(JsonNode player, boolean arena) {
        return player.path(arena ? "subteam" : "teamId").asInt();
    }

    private static Advanced advanced(JsonNode player, int teamDamage) {
        JsonNode adv = player.path("adv");
        Double share = decimal(adv, "damageShare");
        if (share == null && teamDamage > 0) {
            share = (double) player.path("damage").asInt() / teamDamage;
        }
        Map<String, Integer> pings = null;
        if (adv.path("pings").isObject()) {
            pings = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : adv.path("pings").properties()) {
                pings.put(e.getKey(), e.getValue().asInt());
            }
        }
        return new Advanced(integer(adv, "damagePhysical"), integer(adv, "damageMagic"), integer(adv, "damageTrue"),
                share, integer(adv, "damageObjectives"), integer(adv, "damageTurrets"),
                integer(adv, "turretTakedowns"), integer(adv, "mitigated"), integer(adv, "healTeam"),
                integer(adv, "shieldTeam"), integer(adv, "ccTime"), integer(adv, "deadTime"), integer(adv, "csAt10"),
                decimal(adv, "maxCsAdvantage"), integer(adv, "plates"), integer(adv, "soloKills"),
                decimal(adv, "visionPerMinute"), integer(adv, "largestMultiKill"),
                adv.path("firstBlood").isBoolean() ? Boolean.valueOf(adv.path("firstBlood").asBoolean()) : null,
                numbers(adv.path("casts")), pings, runePage(adv.path("runePage")));
    }

    private static RunePage runePage(JsonNode page) {
        return page.isObject() ? new RunePage(integer(page, "primaryStyle"), integer(page, "subStyle"),
                numbers(page.path("perks")), numbers(page.path("shards"))) : null;
    }

    /** Zahlenliste mit Lücken ({@code null}) oder {@code null}, wenn die Liste fehlt. */
    private static List<Integer> numbers(JsonNode array) {
        if (!array.isArray()) {
            return null;
        }
        List<Integer> out = new ArrayList<>();
        for (JsonNode value : array) {
            out.add(value.isNumber() ? Integer.valueOf(value.asInt()) : null);
        }
        return out;
    }

    private static Integer integer(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNumber() ? Integer.valueOf(value.asInt()) : null;
    }

    private static Double decimal(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNumber() ? Double.valueOf(value.asDouble()) : null;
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
