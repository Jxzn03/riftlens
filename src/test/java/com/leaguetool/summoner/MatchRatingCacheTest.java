package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Prüft die Wertung an echten gespeicherten Matches: Keine Rolle liegt im Schnitt deutlich neben 5, keine bekommt zu oft
 * Platz 1. Läuft nur auf Wunsch, mit dem Nutzer-Home als Systemeigenschaft:
 * {@code .\mvnw.cmd test "-Dtest=MatchRatingCacheTest" "-DargLine=-Dwertung.home=C:\Users\<Name>\.leaguetool"}.
 * Druckt dazu je Rolle Schnitt, Streuung und den tatsächlichen Anteil jedes Teilwerts an der Streuung.
 */
@EnabledIfSystemProperty(named = "wertung.home", matches = ".+")
class MatchRatingCacheTest {

    private static final List<String> ROLES = List.of("TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY");
    private static final int MIN_GAMES = 20;

    private record Row(MatchRating.Rating rating, double sum) {
    }

    @Test
    void rolesAreRatedFairly() throws Exception {
        Path dir = Path.of(System.getProperty("wertung.home"), "cache", "_global", "riot", "participants");
        assumeTrue(Files.isDirectory(dir), "kein Ordner " + dir);
        List<List<Row>> rows = new ArrayList<>();
        ROLES.forEach(r -> rows.add(new ArrayList<>()));
        int[] first = new int[ROLES.size()];
        int games = 0;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.sorted().toList()) {
                JsonNode stored = Json.gunzip(Files.readAllBytes(file));
                String id = file.getFileName().toString().replace(".json.gz", "");
                MatchParticipants.View view = MatchParticipants.view(id, stored, Set.of(), Set.of());
                Map<Integer, MatchRating.Rating> ratings = view.ratings();
                if (ratings.isEmpty() || view.durationSec() < 900) {
                    continue;
                }
                List<MatchParticipants.Player> players = view.teams().stream().flatMap(t -> t.players().stream()).toList();
                if (players.stream().anyMatch(p -> !ROLES.contains(p.position()))) {
                    continue;
                }
                games++;
                for (MatchParticipants.Player p : players) {
                    MatchRating.Rating r = ratings.get(p.slot());
                    double sum = r.weights().entrySet().stream()
                            .mapToDouble(e -> e.getValue() * r.parts().get(e.getKey())).sum() / 100;
                    rows.get(ROLES.indexOf(p.position())).add(new Row(r, sum));
                    if (r.rank() == 1) {
                        first[ROLES.indexOf(p.position())]++;
                    }
                }
            }
        }
        assumeTrue(games >= MIN_GAMES, "nur " + games + " bewertbare Spiele (mindestens " + MIN_GAMES + ")");

        System.out.println(games + " Spiele. Je Rolle: Schnitt, Streuung, Platz 1, Anteil der Teilwerte an der Streuung");
        for (int role = 0; role < ROLES.size(); role++) {
            List<Row> list = rows.get(role);
            double mean = list.stream().mapToDouble(r -> r.rating().score()).average().orElse(0);
            double spread = Math.sqrt(list.stream().mapToDouble(r -> Math.pow(r.rating().score() - mean, 2)).average().orElse(0));
            System.out.printf("%-8s %.2f +- %.2f  Platz 1: %2d  %s%n", ROLES.get(role), mean, spread, first[role], shares(list));
            assertTrue(mean >= 4.7 && mean <= 5.3, ROLES.get(role) + " liegt im Schnitt bei " + mean);
            assertTrue(first[role] <= 0.35 * games, ROLES.get(role) + " ist in " + first[role] + " von " + games + " Spielen Platz 1");
        }
    }

    /** Anteil jedes Teilwerts an der Streuung der gewichteten Summe: Kovarianz von Gewicht × Teilwert mit der Summe. */
    private static String shares(List<Row> list) {
        double mean = list.stream().mapToDouble(Row::sum).average().orElse(0);
        double variance = list.stream().mapToDouble(r -> Math.pow(r.sum() - mean, 2)).average().orElse(0);
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Integer> part : list.get(0).rating().weights().entrySet()) {
            String key = part.getKey();
            double w = part.getValue() / 100.0;
            double partMean = list.stream().mapToDouble(r -> r.rating().parts().get(key)).average().orElse(0);
            double cov = list.stream().mapToDouble(r -> (r.rating().parts().get(key) - partMean) * (r.sum() - mean))
                    .average().orElse(0);
            out.append(String.format("%s %d->%.0f  ", key, part.getValue(), variance == 0 ? 0 : 100 * w * cov / variance));
        }
        return out.toString().trim();
    }
}
