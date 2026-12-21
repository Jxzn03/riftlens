package com.leaguetool.summoner;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Gespeicherte Match-Historie eines Spielers, gzip-komprimiert unter {@code riot/history/<puuid>.json.gz}.
 *
 * <p>Je Match bleibt nur die eigene Zeile (mit einigen {@code challenges}-Werten), die Kills des eigenen Teams, der
 * Champion des Lane-Gegners und eine Liste von Verweisen auf die Teamkollegen. Jeder Mitspieler steht
 * einmal in der Mitspieler-Tabelle (PUUID und zuletzt gesehene Riot-ID). Daraus lassen sich häufige Mitspieler
 * und die Duo-Winrate ohne neuen Abruf auswerten. Gehalten werden die {@link #MAX_STORED} neuesten Matches.
 * Threadsicher, weil Matches parallel geladen werden.
 */
public final class SummonerHistory {

    /** Dateiformat; Version 1 (ohne Schema je Match) bleibt lesbar. */
    static final int VERSION = 2;
    /**
     * Inhalt je Match ({@code x}): 2 = mit Lane-Gegner, Team-Kills und erweiterten Werten, 3 = dazu die Champions des
     * Gegnerteams ({@code e}, für die Bilanz gegen Champions auf jeder Position), 4 = dazu die Einsätze je Fähigkeit
     * (Rekorde), 5 = dazu Barons, Drachen, Killing Spree, größter Crit, Heilung und längste Zeit am Leben (Rekorde)
     * und ob das Spiel durch Aufgabe endete (Spielstil).
     * Ältere Einträge gelten als veraltet und werden bei der nächsten Abfrage neu geladen; bis dahin bleiben sie lesbar.
     */
    static final int SCHEMA = 5;
    /** Ab diesem Schema hat ein Eintrag Lane-Gegner, Team-Kills und erweiterte Werte ({@code MatchRow.Details}). */
    static final int DETAILS_SCHEMA = 2;
    /** Etwas mehr als {@link SummonerLookup#MAX_MATCHES}, damit neue Spiele die größte Abfrage nicht neu laden lassen. */
    static final int MAX_STORED = 1200;
    static final String LEGACY_PREFIX = "riot/match/";

    private static final List<String> OWN_FIELDS = List.of("championId", "championName", "teamPosition",
            "win", "kills", "deaths", "assists", "totalMinionsKilled", "neutralMinionsKilled", "gameEndedInEarlySurrender",
            "summoner1Id", "summoner2Id", "item0", "item1", "item2", "item3", "item4", "item5", "item6",
            "teamId", "visionScore", "wardsPlaced", "wardsKilled", "visionWardsBoughtInGame", "detectorWardsPlaced",
            "goldEarned", "totalDamageDealtToChampions", "totalDamageTaken", "doubleKills", "tripleKills", "quadraKills",
            "pentaKills", "spell1Casts", "spell2Casts", "spell3Casts", "spell4Casts", "baronKills", "dragonKills",
            "largestKillingSpree", "largestCriticalStrike", "totalHeal", "longestTimeSpentLiving", "gameEndedInSurrender");
    /** Aus {@code challenges}: Kill-Beteiligung, Schadensanteil, Lane-Vorsprung (Gold und EP nach der Lane-Phase), Solo-Kills. */
    private static final List<String> CHALLENGE_FIELDS = List.of("killParticipation", "teamDamagePercentage",
            "laningPhaseGoldExpAdvantage", "soloKills");

    /** Mitspieler; {@code name} ist leer, wenn die Riot-ID unbekannt ist (Matches aus dem alten Cache). */
    record Mate(String puuid, String name, String tag, long seen) {
    }

    private final String puuid;
    private final List<Mate> mates = new ArrayList<>();
    private final Map<String, Integer> mateIndex = new HashMap<>();
    private final Map<String, ObjectNode> matches = new HashMap<>();
    private final Set<String> gone = new LinkedHashSet<>();
    private boolean dirty;
    /** Letztes Profil (Riot-ID, Stufe, Icon, Ränge, Meisterschaft) für die Anzeige aus dem Cache, z. B. im Rate-Limit. */
    private StoredProfile profile;

    SummonerHistory(String puuid) {
        this.puuid = puuid;
    }

    String puuid() {
        return puuid;
    }

    public static String cacheKey(String puuid) {
        return "riot/history/" + puuid + ".json.gz";
    }

    // ------------------------------------------------------------------ Lesen / Schreiben

    /** Liest eine gespeicherte Historie; anderes Format oder fremde PUUID ergibt eine leere. */
    static SummonerHistory read(String puuid, byte[] gzip) throws IOException {
        JsonNode root = Json.gunzip(gzip);
        SummonerHistory history = new SummonerHistory(puuid);
        int version = root == null ? 0 : root.path("v").asInt();
        if (version < 1 || version > VERSION || !puuid.equals(root.path("puuid").asText())) {
            return history;
        }
        for (JsonNode m : root.path("mates")) {
            history.mateIndex.put(m.path("puuid").asText(), history.mates.size());
            history.mates.add(new Mate(m.path("puuid").asText(), m.path("name").asText(""), m.path("tag").asText(""),
                    m.path("seen").asLong()));
        }
        for (JsonNode m : root.path("matches")) {
            if (m instanceof ObjectNode match && match.hasNonNull("id")) {
                history.matches.put(match.get("id").asText(), match);
            }
        }
        root.path("gone").forEach(id -> history.gone.add(id.asText()));
        if (root.path("profile").isObject()) {
            try {
                history.profile = Json.MAPPER.treeToValue(root.get("profile"), StoredProfile.class);
            } catch (JsonProcessingException | IllegalArgumentException e) {
                // unlesbares Profil: die nächste Abfrage schreibt es neu
            }
        }
        return history;
    }

    /**
     * Komprimierte Form zum Speichern oder {@code null}, wenn sich seit dem letzten Aufruf nichts geändert hat.
     * Behält die neuesten {@link #MAX_STORED} Matches und nur Mitspieler, auf die noch verwiesen wird.
     */
    synchronized byte[] changedGzip() throws IOException {
        if (!dirty) {
            return null;
        }
        List<ObjectNode> kept = matches.values().stream()
                .sorted(Comparator.comparingLong((ObjectNode m) -> m.path("gameCreation").asLong()).reversed())
                .limit(MAX_STORED).toList();
        Map<Integer, Integer> remap = new HashMap<>();
        ArrayNode outMates = Json.MAPPER.createArrayNode();
        ArrayNode outMatches = Json.MAPPER.createArrayNode();
        for (ObjectNode match : kept) {
            ObjectNode copy = match.deepCopy();
            ArrayNode refs = copy.putArray("mates");
            for (JsonNode ref : match.path("mates")) {
                refs.add(remap.computeIfAbsent(ref.asInt(), old -> {
                    Mate mate = mates.get(old);
                    outMates.addObject().put("puuid", mate.puuid()).put("name", mate.name()).put("tag", mate.tag())
                            .put("seen", mate.seen());
                    return outMates.size() - 1;
                }));
            }
            outMatches.add(copy);
        }
        ObjectNode root = Json.MAPPER.createObjectNode().put("v", VERSION).put("puuid", puuid);
        root.set("mates", outMates);
        root.set("matches", outMatches);
        if (profile != null) {
            root.set("profile", Json.MAPPER.valueToTree(profile));
        }
        ArrayNode outGone = root.putArray("gone");
        gone.forEach(outGone::add);
        byte[] gzip = Json.gzip(root);
        dirty = false;
        return gzip;
    }

    /** Gespeichertes Profil oder leer (ältere Dateien haben keins). */
    public synchronized Optional<StoredProfile> profile() {
        return Optional.ofNullable(profile);
    }

    /** Merkt das Profil der letzten Abfrage; gespeichert wird es mit der Historie. */
    synchronized void setProfile(StoredProfile profile) {
        this.profile = profile;
        dirty = true;
    }

    /** Nach einem fehlgeschlagenen Speichern: beim nächsten Mal erneut schreiben. */
    synchronized void markDirty() {
        dirty = true;
    }

    // ------------------------------------------------------------------ Matches

    /**
     * {@code true}, wenn das Match im aktuellen {@link #SCHEMA} gespeichert ist oder Riot es nicht (mehr) kennt.
     * Ein veraltetes Match zählt nicht: Es wird neu geladen, bleibt bis dahin aber über {@link #match} lesbar.
     */
    synchronized boolean contains(String id) {
        ObjectNode match = matches.get(id);
        return gone.contains(id) || match != null && match.path("x").asInt() >= SCHEMA;
    }

    synchronized Optional<JsonNode> match(String id) {
        return Optional.ofNullable(matches.get(id));
    }

    synchronized int size() {
        return matches.size();
    }

    /** Alle gespeicherten Matches (Kopie der Liste, Einträge nur lesen). */
    public synchronized List<JsonNode> matches() {
        return List.copyOf(matches.values());
    }

    /** Merkt sich ein Match, das Riot nicht (mehr) liefert, damit es nicht erneut abgefragt wird. */
    synchronized void markGone(String id) {
        dirty |= gone.add(id);
    }

    /**
     * Übernimmt ein Match aus dem {@code info}-Teil eines MatchDto (oder dem alten Cache mit gekürzten Teilnehmern).
     *
     * @return {@code false}, wenn der Spieler darin nicht vorkommt
     */
    synchronized boolean add(String id, JsonNode info) {
        return add(id, info, SCHEMA);
    }

    /**
     * Wie {@link #add(String, JsonNode)}, mit dem Schema des Eintrags. Der alte Cache je Match kennt keine Positionen
     * und Teams; seine Einträge bekommen Schema 1 und werden bei Gelegenheit durch Riots Daten ersetzt.
     */
    synchronized boolean add(String id, JsonNode info, int schema) {
        JsonNode participants = info.path("participants");
        int ownIndex = -1;
        for (int i = 0; i < participants.size(); i++) {
            if (puuid.equals(participants.get(i).path("puuid").asText())) {
                ownIndex = i;
                break;
            }
        }
        if (ownIndex < 0) {
            return false;
        }
        JsonNode own = participants.get(ownIndex);
        ObjectNode out = Json.MAPPER.createObjectNode().put("id", id);
        RiotMatch.copy(info, out, RiotMatch.INFO_FIELDS);
        out.put("x", schema);
        ObjectNode ownOut = out.putObject("p");
        RiotMatch.copy(own, ownOut, OWN_FIELDS);
        if (own.path("challenges").isObject()) {
            ObjectNode challenges = ownOut.putObject("c");
            RiotMatch.copy(own.path("challenges"), challenges, CHALLENGE_FIELDS);
        }
        int teamKills = 0;
        for (int i = 0; i < participants.size(); i++) {
            if (sameTeam(own, ownIndex, participants.get(i), i, participants.size())) {
                teamKills += participants.get(i).path("kills").asInt();
            }
        }
        out.put("tk", teamKills);
        laneOpponent(participants, own, ownIndex).ifPresent(o -> out.putObject("o")
                .put("championId", o.path("championId").asInt()).put("championName", o.path("championName").asText("")));
        // Champions des gegnerischen Teams (nur Champion-Keys, keine Spieler), ~20 Byte je Match: für die Bilanz gegen
        // einen Champion auf jeder Position. Nur bei 5 gegen 5; Einträge ohne dieses Feld (andere Modi) bleiben gültig, ältere Schemas werden neu geladen.
        if (participants.size() == 10 && own.path("playerSubteamId").asInt(0) == 0) {
            ArrayNode enemies = out.putArray("e");
            for (int i = 0; i < participants.size(); i++) {
                int champion = participants.get(i).path("championId").asInt();
                if (!sameTeam(own, ownIndex, participants.get(i), i, participants.size()) && champion > 0) {
                    enemies.add(champion);
                }
            }
        }
        ArrayNode refs = out.putArray("mates");
        long seen = info.path("gameCreation").asLong();
        for (int i = 0; i < participants.size(); i++) {
            JsonNode other = participants.get(i);
            if (i != ownIndex && sameTeam(own, ownIndex, other, i, participants.size())) {
                int ref = mateRef(other, seen);
                if (ref >= 0) {
                    refs.add(ref);
                }
            }
        }
        matches.put(id, out);
        gone.remove(id);
        dirty = true;
        return true;
    }

    /**
     * Teamkollege? Arena paart über {@code playerSubteamId}, sonst gilt {@code teamId}. Der alte Cache kennt keine
     * {@code teamId}; dort listet Riot Team 100 zuerst und dann Team 200 mit je fünf Spielern.
     */
    static boolean sameTeam(JsonNode own, int ownIndex, JsonNode other, int otherIndex, int players) {
        int ownSubteam = own.path("playerSubteamId").asInt(0);
        if (ownSubteam > 0) {
            return other.path("playerSubteamId").asInt(0) == ownSubteam;
        }
        if (own.has("teamId") && other.has("teamId")) {
            return own.path("teamId").asInt() == other.path("teamId").asInt();
        }
        return players == 10 && ownIndex / 5 == otherIndex / 5;
    }

    /**
     * Direkter Gegner wie bei op.gg: der eine Spieler des anderen Teams mit derselben {@code teamPosition}. Ohne
     * Position (Arena, ARAM, Remake) oder bei mehreren Treffern gibt es keinen.
     */
    static Optional<JsonNode> laneOpponent(JsonNode participants, JsonNode own, int ownIndex) {
        String position = own.path("teamPosition").asText("");
        if (position.isBlank() || own.path("playerSubteamId").asInt(0) > 0 || participants.size() != 10) {
            return Optional.empty();
        }
        JsonNode found = null;
        for (int i = 0; i < participants.size(); i++) {
            JsonNode other = participants.get(i);
            if (i != ownIndex && !sameTeam(own, ownIndex, other, i, participants.size())
                    && position.equals(other.path("teamPosition").asText(""))) {
                if (found != null) {
                    return Optional.empty();
                }
                found = other;
            }
        }
        return found == null || found.path("championId").asInt() <= 0 ? Optional.empty() : Optional.of(found);
    }

    private int mateRef(JsonNode participant, long seen) {
        String matePuuid = participant.path("puuid").asText("");
        if (!RiotMatch.isPlayer(matePuuid)) {
            return -1;
        }
        String name = participant.path("riotIdGameName").asText("");
        String tag = participant.path("riotIdTagline").asText("");
        Integer index = mateIndex.get(matePuuid);
        if (index == null) {
            mateIndex.put(matePuuid, mates.size());
            mates.add(new Mate(matePuuid, name, tag, name.isBlank() ? 0 : seen));
            return mates.size() - 1;
        }
        Mate known = mates.get(index);
        if (!name.isBlank() && seen >= known.seen()) {
            mates.set(index, new Mate(matePuuid, name, tag, seen));
        }
        return index;
    }

    // ------------------------------------------------------------------ Mitspieler

    synchronized Mate mate(int index) {
        return mates.get(index);
    }

    /** Riot-ID nachgetragen (über account-v1), für Mitspieler aus dem alten Cache. */
    synchronized void rename(int index, String name, String tag) {
        Mate mate = mates.get(index);
        mates.set(index, new Mate(mate.puuid(), name, tag, mate.seen()));
        dirty = true;
    }
}
