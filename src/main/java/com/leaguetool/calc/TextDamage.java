package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiExpr;
import com.leaguetool.data.wiki.WikiLeveling;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Schaden, der nicht als Zahl je Rang im Wiki steht: Prozente des Angriffsschadens („40 % AD“, Darius W) und
 * Grundwerte nach Champion-Level („0 – 63 (based on level) (+ 80 – 220)“, Mordekaiser Q).
 */
public final class TextDamage {

    /**
     * @param flat  fester Anteil je Rang, wie ihn die Wertespalte zeigt
     * @param total Schaden je Rang mit Build, vor Resistenzen
     * @param ratios Skalierungen als Wiki-Text
     */
    public record Result(List<Double> flat, List<Double> total, String ratios) {
    }

    private static final Pattern OF_AD = Pattern.compile("^[^()]*%\\s*(bonus )?AD\\b");
    /** „(+ 80 – 220)“, „(+ 65% AP)“, „(+ 35 – 65% AP)“. */
    private static final Pattern GROUP = Pattern.compile(
            "\\(\\+\\s*(\\d+(?:\\.\\d+)?)(?:\\s*–\\s*(\\d+(?:\\.\\d+)?))?\\s*(%\\s*(bonus AD|AD|AP))?\\s*\\)");

    private TextDamage() {
    }

    /** „% AD“-Zeile: Prozente werden zu Schaden, weitere Skalierungen (z. B. AP) bleiben erhalten. */
    public static Optional<List<Double>> ofAttackDamage(WikiLeveling l, List<Double> previews, FinalStats stats) {
        String label = l.label().toLowerCase(java.util.Locale.ROOT);
        Matcher m = OF_AD.matcher(l.text());
        if (!label.contains("damage") || label.contains("attack damage") || !m.find()) {
            return Optional.empty();
        }
        double ad = m.group(1) == null ? stats.totalAd() : stats.bonusAd();
        List<Double> result = new ArrayList<>();
        for (int rank = 0; rank < l.valuesPerRank().size(); rank++) {
            double percent = l.valuesPerRank().get(rank);
            double other = rank < previews.size() ? previews.get(rank) - percent : 0;
            result.add(percent / 100 * ad + other);
        }
        return result.isEmpty() ? Optional.empty() : Optional.of(result);
    }

    /**
     * Grundwert nach Level plus Rang-Anteile. Leer, sobald ein Teil nicht gelesen werden kann.
     *
     * @param baseByLevel Grundwert je Level aus dem Wiki (18 Werte) oder leer
     */
    public static Optional<Result> byLevel(String text, List<Double> baseByLevel, int ranks, int level,
                                           FinalStats stats) {
        int first = text.indexOf("(+");
        if (first < 0 || ranks < 1) {
            return Optional.empty();
        }
        String head = text.substring(0, first).replace("(based on level)", "").strip();
        double base;
        if (!baseByLevel.isEmpty() && text.substring(0, first).contains("based on level")) {
            base = baseByLevel.get(Math.max(1, Math.min(baseByLevel.size(), level)) - 1);
        } else {
            // Grundwert als Formel mit x = Level (Malzahar W).
            base = head.contains("x") ? WikiExpr.tryEval(head, level).orElse(Double.NaN) : Double.NaN;
        }
        if (!Double.isFinite(base)) {
            return Optional.empty();
        }
        double[] flat = new double[ranks];
        double[] scaled = new double[ranks];
        java.util.Arrays.fill(flat, base);
        StringBuilder ratios = new StringBuilder();
        Matcher m = GROUP.matcher(text);
        int end = first;
        while (m.find()) {
            if (!text.substring(end, m.start()).isBlank()) {
                return Optional.empty();
            }
            end = m.end();
            double from = Double.parseDouble(m.group(1));
            double to = m.group(2) == null ? from : Double.parseDouble(m.group(2));
            for (int rank = 0; rank < ranks; rank++) {
                double value = from + (to - from) * rank / Math.max(1, ranks - 1);
                if (m.group(4) == null) {
                    flat[rank] += value;
                } else {
                    double stat = switch (m.group(4)) {
                        case "AP" -> stats.abilityPower();
                        case "AD" -> stats.totalAd();
                        default -> stats.bonusAd();
                    };
                    scaled[rank] += value / 100 * stat;
                }
            }
            if (m.group(4) != null) {
                ratios.append(ratios.isEmpty() ? "" : " ").append(m.group());
            }
        }
        if (!text.substring(end).isBlank()) {
            return Optional.empty();
        }
        List<Double> flats = new ArrayList<>();
        List<Double> totals = new ArrayList<>();
        for (int rank = 0; rank < ranks; rank++) {
            flats.add(flat[rank]);
            totals.add(flat[rank] + scaled[rank]);
        }
        return Optional.of(new Result(flats, totals, ratios.toString()));
    }
}
