package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.summoner.MatchMoments;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.MatchTimeline;
import com.leaguetool.util.Json;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * {@code POST summoner/moments}: Zeitpunkte des angezeigten Spielers je Match (erster Kill, erster Drache …) für die
 * Rekorde. Liest nur gespeicherte Dateien, ruft nie Riot ab. Anfrage wie bei {@link SummonerRatings}, Antwort
 * {@code {"moments":{"EUW1_1:103":{"kill":143,"kills10":6,"kills20":14}}}}; Spiele ohne geladene Timeline fehlen.
 */
final class SummonerMoments {

    private SummonerMoments() {
    }

    /** Die Timeline zählt mit: Fehlen die Zeitpunkte bei den Teilnehmern, kommen sie aus ihr. */
    private static final MatchMemo<MatchMoments> KNOWN = new MatchMemo<>(SummonerRatings.MAX_MATCHES);

    private record Found(String key, MatchMoments moments) {
    }

    /** Die Dateien werden gleichzeitig gelesen, die Antwort bleibt in der Reihenfolge der Anfrage. */
    static Object moments(FileCache cache, JsonNode request, Set<String> viewed) {
        JsonNode matches = SummonerRatings.matches(request);
        Map<String, MatchMoments> out = new LinkedHashMap<>();
        IntStream.range(0, matches.size()).parallel()
                .mapToObj(i -> found(cache, matches.get(i), viewed)).flatMap(Optional::stream).toList()
                .forEach(f -> out.put(f.key(), f.moments()));
        return Json.obj("moments", Json.MAPPER.valueToTree(out));
    }

    private static Optional<Found> found(FileCache cache, JsonNode match, Set<String> viewed) {
        String id = match.path("id").asText("");
        int champion = match.path("champion").asInt();
        return MatchParticipants.isMatchId(id)
                ? KNOWN.get(cache, List.of(MatchParticipants.cacheKey(id), MatchTimeline.cacheKey(id)), champion, viewed,
                        () -> MatchParticipants.read(cache, id)
                                .map(stored -> MatchMoments.stored(cache, id, stored, viewed, champion)).orElse(null))
                        .map(m -> new Found(id + ":" + champion, m))
                : Optional.empty();
    }
}
