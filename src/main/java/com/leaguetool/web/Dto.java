package com.leaguetool.web;

import com.leaguetool.calc.ItemPassives;
import com.leaguetool.calc.ItemStatParser;
import com.leaguetool.calc.RuneEffects;
import com.leaguetool.calc.StatBlock;
import com.leaguetool.calc.StatLabels;
import com.leaguetool.calc.StatType;
import com.leaguetool.data.GameData;
import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.data.PatchTracker;
import com.leaguetool.calc.sync.UpdateReport;
import com.leaguetool.data.wiki.PartStyle;
import com.leaguetool.data.wiki.WikiPatchNotes;
import com.leaguetool.model.Ability;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.Champion;
import com.leaguetool.model.ChampionDetail;
import com.leaguetool.model.Item;
import com.leaguetool.model.Rune;
import com.leaguetool.model.RuneTree;
import com.leaguetool.model.StatShard;
import com.leaguetool.model.SummonerSpell;
import com.leaguetool.util.AppVersion;
import com.leaguetool.util.Text;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.leaguetool.util.ImagePaths.patchIcon;
import static com.leaguetool.util.Json.obj;

/** JSON-Strukturen der Spieldaten und Patch-Notes; Build-Werte stehen in {@link BuildDto}, Statistik in {@link StatsDto}. */
final class Dto {

    private static final List<String> PRIMARY_MODES = List.of("CLASSIC", "ARAM", "URF", "CHERRY");
    private static final int SHORT_MODES = 3;

    private Dto() {
    }

    private static Map<String, Object> updateReport(UpdateReport r) {
        return obj("patch", r.patch(), "checkedAt", r.checkedAt(), "count", r.count(),
                "changes", r.changes(), "review", r.review(), "notes", r.notes(),
                "unconfirmed", WikiValues.unconfirmed());
    }

    /** Ein Papierkorb-Eintrag: {@code item} plus Lösch- und Ablaufzeitpunkt (Draft-Archiv und Fearless-Serien). */
    static Map<String, Object> trashed(Map<String, Object> item, Instant deletedAt, Instant expiresAt) {
        Map<String, Object> trashed = new LinkedHashMap<>(item);
        trashed.put("deletedAt", deletedAt.toString());
        trashed.put("expiresAt", expiresAt.toString());
        return trashed;
    }

    // ------------------------------------------------------------------ Bilder

    private static String runeIcon(String icon) {
        return "/img/rune/" + icon;
    }

    // ------------------------------------------------------------------ Bootstrap

    static Map<String, Object> bootstrap(GameData data, String locale, int version, UpdateReport passives,
                                         UpdateReport runes, PatchTracker.Change patchChange) {
        String patch = data.patch();
        Set<Item> riftItems = Collections.newSetFromMap(new IdentityHashMap<>()); // dieselben Objekte wie in data.items()
        riftItems.addAll(Item.summonersRiftItems(data.items()));
        return obj(
                "version", version,
                "appVersion", AppVersion.get(),
                "patch", patch,
                "offline", data.offline(),
                "patchChange", patchChange == null ? null : obj("from", patchChange.previous(), "to", patchChange.current(),
                        "at", patchChange.changedAt().toString()),
                "itemPassives", updateReport(passives),
                "runeEffectStatus", updateReport(runes),
                "champions", data.champions().stream().map(c -> champion(c, patch)).toList(),
                "items", data.items().parallelStream().map(i -> item(i, patch, riftItems.contains(i))).toList(),
                "statNames", statNames(locale),
                "runeTrees", data.runeTrees().stream().map(Dto::runeTree).toList(),
                "spells", data.summonerSpells().stream().map(s -> spell(s, patch)).toList(),
                "shards", StatShard.ALL.stream().map(s -> obj("id", s.id(), "name", s.name(), "icon", runeIcon(s.icon()))).toList(),
                "shardRows", RuneEffects.shardRows(),
                "runeEffects", RuneEffects.all().stream().map(e -> obj("id", e.id(), "kind", e.kind().name().toLowerCase(Locale.ROOT),
                        "maxStacks", e.maxStacks(), "stackLabel", e.stackLabel(), "summary", e.summary())).toList());
    }

    /** Stat-Namen in der Data-Dragon-Sprache je {@link StatType}-Name: {@code label} (voll) und {@code short}. */
    static Map<String, Object> statNames(String locale) {
        Map<String, Object> names = new LinkedHashMap<>();
        for (StatType type : StatType.values()) {
            names.put(type.name(), obj("label", StatLabels.label(type, locale), "short", StatLabels.shortLabel(type, locale)));
        }
        return names;
    }

    // ------------------------------------------------------------------ Patch-Notes (Wiki)

    /**
     * Summoner's-Rift-Abschnitte eines Patches; {@code patch} ist der Wiki-Titel ({@code V26.23}).
     *
     * @param abilityIcon Icon-URL zu „Champion|Fähigkeit“ oder {@code null}
     */
    static Map<String, Object> patchNotes(String patch, String version, List<WikiPatchNotes.Section> sections, boolean stale,
                                          Function<String, String> abilityIcon, String current, List<String> patches) {
        return obj("patch", patch, "version", version, "stale", stale,
                "sections", sections.stream().map(s -> obj("title", s.title(), "kind", s.kind(), "groups", s.groups().stream()
                        .map(g -> obj("heading", g.heading(), "kind", g.kind(), "ref", g.ref(),
                                "lines", patchLines(g.lines(), abilityIcon)))
                        .toList())).toList(),
                "current", current, "patches", patches);
    }

    /** Patch-Historie eines Champions, neuester Patch zuerst; {@code current} = aktueller Patch ({@code V26.23}). */
    static Map<String, Object> patchHistory(List<WikiPatchNotes.Entry> entries, String current, boolean stale,
                                            Function<String, String> abilityIcon) {
        return obj("current", current, "stale", stale,
                "entries", entries.stream().map(e -> obj("patch", e.patch(), "hotfix", e.hotfix(),
                        "lines", patchLines(e.lines(), abilityIcon))).toList());
    }

    /** Zeilen mit Teilen ({@code style}, {@code ref}, bei Fähigkeiten {@code icon}) und Trend ({@code buff|nerf}). */
    private static List<Map<String, Object>> patchLines(List<WikiPatchNotes.Line> lines, Function<String, String> abilityIcon) {
        return lines.stream().map(l -> obj("depth", l.depth(), "text", l.text(), "trend", l.trend(),
                "parts", l.parts().stream().map(p -> {
                    Map<String, Object> part = obj("text", p.text(), "style", p.style(), "ref", p.ref());
                    if (p.style() == PartStyle.ABILITY && p.ref() != null) {
                        part.put("icon", abilityIcon.apply(p.ref()));
                    }
                    return part;
                }).toList())).toList();
    }

    /** Icon-URL einer Fähigkeit (Data Dragon), wie in den Champion-Details. */
    static String abilityIcon(Ability a, String patch) {
        return patchIcon(patch, a.imageGroup(), a.imageFile());
    }

    private static Map<String, Object> champion(Champion c, String patch) {
        return obj(
                "id", c.id(), "key", c.key(), "name", c.name(), "title", c.title(), "blurb", c.blurb(), "tags", c.tags(),
                "resource", c.resource(),
                "info", obj("attack", c.info().attack(), "defense", c.info().defense(), "magic", c.info().magic()),
                "icon", patchIcon(patch, "champion", c.imageFile()),
                "splash", "/img/splash/" + c.id() + "_0.jpg");
    }

    private static Map<String, Object> item(Item i, String patch, boolean rift) {
        return obj(
                "id", i.id(), "name", i.name(), "plaintext", i.plaintext(),
                "description", Text.htmlToPlain(i.descriptionHtml()),
                "gold", obj("base", i.gold().base(), "total", i.gold().total(), "sell", i.gold().sell()),
                "tags", i.tags(), "from", i.from(), "into", i.into(),
                "rift", rift, "completed", i.isCompleted(),
                "icon", patchIcon(patch, "item", i.imageFile()),
                "stats", statRows(ItemStatParser.parse(i).stats()),
                // Immer aktive Item-Passiven aus dem Build-Rechner (Wert in Prozent bzw. flach wie {@link StatType}).
                "passives", ItemPassives.of(i.id()).stream()
                        .map(p -> obj("name", p.passive(), "type", p.type().name(), "value", p.value())).toList());
    }

    private static Map<String, Object> runeTree(RuneTree t) {
        return obj("id", t.id(), "key", t.key(), "name", t.name(), "icon", runeIcon(t.icon()),
                "slots", t.slots().stream().map(row -> row.stream().map(Dto::rune).toList()).toList());
    }

    /** Data Dragon nennt bei Triple Tonic nur die Namen der Elixiere; Wirkung laut Wiki (Stand Patch 16.23). */
    private static final Map<Integer, String> RUNE_EXTRA_TEXT = Map.of(8313, """
            Elixir of Avarice: 60 Sekunden lang 5 absoluter Bonusschaden je Treffer gegen Vasallen, beim Auslaufen 60 Gold.
            Elixir of Force: 60 Sekunden lang +15 AD oder +25 AP (adaptiv).
            Elixir of Skill: 1 Fähigkeitspunkt.""");

    private static Map<String, Object> rune(Rune r) {
        String longText = Text.htmlToPlain(r.longDesc());
        String shortText = Text.htmlToPlain(r.shortDesc());
        return obj("id", r.id(), "key", r.key(), "name", r.name(), "short", shortText,
                "text", withExtraText(r.id(), longText.isBlank() ? shortText : longText), "icon", runeIcon(r.icon()),
                "treeId", r.treeId(), "slot", r.slot());
    }

    private static String withExtraText(int runeId, String text) {
        String extra = RUNE_EXTRA_TEXT.get(runeId);
        return extra == null ? text : text.strip() + "\n\n" + extra;
    }

    private static Map<String, Object> spell(SummonerSpell s, String patch) {
        List<String> modes = new ArrayList<>(s.modes());
        modes.sort(Comparator.comparingInt((String m) -> {
            int i = PRIMARY_MODES.indexOf(m);
            return i < 0 ? PRIMARY_MODES.size() : i;
        }).thenComparing(Comparator.naturalOrder()));
        String head = modes.stream().limit(SHORT_MODES).collect(Collectors.joining(", "));
        return obj("id", s.id(), "key", s.key(), "name", s.name(), "description", s.description(),
                "cooldown", s.cooldown(), "cooldownText", s.cooldowns().isEmpty() ? "–" : Text.perRank(s.cooldowns()) + " s",
                "rangeText", Text.ranges(s.ranges()), "summonerLevel", s.summonerLevel(), "modes", modes,
                "modesShort", modes.size() > SHORT_MODES ? head + " +" + (modes.size() - SHORT_MODES) : head,
                "classic", s.isClassic(), "icon", patchIcon(patch, "spell", s.imageFile()));
    }

    /**
     * Wertezeilen in Enum-Reihenfolge: {@code key} (Name des {@link StatType}, eindeutig auch bei gleichem Label),
     * {@code label}, {@code value} (formatiert), {@code amount} (Zahl zum Sortieren), {@code percent}.
     */
    static List<Map<String, Object>> statRows(StatBlock block) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map.Entry<StatType, Double> e : block.entries()) {
            StatType type = e.getKey();
            rows.add(obj("key", type.name(), "label", type.label(), "value", type.formatValue(e.getValue()),
                    "amount", e.getValue(), "percent", type.percent()));
        }
        return rows;
    }

    // ------------------------------------------------------------------ Champion-Details

    static Map<String, Object> championDetail(ChampionDetail detail, String patch) {
        List<Map<String, Object>> abilities = new ArrayList<>();
        for (AbilitySlot slot : AbilitySlot.values()) {
            detail.ability(slot).ifPresent(a -> abilities.add(ability(a, patch)));
        }
        return obj("abilities", abilities);
    }

    private static Map<String, Object> ability(Ability a, String patch) {
        int ranks = Math.max(1, Math.max(Math.max(a.maxRank(), a.cooldowns().size()),
                Math.max(a.costs().size(), a.ranges().size())));
        boolean free = a.costType().isBlank() && a.costs().stream().allMatch(v -> v == 0.0);
        List<String> costs = new ArrayList<>();
        List<String> ranges = new ArrayList<>();
        List<String> cooldownTexts = new ArrayList<>();
        for (int i = 0; i < ranks; i++) {
            costs.add(free || i >= a.costs().size() ? "–" : Text.num(a.costs().get(i)));
            ranges.add(i < a.ranges().size() ? Text.range(a.ranges().get(i)) : "–");
            cooldownTexts.add(i < a.cooldowns().size() ? Text.num(a.cooldowns().get(i)) : "–");
        }
        return obj("slot", a.slot().name(), "slotLabel", a.slot().label(), "name", a.name(),
                "description", a.description(), "passive", a.isPassive(), "maxRank", a.maxRank(),
                "costType", a.costType(), "icon", patchIcon(patch, a.imageGroup(), a.imageFile()),
                "ranks", ranks, "cooldowns", a.cooldowns(), "cooldownTexts", cooldownTexts,
                "cooldownSummary", a.cooldowns().isEmpty() ? "" : "Abklingzeit: " + Text.perRank(a.cooldowns()) + " s",
                "costs", costs, "ranges", ranges,
                "hasRankTable", !a.cooldowns().isEmpty() || !a.costs().isEmpty() || !a.ranges().isEmpty());
    }
}
