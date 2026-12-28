package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Zeitpunkte eines Spielers für Rekorde und Spielstil, aus der Timeline (wie auf LeagueOfGraphs). Gespeichert bei den Teilnehmern
 * ({@link MatchParticipants}), weil die Timeline selbst früher aus dem Cache fällt.
 *
 * <p>Alle Zeiten in Sekunden, {@code null}, wenn es dazu nicht kam. Monster zählen mit eigenem Kill oder Assist.
 *
 * @param kills10 eigene Kills vor Minute 10
 * @param kills20 eigene Kills vor Minute 20
 * @param deaths10 eigene Tode vor Minute 10
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MatchMoments(Integer kill, Integer death, Integer herald, Integer baron, Integer dragon,
                           int kills10, int kills20, int deaths10) {

    private static final int PLAYERS = 10;
    private static final MatchMoments NONE = new MatchMoments(null, null, null, null, null, 0, 0, 0);

    /** Zeitpunkte je Platz; Plätze ohne Ereignis haben leere. */
    static Map<Integer, MatchMoments> of(MatchTimeline.View timeline) {
        Map<Integer, MatchMoments> out = new TreeMap<>();
        timeline.players().forEach(p -> out.put(p.slot(), NONE));
        for (MatchTimeline.Event event : timeline.events()) {
            out.replaceAll((slot, moments) -> moments.with(event, slot));
        }
        return out;
    }

    private MatchMoments with(MatchTimeline.Event event, Integer slot) {
        int t = event.t();
        boolean killer = slot.equals(event.killer());
        if (event.type() == MatchTimeline.EventType.KILL) {
            boolean victim = slot.equals(event.victim());
            return new MatchMoments(killer ? first(kill, t) : kill, victim ? first(death, t) : death, herald, baron, dragon,
                    kills10 + (killer && t < 600 ? 1 : 0), kills20 + (killer && t < 1200 ? 1 : 0),
                    deaths10 + (victim && t < 600 ? 1 : 0));
        }
        if (event.type() != MatchTimeline.EventType.MONSTER || event.detail() == null || !killer && !event.assists().contains(slot)) {
            return this;
        }
        String monster = event.detail();
        return new MatchMoments(kill, death, "RIFTHERALD".equals(monster) ? first(herald, t) : herald,
                "BARON_NASHOR".equals(monster) ? first(baron, t) : baron,
                monster.contains("DRAGON") ? first(dragon, t) : dragon, kills10, kills20, deaths10);
    }

    private static Integer first(Integer known, int t) {
        return known == null ? Integer.valueOf(t) : known;
    }

    /** Fehlen die Zeitpunkte bei einem Match, das welche haben kann (zehn Spieler, keine Arena)? */
    static boolean missing(JsonNode stored) {
        JsonNode players = stored.path("players");
        if (players.size() != PLAYERS) {
            return false;
        }
        boolean missing = false;
        for (JsonNode player : players) {
            if (player.path("subteam").asInt() > 0) {
                return false;
            }
            missing |= !player.path("moments").isObject();
        }
        return missing;
    }

    /**
     * Zeitpunkte des Spielers mit diesem Champion, nur aus dem Cache: bei den Teilnehmern gespeichert, sonst aus einer noch
     * vorhandenen Timeline. Leer, wenn keine geladen wurde.
     *
     * @param puuids Konten des angezeigten Profils
     */
    public static Optional<MatchMoments> stored(FileCache cache, String matchId, Set<String> puuids, int champion) {
        return MatchParticipants.read(cache, matchId).flatMap(stored -> stored(cache, matchId, stored, puuids, champion));
    }

    /** Wie {@link #stored(FileCache, String, Set, int)} mit schon gelesenen Teilnehmern. */
    public static Optional<MatchMoments> stored(FileCache cache, String matchId, JsonNode stored, Set<String> puuids,
                                                int champion) {
        JsonNode players = stored.path("players");
        for (int slot = 0; slot < players.size(); slot++) {
            JsonNode player = players.get(slot);
            if (player.path("championId").asInt() != champion || !puuids.contains(player.path("puuid").asText(""))) {
                continue;
            }
            if (player.path("moments").isObject()) {
                try {
                    return Optional.of(Json.MAPPER.treeToValue(player.get("moments"), MatchMoments.class));
                } catch (JsonProcessingException e) {
                    return Optional.empty();
                }
            }
            int own = slot;
            return missing(stored) ? MatchTimeline.read(cache, matchId).map(t -> of(t).get(own)) : Optional.empty();
        }
        return Optional.empty();
    }
}
