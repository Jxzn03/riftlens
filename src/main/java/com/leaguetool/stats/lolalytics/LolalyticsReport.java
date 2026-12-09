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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;
import java.util.function.IntPredicate;

/**
 * Auswertung einer Champion-Seite für die Match-Statistik: Boxen der Ranglisten, Counters, Skillung, Items und
 * Runenempfehlung.
 *
 * @param games         Spiele des Champions im Filter; Bezugsgröße der Pickraten in den Ranglisten
 * @param winRate       Winrate des Champions, wie geliefert
 * @param starters      Startitems
 * @param boots         erste fertige Boots
 * @param coreBuilds    die ersten drei Items (Kaufreihenfolge, Pfade ohne Boots zusammengefasst)
 * @param skillOrders   Max-Reihenfolge Q/W/E
 * @param spellCombos   Summoner-Spell-Paare
 * @param estimates     geschätzte Werte je Runenseite aus {@code runePages}
 * @param blind         Blind-Pick-Sicherheit des Champions; {@code null} bei zu wenigen Matchups mit Delta 2
 * @param lateItemsMinute durchschnittliche Kaufminute der späten Items, {@code null} ohne Angabe
 * @param minGames      Mindest-Stichprobe aller Ranglisten
 */
public record LolalyticsReport(int games, double winRate, double pickRate, double banRate,
                               RankingBox<List<Integer>> coreBuilds,
                               RankingBox<Integer> boots,
                               RankingBox<List<Integer>> starters,
                               RankingBox<RunePageKey> runePages,
                               RankingBox<List<AbilitySlot>> skillOrders,
                               RankingBox<List<Integer>> spellCombos,
                               Map<RunePageKey, LolalyticsRunePages.Estimate> estimates,
                               Optional<RecommendedPage> recommendedPage,
                               LolalyticsCounters counters,
                               LolalyticsBlindPick blind,
                               SkillPath.Choice skillPath,
                               List<LolalyticsLateItems.Line> lateItems,
                               Integer lateItemsMinute,
                               EarlyItems firstItems,
                               EarlyItems secondItems,
                               int minGames) {

    /** So viele Einträge zeigt eine Box. */
    private static final int TOP = 3;
    /** Core-Build: so viele verschiedene Builds werden gezeigt. */
    private static final int CORE_SLOTS = 4;
    /** Boots, Startitems und erstes/zweites Item stehen in zwei Spalten. */
    private static final int TWO_COLUMN_SLOTS = 6;
    private static final int LATE_ITEMS = 8;

    /** Empfohlene Variante der meistgespielten Runenseite ({@link LolalyticsRunePages#recommend}) mit ihrem Schlüssel. */
    public record RecommendedPage(RunePageKey key, LolalyticsRunePages.Recommendation recommendation) {
    }

    /** @param derived der Itemplatz fehlt auf der Seite und ist aus den Core-Builds abgeleitet */
    public record EarlyItems(RankingBox<Integer> box, boolean derived) {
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
        RankingBox<List<Integer>> coreBuilds = coreBuilds(b, isBoots, min);
        StatRanking<List<AbilitySlot>> skillOrders = ranking(b.skills().orders(), LolalyticsReport::maxOrder, min);
        return new LolalyticsReport(b.games(), b.winRate(), b.pickRate(), b.banRate(),
                coreBuilds,
                RankingBox.of(StatRanking.of(boots, min), TWO_COLUMN_SLOTS, true),
                RankingBox.of(ranking(b.starters(), LolalyticsRows::ids, min), TWO_COLUMN_SLOTS, true),
                RankingBox.of(StatRanking.of(pages.values(), min), TOP, false),
                RankingBox.of(skillOrders, TOP, false),
                RankingBox.of(ranking(b.spells(), LolalyticsRows::ids, min), TOP, true),
                estimates,
                recommendedPage(b, data, min),
                LolalyticsCounters.of(b.matchups(), opponentLane, LolalyticsMinGames.matchups(b.games()), b.winRate()),
                // Eigene, strengere Grenze: Die Einstufung des Blind-Picks ist darauf geeicht (wie in der Pool-Analyse).
                LolalyticsBlindPick.of(b.matchups(), opponentLane, min, b.winRate()),
                SkillPath.best(skillOrders,
                        ranking(b.skills().paths(), LolalyticsReport::skillDigits, min),
                        ranking(b.skills().starts(), LolalyticsReport::skillDigits, min)),
                lateItems(b, coreBuilds),
                LolalyticsLateItems.averageMinute(b),
                earlyItems(b, 1, isBoots, min),
                earlyItems(b, 2, isBoots, min),
                min);
    }

    /**
     * Core-Build nach Legendary-Pfad (Boots zusammengefasst), zuerst der beste Pfad je erstem Item; siehe
     * {@link LolalyticsCoreBuilds}.
     */
    private static RankingBox<List<Integer>> coreBuilds(LolalyticsBuild b, IntPredicate isBoots, int min) {
        StatRanking<List<Integer>> paths = StatRanking.of(LolalyticsCoreBuilds.merge(b.coreBuilds(), isBoots), min);
        // Pfade mit Snowballing-Item (z. B. Mejai's) nehmen keinen der vier Plätze, sie folgen dahinter.
        List<StatLine<List<Integer>>> normal = paths.best().stream().filter(l -> !SnowballItems.anyIn(l.key())).toList();
        List<StatLine<List<Integer>>> shown = new ArrayList<>(LolalyticsCoreBuilds.forDisplay(normal,
                paths.top().map(StatLine::key).orElse(null), isBoots, CORE_SLOTS));
        paths.best().stream().filter(l -> SnowballItems.anyIn(l.key())).forEach(shown::add);
        return RankingBox.of(paths, shown, CORE_SLOTS, true, SnowballItems::anyIn);
    }

    /**
     * Erstes oder zweites Item (ohne Boots). Liefert die Seite den Itemplatz nicht (oder stammt der Cache-Eintrag von
     * vorher), wird er aus den Core-Builds abgeleitet.
     */
    private static EarlyItems earlyItems(LolalyticsBuild b, int slot, IntPredicate isBoots, int min) {
        List<LolalyticsBuild.Entry> entries = b.itemSlots().stream().filter(s -> s.slot() == slot)
                .flatMap(s -> s.entries().stream()).toList();
        boolean derived = entries.isEmpty();
        StatRanking<Integer> items = derived
                ? StatRanking.of(LolalyticsCoreBuilds.itemAt(b.coreBuilds(), isBoots, slot - 1, b.games()), min)
                : ranking(entries, Integer::valueOf, min);
        List<StatLine<Integer>> order = SnowballItems.lastVisible(items.best(), SnowballItems::is, TWO_COLUMN_SLOTS);
        return new EarlyItems(RankingBox.of(items, order, TWO_COLUMN_SLOTS, true, SnowballItems::is), derived);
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

    /** Häufigste Items auf den Itemplätzen nach dem Core-Build; was schon im angezeigten Core-Build steckt, fällt weg. */
    private static List<LolalyticsLateItems.Line> lateItems(LolalyticsBuild b, RankingBox<List<Integer>> coreBuilds) {
        List<Integer> core = coreBuilds.rows().stream().findFirst().map(row -> row.line().key()).orElse(List.of());
        return LolalyticsLateItems.of(LolalyticsLateItems.lateSlots(b), core, LolalyticsMinGames.ABSOLUTE, LATE_ITEMS, b.games());
    }

    private static <K> StatRanking<K> ranking(List<LolalyticsBuild.Entry> entries, Function<String, K> key, int minGames) {
        List<StatLine<K>> lines = new ArrayList<>();
        for (LolalyticsBuild.Entry e : entries) {
            try {
                lines.add(StatLine.ofWinRate(key.apply(e.key()), e.winRate(), e.games(), e.pickRate()));
            } catch (IllegalArgumentException unknownFormat) {
                // Einzelne Zeile in unbekanntem Format auslassen, statt die ganze Statistik zu verlieren.
            }
        }
        return StatRanking.of(lines, minGames);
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
