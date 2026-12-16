package com.leaguetool.web;

import com.leaguetool.data.GameData;
import com.leaguetool.data.opgg.OpggLaneClient.Champ;
import com.leaguetool.model.Champion;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Zusätze zum Abschnitt „Lane-Verlauf“, je Quelle ein eigener Aufruf: {@code GET lane/guide} (OP.GG) und
 * {@code lane/clears} (Jungle-Tabelle); die Empfehlungen aus Lolalytics liefert {@code stats/lane-advice}. Der Verlauf
 * selbst kommt mit {@code POST draft}; fällt eine Quelle aus, fehlt nur ihr Teil.
 */
final class LaneEndpoint {

    private final WebContext ctx;

    LaneEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    Object handle(List<String> path, Map<String, String> params) throws IOException {
        if (path.size() != 2) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        GameData data = ctx.awaitData();
        Champion ally = champion(params.get("ally"), data);
        Champion enemy = champion(params.get("enemy"), data);
        return switch (path.get(1)) {
            case "guide" -> guide(role(params), ally, enemy);
            case "clears" -> LaneDto.clears(ctx.jungleClears().table(), ally, enemy, data.patch());
            default -> throw new ApiException(404, "Unbekannter Endpunkt");
        };
    }

    private Object guide(Role role, Champion ally, Champion enemy) throws IOException {
        if (!ctx.settings().opggEnabled()) {
            return Json.obj("disabled", true);
        }
        return LaneDto.guide(ctx.opggLane().guide(role, new Champ(ally.key(), ally.englishName()),
                new Champ(enemy.key(), enemy.englishName())));
    }

    private static Role role(Map<String, String> params) {
        return Input.enumValue(Role.class, params.getOrDefault("role", ""), "Ungültige Rolle");
    }

    private static Champion champion(String key, GameData data) {
        return data.championByKey(Input.intValue(key, 400, "Unbekannter Champion"))
                .orElseThrow(() -> new ApiException(400, "Unbekannter Champion"));
    }
}
