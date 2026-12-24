package com.leaguetool.web;

import com.leaguetool.calc.AdaptiveType;
import com.leaguetool.calc.BuildCalculator;
import com.leaguetool.calc.BuildTotals;
import com.leaguetool.calc.ChampionBuildCalculator;
import com.leaguetool.calc.FinalStats;
import com.leaguetool.calc.JackStacks;
import com.leaguetool.calc.RunePage;
import com.leaguetool.calc.StatBlock;
import com.leaguetool.calc.StatCalculator;
import com.leaguetool.data.GameData;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.calc.WikiAbilityMath;
import com.leaguetool.data.wiki.WikiChampionData;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.data.wiki.WikiItems;
import com.leaguetool.model.Champion;
import com.leaguetool.model.Item;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Champion-Detail, Items und Build-Rechner: {@code champions/…}, {@code items/<id>/wiki} und {@code build}. */
final class ChampionEndpoint {

    private static final System.Logger LOG = System.getLogger(ChampionEndpoint.class.getName());

    private final WebContext ctx;
    private final PatchNotesEndpoint patchNotes;

    ChampionEndpoint(WebContext ctx, PatchNotesEndpoint patchNotes) {
        this.ctx = ctx;
        this.patchNotes = patchNotes;
    }

    private Champion championOf(GameData data, String id) {
        return data.championById(id).orElseThrow(() -> new ApiException(404, "Champion nicht gefunden: " + id));
    }

    Object champion(List<String> path, Map<String, String> params) throws Exception {
        if (path.size() != 3) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        GameData data = ctx.awaitData();
        Champion champion = championOf(data, path.get(1));
        return switch (path.get(2)) {
            case "detail" -> Dto.championDetail(ctx.gameDataService().championDetail(data.patch(), champion.id()), data.patch());
            case "patch-history" -> patchNotes.history(champion);
            case "levels" -> levels(champion, params);
            case "insights" -> insights(champion, params);
            case "scaling" -> ScalingDto.champion(champion.key());
            default -> throw new ApiException(404, "Unbekannter Endpunkt");
        };
    }

    /**
     * {@code GET items/<id>/wiki}: Passiven und Aktive des Items laut Wiki mit Abklingzeit ({@code Module:ItemData}, im Speicher
     * gehalten, höchstens einen Tag alt). Ohne Wiki {@code {"disabled": true}}, ohne Eintrag leere Liste.
     */
    Object itemWiki(List<String> path) throws IOException {
        if (path.size() != 3 || !"wiki".equals(path.get(2))) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        int id = Input.intValue(path.get(1), 400, "Ungültige Item-ID: " + path.get(1));
        Optional<WikiClient> wiki = ctx.wiki();
        if (wiki.isEmpty()) {
            return Json.obj("disabled", true);
        }
        WikiItems.Entry entry = wiki.get().itemData(false).get(id);
        if (entry == null) {
            return Json.obj("passives", List.of(), "actives", List.of());
        }
        return Json.obj("passives", entry.passives().stream().map(p -> Json.obj("name", p.name(), "cooldown", p.cooldown())).toList(),
                "actives", entry.actives().stream().map(p -> Json.obj("name", p.name(), "cooldown", p.cooldown())).toList());
    }

    Object buildTotals(Map<String, String> params) {
        List<Item> build = items(params);
        int stacks = JackStacks.count(build);
        return BuildDto.buildTotals(BuildCalculator.totals(build), stacks, JackStacks.adaptiveForce(stacks));
    }

    private Object levels(Champion champion, Map<String, String> params) {
        List<Item> build = items(params);
        BuildTotals totals = BuildCalculator.totals(build);
        RunePage runes = runePage(params, build);
        WikiChampionData wikiChampion = wikiChampion(champion);
        double asRatio = asRatio(champion, wikiChampion);
        AdaptiveType adaptiveType = adaptiveType(champion, wikiChampion);
        List<List<Map<String, Object>>> finals = new ArrayList<>();
        for (int level = StatCalculator.MIN_LEVEL; level <= StatCalculator.MAX_LEVEL; level++) {
            FinalStats f = ChampionBuildCalculator.compute(champion.stats(), level, totals.stats().plus(runes.at(level)),
                    asRatio, adaptiveType);
            finals.add(BuildDto.finalRows(f));
        }
        // Wie in den Basiswerten: Zusatzdaten aus dem Wiki (vom Build unabhängig) auch unter „Werte mit Build“.
        finals.forEach(rows -> rows.addAll(BuildDto.wikiExtraRows(wikiChampion)));
        return Json.obj("base", BuildDto.baseRows(champion, wikiChampion), "wiki", wikiChampion != null,
                "wikiInfo", BuildDto.wikiInfo(wikiChampion), "finals", finals, "gold", totals.totalGold(),
                "itemCount", totals.itemCount(), "runeCount", runes.size());
    }

    /** Wiki-Daten des Champions für die Basiswerte; ohne Wiki, Eintrag oder Netz und Cache {@code null} (dann Data Dragon). */
    private WikiChampionData wikiChampion(Champion champion) {
        Optional<WikiClient> wiki = ctx.wiki();
        if (wiki.isEmpty()) {
            return null;
        }
        try {
            return wiki.get().champion(champion.id()).orElse(null);
        } catch (IOException e) {
            if (!Failures.isExpected(e)) {
                LOG.log(System.Logger.Level.INFO, "Championdaten des Wikis nicht verfügbar", e);
            }
            return null;
        }
    }

    private Object insights(Champion champion, Map<String, String> params) throws IOException {
        Optional<WikiClient> wiki = ctx.wiki();
        List<Item> build = items(params);
        RunePage runes = runePage(params, build);
        int level = StatCalculator.clampLevel((int) Input.doubleParam(params, "level", 11));
        StatBlock bonus = BuildCalculator.totals(build).stats().plus(runes.at(level));
        List<WikiAbility> abilities = wiki.isEmpty() ? List.of() : wiki.get().abilities(champion.id());
        WikiChampionData wikiChampion = wiki.isEmpty() ? null : wiki.get().champion(champion.id()).orElse(null);
        FinalStats stats = ChampionBuildCalculator.compute(champion.stats(), level, bonus, asRatio(champion, wikiChampion),
                adaptiveType(champion, wikiChampion));
        if (wiki.isEmpty()) {
            // Haste hängt nicht vom Wiki ab; ohne Wiki fehlen nur Immobilisierungen und statische Abklingzeiten.
            return Json.obj("disabled", true, "itemCount", build.size(), "runeCount", runes.size(),
                    "haste", WikiAbilityMath.hasteBySlot(abilities, stats),
                    "summonerSpellHaste", stats.summonerSpellHaste(), "staticCooldowns", List.of());
        }
        return Json.obj("itemCount", build.size(), "runeCount", runes.size(), "abilities", BuildDto.wikiAbilities(abilities, stats),
                "haste", WikiAbilityMath.hasteBySlot(abilities, stats), "summonerSpellHaste", stats.summonerSpellHaste(),
                "staticCooldowns", WikiAbilityMath.staticCooldownSlots(abilities));
    }

    /** Angriffstempo-Ratio laut Wiki; ohne Wiki-Daten ({@code null}) das Grundtempo aus Data Dragon. */
    private static double asRatio(Champion champion, WikiChampionData wikiChampion) {
        return wikiChampion == null ? champion.stats().attackSpeed() : wikiChampion.asRatio();
    }

    /** Runenseite aus {@code runes=8010,9111}, {@code shards=5008,5008,5001} und {@code stacks=9105:10}. */
    private static RunePage runePage(Map<String, String> params, List<Item> build) {
        List<Integer> runes = ints(params.get("runes"), "Runen-ID");
        List<Integer> shards = ints(params.get("shards"), "Shard-ID");
        Map<Integer, Integer> stacks = new HashMap<>();
        String raw = params.getOrDefault("stacks", "");
        for (String part : raw.isBlank() ? new String[0] : raw.split(",")) {
            String[] kv = part.split(":");
            List<Integer> pair = kv.length == 2 ? ints(kv[0] + "," + kv[1], "Stacks") : List.of();
            if (pair.size() != 2) {
                throw new ApiException(400, "Ungültige Stack-Angabe: " + part);
            }
            stacks.put(pair.get(0), pair.get(1));
        }
        return RunePage.of(runes, shards, stacks, build);
    }

    private static List<Integer> ints(String raw, String what) {
        List<Integer> values = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return values;
        }
        for (String part : raw.split(",")) {
            values.add(Input.intValue(part.trim(), 400, "Ungültige " + what + ": " + part));
        }
        return values;
    }

    /** Adaptiver Typ zu schon gelesenen Wiki-Daten ({@code null} = ohne Wiki). */
    private static AdaptiveType adaptiveType(Champion champion, WikiChampionData wikiChampion) {
        String wikiType = Optional.ofNullable(wikiChampion).map(WikiChampionData::adaptiveType).orElse("");
        return AdaptiveType.of(wikiType, champion.info().attack(), champion.info().magic());
    }

    /** Items aus {@code items=1,2,3}; unbekannte IDs (z. B. nach einem Patch) fallen weg. */
    private List<Item> items(Map<String, String> params) {
        String raw = params.getOrDefault("items", "");
        List<Item> items = new ArrayList<>();
        if (raw.isBlank()) {
            return items;
        }
        GameData data = ctx.awaitData();
        for (String part : raw.split(",")) {
            data.item(Input.intValue(part.trim(), 400, "Ungültige Item-ID: " + part)).ifPresent(items::add);
            if (items.size() == BuildCalculator.MAX_ITEMS) {
                break;
            }
        }
        return items;
    }
}
