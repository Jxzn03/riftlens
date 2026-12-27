package com.leaguetool.data.wiki;

import com.leaguetool.model.AbilitySlot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.leaguetool.data.wiki.WikiPlaceholders.LEVELS_END;
import static com.leaguetool.data.wiki.WikiPlaceholders.LEVELS_START;
import static com.leaguetool.data.wiki.WikiPlaceholders.RANKS_END;
import static com.leaguetool.data.wiki.WikiPlaceholders.RANKS_START;

/**
 * Best-effort-Auswertung der rangabhängigen Werte einer Fähigkeit.
 *
 * <p>Quelle sind {@code {{st|Label|Wert|Label2|Wert2}}}-Templates (Parameter {@code leveling},
 * {@code leveling2}, …). Ein Wert besteht typischerweise aus einem {@code {{ap|...}}} für den Basiswert und
 * Skalierungen in der Form {@code (+ X% STAT)}.
 *
 * <ul>
 *   <li>{@code {{ap|A to B}}}: linear auf die Rangzahl interpoliert; {@code {{ap|A to B N}}} mit eigener
 *       Rangzahl N</li>
 *   <li>{@code {{ap|a|b|c|d|e}}}: explizite Werte; einfache Ausdrücke wie {@code 35*2} werden ausgewertet</li>
 *   <li>einzelne Zahl oder einzelner Ausdruck: gilt für alle Ränge; ohne {@code {{ap}}} zählt nur eine Zahl am
 *       Anfang des Werts (außerhalb von Skalierungen und {@code {{pp}}}) als Basiswert, sonst bleibt
 *       {@link WikiLeveling#valuesPerRank()} leer</li>
 *   <li>Skalierungen: {@code (+ 50% AP)}, {@code (+ {{ap|50*2}}% AP)}, {@code (+ 20 – 40% AP)},
 *       {@code (+ 20 / 30 / 40% AP)}</li>
 * </ul>
 *
 * <p>Nicht abgedeckt (bleibt nur im Klartext {@link WikiLeveling#text()}): Werte je Champion-Level
 * ({@code {{pp|...}}}), bedingte Werte
 * innerhalb eines Textes sowie mehrere Basiswerte in einem Wert (nur der erste zählt).
 */
public final class WikiLevelingParser {

    private static final Pattern MARKER = Pattern.compile(RANKS_START + "(\\d+)" + RANKS_END);
    private static final Pattern ONLY_MARKER = Pattern.compile("^" + RANKS_START + "(\\d+)" + RANKS_END + "$");
    private static final Pattern PP_MARKER = Pattern.compile(LEVELS_START + "(\\d+)" + LEVELS_END);
    private static final Pattern RATIO_GROUP = Pattern.compile("\\(\\s*\\+\\s*([^()]*?)\\s*\\)");
    private static final Pattern RATIO_CONTENT = Pattern.compile("^(.+?)\\s*%\\s*(.+)$", Pattern.DOTALL);
    private static final Pattern STEPS = Pattern.compile("^(.+?) to (.+?) for (\\d+)$");
    private static final Pattern LEVEL_RANGE = Pattern.compile("^(\\d+) to (\\d+)$");
    /** Skalierung ohne Prozentzeichen, z. B. "0.5 per 100 AP". */
    private static final Pattern FLAT_PER = Pattern.compile("^(.+?)\\s+(per 100 .+)$", Pattern.DOTALL);
    /** Zahl am Anfang des Basisteils, z. B. "2 seconds" oder "30%". */
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\+?(-?\\d+(?:\\.\\d+)?)(?![\\d.])");

    private WikiLevelingParser() {
    }

    /** Wert eines {@code {{ap|...}}} bzw. {@code {{pp|...}}} ({@code values == null}) mit seinem Klartext. */
    private record Marker(WikiExpr.RankValues values, String plain, List<Double> levels) {
        Marker(WikiExpr.RankValues values, String plain) {
            this(values, plain, List.of());
        }
    }

    /** Standard-Rangzahl: R = 3, sonst 5. */
    public static int defaultRanks(AbilitySlot slot) {
        return slot == AbilitySlot.R ? 3 : 5;
    }

    /**
     * Wertet einen {@code leveling}-Parameter aus (kann mehrere {@code {{st|...}}} enthalten).
     *
     * @param ranks Rangzahl für {@code A to B} und Einzelwerte
     */
    public static List<WikiLeveling> parse(String levelingWikitext, int ranks) {
        // Gerechnet wird wie bisher mit dem Fernkampfwert, angezeigt werden beide Werte.
        List<WikiLeveling> computed = leveling(levelingWikitext, ranks, true);
        List<WikiLeveling> shown = leveling(levelingWikitext, ranks, false);
        List<WikiLeveling> result = new ArrayList<>();
        for (int i = 0; i < computed.size(); i++) {
            WikiLeveling values = computed.get(i);
            WikiLeveling text = shown.get(i);
            result.add(new WikiLeveling(text.label(), values.valuesPerRank(), values.ratios(), text.text(),
                    values.levelValues()));
        }
        return result;
    }

    private static List<WikiLeveling> leveling(String levelingWikitext, int ranks, boolean rangedOnly) {
        if (levelingWikitext == null || levelingWikitext.isBlank()) {
            return List.of();
        }
        List<Marker> markers = new ArrayList<>();
        List<String[]> pairs = new ArrayList<>();
        WikiMarkup.TemplateHandler handler = (name, pos, named) -> switch (name) {
            case "ap" -> marker(markers, pos, named, ranks);
            case "pp", "pplevel" -> ppMarker(markers, pos, named);
            case "st" -> {
                for (int i = 0; i < pos.size(); i += 2) {
                    pairs.add(new String[]{pos.get(i), i + 1 < pos.size() ? pos.get(i + 1) : ""});
                }
                yield "";
            }
            default -> rangedOnly ? ranged(name, pos) : null;
        };
        WikiMarkup.expandTemplates(WikiMarkup.preprocess(levelingWikitext), handler);

        List<WikiLeveling> result = new ArrayList<>();
        for (String[] pair : pairs) {
            String label = plain(WikiMarkup.finish(pair[0]), markers);
            if (label.isEmpty() && pair[1].isBlank()) {
                continue;
            }
            result.add(buildLeveling(label, WikiMarkup.finish(pair[1]), markers, ranks));
        }
        return result;
    }

    /** {@code {{rd|Nahkampf|Fernkampf}}} als Fernkampfwert, sonst {@code null} (Standardbehandlung). */
    private static String ranged(String name, List<String> pos) {
        return name.equals("rd") && !pos.isEmpty() ? pos.get(pos.size() - 1) : null;
    }

    /**
     * Werte je Rang aus einem einfachen Parameter wie {@code cooldown} oder {@code cost}: "7",
     * {@code {{ap|12 to 8}}}, {@code {{tt|{{ap|9 to 5}}|...}}} oder "a / b / c".
     *
     * @return leer, wenn kein Zahlenwert erkennbar ist
     */
    public static List<Double> parseRankValues(String wikitext, int ranks) {
        if (wikitext == null || wikitext.isBlank()) {
            return List.of();
        }
        List<Marker> markers = new ArrayList<>();
        WikiMarkup.TemplateHandler handler = (name, pos, named) -> switch (name) {
            case "ap" -> marker(markers, pos, named, ranks);
            case "pp", "pplevel" -> ppMarker(markers, pos, named);
            default -> ranged(name, pos);
        };
        String v = WikiMarkup.finish(WikiMarkup.expandTemplates(WikiMarkup.preprocess(wikitext), handler));
        Matcher m = MARKER.matcher(v);
        if (m.find()) {
            return markers.get(Integer.parseInt(m.group(1))).values().withRanks(ranks).values();
        }
        if (PP_MARKER.matcher(v).find()) {
            return List.of(); // Werte je Champion-Level, nicht je Rang
        }
        return WikiExpr.rankValues(v, ranks).map(rv -> rv.withRanks(ranks).values()).orElse(List.of());
    }

    /**
     * Eigene Rangzahl, falls ein Text ein {@code {{ap|...}}} mit fester Länge enthält (explizite Werte,
     * {@code A to B N} oder {@code Formel for N}).
     */
    static OptionalInt detectRanks(String wikitext) {
        if (wikitext == null || !wikitext.contains("{{")) {
            return OptionalInt.empty();
        }
        int[] found = {-1};
        WikiMarkup.TemplateHandler handler = (name, pos, named) -> {
            if (name.equals("ap") && found[0] < 0) {
                WikiExpr.rankValues(pos, 5)
                        .filter(rv -> rv.kind() == WikiExpr.Kind.FIXED && rv.values().size() > 1)
                        .ifPresent(rv -> found[0] = rv.values().size());
            }
            return null;
        };
        WikiMarkup.expandTemplates(WikiMarkup.preprocess(wikitext), handler);
        return found[0] > 0 ? OptionalInt.of(found[0]) : OptionalInt.empty();
    }

    private static String marker(List<Marker> markers, List<String> pos, Map<String, String> named, int ranks) {
        String plain = WikiMarkup.formatAp(pos, named.get("key"));
        Optional<WikiExpr.RankValues> rv = WikiExpr.rankValues(pos, ranks);
        if (rv.isEmpty()) {
            return plain;
        }
        markers.add(new Marker(rv.get(), plain));
        return RANKS_START + Integer.toString(markers.size() - 1) + RANKS_END;
    }

    private static String ppMarker(List<Marker> markers, List<String> pos, Map<String, String> named) {
        markers.add(new Marker(null, WikiMarkup.formatPp(pos, named.get("key")), levelSteps(pos)));
        return LEVELS_START + Integer.toString(markers.size() - 1) + LEVELS_END;
    }

    /** {@code {{pp|10 to 40 for 6|1 to 16}}}: 6 Stufen, erreicht auf Level 1 bis 16; sonst leer. */
    private static List<Double> levelSteps(List<String> pos) {
        List<Double> spread = spreadOverLevels(pos);
        if (!spread.isEmpty()) {
            return spread;
        }
        Matcher values = pos.size() < 2 ? null : STEPS.matcher(pos.get(0).trim());
        Matcher levels = pos.size() < 2 ? null : LEVEL_RANGE.matcher(pos.get(1).trim());
        if (values == null || !values.matches() || !levels.matches()) {
            return List.of();
        }
        OptionalDouble from = WikiExpr.tryEval(values.group(1));
        OptionalDouble to = WikiExpr.tryEval(values.group(2));
        int count = Integer.parseInt(values.group(3));
        if (from.isEmpty() || to.isEmpty() || count < 2) {
            return List.of();
        }
        int first = Integer.parseInt(levels.group(1));
        double width = (Integer.parseInt(levels.group(2)) - first) / (double) (count - 1);
        List<Double> result = new ArrayList<>();
        for (int level = 1; level <= 18; level++) {
            int step = Math.max(0, Math.min(count - 1, (int) Math.floor((level - first) / width + 1e-9)));
            result.add(WikiExpr.round6(from.getAsDouble() + (to.getAsDouble() - from.getAsDouble()) * step / (count - 1)));
        }
        return result;
    }

    private static final Pattern PLAIN_RANGE = Pattern.compile("(\\d+(?:\\.\\d+)?) to (\\d+(?:\\.\\d+)?)");
    private static final Pattern POINT_RANGE = Pattern.compile("(\\d+) to (\\d+) by (\\d+)");

    /** {@code {{pp|50 to 120}}} (Level 1–18) oder {@code {{pp|0 to 72|1;10 to 18 by 1}}} (nur an diesen Levels). */
    private static List<Double> spreadOverLevels(List<String> pos) {
        Matcher values = pos.isEmpty() || pos.size() > 2 ? null : PLAIN_RANGE.matcher(pos.get(0).trim());
        if (values == null || !values.matches()) {
            return List.of();
        }
        List<Integer> points = new ArrayList<>();
        if (pos.size() == 1) {
            for (int level = 1; level <= 18; level++) {
                points.add(level);
            }
        } else {
            for (String part : pos.get(1).split(";")) {
                Matcher range = POINT_RANGE.matcher(part.trim());
                if (range.matches()) {
                    int step = Math.max(1, Integer.parseInt(range.group(3)));
                    for (int level = Integer.parseInt(range.group(1)); level <= Integer.parseInt(range.group(2)); level += step) {
                        points.add(level);
                    }
                } else if (part.trim().matches("\\d{1,2}") && pos.get(1).contains(";")) {
                    points.add(Integer.parseInt(part.trim()));
                } else {
                    return List.of();
                }
            }
        }
        if (points.size() < 2) {
            return List.of();
        }
        double from = Double.parseDouble(values.group(1));
        double to = Double.parseDouble(values.group(2));
        List<Double> result = new ArrayList<>();
        for (int level = 1; level <= 18; level++) {
            int index = 0;
            while (index + 1 < points.size() && points.get(index + 1) <= level) {
                index++;
            }
            result.add(WikiExpr.round6(from + (to - from) * index / (points.size() - 1)));
        }
        return result;
    }

    private static WikiLeveling buildLeveling(String label, String value, List<Marker> markers, int ranks) {
        // Basisteil: ohne Skalierungsgruppen "(+ ...)" (auch nicht auswertbare) und ohne Werte je Champion-Level
        // Verschachtelte Gruppen von innen nach außen, sonst gälte „5 (+ 1 % (+ …) of …)“ als Basiswert 1.
        String stripped = value;
        for (String next = RATIO_GROUP.matcher(stripped).replaceAll(" "); !next.equals(stripped);
                next = RATIO_GROUP.matcher(stripped).replaceAll(" ")) {
            stripped = next;
        }
        String base = PP_MARKER.matcher(stripped).replaceAll(" ").trim();

        // Rangzahl dieses Werts: erste Angabe mit eigener Länge im Basisteil, sonst Standard
        int count = ranks;
        Matcher mm = MARKER.matcher(base);
        while (mm.find()) {
            WikiExpr.RankValues rv = markers.get(Integer.parseInt(mm.group(1))).values();
            if (rv.kind() == WikiExpr.Kind.FIXED) {
                count = rv.values().size();
                break;
            }
        }

        List<WikiRatio> ratios = new ArrayList<>();
        Matcher rm = RATIO_GROUP.matcher(value);
        while (rm.find()) {
            // Eine Skalierung innerhalb einer anderen („1 % (+ 0,25 % je 100 AP) des Ziel-Lebens“) vergrößert nur den
            // äußeren Anteil und darf nicht zum Wert selbst zählen.
            boolean nested = depth(value, rm.start()) > 0;
            parseRatio(rm.group(1), markers, count)
                    .map(r -> nested ? new WikiRatio(r.percentsPerRank(), "nested " + r.stat()) : r)
                    .ifPresent(ratios::add);
        }

        // Basiswert: erstes {{ap}} im Basisteil, sonst eine Zahl am Anfang ("2 seconds"), sonst leer
        List<Double> values = List.of();
        Matcher first = MARKER.matcher(base);
        if (first.find()) {
            values = markers.get(Integer.parseInt(first.group(1))).values().withRanks(count).values();
        } else {
            Matcher num = LEADING_NUMBER.matcher(base);
            if (num.find()) {
                values = Collections.nCopies(count, WikiExpr.round6(Double.parseDouble(num.group(1))));
            }
        }
        List<Double> levels = List.of();
        Matcher pp = PP_MARKER.matcher(stripped);
        if (values.isEmpty() && pp.find()) {
            levels = markers.get(Integer.parseInt(pp.group(1))).levels();
        }
        return new WikiLeveling(label, values, ratios, plain(value, markers), levels);
    }

    /** Zahl der vor {@code end} geöffneten und noch nicht geschlossenen Klammern. */
    private static int depth(String value, int end) {
        int depth = 0;
        for (int i = 0; i < end; i++) {
            char c = value.charAt(i);
            depth += c == '(' ? 1 : c == ')' ? -1 : 0;
        }
        return depth;
    }

    private static Optional<WikiRatio> parseRatio(String content, List<Marker> markers, int count) {
        Matcher m = RATIO_CONTENT.matcher(content.trim());
        if (!m.matches()) {
            m = FLAT_PER.matcher(content.trim());
            if (!m.matches()) {
                return Optional.empty();
            }
        }
        String numberPart = m.group(1).trim();
        String stat = normalizeStat(plain(m.group(2), markers));
        if (stat.isEmpty()) {
            return Optional.empty();
        }
        Matcher only = ONLY_MARKER.matcher(numberPart);
        if (only.matches()) {
            WikiExpr.RankValues rv = markers.get(Integer.parseInt(only.group(1))).values();
            return Optional.of(new WikiRatio(rv.withRanks(count).values(), stat));
        }
        if (MARKER.matcher(numberPart).find() || PP_MARKER.matcher(numberPart).find()) {
            return Optional.empty();
        }
        return WikiExpr.rankValues(numberPart, count)
                .map(rv -> new WikiRatio(rv.withRanks(count).values(), stat));
    }

    /**
     * Normalisiert eine Stat-Bezeichnung: Kleinschreibung, "of " am Anfang entfernt, "max" → "maximum",
     * "MR" → "magic resistance", "attack damage"/"ability power" → "AD"/"AP", "the target's" → "target's".
     */
    static String normalizeStat(String stat) {
        String s = WS_RUN.matcher(stat.trim().toLowerCase(Locale.ROOT)).replaceAll(" ");
        s = TRAILING_PUNCT.matcher(s).replaceAll("").trim();
        s = LEADING_OF.matcher(s).replaceAll("");
        s = THE_TARGETS.matcher(s).replaceAll("target's");
        s = WORD_MAX.matcher(s).replaceAll("maximum");
        s = WORD_MR.matcher(s).replaceAll("magic resistance");
        s = WORD_MAGIC_RESIST.matcher(s).replaceAll("magic resistance");
        s = WORD_HP.matcher(s).replaceAll("health");
        s = WORD_ATTACK_DAMAGE.matcher(s).replaceAll("AD");
        s = WORD_ABILITY_POWER.matcher(s).replaceAll("AP");
        s = WORD_AD.matcher(s).replaceAll("AD");
        s = WORD_AP.matcher(s).replaceAll("AP");
        return s.trim();
    }

    // Vorkompilierte Muster für normalizeStat (gleiche Reihenfolge wie zuvor mit replaceAll).
    private static final Pattern WS_RUN = Pattern.compile("\\s+");
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[.,;:]+$");
    private static final Pattern LEADING_OF = Pattern.compile("^of\\s+");
    private static final Pattern THE_TARGETS = Pattern.compile("\\bthe target's\\b");
    private static final Pattern WORD_MAX = Pattern.compile("\\bmax\\b");
    private static final Pattern WORD_MR = Pattern.compile("\\bmr\\b");
    private static final Pattern WORD_MAGIC_RESIST = Pattern.compile("\\bmagic resist\\b");
    private static final Pattern WORD_HP = Pattern.compile("\\bhp\\b");
    private static final Pattern WORD_ATTACK_DAMAGE = Pattern.compile("\\battack damage\\b");
    private static final Pattern WORD_ABILITY_POWER = Pattern.compile("\\bability power\\b");
    private static final Pattern WORD_AD = Pattern.compile("\\bad\\b");
    private static final Pattern WORD_AP = Pattern.compile("\\bap\\b");

    /** Ersetzt Marker durch den Klartext des jeweiligen {@code {{ap|...}}} bzw. {@code {{pp|...}}}. */
    private static String plain(String text, List<Marker> markers) {
        String s = text;
        if (s.indexOf(RANKS_START) >= 0) {
            s = MARKER.matcher(s).replaceAll(r ->
                    Matcher.quoteReplacement(markers.get(Integer.parseInt(r.group(1))).plain()));
        }
        if (s.indexOf(LEVELS_START) >= 0) {
            s = PP_MARKER.matcher(s).replaceAll(r ->
                    Matcher.quoteReplacement(markers.get(Integer.parseInt(r.group(1))).plain()));
        }
        return s.trim();
    }
}
