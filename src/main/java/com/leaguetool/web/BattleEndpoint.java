package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.calc.AdaptiveType;
import com.leaguetool.calc.BattleSim;
import com.leaguetool.calc.BuildCalculator;
import com.leaguetool.calc.Fight;
import com.leaguetool.calc.FinalStats;
import com.leaguetool.calc.ItemNotes;
import com.leaguetool.calc.JackStacks;
import com.leaguetool.calc.RuneEffects;
import com.leaguetool.calc.RuneNotes;
import com.leaguetool.calc.StatCalculator;
import com.leaguetool.calc.StatType;
import com.leaguetool.calc.SupportEffects;
import com.leaguetool.calc.Target;
import com.leaguetool.data.GameData;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.model.Ability;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.Champion;
import com.leaguetool.model.Item;
import com.leaguetool.util.Json;
import com.leaguetool.util.Text;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Battle-Simulator: {@code POST battle} rechnet zwei Setups gegeneinander, {@code POST battle/levels} denselben Kampf auf
 * jedem Level. Die Seiten kommen vollständig aus der Anfrage; hier wird nichts abgerufen außer Wiki und Data Dragon.
 */
final class BattleEndpoint {

    private static final int FROZEN_HEART = 3110;
    private static final int RANDUINS = 3143;
    /** Items mit Grievous Wounds (siehe {@link ItemNotes}); der Wert steht dort fest. */
    private static final List<Integer> WOUNDS = List.of(3123, 3916, 3165, 3033, 6609);
    private static final double WOUNDS_PERCENT = 40;
    private static final Map<Integer, String> UNCOUNTED_ITEMS = Map.of(3047, "Plated Steelcaps: weniger Schaden durch Angriffe",
            3174, "Armored Advance: weniger Schaden durch Angriffe");
    private static final Set<String> COMBO_STEPS = Set.of("Q", "W", "E", "R", BattleSim.ATTACK);
    private static final int MAX_COMBO = 30;
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");

    private final WebContext ctx;
    private final ChampionEndpoint champions;

    BattleEndpoint(WebContext ctx, ChampionEndpoint champions) {
        this.ctx = ctx;
        this.champions = champions;
    }

    Object handle(List<String> path, JsonNode request) throws IOException {
        Contender me = contender(request.path("me"), request.path("enemy"));
        Contender enemy = contender(request.path("enemy"), request.path("me"));
        if (me.build == null) {
            throw new ApiException(400, "Für die eigene Seite fehlt ein Champion");
        }
        BattleSim.Plan plan = plan(request.path("fight"));
        if (path.size() == 1) {
            return battle(me, enemy, plan, request);
        }
        if (path.size() == 2 && path.get(1).equals("levels")) {
            return levels(me, enemy, plan);
        }
        throw new ApiException(404, "Unbekannter Endpunkt");
    }

    /** Eine Seite: ein Champion mit Setup oder ein Dummy ({@code build == null}). */
    private static final class Contender {
        private BuildSide build;
        private Map<String, String> params = Map.of();
        private Map<AbilitySlot, Ability> spells = Map.of();
        private Target dummy;
        private int level;
        private int maxLevel = StatCalculator.MAX_LEVEL;
        private double percent;
        private Set<Integer> fixed = Set.of();

        int[] ranks(int atLevel) {
            return ChampionEndpoint.ranks(params, build.champion.id(), atLevel);
        }

        /** Als Ziel des anderen, mit dem Leben zu Beginn. */
        Target target(int atLevel) {
            if (build == null) {
                return dummy;
            }
            FinalStats f = build.stats(atLevel);
            return new Target(f.bonusHealth(), f.armor(), f.magicResist(), f.maxHealth(), percent);
        }
    }

    private Object battle(Contender me, Contender enemy, BattleSim.Plan plan, JsonNode request) throws IOException {
        BattleSim.Result r = run(me, me.level, enemy, enemy.level, plan);
        Map<String, Object> mine = side(me, enemy);
        Map<String, List<Map<String, Object>>> myGains = gains(me, request.path("me"), request.path("enemy"));
        addDamage(myGains, request.path("me"), request.path("enemy"), r.mine(), r.duration(), changed -> {
            BattleSim.Result other = run(changed, changed.level, enemy, enemy.level, plan);
            return Map.entry(other.mine(), other.duration());
        });
        mine.put("gains", myGains);
        Map<String, Object> theirs = enemy.build == null ? null : side(enemy, me);
        if (theirs != null) {
            Map<String, List<Map<String, Object>>> foeGains = gains(enemy, request.path("enemy"), request.path("me"));
            if (plan.mode() == BattleSim.Mode.DUEL) {
                addDamage(foeGains, request.path("enemy"), request.path("me"), r.enemy(), r.duration(), changed -> {
                    BattleSim.Result other = run(me, me.level, changed, changed.level, plan);
                    return Map.entry(other.enemy(), other.duration());
                });
            }
            theirs.put("gains", foeGains);
        }
        return Json.obj("me", mine, "enemy", theirs,
                "fight", Json.obj("duration", r.duration(), "enemyStart", start(enemy), "myStart", start(me),
                        "enemyMax", enemy.target(enemy.level).maxHealth(), "myMax", me.target(me.level).maxHealth(),
                        "mine", outcome(r.mine()), "enemy", outcome(r.enemy()), "events", r.events(), "points", r.points()));
    }

    /** Derselbe Kampf mit dem geänderten Kämpfer: sein Ergebnis und die Dauer. */
    private interface Rerun {
        Map.Entry<BattleSim.Outcome, Double> with(Contender changed);
    }

    /** Hängt an jeden Eintrag unter „Stapel“, wie viel Schaden er in diesem Kampf ausmacht. */
    private void addDamage(Map<String, List<Map<String, Object>>> gains, JsonNode setup, JsonNode foe,
                           BattleSim.Outcome with, double duration, Rerun rerun) throws IOException {
        for (var entry : gains.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("stack:") && !key.startsWith("passive:") && !key.equals("champStacks")) {
                continue;
            }
            var without = rerun.with(contender(BuffGains.without(setup, key), foe));
            List<Map<String, Object>> lines = new ArrayList<>(entry.getValue());
            lines.add(Json.obj("text", damageText(with, duration, without.getKey(), without.getValue())));
            entry.setValue(lines);
        }
    }

    /** Ohne Kill zählt der Schaden; endet der Kampf mit einem Kill, DPS und die gewonnene Zeit. */
    private static String damageText(BattleSim.Outcome with, double duration, BattleSim.Outcome without, double other) {
        boolean kills = with.killTime() != null || without.killTime() != null;
        long amount = Math.round(kills ? dps(with, duration) - dps(without, other) : with.damage() - without.damage());
        String text = amount == 0 ? "" : (amount > 0 ? "+" : "") + amount + (kills ? " DPS" : " Schaden im Kampf");
        if (with.killTime() != null && without.killTime() == null) {
            text += (text.isEmpty() ? "" : ", ") + "tötet erst damit";
        } else if (with.killTime() != null && without.killTime() - with.killTime() >= 0.05) {
            text += (text.isEmpty() ? "" : ", ") + "Kill " + String.format(Locale.GERMANY, "%.1f", without.killTime() - with.killTime())
                    + " s früher";
        }
        return text.isEmpty() ? "Kein Schadensunterschied in diesem Kampf" : text;
    }

    private static double dps(BattleSim.Outcome outcome, double duration) {
        return duration > 0 ? outcome.damage() / duration : outcome.damage();
    }

    private static double start(Contender c) {
        return c.target(c.level).maxHealth() * c.percent / 100;
    }

    /**
     * Beide Seiten auf demselben Level, damit man die Stärke über das Spiel sieht; über 18 hinaus steigt nur ein
     * Toplaner. Ein Dummy bleibt, wie er ist. Die Level hängen nicht voneinander ab und laufen gleichzeitig;
     * {@link BuildSide} und die Kampfregeln werden dabei nur gelesen.
     */
    private Object levels(Contender me, Contender enemy, BattleSim.Plan plan) {
        return Json.obj("levels", IntStream.rangeClosed(StatCalculator.MIN_LEVEL, Math.max(me.maxLevel, enemy.maxLevel))
                .parallel().mapToObj(level -> levelRow(me, enemy, level, plan)).toList());
    }

    private Map<String, Object> levelRow(Contender me, Contender enemy, int level, BattleSim.Plan plan) {
        int mine = Math.min(level, me.maxLevel);
        int theirs = Math.min(level, enemy.maxLevel);
        BattleSim.Result r = run(me, mine, enemy, theirs, plan);
        return Json.obj("level", level, "damage", r.mine().damage(), "taken", r.enemy().damage(),
                "killTime", r.mine().killTime(), "deathTime", r.enemy().killTime(),
                "enemyHealth", enemy.target(theirs).maxHealth() * enemy.percent / 100);
    }

    private static Map<String, Object> outcome(BattleSim.Outcome o) {
        List<Map<String, Object>> sources = o.sources().entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(e -> Json.obj("name", e.getKey(), "damage", e.getValue())).toList();
        return Json.obj("damage", o.damage(), "sources", sources, "healed", o.healed(), "shielded", o.shielded(),
                "healthLeft", o.healthLeft(), "killTime", o.killTime(), "attacks", o.attacks(), "casts", o.casts(),
                "manaUsed", o.manaUsed(), "manaOut", o.manaOut(), "stacks", o.stacks());
    }

    // ------------------------------------------------------------------ Kampf

    private BattleSim.Result run(Contender me, int myLevel, Contender enemy, int enemyLevel, BattleSim.Plan plan) {
        return BattleSim.run(simSide(me, myLevel, enemy.target(enemyLevel)), simSide(enemy, enemyLevel, me.target(myLevel)),
                plan);
    }

    private static BattleSim.Side simSide(Contender c, int level, Target foe) {
        if (c.build == null) {
            return new BattleSim.Side(null, BattleSim.Body.dummy(c.dummy.maxHealth(), c.percent), List.of(), List.of(),
                    Map.of());
        }
        BuildSide build = c.build;
        List<Item> items = build.setup.items();
        int[] ranks = c.ranks(level);
        BattleSim.Fighter fighter = (stacks, percent) -> {
            Target target = new Target(foe.bonusHealth(), foe.armor(), foe.magicResist(), foe.maxHealth(), percent);
            BuildSide.State s = build.at(level, stacks, ranks, target, true);
            double heal = s.procs().stream().filter(p -> p.heal() && p.percent()).mapToDouble(p -> p.value()).sum();
            return new BattleSim.Snapshot(s.stats(), s.style(), s.hits(), skills(c, s, ranks), heal, target);
        };
        BuildSide.State s = build.at(level, build.setup.stacks(), ranks, foe, false);
        FinalStats f = s.stats();
        boolean plated = build.setup.runes().contains(RuneEffects.BONE_PLATING);
        double[] plating = plated ? RuneEffects.bonePlating(level) : new double[] {0, 0};
        BattleSim.Body body = new BattleSim.Body(f.maxHealth(), c.percent, f.healthRegen(),
                build.usesMana() ? f.maxMana() : 0, build.usesMana() ? f.manaRegen() : 0,
                ItemNotes.number(items, FROZEN_HEART, 2), ItemNotes.number(items, RANDUINS, 1), plating[0], (int) plating[1],
                items.stream().anyMatch(i -> WOUNDS.contains(i.id())) ? WOUNDS_PERCENT : 0,
                rescues(s.support(), BattleEndpoint::isLifeline), rescues(s.support(), BattleEndpoint::isSpell));
        return new BattleSim.Side(fighter, body, items, build.setup.runes(), build.setup.stacks(), c.fixed);
    }

    private static boolean isLifeline(SupportEffects.Support s) {
        return s.label().contains("Lifeline");
    }

    private static boolean isSpell(SupportEffects.Support s) {
        return s.label().startsWith("Barrier: ") || s.label().startsWith("Heal: ");
    }

    private static List<BattleSim.Rescue> rescues(List<SupportEffects.Support> support,
                                                  Predicate<SupportEffects.Support> kind) {
        return support.stream().filter(kind).map(s -> new BattleSim.Rescue(s.label(), s.value(), s.shield(),
                s.label().contains("magisch"))).toList();
    }

    /** Q, W, E und R auf ihrem Rang; Fähigkeiten ohne lesbaren Schaden zählen nur in der Abfolge. */
    private static List<BattleSim.Skill> skills(Contender c, BuildSide.State s, int[] ranks) {
        List<BattleSim.Skill> skills = new ArrayList<>();
        List<WikiAbility> abilities = c.build.formAbilities();
        List<AbilitySlot> slots = List.of(AbilitySlot.Q, AbilitySlot.W, AbilitySlot.E, AbilitySlot.R);
        for (int i = 0; i < slots.size(); i++) {
            AbilitySlot slot = slots.get(i);
            List<WikiAbility> own = abilities.stream().filter(a -> a.slot() == slot).toList();
            if (ranks[i] == 0 || own.isEmpty()) {
                continue;
            }
            Fight.Cast cast = s.casts().stream().filter(x -> own.stream().anyMatch(a -> a.name().equals(x.name())))
                    .findFirst().orElse(null);
            WikiAbility ability = cast == null ? own.get(0)
                    : own.stream().filter(a -> a.name().equals(cast.name())).findFirst().orElseThrow();
            double cooldown = cast == null ? BuildDto.cooldown(ability, ranks[i] - 1, s.stats()) : cast.cooldown();
            skills.add(new BattleSim.Skill(slot.name(), ability.name(), cast == null ? 0 : cast.damage(), type(ability),
                    cooldown, castTime(ability), mana(c.spells.get(slot), ranks[i])));
        }
        return skills;
    }

    private static Target.Damage type(WikiAbility a) {
        String type = a.damageType().toLowerCase(Locale.ROOT);
        return type.contains("physical") ? Target.Damage.PHYSICAL : type.contains("true") ? Target.Damage.TRUE
                : Target.Damage.MAGIC;
    }

    /** Zauberzeit laut Wiki („0.25“); „none“ = sofort, ohne lesbare Zahl der übliche Wert. */
    private static double castTime(WikiAbility a) {
        if (a.castTime().toLowerCase(Locale.ROOT).startsWith("none")) {
            return 0;
        }
        Matcher m = NUMBER.matcher(a.castTime());
        double time = m.find() ? Double.parseDouble(m.group()) : BattleSim.DEFAULT_CAST;
        return time > 3 ? BattleSim.DEFAULT_CAST : time;
    }

    private static double mana(Ability a, int rank) {
        return a == null || a.costs().isEmpty() || !a.costType().toLowerCase(Locale.ROOT).contains("man") ? 0
                : a.costs().get(Math.min(rank, a.costs().size()) - 1);
    }

    // ------------------------------------------------------------------ Anzeige je Seite

    private Map<String, Object> side(Contender c, Contender foe) {
        BuildSide build = c.build;
        List<Item> items = build.setup.items();
        Target target = foe.target(foe.level);
        BuildSide.State s = build.at(c.level, build.setup.stacks(), c.ranks(c.level), target, false);
        return Json.obj("champion", build.champion.id(), "level", c.level, "ranks", c.ranks(c.level),
                "gold", BuildCalculator.totals(items).totalGold(), "values", values(build, c.level, s.stats()),
                "effects", build.effectRows(s), "itemControls", ChampionEndpoint.itemControls(items),
                "jackStacks", JackStacks.count(items), "jackAdaptive", JackStacks.adaptiveForce(JackStacks.count(items)),
                "jackAdaptiveAd", JackStacks.adaptiveForce(JackStacks.count(items)) * AdaptiveType.AD_PER_POINT,
                "insights", champions.insights(build, c.level, target), "ignored", ignored(build, s));
    }

    private Map<String, List<Map<String, Object>>> gains(Contender c, JsonNode setup, JsonNode foe) throws IOException {
        Target target = null;
        BuildSide.State s = c.build.at(c.level, c.build.setup.stacks(), c.ranks(c.level), target, false);
        BuffGains.Sheet current = new BuffGains.Sheet(values(c.build, c.level, s.stats()), c.build.effectRows(s));
        return BuffGains.of(setup, current, changed -> {
            Map<String, String> params = params(changed, percent(foe));
            BuildSide build = champions.side(c.build.champion, params, champions.abilitiesOrNone(c.build.champion));
            BuildSide.State other = build.at(c.level, build.setup.stacks(),
                    ChampionEndpoint.ranks(params, build.champion.id(), c.level), target, false);
            return new BuffGains.Sheet(values(build, c.level, other.stats()), build.effectRows(other));
        });
    }

    /** Grundwert auf dem Level, was das Setup dazugibt und die Summe. */
    private static List<Map<String, Object>> values(BuildSide side, int level, FinalStats f) {
        FinalStats base = side.baseStats(level);
        List<Map<String, Object>> rows = new ArrayList<>();
        value(rows, "Leben", base, f, FinalStats::maxHealth, 0, "");
        value(rows, "Lebensreg. (5 s)", base, f, FinalStats::healthRegen, 1, "");
        value(rows, side.usesMana() ? "Mana" : "Ressource", base, f, FinalStats::maxMana, 0, "");
        value(rows, "Angriffsschaden", base, f, FinalStats::totalAd, 1, "");
        value(rows, "Fähigkeitsstärke", base, f, FinalStats::abilityPower, 0, "");
        value(rows, "Angriffstempo", base, f, FinalStats::attackSpeed, 3, "");
        rows.get(rows.size() - 1).put("bonusPercent", f.bonus().get(StatType.ATTACK_SPEED));
        value(rows, "Rüstung", base, f, FinalStats::armor, 1, "");
        value(rows, "Magieresistenz", base, f, FinalStats::magicResist, 1, "");
        value(rows, "Reichweite", base, f, FinalStats::attackRange, 0, "");
        value(rows, "Lauftempo", base, f, FinalStats::moveSpeed, 1, "");
        value(rows, "Ability Haste", base, f, FinalStats::abilityHaste, 0, "");
        value(rows, "Krit-Chance", base, f, FinalStats::critChance, 0, " %");
        value(rows, "Tödlichkeit", base, f, bonus(StatType.LETHALITY), 1, "");
        value(rows, "Rüstungsdurchdringung", base, f, bonus(StatType.ARMOR_PENETRATION), 0, " %");
        value(rows, "Magiedurchdringung", base, f, bonus(StatType.MAGIC_PENETRATION), 0, "");
        value(rows, "Magiedurchdringung (%)", base, f, bonus(StatType.MAGIC_PENETRATION_PERCENT), 0, " %");
        value(rows, "Lebensraub", base, f, bonus(StatType.LIFE_STEAL), 1, " %");
        value(rows, "Omnivampir", base, f, bonus(StatType.OMNIVAMP), 1, " %");
        value(rows, "Zähigkeit", base, f, bonus(StatType.TENACITY), 0, " %");
        value(rows, "Slow-Resistenz", base, f, bonus(StatType.SLOW_RESIST), 0, " %");
        value(rows, "Eff. Leben (physisch)", base, f, FinalStats::effectiveHealthPhysical, 0, "");
        value(rows, "Eff. Leben (magisch)", base, f, FinalStats::effectiveHealthMagic, 0, "");
        return rows;
    }

    private static ToDoubleFunction<FinalStats> bonus(StatType type) {
        return f -> f.bonus().get(type);
    }

    private static void value(List<Map<String, Object>> rows, String label, FinalStats base, FinalStats total,
                              ToDoubleFunction<FinalStats> get, int decimals, String unit) {
        double from = get.applyAsDouble(base);
        double to = get.applyAsDouble(total);
        double bonus = to - from;
        rows.add(Json.obj("label", label, "base", Text.num(from, decimals) + unit,
                "bonus", Math.abs(bonus) < 0.0005 ? "–" : (bonus > 0 ? "+" : "") + Text.num(bonus, decimals) + unit,
                "total", Text.num(to, decimals) + unit, "value", to));
    }

    /** Effekte des Setups, die der Kampfablauf nicht rechnet. */
    private static List<String> ignored(BuildSide build, BuildSide.State s) {
        List<String> names = new ArrayList<>();
        List<Item> items = build.setup.items();
        if (build.abilities.isEmpty()) {
            names.add("Fähigkeiten: Wiki-Daten fehlen, gerechnet wird nur mit Angriffen");
        }
        s.support().stream().filter(x -> !isLifeline(x) && !isSpell(x)).forEach(x -> names.add(x.label()));
        s.procs().stream().filter(p -> p.heal() && !p.percent()).forEach(p -> names.add(p.label()));
        ItemNotes.of(items, s.stats()).stream().map(RuneNotes.Note::label)
                .filter(l -> !l.startsWith("Frozen Heart") && !l.startsWith("Randuin") && !l.endsWith("Grievous Wounds"))
                .forEach(names::add);
        items.stream().map(i -> UNCOUNTED_ITEMS.get(i.id())).filter(Objects::nonNull).forEach(names::add);
        s.companions().hits().forEach(h -> names.add(h.label()));
        s.own().notes().forEach(n -> names.add(n.label()));
        build.setup.objectives().notes().forEach(n -> names.add(n.label()));
        BuildCalculator.totals(items).unparsed().forEach(names::add);
        s.unreadHits().forEach(n -> names.add(n + " (Wiki-Text nicht lesbar)"));
        return names.stream().distinct().toList();
    }

    // ------------------------------------------------------------------ Anfrage lesen

    private Contender contender(JsonNode node, JsonNode foe) throws IOException {
        if (!node.isObject()) {
            throw new ApiException(400, "Zwei Seiten erwartet: me und enemy");
        }
        Contender c = new Contender();
        c.percent = percent(node);
        c.fixed = BattleSim.healthStacks(100, 100).keySet().stream()
                .filter(key -> node.path("stacks").has(String.valueOf(key))).collect(Collectors.toSet());
        c.maxLevel = "TOP".equals(node.path("role").asText()) ? StatCalculator.TOP_MAX_LEVEL : StatCalculator.MAX_LEVEL;
        c.level = Math.max(StatCalculator.MIN_LEVEL, Math.min(c.maxLevel, node.path("level").asInt(11)));
        String id = node.path("champion").asText("");
        if (id.isEmpty()) {
            JsonNode d = node.path("dummy");
            double health = clamp(d.path("hp").asDouble(2000), 1, 100_000);
            c.dummy = new Target(clamp(d.path("bonusHp").asDouble(0), 0, health), clamp(d.path("armor").asDouble(0), 0, 10_000),
                    clamp(d.path("mr").asDouble(0), 0, 10_000), health, c.percent);
            return c;
        }
        GameData data = ctx.awaitData();
        Champion champion = data.championById(id).orElseThrow(() -> new ApiException(400, "Unbekannter Champion"));
        c.params = params(node, percent(foe));
        c.build = champions.side(champion, c.params, champions.abilitiesOrNone(champion));
        c.spells = costs(data, champion);
        return c;
    }

    /** Manakosten aus Data Dragon; sind sie nicht erreichbar, fehlt nur der Mana-Hinweis. */
    private Map<AbilitySlot, Ability> costs(GameData data, Champion champion) {
        Map<AbilitySlot, Ability> spells = new EnumMap<>(AbilitySlot.class);
        try {
            var detail = ctx.gameDataService().championDetail(data.patch(), champion.id());
            for (AbilitySlot slot : AbilitySlot.values()) {
                detail.ability(slot).ifPresent(a -> spells.put(slot, a));
            }
        } catch (IOException e) {
            if (!Failures.isExpected(e)) {
                System.getLogger(BattleEndpoint.class.getName())
                        .log(System.Logger.Level.INFO, "Manakosten nicht verfügbar", e);
            }
        }
        return spells;
    }

    /** Das Setup als Parameter wie bei {@code champions/<id>/levels}: ein Lesen und Prüfen für beide Wege. */
    private static Map<String, String> params(JsonNode node, double foePercent) {
        Map<String, String> params = new HashMap<>();
        for (String list : List.of("items", "runes", "shards", "ranks", "spells", "drakes")) {
            List<String> values = new ArrayList<>();
            node.path(list).forEach(v -> values.add(v.asText()));
            params.put(list, String.join(",", values));
        }
        for (String map : List.of("stacks", "passives", "extra")) {
            List<String> values = new ArrayList<>();
            node.path(map).fields().forEachRemaining(e -> {
                if (e.getValue().asInt() > 0) {
                    values.add(e.getKey() + ":" + e.getValue().asInt());
                }
            });
            params.put(map, String.join(",", values));
        }
        // Vor dem Kampf gilt für die Runen und Items nach Leben der Stand zu Beginn; im Kampf rechnet ihn BattleSim.
        String automatic = BattleSim.healthStacks(percent(node), foePercent).entrySet().stream()
                .filter(e -> !node.path("stacks").has(String.valueOf(e.getKey())))
                .map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(","));
        params.merge("stacks", automatic, (own, auto) -> own.isEmpty() ? auto : auto.isEmpty() ? own : own + "," + auto);
        params.put("skills", node.path("skills").asText(""));
        params.put("champStacks", String.valueOf(node.path("champStacks").asInt(0)));
        params.put("baron", String.valueOf(node.path("baron").asInt(0)));
        params.put("elder", String.valueOf(node.path("elder").asInt(0)));
        return params;
    }

    private static BattleSim.Plan plan(JsonNode node) {
        BattleSim.Mode mode = Input.enumValue(BattleSim.Mode.class,
                node.path("mode").asText("time").toUpperCase(Locale.ROOT), "Unbekannte Kampfart");
        List<String> combo = new ArrayList<>();
        for (JsonNode step : node.path("combo")) {
            if (!COMBO_STEPS.contains(step.asText()) || combo.size() == MAX_COMBO) {
                throw new ApiException(400, "Ungültige Abfolge");
            }
            combo.add(step.asText());
        }
        return new BattleSim.Plan(mode, clamp(node.path("seconds").asDouble(8), 1, 60), combo,
                node.path("enemyFirst").asBoolean(false));
    }

    private static double percent(JsonNode side) {
        return clamp(side.path("hpPct").asDouble(100), 1, 100);
    }

    private static double clamp(double value, double min, double max) {
        return Double.isNaN(value) ? min : Math.max(min, Math.min(max, value));
    }
}
