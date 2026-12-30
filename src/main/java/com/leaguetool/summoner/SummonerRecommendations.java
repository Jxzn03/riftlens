package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.model.Role;
import com.leaguetool.stats.lolalytics.LolalyticsRoleStrength;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Empfohlene Champions und Bans je Position. Die Picks folgen vor allem dem Spielstil ({@link ChampionStyle}: gemessene
 * Ähnlichkeit zu den eigenen Champions) und den Mastery-Punkten, dazu Stärke und Verbreitung; die exotischen Picks sind seltene
 * Champions nach denselben Regeln. Ein Bann zählt, was er spart: wie oft der Gegner auftaucht mal sein Vorteil. Herleitung und
 * Messung: {@code docs/summoner-empfehlungen.md}.
 *
 * <p>Die Meta-Werte kommen nur aus bereits gecachten Lolalytics-Tierlisten (kein Abruf, siehe {@code docs/statistik.md}).
 * Fehlt die Liste der Position, gibt es keine Empfehlungen, sondern einen Hinweis.
 */
public final class SummonerRecommendations {

    static final int COUNT = 10;
    /** So viele Picks zeigt die Karte sofort; sie haben Vorrang vor den Bans, die Bans vor den übrigen Picks. */
    static final int VISIBLE = 5;
    /** Exotische Picks: selten gespielt, nach Spielstil gewählt (Nutzerwunsch 29.12.2026). */
    static final int EXOTIC_COUNT = 5;
    static final int BAN_COUNT = 5;

    /** Ab {@link #PLAYED_GAMES} und diesem Anteil der Spiele auf der Position gehört ein Champion schon zum Pool. */
    private static final double PLAYED_SHARE = 0.015;
    static final int PLAYED_GAMES = 3;

    // Wert eines Picks in Prozentpunkten Stärke
    private static final double STYLE_WEIGHT = 5;
    private static final double MASTERY_WEIGHT = 5;
    private static final double EXOTIC_MASTERY_WEIGHT = 2.5;
    /** Stärke zählt höchstens so viel, damit ein Ausreißer den Spielstil nicht überstimmt. */
    private static final double MAX_STRENGTH = 2;
    /** Vorwissen in Spielen für die eigene Bilanz auf einem Champion. */
    private static final int OWN_PRIOR_GAMES = 150;
    /** Abzug für einen Pick, der einem schon gewählten völlig gleicht. */
    private static final double TWIN_PENALTY = 1;
    /** Mastery zählt ab {@value #MASTERY_FULL} Punkten voll. */
    private static final double MASTERY_FULL = 50_000;
    private static final double MASTERY_STEP = 5_000;

    // Bedingungen für normale Picks
    static final double MIN_STRENGTH = 0;
    /** Mit hoher Mastery oder zum Auffüllen darf ein Pick etwas unter dem Durchschnitt liegen. */
    private static final double LOW_STRENGTH = -0.5;
    /** Mindest-Pickrate in Prozent; darunter nur, wenn die Position die Hauptrolle des Champions ist. */
    static final double MIN_PICK_PERCENT = 1.5;
    private static final double MIN_PICK_PERCENT_MAIN = 0.5;
    private static final double MAIN_LANE_SHARE = 0.5;
    static final double MIN_STYLE = 0.4;
    /** Picks mit weniger Stilnähe oder schwächerem Tier als B- füllen nur auf, wenn sonst keine zehn zusammenkommen. */
    static final double GOOD_STYLE = 0.65;
    /** Mit so viel Mastery (0..1) darf der Spielstil abweichen: Der Spieler kann den Champion. */
    private static final double KNOWN_MASTERY = 0.7;

    /** Mindestanteil einer Position an den Spielen eines Champions. */
    static final double LANE_SHARE = 0.15;
    private static final double EXOTIC_LANE_SHARE = 0.05;
    private static final int EXOTIC_MIN_GAMES = 2_000;
    /** Darunter ist ein Pick kein seltener mehr, sondern ein Einzelfall. */
    static final double EXOTIC_MIN_PICK_PERCENT = 0.3;

    /** Lolalytics-Tier B-, das schlechteste, das ohne Not empfohlen wird; C- ist die äußerste Grenze. */
    private static final int TIER_B_MINUS = 9;
    private static final int TIER_C_MINUS = 12;

    /** Grenzen für exotische Picks; die nächste Stufe gilt nur, wenn die vorige nicht genug ergibt. */
    private record ExoticStep(double quantile, int tierRank, double style) {
    }

    private static final List<ExoticStep> EXOTIC_STEPS = List.of(new ExoticStep(1 / 3.0, TIER_B_MINUS, GOOD_STYLE),
            new ExoticStep(0.5, TIER_B_MINUS, GOOD_STYLE), new ExoticStep(0.5, TIER_B_MINUS, MIN_STYLE), new ExoticStep(0.5, TIER_C_MINUS, GOOD_STYLE));

    /** Exotische Picks der Bot-Lane (Nutzerwunsch 29.12.2026): auch Magier, aber nicht nur; bis zu so viele, wenn es anderes gibt. */
    static final int BOT_MAGES = 3;
    /** Darüber (effektive Pickrate in Prozent) gilt ein Champion auf der Bot-Lane nicht mehr als selten. */
    private static final double BOT_RARE_PICK_PERCENT = 3;
    private static final double BOT_STYLE_WEIGHT = 2;

    // Bans
    /** Vorwissen in Spielen für die Bilanz gegen einen Gegner: Kleine Bilanzen sagen fast nichts voraus. */
    private static final int BAN_PRIOR_GAMES = 100;
    private static final int BASE_PRIOR_GAMES = 30;
    /** Ab so vielen Prozentpunkten aus der eigenen Bilanz gilt ein Gegner als unangenehm und fällt aus den Picks. */
    private static final double LOSING_POINTS = 1;
    private static final double OWN_BAN_SHARE = 0.02;
    private static final long RECENT_MILLIS = 90L * 24 * 60 * 60 * 1000;
    static final double HIGH_BAN_RATE = 0.15;
    /** Seltenere Gegner trifft ein Bann kaum; zuerst zählen die häufigen, der Nutzen liegt meist dicht beieinander. */
    static final double COMMON_BAN_PICK_RATE = 0.035;
    static final double MIN_BAN_PICK_RATE = 0.025;
    /** Klar schwache Champions sind kein Bann, auch nicht nach ein paar verlorenen Spielen. */
    private static final double MIN_BAN_META = -0.01;

    // Kennzeichen
    static final double LOW_BAN_RATE = 0.03;
    static final int HONEY_RANKS = 30;
    static final double STYLE_MATCH = 0.7;
    static final int FAMILIAR_LEVEL = 5;
    /** Ab dieser Ähnlichkeit wird ein eigener Champion als Vergleich genannt. */
    private static final double SIMILAR = 0.3;

    /** Ergebnis: Empfehlungen oder der Grund, warum es keine gibt. */
    public enum Status {
        OK, NO_GAMES, NO_META;

        @JsonValue
        public String id() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    /** Farbe eines Kennzeichens in der Anzeige. */
    public enum Tone {
        NEUTRAL, POSITIVE, NEGATIVE, HONEY;

        @JsonValue
        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Kennzeichen einer Karte, z. B. „Neu für dich“. */
    public record Tag(String code, String label, String tip, Tone tone) {
    }

    /** Meta-Werte eines Champions auf einer Position (Lolalytics, gecacht). */
    public record Position(String role, String label, String tier, double winRate, double pickRate, double banRate) {

        static Position of(Role role, LolalyticsFullTierList.Row row) {
            return new Position(role.name(), role.label(), row.tier(), row.winRate(), row.pickRate(), row.banRate());
        }
    }

    /** Empfohlener Pick; {@code similar}: eigene, viel gespielte Champions mit ähnlichem Spielstil, der ähnlichste zuerst. */
    public record Pick(int championKey, int rank, List<Tag> tags, List<Position> positions, int mastery, int games,
                       List<Integer> similar) {
    }

    /** Empfohlener Bann; {@code losing}: die eigene Bilanz gegen ihn ist auch geglättet klar negativ. */
    public record Ban(int championKey, int rank, List<Tag> tags, boolean losing, List<Position> positions) {
    }

    /**
     * Empfehlungen; ohne Spiele nur {@code status} und leere {@code items}, ohne Tierliste der Position dazu die Position.
     *
     * @param exotic seltene Picks; ihr Rang zählt nach {@code items} weiter
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Result(Status status, String mainRole, String mainRoleLabel, String patch,
                         List<Pick> items, List<Pick> exotic, List<Ban> bans) {

        static Result noGames() {
            return new Result(Status.NO_GAMES, null, null, null, List.of(), null, null);
        }

        static Result noMeta(Role main) {
            return new Result(Status.NO_META, main.name(), main.label(), null, List.of(), null, null);
        }
    }

    /** Ähnlichkeit zweier Champions auf einer Rolle, 0..1; im Betrieb {@link ChampionStyle}, im Test eine Attrappe. */
    interface Similarity {
        double of(Role role, int a, int b);
    }

    private SummonerRecommendations() {
    }

    /** Empfehlungen für die meistgespielte Position. */
    public static Result compute(List<MatchRow> rows, List<MatchRow> otherRows, List<Mastery> masteries, GameData data,
                                 Map<Role, LolalyticsFullTierList> lists) {
        return compute(rows, otherRows, byKey(masteries), measured(classes(data)), mages(classes(data)), lists, null);
    }

    /** Dieselben Empfehlungen je gespielter Position, für die Evaluation; Positionen ohne Spiele fehlen. */
    public static Map<Role, Result> byRole(List<MatchRow> rows, List<MatchRow> otherRows, List<Mastery> masteries, GameData data,
                                           Map<Role, LolalyticsFullTierList> lists) {
        Map<Role, Result> out = new EnumMap<>(Role.class);
        Similarity similarity = measured(classes(data));
        Set<Integer> mages = mages(classes(data));
        games(rows, otherRows).stream().map(Game::role).distinct()
                .forEach(role -> out.put(role, compute(rows, otherRows, byKey(masteries), similarity, mages, lists, role)));
        return out;
    }

    static Map<Integer, Mastery> byKey(List<Mastery> masteries) {
        Map<Integer, Mastery> out = new HashMap<>();
        masteries.forEach(m -> out.put(m.championKey(), m));
        return out;
    }

    private static Map<Integer, List<String>> classes(GameData data) {
        Map<Integer, List<String>> tags = new HashMap<>();
        data.champions().forEach(c -> tags.put(c.key(), c.tags()));
        return tags;
    }

    /** Champions mit der Data-Dragon-Hauptklasse Magier. */
    static Set<Integer> mages(Map<Integer, List<String>> classes) {
        Set<Integer> out = new HashSet<>();
        classes.forEach((key, tags) -> {
            if (!tags.isEmpty() && "Mage".equals(tags.getFirst())) {
                out.add(key);
            }
        });
        return out;
    }

    /**
     * Gemessener Spielstil, gemindert bei fremder Data-Dragon-Klasse: Gleiche Zahlen machen aus einem Magier auf der Bot-Lane noch
     * keinen Schützen. Fehlt die Messung (neuer oder auf der Rolle sehr seltener Champion), zählt nur die Klasse.
     */
    static Similarity measured(Map<Integer, List<String>> classes) {
        return (role, a, b) -> {
            List<String> x = classes.getOrDefault(a, List.of());
            List<String> y = classes.getOrDefault(b, List.of());
            boolean unknown = x.isEmpty() || y.isEmpty();
            boolean same = !unknown && x.getFirst().equals(y.getFirst());
            boolean shared = !unknown && x.stream().anyMatch(y::contains);
            OptionalDouble style = ChampionStyle.similarity(role, a, b);
            if (style.isPresent()) {
                return style.getAsDouble() * (same || unknown ? 1 : shared ? 0.8 : 0.5);
            }
            return same ? 0.4 : shared ? 0.15 : 0;
        };
    }

    /**
     * @param rows      Match-Zeilen der Abfrage ({@link MatchRow})
     * @param otherRows gecachte Spiele der übrigen eigenen Konten, nur wenn das angezeigte Konto selbst ein eigenes ist; sie zählen
     *                  mit {@value #OTHER_ACCOUNT_WEIGHT}, für „schon gespielt“ voll
     * @param mastery   Champion-Key → Meisterschaft des angezeigten Kontos
     * @param mages     Champion-Keys aller Magier
     * @param lists     gecachte Tierlisten je Rolle; fehlende Rollen fehlen in der Map
     * @param only      Position; {@code null} = die meistgespielte
     */
    static Result compute(List<MatchRow> rows, List<MatchRow> otherRows, Map<Integer, Mastery> mastery, Similarity similarity,
                          Set<Integer> mages, Map<Role, LolalyticsFullTierList> lists, Role only) {
        List<Game> counted = games(rows, otherRows);
        if (counted.isEmpty()) {
            return Result.noGames();
        }
        Role role = only != null ? only : mainRole(counted);
        LolalyticsFullTierList list = lists.get(role);
        if (list == null) {
            return Result.noMeta(role);
        }
        Player player = new Player(counted, role, mastery, similarity);
        List<Threat> threats = threats(player, list);
        Set<Integer> losing = keys(threats.stream().filter(Threat::losing).toList());

        Map<Integer, Candidate> known = candidates(player, list, LANE_SHARE);
        Map<Integer, Double> values = new LinkedHashMap<>();
        Map<Integer, Double> spare = new LinkedHashMap<>();
        known.forEach((key, c) -> {
            if (!losing.contains(key) && c.isRegular()) {
                double value = c.value(MASTERY_WEIGHT) + Math.log(c.effectivePick());
                (c.isFirstChoice() ? values : spare).put(key, value);
            }
        });
        List<Integer> chosen = new ArrayList<>();
        choose(values, VISIBLE, chosen, player);
        List<Threat> bans = bans(threats.stream().filter(t -> !chosen.contains(t.key()) && !player.plays(t.key())).toList());
        Set<Integer> banned = keys(bans);
        values.keySet().removeAll(banned);
        spare.keySet().removeAll(banned);
        choose(values, COUNT, chosen, player);
        choose(spare, COUNT, chosen, player);

        Map<Integer, Candidate> rare = candidates(player, list, EXOTIC_LANE_SHARE);
        Set<Integer> excluded = new HashSet<>(banned);
        excluded.addAll(losing);
        excluded.addAll(chosen);

        List<Integer> order = strongestFirst(LolalyticsRoleStrength.compute(list.rows()));
        List<Pick> items = new ArrayList<>();
        for (int key : chosen) {
            Candidate c = known.get(key);
            items.add(player.pick(c, items.size() + 1, pickTags(player, c, order.indexOf(key) + 1)));
        }
        List<Pick> rarePicks = new ArrayList<>();
        if (role == Role.BOTTOM) {
            for (int key : botExotic(player, list, mages, excluded)) {
                rarePicks.add(player.pick(key, list.rows().get(key), items.size() + rarePicks.size() + 1, botExoticTags(player, key, list)));
            }
        } else {
            for (int key : exotic(player, rare, excluded, list)) {
                Candidate c = rare.get(key);
                rarePicks.add(player.pick(c, items.size() + rarePicks.size() + 1, exoticTags(player, c)));
            }
        }
        List<Ban> banCards = new ArrayList<>();
        for (Threat t : bans) {
            banCards.add(new Ban(t.key(), banCards.size() + 1, banTags(t, role), t.losing(), List.of(Position.of(role, t.row()))));
        }
        return new Result(Status.OK, role.name(), role.label(), list.patch(), items, rarePicks, banCards);
    }

    private static Role mainRole(List<Game> counted) {
        Map<Role, Double> positions = new EnumMap<>(Role.class);
        counted.forEach(g -> positions.merge(g.role(), g.weight(), Double::sum));
        return positions.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
    }

    private static Set<Integer> keys(Collection<Threat> threats) {
        Set<Integer> out = new HashSet<>();
        threats.forEach(t -> out.add(t.key()));
        return out;
    }

    // ------------------------------------------------------------------ Picks

    /** Champions der Position, die noch nicht zum Pool gehören, mit allen Bausteinen ihres Werts. */
    private static Map<Integer, Candidate> candidates(Player player, LolalyticsFullTierList list, double laneShare) {
        Map<Integer, Double> strength = LolalyticsRoleStrength.compute(list.rows(), laneShare);
        Map<Integer, Double> raw = new HashMap<>();
        strength.keySet().forEach(key -> {
            if (list.rows().get(key).tierRank() > 0 && !player.inPool(key)) {
                raw.put(key, player.rawStyle(key));
            }
        });
        double max = raw.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        Map<Integer, Candidate> out = new HashMap<>();
        raw.forEach((key, style) -> out.put(key, new Candidate(key, list.rows().get(key), strength.get(key),
                max == 0 ? 0 : style / max, player.masteryShare(key), player.ownRecord(key))));
        return out;
    }

    /** Füllt {@code chosen} bis {@code count} auf: jeweils der beste Wert, vermindert um die Ähnlichkeit zu schon Gewählten. */
    private static void choose(Map<Integer, Double> values, int count, List<Integer> chosen, Player player) {
        Map<Integer, Double> left = new HashMap<>(values);
        chosen.forEach(left::remove);
        while (chosen.size() < count && !left.isEmpty()) {
            int best = left.keySet().stream().min(Comparator.comparingDouble((Integer key) -> -left.get(key)
                    + TWIN_PENALTY * chosen.stream().mapToDouble(c -> player.similar(key, c)).max().orElse(0))
                    .thenComparingInt(key -> key)).orElseThrow();
            chosen.add(best);
            left.remove(best);
        }
    }

    private static List<Integer> exotic(Player player, Map<Integer, Candidate> rare, Set<Integer> excluded, LolalyticsFullTierList list) {
        List<Double> rates = LolalyticsRoleStrength.compute(list.rows(), EXOTIC_LANE_SHARE).keySet().stream().map(list.rows()::get)
                .filter(r -> r.tierRank() > 0).map(SummonerRecommendations::effectivePick).sorted().toList();
        List<Integer> out = new ArrayList<>();
        for (ExoticStep step : EXOTIC_STEPS) {
            if (out.size() >= EXOTIC_COUNT || rates.isEmpty()) {
                break;
            }
            double limit = rates.get((int) (rates.size() * step.quantile()));
            Map<Integer, Double> values = new HashMap<>();
            rare.forEach((key, c) -> {
                if (!excluded.contains(key) && c.row().games() >= EXOTIC_MIN_GAMES && c.effectivePick() >= EXOTIC_MIN_PICK_PERCENT
                        && c.effectivePick() < limit && c.row().tierRank() <= step.tierRank() && c.strength() >= LOW_STRENGTH
                        && (c.isKnown() || c.style() >= step.style() && !player.similarOwn(key).isEmpty())) {
                    values.put(key, c.value(EXOTIC_MASTERY_WEIGHT));
                }
            });
            choose(values, EXOTIC_COUNT, out, player);
        }
        return out;
    }

    /**
     * Exotische Picks der Bot-Lane, nach Stärke und Mastery, Spielstil zählt nur mit: Fast alles Seltene dort (Magier, Nahkämpfer)
     * ist Schützen-Spielern fremd, gewinnt aber oft. Höchstens {@value #BOT_MAGES} Magier, solange es anderes gibt. Wer den Champion
     * auf einer anderen Position spielt, bekommt ihn trotzdem.
     */
    private static List<Integer> botExotic(Player player, LolalyticsFullTierList list, Set<Integer> mages, Set<Integer> excluded) {
        Map<Integer, Double> strength = LolalyticsRoleStrength.compute(list.rows(), EXOTIC_LANE_SHARE);
        Map<Integer, Double> values = new HashMap<>();
        strength.forEach((key, value) -> {
            LolalyticsFullTierList.Row row = list.rows().get(key);
            double pick = effectivePick(row);
            if (!excluded.contains(key) && !player.plays(key) && !player.inRolePool(key)
                    && row.tierRank() > 0 && row.tierRank() <= TIER_B_MINUS && value >= MIN_STRENGTH && row.games() >= EXOTIC_MIN_GAMES
                    && pick >= EXOTIC_MIN_PICK_PERCENT && pick < BOT_RARE_PICK_PERCENT) {
                double style = player.similarOwn(key).stream().mapToDouble(own -> player.similar(key, own)).max().orElse(0);
                values.put(key, value + EXOTIC_MASTERY_WEIGHT * player.masteryShare(key) + BOT_STYLE_WEIGHT * style);
            }
        });
        Map<Integer, Double> others = new HashMap<>(values);
        others.keySet().removeAll(mages);
        Map<Integer, Double> magic = new HashMap<>(values);
        magic.keySet().retainAll(mages);
        List<Integer> chosen = new ArrayList<>();
        choose(magic, Math.max(BOT_MAGES, EXOTIC_COUNT - others.size()), chosen, player);
        choose(others, EXOTIC_COUNT, chosen, player);
        chosen.sort(Comparator.comparingDouble((Integer key) -> -values.get(key)).thenComparingInt(key -> key));
        return chosen;
    }

    private static List<Tag> botExoticTags(Player player, int key, LolalyticsFullTierList list) {
        LolalyticsFullTierList.Row row = list.rows().get(key);
        List<Tag> labels = new ArrayList<>();
        labels.add(rareTag(player.role, row));
        double lead = (row.winRate() - averageWinRate(list)) * 100;
        if (lead >= 1) {
            labels.add(new Tag("strong", String.format(Locale.GERMANY, "Stark: +%.1f Pp.", lead), String.format(Locale.GERMANY,
                    "Gewinnt auf %s %.1f Prozentpunkte öfter als der Durchschnitt (Lolalytics, gecacht); seltene Picks spielen oft Spezialisten.",
                    player.role.label(), lead), Tone.HONEY));
        }
        int count = player.played.getOrDefault(key, 0);
        int level = player.level(key);
        if (level >= FAMILIAR_LEVEL || count >= PLAYED_GAMES) {
            labels.add(new Tag("familiar", "Schon vertraut", "Meisterschaft " + level + ", " + count + (count == 1 ? " Spiel" : " Spiele")
                    + " in der Auswahl über alle Positionen.", Tone.POSITIVE));
        }
        return labels;
    }

    private static double averageWinRate(LolalyticsFullTierList list) {
        double games = list.rows().values().stream().mapToDouble(LolalyticsFullTierList.Row::games).sum();
        return games == 0 ? 0 : list.rows().values().stream().mapToDouble(row -> row.games() * row.winRate()).sum() / games;
    }

    /** Pickrate in Prozent, wenn der Champion nicht gebannt ist (wie {@link LolalyticsRoleStrength}). */
    private static double effectivePick(LolalyticsFullTierList.Row row) {
        return row.pickRate() * 100 / (1 - row.banRate());
    }

    /**
     * @param strength Stärke auf der Position in Prozentpunkten
     * @param style    Nähe zu den eigenen Champions, 1 = der ähnlichste Kandidat
     * @param mastery  0..1
     * @param own      eigene, stark geglättete Bilanz in Prozentpunkten
     */
    private record Candidate(int key, LolalyticsFullTierList.Row row, double strength, double style, double mastery, double own) {

        double effectivePick() {
            return SummonerRecommendations.effectivePick(row);
        }

        double value(double masteryWeight) {
            return Math.clamp(strength, -MAX_STRENGTH, MAX_STRENGTH) + STYLE_WEIGHT * style + masteryWeight * mastery + own;
        }

        boolean isKnown() {
            return mastery >= KNOWN_MASTERY;
        }

        /** Passt klar zum Spielstil oder ist vertraut, und ist nicht schwächer als der Durchschnitt. */
        boolean isFirstChoice() {
            return isKnown() || style >= GOOD_STYLE && strength >= MIN_STRENGTH && row.tierRank() <= TIER_B_MINUS;
        }

        /** Verbreitet genug, nicht klar schwach und nahe am Können des Spielers. */
        boolean isRegular() {
            double pick = effectivePick();
            return strength >= LOW_STRENGTH && (style >= MIN_STYLE || isKnown())
                    && (pick >= MIN_PICK_PERCENT || pick >= MIN_PICK_PERCENT_MAIN && row.laneShare() >= MAIN_LANE_SHARE);
        }
    }

    // ------------------------------------------------------------------ Bans

    /**
     * Gegner der Position nach erwartetem Nutzen eines Banns: Wie oft steht er im gegnerischen Team, wie viel besser als der
     * Durchschnitt ist er, und wie viel schlechter als erwartet schneidet der Spieler gegen ihn ab (stark geglättet). Die Bannrate
     * zählt nicht extra: Oft gebannte Champions sind in der Pickrate schon seltener.
     */
    private static List<Threat> threats(Player player, LolalyticsFullTierList list) {
        List<Threat> out = new ArrayList<>();
        double average = averageWinRate(list);
        list.rows().forEach((key, row) -> {
            if (row.tierRank() <= 0 || row.laneShare() < LANE_SHARE || row.banRate() >= 1) {
                return;
            }
            double meta = row.winRate() - average;
            Record record = player.against.getOrDefault(key, new Record());
            double own = (record.games * (player.baseWinRate() - meta) - record.wins) / (record.games + BAN_PRIOR_GAMES);
            double value = row.pickRate() / 2 * (meta + own);
            if (value > 0 && meta >= MIN_BAN_META) {
                out.add(new Threat(key, row, meta * 100, own * 100, value, record.plainWins, record.plainGames - record.plainWins));
            }
        });
        out.sort(Comparator.comparingDouble(Threat::value).reversed().thenComparingInt(Threat::key));
        return out;
    }

    /** Die nützlichsten häufigen Gegner und die, gegen die der Spieler klar verliert; fehlen welche, auch etwas seltenere. */
    private static List<Threat> bans(List<Threat> threats) {
        List<Threat> out = new ArrayList<>();
        for (double rate : List.of(COMMON_BAN_PICK_RATE, MIN_BAN_PICK_RATE)) {
            threats.stream().filter(t -> !out.contains(t) && (t.row().pickRate() >= rate || t.losing() && t.row().pickRate() >= MIN_BAN_PICK_RATE))
                    .limit(BAN_COUNT - out.size()).toList().forEach(out::add);
        }
        out.sort(Comparator.comparingDouble(Threat::value).reversed().thenComparingInt(Threat::key));
        return out;
    }

    /**
     * @param meta  Vorsprung auf den Durchschnitt der Position in Prozentpunkten
     * @param own   Prozentpunkte, die der Spieler gegen ihn schlechter abschneidet als erwartet
     * @param value verhinderte Niederlagen je Spiel
     */
    private record Threat(int key, LolalyticsFullTierList.Row row, double meta, double own, double value, int wins, int losses) {

        boolean losing() {
            return own >= LOSING_POINTS;
        }
    }

    // ------------------------------------------------------------------ Kennzeichen

    private static List<Tag> pickTags(Player player, Candidate c, int honeyRank) {
        List<Tag> labels = new ArrayList<>(playerTags(player, c));
        if (honeyRank <= HONEY_RANKS) {
            labels.add(new Tag("honey_champion", "Starker Pick #" + honeyRank,
                    "Platz " + honeyRank + " der Stärke auf " + player.role.label() + " (Lolalytics, gecacht).", Tone.HONEY));
        }
        if (c.row().banRate() < LOW_BAN_RATE) {
            labels.add(new Tag("low_ban_rate", "Geringer Bann-Druck",
                    "Niedrige Bannrate, der Champion ist also meist wählbar.", Tone.POSITIVE));
        }
        return labels;
    }

    private static List<Tag> exoticTags(Player player, Candidate c) {
        List<Tag> labels = new ArrayList<>();
        labels.add(rareTag(player.role, c.row()));
        labels.addAll(playerTags(player, c));
        return labels;
    }

    private static Tag rareTag(Role role, LolalyticsFullTierList.Row row) {
        return new Tag("exotic", "Selten gespielt", String.format(Locale.GERMANY,
                "Nur %.1f %% Pickrate auf %s: Viele Gegner kennen das Matchup kaum.", row.pickRate() * 100, role.label()), Tone.HONEY);
    }

    private static List<Tag> playerTags(Player player, Candidate c) {
        List<Tag> labels = new ArrayList<>();
        if (c.style() >= STYLE_MATCH) {
            labels.add(new Tag("archetype_fit", "Spielstil passt", "Spielt sich ähnlich wie deine Champions auf " + player.role.label()
                    + " (Schaden, Einstecken, CC, Farm, Items, Reichweite).", Tone.NEUTRAL));
        }
        int level = player.level(c.key());
        int count = player.played.getOrDefault(c.key(), 0);
        String games = count + (count == 1 ? " Spiel" : " Spiele");
        if (level >= FAMILIAR_LEVEL) {
            labels.add(new Tag("familiar", "Schon vertraut", "Meisterschaft " + level + ", in der Auswahl aber nur " + games + ".", Tone.POSITIVE));
        } else {
            labels.add(new Tag("new_for_summoner", "Neu für dich", "Bisher kaum gespielt (" + games + " in der Auswahl, Meisterschaft "
                    + level + ").", Tone.NEUTRAL));
        }
        return labels;
    }

    private static List<Tag> banTags(Threat t, Role role) {
        List<Tag> labels = new ArrayList<>();
        if (t.losing() || t.wins() + t.losses() >= PLAYED_GAMES) {
            labels.add(new Tag("ban_record", "Deine Bilanz " + t.wins() + ":" + t.losses(), "Deine Spiele gegen diesen Lane-Gegner auf "
                    + role.label() + ": " + t.wins() + " Siege, " + t.losses() + " Niederlagen.", t.losing() ? Tone.NEGATIVE : Tone.NEUTRAL));
        }
        if (t.meta() >= 1) {
            labels.add(new Tag("ban_strong", String.format(Locale.GERMANY, "Stark: +%.1f Pp.", t.meta()), String.format(Locale.GERMANY,
                    "Gewinnt auf %s %.1f Prozentpunkte öfter als der Durchschnitt (Lolalytics, gecacht).", role.label(), t.meta()), Tone.HONEY));
        }
        long every = Math.round(2 / t.row().pickRate());
        labels.add(new Tag("ban_frequency", "In jedem " + every + ". Spiel",
                "So oft steht er im Schnitt als " + role.label() + " im gegnerischen Team.", Tone.NEUTRAL));
        if (t.row().banRate() >= HIGH_BAN_RATE) {
            labels.add(new Tag("ban_popular", "Oft schon gebannt", "Bannrate " + Math.round(t.row().banRate() * 100)
                    + " %: Oft übernimmt das schon jemand anderes.", Tone.NEUTRAL));
        }
        return labels;
    }

    /** Champion-Keys nach Stärke absteigend; der Platz darin ist der Rang in „Starker Pick #n“. */
    private static List<Integer> strongestFirst(Map<Integer, Double> strength) {
        return strength.entrySet().stream().sorted(Map.Entry.<Integer, Double>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey).toList();
    }

    // ------------------------------------------------------------------ Spieler

    /** Gewicht der Spiele weiterer eigener Konten gegenüber dem angezeigten Konto. */
    static final double OTHER_ACCOUNT_WEIGHT = 0.5;

    /**
     * Ein gezähltes Spiel: Summoner's Rift, kein Remake, Position bekannt.
     *
     * @param opponent Champion-Key des Lane-Gegners; {@code null}, wenn der Match-Cache ihn nicht kennt
     * @param weight   1 für das angezeigte Konto, {@value #OTHER_ACCOUNT_WEIGHT} für weitere eigene Konten
     */
    private record Game(int champion, Role role, boolean win, Integer opponent, double weight, long at) {
    }

    /** Match-Zeilen → gezählte Spiele. */
    private static List<Game> games(List<MatchRow> rows, List<MatchRow> otherRows) {
        List<Game> out = new ArrayList<>();
        for (List<MatchRow> source : List.of(rows, otherRows)) {
            double weight = source == rows ? 1 : OTHER_ACCOUNT_WEIGHT;
            for (MatchRow row : source) {
                if (row.remake() || row.role() == null || !OwnMatchups.RIFT_QUEUES.contains(row.queueId())) {
                    continue;
                }
                Integer opponent = row.details() == null || row.details().opponent() == null ? null : row.details().opponent().key();
                out.add(new Game(row.championKey(), row.role(), row.win(), opponent, weight, row.startedAt()));
            }
        }
        return out;
    }

    /** Bilanz, gewichtet für die Rechnung und ungewichtet für die Anzeige. */
    private static final class Record {
        double games;
        double wins;
        int plainGames;
        int plainWins;
        int recent;

        void add(Game g, boolean isRecent) {
            games += g.weight();
            wins += g.win() ? g.weight() : 0;
            plainGames++;
            plainWins += g.win() ? 1 : 0;
            recent += isRecent ? 1 : 0;
        }
    }

    /** Alles über den Spieler auf einer Position. */
    private static final class Player {

        private final Role role;
        private final Map<Integer, Mastery> mastery;
        private final Similarity similarity;
        /** Spiele je Champion über alle Positionen und Konten, voll gezählt. */
        private final Map<Integer, Integer> played = new HashMap<>();
        private final Map<Integer, Record> pool = new HashMap<>();
        private final Map<Integer, Record> against = new HashMap<>();
        private final Record all = new Record();

        Player(List<Game> counted, Role role, Map<Integer, Mastery> mastery, Similarity similarity) {
            this.role = role;
            this.mastery = mastery;
            this.similarity = similarity;
            long newest = counted.stream().mapToLong(Game::at).max().orElse(0);
            for (Game g : counted) {
                played.merge(g.champion(), 1, Integer::sum);
                if (g.role() != role) {
                    continue;
                }
                boolean recent = g.at() >= newest - RECENT_MILLIS;
                all.add(g, recent);
                pool.computeIfAbsent(g.champion(), k -> new Record()).add(g, recent);
                if (g.opponent() != null) {
                    against.computeIfAbsent(g.opponent(), k -> new Record()).add(g, recent);
                }
            }
        }

        /** Schon im Pool: bei wenigen Spielen ab 3, bei Hunderten ab 1,5 % der Spiele, sonst verlöre ein Vielspieler alle passenden Champions. */
        boolean inPool(int key) {
            return played.getOrDefault(key, 0) >= Math.max(PLAYED_GAMES, Math.ceil(PLAYED_SHARE * all.plainGames));
        }

        /** Wie {@link #inPool}, aber nur mit den Spielen auf dieser Position. */
        boolean inRolePool(int key) {
            Record r = pool.get(key);
            return r != null && r.plainGames >= Math.max(PLAYED_GAMES, Math.ceil(PLAYED_SHARE * all.plainGames));
        }

        /** Spielt ihn selbst auf dieser Position (zuletzt oder regelmäßig): dann kein Bann. */
        boolean plays(int key) {
            Record r = pool.get(key);
            return r != null && (r.recent >= PLAYED_GAMES || r.plainGames >= Math.max(PLAYED_GAMES, OWN_BAN_SHARE * all.plainGames));
        }

        double similar(int a, int b) {
            return similarity.of(role, a, b);
        }

        double rawStyle(int key) {
            return pool.entrySet().stream().filter(e -> e.getKey() != key)
                    .mapToDouble(e -> Math.sqrt(e.getValue().games) * similar(key, e.getKey())).sum();
        }

        double masteryShare(int key) {
            Mastery m = mastery.get(key);
            return m == null ? 0 : Math.min(1, Math.log1p(m.points() / MASTERY_STEP) / Math.log1p(MASTERY_FULL / MASTERY_STEP));
        }

        int level(int key) {
            Mastery m = mastery.get(key);
            return m == null ? 0 : m.level();
        }

        double ownRecord(int key) {
            Record r = pool.get(key);
            return r == null ? 0 : 100 * (r.wins - r.games / 2) / (r.games + OWN_PRIOR_GAMES);
        }

        double baseWinRate() {
            return (all.wins + BASE_PRIOR_GAMES / 2.0) / (all.games + BASE_PRIOR_GAMES);
        }

        /** Bis zu zwei tragende Champions des Pools, die sich am ähnlichsten spielen. */
        private List<Integer> similarOwn(int key) {
            double most = pool.values().stream().mapToDouble(r -> r.games).max().orElse(0);
            double carrying = Math.min(5, most / 4);
            return pool.entrySet().stream().filter(e -> e.getKey() != key && e.getValue().games >= carrying && similar(key, e.getKey()) >= SIMILAR)
                    .map(Map.Entry::getKey).sorted(Comparator.comparingDouble((Integer other) -> -similar(key, other)).thenComparingInt(other -> other))
                    .limit(2).toList();
        }

        Pick pick(Candidate c, int rank, List<Tag> tags) {
            return pick(c.key(), c.row(), rank, tags);
        }

        Pick pick(int key, LolalyticsFullTierList.Row row, int rank, List<Tag> tags) {
            return new Pick(key, rank, tags, List.of(Position.of(role, row)), level(key), played.getOrDefault(key, 0), similarOwn(key));
        }
    }
}
