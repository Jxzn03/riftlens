package com.leaguetool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.LengthBucket;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftDataset.Stat;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Erwarteter Verlauf einer Lane: Abstand an Gold und Erfahrung je Minute und Level, dazu die Chance in 1-gegen-1-Kämpfen.
 *
 * <p>Lineares Modell mit festen Faktoren ({@code lane-model.json}), geeicht an 150.830 Matches mit Timeline (anonyme
 * Durchschnitte). Je Champion zählen sein Effekt auf der Rolle, seine Winrate und seine Spieldauer-Kurve laut Lolalytics,
 * dazu das Delta des direkten Matchups und, schwach gewichtet, die Champions beider Teams auf den anderen Lanes. Alle Werte stehen in Streuungen eines einzelnen Spiels: {@code 0,3} heißt, der
 * erwartete Vorsprung ist 0,3-mal so groß wie die übliche Schwankung. Auf ungesehenen Matches trafen die daraus
 * berechneten Wahrscheinlichkeiten gut zu (64 % Vorhersage, 65 % eingetreten); ein einzelnes Spiel bleibt offen.
 */
public final class LaneModel {

    /** Abschnitte der Duell-Chance: Level 1–5, 6–8 und 9–11 (geeicht an Solo-Kills bis Minute 15, sagt nichts über das Lategame). */
    public static final int DUEL_PHASES = 3;
    /** Level der Abschnitte von {@link #DUEL_PHASES}, für die Anzeige. */
    public static final List<String> DUEL_LEVELS = List.of("1–5", "6–8", "9–11");
    /** Unter diesem Vorsprung (in Streuungen) gilt eine Lane als ausgeglichen. */
    public static final double EVEN_LEAD = 0.08;
    /** Ab diesem Vorsprung (in Streuungen) liegt eine Seite klar vorne. */
    public static final double CLEAR_LEAD = 0.3;
    /** Ab diesem Abstand zu 50 % ist ein Duell nicht mehr offen. */
    static final double DUEL_EDGE = 0.04;
    /** Die Rollen, die zusammen auf einer Lane stehen. */
    public static final List<Role> BOTLANE = List.of(Role.BOTTOM, Role.UTILITY);
    private static final String RESOURCE = "/com/leaguetool/draft/lane-model.json";
    /** Zeile der Gewichte für das Matchup-Delta. */
    private static final int MATCHUP_FACTOR = 0;
    /** Ab dieser Zeile die Gewichte der {@link #championFeatures}, in deren Reihenfolge. */
    private static final int FIRST_CHAMPION_FACTOR = 1;
    private static final int CHAMPION_FEATURES = 4;
    private static final int FEATURES = FIRST_CHAMPION_FACTOR + CHAMPION_FEATURES;
    /** Dämpfung nach Spielzahl, wie bei der Eichung. */
    private static final double MATCHUP_PRIOR = 700;
    private static final double STRENGTH_PRIOR = 1000;
    private static final double LENGTH_PRIOR = 800;
    /** Unter so vielen Duellen in der Eichung ist der Effekt eines Champions kaum belegt. */
    private static final int THIN_GAMES = 8;

    /**
     * Beitrag eines Champions zum Vorsprung seiner Seite.
     *
     * @param value je Minute 1–14, in Streuungen
     * @param late  Abweichung der Winrate je Spieldauer-Abschnitt von der eigenen des Champions, in Prozentpunkten (aus
     *              seiner Sicht, ohne Vorzeichen der Seite); leer ohne Daten
     * @param thin  kaum Spiele in der Eichung, es zählen fast nur die Lolalytics-Werte
     */
    public record Share(Pick pick, boolean ally, double[] value, List<Double> late, boolean thin) {
    }

    /** Beitrag eines direkten Matchups; zählt nur, wenn beide Champions beteiligt sind. */
    public record PairShare(Pick ally, Pick enemy, double[] value) {
    }

    /**
     * @param levelMinutes übliche Minute je Level ab Level 1 (Index 0)
     * @param spread       übliche Schwankung des Vorsprungs je Minute 1–14, in Gold (XP mit 0,6 umgerechnet)
     * @param others       Beitrag der schon feststehenden Champions auf den anderen Lanes je Minute, in Streuungen; im
     *                     2 gegen 2 immer 0, dort half er in der Messung nicht belegt
     */
    public record Curve(List<Double> levelMinutes, List<Integer> spread, List<Share> shares, List<PairShare> pairs, double[] others) {

        /** Erwarteter Vorsprung der eigenen Seite je Minute, in Streuungen. */
        public double[] total() {
            double[] sum = others.clone();
            for (Share s : shares) {
                add(sum, s.value(), 1);
            }
            for (PairShare p : pairs) {
                add(sum, p.value(), 1);
            }
            return sum;
        }

        /**
         * Vorteil der eigenen Seite je Spieldauer-Abschnitt in Prozentpunkten, gemittelt über die Duelle; leer, wenn
         * Daten eines Champions fehlen.
         */
        public List<Double> late() {
            if (shares.stream().anyMatch(s -> s.late().isEmpty())) {
                return List.of();
            }
            return IntStream.range(0, shares.get(0).late().size())
                    .mapToObj(i -> shares.stream().mapToDouble(s -> (s.ally() ? 1 : -1) * s.late().get(i)).sum() / pairs.size()).toList();
        }
    }

    /**
     * @param duel Chance der eigenen Seite, ein 1 gegen 1 zu gewinnen, je Abschnitt ({@link #DUEL_PHASES})
     */
    public record Lane(Role role, Pick ally, Pick enemy, Curve curve, double[] duel) {
    }

    private record RoleModel(List<Double> levelMinutes, List<Integer> spread, double[][] factors, Map<Integer, double[]> champions,
                             Map<Integer, Integer> games, Map<Role, Map<Integer, double[]>> others) {
    }

    private static final class Holder {
        static final LaneModel INSTANCE = load();
    }

    private final Map<Role, RoleModel> roles = new EnumMap<>(Role.class);
    private final Map<Role, RoleModel> botlane = new EnumMap<>(Role.class);
    private final double[] duelFactors;
    private final Map<Role, Map<Integer, double[]>> duelChampions = new EnumMap<>(Role.class);

    private LaneModel(JsonNode root) {
        for (Role role : Role.values()) {
            JsonNode node = root.path("roles").path(role.name());
            Map<Integer, double[]> champions = new HashMap<>();
            Map<Integer, Integer> games = new HashMap<>();
            node.path("champions").fields().forEachRemaining(e -> {
                double[] row = numbers(e.getValue());
                games.put(Integer.valueOf(e.getKey()), (int) row[0]);
                champions.put(Integer.valueOf(e.getKey()), Arrays.copyOfRange(row, 1, row.length));
            });
            Map<Role, Map<Integer, double[]>> others = new EnumMap<>(Role.class);
            for (Role other : Role.values()) {
                others.put(other, champions(node.path("others").path(other.name())));
            }
            roles.put(role, new RoleModel(doubles(node.path("levelMinutes")), ints(node.path("spread")),
                    table(node.path("factors")), champions, games, others));
            duelChampions.put(role, champions(root.path("duel").path("champions").path(role.name())));
        }
        JsonNode duo = root.path("botlane");
        for (Role role : BOTLANE) {
            botlane.put(role, new RoleModel(roles.get(Role.BOTTOM).levelMinutes(), ints(duo.path("spread")),
                    table(duo.path("factors").path(role.name())), champions(duo.path("champions").path(role.name())),
                    roles.get(role).games(), Map.of()));
        }
        duelFactors = numbers(root.path("duel").path("factors"));
    }

    public static LaneModel instance() {
        return Holder.INSTANCE;
    }

    private static LaneModel load() {
        try (InputStream in = LaneModel.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException(RESOURCE + " fehlt");
            }
            return new LaneModel(Json.MAPPER.readTree(in));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Verlauf des direkten Duells auf einer Rolle. Die übrigen Champions beider Teams zählen mit, soweit sie feststehen;
     * fehlende gelten als durchschnittlich.
     */
    public Lane lane(Role role, Map<Role, Integer> allies, Map<Role, Integer> enemies, DraftDataset data, Map<Pick, LolalyticsBuild> builds) {
        RoleModel model = roles.get(role);
        Pick ally = new Pick(allies.get(role), role);
        Pick enemy = new Pick(enemies.get(role), role);
        double[] others = new double[model.spread().size()];
        addOthers(others, model, role, allies, 1);
        addOthers(others, model, role, enemies, -1);
        Curve curve = new Curve(model.levelMinutes(), model.spread(),
                List.of(share(model, ally, true, data, builds), share(model, enemy, false, data, builds)),
                List.of(pair(model, ally, enemy, builds)), others);
        return new Lane(role, ally, enemy, curve, duel(ally, enemy, data, builds));
    }

    /**
     * Gemeinsamer Verlauf der Botlane. Die Beiträge der Champions sind getrennt, damit die Anzeige einzelne weglassen
     * kann: An ihrer Stelle steht dann ein durchschnittlicher Champion.
     */
    public Curve botlane(Map<Role, Integer> allies, Map<Role, Integer> enemies, DraftDataset data, Map<Pick, LolalyticsBuild> builds) {
        List<Share> shares = new ArrayList<>();
        List<PairShare> pairs = new ArrayList<>();
        for (Role role : BOTLANE) {
            RoleModel model = botlane.get(role);
            Pick ally = new Pick(allies.get(role), role);
            Pick enemy = new Pick(enemies.get(role), role);
            shares.add(share(model, ally, true, data, builds));
            shares.add(share(model, enemy, false, data, builds));
            pairs.add(pair(model, ally, enemy, builds));
        }
        RoleModel model = botlane.get(Role.BOTTOM);
        return new Curve(model.levelMinutes(), model.spread(), List.copyOf(shares), List.copyOf(pairs), new double[model.spread().size()]);
    }

    // ------------------------------------------------------------------ Beiträge

    private static Share share(RoleModel model, Pick pick, boolean ally, DraftDataset data, Map<Pick, LolalyticsBuild> builds) {
        double side = ally ? 1 : -1;
        double[] value = new double[model.spread().size()];
        add(value, model.champions().getOrDefault(pick.champion(), new double[value.length]), side);
        double[] features = championFeatures(pick, data, builds);
        for (int f = 0; f < features.length; f++) {
            add(value, model.factors()[FIRST_CHAMPION_FACTOR + f], side * features[f]);
        }
        return new Share(pick, ally, value, late(builds.get(pick)), model.games().getOrDefault(pick.champion(), 0) < THIN_GAMES);
    }

    private static void addOthers(double[] target, RoleModel model, Role lane, Map<Role, Integer> team, double side) {
        team.forEach((role, champion) -> {
            double[] effect = role == lane ? null : model.others().get(role).get(champion);
            if (effect != null) {
                add(target, effect, side);
            }
        });
    }

    private static PairShare pair(RoleModel model, Pick ally, Pick enemy, Map<Pick, LolalyticsBuild> builds) {
        double[] value = new double[model.spread().size()];
        add(value, model.factors()[MATCHUP_FACTOR], matchupDelta(ally, enemy, builds));
        return new PairShare(ally, enemy, value);
    }

    private double[] duel(Pick ally, Pick enemy, DraftDataset data, Map<Pick, LolalyticsBuild> builds) {
        double common = duelFactors[MATCHUP_FACTOR] * matchupDelta(ally, enemy, builds);
        double[] mine = championFeatures(ally, data, builds);
        double[] theirs = championFeatures(enemy, data, builds);
        for (int f = 0; f < mine.length; f++) {
            common += duelFactors[FIRST_CHAMPION_FACTOR + f] * (mine[f] - theirs[f]);
        }
        Map<Integer, double[]> champions = duelChampions.get(ally.role());
        double[] none = new double[DUEL_PHASES];
        double[] out = new double[DUEL_PHASES];
        for (int i = 0; i < DUEL_PHASES; i++) {
            double logit = common + champions.getOrDefault(ally.champion(), none)[i] - champions.getOrDefault(enemy.champion(), none)[i];
            out[i] = 1 / (1 + Math.exp(-logit));
        }
        return out;
    }

    /** Winrate-Vorsprung und Spieldauer-Kurve (unter 20, 20–25 und ab 35 Minuten), in Prozentpunkten. */
    private static double[] championFeatures(Pick pick, DraftDataset data, Map<Pick, LolalyticsBuild> builds) {
        Stat stat = data.full(pick);
        double strength = stat.games() > 0
                ? (stat.wins() / stat.games() - data.fullAverage()) * 100 * stat.games() / (stat.games() + STRENGTH_PRIOR) : 0;
        LolalyticsBuild build = builds.get(pick);
        return new double[]{strength, length(build, 0, 1), length(build, 2), length(build, 5, 6)};
    }

    /** Delta des Matchups aus Sicht von {@code ally}, gemittelt über beide Seiten, soweit geladen. */
    private static double matchupDelta(Pick ally, Pick enemy, Map<Pick, LolalyticsBuild> builds) {
        Double mine = delta(ally, enemy, builds);
        Double theirs = delta(enemy, ally, builds);
        return mine == null ? (theirs == null ? 0 : -theirs) : theirs == null ? mine : (mine - theirs) / 2;
    }

    private static Double delta(Pick source, Pick opponent, Map<Pick, LolalyticsBuild> builds) {
        LolalyticsBuild build = builds.get(source);
        if (build == null) {
            return null;
        }
        LolalyticsPairs.Stat stat = build.matchups().byLane().getOrDefault(LolalyticsClient.lane(opponent.role()), Map.of())
                .get(opponent.champion());
        return stat == null || stat.delta2() == null ? null
                : stat.delta2() * 100 * stat.games() / (stat.games() + MATCHUP_PRIOR);
    }

    /** Gedämpfte Abweichung der Winrate in diesen Spieldauer-Abschnitten von der des Champions, in Prozentpunkten. */
    private static double length(LolalyticsBuild build, int... buckets) {
        if (build == null || LengthBucket.startMinutes(build.gameLength().size()) == null) {
            return 0;
        }
        double games = build.gameLength().stream().mapToInt(LengthBucket::games).sum();
        if (games == 0) {
            return 0;
        }
        double base = build.gameLength().stream().mapToInt(LengthBucket::wins).sum() / games;
        double wins = 0;
        double count = 0;
        for (int i : buckets) {
            wins += build.gameLength().get(i).wins();
            count += build.gameLength().get(i).games();
        }
        return ((wins + base * LENGTH_PRIOR) / (count + LENGTH_PRIOR) - base) * 100;
    }

    /** Wie {@link Share#late}. */
    private static List<Double> late(LolalyticsBuild build) {
        if (build == null || LengthBucket.startMinutes(build.gameLength().size()) == null) {
            return List.of();
        }
        return IntStream.range(0, build.gameLength().size()).mapToObj(i -> length(build, i)).toList();
    }

    // ------------------------------------------------------------------ Einlesen

    private static void add(double[] target, double[] values, double factor) {
        for (int i = 0; i < target.length; i++) {
            target[i] += values[i] * factor;
        }
    }

    private static Map<Integer, double[]> champions(JsonNode node) {
        Map<Integer, double[]> out = new HashMap<>();
        node.fields().forEachRemaining(e -> out.put(Integer.valueOf(e.getKey()), numbers(e.getValue())));
        return out;
    }

    private static double[][] table(JsonNode node) {
        double[][] out = new double[FEATURES][];
        for (int i = 0; i < FEATURES; i++) {
            out[i] = numbers(node.get(i));
        }
        return out;
    }

    private static double[] numbers(JsonNode array) {
        double[] out = new double[array.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = array.get(i).asDouble();
        }
        return out;
    }

    private static List<Double> doubles(JsonNode array) {
        return Arrays.stream(numbers(array)).boxed().toList();
    }

    private static List<Integer> ints(JsonNode array) {
        return Arrays.stream(numbers(array)).mapToObj(v -> (int) v).toList();
    }
}
