package com.leaguetool.web;

import com.leaguetool.data.clears.JungleClears;
import com.leaguetool.data.lolalytics.LolalyticsBuild.LengthBucket;
import com.leaguetool.data.lolalytics.LolalyticsBuild.RunePage;
import com.leaguetool.data.opgg.OpggLaneClient;
import com.leaguetool.draft.LaneModel;
import com.leaguetool.draft.LanePlan;
import com.leaguetool.draft.LaneReport;
import com.leaguetool.model.Champion;
import com.leaguetool.stats.lolalytics.LaneAdvice;
import com.leaguetool.stats.lolalytics.LaneItems;
import com.leaguetool.util.Json;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** JSON-Form des Abschnitts „Lane-Verlauf“. */
final class LaneDto {

    private LaneDto() {
    }

    /** Verlauf aller Lanes; {@code scale} sind die Schwellen des Modells, damit die Anzeige keine eigenen pflegt. */
    static Map<String, Object> lanes(LaneReport report) {
        return Json.obj("roles", report.duels().stream().map(LaneDto::duel).toList(),
                "botlane", report.botlane().map(LaneDto::duo).orElse(null),
                "scale", Json.obj("even", LaneModel.EVEN_LEAD, "clear", LaneModel.CLEAR_LEAD),
                "duelLevels", LaneModel.DUEL_LEVELS,
                "lengthStartMinutes", LengthBucket.START_MINUTES);
    }

    private static Map<String, Object> duel(LaneReport.Duel duel) {
        LaneModel.Lane lane = duel.lane();
        return Json.obj("role", lane.role().name(), "ally", lane.ally().champion(), "enemy", lane.enemy().champion(),
                "curve", curve(lane.curve()), "duel", lane.duel(), "plan", plan(duel.plan()),
                "scaling", Json.obj("ally", ScalingDto.curve(lane.ally().champion(), lane.role()),
                        "enemy", ScalingDto.curve(lane.enemy().champion(), lane.role())),
                "openPlan", plan(duel.openPlan()),
                "tips", duel.tips().stream().map(t -> Json.obj("good", t.good(), "text", t.text())).toList());
    }

    private static Map<String, Object> duo(LaneReport.Duo duo) {
        return Json.obj("curve", curve(duo.curve()), "plan", plan(duo.plan()));
    }

    private static Map<String, Object> plan(LanePlan plan) {
        return Json.obj("title", plan.title(), "text", plan.text());
    }

    private static Map<String, Object> curve(LaneModel.Curve curve) {
        return Json.obj("levelMinutes", curve.levelMinutes(), "spread", curve.spread(),
                "shares", curve.shares().stream().map(s -> Json.obj("champion", s.pick().champion(), "ally", s.ally(),
                        "value", s.value(), "late", s.late(), "thin", s.thin())).toList(),
                "others", curve.others(),
                "pairs", curve.pairs().stream().map(p -> Json.obj("ally", p.ally().champion(), "enemy", p.enemy().champion(),
                        "value", p.value())).toList());
    }

    static Map<String, Object> guide(OpggLaneClient.LaneGuide g) {
        return Json.obj("lane", g.lane(), "soloKill", g.soloKill(), "tip", g.tip());
    }

    static Map<String, Object> advice(LaneAdvice.Advice a, Optional<LaneItems.Items> items) {
        return Json.obj("keystone", a.keystone().map(c -> choice(c, List.of(c.standard()), List.of(c.best()))).orElse(null),
                "page", a.page().map(LaneDto::page).orElse(null), "assembled", a.assembled(), "standardPage", a.standardPage().map(LaneDto::page).orElse(null),
                "skills", a.skills().map(c -> choice(c, c.standard(), c.best())).orElse(null),
                "starters", a.starters().map(c -> choice(c, items(c.standard()), items(c.best()))).orElse(null),
                "moreRunes", more(a.moreRunes()), "items", items.map(LaneDto::build).orElse(null));
    }

    private static Map<String, Object> page(RunePage p) {
        return Json.obj("primary", p.primary(), "sub", p.sub(), "shards", p.shards());
    }

    private static Map<String, Object> build(LaneItems.Items i) {
        return Json.obj("build", i.build(), "added", i.added(), "removed", i.removed(),
                "more", more(i.more()), "team", fits(i.team()), "situational", fits(i.situational()));
    }

    private static List<Map<String, Object>> fits(List<LaneItems.Fit> fits) {
        return fits.stream().map(f -> Json.obj("item", f.item(), "share", f.share(), "usual", f.usual(), "because", f.because())).toList();
    }

    private static List<Map<String, Object>> more(List<LaneItems.More> more) {
        return more.stream().map(m -> Json.obj("item", m.item(), "share", m.share(), "usual", m.usual())).toList();
    }

    private static Map<String, Object> choice(LaneAdvice.Choice<?> c, Object standard, Object best) {
        return Json.obj("standard", standard, "best", best, "changed", !c.best().equals(c.standard()), "gain", c.gain(),
                "games", c.games());
    }

    private static List<Integer> items(String key) {
        return Arrays.stream(key.split("_")).filter(s -> !s.isEmpty()).map(Integer::valueOf).toList();
    }

    static Map<String, Object> clears(JungleClears.Table table, Champion ally, Champion enemy, String patch) {
        return Json.obj("ally", clear(table, ally, patch), "enemy", clear(table, enemy, patch));
    }

    /** {@code null}, wenn die Tabelle den Champion in keiner Saison führt. */
    private static Map<String, Object> clear(JungleClears.Table table, Champion champion, String patch) {
        JungleClears.Clear c = table.clears().get(JungleClears.nameKey(champion.englishName()));
        return c == null ? null : Json.obj("seconds", c.seconds(), "patch", c.patch(), "path", c.path(), "link", c.link(),
                "season", c.season(), "converted", c.converted(), "old", JungleClears.outdated(c, patch));
    }
}
