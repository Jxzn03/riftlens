package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Verlauf eines Matches (match-v5 Timeline), je Match eine gzip-Datei unter {@code riot/timeline/<matchId>.json.gz}.
 * Geladen wird nur, wenn der Nutzer den Reiter öffnet.
 *
 * <p>Gespeichert und ausgegeben werden nur Platznummern ({@code slot} wie in {@link MatchParticipants}), keine PUUIDs.
 */
public final class MatchTimeline {

    private static final System.Logger LOG = System.getLogger(MatchTimeline.class.getName());
    // 1: falsche Plätze, 2: Gegner als Beteiligte an Monstern, 3: Fähigkeiten als Wards; ältere werden neu geladen
    // 4: ohne Kopfgeld je Kill, bleibt lesbar ({@link #outdated})
    static final int VERSION = 5;
    private static final int OLDEST_READABLE = 4;
    public static final String DIR = "riot/timeline";
    /**
     * Echte Wards. Riot meldet auch Objekte aus Fähigkeiten als Ward (z. B. Jinx-E, Fallen), die zählen nicht: Ein
     * Jinx kam so auf 91 statt 7 Wards.
     */
    private static final Set<String> WARD_TYPES = Set.of("YELLOW_TRINKET", "SIGHT_WARD", "CONTROL_WARD", "BLUE_TRINKET");

    /**
     * Kauf oder Verkauf eines Items.
     *
     * @param t Spielzeit in Sekunden
     */
    public record ItemEvent(int t, int id, boolean sold) {
    }

    /**
     * Verlauf eines Spielers; alle Zahlenreihen haben einen Wert je Eintrag in {@link View#times}.
     *
     * @param kills      wie {@code deaths} und {@code assists} bis zum Zeitpunkt zusammengezählt
     * @param objectives bis dahin Beteiligungen an Monstern und Gebäuden
     * @param wards      bis dahin platzierte und zerstörte Wards (nur echte, siehe {@link #WARD_TYPES})
     * @param skills     gelernte Fähigkeiten (1..4) in der Reihenfolge
     */
    public record Player(int slot, List<Integer> gold, List<Integer> xp, List<Integer> cs, List<Integer> level,
                         List<Integer> damage, List<Integer> taken, List<Integer> kills, List<Integer> deaths,
                         List<Integer> assists, List<Integer> objectives, List<Integer> wards, List<ItemEvent> items,
                         List<Integer> skills) {
    }

    /** Art eines Ereignisses; in Datei und Antwort klein geschrieben ({@code kill}, {@code monster}, {@code building}). */
    public enum EventType {
        KILL, MONSTER, BUILDING;

        @JsonValue
        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Ereignis für Zeitverlauf und Karte: Champion-Kill, Monster oder Gebäude.
     *
     * @param t          Spielzeit in Sekunden
     * @param team       Team, das den Erfolg erzielt hat (100 oder 200), {@code null}, wenn unbekannt
     * @param killer     Platz oder {@code null} (Vasallen, Türme)
     * @param victim     Platz des Getöteten, nur bei {@code kill}
     * @param assists    Plätze der Helfer
     * @param x          wie {@code y} die Kartenposition, ohne Angabe {@code null}
     * @param detail     Art des Monsters bzw. Gebäudes, bei {@code kill} {@code null}
     * @param firstBlood nur beim ersten Champion-Kill durch einen Spieler
     * @param bounty     Gold für den Kill ohne Assists und Shutdown, nur bei {@code kill}; fehlt in älteren Dateien
     * @param shutdown   zusätzliches Shutdown-Gold, sonst wie {@code bounty}
     */
    public record Event(int t, EventType type, Integer team, Integer killer, Integer victim, List<Integer> assists,
                        Integer x, Integer y, String detail, boolean firstBlood, Integer bounty, Integer shutdown) {
    }

    /**
     * @param times  Spielzeit je Messpunkt in Sekunden, beginnend bei 0
     * @param events Ereignisse in zeitlicher Reihenfolge
     */
    public record View(String id, List<Integer> times, List<Player> players, List<Event> events) {
    }

    /** Inhalt der Datei: wie {@link View}, mit Version statt Match-ID. */
    private record Stored(int v, List<Integer> times, List<Player> players, List<Event> events) {
    }

    private MatchTimeline() {
    }

    public static String cacheKey(String matchId) {
        return DIR + "/" + matchId + ".json.gz";
    }

    // ------------------------------------------------------------------ Verdichten

    /**
     * Anzeigeform aus Riots TimelineDto ({@code metadata} und {@code info}), leer ohne Messpunkte. Die Ereignisse eines
     * Messpunkts liegen vor dessen Zeit und zählen dort schon mit.
     */
    public static Optional<View> compact(String matchId, JsonNode timeline) {
        JsonNode frames = timeline.path("info").path("frames");
        Map<Integer, Series> players = new TreeMap<>();
        slots(timeline).forEach((participant, slot) -> players.put(participant, new Series(slot)));
        if (frames.isEmpty() || players.isEmpty()) {
            return Optional.empty();
        }
        // Auffangbecken für Ereignisse ohne Spieler (participantId 0: Vasallen, Türme).
        Series nobody = new Series(-1);
        List<Integer> times = new ArrayList<>();
        List<Event> events = new ArrayList<>();
        for (JsonNode frame : frames) {
            times.add(seconds(frame));
            for (JsonNode event : frame.path("events")) {
                apply(event, players, nobody);
                collect(event, players, events);
            }
            players.forEach((participant, series) ->
                    series.sample(frame.path("participantFrames").path(String.valueOf(participant))));
        }
        List<Player> out = players.values().stream().map(Series::player)
                .sorted(Comparator.comparingInt(Player::slot)).toList();
        return Optional.of(new View(matchId, times, out, events));
    }

    /** Übernimmt Champion-Kills, Monster und Gebäude in den Zeitverlauf. */
    private static void collect(JsonNode event, Map<Integer, Series> players, List<Event> events) {
        EventType type = switch (event.path("type").asText("")) {
            case "CHAMPION_KILL" -> EventType.KILL;
            case "ELITE_MONSTER_KILL" -> EventType.MONSTER;
            case "BUILDING_KILL" -> EventType.BUILDING;
            default -> null;
        };
        if (type == null) {
            return;
        }
        boolean kill = type == EventType.KILL;
        int killerId = event.path("killerId").asInt();
        Integer killer = slot(players, killerId);
        Integer victim = kill ? slot(players, event.path("victimId").asInt()) : null;
        // Hinrichtung ohne Champion: Der Erfolg zählt für die Gegenseite des Getöteten.
        Integer team = !kill ? objectiveTeam(event, players)
                : killer != null ? teamOf(players, killerId) : opponent(teamOf(players, event.path("victimId").asInt()));
        List<Integer> assists = new ArrayList<>();
        event.path("assistingParticipantIds").forEach(a -> {
            Integer slot = slot(players, a.asInt());
            // Riot nennt bei Monstern auch Gegner, die nur mitgeschlagen haben: kein Assist.
            if (slot != null && (kill || onSide(players, a.asInt(), team))) {
                assists.add(slot);
            }
        });
        String detail = switch (type) {
            case MONSTER -> event.path("monsterSubType").asText("").isEmpty()
                    ? text(event, "monsterType") : text(event, "monsterSubType");
            case BUILDING -> text(event, "buildingType");
            case KILL -> null;
        };
        boolean firstBlood = kill && killer != null && events.stream().noneMatch(Event::firstBlood);
        events.add(new Event(seconds(event), type, team, killer, victim, assists,
                coordinate(event, "x"), coordinate(event, "y"), detail, firstBlood,
                kill ? Integer.valueOf(event.path("bounty").asInt()) : null,
                kill ? Integer.valueOf(event.path("shutdownBounty").asInt()) : null));
    }

    /** Team mit dem Erfolg bei Monstern und Gebäuden. */
    private static Integer objectiveTeam(JsonNode event, Map<Integer, Series> players) {
        boolean monster = "ELITE_MONSTER_KILL".equals(event.path("type").asText(""));
        // Bei Gebäuden nennt teamId den Besitzer.
        int named = event.path(monster ? "killerTeamId" : "teamId").asInt();
        if (!isTeam(named)) {
            return teamOf(players, event.path("killerId").asInt());
        }
        return monster ? Integer.valueOf(named) : opponent(named);
    }

    private static boolean onSide(Map<Integer, Series> players, int participant, Integer team) {
        return team == null || team.equals(teamOf(players, participant));
    }

    private static Integer slot(Map<Integer, Series> players, int participant) {
        Series series = players.get(participant);
        return series == null ? null : series.slot;
    }

    /** Die Timeline nennt kein Team je Spieler: Riot zählt erst alle aus Team 100, dann alle aus Team 200. */
    private static Integer teamOf(Map<Integer, Series> players, int participant) {
        if (!players.containsKey(participant)) {
            return null;
        }
        return participant <= (players.size() + 1) / 2 ? 100 : 200;
    }

    private static boolean isTeam(int teamId) {
        return teamId == 100 || teamId == 200;
    }

    private static Integer opponent(Integer team) {
        return team == null ? null : team == 100 ? 200 : 100;
    }

    private static Integer coordinate(JsonNode event, String axis) {
        JsonNode value = event.path("position").path(axis);
        return value.isNumber() ? Integer.valueOf(value.asInt()) : null;
    }

    private static String text(JsonNode event, String field) {
        String value = event.path(field).asText("");
        return value.isEmpty() ? null : value;
    }

    /**
     * Platz je {@code participantId}: Riot zählt ab 1 in der Reihenfolge von {@code info.participants} des Matches, die
     * auch die gespeicherten Teilnehmer haben. Die Reihenfolge in {@code metadata.participants} der Timeline weicht davon
     * ab und taugt nicht (Kurven lägen beim falschen Champion).
     */
    private static Map<Integer, Integer> slots(JsonNode timeline) {
        Set<Integer> ids = new TreeSet<>();
        timeline.path("info").path("participants").forEach(p -> ids.add(p.path("participantId").asInt()));
        timeline.path("info").path("frames").path(0).path("participantFrames").fieldNames().forEachRemaining(name -> {
            if (name.matches("\\d{1,3}")) {
                ids.add(Integer.parseInt(name));
            }
        });
        Map<Integer, Integer> slots = new TreeMap<>();
        for (int id : ids) {
            if (id >= 1) {
                slots.put(id, id - 1);
            }
        }
        return slots;
    }

    private static void apply(JsonNode event, Map<Integer, Series> players, Series nobody) {
        Series actor = players.getOrDefault(event.path("participantId").asInt(), nobody);
        switch (event.path("type").asText("")) {
            case "CHAMPION_KILL" -> {
                players.getOrDefault(event.path("killerId").asInt(), nobody).kills++;
                players.getOrDefault(event.path("victimId").asInt(), nobody).deaths++;
                event.path("assistingParticipantIds").forEach(a -> players.getOrDefault(a.asInt(), nobody).assists++);
            }
            case "ELITE_MONSTER_KILL", "BUILDING_KILL" -> {
                Set<Integer> involved = new LinkedHashSet<>();
                involved.add(event.path("killerId").asInt());
                event.path("assistingParticipantIds").forEach(a -> involved.add(a.asInt()));
                Integer team = objectiveTeam(event, players);
                involved.stream().filter(id -> onSide(players, id, team))
                        .forEach(id -> players.getOrDefault(id, nobody).objectives++);
            }
            case "WARD_PLACED", "WARD_KILL" -> {
                if (WARD_TYPES.contains(event.path("wardType").asText(""))) {
                    String who = "WARD_PLACED".equals(event.path("type").asText()) ? "creatorId" : "killerId";
                    players.getOrDefault(event.path(who).asInt(), nobody).wards++;
                }
            }
            case "ITEM_PURCHASED" -> actor.items.add(new ItemEvent(seconds(event), event.path("itemId").asInt(), false));
            case "ITEM_SOLD" -> actor.items.add(new ItemEvent(seconds(event), event.path("itemId").asInt(), true));
            case "ITEM_UNDO" -> actor.undo(event.path("beforeId").asInt(), event.path("afterId").asInt());
            case "SKILL_LEVEL_UP" -> {
                int skill = event.path("skillSlot").asInt();
                if ("NORMAL".equals(event.path("levelUpType").asText("")) && skill >= 1 && skill <= 4) {
                    actor.skills.add(skill);
                }
            }
            default -> {
                // übrige Ereignisse (u. a. ITEM_DESTROYED) zeigt die Timeline nicht
            }
        }
    }

    private static int seconds(JsonNode withTimestamp) {
        return (int) (withTimestamp.path("timestamp").asLong() / 1000);
    }

    /** Sammelt den Verlauf eines Spielers. */
    private static final class Series {

        private final int slot;
        private final List<Integer> gold = new ArrayList<>();
        private final List<Integer> xp = new ArrayList<>();
        private final List<Integer> cs = new ArrayList<>();
        private final List<Integer> level = new ArrayList<>();
        private final List<Integer> damage = new ArrayList<>();
        private final List<Integer> taken = new ArrayList<>();
        private final List<Integer> killSeries = new ArrayList<>();
        private final List<Integer> deathSeries = new ArrayList<>();
        private final List<Integer> assistSeries = new ArrayList<>();
        private final List<Integer> objectiveSeries = new ArrayList<>();
        private final List<Integer> wardSeries = new ArrayList<>();
        private final List<ItemEvent> items = new ArrayList<>();
        private final List<Integer> skills = new ArrayList<>();
        private int kills;
        private int deaths;
        private int assists;
        private int objectives;
        private int wards;

        Series(int slot) {
            this.slot = slot;
        }

        /** Messpunkt: Werte aus dem {@code participantFrame} und der bisherige Stand der Zähler. */
        void sample(JsonNode frame) {
            gold.add(frame.path("totalGold").asInt());
            xp.add(frame.path("xp").asInt());
            cs.add(frame.path("minionsKilled").asInt() + frame.path("jungleMinionsKilled").asInt());
            level.add(frame.path("level").asInt());
            damage.add(frame.path("damageStats").path("totalDamageDoneToChampions").asInt());
            taken.add(frame.path("damageStats").path("totalDamageTaken").asInt());
            killSeries.add(kills);
            deathSeries.add(deaths);
            assistSeries.add(assists);
            objectiveSeries.add(objectives);
            wardSeries.add(wards);
        }

        /**
         * Rückgängig im Laden: {@code beforeId} ist der zurückgegebene Kauf; beim zurückgenommenen Verkauf ist es 0 und
         * {@code afterId} das Item, das wieder da ist.
         */
        void undo(int beforeId, int afterId) {
            if (beforeId > 0 && removeLast(beforeId, false)) {
                return;
            }
            if (afterId > 0) {
                removeLast(afterId, true);
            }
        }

        private boolean removeLast(int id, boolean sold) {
            for (int i = items.size() - 1; i >= 0; i--) {
                if (items.get(i).id() == id && items.get(i).sold() == sold) {
                    items.remove(i);
                    return true;
                }
            }
            return false;
        }

        Player player() {
            return new Player(slot, gold, xp, cs, level, damage, taken, killSeries, deathSeries, assistSeries,
                    objectiveSeries, wardSeries, items, skills);
        }
    }

    // ------------------------------------------------------------------ Speichern / Lesen

    /** Speichert die Timeline. Ein Fehler wird nur protokolliert: Beim nächsten Öffnen wird neu geladen. */
    public static void tryStore(FileCache cache, View view) {
        if (!MatchParticipants.isMatchId(view.id())) {
            return;
        }
        try {
            cache.writeBytes(FileCache.GLOBAL, cacheKey(view.id()),
                    Json.gzip(Json.MAPPER.valueToTree(new Stored(VERSION, view.times(), view.players(), view.events()))));
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Timeline von " + view.id() + " nicht gespeichert: " + e.getMessage());
        }
    }

    /** Stammt die Timeline aus einer älteren Datei ohne Kopfgeld je Kill? */
    static boolean outdated(View view) {
        return view.events().stream().anyMatch(e -> e.type() == EventType.KILL && e.bounty() == null);
    }

    /** Gespeicherte Timeline oder leer (fehlt, beschädigt oder anderes Format). */
    public static Optional<View> read(FileCache cache, String matchId) {
        Optional<JsonNode> root = RiotMatch.readVersioned(cache, cacheKey(matchId), OLDEST_READABLE, VERSION);
        if (root.isEmpty()) {
            return Optional.empty();
        }
        try {
            Stored stored = Json.MAPPER.treeToValue(root.get(), Stored.class);
            return stored.times() == null || stored.players() == null || stored.events() == null ? Optional.empty()
                    : Optional.of(new View(matchId, stored.times(), stored.players(), stored.events()));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
