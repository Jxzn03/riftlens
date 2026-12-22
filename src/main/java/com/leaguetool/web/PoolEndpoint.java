package com.leaguetool.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.data.lolalytics.LolalyticsLane;
import com.leaguetool.stats.lolalytics.LolalyticsMinGames;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.draft.PoolAnalysis;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code POST /api/pool}: Pool-Analyse der Favoriten auf einer Rolle ({@link PoolAnalysis}). Lädt die Tierliste der
 * Rolle und je Pool-Champion seine Build-Seite (30 Tage, normaler Endpunkt, kein build-team; Nutzerfreigabe
 * 27.11.2026). Nur auf Knopfdruck im Tab, nie automatisch.
 */
final class PoolEndpoint {

    private static final int MAX_TOP_X = 3;

    private final WebContext ctx;

    private record PoolResponse(String role, String patch, @JsonUnwrapped PoolAnalysis.Result result,
                                List<Integer> skipped, List<String> warnings) {
    }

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
        // Favoriten, für die diese Rolle fest eingestellt ist (siehe PoolAnalysis.eligibility).
        Set<Integer> fixed = new HashSet<>();
        body.path("fixed").forEach(node -> fixed.add(node.asInt(-1)));
        int topX = Math.max(1, Math.min(MAX_TOP_X, body.path("topX").asInt(1)));

        String lane = LolalyticsClient.lane(role);
        LolalyticsFullTierList tierList = client.fullTierList(segment, LolalyticsLane.of(role), LolalyticsPeriod.LAST_30_DAYS,
                LolalyticsClient.Read.STALE_THEN_REFRESH);

        List<String> warnings = new ArrayList<>();
        List<PoolAnalysis.Member> members = new ArrayList<>();
        List<Integer> skipped = new ArrayList<>();
        for (int champion : champions) {
            PoolAnalysis.Eligibility eligibility = PoolAnalysis.eligibility(tierList, champion, lane, fixed.contains(champion));
            if (eligibility == PoolAnalysis.Eligibility.TOO_FEW_GAMES) {
                warnings.add(data.championName(champion) + ": zu wenige Spiele auf " + role.label() + ", bleibt außen vor.");
            } else if (eligibility == PoolAnalysis.Eligibility.SKIPPED) {
                skipped.add(champion);
            }
            if (eligibility != PoolAnalysis.Eligibility.PLAYED) {
                continue;
            }
            try {
                LolalyticsBuild build = client.build(tierList.slugs().get(champion), segment, LolalyticsLane.of(role),
                        LolalyticsPeriod.LAST_30_DAYS, LolalyticsClient.Read.STALE_THEN_REFRESH);
                int minGames = LolalyticsMinGames.rankings(build.games());
                members.add(new PoolAnalysis.Member(champion, build.winRate(), build.games(), minGames, build.matchups()));
            } catch (InterruptedIOException e) {
                throw e;
            } catch (IOException e) {
                warnings.add("Matchups für " + data.championName(champion) + " nicht verfügbar: " + e.getMessage());
            }
        }
        if (members.isEmpty()) {
            return Json.obj("role", role.name(), "members", List.of(), "skipped", skipped, "warnings", warnings);
        }
        PoolAnalysis.Result result = PoolAnalysis.analyze(lane, PoolAnalysis.opponents(tierList, lane), members, topX);
        return new PoolResponse(role.name(), tierList.patch(), result, skipped, warnings);
    }
}
