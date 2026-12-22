package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.leaguetool.util.Json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Wie viele Drachen, Grubs und Herolde ein Team beim Spielstand erwarten konnte, für den Bonus des Junglers in
 * {@link MatchRating}. Spielstand ist das Gold der Lanes (ohne Jungler) am letzten Messpunkt vor jedem dieser Monster: Mit
 * schwachen Lanes sind sie viel schwerer zu holen. Gemessen am 22.12.2026 an 131.082 Ranked-Spielen, Herleitung:
 * {@code docs/summoner-wertung-objectives.md}.
 *
 * <p>Gespeichert wird bei den Teilnehmern ({@link MatchParticipants}) der Spielstand und nicht die Erwartung: Die Timeline
 * fällt früher aus dem Cache, und neue Messwerte gelten so auch für alte Spiele.
 */
final class MonsterChances {

    /** Feld in der Teilnehmer-Datei: je Monster {@code {"kind":"DRAGON","lead":-0.031}}. */
    static final String FIELD = "monsterLanes";

    /** Drachen (auch der Ahnendrache), Grubs und Herolde; der Baron zählt nicht. */
    enum Kind {
        DRAGON(1, 14.2), HORDE(1.0 / 3, 6.1), RIFTHERALD(1, 15.9);

        /** So viel zählt eines davon: drei Grubs wie ein Drache. */
        final double weight;
        /** Steigung der logistischen Kurve je Anteil Goldvorsprung (0,1 = 10 % des Lane-Golds beider Teams). */
        private final double slope;

        Kind(double weight, double slope) {
            this.weight = weight;
            this.slope = slope;
        }

        private static Optional<Kind> of(MatchTimeline.Event event) {
            if (event.type() != MatchTimeline.EventType.MONSTER || event.team() == null || event.detail() == null) {
                return Optional.empty();
            }
            return event.detail().contains("DRAGON") ? Optional.of(DRAGON) : named(event.detail());
        }

        private static Optional<Kind> named(String name) {
            for (Kind kind : values()) {
                if (kind.name().equals(name)) {
                    return Optional.of(kind);
                }
            }
            return Optional.empty();
        }
    }

    private MonsterChances() {
    }

    /**
     * Spielstand vor jedem Monster zum Speichern; leer, wenn nicht genau ein Jungler je Team bekannt ist. Die Rollen sind
     * die der Wertung ({@link MatchRating#junglers}), auch wenn Riot eine Position offen lässt.
     */
    static Optional<ArrayNode> states(List<MatchParticipants.Team> teams, MatchTimeline.View timeline) {
        List<Integer> junglers = MatchRating.junglers(teams);
        if (teams.size() != 2 || junglers.isEmpty()) {
            return Optional.empty();
        }
        Map<Integer, Integer> sides = new HashMap<>();
        for (int team = 0; team < teams.size(); team++) {
            for (MatchParticipants.Player player : teams.get(team).players()) {
                if (!junglers.contains(player.slot())) {
                    sides.put(player.slot(), team == 0 ? 1 : -1);
                }
            }
        }
        ArrayNode out = Json.MAPPER.createArrayNode();
        for (MatchTimeline.Event event : timeline.events()) {
            Kind.of(event).ifPresent(kind -> out.addObject().put("kind", kind.name())
                    .put("lead", Math.round(lead(timeline, sides, event.t()) * 10_000) / 10_000.0));
        }
        return Optional.of(out);
    }

    /** Goldvorsprung der blauen Lanes als Anteil am Lane-Gold beider Teams, am letzten Messpunkt bis {@code t}. */
    private static double lead(MatchTimeline.View timeline, Map<Integer, Integer> sides, int t) {
        int frame = 0;
        while (frame + 1 < timeline.times().size() && timeline.times().get(frame + 1) <= t) {
            frame++;
        }
        double lead = 0;
        double sum = 0;
        for (MatchTimeline.Player player : timeline.players()) {
            Integer side = sides.get(player.slot());
            if (side != null) {
                lead += side * player.gold().get(frame);
                sum += player.gold().get(frame);
            }
        }
        return sum == 0 ? 0 : lead / sum;
    }

    /**
     * Erwarteter Anteil des blauen Teams (0 bis 1) an diesen Monstern, gewichtet wie in der Wertung; leer ohne
     * gespeicherten Spielstand oder ohne Monster.
     */
    static Optional<Double> expectedBlueShare(JsonNode stored) {
        double expected = 0;
        double sum = 0;
        for (JsonNode state : stored.path(FIELD)) {
            Kind kind = Kind.named(state.path("kind").asText()).orElse(null);
            if (kind != null) {
                expected += kind.weight / (1 + Math.exp(-kind.slope * state.path("lead").asDouble()));
                sum += kind.weight;
            }
        }
        return sum == 0 ? Optional.empty() : Optional.of(expected / sum);
    }

    /** Anteil je Team an allen Drachen, Grubs und Herolden des Spiels, leer, wenn keine fielen oder die Zahlen fehlen. */
    static List<Double> shares(List<MatchParticipants.Team> teams) {
        List<Double> monsters = new ArrayList<>();
        for (MatchParticipants.Team team : teams) {
            Map<String, Integer> o = team.objectives();
            monsters.add(o.getOrDefault("dragon", 0) * Kind.DRAGON.weight + o.getOrDefault("horde", 0) * Kind.HORDE.weight
                    + o.getOrDefault("riftHerald", 0) * Kind.RIFTHERALD.weight);
        }
        double sum = monsters.stream().mapToDouble(Double::doubleValue).sum();
        return sum == 0 ? List.of() : monsters.stream().map(m -> m / sum).toList();
    }
}
