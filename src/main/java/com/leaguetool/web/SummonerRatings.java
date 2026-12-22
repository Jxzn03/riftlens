package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.MatchRating;
import com.leaguetool.summoner.RiotId;
import com.leaguetool.summoner.RiotIdIndex;
import com.leaguetool.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * {@code POST summoner/ratings}: RiftLens-Wertung des angezeigten Spielers je Match, für die Match-Zeile
 * und die Kachel „Ø Wertung“. Liest nur gespeicherte Teilnehmer-Dateien, ruft nie Riot ab.
 * Anfrage: {@code {"riotId":"Name#EUW","platform":"euw1","matches":[{"id":"EUW1_1","champion":103}]}}, für alle eigenen
 * Konten {@code "combined":true} statt der Riot-ID. Antwort: {@code {"ratings":{"EUW1_1:103":{"score":6.4,"rank":3,…}},"afk":["EUW1_2:103"]}};
 * {@code afk}: Spiele, in denen der Spieler laut Riot AFK war und deshalb keine Wertung hat.
 */
final class SummonerRatings {

    private static final int MAX_MATCHES = 5000;

    private SummonerRatings() {
    }

    /**
     * PUUIDs des Profils, zu dem die Matches gehören. Nicht einfach das zuletzt abgefragte: Eine abgebrochene Abfrage
     * kann es noch nach der neuen überschreiben. {@code fallback} gilt nur, wenn die Riot-ID lokal unbekannt ist.
     */
    static Set<String> profile(FileCache cache, JsonNode request, Set<String> own, Set<String> fallback) {
        if (request.path("combined").asBoolean(false)) {
            return own;
        }
        String riotId = request.path("riotId").asText("");
        if (riotId.lastIndexOf('#') <= 0) {
            return fallback;
        }
        RiotId id = RiotId.split(riotId);
        return RiotIdIndex.puuid(cache, request.path("platform").asText("").toLowerCase(Locale.ROOT), id.name(), id.tag())
                .map(Set::of).orElse(fallback);
    }

    /** Match-Liste der Anfrage ({@code id}, {@code champion}); zu große oder fehlende Listen ergeben 400. */
    static JsonNode matches(JsonNode request) {
        JsonNode matches = request.path("matches");
        if (!matches.isArray() || matches.size() > MAX_MATCHES) {
            throw new ApiException(400, "Ungültige Match-Liste");
        }
        return matches;
    }

    static Object ratings(FileCache cache, JsonNode request, Set<String> viewed, Set<String> own) {
        JsonNode matches = matches(request);
        Map<String, MatchRating.Rating> ratings = new LinkedHashMap<>();
        List<String> afk = new ArrayList<>();
        for (JsonNode match : matches) {
            String id = match.path("id").asText("");
            int champion = match.path("champion").asInt();
            if (!MatchParticipants.isMatchId(id)) {
                continue;
            }
            MatchParticipants.read(cache, id).ifPresent(stored -> {
                MatchParticipants.View view = MatchParticipants.view(id, stored, viewed, own);
                view.teams().stream().flatMap(t -> t.players().stream())
                        .filter(p -> p.self() && p.championKey() == champion)
                        .findFirst()
                        .ifPresent(p -> {
                            MatchRating.Rating rating = view.ratings().get(p.slot());
                            if (rating != null) {
                                ratings.put(id + ":" + champion, rating.withoutChecks());
                            } else if (p.afk() && !view.ratings().isEmpty()) {
                                afk.add(id + ":" + champion);
                            }
                        });
            });
        }
        return Json.obj("ratings", Json.MAPPER.valueToTree(ratings), "afk", Json.MAPPER.valueToTree(afk));
    }
}
