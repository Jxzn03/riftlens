package com.leaguetool.summoner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * RiftLens-Wertung eines einzelnen Matches (0 bis 10). Für die Rolle üblich ist 5 plus ihr Rollenausgleich ({@link Norm}). Eigene
 * Formel: Die Verfahren von op.gg und DeepLoL sind nicht offengelegt, übernommen ist nur die Darstellung (Platz, MVP,
 * ACE, Verlauf). Regeln, Gewichte und die gemessenen Rollenwerte: {@code docs/summoner-wertung.md}.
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
    private enum Part {
        KDA, PARTICIPATION, DAMAGE, ECONOMY, VISION, OBJECTIVES, FRONTLINE;

        /** Name in der Antwort. */
        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Was für eine Rolle gilt; {@link #NONE} steht für Modi ohne Positionen (ARAM, URF). Die Reihenfolge ist die der
     * Faktoren in {@link Metric}.
     *
     * <ul>
     * <li>{@code weights}: Gewichte in Prozent, Spalten wie {@link Part}. Die KDA trennt gute und schwache Leistungen in
     * jeder Rolle am besten (Herleitung: {@code docs/summoner-wertung.md}).</li>
     * <li>{@code deathsShare}: Anteil der Tode im Teilwert „kda“ neben der KDA. Beim Support zählen sie nur über die KDA:
     * Am Ausgang der Spiele gemessen kostet sein Tod etwa zwei Drittel von dem eines ADC. Voll gezählt kostete er wegen
     * des Angleichens der Streuung mehr als in jeder anderen Rolle.</li>
     * <li>{@code spread}: typische Streuung der gewichteten Summe vor dem Angleichen. Gemessen 16.12.2026 (siehe
     * {@code docs/summoner-wertung.md}): Supports streuen weniger, weil ihre Teilwerte kaum zusammenhängen.</li>
     * <li>{@code shift}: Rollenausgleich in Punkten auf die fertige Wertung (Nutzer 16.12.2026). Ohne ihn lag Top gegen
     * OP Score an 169 Spielen 0,6 höher und Jungle 0,3 tiefer. Support: Gewollt ist er deutlich seltener der Beste als
     * andere Rollen; von den geprüften Abzügen passt 0,2 am besten zu den Plätzen von OP Score. Jungle seit 22.12.2026 0,2
     * statt 0,3: Der Bonus für Objectives ({@link #MONSTER_BONUS}) hebt den Schnitt um die übrigen 0,1.</li>
     * <li>{@code frontOffset}: Tank/Heilung/CC: Die besten zwei von drei liegen bei einem typischen Spieler über der
     * Erwartung (Auswahl nach dem besseren Wert). Dieser gemessene Versatz in Streuungen wird abgezogen.</li>
     * <li>{@code lengthDrift}: Was für eine Rolle üblich ist, hängt von der Spieldauer ab: In langen Spielen sammeln etwa
     * Toplaner viel mehr Assists als in kurzen. Verschiebung der gewichteten Summe je 10 Minuten Abstand zu
     * {@link #TYPICAL_MINUTES}. Gilt nicht in Swiftplay, dort ist kein solcher Zusammenhang messbar.</li>
     * <li>{@code swiftplayGold}: Goldfaktor in Swiftplay, dort verdient der Support fast so viel wie die anderen.</li>
     * </ul>
     */
    private enum Norm {
        TOP(new int[] {40, 10, 20, 15, 5, 5, 5}, 1, 1.47, -0.5, 0.32, 0.12, 1.02),
        JUNGLE(new int[] {40, 20, 10, 10, 5, 10, 5}, 1, 1.38, 0.2, 0.29, 0.08, 0.97),
        MIDDLE(new int[] {40, 15, 20, 15, 5, 5, 5}, 1, 1.46, 0, 0.37, 0.20, 1.01),
        BOTTOM(new int[] {45, 15, 15, 15, 5, 5, 5}, 1, 1.50, 0, 0.33, 0.19, 1.03),
        UTILITY(new int[] {40, 20, 5, 10, 10, 5, 10}, 0, 1.19, -0.2, 0.51, 0, 0.94),
        NONE(new int[] {25, 20, 30, 10, 0, 5, 10}, 1, 0.90, 0, 0.57, 0, Double.NaN);

        private final int[] weights;
        private final double deathsShare;
        private final double spread;
        private final double shift;
        private final double frontOffset;
        private final double lengthDrift;
        private final double swiftplayGold;

        Norm(int[] weights, double deathsShare, double spread, double shift, double frontOffset, double lengthDrift,
             double swiftplayGold) {
            this.weights = weights;
            this.deathsShare = deathsShare;
            this.spread = spread;
            this.shift = shift;
            this.frontOffset = frontOffset;
            this.lengthDrift = lengthDrift;
            this.swiftplayGold = swiftplayGold;
        }

        int weight(Part part) {
            return weights[part.ordinal()];
        }

        /** Norm zur Riot-Position, {@code null} ohne bekannte Position. */
        static Norm of(String position) {
            for (Norm norm : values()) {
                if (norm != NONE && norm.name().equals(position)) {
                    return norm;
                }
            }
            return null;
        }
    }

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
    /**
     * Ab so vielen Kills des Teams zählt „participation“ voll. Darunter ist sie vor allem Zufall (ein Assist beim einzigen
     * Kill wären 100 %) und wird zur 5 hin gedämpft, mit der Wurzel der Anzahl wie die Zufallsschwankung eines Anteils.
     */
    private static final double FULL_PARTICIPATION_KILLS = 25;
    private static final String SWIFTPLAY = "SWIFTPLAY";
    /**
     * Bonus des Junglers im Teilwert „objectives“ (Nutzer 22.12.2026): so viele Punkte je 100 % Anteil an Drachen, Grubs und
     * Herolden, den sein Team über der Erwartung beim Spielstand ({@link MonsterChances}) geholt hat. Weniger kostet nichts.
     * Der Baron fehlt, weil er meist die Folge eines gewonnenen Kampfes ist und das frühe Spiel überdeckte.
     */
    private static final double MONSTER_BONUS = 10;
    /** Erwarteter Anteil, solange der Spielstand (Timeline) nicht bekannt ist. */
    private static final double EVEN = 0.5;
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

    /** URF streut viel stärker als ARAM. */
    private static final double URF_SPREAD = 1.37;

    /** Typische Streuung des Mittels der besten zwei (in Streuungen der einzelnen Kennzahlen). */
    private static final double FRONTLINE_SPREAD = 0.60;

    /**
     * Kürzere Spiele mit Positionen bekommen keine Wertung: Unter 10 Minuten gab es in den gespeicherten Spielen auf der
     * Kluft nur Abbrüche (0 bis 12 Kills), in einem davon reichten zwei Kills für eine 10. Ohne Positionen gilt nur die
     * Grenze für Remakes, denn im ARAM dauern echte Spiele manchmal nur 8 Minuten.
     */
    private static final long MIN_SECONDS = 600;
    private static final double TYPICAL_MINUTES = 29;
    private static final double MIN_MINUTES = 15;
    private static final double MAX_MINUTES = 45;

    /**
     * Kennzahlen. {@code spread}: typische Streuung des Log-Verhältnisses. {@code factor}: typisches Verhältnis zum
     * Schnitt aller zehn (geometrisches Mittel), je {@link Norm} (zuletzt ohne Positionen, ARAM). Gemessen am 14.12.2026 an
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
     * @param rank    Platz unter allen bewerteten Spielern des Matches, ab 1
     * @param badge   {@code MVP} (beste Wertung der Sieger), {@code ACE} (beste der Verlierer) oder {@code null}
     * @param parts   Teilwerte 0 bis 10
     * @param weights Gewicht je Teilwert in Prozent
     * @param typical für die Rolle bei dieser Spieldauer übliche gewichtete Summe (um 5), ergibt 5 plus {@code shift}
     * @param scale   Faktor auf den Abstand der gewichteten Summe dazu (gleiche Streuung in jeder Rolle, darüber mehr)
     * @param shift   Rollenausgleich in Punkten, kommt am Ende dazu
     * @param steps   Rechenweg für den Tooltip
     */
    public record Rating(double score, int rank, String badge, Map<String, Double> parts, Map<String, Integer> weights,
                         double typical, double scale, double shift, Steps steps) {

        /** Ohne die einzelnen Kennzahlen: Für lange Match-Listen wäre die Antwort sonst mehrere MB groß. */
        public Rating withoutChecks() {
            return new Rating(score, rank, badge, parts, weights, typical, scale, shift, new Steps(steps.base(), steps.points(),
                    steps.length(), steps.total(), steps.certainty(), steps.frontOffset(), steps.frontSpread(),
                    steps.monsterShare(), steps.monsterExpected(), steps.monsterBonus(), List.of()));
        }
    }

    /**
     * Rechenweg einer Wertung: {@code base} + {@code points} + {@code length} = {@code total}.
     *
     * @param base        Ausgangswert: 5 + Rollenausgleich
     * @param points      Punkte je Teilwert: Gewicht × (Teilwert − 5) × Faktor
     * @param length      Punkte für die Spieldauer
     * @param total       Wertung vor dem Begrenzen auf 0 bis 10
     * @param certainty   Dämpfung der Beteiligung bei wenigen Team-Kills, 0 bis 1
     * @param frontOffset Versatz, der bei Tank/Heilung/CC abgezogen wird; der Rest wird durch {@code frontSpread} geteilt
     * @param monsterShare Anteil des Teams an Drachen, Grubs und Herolden, 0 bis 1; nur beim Jungler, {@code null}, wenn
     *                    keine fielen
     * @param monsterExpected beim Spielstand erwarteter Anteil, {@code null} ohne Timeline (dann zählt die Hälfte)
     * @param monsterBonus was das dem Teilwert „objectives“ bringt, vor dem Begrenzen auf 10
     * @param checks      Kennzahlen in der Reihenfolge der Teilwerte
     */
    public record Steps(double base, Map<String, Double> points, double length, double total, double certainty,
                        double frontOffset, double frontSpread, Double monsterShare, Double monsterExpected,
                        double monsterBonus, List<Check> checks) {
    }

    /**
     * Eine Kennzahl im Rechenweg.
     *
     * @param average   Schnitt aller zehn
     * @param expected  für die Rolle üblich: Schnitt × Faktor der Rolle
     * @param spread    typische Streuung des Log-Verhältnisses, durch sie wird geteilt
     * @param deviation Abstand zur Erwartung in typischen Streuungen, positiv ist besser
     * @param share     Anteil im Teilwert, 0 bis 1 (0: zählt nicht, weil es die schwächste der drei Aufgaben ist)
     * @param cut       Abstand ist wegen vieler Tode gekürzt
     */
    public record Check(String part, String metric, double value, double average, double expected, double spread,
                        double deviation, double share, boolean cut) {
    }

    /**
     * Werte eines Spielers, aus dem Match-Ende oder einem Zeitpunkt der Timeline; was fehlt, steht nicht in values.
     */
    private record Line(int slot, int team, Norm role, int kills, int assists, Map<Metric, Double> values) {

        Double value(Metric metric) {
            return values.get(metric);
        }
    }

    /**
     * Alle zehn Spieler, der Spielmodus ({@code gameMode} von Riot), die Spielzeit und je Team der Anteil an Drachen, Grubs
     * und Herolden (leer, wenn keine fielen) samt Erwartung beim Spielstand (leer ohne Timeline).
     */
    private record Game(List<Line> lines, String mode, long seconds, List<Double> monsterShares,
                        List<Double> monstersExpected) {

        private boolean swiftplay() {
            return SWIFTPLAY.equals(mode);
        }

        double factor(Line line, Metric metric) {
            return metric == Metric.GOLD && line.role() != Norm.NONE && swiftplay()
                    ? line.role().swiftplayGold : metric.factor[line.role().ordinal()];
        }

        /** Für die Rolle bei dieser Spielzeit übliche gewichtete Summe. */
        double typical(Line line) {
            double minutes = Math.max(MIN_MINUTES, Math.min(MAX_MINUTES, seconds / 60.0));
            return swiftplay() ? 5 : 5 + line.role().lengthDrift * (minutes - TYPICAL_MINUTES) / 10;
        }

        /** Faktor auf den Abstand der gewichteten Summe zu {@link #typical}. */
        double scale(Line line, boolean above) {
            double spread = line.role() == Norm.NONE && mode.contains("URF") ? URF_SPREAD : line.role().spread;
            return (above ? SCORE_SPREAD_UP : SCORE_SPREAD) / spread;
        }
    }

    private MatchRating() {
    }

    /**
     * Wertung je {@code slot}. Leer ohne erweiterte Werte, bei Remake oder zu kurzer Spieldauer ({@link #MIN_SECONDS}),
     * in der Arena oder wenn nicht zwei Teams zu fünft gespielt haben. Wer AFK war, fehlt darin (kein Platz, kein ACE),
     * zählt aber im Schnitt der zehn weiter mit. Seine Mitspieler brauchen keinen Ausgleich: Gemessen liegen sie nicht
     * tiefer als andere Verlierer.
     *
     * @param mode         {@code gameMode} von Riot
     * @param seconds      Spieldauer
     * @param blueMonsters beim Spielstand erwarteter Anteil des ersten Teams an Drachen, Grubs und Herolden, leer ohne Timeline
     */
    public static Map<Integer, Rating> rate(boolean arena, boolean detailed, boolean remake, String mode, long seconds,
                                            List<MatchParticipants.Team> teams, Optional<Double> blueMonsters) {
        if (!rateable(arena, detailed, remake, teams)) {
            return Map.of();
        }
        Map<Integer, Norm> roles = roles(teams);
        if (seconds < (roles.containsValue(Norm.NONE) ? MatchRow.MIN_DURATION_SEC : MIN_SECONDS)) {
            return Map.of();
        }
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
        // Die Erwartung ist an Ranked-Spielen gemessen. In Swiftplay gilt sie nicht, auch wenn der Spielstand gespeichert ist.
        Game game = new Game(List.copyOf(lines.values()), mode, seconds, MonsterChances.shares(teams),
                blueMonsters.filter(blue -> !SWIFTPLAY.equals(mode)).map(blue -> List.of(blue, 1 - blue)).orElse(List.of()));
        addParticipation(game.lines());
        Map<Integer, Map<Part, Double>> parts = parts(game);
        // Ungekappt sortieren: Sonst entschiede bei mehreren Nullen oder Zehnen der Platz in der Liste.
        Map<Integer, Double> scores = new LinkedHashMap<>();
        lines.forEach((slot, line) -> scores.put(slot, score(parts.get(slot), game, line)));
        List<Integer> order = new ArrayList<>(scores.keySet());
        teams.forEach(t -> t.players().stream().filter(MatchParticipants.Player::afk).forEach(p -> order.remove(Integer.valueOf(p.slot()))));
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
            for (Part part : Part.values()) {
                named.put(part.key(), line.role().weight(part));
                rounded.put(part.key(), round(parts.get(slot).get(part)));
            }
            double score = scores.get(slot);
            double typical = Math.round(game.typical(line) * 100) / 100.0;
            double shift = line.role().shift;
            double scale = Math.round(game.scale(line, score - shift > 5) * 100) / 100.0;
            Steps steps = steps(game, line, parts.get(slot), score);
            out.put(slot, new Rating(round(clamp(score)), rank + 1, badge, rounded, named, typical, scale, shift,
                    steps));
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
        Map<Integer, Norm> roles = roles(match.teams());
        if (!series.keySet().containsAll(roles.keySet())) {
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
                    put(values, Metric.WARDS, s.wards().get(frame));
                    put(values, Metric.TAKEDOWNS, s.objectives().get(frame));
                    put(values, Metric.TAKEN, s.taken().get(frame));
                    lines.add(line(p.slot(), team, roles.get(p.slot()), s.kills().get(frame), s.deaths().get(frame),
                            s.assists().get(frame), values));
                }
            }
            addParticipation(lines);
            // Ohne den Bonus für Drachen, Grubs und Herolde: Er kommt mit dem Abstand zur Match-Wertung dazu.
            Game game = new Game(lines, match.gameMode(), times.get(frame), List.of(), List.of());
            Map<Integer, Map<Part, Double>> parts = parts(game);
            double ramp = Math.min(1, times.get(frame) / (double) FULL_WEIGHT_SECONDS);
            for (Line line : lines) {
                if (!raw.containsKey(line.slot())) {
                    continue; // AFK: keine Wertung, also auch kein Verlauf
                }
                double value = 5 + (clamp(score(parts.get(line.slot()), game, line)) - 5) * ramp;
                raw.get(line.slot())[frame] = value;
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
     * Fehlt mehr (ARAM, URF), gilt für alle zehn {@link Norm#NONE}.
     */
    private static Map<Integer, Norm> roles(List<MatchParticipants.Team> teams) {
        Map<Integer, Norm> out = new LinkedHashMap<>();
        for (MatchParticipants.Team team : teams) {
            Set<Norm> open = EnumSet.complementOf(EnumSet.of(Norm.NONE));
            List<Integer> unknown = new ArrayList<>();
            for (MatchParticipants.Player p : team.players()) {
                Norm role = Norm.of(p.position());
                if (role == null) {
                    unknown.add(p.slot());
                } else {
                    open.remove(role);
                }
                out.put(p.slot(), role);
            }
            if (unknown.size() == 1 && open.size() == 1) {
                out.put(unknown.get(0), open.iterator().next());
            }
        }
        if (out.containsValue(null)) {
            out.replaceAll((slot, role) -> Norm.NONE);
        }
        return out;
    }

    /** Platz des Junglers je Team, Rollen wie in der Wertung; leer, wenn es nicht genau einer je Team ist. */
    static List<Integer> junglers(List<MatchParticipants.Team> teams) {
        Map<Integer, Norm> roles = roles(teams);
        List<Integer> out = new ArrayList<>();
        for (MatchParticipants.Team team : teams) {
            List<Integer> slots = team.players().stream().map(MatchParticipants.Player::slot)
                    .filter(slot -> roles.get(slot) == Norm.JUNGLE).toList();
            if (slots.size() != 1) {
                return List.of();
            }
            out.add(slots.get(0));
        }
        return out;
    }

    /**
     * Bewertetes Match mit Lanes, also nicht ARAM, URF oder Swiftplay? Nur dafür wird die Timeline ungefragt geladen
     * ({@link MatchDetails}).
     */
    static boolean hasLanes(MatchParticipants.View match) {
        return !match.ratings().isEmpty() && !SWIFTPLAY.equals(match.gameMode()) && !roles(match.teams()).containsValue(Norm.NONE);
    }

    private static Line line(int slot, int team, Norm role, int kills, int deaths, int assists,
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

    /** Wie viel die Beteiligung bei so vielen Kills des Teams aussagt, 0 bis 1 ({@link #FULL_PARTICIPATION_KILLS}). */
    private static double participationCertainty(Game game, int team) {
        int kills = game.lines().stream().filter(l -> l.team() == team).mapToInt(Line::kills).sum();
        return Math.min(1, Math.sqrt(kills / FULL_PARTICIPATION_KILLS));
    }

    /**
     * Gewichtete Summe der Teilwerte, ihr Abstand zum Üblichen auf die gleiche Streuung in jeder Rolle gebracht
     * (ungekappt), dazu der Rollenausgleich.
     */
    private static double score(Map<Part, Double> parts, Game game, Line line) {
        double sum = 0;
        for (Part part : Part.values()) {
            // Der Bonus kommt zu den 100 % der übrigen Teilwerte dazu, gezählt wird nur, was über 5 liegt.
            double value = parts.get(part);
            sum += (isBonus(line.role(), part) ? Math.max(0, value - 5) : value) * line.role().weight(part);
        }
        double gap = sum / 100 - game.typical(line);
        return 5 + gap * game.scale(line, gap > 0) + line.role().shift;
    }

    /**
     * Tank/Heilung/CC ist bei Mid und ADC ein reiner Bonus (Nutzer 17.12.2026): CC und Schilde sollen etwas bringen,
     * fehlen sie, kostet es nichts. Das Gewicht kommt deshalb zu den 100 % der anderen dazu.
     */
    private static boolean isBonus(Norm role, Part part) {
        return part == Part.FRONTLINE && (role == Norm.MIDDLE || role == Norm.BOTTOM);
    }

    /**
     * Kennzahlen eines Teilwerts mit ihren Gewichten darin, für Teilwert und Rechenweg. Gewicht 0: wird gezeigt, zählt
     * aber nicht. Fehlende Werte fallen beim Rechnen weg.
     */
    private static Map<Metric, Double> shares(Part part, Game game, Line line) {
        Map<Metric, Double> shares = new EnumMap<>(Metric.class);
        switch (part) {
            case KDA -> {
                shares.put(Metric.KDA, 1.0);
                shares.put(Metric.DEATHS, line.role().deathsShare);
                shares.put(Metric.KILLS_ASSISTS, KILLS_ASSISTS_SHARE);
            }
            case PARTICIPATION -> {
                shares.put(Metric.PARTICIPATION, 1.0);
                if (line.role() == Norm.UTILITY) {
                    shares.put(Metric.ASSISTS, ASSISTS_SHARE);
                }
            }
            case DAMAGE -> shares.put(Metric.DAMAGE, 1.0);
            case ECONOMY -> shares.put(Metric.GOLD, 1.0);
            case VISION -> {
                shares.put(Metric.VISION, 1.0);
                shares.put(Metric.WARDS, 1.0);
            }
            case OBJECTIVES -> {
                shares.put(Metric.OBJECTIVE_DAMAGE, 1.0);
                shares.put(Metric.TURRETS, turretsIgnored(game, line) ? 0.0 : 1.0);
                shares.put(Metric.TAKEDOWNS, 1.0);
            }
            case FRONTLINE -> {
                Stream.of(Metric.TANK, Metric.HEAL, Metric.CONTROL).filter(m -> line.value(m) != null)
                        .forEach(m -> shares.put(m, 1.0));
                if (allFrontline(line)) {
                    // Tanken, Heilen und Kontrolle sind verschiedene Aufgaben: Die schwächste der drei zählt nicht.
                    shares.keySet().stream().min(Comparator.comparingDouble(m -> counted(game, line, m)))
                            .ifPresent(m -> shares.put(m, 0.0));
                } else if (shares.isEmpty()) {
                    shares.put(Metric.TAKEN, 1.0); // im Verlauf gibt es nur den erlittenen Schaden
                }
            }
        }
        return shares;
    }

    private static boolean allFrontline(Line line) {
        return line.value(Metric.TANK) != null && line.value(Metric.HEAL) != null && line.value(Metric.CONTROL) != null;
    }

    /** Teilwert 0 bis 10: das gewichtete Mittel seiner Abweichungen, dazu die Sonderfälle. */
    private static double value(Part part, Game game, Line line) {
        Double deviation = weightedMean(game, line, shares(part, game, line));
        return switch (part) {
            // Ohne Beteiligung (keine Team-Kills) zählen auch die Assists des Supports nicht.
            case PARTICIPATION -> 5 + (part(line.value(Metric.PARTICIPATION) == null ? null : deviation) - 5)
                    * participationCertainty(game, line.team());
            // Wenig Schaden ist beim Support keine Schwäche (Tanks, Heiler), viel zählt wie bei den anderen.
            case DAMAGE -> line.role() == Norm.UTILITY ? Math.max(5, part(deviation)) : part(deviation);
            case OBJECTIVES -> clamp(part(deviation) + monsterBonus(game, line));
            // Die Auswahl der besten zwei von drei hebt den Schnitt, dieser Versatz wird abgezogen.
            case FRONTLINE -> part(allFrontline(line) ? (deviation - line.role().frontOffset) / FRONTLINE_SPREAD : deviation);
            default -> part(deviation);
        };
    }

    /** Gewichtetes Mittel der vorhandenen Abweichungen, {@code null}, wenn keine da ist. */
    private static Double weightedMean(Game game, Line line, Map<Metric, Double> shares) {
        double sum = 0;
        double total = 0;
        for (Map.Entry<Metric, Double> share : shares.entrySet()) {
            if (line.value(share.getKey()) != null) {
                sum += share.getValue() * counted(game, line, share.getKey());
                total += share.getValue();
            }
        }
        return total == 0 ? null : sum / total;
    }

    private static Map<Integer, Map<Part, Double>> parts(Game game) {
        Map<Integer, Map<Part, Double>> out = new LinkedHashMap<>();
        for (Line line : game.lines()) {
            Map<Part, Double> parts = new EnumMap<>(Part.class);
            for (Part part : Part.values()) {
                parts.put(part, value(part, game, line));
            }
            out.put(line.slot(), parts);
        }
        return out;
    }

    /** Rechenweg zu den Teilwerten aus {@link #parts}; {@code score} ist die Wertung vor dem Begrenzen. */
    private static Steps steps(Game game, Line line, Map<Part, Double> parts, double score) {
        double scale = game.scale(line, score - line.role().shift > 5);
        Map<String, Double> points = new LinkedHashMap<>();
        List<Check> checks = new ArrayList<>();
        for (Part part : Part.values()) {
            double distance = parts.get(part) - 5;
            points.put(part.key(), hundredths(line.role().weight(part) / 100.0
                    * (isBonus(line.role(), part) ? Math.max(0, distance) : distance) * scale));
            addChecks(checks, game, line, part.key(), shares(part, game, line));
        }
        boolean complete = allFrontline(line);
        return new Steps(5 + line.role().shift, points, hundredths((5 - game.typical(line)) * scale), hundredths(score),
                hundredths(participationCertainty(game, line.team())), complete ? line.role().frontOffset : 0,
                complete ? FRONTLINE_SPREAD : 1, monsters(line, game.monsterShares()),
                monsters(line, game.monstersExpected()), hundredths(monsterBonus(game, line)), checks);
    }

    /** Kennzahlen eines Teilwerts mit ihren Anteilen (Summe 1); fehlende Werte fallen weg. */
    private static void addChecks(List<Check> checks, Game game, Line line, String part, Map<Metric, Double> shares) {
        double sum = shares.entrySet().stream().filter(e -> line.value(e.getKey()) != null).mapToDouble(Map.Entry::getValue).sum();
        shares.forEach((metric, share) -> {
            if (line.value(metric) == null) {
                return;
            }
            double average = average(game, metric);
            double deviation = counted(game, line, metric);
            checks.add(new Check(part, metric.name(), hundredths(line.value(metric)), hundredths(average),
                    hundredths(average * game.factor(line, metric)), metric.spread, hundredths(deviation), hundredths(share / sum),
                    deviation < deviation(game, line, metric)));
        });
    }

    /** Abstand, wie er in den Teilwert eingeht: beim erlittenen Schaden nach der Kürzung bei vielen Toden. */
    private static double counted(Game game, Line line, Metric metric) {
        Double deviation = deviation(game, line, metric);
        return metric == Metric.TANK || metric == Metric.TAKEN
                ? survived(deviation, deviation(game, line, Metric.DEATHS)) : deviation;
    }

    private static double average(Game game, Metric metric) {
        return game.lines().stream().map(l -> l.value(metric)).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).average().orElse(0);
    }

    /**
     * Beim Jungler zählen Turm-Beteiligungen nur, wenn sie den Teilwert heben (Nutzer 17.12.2026): Der Schaden an Türmen
     * steckt schon im Objective-Schaden, und ohne Beteiligung am Turm soll er nicht zur Hälfte wieder verfallen.
     */
    private static boolean turretsIgnored(Game game, Line line) {
        Double turrets = deviation(game, line, Metric.TURRETS);
        Double damage = deviation(game, line, Metric.OBJECTIVE_DAMAGE);
        return line.role() == Norm.JUNGLE && turrets != null && damage != null && turrets < damage;
    }

    /** Punkte auf den Teilwert „objectives“ ({@link #MONSTER_BONUS}), nur beim Jungler. */
    private static double monsterBonus(Game game, Line line) {
        if (line.role() != Norm.JUNGLE || game.monsterShares().isEmpty()) {
            return 0;
        }
        double expected = game.monstersExpected().isEmpty() ? EVEN : game.monstersExpected().get(line.team());
        return MONSTER_BONUS * Math.max(0, game.monsterShares().get(line.team()) - expected);
    }

    /** Wert des eigenen Teams für den Rechenweg, nur beim Jungler. */
    private static Double monsters(Line line, List<Double> teams) {
        return line.role() == Norm.JUNGLE && !teams.isEmpty() ? hundredths(teams.get(line.team())) : null;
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
        double average = average(game, metric);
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

    private static double hundredths(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private static int zero(Integer value) {
        return value == null ? 0 : value;
    }
}
