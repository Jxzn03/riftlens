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
import java.util.OptionalDouble;

/**
 * Wie ähnlich sich zwei Champions auf einer Rolle spielen, gemessen an 120.000 Ranked-Spielen: Schadensart, Einstecken, CC,
 * Heilung, Kills und Tode, Farm, Türme und Objectives, Items, Reichweite. Die Werte der Datei sind je Rolle standardisiert, die
 * Merkmalsgruppen zählen gleich viel. Champions mit zu wenigen Spielen auf der Rolle fehlen.
 */
final class ChampionStyle {

    private static final String RESOURCE = "/com/leaguetool/summoner/champion-style.csv";
    /** Die Datei speichert die Werte mal 10, der Abstand im Quadrat also mal 100. */
    private static final double SCALE = 100;
    /** Abstand im Quadrat, bei dem die Ähnlichkeit auf 1/e fällt. */
    private static final double WIDTH = 12;
    private static final Map<Role, Map<Integer, int[]>> STYLES = load();

    private ChampionStyle() {
    }

    /** 1 = gleich, gegen 0 = fremd; leer, wenn einer der beiden auf der Rolle nicht gemessen ist. */
    static OptionalDouble similarity(Role role, int a, int b) {
        int[] x = STYLES.get(role).get(a);
        int[] y = STYLES.get(role).get(b);
        if (x == null || y == null) {
            return OptionalDouble.empty();
        }
        double sum = 0;
        for (int i = 0; i < x.length; i++) {
            double d = x[i] - y[i];
            sum += d * d;
        }
        return OptionalDouble.of(Math.exp(-sum / SCALE / WIDTH));
    }

    private static Map<Role, Map<Integer, int[]>> load() {
        Map<Role, Map<Integer, int[]>> out = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            out.put(role, new HashMap<>());
        }
        try (InputStream in = ChampionStyle.class.getResourceAsStream(RESOURCE);
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            List<String[]> lines = reader.lines().filter(l -> !l.isBlank() && !l.startsWith("#")).map(l -> l.split(",")).toList();
            for (String[] line : lines.subList(1, lines.size())) {
                int[] values = new int[line.length - 2];
                for (int i = 0; i < values.length; i++) {
                    values[i] = Integer.parseInt(line[i + 2]);
                }
                out.get(Role.valueOf(line[0])).put(Integer.valueOf(line[1]), values);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
