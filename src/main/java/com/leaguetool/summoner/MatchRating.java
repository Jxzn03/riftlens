package com.leaguetool.summoner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * RiftLens-Wertung eines einzelnen Matches (0 bis 10, 5 = für die Rolle üblich in diesem Spiel). Eigene Formel: Die
 * Verfahren von op.gg und DeepLoL sind nicht offengelegt, übernommen ist nur die Darstellung (Platz, MVP, ACE,
 * Verlauf). Regeln, Gewichte und die gemessenen Rollenwerte: {@code docs/summoner-wertung.md}.
 *
 * <p>Jede Kennzahl wird als Log-Verhältnis zur Erwartung der Rolle und zum Lane-Gegner gemessen und durch ihre typische
 * Streuung geteilt. So streuen alle Teilwerte gleich stark, und die Gewichte wirken so, wie sie dastehen.
 *
 * <p>Nur je Match (Riot verbietet Ersatz-Ratings für Spielstärke): kein Durchschnitt und keine Rangliste über Spiele.
 * Das Ergebnis des Spiels, Pings und Fähigkeitseinsätze zählen nicht.
 */
public final class MatchRating {

    /** Teilwerte in der Reihenfolge der Gewichte. */
    private static final List<String> PARTS = List.of("kda", "participation", "damage", "economy", "vision",
            "objectives", "frontline");

    /** Gewichte in Prozent je Rolle, Reihenfolge wie {@link #PARTS}. */
    private static final Map<String, int[]> WEIGHTS = Map.of(
            "TOP", new int[]{25, 10, 20, 20, 5, 10, 10},
            "JUNGLE", new int[]{25, 20, 15, 10, 10, 15, 5},
            "MIDDLE", new int[]{25, 15, 25, 20, 5, 5, 5},
            "BOTTOM", new int[]{25, 10, 30, 20, 5, 10, 0},
            "UTILITY", new int[]{25, 25, 5, 0, 20, 5, 20});
    /** Modi ohne Positionen (ARAM, URF). */
    private static final int[] NO_ROLE_WEIGHTS = {25, 20, 30, 10, 0, 5, 10};

    private static final List<String> ROLES = List.of("TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY");

    /**
     * Glättung als Anteil am Schnitt aller zehn: kommt auf Wert und Vergleichswert, damit kleine Zahlen (0 Türme, 0
     * Tode) das Log-Verhältnis nicht sprengen.
     */
    private static final double SMOOTHING = 0.25;
    /** So weit liegt ein Teilwert über 5, wenn der Spieler eine typische Streuung über der Erwartung liegt. */
    private static final double PART_SPREAD = 2;
    /** Typische Streuung der Wertung, in jeder Rolle gleich (damit Platz, MVP und ACE keine Rolle bevorzugen). */
    private static final double SCORE_SPREAD = 1.5;

    /**
     * Typische Streuung der gewichteten Summe vor dem Angleichen, Reihenfolge {@link #ROLES}. Gemessen 10.12.2026 (siehe
     * {@code docs/summoner-wertung.md}): Supports streuen weniger, weil ihre Teilwerte kaum zusammenhängen.
     */
    private static final double[] ROLE_SPREAD = {1.48, 1.36, 1.40, 1.60, 1.03};
    /** Wie {@link #ROLE_SPREAD} für Modi ohne Positionen (ohne Lane-Gegner streuen die Teilwerte weniger). */
    private static final double NO_ROLE_SPREAD = 0.77;

    /**
     * Tank/Heilung/CC: Die besten zwei von drei liegen bei einem typischen Spieler über der Erwartung (Auswahl nach dem
     * besseren Wert). Dieser gemessene Versatz in Streuungen wird abgezogen, Reihenfolge {@link #ROLES}, dann ohne
     * Positionen.
     */
    private static final double[] FRONTLINE_OFFSET = {0.34, 0.32, 0.40, 0.39, 0.57, 0.41};
    /** Typische Streuung des Mittels der besten zwei (in Streuungen der einzelnen Kennzahlen). */
    private static final double FRONTLINE_SPREAD = 0.62;

    /**
     * Kennzahlen. {@code lane}: auch gegen den Lane-Gegner verglichen (nicht bei Tank, Heilung und CC: Die hängen vor
     * allem vom Champion ab, ein Enchanter würde sonst am Tank-Support gemessen). {@code spread}: typische Streuung des
     * Log-Verhältnisses. {@code factor}: typisches Verhältnis der Rolle zum Schnitt aller zehn (geometrisches Mittel),
     * Reihenfolge {@link #ROLES}. Gemessen am 10.12.2026 an 1144 Spielen auf der Kluft, die erweiterten Werte
     * (Objectives, Türme, Tank, Heilung, CC) an 52, Beteiligungen der Timeline an 8.
     */
    private enum Metric {
        KDA(true, 0.79, 0.63, 0.94, 0.76, 0.80, 0.89),
        /** Weniger ist besser. */
        DEATHS(true, 0.54, 0.91, 0.82, 0.89, 0.95, 0.96),
        PARTICIPATION(true, 0.35, 0.74, 1.04, 0.89, 0.99, 1.12),
        DAMAGE(true, 0.38, 1.06, 0.89, 1.10, 1.11, 0.55),
        GOLD(true, 0.17, 0.99, 1.06, 1.00, 1.13, 0.76),
        CS(true, 0.19, 1.18, 1.14, 1.18, 1.24, 0.20),
        VISION(true, 0.29, 0.69, 0.82, 0.63, 0.56, 2.12),
        OBJECTIVE_DAMAGE(true, 0.80, 0.70, 1.68, 0.67, 0.79, 0.19),
        TURRETS(true, 1.21, 0.83, 0.42, 0.64, 0.81, 0.54),
        /** Erlittener plus verhinderter Schaden. */
        TANK(false, 0.24, 1.29, 1.18, 0.83, 0.68, 0.83),
        /** Heilung und Schilde auf Mitspieler. */
        HEAL(false, 0.70, 0.07, 0.04, 0.04, 0.02, 2.78),
        CONTROL(false, 0.47, 0.89, 0.95, 0.66, 0.41, 1.52),
        /** Nur im Verlauf: platzierte und zerstörte Wards statt Vision Score. */
        WARDS(true, 0.30, 0.69, 0.59, 0.71, 0.69, 2.14),
        /** Nur im Verlauf: erlittener Schaden statt {@link #TANK}. */
        TAKEN(false, 0.20, 1.18, 1.16, 0.90, 0.81, 0.83),
        /** Nur im Verlauf: Beteiligungen an Monstern und Gebäuden statt Objective-Schaden und Türmen (grob gemessen). */
        TAKEDOWNS(true, 1.11, 0.76, 0.84, 0.68, 0.46, 0.70);

        private final boolean lane;
        private final double spread;
        private final double[] factor;

        Metric(boolean lane, double spread, double... factor) {
            this.lane = lane;
            this.spread = spread;
            this.factor = factor;
        }
    }

    /** Ab dieser Spielzeit zählt im Verlauf die volle Abweichung von 5; davor wird sie gedämpft. */
    private static final int FULL_WEIGHT_SECONDS = 600;

    /**
     * @param score   0 bis 10, auf eine Nachkommastelle
     * @param rank    Platz unter allen Spielern des Matches, ab 1
     * @param badge   {@code MVP} (beste Wertung der Sieger), {@code ACE} (beste der Verlierer) oder {@code null}
     * @param parts   Teilwerte 0 bis 10
     * @param weights Gewicht je Teilwert in Prozent
     * @param scale   Faktor auf den Abstand der gewichteten Summe zur 5 (gleiche Streuung in jeder Rolle)
     */
    public record Rating(double score, int rank, String badge, Map<String, Double> parts, Map<String, Integer> weights,
                         double scale) {
    }

    /** Werte eines Spielers, aus dem Match-Ende oder einem Zeitpunkt der Timeline; was fehlt, steht nicht in values. */
    private record Line(int slot, int team, int role, int kills, int assists, Map<Metric, Double> values) {

        Double value(Metric metric) {
            return values.get(metric);
        }
    }

    private MatchRating() {
    }

    /**
     * Wertung je {@code slot}. Leer ohne erweiterte Werte, bei Remake, in der Arena oder wenn nicht zwei Teams zu fünft
     * gespielt haben.
     */
    public static Map<Integer, Rating> rate(boolean arena, boolean detailed, boolean remake,
                                            List<MatchParticipants.Team> teams) {
        if (!rateable(arena, detailed, remake, teams)) {
            return Map.of();
        }
        List<Line> lines = new ArrayList<>();
        Map<Integer, Boolean> won = new LinkedHashMap<>();
        for (int team = 0; team < teams.size(); team++) {
            for (MatchParticipants.Player p : teams.get(team).players()) {
                MatchParticipants.Advanced a = p.adv();
                Map<Metric, Double> values = new EnumMap<>(Metric.class);
                put(values, Metric.DAMAGE, p.damage());
                put(values, Metric.GOLD, p.gold());
                put(values, Metric.CS, p.cs());
                put(values, Metric.VISION, p.vision());
                put(values, Metric.OBJECTIVE_DAMAGE, a.damageObjectives());
                put(values, Metric.TURRETS, a.turretTakedowns());
                put(values, Metric.TANK, p.taken() + zero(a.mitigated()));
                if (a.healTeam() != null || a.shieldTeam() != null) {
                    put(values, Metric.HEAL, zero(a.healTeam()) + zero(a.shieldTeam()));
                }
                put(values, Metric.CONTROL, a.ccTime());
                lines.add(line(p.slot(), team, p.position(), p.kills(), p.deaths(), p.assists(), values));
                won.put(p.slot(), teams.get(team).win());
            }
        }
        addParticipation(lines);
        Map<Integer, Map<String, Double>> parts = parts(lines);
        Map<Integer, Double> scores = new LinkedHashMap<>();
        lines.forEach(line -> scores.put(line.slot(), score(parts.get(line.slot()), lines, line)));
        List<Integer> order = new ArrayList<>(scores.keySet());
        order.sort(Comparator.comparingDouble((Integer slot) -> -scores.get(slot)).thenComparingInt(slot -> slot));

        Map<Integer, Rating> out = new LinkedHashMap<>();
        boolean mvp = false;
        boolean ace = false;
        for (int rank = 0; rank < order.size(); rank++) {
            int slot = order.get(rank);
            String badge = null;
            if (won.get(slot) && !mvp) {
                badge = "MVP";
                mvp = true;
            } else if (!won.get(slot) && !ace) {
                badge = "ACE";
                ace = true;
            }
            Line line = lines.stream().filter(l -> l.slot() == slot).findFirst().orElseThrow();
            int[] weight = weights(lines, line);
            Map<String, Integer> named = new LinkedHashMap<>();
            Map<String, Double> rounded = new LinkedHashMap<>();
            for (int i = 0; i < PARTS.size(); i++) {
                named.put(PARTS.get(i), weight[i]);
                rounded.put(PARTS.get(i), round(parts.get(slot).get(PARTS.get(i))));
            }
            double scale = Math.round(SCORE_SPREAD / spread(lines, line) * 100) / 100.0;
            out.put(slot, new Rating(round(scores.get(slot)), rank + 1, badge, rounded, named, scale));
        }
        return out;
    }

    /**
     * Wertung je Spieler und Messpunkt der Timeline. Dort fehlen Vision Score, Objective-Schaden, Heilung und CC:
     * Stattdessen zählen Wards, Beteiligungen an Monstern und Gebäuden und erlittener Schaden. Die ersten Minuten sind
     * zur 5 hin gedämpft. Der Abstand zur Match-Wertung wird mit der Spielzeit wachsend eingerechnet, sodass die Kurve
     * ohne Sprung bei der Match-Wertung endet.
     */
    public static Map<Integer, List<Double>> curve(MatchParticipants.View match, MatchTimeline.View timeline) {
        Map<Integer, Rating> ratings = match.ratings();
        List<Integer> times = timeline.times();
        if (ratings.isEmpty() || times.isEmpty()) {
            return Map.of();
        }
        Map<Integer, MatchTimeline.Player> series = new LinkedHashMap<>();
        timeline.players().forEach(p -> series.put(p.slot(), p));
        if (!series.keySet().containsAll(ratings.keySet())) {
            return Map.of();
        }
        Map<Integer, double[]> raw = new LinkedHashMap<>();
        ratings.keySet().forEach(slot -> raw.put(slot, new double[times.size()]));
        for (int frame = 0; frame < times.size(); frame++) {
            List<Line> lines = new ArrayList<>();
            for (int team = 0; team < match.teams().size(); team++) {
                for (MatchParticipants.Player p : match.teams().get(team).players()) {
                    MatchTimeline.Player s = series.get(p.slot());
                    Map<Metric, Double> values = new EnumMap<>(Metric.class);
                    put(values, Metric.DAMAGE, s.damage().get(frame));
                    put(values, Metric.GOLD, s.gold().get(frame));
                    put(values, Metric.CS, s.cs().get(frame));
                    put(values, Metric.WARDS, s.wards().get(frame));
                    put(values, Metric.TAKEDOWNS, s.objectives().get(frame));
                    put(values, Metric.TAKEN, s.taken().get(frame));
                    lines.add(line(p.slot(), team, p.position(), s.kills().get(frame), s.deaths().get(frame),
                            s.assists().get(frame), values));
                }
            }
            addParticipation(lines);
            Map<Integer, Map<String, Double>> parts = parts(lines);
            double ramp = Math.min(1, times.get(frame) / (double) FULL_WEIGHT_SECONDS);
            for (Line line : lines) {
                raw.get(line.slot())[frame] = 5 + (score(parts.get(line.slot()), lines, line) - 5) * ramp;
            }
        }
        int last = times.size() - 1;
        double end = Math.max(1, times.get(last));
        Map<Integer, List<Double>> out = new LinkedHashMap<>();
        raw.forEach((slot, values) -> {
            double gap = ratings.get(slot).score() - values[last];
            List<Double> points = new ArrayList<>();
            for (int frame = 0; frame < last; frame++) {
                points.add(round(clamp(values[frame] + gap * times.get(frame) / end)));
            }
            points.add(ratings.get(slot).score());
            out.put(slot, points);
        });
        return out;
    }

    private static boolean rateable(boolean arena, boolean detailed, boolean remake, List<MatchParticipants.Team> teams) {
        return !arena && detailed && !remake && teams.size() == 2
                && teams.stream().allMatch(t -> t.players().size() == 5 && t.players().stream().allMatch(p -> p.adv() != null));
    }

    private static Line line(int slot, int team, String position, int kills, int deaths, int assists,
                             Map<Metric, Double> values) {
        values.put(Metric.KDA, (kills + assists) / (double) (deaths + 1));
        values.put(Metric.DEATHS, (double) deaths);
        return new Line(slot, team, ROLES.indexOf(position), kills, assists, values);
    }

    /** Beteiligung = (Kills + Assists) / Kills des Teams, höchstens 1; ohne Team-Kills fehlt sie. */
    private static void addParticipation(List<Line> lines) {
        int[] teamKills = new int[2];
        lines.forEach(l -> teamKills[l.team()] += l.kills());
        for (Line l : lines) {
            if (teamKills[l.team()] > 0) {
                l.values().put(Metric.PARTICIPATION, Math.min(1, (l.kills() + l.assists()) / (double) teamKills[l.team()]));
            }
        }
    }

    /** Rollen gelten nur, wenn jeder Spieler eine hat. */
    private static boolean hasRoles(List<Line> lines) {
        return lines.stream().allMatch(l -> l.role() >= 0);
    }

    private static int[] weights(List<Line> lines, Line line) {
        return hasRoles(lines) ? WEIGHTS.get(ROLES.get(line.role())) : NO_ROLE_WEIGHTS;
    }

    private static double spread(List<Line> lines, Line line) {
        return hasRoles(lines) ? ROLE_SPREAD[line.role()] : NO_ROLE_SPREAD;
    }

    /** Gewichtete Summe der Teilwerte, ihr Abstand zur 5 auf die gleiche Streuung in jeder Rolle gebracht. */
    private static double score(Map<String, Double> parts, List<Line> lines, Line line) {
        int[] weights = weights(lines, line);
        double sum = 0;
        for (int i = 0; i < PARTS.size(); i++) {
            sum += parts.get(PARTS.get(i)) * weights[i];
        }
        return clamp(5 + (sum / 100 - 5) * SCORE_SPREAD / spread(lines, line));
    }

    private static Map<Integer, Map<String, Double>> parts(List<Line> lines) {
        boolean roles = hasRoles(lines);
        Map<Integer, Map<String, Double>> out = new LinkedHashMap<>();
        for (Line line : lines) {
            Line opponent = roles ? lines.stream()
                    .filter(o -> o.team() != line.team() && o.role() == line.role()).findFirst().orElse(null) : null;
            Function<Metric, Double> z = metric -> deviation(lines, line, opponent, metric, roles);

            Map<String, Double> parts = new LinkedHashMap<>();
            parts.put("kda", part(mean(z.apply(Metric.KDA), z.apply(Metric.DEATHS))));
            parts.put("participation", part(z.apply(Metric.PARTICIPATION)));
            parts.put("damage", part(z.apply(Metric.DAMAGE)));
            parts.put("economy", part(mean(z.apply(Metric.GOLD), z.apply(Metric.CS))));
            parts.put("vision", part(mean(z.apply(Metric.VISION), z.apply(Metric.WARDS))));
            parts.put("objectives", part(mean(z.apply(Metric.OBJECTIVE_DAMAGE), z.apply(Metric.TURRETS),
                    z.apply(Metric.TAKEDOWNS))));
            parts.put("frontline", part(frontline(z, roles ? line.role() : FRONTLINE_OFFSET.length - 1)));
            out.put(line.slot(), parts);
        }
        return out;
    }

    /**
     * Tanken, Heilen und Kontrolle sind verschiedene Aufgaben: Die schwächste der drei zählt nicht, der Versatz dieser
     * Auswahl wird abgezogen. Im Verlauf gibt es nur den erlittenen Schaden.
     */
    private static Double frontline(Function<Metric, Double> z, int offset) {
        List<Double> values = Stream.of(Metric.TANK, Metric.HEAL, Metric.CONTROL).map(z).filter(Objects::nonNull)
                .sorted(Comparator.reverseOrder()).toList();
        if (values.size() == 3) {
            return ((values.get(0) + values.get(1)) / 2 - FRONTLINE_OFFSET[offset]) / FRONTLINE_SPREAD;
        }
        return values.isEmpty() ? z.apply(Metric.TAKEN) : mean(values.toArray(Double[]::new));
    }

    /**
     * Abstand zur Erwartung in typischen Streuungen: Log-Verhältnis zur Hälfte gegen den Rollen-Erwartungswert (Schnitt
     * aller zehn × Rollenfaktor), zur Hälfte gegen den Lane-Gegner. Ohne Gegner oder Lane-Vergleich nur der erste;
     * {@code null}, wenn der Wert fehlt.
     */
    private static Double deviation(List<Line> lines, Line line, Line opponent, Metric metric, boolean roles) {
        Double own = line.value(metric);
        if (own == null) {
            return null;
        }
        double average = lines.stream().map(l -> l.value(metric)).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).average().orElse(0);
        if (average <= 0) {
            return 0.0;
        }
        double smoothing = SMOOTHING * average;
        double factor = roles ? metric.factor[line.role()] : 1;
        double log = Math.log((own + smoothing) / (factor * average + smoothing));
        Double other = opponent == null || !metric.lane ? null : opponent.value(metric);
        if (other != null) {
            log = (log + Math.log((own + smoothing) / (other + smoothing))) / 2;
        }
        return (metric == Metric.DEATHS ? -log : log) / metric.spread;
    }

    /** Teilwert aus dem Abstand in Streuungen: 0 = 5, eine Streuung = 5 ± {@link #PART_SPREAD}; ohne Wert 5. */
    private static double part(Double deviation) {
        return deviation == null ? 5 : clamp(5 + PART_SPREAD * deviation);
    }

    /** Mittel der vorhandenen Werte, {@code null}, wenn keiner da ist. */
    private static Double mean(Double... values) {
        double sum = 0;
        int count = 0;
        for (Double value : values) {
            if (value != null) {
                sum += value;
                count++;
            }
        }
        return count == 0 ? null : sum / count;
    }

    private static void put(Map<Metric, Double> values, Metric metric, Integer value) {
        if (value != null) {
            values.put(metric, value.doubleValue());
        }
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(10, value));
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private static int zero(Integer value) {
        return value == null ? 0 : value;
    }
}
