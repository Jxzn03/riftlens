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
 * <p>Jede Kennzahl wird als Log-Verhältnis zur Erwartung der Rolle gemessen und durch ihre typische Streuung geteilt. So
 * streuen alle Teilwerte ähnlich stark. Einen Vergleich mit dem Gegner auf derselben Rolle gibt es bewusst nicht: Er
 * machte die Wertung zum Spiegelbild des Gegners.
 *
 * <p>Gilt je Match. Über Spiele gibt es nur das Mittel der angezeigten Auswahl (Kachel „Ø Wertung“), keine Rangliste und
 * keine Einstufung der Spielstärke: Riot verbietet Alternativen zu den offiziellen Rängen.
 * Das Ergebnis des Spiels, Pings und Fähigkeitseinsätze zählen nicht.
 */
public final class MatchRating {

    /** Teilwerte in der Reihenfolge der Gewichte. */
    private static final List<String> PARTS = List.of("kda", "participation", "damage", "economy", "vision",
            "objectives", "frontline");

    private static final List<String> ROLES = List.of("TOP", "JUNGLE", "MIDDLE", "BOTTOM", "UTILITY");
    /** Platz in den Tabellen unten für Modi ohne Positionen (ARAM, URF); davor stehen die fünf {@link #ROLES}. */
    private static final int NO_ROLE = ROLES.size();

    /**
     * Gewichte in Prozent je Rolle, zuletzt ohne Positionen; Spalten wie {@link #PARTS}. Die KDA trennt gute und schwache
     * Leistungen in jeder Rolle am besten (Herleitung: {@code docs/summoner-wertung.md}).
     */
    private static final int[][] WEIGHTS = {
            {40, 10, 20, 15, 5, 5, 5},
            {40, 20, 10, 10, 5, 10, 5},
            {40, 15, 20, 15, 5, 5, 0},
            {45, 15, 15, 15, 5, 5, 0},
            {40, 20, 5, 10, 10, 5, 10},
            {25, 20, 30, 10, 0, 5, 10}};

    /**
     * Anteil von Kills + Assists im Teilwert „kda“ neben KDA und Toden (je 1). Nicht nur Assists: Sonst bekäme ein Carry
     * mit 18/2/2 einen Abzug, weil er selbst tötet, statt vorzubereiten.
     */
    private static final double KILLS_ASSISTS_SHARE = 0.5;
    /**
     * Ab so vielen Streuungen mehr Toden als üblich zählt überdurchschnittlich viel erlittener Schaden weniger, eine
     * Streuung weiter gar nicht mehr: Er kommt dann vom Sterben, nicht vom Tanken.
     */
    private static final double MANY_DEATHS = 0.5;
    /** Anteil der Assists in „participation“ beim Support, neben der Beteiligung. */
    private static final double ASSISTS_SHARE = 0.5;
    private static final int SUPPORT = ROLES.indexOf("UTILITY");

    /**
     * Glättung als Anteil am Schnitt aller zehn: kommt auf Wert und Erwartung, damit kleine Zahlen (0 Türme, 0 Tode) das
     * Log-Verhältnis nicht sprengen.
     */
    private static final double SMOOTHING = 0.25;
    /** So weit liegt ein Teilwert über 5, wenn der Spieler eine typische Streuung über der Erwartung liegt. */
    private static final double PART_SPREAD = 2;
    /** Typische Streuung der Wertung unter 5, in jeder Rolle gleich (damit Platz, MVP und ACE keine Rolle bevorzugen). */
    private static final double SCORE_SPREAD = 1.7;
    /** Wie {@link #SCORE_SPREAD} über 5: etwas mehr, damit sehr gute Leistungen nicht gestaucht werden. */
    private static final double SCORE_SPREAD_UP = 2.0;

    /**
     * Typische Streuung der gewichteten Summe vor dem Angleichen, je Rolle und zuletzt ohne Positionen (ARAM). Gemessen
     * 14.12.2026 (siehe {@code docs/summoner-wertung.md}): Supports streuen weniger, weil ihre Teilwerte kaum
     * zusammenhängen.
     */
    private static final double[] ROLE_SPREAD = {1.49, 1.40, 1.48, 1.52, 1.17, 0.90};
    /** URF streut viel stärker als ARAM. */
    private static final double URF_SPREAD = 1.37;

    /**
     * Tank/Heilung/CC: Die besten zwei von drei liegen bei einem typischen Spieler über der Erwartung (Auswahl nach dem
     * besseren Wert). Dieser gemessene Versatz in Streuungen wird abgezogen, je Rolle und zuletzt ohne Positionen.
     */
    private static final double[] FRONTLINE_OFFSET = {0.32, 0.29, 0.37, 0.33, 0.51, 0.57};
    /** Typische Streuung des Mittels der besten zwei (in Streuungen der einzelnen Kennzahlen). */
    private static final double FRONTLINE_SPREAD = 0.60;

    /**
     * Was für eine Rolle üblich ist, hängt von der Spieldauer ab: In langen Spielen sammeln etwa Toplaner viel mehr
     * Assists als in kurzen. Verschiebung der gewichteten Summe je 10 Minuten Abstand zu {@link #TYPICAL_MINUTES}, je Rolle
     * und zuletzt ohne Positionen. Gilt nicht in Swiftplay, dort ist kein solcher Zusammenhang messbar.
     */
    private static final double[] LENGTH_DRIFT = {0.12, 0.08, 0.20, 0.19, -0.08, 0};
    private static final double TYPICAL_MINUTES = 29;
    private static final double MIN_MINUTES = 15;
    private static final double MAX_MINUTES = 45;

    /** Goldfaktoren in Swiftplay: Dort verdient der Support fast so viel wie die anderen. */
    private static final double[] SWIFTPLAY_GOLD = {1.02, 0.97, 1.01, 1.03, 0.94};

    /**
     * Kennzahlen. {@code spread}: typische Streuung des Log-Verhältnisses. {@code factor}: typisches Verhältnis zum
     * Schnitt aller zehn (geometrisches Mittel), je Rolle und zuletzt ohne Positionen (ARAM). Gemessen am 14.12.2026 an
     * 1674 Spielen auf der Kluft, die erweiterten Werte (Objectives, Türme, Tank, Heilung, CC) an 766, Beteiligungen der
     * Timeline an 7, ARAM an 131. Jeder Spieler zählt dabei gleich viel, damit die eigenen Konten die Norm nicht
     * verschieben. CS fehlt, weil es im Gold schon steckt.
     */
    private enum Metric {
        KDA(0.57, 0.61, 0.89, 0.75, 0.78, 0.90, 0.95),
        /** Weniger ist besser. */
        DEATHS(0.42, 0.91, 0.86, 0.91, 0.96, 0.95, 0.96),
        ASSISTS(0.45, 0.51, 0.84, 0.66, 0.76, 1.58, 0.96),
        KILLS_ASSISTS(0.37, 0.69, 0.97, 0.86, 0.94, 1.08, 0.98),
        PARTICIPATION(0.27, 0.72, 1.03, 0.90, 0.98, 1.14, 1.00),
        DAMAGE(0.29, 1.07, 0.89, 1.11, 1.12, 0.53, 0.95),
        GOLD(0.13, 1.00, 1.06, 1.01, 1.12, 0.74, 1.00),
        VISION(0.25, 0.65, 0.79, 0.61, 0.57, 2.18, 1.00),
        OBJECTIVE_DAMAGE(0.58, 0.71, 1.74, 0.51, 0.79, 0.20, 0.66),
        TURRETS(0.87, 0.90, 0.37, 0.62, 0.80, 0.54, 0.68),
        /** Erlittener plus verhinderter Schaden. */
        TANK(0.24, 1.26, 1.26, 0.81, 0.69, 0.73, 0.89),
        /** Heilung und Schilde auf Mitspieler. */
        HEAL(0.77, 0.05, 0.06, 0.07, 0.02, 2.47, 0.25),
        CONTROL(0.50, 0.86, 0.86, 0.73, 0.43, 1.38, 0.76),
        /** Nur im Verlauf: platzierte und zerstörte Wards statt Vision Score. */
        WARDS(0.25, 0.67, 0.56, 0.69, 0.70, 2.19, 1.00),
        /** Nur im Verlauf: erlittener Schaden statt {@link #TANK}. */
        TAKEN(0.20, 1.17, 1.19, 0.90, 0.81, 0.80, 0.93),
        /** Nur im Verlauf: Beteiligungen an Monstern und Gebäuden statt Objective-Schaden und Türmen (grob gemessen). */
        TAKEDOWNS(0.77, 0.69, 0.90, 0.62, 0.64, 0.46, 1.00);

        private final double spread;
        private final double[] factor;

        Metric(double spread, double... factor) {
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
     * @param typical für die Rolle bei dieser Spieldauer übliche gewichtete Summe (um 5), ergibt die Wertung 5
     * @param scale   Faktor auf den Abstand der gewichteten Summe dazu (gleiche Streuung in jeder Rolle, darüber mehr)
     */
    public record Rating(double score, int rank, String badge, Map<String, Double> parts, Map<String, Integer> weights,
                         double typical, double scale) {
    }

    /**
     * Werte eines Spielers, aus dem Match-Ende oder einem Zeitpunkt der Timeline; was fehlt, steht nicht in values.
     *
     * @param role Platz in {@link #ROLES} oder {@link #NO_ROLE}
     */
    private record Line(int slot, int team, int role, int kills, int assists, Map<Metric, Double> values) {

        Double value(Metric metric) {
            return values.get(metric);
        }
    }

    /** Alle zehn Spieler, der Spielmodus ({@code gameMode} von Riot) und die Spielzeit. */
    private record Game(List<Line> lines, String mode, long seconds) {

        private boolean swiftplay() {
            return "SWIFTPLAY".equals(mode);
        }

        double factor(Line line, Metric metric) {
            return metric == Metric.GOLD && line.role() != NO_ROLE && swiftplay()
                    ? SWIFTPLAY_GOLD[line.role()] : metric.factor[line.role()];
        }

        /** Für die Rolle bei dieser Spielzeit übliche gewichtete Summe. */
        double typical(Line line) {
            double minutes = Math.max(MIN_MINUTES, Math.min(MAX_MINUTES, seconds / 60.0));
            return swiftplay() ? 5 : 5 + LENGTH_DRIFT[line.role()] * (minutes - TYPICAL_MINUTES) / 10;
        }

        /** Faktor auf den Abstand der gewichteten Summe zu {@link #typical}. */
        double scale(Line line, boolean above) {
            double spread = line.role() == NO_ROLE && mode.contains("URF") ? URF_SPREAD : ROLE_SPREAD[line.role()];
            return (above ? SCORE_SPREAD_UP : SCORE_SPREAD) / spread;
        }
    }

    private MatchRating() {
    }

    /**
     * Wertung je {@code slot}. Leer ohne erweiterte Werte, bei Remake, in der Arena oder wenn nicht zwei Teams zu fünft
     * gespielt haben.
     *
     * @param mode    {@code gameMode} von Riot
     * @param seconds Spieldauer
     */
    public static Map<Integer, Rating> rate(boolean arena, boolean detailed, boolean remake, String mode, long seconds,
                                            List<MatchParticipants.Team> teams) {
        if (!rateable(arena, detailed, remake, teams)) {
            return Map.of();
        }
        Map<Integer, Integer> roles = roles(teams);
        Map<Integer, Line> lines = new LinkedHashMap<>();
        Map<Integer, Boolean> won = new LinkedHashMap<>();
        for (int team = 0; team < teams.size(); team++) {
            for (MatchParticipants.Player p : teams.get(team).players()) {
                MatchParticipants.Advanced a = p.adv();
                Map<Metric, Double> values = new EnumMap<>(Metric.class);
                put(values, Metric.DAMAGE, p.damage());
                put(values, Metric.GOLD, p.gold());
                put(values, Metric.VISION, p.vision());
                put(values, Metric.OBJECTIVE_DAMAGE, a.damageObjectives());
                put(values, Metric.TURRETS, a.turretTakedowns());
                put(values, Metric.TANK, p.taken() + zero(a.mitigated()));
                if (a.healTeam() != null || a.shieldTeam() != null) {
                    put(values, Metric.HEAL, zero(a.healTeam()) + zero(a.shieldTeam()));
                }
                put(values, Metric.CONTROL, a.ccTime());
                lines.put(p.slot(), line(p.slot(), team, roles.get(p.slot()), p.kills(), p.deaths(), p.assists(), values));
                won.put(p.slot(), teams.get(team).win());
            }
        }
        Game game = new Game(List.copyOf(lines.values()), mode, seconds);
        addParticipation(game.lines());
        Map<Integer, Map<String, Double>> parts = parts(game);
        // Ungekappt sortieren: Sonst entschiede bei mehreren Nullen oder Zehnen der Platz in der Liste.
        Map<Integer, Double> scores = new LinkedHashMap<>();
        lines.forEach((slot, line) -> scores.put(slot, score(parts.get(slot), game, line)));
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
            Line line = lines.get(slot);
            Map<String, Integer> named = new LinkedHashMap<>();
            Map<String, Double> rounded = new LinkedHashMap<>();
            for (int i = 0; i < PARTS.size(); i++) {
                named.put(PARTS.get(i), WEIGHTS[line.role()][i]);
                rounded.put(PARTS.get(i), round(parts.get(slot).get(PARTS.get(i))));
            }
            double score = scores.get(slot);
            double typical = Math.round(game.typical(line) * 100) / 100.0;
            double scale = Math.round(game.scale(line, score > 5) * 100) / 100.0;
            out.put(slot, new Rating(round(clamp(score)), rank + 1, badge, rounded, named, typical, scale));
        }
        return out;
    }

    /**
     * Wertung je Spieler und Messpunkt der Timeline. Dort fehlen Vision Score, Objective-Schaden, Heilung und CC:
     * Stattdessen zählen Wards, Beteiligungen an Monstern und Gebäuden und erlittener Schaden. Die ersten Minuten sind
     * zur 5 hin gedämpft. Der Abstand zur Match-Wertung wird mit der Spielzeit wachsend eingerechnet, sodass die Kurve
     * ohne Sprung bei der Match-Wertung endet.
     *
     * @param mode {@code gameMode} von Riot
     */
    public static Map<Integer, List<Double>> curve(MatchParticipants.View match, String mode, MatchTimeline.View timeline) {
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
        Map<Integer, Integer> roles = roles(match.teams());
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
                    put(values, Metric.WARDS, s.wards().get(frame));
                    put(values, Metric.TAKEDOWNS, s.objectives().get(frame));
                    put(values, Metric.TAKEN, s.taken().get(frame));
                    lines.add(line(p.slot(), team, roles.get(p.slot()), s.kills().get(frame), s.deaths().get(frame),
                            s.assists().get(frame), values));
                }
            }
            addParticipation(lines);
            Game game = new Game(lines, mode, times.get(frame));
            Map<Integer, Map<String, Double>> parts = parts(game);
            double ramp = Math.min(1, times.get(frame) / (double) FULL_WEIGHT_SECONDS);
            for (Line line : lines) {
                raw.get(line.slot())[frame] = 5 + (clamp(score(parts.get(line.slot()), game, line)) - 5) * ramp;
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

    /**
     * Rolle je {@code slot}. Riot lässt selten genau eine Position im Team offen; die fehlende Rolle ist dann eindeutig.
     * Fehlt mehr (ARAM, URF), gilt für alle zehn {@link #NO_ROLE}.
     */
    private static Map<Integer, Integer> roles(List<MatchParticipants.Team> teams) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        for (MatchParticipants.Team team : teams) {
            List<Integer> open = new ArrayList<>(List.of(0, 1, 2, 3, 4));
            List<Integer> unknown = new ArrayList<>();
            for (MatchParticipants.Player p : team.players()) {
                int role = ROLES.indexOf(p.position());
                open.remove(Integer.valueOf(role));
                out.put(p.slot(), role);
                if (role < 0) {
                    unknown.add(p.slot());
                }
            }
            if (unknown.size() == 1 && open.size() == 1) {
                out.put(unknown.get(0), open.get(0));
            }
        }
        if (out.containsValue(-1)) {
            out.replaceAll((slot, role) -> NO_ROLE);
        }
        return out;
    }

    private static Line line(int slot, int team, int role, int kills, int deaths, int assists,
                             Map<Metric, Double> values) {
        values.put(Metric.KDA, (kills + assists) / (double) (deaths + 1));
        values.put(Metric.DEATHS, (double) deaths);
        values.put(Metric.ASSISTS, (double) assists);
        values.put(Metric.KILLS_ASSISTS, (double) (kills + assists));
        return new Line(slot, team, role, kills, assists, values);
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

    /**
     * Gewichtete Summe der Teilwerte, ihr Abstand zum Üblichen auf die gleiche Streuung in jeder Rolle gebracht
     * (ungekappt).
     */
    private static double score(Map<String, Double> parts, Game game, Line line) {
        double sum = 0;
        for (int i = 0; i < PARTS.size(); i++) {
            sum += parts.get(PARTS.get(i)) * WEIGHTS[line.role()][i];
        }
        double gap = sum / 100 - game.typical(line);
        return 5 + gap * game.scale(line, gap > 0);
    }

    private static Map<Integer, Map<String, Double>> parts(Game game) {
        Map<Integer, Map<String, Double>> out = new LinkedHashMap<>();
        for (Line line : game.lines()) {
            Function<Metric, Double> z = metric -> deviation(game, line, metric);

            Map<String, Double> parts = new LinkedHashMap<>();
            parts.put("kda", part((z.apply(Metric.KDA) + z.apply(Metric.DEATHS)
                    + KILLS_ASSISTS_SHARE * z.apply(Metric.KILLS_ASSISTS)) / (2 + KILLS_ASSISTS_SHARE)));
            Double participation = z.apply(Metric.PARTICIPATION);
            if (participation != null && line.role() == SUPPORT) {
                participation = (participation + ASSISTS_SHARE * z.apply(Metric.ASSISTS)) / (1 + ASSISTS_SHARE);
            }
            parts.put("participation", part(participation));
            parts.put("damage", part(z.apply(Metric.DAMAGE)));
            parts.put("economy", part(z.apply(Metric.GOLD)));
            parts.put("vision", part(mean(z.apply(Metric.VISION), z.apply(Metric.WARDS))));
            parts.put("objectives", part(mean(z.apply(Metric.OBJECTIVE_DAMAGE), z.apply(Metric.TURRETS),
                    z.apply(Metric.TAKEDOWNS))));
            parts.put("frontline", part(frontline(z, line.role())));
            out.put(line.slot(), parts);
        }
        return out;
    }

    /**
     * Tanken, Heilen und Kontrolle sind verschiedene Aufgaben: Die schwächste der drei zählt nicht, der Versatz dieser
     * Auswahl wird abgezogen. Im Verlauf gibt es nur den erlittenen Schaden.
     */
    private static Double frontline(Function<Metric, Double> z, int role) {
        Double deaths = z.apply(Metric.DEATHS);
        List<Double> values = Stream.of(survived(z.apply(Metric.TANK), deaths), z.apply(Metric.HEAL),
                        z.apply(Metric.CONTROL)).filter(Objects::nonNull)
                .sorted(Comparator.reverseOrder()).toList();
        if (values.size() == 3) {
            return ((values.get(0) + values.get(1)) / 2 - FRONTLINE_OFFSET[role]) / FRONTLINE_SPREAD;
        }
        return values.isEmpty() ? survived(z.apply(Metric.TAKEN), deaths) : mean(values.toArray(Double[]::new));
    }

    /**
     * Abstand zur Erwartung in typischen Streuungen: geglättetes Log-Verhältnis zum Rollen-Erwartungswert (Schnitt aller
     * zehn × Faktor); {@code null}, wenn der Wert fehlt.
     */
    private static Double deviation(Game game, Line line, Metric metric) {
        Double own = line.value(metric);
        if (own == null) {
            return null;
        }
        double average = game.lines().stream().map(l -> l.value(metric)).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).average().orElse(0);
        if (average <= 0) {
            return 0.0;
        }
        double smoothing = SMOOTHING * average;
        double log = Math.log((own + smoothing) / (game.factor(line, metric) * average + smoothing));
        return (metric == Metric.DEATHS ? -log : log) / metric.spread;
    }

    /** Teilwert aus dem Abstand in Streuungen: 0 = 5, eine Streuung = 5 ± {@link #PART_SPREAD}; ohne Wert 5. */
    private static double part(Double deviation) {
        return deviation == null ? 5 : clamp(5 + PART_SPREAD * deviation);
    }

    /** Erlittener Schaden über der Erwartung, gekürzt bei vielen Toden ({@link #MANY_DEATHS}). */
    private static Double survived(Double tank, double deaths) {
        // Kein Bedingungsausdruck: Er würde null in double auspacken.
        if (tank == null || tank <= 0) {
            return tank;
        }
        return tank * Math.max(0, 1 - Math.max(0, -deaths - MANY_DEATHS));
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
