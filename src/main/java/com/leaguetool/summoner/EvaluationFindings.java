package com.leaguetool.summoner;

import com.leaguetool.model.Role;
import com.leaguetool.summoner.PlayerEvaluation.Game;
import com.leaguetool.summoner.PlayerEvaluation.Metric;
import com.leaguetool.summoner.PlayerEvaluation.Topic;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Belege für die Tipps der Evaluation: wann, wo und unter welchen Umständen der Spieler stirbt, in welchem Zeitfenster ihm CS
 * fehlen, mit welchem Champion es am schlechtesten läuft und welche Spiele das zeigen. Alles gezählt aus seinen Spielen,
 * daneben immer dieselbe Zahl der Gegner. Die Texte dazu stehen in der Oberfläche.
 */
final class EvaluationFindings {

    /** Tode mit höchstens so viel Abstand (Sekunden) zu einem Kill mit Beteiligung des eigenen Teams waren nicht allein. */
    private static final int FIGHT_SECONDS = 15;
    /** So lange nach dem Tod zählt ein Drache, Herold oder Baron des Gegners als Folge. */
    private static final int OBJECTIVE_SECONDS = 60;
    /** x + y auf der Mittellinie zwischen den Basen und halbe Breite des Streifens, der als Fluss gilt. */
    private static final int MIDLINE = 14_870;
    private static final int RIVER = 1_500;
    /** Messpunkte der CS in Minuten. */
    private static final int[] CS_MINUTES = {0, 5, 10, 15, 20};
    private static final int PHASES = 4;

    private static final int MIN_TIMELINES = 5;
    private static final int MIN_CHAMPION_GAMES = 8;
    /** Ein Champion wird nur genannt, wenn er so lange vor dem neuesten Spiel noch gespielt wurde (Millisekunden, 90 Tage). */
    private static final long CURRENT_CHAMPION = 90L * 24 * 60 * 60 * 1000;
    private static final int MIN_DEATHS = 20;
    /**
     * Standardfehler, ab denen ein Muster als Vermutung und als belegt gilt. Hoch, weil rund zehn Muster zugleich geprüft werden: Mit
     * zufällig vertauschten Seiten (59 Spiele, 4000 Läufe) fand sich ab 1,5 in 70 %, ab 2 in 40 % und ab 2,75 in 13 % der Läufe eines.
     */
    private static final double NOTABLE = 2;
    private static final double CLEAR = 2.75;
    private static final int MAX_SHARES = 2;
    private static final int REVIEW_FROM = 30;
    private static final int REVIEWS = 3;
    private static final Set<String> OBJECTIVES = Set.of("RIFTHERALD", "BARON_NASHOR");

    /**
     * Ein Tod aus der Timeline.
     *
     * @param t         Spielzeit in Sekunden
     * @param zone      {@code own}, {@code river}, {@code enemy}; {@code null} ohne Position
     * @param alone     kein Mitspieler war am selben Kampf beteiligt
     * @param objective der Gegner nahm kurz danach Drache, Herold oder Baron
     * @param killer    Position des Gegners mit dem Kill oder {@code null}
     */
    record Death(int t, String zone, boolean alone, boolean objective, String killer) {
    }

    /**
     * Herkunft und Verlauf eines Spiels; ohne Timeline sind {@code deaths} und {@code cs} leer.
     *
     * @param cs CS zu {@link #CS_MINUTES}, {@code null} nach dem Spielende
     */
    record Detail(String id, long at, int champion, int opponent, List<Death> deaths, List<Death> opponentDeaths,
                  List<Integer> cs, List<Integer> opponentCs) {
    }

    /**
     * Ein Beleg. {@code own} und {@code opponent} sind je {@code code}: {@code PHASE} Tode je Spiel im Zeitraum {@code key} (0 bis 3, je
     * 10 Minuten), {@code ZONE}, {@code ALONE}, {@code OBJECTIVE}, {@code KILLER} Anteil an den Toden, {@code SEGMENT} CS im Zeitfenster,
     * {@code FEW_WARDS} Anteil der Spiele mit höchstens einem Control Ward, {@code CHAMPION} Schnitt der Kennzahl mit diesem Champion
     * und was mit ihm üblich wäre.
     *
     * @param count so viele Tode oder Spiele stecken dahinter
     * @param games Spiele, aus denen gezählt wurde
     * @param certainty steht der Spieler hier schlechter da als seine Gegner? {@code clear}, {@code maybe} (Vermutung) oder {@code none}
     */
    record Finding(String code, String key, double own, double opponent, int count, int games, String certainty) {

        private boolean notable() {
            return !"none".equals(certainty);
        }
    }

    /** Ein Spiel zum Nachsehen; {@code deaths} nur beim Thema Tode. */
    record Review(String id, long at, int champion, int opponent, boolean win, double own, double opponentValue, List<Death> deaths) {
    }

    private EvaluationFindings() {
    }

    // ------------------------------------------------------------------ Timeline lesen

    static List<Death> deaths(MatchParticipants.View match, MatchTimeline.View timeline, int side, int slot) {
        Set<Integer> mates = new HashSet<>();
        match.teams().get(side).players().stream().map(MatchParticipants.Player::slot).filter(s -> s != slot).forEach(mates::add);
        boolean blue = "blue".equals(match.teams().get(side).side());
        List<MatchTimeline.Event> kills = timeline.events().stream()
                .filter(e -> e.type() == MatchTimeline.EventType.KILL && e.victim() != null).toList();
        return kills.stream().filter(e -> e.victim() == slot).map(d -> {
            boolean alone = kills.stream().filter(k -> Math.abs(k.t() - d.t()) <= FIGHT_SECONDS)
                    .flatMap(k -> Stream.concat(Stream.of(k.victim()), Stream.concat(Stream.ofNullable(k.killer()), k.assists().stream())))
                    .noneMatch(mates::contains);
            boolean objective = timeline.events().stream().anyMatch(o -> o.type() == MatchTimeline.EventType.MONSTER
                    && o.team() != null && o.team() != (blue ? 100 : 200) && o.detail() != null
                    && (OBJECTIVES.contains(o.detail()) || o.detail().contains("DRAGON"))
                    && o.t() >= d.t() && o.t() - d.t() <= OBJECTIVE_SECONDS);
            String killer = d.killer() == null ? null : match.teams().get(1 - side).players().stream()
                    .filter(p -> p.slot() == d.killer()).map(MatchParticipants.Player::position).findFirst().orElse(null);
            return new Death(d.t(), zone(d, blue), alone, objective, killer);
        }).toList();
    }

    private static String zone(MatchTimeline.Event death, boolean blue) {
        if (death.x() == null || death.y() == null) {
            return null;
        }
        // Die blaue Basis liegt bei (0, 0), die rote gegenüber.
        int forward = (death.x() + death.y() - MIDLINE) * (blue ? 1 : -1);
        return forward > RIVER ? "enemy" : forward < -RIVER ? "own" : "river";
    }

    static List<Integer> cs(MatchTimeline.View timeline, int slot) {
        List<Integer> out = new ArrayList<>();
        timeline.players().stream().filter(p -> p.slot() == slot).findFirst().ifPresent(p -> {
            for (int minute : CS_MINUTES) {
                out.add(PlayerEvaluation.at(timeline, p.cs(), minute));
            }
        });
        return out;
    }

    // ------------------------------------------------------------------ Belege

    /** Belege zu einem Arbeitsbereich, die wichtigsten zuerst. {@code games} sind die Spiele auf einer Position. */
    static List<Finding> of(Topic topic, Metric metric, List<Game> games) {
        List<Finding> out = new ArrayList<>();
        Role role = games.get(0).role();
        List<Detail> timelines = games.stream().filter(Game::timeline).map(Game::detail).toList();
        boolean enough = timelines.size() >= MIN_TIMELINES;
        switch (topic) {
            case SURVIVAL -> {
                if (enough) {
                    addDeaths(out, timelines, role);
                }
            }
            case LANE -> addSegment(out, timelines, role, 1, 3);
            case FARM -> addSegment(out, timelines, role, 3, 4);
            case VISION -> {
                Predicate<Double> few = v -> v <= 1;
                long own = games.stream().map(g -> g.own().get(Metric.CONTROL_WARDS)).filter(Objects::nonNull).filter(few).count();
                long other = games.stream().map(g -> g.opponent().get(Metric.CONTROL_WARDS)).filter(Objects::nonNull).filter(few).count();
                if (own > 0) {
                    double mine = own / (double) games.size();
                    double theirs = other / (double) games.size();
                    out.add(new Finding("FEW_WARDS", "", round(mine), round(theirs), (int) own, games.size(),
                            certainty(excess(mine, theirs, games.size(), games.size()))));
                }
            }
            default -> { }
        }
        addChampion(out, metric, games);
        return out;
    }

    private static void addDeaths(List<Finding> out, List<Detail> games, Role position) {
        List<Death> own = games.stream().flatMap(g -> g.deaths().stream()).toList();
        List<Death> other = games.stream().flatMap(g -> g.opponentDeaths().stream()).toList();
        if (own.isEmpty()) {
            return;
        }
        int[] mine = phases(own);
        int[] theirs = phases(other);
        int worst = 0;
        for (int i = 1; i < PHASES; i++) {
            if (mine[i] - theirs[i] > mine[worst] - theirs[worst]) {
                worst = i;
            }
        }
        int phase = worst;
        out.add(new Finding("PHASE", String.valueOf(worst), round(mine[worst] / (double) games.size()),
                round(theirs[worst] / (double) games.size()), mine[worst], games.size(),
                certainty(deficit(games.stream().mapToDouble(g -> phases(g.opponentDeaths())[phase] - phases(g.deaths())[phase]).toArray(),
                        Metric.DEATHS10.minSpread(position)))));
        if (own.size() < MIN_DEATHS || other.size() < MIN_DEATHS) {
            return;
        }
        List<Finding> shares = new ArrayList<>();
        shares.add(share("ALONE", "", own, other, games.size(), Death::alone));
        shares.add(share("OBJECTIVE", "", own, other, games.size(), Death::objective));
        for (String zone : List.of("own", "river", "enemy")) {
            shares.add(share("ZONE", zone, own, other, games.size(), d -> zone.equals(d.zone())));
        }
        for (Role role : Role.values()) {
            shares.add(share("KILLER", role.name(), own, other, games.size(), d -> role.name().equals(d.killer())));
        }
        shares.stream().filter(Finding::notable)
                .sorted(Comparator.comparingDouble(f -> -excess(f.own(), f.opponent(), own.size(), other.size()))).limit(MAX_SHARES).forEach(out::add);
    }

    private static int[] phases(List<Death> deaths) {
        int[] out = new int[PHASES];
        deaths.forEach(d -> out[Math.min(PHASES - 1, d.t() / 600)]++);
        return out;
    }

    private static Finding share(String code, String key, List<Death> own, List<Death> other, int games, Predicate<Death> test) {
        int count = (int) own.stream().filter(test).count();
        double mine = count / (double) own.size();
        double theirs = other.stream().filter(test).count() / (double) other.size();
        return new Finding(code, key, round(mine), round(theirs), count, games, certainty(excess(mine, theirs, own.size(), other.size())));
    }

    /** Abstand zweier Anteile in Standardfehlern, positiv = der eigene ist höher. */
    private static double excess(double own, double opponent, int ownCount, int opponentCount) {
        double pooled = (own * ownCount + opponent * opponentCount) / (ownCount + opponentCount);
        double error = Math.sqrt(pooled * (1 - pooled) * (1.0 / ownCount + 1.0 / opponentCount));
        return error == 0 ? 0 : (own - opponent) / error;
    }

    /**
     * Rückstand in Standardfehlern aus den Vorsprüngen je Spiel (positiv ist besser).
     *
     * @param minSpread Untergrenze der Streuung: Wenige fast gleiche Spiele täuschen sonst Sicherheit vor
     */
    private static double deficit(double[] gaps, double minSpread) {
        double mean = Arrays.stream(gaps).average().orElse(0);
        double variance = Arrays.stream(gaps).map(g -> (g - mean) * (g - mean)).sum() / Math.max(1, gaps.length - 1);
        return mean >= 0 ? 0 : -mean * Math.sqrt(gaps.length) / Math.max(minSpread, Math.sqrt(variance));
    }

    private static String certainty(double errors) {
        return errors >= CLEAR ? "clear" : errors >= NOTABLE ? "maybe" : "none";
    }

    /** Zeitfenster mit dem größten Rückstand (oder kleinsten Vorsprung) an CS, von Messpunkt {@code from} bis {@code to}. */
    private static void addSegment(List<Finding> out, List<Detail> games, Role role, int from, int to) {
        // Fünf statt zehn Minuten: halbe Varianz.
        double minSpread = Metric.CS10.minSpread(role) / Math.sqrt(2);
        Finding worst = null;
        for (int end = from; end <= to; end++) {
            int until = end;
            List<Detail> known = games.stream().filter(g -> has(g.cs(), until) && has(g.opponentCs(), until)).toList();
            if (known.size() < MIN_TIMELINES) {
                continue;
            }
            double own = known.stream().mapToInt(g -> g.cs().get(until) - g.cs().get(until - 1)).average().orElse(0);
            double other = known.stream().mapToInt(g -> g.opponentCs().get(until) - g.opponentCs().get(until - 1)).average().orElse(0);
            if (worst == null || own - other < worst.own() - worst.opponent()) {
                worst = new Finding("SEGMENT", CS_MINUTES[until - 1] + "–" + CS_MINUTES[until], round(own), round(other), known.size(), known.size(),
                        certainty(deficit(known.stream().mapToDouble(g -> (g.cs().get(until) - g.cs().get(until - 1))
                                - (g.opponentCs().get(until) - g.opponentCs().get(until - 1))).toArray(), minSpread)));
            }
        }
        if (worst != null) {
            out.add(worst);
        }
    }

    private static boolean has(List<Integer> cs, int index) {
        return cs.size() > index && cs.get(index) != null && cs.get(index - 1) != null;
    }

    /** Champion mit dem größten Rückstand bei der Kennzahl; nur, wenn er klar unter dem Gegner und unter dem eigenen Schnitt liegt. */
    private static void addChampion(List<Finding> out, Metric metric, List<Game> games) {
        List<Game> known = games.stream().filter(g -> known(g, metric)).toList();
        double usual = known.stream().mapToDouble(g -> gap(g, metric)).average().orElse(0);
        Map<Integer, List<Game>> champions = known.stream().collect(Collectors.groupingBy(g -> g.detail().champion()));
        if (champions.size() < 2) {
            return;
        }
        Function<List<Game>, Double> average = list -> list.stream().mapToDouble(g -> gap(g, metric)).average().orElse(0);
        long since = known.stream().mapToLong(g -> g.detail().at()).max().orElse(0) - CURRENT_CHAMPION;
        champions.entrySet().stream().filter(e -> e.getValue().size() >= MIN_CHAMPION_GAMES)
                .filter(e -> e.getValue().stream().anyMatch(g -> g.detail().at() >= since))
                .min(Comparator.comparingDouble(e -> average.apply(e.getValue())))
                .filter(e -> average.apply(e.getValue()) < usual && championDeficit(e.getValue(), metric) >= NOTABLE)
                .ifPresent(e -> out.add(new Finding("CHAMPION", String.valueOf(e.getKey()),
                        round(e.getValue().stream().mapToDouble(g -> g.own().get(metric)).average().orElse(0)),
                        round(e.getValue().stream().mapToDouble(g -> g.own().get(metric) - g.lead(metric)).average().orElse(0)),
                        e.getValue().size(), known.size(), certainty(championDeficit(e.getValue(), metric)))));
    }

    private static double championDeficit(List<Game> games, Metric metric) {
        return deficit(games.stream().mapToDouble(g -> gap(g, metric)).toArray(), metric.minSpread(games.get(0).role()));
    }

    /** Die deutlichsten Spiele aus den neuesten; {@code games} beginnt mit dem neuesten. Nur Spiele mit Rückstand. */
    static List<Review> reviews(Topic topic, Metric reason, List<Game> games) {
        // Beim Sterben zählen alle Tode des Spiels, auch wenn die frühen den Ausschlag gaben.
        Metric metric = topic == Topic.SURVIVAL ? Metric.DEATHS : reason;
        return games.stream().limit(REVIEW_FROM).filter(g -> known(g, metric) && gap(g, metric) < 0)
                .sorted(Comparator.comparingDouble(g -> gap(g, metric))).limit(REVIEWS)
                .map(g -> new Review(g.detail().id(), g.detail().at(), g.detail().champion(), g.detail().opponent(), g.win(),
                        round(g.own().get(metric)), round(g.opponent().get(metric)), topic == Topic.SURVIVAL ? g.detail().deaths() : List.of()))
                .toList();
    }

    private static boolean known(Game game, Metric metric) {
        return game.own().containsKey(metric) && game.opponent().containsKey(metric);
    }

    /** Vorsprung ohne den Anteil der Champions in der Einheit der Kennzahl, positiv ist besser. */
    private static double gap(Game game, Metric metric) {
        return metric.better() * game.lead(metric);
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
