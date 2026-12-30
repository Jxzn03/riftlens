package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Halbierungsprobe der Evaluation an echten gespeicherten Matches: Taucht eine Schwäche aus der ersten Hälfte der Spiele eines
 * Spielers in der zweiten wieder auf? Läuft nur auf Wunsch und liest nur:
 * {@code .\mvnw.cmd test "-Dtest=PlayerEvaluationCacheTest" "-DargLine=-Devaluation.home=C:\Users\<Name>\.leaguetool"}.
 * Druckt nur Anteile, nie Namen oder Kennungen.
 */
@EnabledIfSystemProperty(named = "evaluation.home", matches = ".+")
class PlayerEvaluationCacheTest {

    private static final int HALF = 15;

    private record Seen(String player, long at, PlayerEvaluation.Game game) {
    }

    @Test
    void weaknessesComeBackInTheOtherGames() throws Exception {
        Path home = Path.of(System.getProperty("evaluation.home"), "cache");
        FileCache cache = new FileCache(home);
        List<Path> files;
        try (Stream<Path> list = Files.list(home.resolve("_global/riot/participants"))) {
            files = list.toList();
        }
        Map<String, List<Seen>> players = files.parallelStream().flatMap(file -> seen(cache, file).stream())
                .collect(Collectors.groupingBy(s -> s.player() + s.game().role()));
        Map<String, int[]> counts = new TreeMap<>();
        int groups = 0;
        for (List<Seen> games : players.values()) {
            if (games.size() < 2 * HALF) {
                continue;
            }
            groups++;
            games.sort((a, b) -> Long.compare(a.at(), b.at()));
            PlayerEvaluation.RoleResult first = half(games.subList(0, games.size() / 2));
            Map<String, PlayerEvaluation.Value> second = new HashMap<>();
            half(games.subList(games.size() / 2, games.size())).values().forEach(v -> second.put(v.metric(), v));
            for (PlayerEvaluation.Value v : first.values()) {
                PlayerEvaluation.Value later = second.get(v.metric());
                if (v.impact() != null && later != null && later.impact() != null) {
                    count(counts, "alle", later);
                    count(counts, v.verdict(), later);
                }
            }
            if (!first.focus().isEmpty() && second.containsKey(first.focus().get(0).metric())) {
                count(counts, "größter Hebel", second.get(first.focus().get(0).metric()));
            }
        }
        System.out.println("Spieler und Rolle ab " + 2 * HALF + " Spielen: " + groups);
        counts.forEach((name, c) -> System.out.printf("%-14s später unter dem Gegner: %d von %d (%.0f %%)%n", name, c[0], c[1], 100.0 * c[0] / c[1]));
        assertTrue(groups > 0);
    }

    private static void count(Map<String, int[]> counts, String name, PlayerEvaluation.Value later) {
        int[] c = counts.computeIfAbsent(name, n -> new int[2]);
        c[0] += later.better() * later.gap() < 0 ? 1 : 0;
        c[1]++;
    }

    private static PlayerEvaluation.RoleResult half(List<Seen> games) {
        return PlayerEvaluation.evaluate(games.stream().map(Seen::game).toList()).get(0);
    }

    private static List<Seen> seen(FileCache cache, Path file) {
        String id = file.getFileName().toString().replace(".json.gz", "");
        JsonNode stored;
        try {
            stored = Json.gunzip(Files.readAllBytes(file));
        } catch (Exception e) {
            return List.of();
        }
        List<Seen> out = new ArrayList<>();
        stored.path("players").forEach(p -> PlayerEvaluation.game(cache, id, stored, p.path("puuid").asText("-"))
                .ifPresent(g -> out.add(new Seen(p.path("puuid").asText(), stored.path("gameEndTimestamp").asLong(), g))));
        return out;
    }
}
