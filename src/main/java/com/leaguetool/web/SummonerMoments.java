package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.summoner.MatchMoments;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.util.Json;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * {@code POST summoner/moments}: Zeitpunkte des angezeigten Spielers je Match (erster Kill, erster Drache …) für die
 * Rekorde. Liest nur gespeicherte Dateien, ruft nie Riot ab. Anfrage wie bei {@link SummonerRatings}, Antwort
 * {@code {"moments":{"EUW1_1:103":{"kill":143,"kills10":6,"kills20":14}}}}; Spiele ohne geladene Timeline fehlen.
 */
final class SummonerMoments {

    private SummonerMoments() {
    }

    static Object moments(FileCache cache, JsonNode request, Set<String> viewed) {
        Map<String, MatchMoments> out = new LinkedHashMap<>();
        for (JsonNode match : SummonerRatings.matches(request)) {
            String id = match.path("id").asText("");
            int champion = match.path("champion").asInt();
            if (MatchParticipants.isMatchId(id)) {
                MatchMoments.stored(cache, id, viewed, champion).ifPresent(m -> out.put(id + ":" + champion, m));
            }
        }
        return Json.obj("moments", Json.MAPPER.valueToTree(out));
    }
}
