package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.summoner.HistoryStore;
import com.leaguetool.summoner.MatchOverview;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.MatchRow;
import com.leaguetool.summoner.MatchTimeline;
import com.leaguetool.summoner.ParticipantIndex;
import com.leaguetool.summoner.PlayerEvaluation;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@code POST summoner/evaluation}: woran der angezeigte Spieler am besten arbeitet, je Position ({@link PlayerEvaluation}), aus
 * allen gespeicherten Spielen des Profils ({@link ParticipantIndex}; Nutzerwunsch 28.12.2026), unabhängig von Modus-Filter und
 * Auswertungsfenster. Liest nur den Cache, ruft nie Riot ab. Anfrage {@code {"riotId":"Name#EUW","platform":"euw1"}} oder für alle
 * eigenen Konten zusammen {@code {"combined":true}}, wahlweise {@code "champion":103}. Antwort {@code {"minGames":10,"skipped":{"NO_LANES":12},"champions":[…],
 * "roles":[{"role":"JUNGLE","games":84,"focus":[…],"values":[…]}]}}; {@code champions} und {@code history}
 * (Zeilen der Historie für die Gewohnheiten) ohne den Champion-Filter.
 */
final class SummonerEvaluation {

    private static final MatchMemo<PlayerEvaluation.Read> KNOWN = new MatchMemo<>(SummonerRatings.MAX_MATCHES);

    private SummonerEvaluation() {
    }

    static Object evaluation(FileCache cache, JsonNode request, Set<String> viewed) throws IOException {
        List<PlayerEvaluation.Game> games = new ArrayList<>();
        Map<PlayerEvaluation.Skipped, Integer> skipped = new EnumMap<>(PlayerEvaluation.Skipped.class);
        // Ein Spiel zweier eigener Konten zusammen zählt für beide.
        for (String puuid : viewed) {
            List<String> ids = ParticipantIndex.matches(cache, puuid);
            for (PlayerEvaluation.Read read : ids.parallelStream().map(id -> read(cache, id, puuid)).flatMap(Optional::stream).toList()) {
                if (read.game() != null) {
                    games.add(read.game());
                } else {
                    skipped.merge(read.skipped(), 1, Integer::sum);
                }
            }
            Set<String> stored = new HashSet<>(ids);
            MatchOverview.rows(HistoryStore.shared(cache, puuid)).stream().filter(m -> !stored.contains(m.id()))
                    .forEach(m -> skipped.merge(reason(m), 1, Integer::sum));
        }
        int champion = request.path("champion").asInt();
        List<PlayerEvaluation.Game> selected = champion == 0 ? games
                : games.stream().filter(g -> g.champion() == champion).toList();
        return Json.obj("minGames", PlayerEvaluation.MIN_GAMES, "skipped", Json.MAPPER.valueToTree(skipped),
                "champions", Json.MAPPER.valueToTree(PlayerEvaluation.champions(games)),
                "history", MatchOverview.rows(cache, viewed).stream().map(SummonerEvaluation::row).toList(),
                "roles", Json.MAPPER.valueToTree(PlayerEvaluation.evaluate(selected)));
    }

    /** Warum ein Match ohne gespeicherte Teilnehmer nicht zählt. */
    private static PlayerEvaluation.Skipped reason(MatchRow m) {
        PlayerEvaluation.Skipped byQueue = PlayerEvaluation.Skipped.byQueue(m.queueId());
        return byQueue == PlayerEvaluation.Skipped.INCOMPLETE && m.remake() ? PlayerEvaluation.Skipped.REMAKE : byQueue;
    }

    /** Nur, was Sessions und Champion-Bilanz brauchen. */
    private static Map<String, Object> row(MatchRow m) {
        return Json.obj("queueId", m.queueId(), "remake", m.remake(), "championKey", m.championKey(), "championName", m.championName(),
                "win", m.win(), "kills", m.kills(), "deaths", m.deaths(), "assists", m.assists(), "cs", m.cs(),
                "durationSec", m.durationSec(), "startedAt", m.startedAt(), "endedAt", m.endedAt());
    }

    private static Optional<PlayerEvaluation.Read> read(FileCache cache, String id, String puuid) {
        return KNOWN.get(cache, List.of(MatchParticipants.cacheKey(id), MatchTimeline.cacheKey(id)), 0, Set.of(puuid),
                () -> MatchParticipants.read(cache, id).map(stored -> PlayerEvaluation.read(cache, id, stored, puuid)).orElse(null));
    }
}
