package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.stats.lolalytics.LolalyticsMinGames;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.draft.DraftAnalyzer;
import com.leaguetool.draft.PoolAnalysis;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code POST /api/pool}: Pool-Analyse der Favoriten auf einer Rolle ({@link PoolAnalysis}). Lädt die Tierliste der
 * Rolle und je Pool-Champion seine Build-Seite (30 Tage, normaler Endpunkt, kein build-team; Nutzerfreigabe
 * 27.11.2026). Nur auf Knopfdruck im Tab, nie automatisch.
 */
final class PoolEndpoint {

    private static final int MIN_GAMES_ON_ROLE = 50;
    private static final int MAX_TOP_X = 3;

    private final WebContext ctx;

    PoolEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    Object handle(LolalyticsClient client, JsonNode body, LolalyticsSegment segment) throws IOException {
        GameData data = ctx.awaitData();
        String roleText = body.path("role").asText("");
        if (roleText.isEmpty()) {
            throw new ApiException(400, "Rolle fehlt.");
        }
        Role role = Input.enumValue(Role.class, roleText, "Ungültige Rolle");
        JsonNode list = body.path("champions");
        if (!list.isArray() || list.isEmpty()) {
            throw new ApiException(400, "Keine Champions im Pool.");
        }
        if (list.size() > PoolAnalysis.MAX_POOL) {
            throw new ApiException(400, "Höchstens " + PoolAnalysis.MAX_POOL + " Champions je Pool.");
        }
        Set<Integer> champions = new LinkedHashSet<>();
        list.forEach(node -> champions.add(BoardInput.championKey(node, data)));
        // Favoriten mit dieser Rolle als fester Rolle zählen immer, die übrigen nur, wenn sie die Rolle wirklich spielen.
        Set<Integer> fixed = new HashSet<>();
        body.path("fixed").forEach(node -> fixed.add(node.asInt(-1)));
        int topX = Math.max(1, Math.min(MAX_TOP_X, body.path("topX").asInt(1)));

        String lane = LolalyticsClient.lane(role);
        LolalyticsFullTierList tierList = client.fullTierList(segment, lane, LolalyticsPeriod.LAST_30_DAYS, LolalyticsClient.Read.STALE_THEN_REFRESH);
        List<PoolAnalysis.Opponent> opponents = new ArrayList<>();
        tierList.rows().forEach((champion, row) -> {
            if (lane.equals(row.lane()) && row.pickRate() >= DraftAnalyzer.COMMON_MIN_PICK_RATE
                    && row.laneShare() >= DraftAnalyzer.COMMON_MIN_LANE_SHARE) {
                opponents.add(new PoolAnalysis.Opponent(champion, row.pickRate(),
                        row.pickRate() / Math.max(0.05, 1 - row.banRate())));
            }
        });

        List<String> warnings = new ArrayList<>();
        List<PoolAnalysis.Member> members = new ArrayList<>();
        List<Integer> skipped = new ArrayList<>();
        for (int champion : champions) {
            String name = data.championName(champion);
            String slug = tierList.slugs().get(champion);
            LolalyticsFullTierList.Row row = tierList.rows().get(champion);
            boolean played = slug != null && row != null && lane.equals(row.lane()) && row.games() >= MIN_GAMES_ON_ROLE;
            if (played && !fixed.contains(champion) && row.laneShare() < DraftAnalyzer.COMMON_MIN_LANE_SHARE) {
                skipped.add(champion);
                continue;
            }
            if (!played) {
                if (fixed.contains(champion)) {
                    warnings.add(name + ": zu wenige Spiele auf " + role.label() + ", bleibt außen vor.");
                } else {
                    skipped.add(champion);
                }
                continue;
            }
            try {
                LolalyticsBuild build = client.build(slug, segment, lane, LolalyticsPeriod.LAST_30_DAYS, LolalyticsClient.Read.STALE_THEN_REFRESH);
                int minGames = LolalyticsMinGames.rankings(build.games());
                members.add(new PoolAnalysis.Member(champion, build.winRate(), build.games(), minGames, build.matchups()));
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException e) {
                warnings.add("Matchups für " + name + " nicht verfügbar: " + e.getMessage());
            }
        }
        if (members.isEmpty()) {
            return Json.obj("role", role.name(), "members", List.of(), "skipped", skipped, "warnings", warnings);
        }
        PoolAnalysis.Result r = PoolAnalysis.analyze(lane, opponents, members, topX);
        return Json.obj(
                "role", role.name(), "topX", r.topX(), "patch", tierList.patch(),
                "coverage", r.coverage(), "score", r.score(), "percentile", r.percentile(), "blindPick", r.blindPick(),
                "opponents", r.opponents().stream().map(PoolEndpoint::opponent).toList(),
                "members", r.members().stream().map(m -> Json.obj("champion", m.champion(), "winRate", m.winRate(),
                        "games", m.games(), "effects", m.effects(), "contribution", m.contribution(),
                        "bestAgainst", m.bestAgainst(), "blind", StatsDto.blindPick(m.blind()))).toList(),
                "gaps", r.gaps().stream().map(PoolEndpoint::opponent).toList(),
                "bans", r.bans().stream().map(b -> Json.obj("champion", b.champion(), "score", b.score(), "best", b.best(),
                        "share", b.share())).toList(),
                "similar", r.similar().stream().map(s -> Json.obj("first", s.first(), "second", s.second(),
                        "correlation", s.correlation())).toList(),
                "skipped", skipped,
                "warnings", warnings);
    }

    private static Map<String, Object> opponent(PoolAnalysis.OpponentResult o) {
        return Json.obj("champion", o.champion(), "pickRate", o.pickRate(), "best", o.best(), "bestBy", o.bestBy(),
                "covered", o.covered());
    }
}
