package com.leaguetool.data.wiki;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Werte je Champion-Level (1–18) aus den Vorlagen {@code {{pp}}} und {@code {{pplevel}}} im Rohtext einer Fähigkeit.
 * Der Klartext nennt nur Anfang und Ende, hier stehen auch die Stufen dazwischen.
 */
final class WikiLevelTables {

    private static final int LEVELS = 18;
    private static final Pattern START = Pattern.compile("\\{\\{pp(level)?\\|");
    private static final Pattern TO = Pattern.compile("(.+?) to (.+?)(?: for (\\d+))?(?: by (.+))?");
    private static final Pattern STEP = Pattern.compile("then \\+?\\s*(.+?)\\*x(?: for (\\d+))?");
    /** „then + 16“ ohne {@code x}: ein einzelner Schritt. */
    private static final Pattern ONCE = Pattern.compile("then \\+\\s*(\\d+(?:\\.\\d+)?)");
    private static final Pattern THEN_TO = Pattern.compile("then to (.+)");
    private static final Pattern COUNTED = Pattern.compile("(.+?) for (\\d+)");
    private static final Pattern POINTS = Pattern.compile("(\\d+) to (\\d+)(?: by (\\d+))?");

    private WikiLevelTables() {
    }

    /** Alle lesbaren Tabellen in Textreihenfolge; Vorlagen mit anderer Achse ({@code type=}) zählen nicht. */
    static List<List<Double>> of(String wikitext) {
        List<List<Double>> tables = new ArrayList<>();
        Matcher m = START.matcher(wikitext);
        while (m.find()) {
            List<String> args = arguments(wikitext, m.end());
            // Aphelios' Chakrams wachsen nach Anzahl statt Level: die Tabelle zählt ab 0 Chakrams.
            boolean counted = args.stream().anyMatch(a -> a.strip().replace(" ", "").equals("type=numberofChakrams"));
            if (!counted && args.stream().anyMatch(a -> a.strip().startsWith("type"))) {
                continue;
            }
            List<String> positional = args.stream().map(String::strip)
                    .filter(a -> !a.isEmpty() && !a.matches("[a-z0-9 ]+=.*")).toList();
            List<Double> table = positional.isEmpty() ? List.of()
                    : table(positional.get(0), positional.size() > 1 && !counted ? positional.get(1) : "");
            if (!table.isEmpty()) {
                tables.add(table);
            }
        }
        return tables;
    }

    /** Argumente ab {@code from} bis zum Ende der Vorlage, getrennt an den {@code |} der obersten Ebene. */
    private static List<String> arguments(String text, int from) {
        List<String> args = new ArrayList<>();
        int depth = 0;
        int start = from;
        for (int i = from; i < text.length(); i++) {
            if (text.startsWith("{{", i) || text.startsWith("[[", i)) {
                depth++;
                i++;
            } else if (text.startsWith("}}", i) || text.startsWith("]]", i)) {
                if (depth == 0) {
                    args.add(text.substring(start, i));
                    return args;
                }
                depth--;
                i++;
            } else if (depth == 0 && text.charAt(i) == '|') {
                args.add(text.substring(start, i));
                start = i + 1;
            }
        }
        return args;
    }

    static List<Double> table(String values, String levels) {
        List<Integer> points = points(levels);
        List<Double> steps = values(values.replaceAll("\\s+", " "), points.size());
        if (steps.isEmpty()) {
            return List.of();
        }
        if (points.isEmpty()) {
            for (int level = 1; level <= steps.size(); level++) {
                points.add(level);
            }
        } else if (points.size() == 2 && levels.contains(" to ") && !levels.contains(";") && steps.size() > 2) {
            // „1 to 16“ bei 4 Werten: gleich verteilt auf 1, 6, 11, 16
            int first = points.get(0);
            double width = (points.get(1) - first) / (double) (steps.size() - 1);
            points.clear();
            for (int i = 0; i < steps.size(); i++) {
                points.add((int) Math.ceil(first + i * width - 1e-9));
            }
        }
        List<Double> result = new ArrayList<>();
        for (int level = 1; level <= LEVELS; level++) {
            int index = 0;
            while (index + 1 < Math.min(points.size(), steps.size()) && points.get(index + 1) <= level) {
                index++;
            }
            result.add(WikiExpr.round6(steps.get(index)));
        }
        return result;
    }

    /** „1;5;10“, „1 to 16“ (nur die Enden) oder „1;3 to 18“ (in gleichen Schritten). */
    private static List<Integer> points(String levels) {
        List<Integer> points = new ArrayList<>();
        if (levels.isBlank()) {
            return points;
        }
        String[] parts = levels.split(";");
        for (String part : parts) {
            String p = part.strip();
            Matcher range = POINTS.matcher(p);
            if (p.matches("\\d{1,3}")) {
                points.add(Integer.parseInt(p));
            } else if (range.matches()) {
                int from = Integer.parseInt(range.group(1));
                int to = Integer.parseInt(range.group(2));
                if (parts.length == 1 && range.group(3) == null) {
                    points.add(from);
                    points.add(to);
                } else {
                    int step = range.group(3) == null ? Math.max(1, from) : Integer.parseInt(range.group(3));
                    for (int level = from; level <= to; level += Math.max(1, step)) {
                        points.add(level);
                    }
                }
            } else {
                return new ArrayList<>();
            }
        }
        return points;
    }

    private static List<Double> values(String spec, int pointCount) {
        List<Double> result = new ArrayList<>();
        String[] parts = spec.split(";");
        if (parts.length > 1 && spec.contains("then")) {
            return increments(parts);
        }
        if (parts.length > 1) {
            for (String part : parts) {
                OptionalDouble v = WikiExpr.tryEval(part.strip());
                if (v.isEmpty()) {
                    return List.of();
                }
                result.add(v.getAsDouble());
            }
            return result;
        }
        Matcher to = TO.matcher(spec);
        if (to.matches()) {
            OptionalDouble a = WikiExpr.tryEval(to.group(1));
            OptionalDouble b = WikiExpr.tryEval(to.group(2));
            if (a.isEmpty() || b.isEmpty()) {
                return List.of();
            }
            int n = to.group(3) != null ? Integer.parseInt(to.group(3)) : pointCount > 2 ? pointCount : LEVELS;
            for (int i = 0; i < n; i++) {
                result.add(a.getAsDouble() + (b.getAsDouble() - a.getAsDouble()) * i / Math.max(1, n - 1));
            }
            return result;
        }
        if (spec.contains("x")) {
            for (int x = 1; x <= LEVELS; x++) {
                OptionalDouble v = WikiExpr.tryEval(spec, x);
                if (v.isEmpty()) {
                    return List.of();
                }
                result.add(v.getAsDouble());
            }
        }
        return result;
    }

    /** Anfang einer Staffel: eine Zahl, „35 to 53 for 7“, „30 to 80 by 10“ oder „20+5*(x-1) for 6“. */
    private static List<Double> head(String spec) {
        OptionalDouble single = WikiExpr.tryEval(spec);
        if (single.isPresent()) {
            return new ArrayList<>(List.of(single.getAsDouble()));
        }
        List<Double> result = new ArrayList<>();
        Matcher to = TO.matcher(spec);
        if (to.matches()) {
            OptionalDouble a = WikiExpr.tryEval(to.group(1));
            OptionalDouble b = WikiExpr.tryEval(to.group(2));
            OptionalDouble by = to.group(4) == null ? OptionalDouble.empty() : WikiExpr.tryEval(to.group(4));
            if (a.isEmpty() || b.isEmpty() || to.group(3) == null && by.orElse(0) <= 0) {
                return result;
            }
            int n = to.group(3) != null ? Integer.parseInt(to.group(3))
                    : (int) Math.round((b.getAsDouble() - a.getAsDouble()) / by.getAsDouble()) + 1;
            for (int i = 0; i < n && i < LEVELS; i++) {
                result.add(a.getAsDouble() + (b.getAsDouble() - a.getAsDouble()) * i / Math.max(1, n - 1));
            }
            return result;
        }
        Matcher counted = COUNTED.matcher(spec);
        if (counted.matches()) {
            for (int x = 1; x <= Integer.parseInt(counted.group(2)) && x <= LEVELS; x++) {
                OptionalDouble v = WikiExpr.tryEval(counted.group(1), x);
                if (v.isEmpty()) {
                    return new ArrayList<>();
                }
                result.add(v.getAsDouble());
            }
        }
        return result;
    }

    /** „30; then +5*x for 9; then +10*x for 3; then +25*x“ (Darius). */
    private static List<Double> increments(String[] parts) {
        List<Double> result = head(parts[0].strip());
        if (result.isEmpty()) {
            return List.of();
        }
        for (int i = 1; i < parts.length && result.size() < LEVELS; i++) {
            Matcher until = THEN_TO.matcher(parts[i].strip());
            if (until.matches()) {
                // „then to 140“: gleichmäßig über die restlichen Level (Ekko, Sona).
                OptionalDouble end = WikiExpr.tryEval(until.group(1));
                if (end.isEmpty()) {
                    return List.of();
                }
                double from = result.get(result.size() - 1);
                int rest = LEVELS - result.size();
                for (int k = 1; k <= rest; k++) {
                    result.add(from + (end.getAsDouble() - from) * k / rest);
                }
                continue;
            }
            Matcher once = ONCE.matcher(parts[i].strip());
            if (once.matches()) {
                result.add(result.get(result.size() - 1) + Double.parseDouble(once.group(1)));
                continue;
            }
            Matcher step = STEP.matcher(parts[i].strip());
            OptionalDouble add = step.matches() ? WikiExpr.tryEval(step.group(1)) : OptionalDouble.empty();
            if (add.isEmpty()) {
                return List.of();
            }
            int count = step.group(2) == null ? LEVELS - result.size() : Integer.parseInt(step.group(2));
            for (int k = 0; k < count && result.size() < LEVELS; k++) {
                result.add(result.get(result.size() - 1) + add.getAsDouble());
            }
        }
        return result;
    }
}
