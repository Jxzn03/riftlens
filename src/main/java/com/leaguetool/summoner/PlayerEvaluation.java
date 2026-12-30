package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.model.Role;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * Evaluation eines Spielers: woran er am besten arbeitet. Maßstab ist sein direkter Gegner auf derselben Position im
 * selben Spiel, also gleiche Rolle, gleiche Lobby, gleiche Spieldauer. Einen Vergleich mit einem Rang gibt es bewusst nicht,
 * ebenso keine Gesamtnote. Regeln, Messung und Grenzen: {@code docs/summoner-evaluation.md}.
 *
 * <p>Rangfolge je Kennzahl: mittlerer Abstand zum Gegner in typischen Streuungen, bei wenigen Spielen zur Null hin
 * gekürzt, mal Hebel. Der Hebel ist gemessen am Stand bei Minute 10, 15 oder 20 gegen das spätere Ergebnis: Am
 * Spielende gemessen verrieten Türme, Gold und Kills vor allem, wer gewonnen hat.
 */
public final class PlayerEvaluation {

    /** Ab so vielen Spielen auf einer Position gibt es eine Auswertung, ebenso je Kennzahl ein Urteil. */
    public static final int MIN_GAMES = 10;
    /** Abstand in Standardfehlern, ab dem er als belegt gilt; streng, weil viele Kennzahlen gleichzeitig geprüft werden. */
    private static final double CLEAR = 2.5;
    private static final double TENDENCY = 1.96;
    /** Untergrenze der eigenen Streuung als Anteil der typischen: Wenige fast gleiche Spiele täuschen sonst Sicherheit vor. */
    private static final double MIN_SPREAD = 0.5;
    /** Alle gespeicherten Spiele zählen, auch alte: Eine Schwäche muss deshalb in den letzten Spielen noch da sein; geprüft ab {@link #CHECK_FROM} Spielen. */
    private static final int LATEST_GAMES = 30;
    private static final int CHECK_FROM = 45;
    private static final int SWIFTPLAY_QUEUE = 480;
    /** So viele Standardfehler vor dem Üblichen in den letzten Spielen: Die Schwäche gilt als aufgeholt. */
    private static final double GONE = 1;

    /** Arbeitsbereich; je Bereich gibt es höchstens eine Empfehlung. */
    public enum Topic {
        SURVIVAL, LANE, FARM, DAMAGE, VISION, OBJECTIVES
    }

    /**
     * Kennzahlen; die mit {@link #topic} können eine Empfehlung auslösen, die übrigen stehen nur in der Tabelle.
     * {@code better}: 1 = mehr ist besser, -1 = weniger, 0 = keins von beiden (hängt am Champion). {@code half}: nach so
     * vielen Spielen ist die Hälfte des gemessenen Abstands echt und nicht Zufall. {@code spread}: typische Streuung des
     * Abstands zum Gegner je Rolle. {@code lever}: so viele Prozentpunkte öfter gewinnt, wer eine Streuung vorn liegt;
     * 0 = für diese Rolle keine Empfehlung. Gemessen am 28.12.2026 an 38.799 Ranked-Spielen, champion-bereinigt und gemeinsam mit
     * den Werten, die gleichzeitig oder früher feststanden; {@code half} an 36 Spielern.
     */
    enum Metric {
        DEATHS(Topic.SURVIVAL, -1, 12, of(4.37, 4.36, 4.23, 4.16, 4.36), of(7.4, 15.5, 10.8, 5.8, 11)),
        /** Tode vor Minute 10. */
        DEATHS10(Topic.SURVIVAL, -1, 28, of(1.98, 1.49, 1.71, 1.75, 1.77), of(7.5, 11.7, 9.7, 8.6, 10.8)),
        /** Anteil der Spielzeit tot. */
        DEAD_SHARE(-1, of(0.0769, 0.0774, 0.075, 0.0654, 0.0614)),
        /** Tode, bei denen kein Mitspieler am selben Kampf beteiligt war. */
        ISOLATED(-1, of(2.46, 1.78, 2.19, 1.82, 1.71)),
        /** Tode, die dem Gegner Shutdown-Gold brachten. */
        SHUTDOWN(-1, of(1.78, 1.97, 1.96, 2.02, 1.38)),
        /** Beim ADC endet Riots Zählung schon bei Minute 9 ({@link #earlyMinutes}). */
        CS10(Topic.LANE, 1, 14, of(20.6, 14, 16.9, 16.9, 6.7), of(4.2, 6.2, 4.5, 6.6, 0)),
        XP15(Topic.LANE, 1, 6, of(1910, 1320, 1340, 1050, 822), of(14.3, 21.7, 17.7, 19.8, 11.2)),
        GOLD10(1, of(976, 848, 875, 1010, 584)),
        GOLD15(1, of(1790, 1400, 1530, 1820, 909)),
        KILLS10(1, of(2.03, 2.16, 2.12, 2.49, 1.48)),
        /** Mit Beteiligungen, deshalb mehr als eigene Platten; seit Saison 2026 gibt es an allen Türmen welche. */
        PLATES(1, of(10.4, 7.27, 9.56, 10.3, 8.53)),
        /** CS pro Minute nach Minute 10. */
        CS_LATE(Topic.FARM, 1, 10, of(2.22, 2.73, 2.09, 2.12, 0.926), of(2.3, 10.7, 0, 2.8, 0)),
        GOLD_MINUTE(1, of(126, 125, 119, 147, 69.5)),
        DAMAGE_MINUTE(Topic.DAMAGE, 1, 8, of(425, 381, 442, 492, 285), of(1.6, 4.6, 5.6, 3.9, 0)),
        DAMAGE_SHARE(1, of(0.101, 0.0882, 0.0991, 0.107, 0.0714)),
        KILLS(1, of(5.83, 6.53, 6.72, 7.36, 3.48)),
        ASSISTS(1, of(5.09, 6.37, 5.66, 5.53, 10)),
        /** Ohne Empfehlung: Der Hebel ist in keiner Rolle größer als 2 Prozentpunkte. */
        PARTICIPATION(1, of(0.21, 0.202, 0.208, 0.219, 0.197)),
        SOLO_KILLS(1, of(3.54, 2.11, 3.14, 1.65, 0.907)),
        TANK(0, of(1020, 872, 733, 405, 802)),
        HEAL(0, of(40, 70.1, 37.5, 27.5, 282)),
        CONTROL(0, of(20.7, 37, 22.8, 19.1, 22)),
        VISION_MINUTE(Topic.VISION, 1, 7, of(0.333, 0.455, 0.352, 0.348, 0.71), of(1.7, 0, 2.2, 0, 2.5)),
        CONTROL_WARDS(Topic.VISION, 1, 2, of(1.73, 3.48, 2.21, 1.87, 6.64), of(0, 0, 0, 0, 1)),
        WARDS_PLACED(1, of(3.8, 6.28, 4.9, 3.57, 10.3)),
        WARDS_KILLED(1, of(2.3, 4.17, 2.73, 3.29, 4.88)),
        OBJECTIVE_DAMAGE(Topic.OBJECTIVES, 1, 20, of(427, 1080, 373, 558, 153), of(14.5, 15.8, 17.2, 26.5, 0)),
        TURRET_DAMAGE(1, of(332, 152, 279, 310, 95.3)),
        TURRETS(1, of(3.3, 2.68, 3.08, 3.6, 3.2)),
        /** Anteil des Teams an Drachen, Herolden und Grubs, nur beim Jungler. */
        MONSTERS(1, of(0.565, 0.565, 0.565, 0.565, 0.565));

        private final Topic topic;
        private final int better;
        private final double half;
        private final double[] spread;
        private final double[] lever;

        Metric(Topic topic, int better, double half, double[] spread, double[] lever) {
            this.topic = topic;
            this.better = better;
            this.half = half;
            this.spread = spread;
            this.lever = lever;
        }

        Metric(int better, double[] spread) {
            this(null, better, 0, spread, null);
        }

        private static double[] of(double... values) {
            return values;
        }

        int better() {
            return better;
        }

        /** Kleinste Streuung des Abstands in der Einheit der Kennzahl, mit der gerechnet wird ({@link #MIN_SPREAD}). */
        double minSpread(Role role) {
            return MIN_SPREAD * spread[role.ordinal()];
        }

        private double lever(Role role) {
            return lever == null ? 0 : lever[role.ordinal()];
        }
    }

    /** Ein Spiel: die Kennzahlen des Spielers und seines Gegners; was Riot nicht liefert, fehlt. */
    public record Game(Role role, boolean win, boolean timeline, Map<Metric, Double> own, Map<Metric, Double> opponent,
                       EvaluationFindings.Detail detail) {

        public int champion() {
            return detail.champion();
        }

        /** Vorsprung auf den Gegner in der Einheit der Kennzahl ohne den Anteil, der an den beiden Champions liegt. */
        double lead(Metric metric) {
            return own.get(metric) - opponent.get(metric)
                    - ChampionEffects.shift(role, metric, detail.champion(), detail.opponent()) * metric.spread[role.ordinal()];
        }
    }

    /**
     * @param own      Schnitt des Spielers, {@code opponent} der seiner Gegner in denselben Spielen
     * @param wins     Schnitt des Spielers in Siegen, {@code losses} in Niederlagen; {@code null} ohne solche Spiele
     * @param gap      mittlerer Abstand in typischen Streuungen, positiv = mehr als der Gegner
     * @param better   1 mehr ist besser, -1 weniger, 0 keins von beiden
     * @param verdict  {@code weak}, {@code tendency}, {@code even}, {@code good}, {@code strong}; {@code null} ohne Urteil
     * @param impact   geschätzter Unterschied in Prozentpunkten Siegquote, negativ = kostet; {@code null} ohne Hebel
     * @param expected so viel wäre mit den gespielten Champions gegen diese Gegner üblich; daran misst sich {@code gap}
     */
    public record Value(String metric, int games, double own, double opponent, double expected, Double wins, Double losses, double gap,
                        int better, String verdict, Double impact) {
    }

    /**
     * Arbeitsbereich mit der Kennzahl, die darin am meisten kostet (oder am wenigsten bringt).
     *
     * @param latest         Schnitt der letzten {@value #LATEST_GAMES} Spiele, {@code latestExpected} was üblich wäre; {@code null} bei zu wenigen Spielen
     * @param state          Schwäche in den letzten Spielen: {@code open} besteht weiter, {@code maybe} höchstens noch halb so groß,
     *                       {@code gone} der Spieler liegt dort erkennbar vorn
     * @param findings       was genau dahintersteckt
     * @param reviews        Spiele zum Nachsehen
     */
    public record Focus(String topic, String metric, String verdict, double impact, Double latest, Double latestExpected, String state,
                        List<EvaluationFindings.Finding> findings, List<EvaluationFindings.Review> reviews) {
    }

    /**
     * @param timelines Spiele mit gespeicherter Timeline (für Werte bis Minute 15 und Tode allein)
     * @param focus     Arbeitsbereiche, die teuersten zuerst; leer unter {@link #MIN_GAMES} Spielen
     * @param values    alle Kennzahlen mit mindestens einem Spiel
     */
    public record RoleResult(String role, String label, int games, int wins, int timelines, List<Focus> focus,
                             List<Value> values) {
    }

    private PlayerEvaluation() {
    }

    // ------------------------------------------------------------------ Spiel lesen

    /** Warum ein gespeichertes Spiel nicht zählt. */
    public enum Skipped {
        /** Modus ohne feste Positionen, z. B. ARAM, Arena, URF, Custom Games. */
        NO_LANES,
        SWIFTPLAY,
        /** Altes Cache-Format oder nur in der Historie: ohne CS, Objectives und weitere Werte. */
        INCOMPLETE,
        REMAKE,
        /** AFK, KI oder kein eindeutiger Gegner auf der Position. */
        NO_OPPONENT;

        /** Grund allein nach der Queue, für Spiele ohne gespeicherte Teilnehmer. */
        public static Skipped byQueue(int queue) {
            return queue == SWIFTPLAY_QUEUE ? SWIFTPLAY : OwnMatchups.RIFT_QUEUES.contains(queue) ? INCOMPLETE : NO_LANES;
        }
    }

    /** Genau eins von beiden ist gesetzt. */
    public record Read(Game game, Skipped skipped) {
    }

    /** Liest ein gespeichertes Spiel oder nennt den Grund, warum es nicht zählt; leer ohne den Spieler und beim Übungstool. */
    public static Optional<Read> read(FileCache cache, String id, JsonNode stored, String puuid) {
        boolean present = StreamSupport.stream(stored.path("players").spliterator(), false).anyMatch(p -> puuid.equals(p.path("puuid").asText()));
        if (!present || MatchRow.isExcluded(stored.path("queueId").asInt())) {
            return Optional.empty();
        }
        Skipped skipped = skipped(stored);
        return Optional.of(skipped != null ? new Read(null, skipped)
                : game(cache, id, stored, puuid).map(g -> new Read(g, null)).orElse(new Read(null, Skipped.NO_OPPONENT)));
    }

    private static Skipped skipped(JsonNode stored) {
        Skipped byQueue = Skipped.byQueue(stored.path("queueId").asInt());
        return byQueue != Skipped.INCOMPLETE ? byQueue
                : stored.path("remake").asBoolean(false) || stored.path("gameDuration").asLong() < MatchRow.MIN_DURATION_SEC ? Skipped.REMAKE
                : MatchParticipants.isDetailed(stored) ? null : Skipped.INCOMPLETE;
    }

    /**
     * Liest ein gespeichertes Spiel. Leer bei Modi ohne feste Positionen, Swiftplay, Remakes, Abbrüchen, ohne erweiterte Werte,
     * ohne Gegner auf der Position und wenn einer der beiden AFK oder ein KI-Spieler war.
     *
     * @param puuid Konto, aus dessen Sicht verglichen wird
     */
    static Optional<Game> game(FileCache cache, String id, JsonNode stored, String puuid) {
        if (skipped(stored) != null) {
            return Optional.empty();
        }
        MatchParticipants.View view = MatchParticipants.view(id, stored, Set.of(puuid), Set.of());
        if (!MatchRating.hasLanes(view)) {
            return Optional.empty();
        }
        for (int side = 0; side < 2; side++) {
            for (MatchParticipants.Player player : view.teams().get(side).players()) {
                Optional<Role> role = Role.fromTeamPosition(player.position());
                if (!player.self() || player.afk() || role.isEmpty()) {
                    continue;
                }
                List<MatchParticipants.Player> others = view.teams().get(1 - side).players().stream()
                        .filter(p -> p.position().equals(player.position())).toList();
                if (others.size() != 1 || others.get(0).afk() || others.get(0).bot()) {
                    return Optional.empty();
                }
                Optional<MatchTimeline.View> timeline = MatchTimeline.read(cache, id);
                boolean win = view.teams().get(side).win();
                int own = side;
                int other = others.get(0).slot();
                EvaluationFindings.Detail detail = new EvaluationFindings.Detail(id, stored.path("gameEndTimestamp").asLong(), player.championKey(),
                        others.get(0).championKey(),
                        timeline.map(t -> EvaluationFindings.deaths(view, t, own, player.slot())).orElse(List.of()),
                        timeline.map(t -> EvaluationFindings.deaths(view, t, 1 - own, other)).orElse(List.of()),
                        timeline.map(t -> EvaluationFindings.cs(t, player.slot())).orElse(List.of()),
                        timeline.map(t -> EvaluationFindings.cs(t, other)).orElse(List.of()));
                return Optional.of(new Game(role.get(), win, timeline.isPresent(),
                        values(view, stored, side, player, role.get(), timeline, detail.deaths()),
                        values(view, stored, 1 - side, others.get(0), role.get(), timeline, detail.opponentDeaths()), detail));
            }
        }
        return Optional.empty();
    }

    private static Map<Metric, Double> values(MatchParticipants.View view, JsonNode stored, int side,
                                              MatchParticipants.Player p, Role role, Optional<MatchTimeline.View> timeline,
                                              List<EvaluationFindings.Death> deaths) {
        Map<Metric, Double> out = new EnumMap<>(Metric.class);
        MatchParticipants.Team team = view.teams().get(side);
        MatchParticipants.Advanced a = p.adv();
        double seconds = view.durationSec();
        double minutes = seconds / 60;
        put(out, Metric.DEATHS, p.deaths(), 1);
        put(out, Metric.DEAD_SHARE, a.deadTime(), seconds);
        put(out, Metric.CS10, a.csAt10(), 1);
        if (a.csAt10() != null && minutes > 11) {
            put(out, Metric.CS_LATE, p.cs() - a.csAt10(), minutes - earlyMinutes(role));
        }
        put(out, Metric.PLATES, a.plates(), 1);
        put(out, Metric.GOLD_MINUTE, p.gold(), minutes);
        put(out, Metric.DAMAGE_MINUTE, p.damage(), minutes);
        put(out, Metric.DAMAGE_SHARE, a.damageShare(), 1);
        put(out, Metric.KILLS, p.kills(), 1);
        put(out, Metric.ASSISTS, p.assists(), 1);
        if (team.kills() > 0) {
            put(out, Metric.PARTICIPATION, Math.min(1, (p.kills() + p.assists()) / (double) team.kills()), 1);
        }
        put(out, Metric.SOLO_KILLS, a.soloKills(), 1);
        put(out, Metric.TANK, a.mitigated() == null ? null : p.taken() + a.mitigated(), minutes);
        if (a.healTeam() != null || a.shieldTeam() != null) {
            put(out, Metric.HEAL, zero(a.healTeam()) + zero(a.shieldTeam()), minutes);
        }
        put(out, Metric.CONTROL, a.ccTime(), 1);
        put(out, Metric.VISION_MINUTE, p.vision(), minutes);
        put(out, Metric.CONTROL_WARDS, p.controlWards(), 1);
        put(out, Metric.WARDS_PLACED, p.wardsPlaced(), 1);
        put(out, Metric.WARDS_KILLED, p.wardsKilled(), 1);
        put(out, Metric.OBJECTIVE_DAMAGE, a.damageObjectives(), minutes);
        put(out, Metric.TURRET_DAMAGE, a.damageTurrets(), minutes);
        put(out, Metric.TURRETS, a.turretTakedowns(), 1);
        if (role == Role.JUNGLE) {
            double own = monsters(team);
            double all = own + monsters(view.teams().get(1 - side));
            put(out, Metric.MONSTERS, all == 0 ? null : own / all, 1);
        }
        // Die Zeitpunkte bleiben bei den Teilnehmern, auch wenn die Timeline aus dem Cache gefallen ist.
        JsonNode moments = stored.path("players").path(p.slot()).path("moments");
        if (moments.isObject()) {
            put(out, Metric.DEATHS10, moments.path("deaths10").asInt(), 1);
            put(out, Metric.KILLS10, moments.path("kills10").asInt(), 1);
        }
        timeline.ifPresent(t -> addTimeline(out, t, p.slot(), deaths));
        return out;
    }

    /**
     * So viele Minuten umfasst {@code laneMinionsFirst10Minutes}. Beim ADC zählt Riot kürzer: An 1400 Spielern lag der Wert im Schnitt
     * 9,7 unter dem Stand der Timeline bei Minute 10 und 1,2 über dem bei Minute 9, in den anderen Rollen genau bei Minute 10.
     */
    private static int earlyMinutes(Role role) {
        return role == Role.BOTTOM ? 9 : 10;
    }

    private static void addTimeline(Map<Metric, Double> out, MatchTimeline.View timeline, int slot, List<EvaluationFindings.Death> deaths) {
        timeline.players().stream().filter(s -> s.slot() == slot).findFirst().ifPresent(series -> {
            put(out, Metric.GOLD10, at(timeline, series.gold(), 10), 1);
            put(out, Metric.GOLD15, at(timeline, series.gold(), 15), 1);
            put(out, Metric.XP15, at(timeline, series.xp(), 15), 1);
        });
        put(out, Metric.ISOLATED, (int) deaths.stream().filter(EvaluationFindings.Death::alone).count(), 1);
        List<MatchTimeline.Event> kills = timeline.events().stream().filter(e -> e.type() == MatchTimeline.EventType.KILL).toList();
        if (kills.stream().allMatch(k -> k.shutdown() != null)) {
            put(out, Metric.SHUTDOWN, (int) kills.stream().filter(k -> Integer.valueOf(slot).equals(k.victim()) && k.shutdown() > 0).count(), 1);
        }
        out.computeIfAbsent(Metric.DEATHS10, m -> (double) deaths.stream().filter(d -> d.t() < 600).count());
        out.computeIfAbsent(Metric.KILLS10, m -> (double) kills.stream()
                .filter(k -> k.t() < 600 && Integer.valueOf(slot).equals(k.killer())).count());
    }

    /** Wert zur vollen Minute; {@code null}, wenn das Spiel vorher endete. Riot misst jede Minute, mit etwas Versatz. */
    static Integer at(MatchTimeline.View timeline, List<Integer> series, int minute) {
        for (int i = 0; i < Math.min(series.size(), timeline.times().size()); i++) {
            if (Math.abs(timeline.times().get(i) - minute * 60) <= 20) {
                return series.get(i);
            }
        }
        return null;
    }

    private static double monsters(MatchParticipants.Team team) {
        Map<String, Integer> o = team.objectives();
        return o.getOrDefault("dragon", 0) + o.getOrDefault("riftHerald", 0) + o.getOrDefault("horde", 0) / 3.0;
    }

    private static void put(Map<Metric, Double> values, Metric metric, Number value, double divisor) {
        if (value != null && divisor > 0) {
            values.put(metric, value.doubleValue() / divisor);
        }
    }

    private static int zero(Integer value) {
        return value == null ? 0 : value;
    }

    // ------------------------------------------------------------------ Auswerten

    /** Bilanz mit einem Champion auf einer Position. */
    public record ChampionGames(int key, String role, int games, int wins) {
    }

    /** Champions je Position, die meistgespielten zuerst. */
    public static List<ChampionGames> champions(List<Game> games) {
        return games.stream().collect(Collectors.groupingBy(g -> Map.entry(g.detail().champion(), g.role()))).entrySet().stream()
                .map(e -> new ChampionGames(e.getKey().getKey(), e.getKey().getValue().name(), e.getValue().size(),
                        (int) e.getValue().stream().filter(Game::win).count()))
                .sorted(Comparator.comparingInt((ChampionGames c) -> -c.games()).thenComparingInt(ChampionGames::key)
                        .thenComparing(ChampionGames::role)).toList();
    }

    /** Ergebnis je Position, die meistgespielte zuerst. */
    public static List<RoleResult> evaluate(List<Game> games) {
        Map<Role, List<Game>> roles = new EnumMap<>(Role.class);
        games.forEach(g -> roles.computeIfAbsent(g.role(), r -> new ArrayList<>()).add(g));
        return roles.entrySet().stream().map(e -> evaluate(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt((RoleResult r) -> -r.games())).toList();
    }

    private static RoleResult evaluate(Role role, List<Game> all) {
        List<Game> games = all.stream().sorted(Comparator.comparingLong((Game g) -> -g.detail().at())).toList();
        List<Value> values = new ArrayList<>();
        Map<Topic, Focus> focus = new EnumMap<>(Topic.class);
        for (Metric metric : Metric.values()) {
            List<Game> known = games.stream().filter(g -> g.own().containsKey(metric) && g.opponent().containsKey(metric)).toList();
            if (known.isEmpty()) {
                continue;
            }
            Value value = value(role, metric, known);
            values.add(value);
            if (value.impact() != null && value.verdict() != null) {
                focus.merge(metric.topic, focus(role, metric, value, known),
                        (a, b) -> PRIORITY.compare(b, a) < 0 ? b : a);
            }
        }
        focus.replaceAll((topic, f) -> new Focus(f.topic(), f.metric(), f.verdict(), f.impact(), f.latest(), f.latestExpected(), f.state(),
                EvaluationFindings.of(topic, Metric.valueOf(f.metric()), games), EvaluationFindings.reviews(topic, Metric.valueOf(f.metric()), games)));
        return new RoleResult(role.name(), role.label(), games.size(), (int) games.stream().filter(Game::win).count(),
                (int) games.stream().filter(Game::timeline).count(),
                focus.values().stream().sorted(Comparator.comparingDouble(Focus::impact)).toList(), values);
    }

    /**
     * Innerhalb eines Bereichs: Belegtes vor Unsicherem (z. B. aus wenigen Timelines), dabei Offenes vor Aufgeholtem (sonst verdeckte eine
     * aufgeholte Schwäche eine, die noch besteht), dann die größere Wirkung.
     */
    private static final Comparator<Focus> PRIORITY = Comparator
            .comparingInt((Focus f) -> !f.verdict().equals("weak") && !f.verdict().equals("tendency") ? 2 : f.state().equals("open") ? 0 : 1)
            .thenComparingDouble(Focus::impact);

    /** Ohne Belege; {@code games} beginnt mit dem neuesten. */
    private static Focus focus(Role role, Metric metric, Value value, List<Game> games) {
        if (games.size() < CHECK_FROM) {
            return new Focus(metric.topic.name(), metric.name(), value.verdict(), value.impact(), null, null, "open", List.of(), List.of());
        }
        List<Game> recent = games.subList(0, LATEST_GAMES);
        Value latest = value(role, metric, recent);
        // Nur „nicht mehr dahinter“ wäre ein Münzwurf: Auch eine verschwundene Schwäche liegt in der Hälfte der Fälle knapp darunter.
        String state = certainty(role, metric, recent) >= GONE ? "gone"
                : metric.better * latest.gap() >= metric.better * value.gap() / 2 ? "maybe" : "open";
        return new Focus(metric.topic.name(), metric.name(), value.verdict(), value.impact(), latest.own(), latest.expected(), state,
                List.of(), List.of());
    }

    private static double[] gaps(Role role, Metric metric, List<Game> games) {
        return games.stream().mapToDouble(g -> g.lead(metric) / metric.spread[role.ordinal()]).toArray();
    }

    /** Abstand in Standardfehlern, positiv ist besser. */
    private static double certainty(Role role, Metric metric, List<Game> games) {
        double[] gaps = gaps(role, metric, games);
        double mean = mean(gaps);
        double squares = 0;
        for (double g : gaps) {
            squares += (g - mean) * (g - mean);
        }
        double deviation = Math.max(MIN_SPREAD, Math.sqrt(squares / (gaps.length - 1)));
        return metric.better * mean * Math.sqrt(gaps.length) / deviation;
    }

    private static Value value(Role role, Metric metric, List<Game> games) {
        int n = games.size();
        double gap = mean(gaps(role, metric, games));
        String verdict = null;
        Double impact = null;
        if (n >= MIN_GAMES && metric.better != 0) {
            verdict = verdict(certainty(role, metric, games));
            double lever = metric.lever(role);
            if (lever > 0) {
                impact = round(metric.better * gap * n / (n + metric.half) * lever);
            }
        }
        return new Value(metric.name(), n, round(mean(games, metric, true)), round(mean(games, metric, false)),
                round(mean(games.stream().mapToDouble(g -> g.own().get(metric) - g.lead(metric)).toArray())),
                mean(games.stream().filter(Game::win).toList(), metric), mean(games.stream().filter(g -> !g.win()).toList(), metric),
                round(gap), metric.better, verdict, impact);
    }

    private static String verdict(double z) {
        return z <= -CLEAR ? "weak" : z <= -TENDENCY ? "tendency" : z >= CLEAR ? "strong" : z >= TENDENCY ? "good" : "even";
    }

    private static Double mean(List<Game> games, Metric metric) {
        return games.isEmpty() ? null : Double.valueOf(round(mean(games, metric, true)));
    }

    private static double mean(List<Game> games, Metric metric, boolean own) {
        return mean(games.stream().mapToDouble(g -> (own ? g.own() : g.opponent()).get(metric)).toArray());
    }

    private static double mean(double[] values) {
        double sum = 0;
        for (double value : values) {
            sum += value;
        }
        return sum / values.length;
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
