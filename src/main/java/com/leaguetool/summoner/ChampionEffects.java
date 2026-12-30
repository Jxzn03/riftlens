package com.leaguetool.summoner;

import com.leaguetool.model.Role;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Was am Abstand zum Lane-Gegner am Champion liegt und nicht am Spieler: Ein Tank macht weniger Schaden, ein Enchanter hat
 * weniger CS. Je Rolle, Champion und Kennzahl in typischen Streuungen, gemessen an 38.799 Ranked-Spielen; Champions mit unter
 * 40 Spielen auf der Rolle fehlen.
 */
final class ChampionEffects {

    private static final String RESOURCE = "/com/leaguetool/summoner/evaluation-champions.csv";
    private static final Map<Role, Map<Integer, double[]>> EFFECTS = load();

    private ChampionEffects() {
    }

    /** Üblicher Vorsprung des eigenen Champions auf den gegnerischen in typischen Streuungen; 0, wenn einer unbekannt ist. */
    static double shift(Role role, PlayerEvaluation.Metric metric, int champion, int opponent) {
        Map<Integer, double[]> known = EFFECTS.get(role);
        double[] own = known.get(champion);
        double[] other = known.get(opponent);
        return own == null || other == null ? 0 : own[metric.ordinal()] - other[metric.ordinal()];
    }

    private static Map<Role, Map<Integer, double[]>> load() {
        Map<Role, Map<Integer, double[]>> out = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            out.put(role, new HashMap<>());
        }
        try (InputStream in = ChampionEffects.class.getResourceAsStream(RESOURCE);
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            List<String[]> lines = reader.lines().filter(l -> !l.isBlank() && !l.startsWith("#")).map(l -> l.split(";")).toList();
            String[] head = lines.get(0);
            for (String[] line : lines.subList(1, lines.size())) {
                double[] values = new double[PlayerEvaluation.Metric.values().length];
                for (int i = 2; i < head.length; i++) {
                    values[PlayerEvaluation.Metric.valueOf(head[i]).ordinal()] = Double.parseDouble(line[i]);
                }
                out.get(Role.valueOf(line[0])).put(Integer.valueOf(line[1]), values);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
