package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiLeveling;
import com.leaguetool.data.wiki.WikiRatio;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Anteile am Leben des Ziels in einem Wiki-Wert, gelesen aus dessen Klartext. Zwei Formen: „80 (+ 4 – 6 % (+ 1,5 % je
 * 100 AP) of target's maximum health)“ und ein Wert, der ganz ein Anteil ist („4 – 8% of target's current health“).
 *
 * @param parts      Anteile neben dem festen Wert
 * @param wholeValue der Wert selbst ist ein Anteil dieser Lebensart (dann ohne festen Schaden), sonst {@code null}
 * @param complete   {@code false}, wenn etwas nicht gerechnet werden kann (Stapel wie „per mark“)
 */
public record HealthShare(List<Part> parts, Health wholeValue, boolean complete) {

    public enum Health { MAXIMUM, CURRENT, MISSING, BONUS }

    /** @param percentPerRank Prozent je Rang, Skalierungen des Angreifers eingerechnet */
    public record Part(Health health, List<Double> percentPerRank) {
    }

    private static final Pattern TARGET_HEALTH =
            Pattern.compile("(?:primary )?target's (maximum|current|missing|bonus) health");
    private static final Pattern WHOLE = Pattern.compile(
            "^[\\d. /–]+%\\s*of (?:the )?(?:primary )?target's (maximum|current|missing|bonus) health$");
    private static final String NUMBERS = "(\\d+(?:\\.\\d+)?(?:\\s*[/–]\\s*\\d+(?:\\.\\d+)?)*)\\s*%";
    private static final Pattern SHARE = Pattern.compile("^\\(\\s*\\+\\s*" + NUMBERS);
    private static final Pattern PER = Pattern.compile("^\\(\\s*\\+\\s*" + NUMBERS + "\\s*per (\\d+) (.+?)\\s*\\)$");

    private static final Pattern PER_STACK = Pattern.compile(
            "^\\(\\s*\\+\\s*" + NUMBERS + "\\s*per (?:Feast stack|mark)\\s*\\)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern STARDUST = Pattern.compile("^\\((\\d+(?:\\.\\d+)?)% Stardust\\)$");

    public static Optional<HealthShare> of(WikiLeveling l, int ranks, FinalStats attacker, String champion) {
        return of(l, ranks, attacker, champion, 0);
    }

    /**
     * @param ranks  Rangzahl für Angaben wie „4 – 6“
     * @param stacks Champion-Stapel, siehe {@link ChampionStacks}
     */
    public static Optional<HealthShare> of(WikiLeveling l, int ranks, FinalStats attacker, String champion, int stacks) {
        String text = l.text().replace('\n', ' ');
        List<String> groups = new ArrayList<>();
        StringBuilder base = new StringBuilder();
        split(text, base, groups);
        Matcher whole = WHOLE.matcher(base.toString().replaceAll("\\s+", " ").strip());
        Health wholeValue = whole.matches() ? health(whole.group(1)) : null;

        List<Part> parts = new ArrayList<>();
        boolean complete = true;
        for (String group : groups) {
            List<String> inner = new ArrayList<>();
            StringBuilder outer = new StringBuilder();
            split(group.substring(1, group.length() - 1), outer, inner);
            Matcher target = TARGET_HEALTH.matcher(outer);
            if (!target.find()) {
                continue;
            }
            // Aurelion Sol: „(3.1% Stardust)%“, der Anteil wächst nur mit den Stapeln.
            Matcher stardust = inner.size() == 1 ? STARDUST.matcher(inner.get(0)) : null;
            boolean dust = stardust != null && stardust.matches();
            Matcher share = SHARE.matcher("(" + outer.toString().strip());
            if (!dust && (!share.find() || group.contains("based on level"))) {
                complete = false;
                continue;
            }
            double[] percent = dust
                    ? perRank(String.valueOf(Double.parseDouble(stardust.group(1)) * stacks / 100), ranks)
                    : perRank(share.group(1), ranks);
            for (String g : dust ? List.<String>of() : inner) {
                Matcher stack = PER_STACK.matcher(g);
                if (stack.matches()) {
                    double[] step = perRank(stack.group(1), ranks);
                    for (int i = 0; i < ranks; i++) {
                        percent[i] += step[i] * stacks;
                    }
                    continue;
                }
                Matcher per = PER.matcher(g);
                Optional<ScalingStat> stat = per.matches()
                        ? ScalingStat.parse(per.group(3).replace("'", "’").replace("’", "'"), champion) : Optional.empty();
                if (stat.isEmpty()) {
                    complete = false;
                    continue;
                }
                double[] step = perRank(per.group(1), ranks);
                for (int i = 0; i < ranks; i++) {
                    percent[i] += step[i] * stat.get().valueFrom(attacker) / Double.parseDouble(per.group(2));
                }
            }
            List<Double> values = new ArrayList<>();
            for (double p : percent) {
                values.add(p);
            }
            parts.add(new Part(health(target.group(1)), values));
        }
        if (wholeValue == null && parts.isEmpty()) {
            return Optional.empty();
        }
        // Übrige Skalierungen, die auch der Wert „mit Build“ nicht kennt.
        for (WikiRatio ratio : l.ratios()) {
            String stat = ratio.stat();
            if (!stat.startsWith("nested ") && !stat.contains("target") && !stat.startsWith("per ")
                    && ScalingStat.parse(stat, champion).isEmpty()) {
                complete = false;
            }
        }
        return Optional.of(new HealthShare(parts, wholeValue, complete));
    }

    /** Trennt die äußersten Klammergruppen ab; {@code base} bekommt den Rest. */
    private static void split(String text, StringBuilder base, List<String> groups) {
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                if (depth++ == 0) {
                    start = i;
                }
            } else if (c == ')' && depth > 0) {
                if (--depth == 0) {
                    groups.add(text.substring(start, i + 1));
                }
            } else if (depth == 0) {
                base.append(c);
            }
        }
    }

    /** „25 / 30 / 35“ je Rang, „4 – 6“ gleichmäßig über die Ränge, „8“ für alle. */
    private static double[] perRank(String numbers, int ranks) {
        boolean range = numbers.contains("–");
        String[] n = numbers.split("\\s*[/–]\\s*");
        double first = Double.parseDouble(n[0]);
        double[] result = new double[ranks];
        for (int i = 0; i < ranks; i++) {
            result[i] = range && ranks > 1
                    ? first + (Double.parseDouble(n[n.length - 1]) - first) * i / (ranks - 1)
                    : Double.parseDouble(n[Math.min(i, n.length - 1)]);
        }
        return result;
    }

    private static Health health(String word) {
        return Health.valueOf(word.toUpperCase(Locale.ROOT));
    }
}
