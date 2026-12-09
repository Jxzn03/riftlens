package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Meisterschaft eines Champions, für die Anzeige und das gespeicherte Profil. {@code grades} sind die Noten der laufenden
 * Saison-Meilensteine, {@code untilNext} wird nach Stufe 10 negativ (Punkte über der Stufe).
 *
 * @param accounts Anzahl der zusammengezählten Konten in der Übersicht aller eigenen Konten, sonst {@code null}
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Mastery(int championKey, int level, long points, long lastPlayed, long sinceLevel, long untilNext, int tokens,
               int seasonMilestone, List<String> grades, Map<String, Integer> required, int rewardMarks,
               @JsonInclude(JsonInclude.Include.NON_NULL) Integer accounts) {

    /** Alle Meisterschaften des Kontos, wie Riot sie liefert (Punkte absteigend, wie bei op.gg). */
    public static List<Mastery> of(JsonNode masteries) {
        List<Mastery> rows = new ArrayList<>();
        for (JsonNode m : masteries) {
            List<String> grades = new ArrayList<>();
            m.path("milestoneGrades").forEach(g -> grades.add(g.asText()));
            JsonNode next = m.path("nextSeasonMilestone");
            Map<String, Integer> required = new TreeMap<>();
            next.path("requireGradeCounts").fields().forEachRemaining(e -> required.put(e.getKey(), e.getValue().asInt()));
            rows.add(new Mastery(m.path("championId").asInt(), m.path("championLevel").asInt(),
                    m.path("championPoints").asLong(), m.path("lastPlayTime").asLong(),
                    m.path("championPointsSinceLastLevel").asLong(), m.path("championPointsUntilNextLevel").asLong(),
                    m.path("tokensEarned").asInt(), m.path("championSeasonMilestone").asInt(),
                    grades, required, next.path("rewardMarks").asInt(0), null));
        }
        return rows;
    }

    /**
     * Meisterschaft mehrerer Konten je Champion: Punkte zusammengezählt, Stufe, Fortschritt und Noten vom Konto mit der
     * höchsten Stufe (bei Gleichstand mehr Punkte), zuletzt gespielt das jüngste Datum. Sortiert nach Punkten.
     */
    public static List<Mastery> combine(List<List<Mastery>> perAccount) {
        Comparator<Mastery> rank = Comparator.comparingInt(Mastery::level).thenComparingLong(Mastery::points);
        Map<Integer, List<Mastery>> byChampion = new HashMap<>();
        perAccount.forEach(list -> list.forEach(
                m -> byChampion.computeIfAbsent(m.championKey(), k -> new ArrayList<>()).add(m)));
        return byChampion.values().stream()
                .map(entries -> entries.stream().reduce((best, next) -> rank.compare(next, best) > 0 ? next : best).orElseThrow()
                        .summed(entries.stream().mapToLong(Mastery::points).sum(),
                                entries.stream().mapToLong(Mastery::lastPlayed).max().orElse(0), entries.size()))
                .sorted(Comparator.comparingLong(Mastery::points).reversed().thenComparingInt(Mastery::championKey))
                .toList();
    }

    private Mastery summed(long totalPoints, long latest, int accountCount) {
        return new Mastery(championKey, level, totalPoints, latest, sinceLevel, untilNext, tokens, seasonMilestone, grades,
                required, rewardMarks, accountCount);
    }
}
