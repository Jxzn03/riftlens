package com.leaguetool.web;

import com.leaguetool.model.Role;
import com.leaguetool.stats.ChampionScaling;
import com.leaguetool.util.Json;

import java.util.List;
import java.util.Map;

/** JSON-Form der Scaling-Kurven ({@link ChampionScaling}). */
final class ScalingDto {

    private ScalingDto() {
    }

    /** {@code GET champions/<id>/scaling}: Kurven aller Rollen, die meistgespielte zuerst. */
    static Map<String, Object> champion(int champion) {
        List<Map<String, Object>> curves = ChampionScaling.instance().curves(champion).stream().map(ScalingDto::curve).toList();
        return Json.obj("curves", curves);
    }

    /** {@code null}, wenn es für diese Rolle keine Kurve gibt. */
    static Map<String, Object> curve(int champion, Role role) {
        return ChampionScaling.instance().curve(champion, role).map(ScalingDto::curve).orElse(null);
    }

    private static Map<String, Object> curve(ChampionScaling.Curve c) {
        return Json.obj("role", c.role().name(), "values", c.values(), "peak", c.peak().name(), "own", c.own());
    }
}
