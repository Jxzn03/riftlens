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
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Prüft die Wertung an echten gespeicherten Matches: Ohne den Rollenausgleich liegt keine Rolle im Schnitt deutlich neben
 * 5 (jeder Spieler zählt wie bei der Eichung gleich viel, sonst verschieben die vielen eigenen Spiele ihre Rolle), keine
 * bekommt zu oft
 * Platz 1, und keine ist in Siegen oder Niederlagen deutlich zu oft oder zu selten die beste im Team (MVP/ACE).
 * Auch ARAM, URF und jede Rolle in Swiftplay liegen im Schnitt bei 5. Läuft nur auf Wunsch, mit dem Nutzer-Home als
 * Systemeigenschaft:
 * {@code .\mvnw.cmd test "-Dtest=MatchRatingCacheTest" "-DargLine=-Dwertung.home=C:\Users\<Name>\.leaguetool"}.
 * Die Sonderregel für ein Konto verzerrt die Eichung: Spiele mit ihm fehlen im Rollenvergleich, in den anderen Modi nur
 * seine eigenen Wertungen.
 * Druckt dazu je Rolle Schnitt, Streuung und den tatsächlichen Anteil jedes Teilwerts an der Streuung.
 */
@EnabledIfSystemProperty(named = "wertung.home", matches = ".+")
class MatchRatingCacheTest {

    private static final List<String> ROLES = List.of("TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY");
    private static final int MIN_GAMES = 20;

    private record Row(String player, MatchRating.Rating rating, double sum, boolean win) {

        /** Wertung ohne das Spreizen sehr guter Werte: Nur daran zeigt sich, ob die Normen der Rolle stimmen. */
        double unspread() {
            return Math.max(0, Math.min(10, rating.steps().total() - rating.steps().high()));
        }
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
                    if (r == null) {
                        continue; // AFK: keine Wertung
                    }
                    boolean win = view.teams().stream().filter(t -> t.players().contains(p)).findFirst().orElseThrow().win();
                    // Mid, ADC und Support: „frontline“ ist ein Bonus und zählt nur über 5.
                    boolean bonus = r.weights().values().stream().mapToInt(Integer::intValue).sum() > 100;
                    double sum = r.weights().entrySet().stream().mapToDouble(e -> e.getValue() * (bonus && "frontline".equals(e.getKey())
                            ? Math.max(0, r.parts().get(e.getKey()) - 5) : r.parts().get(e.getKey()))).sum() / 100;
                    rows.get(ROLES.indexOf(p.position()))
                            .add(new Row(stored.path("players").path(p.slot()).path("puuid").asText(), r, sum, win));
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
            double fair = meanPerPlayer(list, r -> r.rating().score());
            double norm = meanPerPlayer(list, Row::unspread);
            double mvp = best(list, true);
            double ace = best(list, false);
            System.out.printf("%-8s je Spieler %.2f  je Spiel %.2f +- %.2f  Sieg %.2f Niederlage %.2f  MVP %.2f ACE %.2f  Platz 1: %2d  %s%n",
                    ROLES.get(role), fair, mean, spread, mean(list, true), mean(list, false), mvp, ace, first[role], shares(list));
            double unshifted = norm - list.get(0).rating().shift();
            assertTrue(unshifted >= 4.7 && unshifted <= 5.3, ROLES.get(role) + " liegt im Schnitt bei " + norm);
            assertTrue(fair - norm <= 0.1, ROLES.get(role) + " steigt durch das Spreizen um " + (fair - norm));
            assertTrue(first[role] <= 0.35 * games, ROLES.get(role) + " ist in " + first[role] + " von " + games + " Spielen Platz 1");
            // Weiter gefasst: Der Rollenausgleich macht den Jungler gewollt öfter, Toplaner und Support seltener zum Besten.
            assertTrue(mvp >= 0.1 && mvp <= 0.35, ROLES.get(role) + " ist in " + mvp + " der Siege MVP");
            assertTrue(ace >= 0.1 && ace <= 0.35, ROLES.get(role) + " ist in " + ace + " der Niederlagen ACE");
        }
    }

    /** Modi mit eigenen Erwartungen: ARAM und URF insgesamt, Swiftplay je Rolle, ohne den gewollten Rollenausgleich. */
    @Test
    void otherModesAverageAboutFive() throws Exception {
        Path dir = Path.of(System.getProperty("wertung.home"), "cache", "_global", "riot", "participants");
        assumeTrue(Files.isDirectory(dir), "kein Ordner " + dir);
        Map<String, List<Double>> scores = new TreeMap<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.sorted().toList()) {
                JsonNode stored = Json.gunzip(Files.readAllBytes(file));
                String mode = stored.path("gameMode").asText("");
                if (!Set.of("ARAM", "URF", "SWIFTPLAY").contains(mode)) {
                    continue;
                }
                MatchParticipants.View view = MatchParticipants.view("EUW1_1", stored, Set.of(), Set.of());
                if (view.durationSec() < 600) {
                    continue;
                }
                view.teams().stream().flatMap(t -> t.players().stream()).filter(p -> view.ratings().containsKey(p.slot()))
                        .forEach(p -> scores.computeIfAbsent("SWIFTPLAY".equals(mode) ? mode + " " + p.position() : mode,
                                k -> new ArrayList<>()).add(view.ratings().get(p.slot()).score() - view.ratings().get(p.slot()).shift()));
            }
        }
        scores.forEach((group, list) -> {
            double mean = list.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double spread = Math.sqrt(list.stream().mapToDouble(s -> Math.pow(s - mean, 2)).average().orElse(0));
            System.out.printf("%-18s %.2f +- %.2f  (%d Wertungen)%n", group, mean, spread, list.size());
            if (list.size() >= 2 * MIN_GAMES) {
                assertTrue(mean >= 4.6 && mean <= 5.4, group + " liegt im Schnitt bei " + mean);
            }
        });
    }

    /** Schnitt der Spieler-Schnitte. */
    private static double meanPerPlayer(List<Row> list, ToDoubleFunction<Row> value) {
        return list.stream().collect(Collectors.groupingBy(Row::player, Collectors.averagingDouble(value)))
                .values().stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    private static double mean(List<Row> list, boolean win) {
        return list.stream().filter(r -> r.win() == win).mapToDouble(r -> r.rating().score()).average().orElse(0);
    }

    /** Anteil der Siege bzw. Niederlagen, in denen die Rolle die beste im Team war; gleichmäßig wären 0,2. */
    private static double best(List<Row> list, boolean win) {
        return list.stream().filter(r -> r.win() == win).mapToInt(r -> r.rating().badge() != null ? 1 : 0).average().orElse(0);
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
