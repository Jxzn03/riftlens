package com.leaguetool.web;

import com.leaguetool.calc.ChampionHits;
import com.leaguetool.calc.ChampionPassives;
import com.leaguetool.calc.ChampionSupport;
import com.leaguetool.calc.Companions;
import com.leaguetool.calc.ChampionStacks;
import com.leaguetool.calc.InnatePassives;
import com.leaguetool.calc.AdaptiveType;
import com.leaguetool.calc.BuildCalculator;
import com.leaguetool.calc.BuildTotals;
import com.leaguetool.calc.FinalStats;
import com.leaguetool.calc.ItemEffects;
import com.leaguetool.calc.Objectives;
import com.leaguetool.calc.ItemStacks;
import com.leaguetool.calc.JackStacks;
import com.leaguetool.calc.Target;
import com.leaguetool.calc.StatBlock;
import com.leaguetool.calc.StatType;
import com.leaguetool.calc.SkillRanks;
import com.leaguetool.calc.StatCalculator;
import com.leaguetool.data.GameData;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.calc.WikiAbilityMath;
import com.leaguetool.data.wiki.WikiChampionData;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.data.wiki.WikiItems;
import com.leaguetool.model.Champion;
import com.leaguetool.model.Role;
import com.leaguetool.model.Item;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** Champion-Detail, Items und Build-Rechner: {@code champions/…}, {@code items/<id>/wiki} und {@code build}. */
final class ChampionEndpoint {

    private static final System.Logger LOG = System.getLogger(ChampionEndpoint.class.getName());
    /** Eintrag der Mega-Form in den Champion-Daten des Wikis. */
    private static final String MEGA_GNAR = "GnarBig";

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
            case "role" -> Json.obj("role", standardRole(champion).name());
            default -> throw new ApiException(404, "Unbekannter Endpunkt");
        };
    }

    /** Übliche Position: die erste im League-Client laut Wiki, ohne Wiki nach den Data-Dragon-Tags geschätzt. */
    private Role standardRole(Champion champion) {
        WikiChampionData wiki = wikiChampion(champion);
        for (String position : wiki == null ? List.<String>of() : wiki.positions()) {
            switch (position.trim().toLowerCase(Locale.ROOT)) {
                case "top": return Role.TOP;
                case "jungle": return Role.JUNGLE;
                case "middle": return Role.MIDDLE;
                case "bottom": return Role.BOTTOM;
                case "support": return Role.UTILITY;
                default: // unbekannte Schreibweise: nächste Position
            }
        }
        return switch (champion.tags().isEmpty() ? "" : champion.tags().get(0)) {
            case "Marksman" -> Role.BOTTOM;
            case "Support" -> Role.UTILITY;
            case "Mage", "Assassin" -> Role.MIDDLE;
            default -> Role.TOP;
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
    static List<ItemEffects.Control> itemControls(List<Item> build) {
        List<ItemEffects.Control> controls = new ArrayList<>();
        ItemStacks.of(build).forEach(s -> controls.add(new ItemEffects.Control(s.itemId(), s.itemId(), s.name(),
                s.label(), s.max())));
        controls.addAll(ItemEffects.controls(build));
        return controls;
    }

    private Object levels(Champion champion, Map<String, String> params) {
        double fight = fightSeconds(params);
        BuildSide side = side(champion, params, passiveAbilities(champion, fight > 0));
        Target target = target(params);
        WikiChampionData wikiChampion = wikiChampion(champion);
        List<List<Map<String, Object>>> finals = new ArrayList<>();
        List<String> unread = List.of();
        for (int level = StatCalculator.MIN_LEVEL; level <= StatCalculator.MAX_LEVEL; level++) {
            BuildSide.State state = side.at(level, side.setup.stacks(), ranks(params, champion.id(), level), target, fight > 0);
            unread = state.unreadHits();
            finals.add(side.rows(state, fight));
        }
        // Wie in den Basiswerten: Zusatzdaten aus dem Wiki (vom Build unabhängig) auch unter „Werte mit Build“.
        finals.forEach(rows -> rows.addAll(BuildDto.wikiExtraRows(wikiChampion)));
        BuildTotals totals = BuildCalculator.totals(side.setup.items());
        return Json.obj("base", BuildDto.baseRows(champion, wikiChampion), "wiki", wikiChampion != null,
                "wikiInfo", BuildDto.wikiInfo(wikiChampion), "finals", finals, "gold", totals.totalGold(),
                "itemCount", totals.itemCount(), "runeCount", side.runes(side.setup.stacks()).size(),
                "passives", passiveInfo(champion, side.abilities, side.setup.passives(), unread));
    }

    /** Das Setup aus den Parametern mit den Daten des Champions. */
    BuildSide side(Champion champion, Map<String, String> params, List<WikiAbility> abilities) {
        List<Item> build = items(params);
        Map<String, Integer> passives = passives(params);
        WikiChampionData wikiChampion = wikiChampion(champion);
        BuildSide.Source source = new BuildSide.Source(champion, abilities, wikiChampion,
                BuildSide.isMega(champion, passives) ? wikiChampion(MEGA_GNAR) : null,
                pages(Companions.pages(champion.id(), build)));
        BuildSide.Setup setup = new BuildSide.Setup(build, ints(params.get("runes"), "Runen-ID"),
                ints(params.get("shards"), "Shard-ID"), stacks(params), passives,
                (int) Math.max(0, Math.min(5000, Input.doubleParam(params, "champStacks", 0))), spells(params),
                objectives(params), extraStats(params));
        return new BuildSide(source, setup, adaptiveType(champion, wikiChampion), asRatio(champion, wikiChampion));
    }

    /** Werte, die der Simulator frei dazugibt ({@code extra=haste:20,ap:50}). */
    private static final Map<String, StatType> EXTRA_STATS = Map.of("ad", StatType.ATTACK_DAMAGE,
            "ap", StatType.ABILITY_POWER, "haste", StatType.ABILITY_HASTE, "hp", StatType.RUNE_HEALTH,
            "armor", StatType.ARMOR, "mr", StatType.MAGIC_RESIST, "as", StatType.ATTACK_SPEED,
            "crit", StatType.CRIT_CHANCE, "ms", StatType.MOVE_SPEED);

    private static StatBlock extraStats(Map<String, String> params) {
        StatBlock block = StatBlock.EMPTY;
        String raw = params.getOrDefault("extra", "");
        for (String part : raw.isBlank() ? new String[0] : raw.split(",")) {
            String[] kv = part.split(":");
            StatType type = kv.length == 2 ? EXTRA_STATS.get(kv[0]) : null;
            if (type == null) {
                throw new ApiException(400, "Ungültiger Testwert: " + part);
            }
            int value = Input.intValue(kv[1], 400, "Ungültiger Testwert: " + part);
            block = block.plus(StatBlock.of(type, Math.max(0, Math.min(10_000, value))));
        }
        return block;
    }

    /**
     * Ränge Q, W, E, R: von Hand aus {@code ranks=5,3,1,2}, sonst aus der Reihenfolge je Level in
     * {@code skills=QEWQ…} (Statistik), sonst Q vor W vor E; immer auf das am Level Mögliche gekürzt.
     */
    static int[] ranks(Map<String, String> params, String champion, int championLevel) {
        int level = StatCalculator.clampLevel(championLevel); // Level 19 und 20 bringen keinen Skillpunkt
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
            controls.add(new ChampionPassives.Info(BuildSide.MEGA, "Mega Gnar", 1));
        }
        if (champion.id().equals("Smolder")) {
            controls.add(new ChampionPassives.Info(BuildSide.DRAGON_STACKS, "Dragon-Practice-Stacks", 1000));
        }
        return Json.obj("controls", controls, "applied", innate.applied(), "unread",
                Stream.concat(innate.unread().stream(), unreadHits.stream()).distinct().toList());
    }

    /** Fähigkeiten nur für Champions mit erfasster Passive; ohne Wiki oder Netz und Cache leer. */
    private List<WikiAbility> passiveAbilities(Champion champion, boolean all) {
        return all || ChampionPassives.has(champion.id()) || InnatePassives.has(champion.id())
                || ChampionHits.has(champion.id()) || ChampionSupport.has(champion.id())
                || List.of("Graves", "Yone", "Yunara", "Naafiri").contains(champion.id()) ? abilitiesOrNone(champion) : List.of();
    }

    /** Alle Fähigkeiten laut Wiki; ohne Wiki oder Netz und Cache leer. */
    List<WikiAbility> abilitiesOrNone(Champion champion) {
        try {
            return abilities(champion);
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
        int level = StatCalculator.clampLevel((int) Input.doubleParam(params, "level", 11));
        // Der Aufruf bricht ohne Wiki-Antwort ab, die Karte nennt dann den Grund.
        return insights(side(champion, params, abilities(champion)), level, target(params));
    }

    /** Alle Fähigkeiten laut Wiki; leer, wenn das Wiki aus ist. */
    List<WikiAbility> abilities(Champion champion) throws IOException {
        Optional<WikiClient> wiki = ctx.wiki();
        return wiki.isEmpty() ? List.of() : wiki.get().abilities(champion.id());
    }

    /** Fähigkeiten mit dem Setup auf einem Level, gegen das Ziel ({@code null} = ohne). */
    Map<String, Object> insights(BuildSide side, int level, Target target) {
        List<WikiAbility> abilities = side.abilities;
        FinalStats stats = side.stats(level);
        int runeCount = side.runes(side.setup.stacks()).size();
        if (ctx.wiki().isEmpty()) {
            // Haste hängt nicht vom Wiki ab; ohne Wiki fehlen nur Immobilisierungen und statische Abklingzeiten.
            return Json.obj("disabled", true, "itemCount", side.setup.items().size(), "runeCount", runeCount,
                    "haste", WikiAbilityMath.hasteBySlot(abilities, stats),
                    "summonerSpellHaste", stats.summonerSpellHaste(), "staticCooldowns", List.of());
        }
        String id = side.champion.id();
        return Json.obj("itemCount", side.setup.items().size(), "runeCount", runeCount,
                "abilities", BuildDto.wikiAbilities(abilities, stats,
                        new BuildDto.Against(target, side.setup.items(), stats.level(), side.championStacks())),
                "championStacks", InnatePassives.hasStacks(id) ? null : ChampionStacks.of(abilities).orElse(null),
                "passives", passiveInfo(side.champion, abilities, side.setup.passives(),
                        ChampionHits.of(id, abilities, stats, null).unread()),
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
