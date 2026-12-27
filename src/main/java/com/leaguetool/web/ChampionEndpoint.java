package com.leaguetool.web;

import com.leaguetool.calc.Aphelios;
import com.leaguetool.calc.AttackHits;
import com.leaguetool.calc.AttackStyle;
import com.leaguetool.calc.ChampionHits;
import com.leaguetool.calc.ChampionPassives;
import com.leaguetool.calc.ChampionSupport;
import com.leaguetool.calc.Companions;
import com.leaguetool.calc.ChampionStacks;
import com.leaguetool.calc.InnatePassives;
import com.leaguetool.calc.AdaptiveType;
import com.leaguetool.calc.BaseStat;
import com.leaguetool.calc.BuildCalculator;
import com.leaguetool.calc.BuildTotals;
import com.leaguetool.calc.ChampionBuildCalculator;
import com.leaguetool.calc.Fight;
import com.leaguetool.calc.FinalStats;
import com.leaguetool.calc.ItemEffects;
import com.leaguetool.calc.ItemNotes;
import com.leaguetool.calc.Objectives;
import com.leaguetool.calc.Kayn;
import com.leaguetool.calc.ItemStacks;
import com.leaguetool.calc.JackStacks;
import com.leaguetool.calc.RuneNotes;
import com.leaguetool.calc.RunePage;
import com.leaguetool.calc.RuneProcs;
import com.leaguetool.calc.Target;
import com.leaguetool.calc.StatBlock;
import com.leaguetool.calc.SkillRanks;
import com.leaguetool.calc.StatCalculator;
import com.leaguetool.calc.SupportEffects;
import com.leaguetool.calc.SummonerEffects;
import com.leaguetool.data.GameData;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.calc.WikiAbilityMath;
import com.leaguetool.data.wiki.WikiChampionData;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.data.wiki.WikiItems;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.BaseStats;
import com.leaguetool.model.Champion;
import com.leaguetool.model.Item;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** Champion-Detail, Items und Build-Rechner: {@code champions/…}, {@code items/<id>/wiki} und {@code build}. */
final class ChampionEndpoint {

    private static final System.Logger LOG = System.getLogger(ChampionEndpoint.class.getName());
    /** Eintrag der Mega-Form in den Champion-Daten des Wikis und die Regler für Gnar und Smolder. */
    private static final String MEGA_GNAR = "GnarBig";
    private static final String MEGA = "MEGA";
    private static final String DRAGON_STACKS = "DP";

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
        return BuildDto.buildTotals(BuildCalculator.totals(build), stacks, JackStacks.adaptiveForce(stacks),
                itemControls(build));
    }

    /** Regler der Items im Build: Stapel, danach bedingte Effekte. */
    private static List<ItemEffects.Control> itemControls(List<Item> build) {
        List<ItemEffects.Control> controls = new ArrayList<>();
        ItemStacks.of(build).forEach(s -> controls.add(new ItemEffects.Control(s.itemId(), s.itemId(), s.name(),
                s.label(), s.max())));
        controls.addAll(ItemEffects.controls(build));
        return controls;
    }

    private Object levels(Champion champion, Map<String, String> params) {
        List<Item> build = items(params);
        BuildTotals totals = BuildCalculator.totals(build);
        RunePage runes = runePage(params, build);
        List<WikiAbility> passiveAbilities = passiveAbilities(champion, fightSeconds(params) > 0);
        Objectives objectives = objectives(params);
        List<String> spells = spells(params);
        StatBlock items = totals.stats().plus(ItemStacks.stats(build, stacks(params))).plus(objectives.stats());
        Map<String, Integer> passives = passives(params);
        items = items.plus(ChampionPassives.stats(champion.id(), passiveAbilities, passives.getOrDefault("R", 0)));
        BuildDto.Against against = new BuildDto.Against(target(params), build, 1, 0);
        WikiChampionData wikiChampion = wikiChampion(champion);
        double asRatio = asRatio(champion, wikiChampion);
        AdaptiveType adaptiveType = adaptiveType(champion, wikiChampion);
        boolean mega = mega(champion, passives);
        BaseStats base = BaseStat.merged(champion.stats(), mega ? wikiChampion(MEGA_GNAR) : wikiChampion);
        Map<String, String> pages = pages(Companions.pages(champion.id(), build));
        List<Double> passiveLevels = passiveAbilities.stream().filter(a -> a.slot() == AbilitySlot.P)
                .flatMap(a -> a.levelTables().stream()).findFirst().orElse(List.of());
        double fight = fightSeconds(params);
        List<List<Map<String, Object>>> finals = new ArrayList<>();
        ChampionHits.Result championHits = ChampionHits.Result.NONE;
        for (int level = StatCalculator.MIN_LEVEL; level <= StatCalculator.MAX_LEVEL; level++) {
            FinalStats f = ChampionBuildCalculator.compute(base, level, items.plus(runes.at(level))
                            .plus(InnatePassives.of(champion.id(), passiveAbilities, passives, level).stats())
                            .plus(ItemEffects.stats(build, stacks(params), level,
                                    base.attackRange())),
                    asRatio, adaptiveType, ChampionBuildCalculator.usesMana(base));
            List<Map<String, Object>> rows = new ArrayList<>(BuildDto.finalRows(f, champion.resource(),
                    ChampionBuildCalculator.usesMana(base)));
            championHits = ChampionHits.of(champion.id(), passiveAbilities, f, against.target());
            List<RuneProcs.Proc> procs = RuneProcs.of(runes, f, level);
            AttackStyle style = AttackStyle.of(champion.id(), passiveAbilities, f, against.target());
            if (champion.id().equals("Aphelios")) {
                style = Aphelios.style(Aphelios.weapon(passives.getOrDefault(Aphelios.KEY, 1)),
                        passives.getOrDefault(Aphelios.CHAKRAMS, 0), passiveAbilities, f, against.target(), style);
            }
            List<AttackHits.Hit> championRows = new ArrayList<>(style.rows());
            List<SupportEffects.Support> support = new ArrayList<>(SupportEffects.of(build, runes, f));
            if (champion.id().equals("Aphelios")) {
                support.addAll(Aphelios.healing(Aphelios.weapon(passives.getOrDefault(Aphelios.KEY, 1)),
                        passiveAbilities, f, build, style, against.target()));
            }
            // Rhaast ändert Q und R; ohne Kampf-Rechnung zählen nur die Zeilen.
            Kayn.Result rhaast = champion.id().equals("Kayn") && passives.getOrDefault(Kayn.KEY, 0) == Kayn.RHAAST
                    ? Kayn.rhaast(passiveAbilities, f, build, against.target(), List.of()) : null;
            if (rhaast != null) {
                championRows.addAll(rhaast.rows());
                support.addAll(rhaast.healing());
            }
            ChampionSupport.Result own = ChampionSupport.of(champion.id(), passiveAbilities, f, against.target());
            support.addAll(own.support());
            int[] ranks = ranks(params, champion.id(), level);
            Companions.Result companions = Companions.of(champion.id(), pages, f, ranks, passiveLevels,
                    passives.getOrDefault(DRAGON_STACKS, 0), against.target());
            support.addAll(companions.support());
            support.addAll(SummonerEffects.support(spells, f));
            support.addAll(objectives.support(f));
            List<AttackHits.Hit> extraHits = new ArrayList<>(SummonerEffects.hits(spells, level));
            extraHits.addAll(objectives.hits(f, adaptiveType));
            championRows.addAll(extraHits);
            championRows.addAll(championHits.hits());
            championRows.addAll(companions.hits());
            rows.addAll(BuildDto.hitRows(procs, f, adaptiveType, against, championRows,
                    support));
            RuneNotes.of(runes, f, level, build, ChampionBuildCalculator.usesMana(base))
                    .forEach(note -> rows.add(BuildDto.noteRow(note)));
            objectives.notes().forEach(note -> rows.add(BuildDto.noteRow(note)));
            ItemNotes.of(build, f).forEach(note -> rows.add(BuildDto.noteRow(note)));
            own.notes().forEach(note -> rows.add(BuildDto.noteRow(note)));
            companions.notes().forEach(note -> rows.add(BuildDto.noteRow(note)));
            if (fight > 0) {
                List<AttackHits.Hit> hits = new ArrayList<>(AttackHits.of(build, f, procs, adaptiveType,
                        against.target()));
                hits.addAll(championHits.hits());
                hits.addAll(extraHits);
                List<Fight.Cast> casts;
                if (champion.id().equals("Aphelios")) {
                    int weapon = Aphelios.weapon(passives.getOrDefault(Aphelios.KEY, 1));
                    casts = Aphelios.casts(weapon, passiveAbilities, f, against.target(), build, ranks[3]);
                } else {
                    casts = BuildDto.casts(formAbilities(champion, mega, passiveAbilities), f,
                            new BuildDto.Against(against.target(), build, level, InnatePassives.hasStacks(champion.id())
                                    ? passives.getOrDefault(InnatePassives.STACKS, 0) : 0), ranks);
                    casts = withBonus(casts, companions.bonus(), f, build, against.target());
                }
                if (rhaast != null) {
                    casts = Kayn.rhaast(passiveAbilities, f, build, against.target(), casts).casts();
                }
                rows.addAll(BuildDto.fightRows(Fight.of(fight, f, build, hits, casts, style, against.target()),
                        against.target() != null));
            }
            finals.add(rows);
        }
        // Wie in den Basiswerten: Zusatzdaten aus dem Wiki (vom Build unabhängig) auch unter „Werte mit Build“.
        finals.forEach(rows -> rows.addAll(BuildDto.wikiExtraRows(wikiChampion)));
        return Json.obj("base", BuildDto.baseRows(champion, wikiChampion), "wiki", wikiChampion != null,
                "wikiInfo", BuildDto.wikiInfo(wikiChampion), "finals", finals, "gold", totals.totalGold(),
                "itemCount", totals.itemCount(), "runeCount", runes.size(),
                "passives", passiveInfo(champion, passiveAbilities, passives, championHits.unread()));
    }

    /**
     * Ränge Q, W, E, R: von Hand aus {@code ranks=5,3,1,2}, sonst aus der Reihenfolge je Level in
     * {@code skills=QEWQ…} (Statistik), sonst Q vor W vor E; immer auf das am Level Mögliche gekürzt.
     */
    private static int[] ranks(Map<String, String> params, String champion, int level) {
        List<Integer> manual = ints(params.get("ranks"), "Ränge");
        if (manual.size() == 4) {
            return SkillRanks.limit(champion, level, manual.stream().mapToInt(Integer::intValue).toArray());
        }
        String path = params.getOrDefault("skills", "");
        if (path.matches("[QWER]{6,18}") && level <= path.length()) {
            int[] counted = new int[4];
            for (int i = 0; i < level; i++) {
                counted["QWER".indexOf(path.charAt(i))]++;
            }
            return SkillRanks.fromPoints(champion, level, counted);
        }
        // Jayce hat bis zu sechs Ränge und sein R geschenkt: alles in Q, W, E.
        if (champion.equals("Jayce")) {
            return SkillRanks.limit(champion, level, new int[] {6, 6, 6, 0});
        }
        return SkillRanks.fromPoints(champion, level, BuildDto.skillRanks(level));
    }

    /** Kampfdauer aus {@code fight=Sekunden}; 0 = ohne Kampf-Rechnung. */
    private static double fightSeconds(Map<String, String> params) {
        return Math.max(0, Math.min(60, (int) Input.doubleParam(params, "fight", 0)));
    }

    /** Texte der Wiki-Seiten; nicht erreichbare fehlen, dann fehlen auch ihre Zeilen. */
    private Map<String, String> pages(List<String> titles) {
        Map<String, String> pages = new HashMap<>();
        Optional<WikiClient> wiki = ctx.wiki();
        for (String title : wiki.isEmpty() ? List.<String>of() : titles) {
            try {
                pages.put(title, wiki.get().pageText(title));
            } catch (IOException e) {
                if (!Failures.isExpected(e)) {
                    LOG.log(System.Logger.Level.INFO, "Wiki-Seite nicht verfügbar: " + title, e);
                }
            }
        }
        return pages;
    }

    private static boolean mega(Champion champion, Map<String, Integer> passives) {
        return champion.id().equals("Gnar") && passives.getOrDefault(MEGA, 0) > 0;
    }

    /** Gnar kann nur die Fähigkeiten seiner aktuellen Form wirken. */
    private static List<WikiAbility> formAbilities(Champion champion, boolean mega, List<WikiAbility> abilities) {
        if (!champion.id().equals("Gnar")) {
            return abilities;
        }
        List<String> names = mega ? List.of("Boulder Toss", "Wallop", "Crunch", "GNAR!")
                : List.of("Boomerang Throw", "Hyper", "Hop");
        return abilities.stream().filter(a -> names.contains(a.name())).toList();
    }

    private static List<Fight.Cast> withBonus(List<Fight.Cast> casts, List<Companions.Bonus> bonus, FinalStats f,
                                              List<Item> build, Target target) {
        return casts.stream().map(cast -> {
            double extra = bonus.stream().filter(b -> b.ability().equals(cast.name()))
                    .mapToDouble(b -> target == null ? b.raw() : target.dealt(b.raw(), b.type(), f, build)).sum();
            return extra == 0 ? cast
                    : new Fight.Cast(cast.name(), cast.damage() + extra, cast.cooldown(), cast.basic());
        }).toList();
    }

    /** Reglerstände aus {@code passives=R:3,P0:1}. */
    private static Map<String, Integer> passives(Map<String, String> params) {
        Map<String, Integer> values = new HashMap<>();
        String raw = params.getOrDefault("passives", "");
        for (String part : raw.isBlank() ? new String[0] : raw.split(",")) {
            String[] kv = part.split(":");
            if (kv.length != 2) {
                throw new ApiException(400, "Ungültige Passiven-Angabe: " + part);
            }
            values.put(kv[0], Math.max(0, Input.intValue(kv[1], 400, "Ungültige Passiven-Angabe: " + part)));
        }
        return values;
    }

    /** Regler, eingerechnete und nicht mehr lesbare Passiven. */
    private static Map<String, Object> passiveInfo(Champion champion, List<WikiAbility> abilities,
                                                   Map<String, Integer> values, List<String> unreadHits) {
        InnatePassives.Result innate = InnatePassives.of(champion.id(), abilities, values, 1);
        List<ChampionPassives.Info> controls = new ArrayList<>();
        ChampionPassives.info(champion.id(), abilities).ifPresent(controls::add);
        controls.addAll(innate.controls());
        if (champion.id().equals("Gnar")) {
            controls.add(new ChampionPassives.Info(MEGA, "Mega Gnar", 1));
        }
        if (champion.id().equals("Smolder")) {
            controls.add(new ChampionPassives.Info(DRAGON_STACKS, "Dragon-Practice-Stacks", 1000));
        }
        return Json.obj("controls", controls, "applied", innate.applied(), "unread",
                Stream.concat(innate.unread().stream(), unreadHits.stream()).distinct().toList());
    }

    /** Fähigkeiten nur für Champions mit erfasster Passive; ohne Wiki oder Netz und Cache leer. */
    private List<WikiAbility> passiveAbilities(Champion champion, boolean all) {
        Optional<WikiClient> wiki = ctx.wiki();
        if (wiki.isEmpty() || !(all || ChampionPassives.has(champion.id()) || InnatePassives.has(champion.id())
                || ChampionHits.has(champion.id()) || ChampionSupport.has(champion.id())
                || List.of("Graves", "Yone", "Yunara", "Naafiri").contains(champion.id()))) {
            return List.of();
        }
        try {
            return wiki.get().abilities(champion.id());
        } catch (IOException e) {
            if (!Failures.isExpected(e)) {
                LOG.log(System.Logger.Level.INFO, "Fähigkeiten des Wikis nicht verfügbar", e);
            }
            return List.of();
        }
    }

    /** Wiki-Daten des Champions für die Basiswerte; ohne Wiki, Eintrag oder Netz und Cache {@code null} (dann Data Dragon). */
    private WikiChampionData wikiChampion(Champion champion) {
        return wikiChampion(champion.id());
    }

    private WikiChampionData wikiChampion(String id) {
        Optional<WikiClient> wiki = ctx.wiki();
        if (wiki.isEmpty()) {
            return null;
        }
        try {
            return wiki.get().champion(id).orElse(null);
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
        // Stapel, die auch Champion-Werte ändern, kommen mit den Passiven.
        int championStacks = (int) Math.max(0, Math.min(5000, InnatePassives.hasStacks(champion.id())
                ? passives(params).getOrDefault(InnatePassives.STACKS, 0)
                : Input.doubleParam(params, "champStacks", 0)));
        List<WikiAbility> abilities = wiki.isEmpty() ? List.of() : wiki.get().abilities(champion.id());
        StatBlock bonus = BuildCalculator.totals(build).stats().plus(ItemStacks.stats(build, stacks(params)))
                .plus(runes.at(level))
                .plus(objectives(params).stats())
                .plus(ChampionPassives.stats(champion.id(), abilities, passives(params).getOrDefault("R", 0)))
                .plus(InnatePassives.of(champion.id(), abilities, passives(params), level).stats());
        WikiChampionData wikiChampion = wiki.isEmpty() ? null : wiki.get().champion(champion.id()).orElse(null);
        BaseStats base = BaseStat.merged(champion.stats(),
                mega(champion, passives(params)) ? wikiChampion(MEGA_GNAR) : wikiChampion);
        bonus = bonus.plus(ItemEffects.stats(build, stacks(params), level,
                base.attackRange()));
        FinalStats stats = ChampionBuildCalculator.compute(base, level, bonus, asRatio(champion, wikiChampion),
                adaptiveType(champion, wikiChampion), ChampionBuildCalculator.usesMana(base));
        if (wiki.isEmpty()) {
            // Haste hängt nicht vom Wiki ab; ohne Wiki fehlen nur Immobilisierungen und statische Abklingzeiten.
            return Json.obj("disabled", true, "itemCount", build.size(), "runeCount", runes.size(),
                    "haste", WikiAbilityMath.hasteBySlot(abilities, stats),
                    "summonerSpellHaste", stats.summonerSpellHaste(), "staticCooldowns", List.of());
        }
        return Json.obj("itemCount", build.size(), "runeCount", runes.size(), "abilities", BuildDto.wikiAbilities(abilities, stats,
                        new BuildDto.Against(target(params), build, level, championStacks)),
                "championStacks", InnatePassives.hasStacks(champion.id()) ? null
                        : ChampionStacks.of(abilities).orElse(null),
                "passives", passiveInfo(champion, abilities, passives(params),
                        ChampionHits.of(champion.id(), abilities, stats, null).unread()),
                "haste", WikiAbilityMath.hasteBySlot(abilities, stats), "summonerSpellHaste", stats.summonerSpellHaste(),
                "staticCooldowns", WikiAbilityMath.staticCooldownSlots(abilities));
    }

    /** Angriffstempo-Ratio laut Wiki; ohne Wiki-Daten ({@code null}) das Grundtempo aus Data Dragon. */
    private static double asRatio(Champion champion, WikiChampionData wikiChampion) {
        return wikiChampion == null ? champion.stats().attackSpeed() : wikiChampion.asRatio();
    }

    /** Buffs aus {@code drakes=1,0,0,0,0,0}, {@code baron=25} und {@code elder=35}. */
    private static Objectives objectives(Map<String, String> params) {
        return Objectives.of(ints(params.get("drakes"), "Drachen"),
                (int) Input.doubleParam(params, "baron", 0), (int) Input.doubleParam(params, "elder", 0));
    }

    /** Beschwörerzauber aus {@code spells=ignite,heal}; höchstens zwei. */
    private static List<String> spells(Map<String, String> params) {
        String raw = params.getOrDefault("spells", "");
        return Arrays.stream(raw.split(",")).map(String::strip).filter(s -> !s.isEmpty()).distinct().limit(2).toList();
    }

    /** Runenseite aus {@code runes=8010,9111}, {@code shards=5008,5008,5001} und {@code stacks=9105:10}. */
    private static RunePage runePage(Map<String, String> params, List<Item> build) {
        List<Integer> runes = ints(params.get("runes"), "Runen-ID");
        List<Integer> shards = ints(params.get("shards"), "Shard-ID");
        return RunePage.of(runes, shards, stacks(params), build);
    }

    /** Ziel aus {@code target=Bonus-Leben,Rüstung,Magieresistenz,Leben,aktuelles Leben in %}; ohne Angabe {@code null}. */
    private static Target target(Map<String, String> params) {
        List<Integer> v = ints(params.get("target"), "Zielwerte");
        if (v.isEmpty()) {
            return null;
        }
        if (v.size() != 5 || v.stream().anyMatch(x -> x < 0 || x > 100_000)) {
            throw new ApiException(400, "Ungültiges Ziel: " + params.get("target"));
        }
        return new Target(v.get(0), v.get(1), v.get(2), v.get(3), v.get(4));
    }

    /** Stapel je Runen- oder Item-ID. */
    private static Map<Integer, Integer> stacks(Map<String, String> params) {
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
        return stacks;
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
