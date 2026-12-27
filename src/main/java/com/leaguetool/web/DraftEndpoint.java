package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.draft.DraftAnalyzer;
import com.leaguetool.draft.DraftAnalyzer.ChampionResult;
import com.leaguetool.draft.DraftAnalyzer.PairResult;
import com.leaguetool.draft.DraftAnalyzer.Result;
import com.leaguetool.draft.DraftDataLoader;
import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftDataset.Stat;
import com.leaguetool.draft.DraftEvaluator;
import com.leaguetool.draft.DraftEvaluator.Detail;
import com.leaguetool.draft.DraftEvaluator.Evaluation;
import com.leaguetool.draft.DraftEvaluator.SlotRole;
import com.leaguetool.draft.DraftEvaluator.Suggestion;
import com.leaguetool.draft.FearlessSeries;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.draft.TeamProfile;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Der Endpunkt {@code POST /api/draft}: liest die Anfrage, lässt {@link DraftEvaluator} bewerten und baut die Antwort. */
final class DraftEndpoint {

    /** Sperren einer Fearless-Serie: höchstens zehn Picks je Spiel und {@code FearlessSeries.MAX_GAMES} Spiele. */
    private static final int MAX_LOCKED = 10 * FearlessSeries.MAX_GAMES;
    private static final int MAX_MIN_GAMES = 100_000;
    private static final double MAX_MIN_PICK_RATE = 0.2;

    private final WebContext ctx;
    private final DraftEvaluator evaluator = new DraftEvaluator();

    DraftEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    Object handle(LolalyticsClient client, JsonNode body, LolalyticsSegment segment, LolalyticsPeriod period) throws IOException {
        GameData data = ctx.awaitData();
        DraftEvaluator.Query query = query(body, data, segment, period);
        try {
            return response(evaluator.evaluate(client, query, champions(data), (done, total) -> ctx.publish("draft-progress",
                    Json.obj("requestId", query.requestId(), "done", done, "total", total))), query.forEnemy());
        } catch (DraftDataLoader.SupersededException e) {
            throw new ApiException(409, e.getMessage());
        } catch (DraftEvaluator.InvalidDraftException e) {
            throw new ApiException(400, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ Anfrage

    private static DraftEvaluator.Query query(JsonNode body, GameData data, LolalyticsSegment segment, LolalyticsPeriod period) {
        List<Slot> ally = BoardInput.slots(body.path("ally"), data);
        List<Slot> enemy = BoardInput.slots(body.path("enemy"), data);
        Set<Integer> bans = BoardInput.bans(body.path("bans"), data);
        BoardInput.requireDistinct(ally, enemy);
        Set<Integer> locked = BoardInput.championKeys(body.path("locked"), data, MAX_LOCKED, "Höchstens " + MAX_LOCKED + " gesperrte Champions.");
        // Schneller Modus: Das Frontend fragt danach vollständig nach.
        return new DraftEvaluator.Query(ally, enemy, bans, locked, "enemy".equals(body.path("side").asText()), segment, period,
                filter(body), body.path("quick").asBoolean(), body.path("client").asText(""), body.path("requestId").asInt());
    }

    private static DraftEvaluator.Filter filter(JsonNode body) {
        JsonNode minGames = body.path("minGames");
        JsonNode minPickRate = body.path("minPickRate");
        return new DraftEvaluator.Filter(body.path("ignoreChampionWinRates").asBoolean(), body.path("rarePicks").asBoolean(),
                minGames.isNumber() ? Integer.valueOf(Math.max(0, Math.min(MAX_MIN_GAMES, minGames.asInt()))) : null,
                minPickRate.isNumber() ? Double.valueOf(Math.max(0, Math.min(MAX_MIN_PICK_RATE, minPickRate.asDouble()))) : null,
                body.path("similarChampions").asBoolean(true));
    }

    private static DraftEvaluator.Champions champions(GameData data) {
        return new DraftEvaluator.Champions() {
            @Override
            public String name(int key) {
                return data.championName(key);
            }

            @Override
            public double attackRange(int key) {
                return data.championByKey(key).map(c -> c.stats().attackRange()).orElse(0.0);
            }
        };
    }

    // ------------------------------------------------------------------ Antwort

    private static Map<String, Object> response(Evaluation e, boolean forEnemy) {
        return Json.obj(
                "patch", e.patch(),
                "side", forEnemy ? "enemy" : "ally",
                "complete", e.complete(),
                "minGames", e.minGames(),
                "minPickRate", e.minPickRate(),
                "defaultMinPickRate", DraftAnalyzer.COMMON_MIN_PICK_RATE,
                "minLaneShare", e.minLaneShare(),
                "slots", Json.obj("ally", e.ally().stream().map(DraftEndpoint::slot).toList(),
                        "enemy", e.enemy().stream().map(DraftEndpoint::slot).toList()),
                "analysis", analysis(e.analysis()),
                "profiles", Json.obj("ally", profile(e.allyProfile()), "enemy", profile(e.enemyProfile())),
                "lanes", LaneDto.lanes(e.lanes()),
                "scaling", e.scaling(),
                "openRoles", e.openRoles().stream().map(Role::name).toList(),
                "suggestions", e.suggestions().stream().map(DraftEndpoint::suggestion).toList(),
                "warnings", e.warnings());
    }

    private static Map<String, Object> slot(SlotRole slot) {
        return Json.obj("champion", slot.champion(), "role", slot.role().name(), "auto", slot.auto(),
                "probabilities", byRoleName(slot.probabilities()), "shares", byRoleName(slot.shares()));
    }

    private static Map<String, Double> byRoleName(Map<Role, Double> values) {
        Map<String, Double> named = new LinkedHashMap<>();
        values.forEach((role, value) -> named.put(role.name(), value));
        return named;
    }

    private static Map<String, Object> analysis(Result r) {
        return Json.obj(
                "winRate", r.winRate(), "totalRating", r.totalRating(), "championRating", r.championRating(),
                "duoRating", r.duoRating(), "matchupRating", r.matchupRating(),
                "allyChampions", r.champions().stream().map(DraftEndpoint::champion).toList(),
                "enemyChampions", r.opponentChampions().stream().map(DraftEndpoint::champion).toList(),
                "allyDuos", r.duos().stream().map(DraftEndpoint::pair).toList(),
                "enemyDuos", r.opponentDuos().stream().map(DraftEndpoint::pair).toList(),
                "matchups", r.matchups().stream().map(DraftEndpoint::pair).toList());
    }

    private static Map<String, Object> champion(ChampionResult c) {
        return Json.obj("champion", c.pick().champion(), "role", c.pick().role().name(), "rating", c.rating(),
                "winRate", winRate(c.stats()), "games", c.stats().games());
    }

    private static Map<String, Object> pair(PairResult p) {
        return Json.obj("first", pick(p.first()), "second", pick(p.second()), "rating", p.rating(),
                "winRate", winRate(p.stats()), "games", p.stats().games());
    }

    private static Map<String, Object> pick(Pick pick) {
        return Json.obj("champion", pick.champion(), "role", pick.role().name());
    }

    private static Double winRate(Stat stat) {
        return stat.games() > 0 ? stat.wins() / stat.games() : null;
    }

    private static Map<String, Object> profile(TeamProfile profile) {
        return Json.obj("champions", profile.champions(), "physical", profile.physical(), "magic", profile.magic(), "true", profile.trueDamage(),
                "members", profile.members().stream().map(member -> Json.obj("champion", member.champion(), "physical", member.damage().physical(),
                        "magic", member.damage().magic(), "true", member.damage().trueDamage())).toList(),
                "ratingByLength", profile.ratingByLength(),
                "lengthStartMinutes", LolalyticsBuild.LengthBucket.startMinutes(profile.ratingByLength().size()));
    }

    private static Map<String, Object> suggestion(Suggestion s) {
        ChampionResult own = s.champion();
        return Json.obj("champion", s.pick().champion(), "role", s.pick().role().name(), "winRate", s.winRate(), "delta", s.delta(),
                "championRating", own == null ? 0.0 : own.rating(), "duoRating", s.duoRating(), "matchupRating", s.matchupRating(),
                "championWinRate", own == null ? null : winRate(own.stats()), "games", own == null ? 0.0 : own.stats().games(),
                "pickRate", s.pickRate(), "laneShare", s.laneShare(), "details", s.details().stream().map(DraftEndpoint::detail).toList());
    }

    private static Map<String, Object> detail(Detail d) {
        return Json.obj("kind", d.duo() ? "duo" : "matchup", "champion", d.other().champion(), "role", d.other().role().name(),
                "rating", d.pair().rating(), "winRate", winRate(d.pair().stats()), "games", d.pair().stats().games());
    }
}
