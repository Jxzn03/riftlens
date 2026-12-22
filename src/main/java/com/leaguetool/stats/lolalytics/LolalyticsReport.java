package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.GameData;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.Item;
import com.leaguetool.model.Rune;
import com.leaguetool.stats.RankingBox;
import com.leaguetool.stats.RunePageKey;
import com.leaguetool.stats.SkillPath;
import com.leaguetool.stats.SnowballItems;
import com.leaguetool.stats.StatLine;
import com.leaguetool.stats.StatRanking;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * Auswertung einer Champion-Seite für die Match-Statistik: Boxen der Ranglisten, Counters, Skillung, Items und
 * Runenempfehlung.
 *
 * @param games       Spiele des Champions im Filter; Bezugsgröße der Pickraten in den Ranglisten
 * @param winRate     Winrate des Champions, wie geliefert
 * @param spellCombos Summoner-Spell-Paare
 * @param minGames    Mindest-Stichprobe aller Ranglisten
 */
public record LolalyticsReport(int games, double winRate, double pickRate, double banRate,
                               Items items,
                               Runes runes,
                               Skills skills,
                               RankingBox<List<Integer>> spellCombos,
                               Matchups matchups,
                               int minGames) {

    /**
     * @param coreBuilds      die ersten drei Items (Kaufreihenfolge, Pfade ohne Boots zusammengefasst)
     * @param coreWinRate     Winrate aller Core-Builds ohne Snowballing-Items; liegt über der des Champions, weil nur
     *                        Spiele mit drei fertigen Items zählen. {@code null} ohne Builds
     * @param boots           erste fertige Boots
     * @param starters        Startitems
     * @param first           erstes Item
     * @param second          zweites Item
     * @param late            Items nach dem Core-Build
     * @param lateItemsMinute durchschnittliche Kaufminute der späten Items, {@code null} ohne Angabe
     * @param combos          Kombinationen je angezeigtem ersten Item, für den Filter der Oberfläche
     */
    public record Items(RankingBox<List<Integer>> coreBuilds, Double coreWinRate, RankingBox<Integer> boots,
                        RankingBox<List<Integer>> starters, EarlyItems first, EarlyItems second,
                        LolalyticsLateItems.Selection late, Integer lateItemsMinute, Map<Integer, Combos> combos) {
    }

    /**
     * @param estimates   geschätzte Werte je Runenseite aus {@code pages}
     * @param recommended Empfehlung zur meistgespielten Seite
     */
    public record Runes(RankingBox<RunePageKey> pages, Map<RunePageKey, LolalyticsRunePages.Estimate> estimates,
                        Optional<RecommendedPage> recommended) {
    }

    /**
     * @param orders Max-Reihenfolge Q/W/E
     * @param path   empfohlene Skillung je Level
     */
    public record Skills(RankingBox<List<AbilitySlot>> orders, SkillPath.Choice path) {
    }

    /** @param blind Blind-Pick-Sicherheit des Champions; {@code null} bei zu wenigen Matchups mit Delta 2 */
    public record Matchups(LolalyticsCounters counters, LolalyticsBlindPick blind) {
    }

    /** So viele Einträge zeigt eine Box. */
    private static final int TOP = 3;
    /** Core-Build: so viele verschiedene Builds werden gezeigt. */
    private static final int CORE_SLOTS = 4;
    /** Boots, Startitems und erstes/zweites Item stehen in zwei Spalten. */
    private static final int TWO_COLUMN_SLOTS = 6;
    private static final int LATE_ITEMS = 8;
    /** Dritte Reihe „Selten, aber stark“. */
    private static final int STRONG_LATE_ITEMS = 4;

    /** Empfohlene Variante der meistgespielten Runenseite ({@link LolalyticsRunePages#recommend}) mit ihrem Schlüssel. */
    public record RecommendedPage(RunePageKey key, LolalyticsRunePages.Recommendation recommendation) {
    }

    /**
     * @param derived der Itemplatz fehlt auf der Seite und ist aus den Core-Builds abgeleitet
     * @param winRate Winrate aller Zeilen des Itemplatzes ohne Snowballing-Items; {@code null} ohne Zeilen
     */
    public record EarlyItems(RankingBox<Integer> box, boolean derived, Double winRate) {
    }

    /**
     * Builds nach einem ersten Item ({@link LolalyticsCoreBuilds#after}); Pickraten gelten für die Spiele mit diesem Item.
     *
     * @param winRate   Winrate aller dieser Builds, Vergleichswert der Zeilen
     * @param lateItems späte Items über alle Spiele, ohne das erste Item
     */
    public record Combos(RankingBox<List<Integer>> builds, RankingBox<Integer> second, RankingBox<Integer> boots,
                         double winRate, LolalyticsLateItems.Selection lateItems) {
    }

    /** @param opponentLane Lane, auf der die Counters ausgewertet werden */
    public static LolalyticsReport of(LolalyticsBuild b, GameData data, String opponentLane) {
        List<StatLine<Integer>> boots = new ArrayList<>();
        for (LolalyticsBuild.Entry e : b.boots()) {
            OptionalInt id = LolalyticsRows.id(e.key());
            if (id.isPresent() && data.item(id.getAsInt()).filter(Item::isFinalBoots).isPresent()) {
                boots.add(StatLine.ofWinRate(id.getAsInt(), e.winRate(), e.games(), e.pickRate()));
            }
        }
        Map<RunePageKey, StatLine<RunePageKey>> pages = new LinkedHashMap<>();
        Map<RunePageKey, LolalyticsRunePages.Estimate> estimates = new HashMap<>();
        for (LolalyticsBuild.RunePage p : b.runes().pages()) {
            RunePageKey key = runePageKey(p, data);
            // Lolalytics liefert je Seite nur die Werte des Keystones; geschätzt aus den Einzelrunen.
            LolalyticsRunePages.Estimate estimate = LolalyticsRunePages.of(b, p);
            if (pages.putIfAbsent(key, StatLine.ofWinRate(key, estimate.winRate(), estimate.games(),
                    b.games() == 0 ? 0 : (double) estimate.games() / b.games())) == null) {
                estimates.put(key, estimate);
            }
        }
        int min = LolalyticsMinGames.rankings(b.games());
        IntPredicate isBoots = id -> data.item(id).filter(Item::isBoots).isPresent();
        LolalyticsCoreBuilds cores = new LolalyticsCoreBuilds(b.coreBuilds(), isBoots);
        RankingBox<List<Integer>> coreBuilds = coreBuilds(cores, min);
        EarlyItems firstItems = earlyItems(b, cores, 1, min);
        StatRanking<List<AbilitySlot>> skillOrders = ranking(b.skills().orders(), LolalyticsReport::maxOrder, min);
        Items items = new Items(coreBuilds,
                averageWinRate(cores.paths(), cores::isSnowball),
                RankingBox.of(StatRanking.of(boots, min), TWO_COLUMN_SLOTS, true),
                RankingBox.of(ranking(b.starters(), LolalyticsRows::ids, min), TWO_COLUMN_SLOTS, true),
                firstItems,
                earlyItems(b, cores, 2, min),
                lateItems(b, firstItemOfFirstRow(coreBuilds, cores)),
                LolalyticsLateItems.averageMinute(b),
                combos(b, cores, firstItems, data));
        Runes runes = new Runes(RankingBox.of(StatRanking.of(pages.values(), min), TOP, false), estimates,
                recommendedPage(b, data, min));
        Skills skills = new Skills(RankingBox.of(skillOrders, TOP, false),
                SkillPath.best(skillOrders,
                        ranking(b.skills().paths(), LolalyticsReport::skillDigits, min),
                        ranking(b.skills().starts(), LolalyticsReport::skillDigits, min)));
        Matchups matchups = new Matchups(
                LolalyticsCounters.of(b.matchups(), opponentLane, LolalyticsMinGames.matchups(b.games()), b.winRate()),
                // Eigene, strengere Grenze: Die Einstufung des Blind-Picks ist darauf geeicht (wie in der Pool-Analyse).
                LolalyticsBlindPick.of(b.matchups(), opponentLane, min, b.winRate()));
        return new LolalyticsReport(b.games(), b.winRate(), b.pickRate(), b.banRate(), items, runes, skills,
                RankingBox.of(ranking(b.spells(), LolalyticsRows::ids, min), TOP, true), matchups, min);
    }

    /**
     * Core-Build nach Legendary-Pfad (Boots zusammengefasst), zuerst der beste Pfad je erstem Item; siehe
     * {@link LolalyticsCoreBuilds}.
     */
    private static RankingBox<List<Integer>> coreBuilds(LolalyticsCoreBuilds cores, int min) {
        Predicate<List<Integer>> snowball = cores::isSnowball;
        StatRanking<List<Integer>> paths = StatRanking.of(cores.paths(), min, snowball);
        // Pfade mit Snowballing-Item (z. B. Mejai's) nehmen keinen der vier Plätze, sie folgen dahinter.
        List<StatLine<List<Integer>>> normal = paths.best().stream().filter(l -> !snowball.test(l.key())).toList();
        List<StatLine<List<Integer>>> shown = new ArrayList<>(cores.forDisplay(normal,
                paths.top().map(StatLine::key).orElse(null), CORE_SLOTS));
        paths.best().stream().filter(l -> snowball.test(l.key())).forEach(shown::add);
        return RankingBox.of(paths, shown, CORE_SLOTS, true, snowball);
    }

    /**
     * Erstes oder zweites Item (ohne Boots). Liefert die Seite den Itemplatz nicht (oder stammt der Cache-Eintrag von
     * vorher), wird er aus den Core-Builds abgeleitet.
     */
    private static EarlyItems earlyItems(LolalyticsBuild b, LolalyticsCoreBuilds cores, int slot, int min) {
        List<LolalyticsBuild.Entry> entries = b.itemSlots().stream().filter(s -> s.slot() == slot)
                .flatMap(s -> s.entries().stream()).toList();
        boolean derived = entries.isEmpty();
        List<StatLine<Integer>> lines = derived
                ? cores.itemAt(slot - 1, b.games())
                : lines(entries, Integer::valueOf);
        Predicate<Integer> snowball = slot == 2 ? SnowballItems::isAsSecond : SnowballItems::is;
        StatRanking<Integer> items = StatRanking.of(lines, min, snowball);
        List<StatLine<Integer>> order = SnowballItems.lastVisible(items.best(), snowball, TWO_COLUMN_SLOTS);
        return new EarlyItems(RankingBox.of(items, order, TWO_COLUMN_SLOTS, true, snowball), derived,
                averageWinRate(lines, snowball));
    }

    /** Kombinationen für jedes angezeigte erste Item; Items ohne passenden Build fehlen. */
    private static Map<Integer, Combos> combos(LolalyticsBuild b, LolalyticsCoreBuilds cores, EarlyItems firstItems,
                                               GameData data) {
        Map<Integer, Combos> combos = new LinkedHashMap<>();
        Predicate<List<Integer>> snowball = cores::isSnowball;
        Map<Integer, Double> missing = secondItemFactors(b, cores);
        for (RankingBox.Row<Integer> row : firstItems.box().rows()) {
            int games = row.line().games();
            int min = LolalyticsMinGames.combos(games);
            cores.after(row.line().key(), games).ifPresent(f -> {
                StatRanking<List<Integer>> builds = StatRanking.of(f.builds(), min, snowball);
                StatRanking<Integer> second = secondItems(f.second(), min, missing);
                List<StatLine<Integer>> boots = f.boots().stream()
                        .filter(l -> data.item(l.key()).filter(Item::isFinalBoots).isPresent()).toList();
                RankingBox<List<Integer>> buildBox = RankingBox.of(builds, builds.best(), CORE_SLOTS, true, snowball)
                        .dimmedWithoutBest();
                combos.put(row.line().key(), new Combos(buildBox,
                        RankingBox.of(second, SnowballItems.lastVisible(second.best(), SnowballItems::isAsSecond, TWO_COLUMN_SLOTS),
                                TWO_COLUMN_SLOTS, true, SnowballItems::isAsSecond).dimmedWithoutBest(),
                        RankingBox.of(StatRanking.of(boots, min), TWO_COLUMN_SLOTS, true).dimmedWithoutBest(),
                        f.winRate(), lateItems(b, Set.of(row.line().key()))));
            });
        }
        return combos;
    }

    /**
     * Zweite Items nach einem ersten Item. Die Mindest-Stichprobe gilt für die auf den Itemplatz 2 hochgerechneten Spiele
     * ({@link #secondItemFactors}); wer sie nur so erreicht, braucht {@link LolalyticsMinGames#PROJECTED} gemessene Spiele.
     * Reihenfolge und Winrate stammen unverändert aus den gemessenen Spielen.
     */
    private static StatRanking<Integer> secondItems(List<StatLine<Integer>> lines, int min, Map<Integer, Double> missing) {
        StatRanking<Integer> measured = StatRanking.of(lines, LolalyticsMinGames.ABSOLUTE, SnowballItems::isAsSecond);
        return new StatRanking<>(measured.mostFrequent(), measured.best().stream()
                .filter(l -> l.games() >= min || l.games() >= LolalyticsMinGames.PROJECTED
                        && l.games() * missing.getOrDefault(l.key(), 1.0) >= min)
                .toList(), min);
    }

    /**
     * Je zweitem Item: Spiele auf Itemplatz 2 geteilt durch die Spiele in den Core-Builds, mindestens 1. Die Core-Builds
     * enthalten nur Spiele mit drei fertigen Items und höchstens die häufigsten Zeilen. Seltene Items verteilen sich auf
     * viele kleine Zeilen und verlieren dabei mehr (Aatrox: Endless Hunger 64 %, Sundered Sky 13 %), ohne Ausgleich
     * erreichten sie nach keinem ersten Item die Mindest-Stichprobe. Ohne Liste für den Itemplatz leer.
     */
    private static Map<Integer, Double> secondItemFactors(LolalyticsBuild b, LolalyticsCoreBuilds cores) {
        Map<Integer, Integer> slotGames = new HashMap<>();
        b.itemSlots().stream().filter(s -> s.slot() == 2).flatMap(s -> s.entries().stream())
                .forEach(e -> LolalyticsRows.id(e.key()).ifPresent(id -> slotGames.merge(id, e.games(), Integer::sum)));
        Map<Integer, Double> factors = new HashMap<>();
        for (StatLine<Integer> line : cores.itemAt(1, b.games())) {
            factors.put(line.key(), Math.max(1, (double) slotGames.getOrDefault(line.key(), 0) / line.games()));
        }
        return factors;
    }

    /** Nach Spielen gewichtete Winrate der Zeilen ohne Ausreißer; {@code null} ohne Spiele. */
    private static <K> Double averageWinRate(List<StatLine<K>> lines, Predicate<K> outlier) {
        long games = 0;
        long wins = 0;
        for (StatLine<K> line : lines) {
            if (!outlier.test(line.key())) {
                games += line.games();
                wins += line.wins();
            }
        }
        return games == 0 ? null : (double) wins / games;
    }

    private static RunePageKey runePageKey(LolalyticsBuild.RunePage p, GameData data) {
        int primary = p.primary().isEmpty() ? 0 : data.rune(p.primary().get(0)).map(Rune::treeId).orElse(0);
        int sub = p.sub().isEmpty() ? 0 : data.rune(p.sub().get(0)).map(Rune::treeId).orElse(0);
        return new RunePageKey(primary, sub, p.primary(), p.sub(), p.shards());
    }

    private static Optional<RecommendedPage> recommendedPage(LolalyticsBuild b, GameData data, int min) {
        return LolalyticsRunePages.recommend(b, data::rune, min)
                .map(rec -> new RecommendedPage(runePageKey(rec.page(), data), rec));
    }

    /** Erstes Item (ohne Boots) des obersten angezeigten Builds; leer ohne Builds. */
    private static Set<Integer> firstItemOfFirstRow(RankingBox<List<Integer>> builds, LolalyticsCoreBuilds cores) {
        return builds.rows().stream().findFirst()
                .flatMap(row -> cores.legendaries(row.line().key()).stream().findFirst())
                .map(Set::of).orElse(Set.of());
    }

    /**
     * Häufigste und seltene, aber starke Items auf den Itemplätzen 3–5. Nur das erste Item fehlt: Zweite Items des Core-Builds werden oft auch
     * später gekauft (Jarvan IV: Death's Dance) und sollen hier stehen (Nutzerwunsch).
     */
    private static LolalyticsLateItems.Selection lateItems(LolalyticsBuild b, Collection<Integer> firstItem) {
        return LolalyticsLateItems.select(LolalyticsLateItems.lateSlots(b), firstItem, LolalyticsMinGames.ABSOLUTE,
                LATE_ITEMS, STRONG_LATE_ITEMS, b.games());
    }

    private static <K> StatRanking<K> ranking(List<LolalyticsBuild.Entry> entries, Function<String, K> key, int minGames) {
        return StatRanking.of(lines(entries, key), minGames);
    }

    private static <K> List<StatLine<K>> lines(List<LolalyticsBuild.Entry> entries, Function<String, K> key) {
        List<StatLine<K>> lines = new ArrayList<>();
        for (LolalyticsBuild.Entry e : entries) {
            try {
                lines.add(StatLine.ofWinRate(key.apply(e.key()), e.winRate(), e.games(), e.pickRate()));
            } catch (IllegalArgumentException unknownFormat) {
                // Einzelne Zeile in unbekanntem Format auslassen, statt die ganze Statistik zu verlieren.
            }
        }
        return lines;
    }

    /** {@code QWE} → Fähigkeiten in Max-Reihenfolge. */
    private static List<AbilitySlot> maxOrder(String key) {
        return key.chars().mapToObj(c -> AbilitySlot.valueOf(String.valueOf((char) c))).toList();
    }

    /** {@code 213114} → Fähigkeiten in Skill-Reihenfolge (1 = Q … 4 = R). */
    private static List<AbilitySlot> skillDigits(String key) {
        return key.chars().mapToObj(c -> AbilitySlot.fromSkillSlot(c - '0')).toList();
    }
}
