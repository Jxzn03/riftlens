package com.leaguetool.web;

import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.CachedTierLists;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsClient.Read;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.data.lolalytics.LolalyticsLane;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.stats.ItemContext;
import com.leaguetool.stats.lolalytics.ChampionPages;
import com.leaguetool.stats.lolalytics.LaneAdvice;
import com.leaguetool.stats.lolalytics.LaneItems;
import com.leaguetool.stats.lolalytics.LolalyticsRoleStrength;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** {@code GET stats/…} aus Lolalytics. */
final class StatsEndpoint {

    private final WebContext ctx;

    StatsEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    /** Lane der Tierliste zu einem Rollenfilter. */
    private static LolalyticsLane listLane(Role role) {
        return role == null ? LolalyticsLane.ALL : LolalyticsLane.of(role);
    }

    private static Role role(Map<String, String> params) {
        String role = params.get("role");
        return role == null || role.isBlank() ? null : Input.enumValue(Role.class, role, "Ungültige Rolle");
    }

    Object handle(List<String> path, Map<String, String> params) throws IOException {
        if (path.size() < 2) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        LolalyticsClient client = client();
        Role role = role(params);
        LolalyticsPeriod period = Input.lolalyticsPeriod(params.get("period"));
        LolalyticsSegment segment = Input.lolalyticsSegment(params.get("laTier"), params.get("laRegion"));
        LolalyticsLane listLane = listLane(role);
        if (path.size() == 3 && "report".equals(path.get(1)) && "1".equals(params.get("cachedOnly"))) {
            return cachedReport(client, path.get(2), segment, listLane, role, period);
        }
        // Ungültige Pfade vor dem Abruf abweisen (spart den Lolalytics-Abruf).
        switch (path.get(1)) {
            case "meta", "champions" -> { }
            case "pairings" -> {
                if (path.size() != 3) {
                    throw new ApiException(404, "Unbekannter Endpunkt");
                }
                return pairings(client, path.get(2), segment, role);
            }
            case "lane-advice" -> {
                return laneAdvice(client, params, segment, role);
            }
            case "report" -> {
                if (path.size() != 3) {
                    throw new ApiException(404, "Unbekannter Endpunkt");
                }
            }
            default -> throw new ApiException(404, "Lolalytics liefert diese Statistik nicht.");
        }
        LolalyticsFullTierList list = client.fullTierList(segment, listLane, period, readFor(period));
        return switch (path.get(1)) {
            case "meta" -> Json.obj("roles", Arrays.stream(Role.values()).map(r -> Json.obj("value", r.name(), "label", r.label())).toList(),
                        "analysed", list.analysed(), "avgWinRate", list.avgWinRate(), "patch", list.patch());
            case "champions" -> {
                Map<Integer, Map<String, Object>> out = new LinkedHashMap<>();
                // Die Stärke vergleicht innerhalb einer Rolle und ergibt nur mit Rollenfilter Sinn.
                Map<Integer, Double> strength = role == null ? Map.of() : LolalyticsRoleStrength.compute(list.rows());
                list.rows().forEach((key, row) -> out.put(key, StatsDto.lolalyticsChampionStat(row, strength.get(key))));
                yield out;
            }
            default -> lolalyticsReport(client, list, path.get(2), segment, role, period, readFor(period));
        };
    }

    /**
     * 30-Tage-Daten dürfen wie im Draft veraltet sein: Ein vorhandener Eintrag wird sofort gezeigt und im Hintergrund
     * einmal erneuert, mit derselben Drosselung und höchstens einem Abruf je Eintrag in 12 h. „Letzter Patch“ wird nach
     * Ablauf oder einem Patchwechsel weiter frisch geholt, alte Werte wären dort der vorige Patch.
     */
    private static Read readFor(LolalyticsPeriod period) {
        return period == LolalyticsPeriod.LAST_30_DAYS ? Read.STALE_THEN_REFRESH : Read.FETCH;
    }

    /**
     * Report nur aus frischem Cache, ohne Abruf und ohne Erneuerung im Hintergrund: Die Champions-Seite zeigt gecachte
     * Statistik so ohne ihre Wartezeit (`REPORT_DELAY`). Liefert genau dann einen Report, wenn die normale Anfrage ohne
     * Abruf auskäme, sonst {@code {"cached": false}}; an den Abrufen bei Lolalytics ändert sich nichts.
     */
    private Object cachedReport(LolalyticsClient client, String key, LolalyticsSegment segment, LolalyticsLane listLane, Role role,
                                LolalyticsPeriod period) throws IOException {
        LolalyticsFullTierList list = client.fullTierList(segment, listLane, period, Read.CACHED_FRESH);
        Object report = list == null ? null : lolalyticsReport(client, list, key, segment, role, period, Read.CACHED_FRESH);
        return report != null ? report : Json.obj("cached", false, "lane", cachedLane(client, key, segment, period));
    }

    /**
     * Rollen-Fallback ohne frischen Report: häufigste Lane des Champions aus einer gecachten Tierliste (alle Rollen),
     * auch veraltet, erst im gewählten, dann im anderen Zeitraum. Kein Abruf, keine Erneuerung; sonst {@code null}.
     */
    private static String cachedLane(LolalyticsClient client, String key, LolalyticsSegment segment, LolalyticsPeriod period)
            throws IOException {
        int championKey = Input.intValue(key, 400, "Ungültiger Champion-Key: " + key);
        return CachedTierLists.first(client, segment, LolalyticsLane.ALL, period, list -> {
            LolalyticsFullTierList.Row row = list.rows().get(championKey);
            return row == null ? null : LolalyticsLane.label(row.lane());
        }).orElse(null);
    }

    /** @param read Lesemodus der Seite; {@code null}, wenn ein {@code CACHED_…}-Modus keine findet */
    private Object lolalyticsReport(LolalyticsClient client, LolalyticsFullTierList list, String key, LolalyticsSegment segment, Role role,
                                    LolalyticsPeriod period, Read read) throws IOException {
        int championKey = Input.intValue(key, 400, "Ungültiger Champion-Key: " + key);
        ChampionPages.Page page = page(list, championKey, role);
        GameData data = ctx.awaitData();
        boolean outdated = read == Read.STALE_THEN_REFRESH && client.buildOutdated(page.slug(), segment, page.lane(), period);
        LolalyticsBuild build = client.build(page.slug(), segment, page.lane(), period, read);
        if (build == null) {
            return null;
        }
        return StatsDto.lolalyticsReport(build, data, page.opponentLane(), outdated);
    }

    /**
     * Pairings des Champions mit Mitspielern aller anderen Lanes. Ein Abruf der Team-Schnittstelle je Champion, Lane und
     * Rang-Bereich, nur wenn der Reiter offen ist (Nutzerfreigabe 04.12.2026); Cache und 12 h wie im Draft, auch die
     * Team-Werte gibt es nur für 30 Tage. Ohne Rolle die Hauptlane laut Liste.
     */
    private Object pairings(LolalyticsClient client, String key, LolalyticsSegment segment, Role role) throws IOException {
        int championKey = Input.intValue(key, 400, "Ungültiger Champion-Key: " + key);
        LolalyticsPeriod period = LolalyticsPeriod.LAST_30_DAYS;
        LolalyticsFullTierList list = client.fullTierList(segment, listLane(role), period, readFor(period));
        ChampionPages.Page page = page(list, championKey, role);
        if (page.lane() == LolalyticsLane.MAIN) {
            throw new ApiException(404, "Keine Lane für diesen Champion bei Lolalytics, bitte eine Rolle wählen.");
        }
        LolalyticsPairs teammates = client.teammates(page.slug(), segment, page.lane(), readFor(period));
        return StatsDto.pairings(teammates, page.lane().param(), page.games());
    }

    /**
     * Empfehlungen gegen einen bestimmten Gegner für den Lane-Verlauf (Seite „X gegen Y“, nur 30 Tage). {@code allies} und
     * {@code enemies} (feststehende Champions beider Teams) ändern nur die Items und lösen keinen Abruf aus. Liegt unter
     * {@code stats/}, weil die Oberfläche diese Adressen nie von selbst neu anfragt ({@code NO_REFRESH} in core.js).
     */
    private Object laneAdvice(LolalyticsClient client, Map<String, String> params, LolalyticsSegment segment, Role role) throws IOException {
        int ally = Input.intValue(params.get("ally"), 400, "Unbekannter Champion");
        int enemy = Input.intValue(params.get("enemy"), 400, "Unbekannter Champion");
        if (role == null) {
            throw new ApiException(400, "Ungültige Rolle");
        }
        LolalyticsPeriod period = LolalyticsPeriod.LAST_30_DAYS;
        LolalyticsLane lane = LolalyticsLane.of(role);
        GameData data = ctx.awaitData();
        LolalyticsFullTierList list = client.fullTierList(segment, lane, period, readFor(period));
        ChampionPages pages = new ChampionPages(list);
        String slug = page(pages, ally, role).slug();
        String opponent = page(pages, enemy, role).slug();
        LolalyticsBuild general = client.build(slug, segment, lane, period, readFor(period));
        LolalyticsBuild matchup = client.matchup(slug, opponent, segment, lane, lane, readFor(period));
        return LaneDto.advice(LaneAdvice.of(general, matchup, data::rune), LaneItems.of(general, matchup, ItemContext.instance(),
                new ItemContext.Teams(ally, role, enemy, others(params.get("enemies"), enemy), others(params.get("allies"), ally))));
    }

    /** Die übrigen Champions einer Seite aus {@code 12,34,56}; der Champion der eigenen Lane zählt nicht mit. */
    private static Set<Integer> others(String keys, int lane) {
        if (keys == null || keys.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(keys.split(",")).map(k -> Input.intValue(k, 400, "Unbekannter Champion")).filter(k -> k != lane)
                .limit(Role.values().length).collect(Collectors.toSet());
    }

    /** Der Lolalytics-Client oder 412, wenn Lolalytics abgeschaltet ist. */
    LolalyticsClient client() {
        return ctx.lolalytics().orElseThrow(() -> new ApiException(412, "Lolalytics ist in den Optionen deaktiviert."));
    }

    private static ChampionPages.Page page(LolalyticsFullTierList list, int championKey, Role role) {
        return page(new ChampionPages(list), championKey, role);
    }

    private static ChampionPages.Page page(ChampionPages pages, int championKey, Role role) {
        return pages.of(championKey, role).orElseThrow(() -> new ApiException(404, "Champion bei Lolalytics nicht gefunden"));
    }
}
