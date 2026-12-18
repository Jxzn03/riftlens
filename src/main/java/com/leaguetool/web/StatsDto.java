package com.leaguetool.web;

import com.leaguetool.data.GameData;
import com.leaguetool.stats.lolalytics.LolalyticsBlindPick;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.stats.lolalytics.LolalyticsCounters;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.stats.lolalytics.LolalyticsLateItems;
import com.leaguetool.stats.lolalytics.LolalyticsMinGames;
import com.leaguetool.stats.lolalytics.LolalyticsPairings;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import com.leaguetool.stats.lolalytics.LolalyticsReport;
import com.leaguetool.stats.lolalytics.LolalyticsRunePages;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.Role;
import com.leaguetool.stats.RankingBox;
import com.leaguetool.stats.RunePageKey;
import com.leaguetool.stats.StatLine;
import com.leaguetool.stats.WilsonScore;
import com.leaguetool.stats.WinStats;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.leaguetool.util.Json.obj;

/** JSON-Strukturen der Statistik: Champions-Tabelle, Report, Counters und Pairings. */
final class StatsDto {

    private StatsDto() {
    }

    private static Map<String, Object> win(WinStats s) {
        return obj("games", s.games(), "wins", s.wins(), "winRate", s.winRate(),
                "lower", s.wilsonLower(), "upper", s.wilsonUpper());
    }

    /**
     * Wie {@link #win}, wenn die Quelle nur Winrate und Spiele liefert: Die Winrate bleibt exakt wie geliefert, nur
     * Siege und Intervall sind zurückgerechnet.
     */
    private static Map<String, Object> exactWin(int games, double winRate) {
        int wins = StatLine.wins(games, winRate);
        return obj("games", games, "wins", wins, "winRate", winRate,
                "lower", WilsonScore.lowerBound(wins, games), "upper", WilsonScore.upperBound(wins, games));
    }

    private static Map<String, Object> statLine(StatLine<?> l) {
        Map<String, Object> m = win(l);
        m.put("pickRate", l.pickRate());
        return m;
    }

    private static List<String> slots(List<AbilitySlot> order) {
        return order.stream().map(AbilitySlot::label).toList();
    }

    private static Map<String, Object> runePage(RunePageKey key, LolalyticsRunePages.Estimate estimate) {
        Map<String, Object> m = obj("primary", key.primaryPerks(), "sub", key.subPerks(), "shardIds", key.shards());
        m.put("estimated", estimate.estimated());
        m.put("runeStats", estimate.runes().stream()
                .map(s -> obj("id", s.id(), "winRate", s.winRate(), "games", s.games())).toList());
        return m;
    }

    /** Eine Box der Match-Statistik ({@link RankingBox}). */
    private static <K> Map<String, Object> ranking(RankingBox<K> box, Function<K, Object> keyView) {
        Function<RankingBox.Row<K>, Map<String, Object>> view = row -> {
            Map<String, Object> m = statLine(row.line());
            m.put("key", keyView.apply(row.line().key()));
            if (row.snowball()) {
                m.put("snowball", true);
            }
            if (row.belowMin()) {
                m.put("belowMin", true);
            }
            return m;
        };
        return obj("best", box.best(), "minGames", box.minGames(), "lines", box.rows().stream().map(view).toList(),
                "mostPlayed", box.mostPlayed().map(view).orElse(null));
    }

    // ------------------------------------------------------------------ Lolalytics

    /** Lolalytics-Lane → Beschriftung der Rolle (z. B. {@code middle} → „Mid“). */
    private static final Map<String, String> LANE_LABELS = Arrays.stream(Role.values())
            .collect(Collectors.toUnmodifiableMap(LolalyticsClient::lane, Role::label));

    /** Beschriftung einer Lolalytics-Lane oder {@code null}, wenn sie keiner Rolle entspricht. */
    static String laneLabel(String lane) {
        return lane == null ? null : LANE_LABELS.get(lane);
    }

    /** Zeile der Champions-Tabelle. */
    static Map<String, Object> lolalyticsChampionStat(LolalyticsFullTierList.Row row, Double strength) {
        Map<String, Object> m = exactWin(row.games(), row.winRate());
        m.put("pickRate", row.pickRate());
        m.put("banRate", row.banRate());
        m.put("pbi", row.tierRank() == 0 ? null : row.pbi());   // ohne Tier liefert die Seite keinen PBI, nur 0
        m.put("strength", strength);
        m.put("tier", row.tier());
        m.put("tierRank", row.tierRank() == 0 ? null : row.tierRank());
        m.put("lane", LANE_LABELS.getOrDefault(row.lane(), row.lane()));
        return m;
    }

    /** Match-Statistik eines Champions ({@link LolalyticsReport}). */
    static Map<String, Object> lolalyticsReport(LolalyticsBuild b, GameData data, String opponentLane) {
        LolalyticsReport r = LolalyticsReport.of(b, data, opponentLane);
        Map<String, Object> json = exactWin(r.games(), r.winRate());
        json.put("pickRate", r.pickRate());
        json.put("banRate", r.banRate());
        // average: Winrate aller Zeilen der Box; Builds und spätere Items liegen im Schnitt über der Winrate des Champions.
        Map<String, Object> coreBuilds = ranking(r.coreBuilds(), ids -> ids);
        coreBuilds.put("average", r.coreWinRate());
        json.put("coreBuilds", coreBuilds);
        json.put("boots", ranking(r.boots(), List::of));
        json.put("starters", ranking(r.starters(), ids -> ids));
        Map<String, Object> runePages = ranking(r.runePages(), key -> runePage(key, r.estimates().get(key)));
        r.recommendedPage().ifPresent(page -> runePages.put("recommended", recommendedRunePage(page)));
        json.put("runePages", runePages);
        json.put("skillOrders", ranking(r.skillOrders(), StatsDto::slots));
        json.put("spellCombos", ranking(r.spellCombos(), ids -> ids));
        json.put("counters", counters(r.counters(), r.blind()));
        json.put("skillPath", slots(r.skillPath().levels()));
        json.put("skillPathMeasured", r.skillPath().measured());   // von Lolalytics gemessene Level, Rest abgeleitet
        json.put("lateItems", lateItems(r.lateItems().frequent()));
        json.put("rareLateItems", lateItems(r.lateItems().rareStrong()));
        json.put("firstItems", earlyItems(r.firstItems()));
        json.put("secondItems", earlyItems(r.secondItems()));
        Map<String, Object> combos = new LinkedHashMap<>();
        r.combos().forEach((item, c) -> combos.put(String.valueOf(item), combos(c)));
        json.put("combos", combos);
        json.put("lateItemsMinute", r.lateItemsMinute());
        json.put("minGames", r.minGames());   // Mindest-Stichprobe aller Ranglisten, Anzeige im Kartenkopf
        return json;
    }

    /** Erstes oder zweites Item als Rangliste wie die übrigen Boxen; {@code derived} = aus den Core-Builds abgeleitet. */
    private static Map<String, Object> earlyItems(LolalyticsReport.EarlyItems items) {
        Map<String, Object> json = ranking(items.box(), List::of);
        json.put("derived", items.derived());
        json.put("average", items.winRate());
        return json;
    }

    /** Kombinationen nach einem ersten Item: drei Boxen, späte Items und die Winrate aller dieser Builds als Vergleichswert. */
    private static Map<String, Object> combos(LolalyticsReport.Combos c) {
        return obj("average", c.winRate(), "builds", ranking(c.builds(), ids -> ids),
                "second", ranking(c.second(), List::of), "boots", ranking(c.boots(), List::of),
                "lateItems", lateItems(c.lateItems().frequent()), "rareLateItems", lateItems(c.lateItems().rareStrong()));
    }

    /**
     * Empfohlene Runenseite wie die übrigen, dazu {@code winRate} (geschätzt), {@code replaced} (neue und ersetzte ID mit
     * beiden Winrates an dieser Stelle) und {@code delta} gegenüber Meistgespielt.
     */
    private static Map<String, Object> recommendedRunePage(LolalyticsReport.RecommendedPage page) {
        LolalyticsRunePages.Recommendation rec = page.recommendation();
        Map<String, Object> m = runePage(page.key(), rec.estimate());
        m.put("winRate", rec.estimate().winRate());
        m.put("replaced", rec.swaps().stream().map(s -> obj("id", s.id(), "replaces", s.replaces(), "winRate", s.winRate(),
                "replacedWinRate", Double.isNaN(s.replacedWinRate()) ? null : s.replacedWinRate(),
                "shardSlot", s.shard().map(Enum::ordinal).orElse(null))).toList());
        m.put("delta", rec.delta());
        return m;
    }

    private static List<Map<String, Object>> lateItems(List<LolalyticsLateItems.Line> lines) {
        return lines.stream().map(StatsDto::lateItem).toList();
    }

    private static Map<String, Object> lateItem(LolalyticsLateItems.Line l) {
        return obj("item", l.item(), "winRate", l.winRate(), "pickRate", l.pickRate(), "games", l.games(),
                "snowball", l.snowball(), "lift", l.lift(),
                "slots", l.slots().stream().map(s -> obj("slot", s.slot(), "games", s.games())).toList());
    }

    /** Counters aus Sicht des Gegners: beste und schlechteste Picks gegen den Champion (siehe {@link LolalyticsCounters}). */
    private static Map<String, Object> counters(LolalyticsCounters c, LolalyticsBlindPick blind) {
        return obj("lane", LANE_LABELS.getOrDefault(c.lane(), c.lane()), "minGames", c.minGames(), "damping", c.damping(),
                "best", counterLines(c.best()), "worst", counterLines(c.worst()), "delta", counterLines(c.delta()),
                "blind", blindPick(blind));
    }

    /** Blind-Pick-Sicherheit (siehe {@link LolalyticsBlindPick}); {@code null} bei zu wenigen Matchups. */
    static Map<String, Object> blindPick(LolalyticsBlindPick b) {
        if (b == null) {
            return null;
        }
        return obj("matchups", b.matchups(), "spread", b.spread(), "level", b.level().name(),
                "counterEffect", b.counterEffect(), "counterWinRate", b.counterWinRate(),
                "counters", b.counters().stream().map(c -> obj("champion", c.champion(), "games", c.games(), "effect", c.effect())).toList());
    }

    private static List<Map<String, Object>> counterLines(List<LolalyticsCounters.Line> lines) {
        return lines.stream().map(l -> obj("champion", l.champion(), "winRate", l.winRate(), "games", l.games(),
                "delta1", l.delta1(), "delta2", l.delta2(), "rating", l.rating(), "pick", l.pick())).toList();
    }

    /**
     * Pairings eines Champions mit Mitspielern jeder anderen Lane (siehe {@link LolalyticsPairings}).
     *
     * @param lane          Lane des Champions
     * @param championGames Spiele des Champions auf dieser Lane (Mindestspiele: {@link LolalyticsMinGames#matchups})
     */
    static Map<String, Object> pairings(LolalyticsPairs teammates, String lane, int championGames) {
        int min = LolalyticsMinGames.matchups(championGames);
        List<Map<String, Object>> lanes = new ArrayList<>();
        for (Role role : Role.values()) {
            String mateLane = LolalyticsClient.lane(role);
            if (mateLane.equals(lane)) {
                continue;
            }
            LolalyticsPairings p = LolalyticsPairings.of(teammates, lane, mateLane, min);
            lanes.add(obj("lane", mateLane, "label", role.label(), "damping", p.damping(),
                    "best", pairingLines(p.best()), "worst", pairingLines(p.worst()), "all", pairingLines(p.all()),
                    "synergyBest", pairingLines(p.synergyBest()), "synergyWorst", pairingLines(p.synergyWorst())));
        }
        return obj("lane", LANE_LABELS.getOrDefault(lane, lane), "minGames", min, "defaultLane", LolalyticsPairings.partnerLane(lane), "lanes", lanes);
    }

    private static List<Map<String, Object>> pairingLines(List<LolalyticsPairings.Line> lines) {
        return lines.stream().map(l -> obj("champion", l.champion(), "winRate", l.winRate(), "games", l.games(),
                "delta1", l.delta1(), "delta2", l.delta2(), "synergy", l.synergy(), "duo", l.duo())).toList();
    }
}
