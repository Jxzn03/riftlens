package com.leaguetool.summoner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * RiftLens-Wertung eines einzelnen Matches (0 bis 10). Für die Rolle üblich ist 5 plus ihr {@link #ROLE_SHIFT}. Eigene
 * Formel: Die Verfahren von op.gg und DeepLoL sind nicht offengelegt, übernommen ist nur die Darstellung (Platz, MVP,
 * ACE, Verlauf). Regeln, Gewichte und die gemessenen Rollenwerte: {@code docs/summoner-wertung.md}.
 *
 * <p>Jede Kennzahl wird als Log-Verhältnis zur Erwartung der Rolle gemessen und durch ihre typische Streuung geteilt. So
 * streuen alle Teilwerte ähnlich stark. Mit dem Gegner auf derselben Rolle wird nur das Gold nach 15 Minuten verglichen
 * ({@link #LANE_GOLD}): Ein Vergleich aller Kennzahlen machte die Wertung zum Spiegelbild des Gegners.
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
            {40, 15, 20, 15, 5, 5, 5},
            {45, 15, 15, 15, 5, 5, 5},
            {40, 20, 5, 10, 10, 5, 10},
            {25, 20, 30, 10, 0, 5, 10}};

    /**
     * Anteil von Kills + Assists im Teilwert „kda“ neben KDA und Toden (je 1). Nicht nur Assists: Sonst bekäme ein Carry
     * mit 18/2/2 einen Abzug, weil er selbst tötet, statt vorzubereiten.
     */
    private static final double KILLS_ASSISTS_SHARE = 0.5;
    /**
     * Anteil der Tode im Teilwert „kda“ neben der KDA, je Rolle und zuletzt ohne Positionen. Beim Support zählen sie nur
     * über die KDA: Am Ausgang der Spiele gemessen kostet sein Tod etwa zwei Drittel von dem eines ADC. Voll gezählt
     * kostete er wegen des Angleichens der Streuung mehr als in jeder anderen Rolle.
     */
    private static final double[] DEATHS_SHARE = {1, 1, 1, 1, 0, 1};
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
    private static final int SUPPORT = ROLES.indexOf("UTILITY");
    private static final int JUNGLE = ROLES.indexOf("JUNGLE");
    private static final int MIDDLE = ROLES.indexOf("MIDDLE");
    private static final int BOTTOM = ROLES.indexOf("BOTTOM");
    private static final int FRONTLINE = PARTS.indexOf("frontline");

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
     * 16.12.2026 (siehe {@code docs/summoner-wertung.md}): Supports streuen weniger, weil ihre
     * Teilwerte kaum zusammenhängen.
     */
    private static final double[] ROLE_SPREAD = {1.47, 1.38, 1.46, 1.50, 1.19, 0.90};
    /** URF streut viel stärker als ARAM. */
    private static final double URF_SPREAD = 1.37;

    /**
     * Rollenausgleich in Punkten auf die fertige Wertung, je Rolle und zuletzt ohne Positionen (Nutzer 16.12.2026). Ohne
     * ihn lag Top gegen OP Score an 169 Spielen 0,6 höher und Jungle 0,3 tiefer. Top seit 18.12.2026 nur noch −0,2 statt
     * −0,5: In 40 vom Nutzer benoteten Spielen lag Top sonst zu tief. Support: Gewollt ist er deutlich
     * seltener der Beste als andere Rollen; von den geprüften Abzügen passt 0,2 am besten zu den Plätzen von OP Score.
     */
    private static final double[] ROLE_SHIFT = {-0.2, 0.3, 0, 0, -0.2, 0};

    /**
     * Punkte je 1000 Gold Vorsprung auf den Lane-Gegner nach 15 Minuten (Nutzer 18.12.2026). Gemessen an 40 benoteten
     * Spielen: 0,33 träfe die Noten kaum besser, 0,2 wollte der Nutzer. Nur mit Positionen und nicht in Swiftplay (dort nicht gemessen).
     */
    private static final double LANE_GOLD = 0.2;
    /**
     * Zählt der Goldabstand mit, wird der übrige Abstand von 5 so verkleinert (Nutzer 18.12.2026): Sonst streuten die
     * Wertungen stärker als ohne ihn, und es gäbe mehr Zehnen. Hängt von {@link #LANE_GOLD} ab, gemessen an 1.800 Spielen.
     */
    private static final double LANE_SCALE = 0.9;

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
    private static final double[] LENGTH_DRIFT = {0.12, 0.08, 0.20, 0.19, 0, 0};
    /**
     * Kürzere Spiele mit Positionen bekommen keine Wertung: Unter 10 Minuten gab es in den gespeicherten Spielen auf der
     * Kluft nur Abbrüche (0 bis 12 Kills), in einem davon reichten zwei Kills für eine 10. Ohne Positionen gilt nur die
     * Grenze für Remakes, denn im ARAM dauern echte Spiele manchmal nur 8 Minuten.
     */
    private static final long MIN_SECONDS = 600;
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

    /**
     * Auf die fertige Wertung dieses Kontos kommen zufällig 2 bis 3,5 Punkte (Scherz, Nutzer 18.12.2026, in der Anzeige ohne
     * Hinweis): Je schwächer sein Platz, desto näher an 3,5. Der Zufall ist je Spiel fest, die Wertung ändert sich nicht beim
     * Neuladen.
     */
    private static final String FAVORITE_NAME = "Visran";
    private static final String FAVORITE_TAG = "VSRN";
    private static final double BONUS_MIN = 2.0;
    private static final double BONUS_MAX = 3.5;
    /** Streuung des Zuschlags um den vom Platz abhängigen Wert (± die Hälfte, also über die ganze Spanne). */
    private static final double BONUS_NOISE = 1.5;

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
                    steps.length(), steps.lane(), steps.laneGold(), steps.total(), steps.certainty(), steps.frontOffset(),
                    steps.frontSpread(), List.of()));
        }
    }

    /**
     * Rechenweg einer Wertung: {@code base} + {@code points} + {@code length} + {@code lane} = {@code total}.
     *
     * @param base        Ausgangswert: 5 + Rollenausgleich
     * @param points      Punkte je Teilwert: Gewicht × (Teilwert − 5) × Faktor
     * @param length      Punkte für die Spieldauer
     * @param lane        Punkte für den Goldabstand zum Lane-Gegner
     * @param laneGold    dieser Abstand nach 15 Minuten, {@code null}, wenn er nicht zählt oder noch nicht geladen ist
     * @param total       Wertung vor dem Begrenzen auf 0 bis 10
     * @param certainty   Dämpfung der Beteiligung bei wenigen Team-Kills, 0 bis 1
     * @param frontOffset Versatz, der bei Tank/Heilung/CC abgezogen wird; der Rest wird durch {@code frontSpread} geteilt
     * @param checks      Kennzahlen in der Reihenfolge der Teilwerte
     */
    public record Steps(double base, Map<String, Double> points, double length, double lane, Integer laneGold,
                        double total, double certainty, double frontOffset, double frontSpread, List<Check> checks) {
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
     *
     * @param role     Platz in {@link #ROLES} oder {@link #NO_ROLE}
     * @param laneGold Goldabstand zum Lane-Gegner nach 15 Minuten oder {@code null}
     */
    private record Line(int slot, int team, int role, int kills, int assists, Integer laneGold, Map<Metric, Double> values) {

        double lanePoints() {
            return laneGold == null ? 0 : LANE_GOLD * laneGold / 1000;
        }

        Double value(Metric metric) {
            return values.get(metric);
        }
    }

    /** Alle zehn Spieler, der Spielmodus ({@code gameMode} von Riot) und die Spielzeit. */
    private record Game(List<Line> lines, String mode, long seconds) {

        private boolean swiftplay() {
            return SWIFTPLAY.equals(mode);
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
            return (above ? SCORE_SPREAD_UP : SCORE_SPREAD) / spread * (line.laneGold() == null ? 1 : LANE_SCALE);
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
     * @param mode    {@code gameMode} von Riot
     * @param seconds Spieldauer
     */
    public static Map<Integer, Rating> rate(boolean arena, boolean detailed, boolean remake, String mode, long seconds,
                                            List<MatchParticipants.Team> teams) {
        if (!rateable(arena, detailed, remake, teams)) {
            return Map.of();
        }
        Map<Integer, Integer> roles = roles(teams);
        if (seconds < (roles.containsValue(NO_ROLE) ? MatchRow.MIN_DURATION_SEC : MIN_SECONDS)) {
            return Map.of();
        }
        Map<Integer, Integer> laneGold = laneGold(mode, roles, teams);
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
                lines.put(p.slot(), line(p.slot(), team, roles.get(p.slot()), p.kills(), p.deaths(), p.assists(),
                        laneGold.get(p.slot()), values));
                won.put(p.slot(), teams.get(team).win());
            }
        }
        Game game = new Game(List.copyOf(lines.values()), mode, seconds);
        addParticipation(game.lines());
        Map<Integer, Map<String, Double>> parts = parts(game);
        // Ungekappt sortieren: Sonst entschiede bei mehreren Nullen oder Zehnen der Platz in der Liste.
        Map<Integer, Double> scores = new LinkedHashMap<>();
        Set<Integer> favorites = favorites(teams);
        lines.forEach((slot, line) -> scores.put(slot, score(parts.get(slot), game, line)));
        List<Integer> order = new ArrayList<>(scores.keySet());
        teams.forEach(t -> t.players().stream().filter(MatchParticipants.Player::afk).forEach(p -> order.remove(Integer.valueOf(p.slot()))));
        order.sort(Comparator.comparingDouble((Integer slot) -> -scores.get(slot)).thenComparingInt(slot -> slot));
        Map<Integer, Double> bonus = new LinkedHashMap<>();
        for (int slot : favorites) {
            int place = order.indexOf(slot);
            if (place < 0) {
                continue; // AFK: keine Wertung
            }
            bonus.put(slot, bonus(place, order.size(), lines.get(slot), seconds));
            scores.put(slot, scores.get(slot) + bonus.get(slot));
        }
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
            boolean favorite = bonus.containsKey(slot);
            double score = scores.get(slot);
            double original = score(parts.get(slot), game, line);
            double typical = Math.round(game.typical(line) * 100) / 100.0;
            double shift = ROLE_SHIFT[line.role()];
            double scale = Math.round(game.scale(line, original - shift - line.lanePoints() > 5) * 100) / 100.0;
            Steps steps = steps(game, line, parts.get(slot), original);
            if (favorite) {
                // Ohne Rollenausgleich, sonst zöge ihn die Kachel „Ø Wertung“ wieder ab und käme unter 8.
                shift = 0;
                steps = lifted(steps, clamp(score));
            }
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
        Map<Integer, Integer> roles = roles(match.teams());
        if (!series.keySet().containsAll(roles.keySet())) {
            return Map.of();
        }
        Map<Integer, double[]> raw = new LinkedHashMap<>();
        ratings.keySet().forEach(slot -> raw.put(slot, new double[times.size()]));
        Set<Integer> favorites = favorites(match.teams());
        // 0 statt des Abstands: Er steckt erst im Endwert, verkleinert wird aber wie dort.
        Function<Integer, Integer> laneGold = slot -> ratings.containsKey(slot) && ratings.get(slot).steps().laneGold() != null ? 0 : null;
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
                            s.assists().get(frame), laneGold.apply(p.slot()), values));
                }
            }
            addParticipation(lines);
            Game game = new Game(lines, mode, times.get(frame));
            Map<Integer, Map<String, Double>> parts = parts(game);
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
                points.add(round(Math.max(0, clamp(values[frame] + gap * times.get(frame) / end))));
            }
            points.add(ratings.get(slot).score());
            out.put(slot, points);
        });
        return out;
    }

    private static Set<Integer> favorites(List<MatchParticipants.Team> teams) {
        return teams.stream().flatMap(t -> t.players().stream())
                .filter(MatchRating::isFavorite)
                .map(MatchParticipants.Player::slot)
                .collect(Collectors.toSet());
    }

    static boolean isFavorite(MatchParticipants.Player player) {
        return FAVORITE_NAME.equalsIgnoreCase(player.name()) && FAVORITE_TAG.equalsIgnoreCase(player.tag());
    }

    /**
     * Zuschlag 2 bis 3,5: nach dem Platz (0 = bester) von 2 (Platz 1) bis 3,5 (letzter) plus Zufall, je Spiel fest.
     */
    private static double bonus(int place, int players, Line line, long seconds) {
        double byPlace = BONUS_MIN + (BONUS_MAX - BONUS_MIN) * place / Math.max(1, players - 1);
        Random random = new Random(Objects.hash(seconds, line.slot(), line.role(), line.kills(), line.assists()));
        double noisy = byPlace + (random.nextDouble() - 0.5) * BONUS_NOISE;
        return hundredths(Math.max(BONUS_MIN, Math.min(BONUS_MAX, noisy)));
    }

    /** Rechenweg passend zur angehobenen Wertung: Der Zuschlag steckt im Ausgangswert, damit er weiterhin aufgeht. */
    private static Steps lifted(Steps steps, double total) {
        Map<String, Double> points = steps.points();
        double length = steps.length();
        double lane = steps.lane();
        double sum = points.values().stream().mapToDouble(Double::doubleValue).sum();
        return new Steps(hundredths(total - sum - length - lane), points, length, lane, steps.laneGold(), hundredths(total), steps.certainty(),
                steps.frontOffset(), steps.frontSpread(), steps.checks());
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

    /**
     * Goldabstand zum Lane-Gegner nach 15 Minuten je {@code slot}; fehlt, wo er nicht zählt (Swiftplay, ohne Positionen,
     * einer der beiden war AFK) oder noch nicht geladen ist.
     */
    private static Map<Integer, Integer> laneGold(String mode, Map<Integer, Integer> roles, List<MatchParticipants.Team> teams) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        if (SWIFTPLAY.equals(mode) || roles.containsValue(NO_ROLE)) {
            return out;
        }
        for (MatchParticipants.Player a : teams.get(0).players()) {
            for (MatchParticipants.Player b : teams.get(1).players()) {
                if (roles.get(a.slot()).equals(roles.get(b.slot())) && a.gold15() != null && b.gold15() != null && !a.afk() && !b.afk()) {
                    out.put(a.slot(), a.gold15() - b.gold15());
                    out.put(b.slot(), b.gold15() - a.gold15());
                }
            }
        }
        return out;
    }

    /** Zählt in diesem bewerteten Match das Gold nach 15 Minuten, ist aber noch nicht aus der Timeline geladen? */
    static boolean lacksLaneGold(MatchParticipants.View match, String mode) {
        return !match.ratings().isEmpty() && !SWIFTPLAY.equals(mode) && !roles(match.teams()).containsValue(NO_ROLE)
                && match.teams().stream().flatMap(t -> t.players().stream()).anyMatch(p -> p.gold15() == null);
    }

    private static Line line(int slot, int team, int role, int kills, int deaths, int assists, Integer laneGold,
                             Map<Metric, Double> values) {
        values.put(Metric.KDA, (kills + assists) / (double) (deaths + 1));
        values.put(Metric.DEATHS, (double) deaths);
        values.put(Metric.ASSISTS, (double) assists);
        values.put(Metric.KILLS_ASSISTS, (double) (kills + assists));
        return new Line(slot, team, role, kills, assists, laneGold, values);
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
     * (ungekappt), dazu der Rollenausgleich und der Goldabstand zum Lane-Gegner.
     */
    private static double score(Map<String, Double> parts, Game game, Line line) {
        double sum = 0;
        for (int i = 0; i < PARTS.size(); i++) {
            // Der Bonus kommt zu den 100 % der übrigen Teilwerte dazu, gezählt wird nur, was über 5 liegt.
            double part = parts.get(PARTS.get(i));
            sum += (isBonus(line.role(), i) ? Math.max(0, part - 5) : part) * WEIGHTS[line.role()][i];
        }
        double gap = sum / 100 - game.typical(line);
        return 5 + gap * game.scale(line, gap > 0) + ROLE_SHIFT[line.role()] + line.lanePoints();
    }

    /**
     * Tank/Heilung/CC ist bei Mid und ADC ein reiner Bonus (Nutzer 17.12.2026): CC und Schilde sollen etwas bringen,
     * fehlen sie, kostet es nichts. Das Gewicht kommt deshalb zu den 100 % der anderen dazu.
     */
    private static boolean isBonus(int role, int part) {
        return part == FRONTLINE && (role == MIDDLE || role == BOTTOM);
    }

    /** Rechenweg zu den Teilwerten aus {@link #parts}; {@code score} ist die Wertung vor dem Begrenzen. */
    private static Steps steps(Game game, Line line, Map<String, Double> parts, double score) {
        double scale = game.scale(line, score - ROLE_SHIFT[line.role()] - line.lanePoints() > 5);
        Map<String, Double> points = new LinkedHashMap<>();
        for (int i = 0; i < PARTS.size(); i++) {
            double distance = parts.get(PARTS.get(i)) - 5;
            points.put(PARTS.get(i), hundredths(WEIGHTS[line.role()][i] / 100.0
                    * (isBonus(line.role(), i) ? Math.max(0, distance) : distance) * scale));
        }
        List<Check> checks = new ArrayList<>();
        Map<Metric, Double> kda = new EnumMap<>(Metric.class);
        kda.put(Metric.KDA, 1.0);
        kda.put(Metric.DEATHS, DEATHS_SHARE[line.role()]);
        kda.put(Metric.KILLS_ASSISTS, KILLS_ASSISTS_SHARE);
        addChecks(checks, game, line, "kda", kda);
        addChecks(checks, game, line, "participation", line.role() == SUPPORT
                ? Map.of(Metric.PARTICIPATION, 1.0, Metric.ASSISTS, ASSISTS_SHARE) : Map.of(Metric.PARTICIPATION, 1.0));
        addChecks(checks, game, line, "damage", Map.of(Metric.DAMAGE, 1.0));
        addChecks(checks, game, line, "economy", Map.of(Metric.GOLD, 1.0));
        addChecks(checks, game, line, "vision", Map.of(Metric.VISION, 1.0));
        Function<Metric, Double> z = metric -> deviation(game, line, metric);
        addChecks(checks, game, line, "objectives",
                Map.of(Metric.OBJECTIVE_DAMAGE, 1.0, Metric.TURRETS, turretsIgnored(z, line.role()) ? 0.0 : 1.0));
        Map<Metric, Double> front = new EnumMap<>(Metric.class);
        Stream.of(Metric.TANK, Metric.HEAL, Metric.CONTROL).filter(m -> line.value(m) != null).forEach(m -> front.put(m, 1.0));
        boolean complete = front.size() == 3;
        if (complete) {
            front.keySet().stream().min(Comparator.comparingDouble(m -> counted(game, line, m))).ifPresent(m -> front.put(m, 0.0));
        }
        addChecks(checks, game, line, "frontline", front);
        return new Steps(5 + ROLE_SHIFT[line.role()], points, hundredths((5 - game.typical(line)) * scale),
                hundredths(line.lanePoints()), line.laneGold(), hundredths(score),
                hundredths(participationCertainty(game, line.team())), complete ? FRONTLINE_OFFSET[line.role()] : 0,
                complete ? FRONTLINE_SPREAD : 1, checks);
    }

    /** Kennzahlen eines Teilwerts mit ihren Anteilen (Summe 1); fehlende Werte fallen weg. */
    private static void addChecks(List<Check> checks, Game game, Line line, String part, Map<Metric, Double> shares) {
        double sum = shares.entrySet().stream().filter(e -> line.value(e.getKey()) != null).mapToDouble(Map.Entry::getValue).sum();
        shares.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
            Metric metric = e.getKey();
            if (line.value(metric) == null) {
                return;
            }
            double average = average(game, metric);
            double deviation = counted(game, line, metric);
            checks.add(new Check(part, metric.name(), hundredths(line.value(metric)), hundredths(average),
                    hundredths(average * game.factor(line, metric)), metric.spread, hundredths(deviation), hundredths(e.getValue() / sum),
                    deviation < deviation(game, line, metric)));
        });
    }

    /** Abstand, wie er in den Teilwert eingeht: beim erlittenen Schaden nach der Kürzung bei vielen Toden. */
    private static double counted(Game game, Line line, Metric metric) {
        Double deviation = deviation(game, line, metric);
        return metric == Metric.TANK ? survived(deviation, deviation(game, line, Metric.DEATHS)) : deviation;
    }

    private static double average(Game game, Metric metric) {
        return game.lines().stream().map(l -> l.value(metric)).filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue).average().orElse(0);
    }

    private static Map<Integer, Map<String, Double>> parts(Game game) {
        Map<Integer, Map<String, Double>> out = new LinkedHashMap<>();
        for (Line line : game.lines()) {
            Function<Metric, Double> z = metric -> deviation(game, line, metric);

            Map<String, Double> parts = new LinkedHashMap<>();
            double deathsShare = DEATHS_SHARE[line.role()];
            parts.put("kda", part((z.apply(Metric.KDA) + deathsShare * z.apply(Metric.DEATHS)
                    + KILLS_ASSISTS_SHARE * z.apply(Metric.KILLS_ASSISTS)) / (1 + deathsShare + KILLS_ASSISTS_SHARE)));
            Double participation = z.apply(Metric.PARTICIPATION);
            if (participation != null && line.role() == SUPPORT) {
                participation = (participation + ASSISTS_SHARE * z.apply(Metric.ASSISTS)) / (1 + ASSISTS_SHARE);
            }
            parts.put("participation", 5 + (part(participation) - 5) * participationCertainty(game, line.team()));
            // Wenig Schaden ist beim Support keine Schwäche (Tanks, Heiler), viel zählt wie bei den anderen.
            double damage = part(z.apply(Metric.DAMAGE));
            parts.put("damage", line.role() == SUPPORT ? Math.max(5, damage) : damage);
            parts.put("economy", part(z.apply(Metric.GOLD)));
            parts.put("vision", part(mean(z.apply(Metric.VISION), z.apply(Metric.WARDS))));
            parts.put("objectives", part(mean(z.apply(Metric.OBJECTIVE_DAMAGE),
                    turretsIgnored(z, line.role()) ? null : z.apply(Metric.TURRETS), z.apply(Metric.TAKEDOWNS))));
            parts.put("frontline", part(frontline(z, line.role())));
            out.put(line.slot(), parts);
        }
        return out;
    }

    /**
     * Beim Jungler zählen Turm-Beteiligungen nur, wenn sie den Teilwert heben (Nutzer 17.12.2026): Der Schaden an Türmen
     * steckt schon im Objective-Schaden, und ohne Beteiligung am Turm soll er nicht zur Hälfte wieder verfallen.
     */
    private static boolean turretsIgnored(Function<Metric, Double> z, int role) {
        Double turrets = z.apply(Metric.TURRETS);
        Double damage = z.apply(Metric.OBJECTIVE_DAMAGE);
        return role == JUNGLE && turrets != null && damage != null && turrets < damage;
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

    private static double hundredths(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private static int zero(Integer value) {
        return value == null ? 0 : value;
    }
}
