package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.model.Role;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Ein Match aus Sicht eines Spielers, so wie die Oberfläche es bekommt, gelesen aus der gespeicherten Form
 * ({@link SummonerHistory}). Dazu die Regeln, die für jedes Match gelten (Dauer, Remake, Übungstool, Queue-Namen).
 *
 * @param role    Position oder {@code null} (z. B. ARAM); in der Antwort als Beschriftung {@code position}
 * @param details {@code null} bei Einträgen im alten Schema; dann fehlen ihre Felder in der Antwort
 * @param account Kontonummer in der Übersicht aller eigenen Konten, sonst {@code null}
 * @param matchId reine Match-ID, wenn {@code id} je Konto eindeutig gemacht ist, sonst {@code null}
 * @param mates   Verweise in die Liste der häufigen Mitspieler; {@code null}, solange keine bestimmt sind
 */
public record MatchRow(String id, int queueId, String mode, boolean remake, int championKey, String championName, boolean win,
                int kills, int deaths, int assists, int cs, long durationSec, long endedAt, long startedAt,
                @JsonIgnore Role role, List<Integer> items, List<Integer> spells,
                @JsonUnwrapped Details details,
                @JsonInclude(JsonInclude.Include.NON_NULL) Integer account,
                @JsonInclude(JsonInclude.Include.NON_NULL) String matchId,
                @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> mates) {

    /**
     * Werte für Champions-Tabelle und Spielstil (wie op.gg): Seite, Kill-Beteiligung, Schaden und Anteil, Vision, Gold,
     * Mehrfachkills, Lane-Vorsprung, der Champion des Lane-Gegners, die Casts je Taste und ob das Spiel durch
     * Aufgabe endete ({@code surrender}, gleich auf welcher Seite). Fehlende Riot-Felder bleiben {@code null}.
     */
    record Details(String side, Double kp, long damage, Double damageShare, long damageTaken, long gold, int vision,
                   int wardsPlaced, int wardsKilled, int controlWards, List<Integer> multi, Integer soloKills,
                   Boolean laneLead, Opponent opponent,
                   @JsonIgnore List<Integer> enemies,
                   @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> casts,
                   @JsonInclude(JsonInclude.Include.NON_NULL) Records records,
                   @JsonInclude(JsonInclude.Include.NON_NULL) Boolean surrender) {
        /** Ohne Gegner-Champions, Casts, Rekordwerte und Aufgabe (Einträge, die vor deren Speicherung entstanden sind). */
        Details(String side, Double kp, long damage, Double damageShare, long damageTaken, long gold, int vision,
                int wardsPlaced, int wardsKilled, int controlWards, List<Integer> multi, Integer soloKills,
                Boolean laneLead, Opponent opponent) {
            this(side, kp, damage, damageShare, damageTaken, gold, vision, wardsPlaced, wardsKilled, controlWards, multi,
                    soloKills, laneLead, opponent, null, null, null, null);
        }
    }

    /**
     * Werte nur für die Rekorde.
     *
     * @param spree längste Killserie ohne Tod
     * @param alive längste Zeit am Leben in Sekunden, ohne Tod die ganze Spieldauer (Riot meldet dann 0)
     */
    record Records(int barons, int dragons, int spree, int crit, int heal, long alive) {
    }

    /** Champion des Lane-Gegners. */
    record Opponent(int key, String name) {
    }

    /** Matches unter dieser Dauer (Sekunden) gelten als Remake. */
    static final int MIN_DURATION_SEC = 300;
    private static final int PRACTICE_TOOL_QUEUE = 3140;
    /** Nach Riots offizieller Liste (static.developer.riotgames.com/docs/lol/queues.json). */
    private static final Map<Integer, String> QUEUES = Map.ofEntries(
            Map.entry(0, "Custom Games"), Map.entry(1710, "Arena"), Map.entry(400, "Normal Draft"), Map.entry(420, "Ranked Solo/Duo"), Map.entry(430, "Normal Blind"),
            Map.entry(440, "Ranked Flex"), Map.entry(450, "ARAM"), Map.entry(480, "Swiftplay"), Map.entry(490, "Quickplay"),
            Map.entry(700, "Clash"), Map.entry(710, "5v5 Teamranked"), Map.entry(720, "ARAM Clash"), Map.entry(900, "ARURF"), Map.entry(1020, "One for All"),
            Map.entry(1300, "Nexus Blitz"), Map.entry(1700, "Arena"), Map.entry(1900, "URF"), Map.entry(830, "Coop vs. KI"),
            Map.entry(840, "Coop vs. KI"), Map.entry(850, "Coop vs. KI"), Map.entry(870, "Coop vs. KI"),
            Map.entry(880, "Coop vs. KI"), Map.entry(890, "Coop vs. KI"), Map.entry(2300, "Brawl"),
            Map.entry(2400, "ARAM: Mayhem"), Map.entry(3100, "Custom Games"), Map.entry(3130, "Custom Games"));

    /** Position in der Antwort (z. B. „Mid“) oder leer. */
    @JsonProperty("position")
    String position() {
        return role == null ? "" : role.label();
    }

    MatchRow withMates(List<Integer> refs) {
        return new MatchRow(id, queueId, mode, remake, championKey, championName, win, kills, deaths, assists, cs,
                durationSec, endedAt, startedAt, role, items, spells, details, account, matchId, refs);
    }

    /** Zeile eines Kontos in der gemeinsamen Übersicht: je Konto eindeutige ID, dazu die reine Match-ID. */
    MatchRow forAccount(int number) {
        return new MatchRow(id + "-" + number, queueId, mode, remake, championKey, championName, win, kills, deaths, assists,
                cs, durationSec, endedAt, startedAt, role, items, spells, details, number, id, mates);
    }

    /** Zeile aus einem gespeicherten Match; die eigene Spielerzeile steht darin unter {@code p}. */
    static MatchRow of(String id, JsonNode stored) {
        JsonNode p = stored.path("p");
        long duration = Math.max(0, durationSeconds(stored));
        int queue = stored.path("queueId").asInt();
        long ended = stored.path("gameEndTimestamp").asLong(stored.path("gameCreation").asLong() + duration * 1000);
        List<Integer> items = new ArrayList<>();
        for (int slot = 0; slot <= 6; slot++) {
            int item = p.path("item" + slot).asInt();
            if (item > 0) {
                items.add(item);
            }
        }
        List<Integer> spells = new ArrayList<>();
        for (String field : List.of("summoner1Id", "summoner2Id")) {
            if (p.path(field).asInt() > 0) {
                spells.add(p.path(field).asInt());
            }
        }
        String position = p.path("teamPosition").asText("");
        Role role = Role.fromTeamPosition(position).orElse(null);
        return new MatchRow(id, queue, modeLabel(queue, stored.path("gameMode").asText("")), isRemake(stored, p),
                p.path("championId").asInt(), p.path("championName").asText(""), p.path("win").asBoolean(),
                p.path("kills").asInt(), p.path("deaths").asInt(), p.path("assists").asInt(),
                p.path("totalMinionsKilled").asInt() + p.path("neutralMinionsKilled").asInt(),
                duration, ended, stored.path("gameCreation").asLong(), role, items, spells,
                stored.path("x").asInt() >= SummonerHistory.DETAILS_SCHEMA ? details(stored, p) : null, null, null, null);
    }

    private static Details details(JsonNode info, JsonNode p) {
        JsonNode c = p.path("c");
        int teamKills = info.path("tk").asInt();
        // Ausdrücklich Double: ein gemischter Bedingungsausdruck würde null in double auspacken.
        Double kp = null;
        if (c.path("killParticipation").isNumber()) {
            kp = Math.min(1, c.path("killParticipation").asDouble());
        } else if (teamKills > 0) {
            kp = Math.min(1, (double) (p.path("kills").asInt() + p.path("assists").asInt()) / teamKills);
        }
        Double damageShare = c.path("teamDamagePercentage").isNumber() ? Double.valueOf(c.path("teamDamagePercentage").asDouble()) : null;
        Integer soloKills = c.path("soloKills").isNumber() ? Integer.valueOf(c.path("soloKills").asInt()) : null;
        Boolean laneLead = info.path("o").isObject() && c.path("laningPhaseGoldExpAdvantage").isNumber()
                ? Boolean.valueOf(c.path("laningPhaseGoldExpAdvantage").asInt() > 0) : null;
        JsonNode opponent = info.path("o");
        int team = p.path("teamId").asInt();
        return new Details(RiotMatch.side(team), kp,
                p.path("totalDamageDealtToChampions").asLong(), damageShare,
                p.path("totalDamageTaken").asLong(), p.path("goldEarned").asLong(),
                p.path("visionScore").asInt(), p.path("wardsPlaced").asInt(), p.path("wardsKilled").asInt(),
                p.path("visionWardsBoughtInGame").asInt(p.path("detectorWardsPlaced").asInt()),
                List.of(p.path("doubleKills").asInt(), p.path("tripleKills").asInt(),
                        p.path("quadraKills").asInt(), p.path("pentaKills").asInt()),
                soloKills, laneLead,
                opponent.isObject() ? new Opponent(opponent.path("championId").asInt(),
                        opponent.path("championName").asText("")) : null,
                enemies(info.path("e")), casts(p), records(info, p),
                p.path("gameEndedInSurrender").isBoolean() ? Boolean.valueOf(p.path("gameEndedInSurrender").asBoolean()) : null);
    }

    /** Eingesetzte Fähigkeiten in der Reihenfolge Q, W, E, R oder {@code null}, wenn der Eintrag sie nicht kennt. */
    private static List<Integer> casts(JsonNode p) {
        List<Integer> out = new ArrayList<>();
        for (int slot = 1; slot <= 4; slot++) {
            JsonNode casts = p.path("spell" + slot + "Casts");
            if (!casts.isNumber()) {
                return null;
            }
            out.add(casts.asInt());
        }
        return out;
    }

    /** Rekordwerte oder {@code null}, wenn der Eintrag sie nicht kennt (vor Schema 5). */
    private static Records records(JsonNode info, JsonNode p) {
        if (!p.path("largestKillingSpree").isNumber()) {
            return null;
        }
        return new Records(p.path("baronKills").asInt(), p.path("dragonKills").asInt(), p.path("largestKillingSpree").asInt(),
                p.path("largestCriticalStrike").asInt(), p.path("totalHeal").asInt(),
                p.path("deaths").asInt() == 0 ? Math.max(0, durationSeconds(info)) : p.path("longestTimeSpentLiving").asLong());
    }

    /** Champions des gegnerischen Teams (Feld {@code e}) oder {@code null}, wenn der Eintrag sie nicht kennt. */
    private static List<Integer> enemies(JsonNode stored) {
        if (!stored.isArray()) {
            return null;
        }
        List<Integer> out = new ArrayList<>();
        stored.forEach(n -> out.add(n.asInt()));
        return out;
    }

    /** Übungstool (PRACTICETOOL, Queue 3140) zählt nicht zur Wertung und erscheint weder in Spielen noch bei Mitspielern. */
    static boolean isExcluded(int queueId) {
        return queueId == PRACTICE_TOOL_QUEUE;
    }

    /**
     * Spieldauer in Sekunden oder -1, wenn {@code gameDuration} fehlt. Ohne {@code gameEndTimestamp} (alte Matches)
     * liefert Riot Millisekunden.
     */
    static long durationSeconds(JsonNode info) {
        JsonNode duration = info.path("gameDuration");
        if (!duration.isNumber()) {
            return -1;
        }
        long value = duration.asLong();
        JsonNode end = info.path("gameEndTimestamp");
        boolean seconds = !end.isMissingNode() && !end.isNull();
        return seconds ? value : value / 1000;
    }

    /** Remake: unter 5 Minuten oder vorzeitig aufgegeben; zählt in keiner Wertung. */
    public static boolean isRemake(JsonNode info, JsonNode p) {
        return Math.max(0, durationSeconds(info)) < MIN_DURATION_SEC || p.path("gameEndedInEarlySurrender").asBoolean(false);
    }

    /** Queue als Klartext; nicht dokumentierte Queues zeigen Spielmodus und Nummer statt einer geratenen Bezeichnung. */
    public static String modeLabel(int queueId, String gameMode) {
        String label = QUEUES.get(queueId);
        if (label != null) {
            return label;
        }
        // Riot vergibt für Arena immer wieder neue Queue-Nummern (1700, 1710, 1750); der Spielmodus bleibt CHERRY.
        if ("CHERRY".equals(gameMode)) {
            return "Arena";
        }
        if (gameMode == null || gameMode.isBlank()) {
            return "Queue " + queueId;
        }
        return ("CLASSIC".equals(gameMode) ? "Summoner's Rift" : gameMode) + " (Queue " + queueId + ")";
    }
}
