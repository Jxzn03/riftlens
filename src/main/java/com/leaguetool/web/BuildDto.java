package com.leaguetool.web;

import com.leaguetool.calc.AdaptiveType;
import com.leaguetool.calc.BaseStat;
import com.leaguetool.calc.BuildTotals;
import com.leaguetool.calc.CooldownCalculator;
import com.leaguetool.calc.Fight;
import com.leaguetool.calc.FinalStats;
import com.leaguetool.calc.ItemEffects;
import com.leaguetool.calc.RuneNotes;
import com.leaguetool.calc.RuneProcs;
import com.leaguetool.calc.AttackHits;
import com.leaguetool.calc.ChampionStacks;
import com.leaguetool.calc.HealthShare;
import com.leaguetool.calc.MixedDamage;
import com.leaguetool.calc.Target;
import com.leaguetool.calc.TextDamage;
import com.leaguetool.data.wiki.WikiLevelingParser;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.Item;
import com.leaguetool.calc.StatCalculator;
import com.leaguetool.calc.ScalingStat;
import com.leaguetool.calc.StatType;
import com.leaguetool.calc.SupportEffects;
import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.calc.WikiAbilityMath;
import com.leaguetool.data.wiki.WikiChampionData;
import com.leaguetool.data.wiki.WikiLeveling;
import com.leaguetool.data.wiki.WikiRatio;
import com.leaguetool.model.Ability;
import com.leaguetool.model.BaseStats;
import com.leaguetool.model.Champion;
import com.leaguetool.util.Text;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.leaguetool.util.Json.obj;

/** JSON-Strukturen des Build-Rechners: Werte je Level, Endwerte und Wiki-Fähigkeiten. */
final class BuildDto {

    private BuildDto() {
    }

    // ------------------------------------------------------------------ Werte je Level

    /** Grundwerte nur aus Data Dragon (ohne Wiki). */
    static List<Map<String, Object>> baseRows(Champion c) {
        return baseRows(c, null);
    }

    /**
     * Grundwerte als Zeilen; jede Zeile enthält die Werte aller Level bis 20 (nur Toplaner erreichen 19 und 20). Mit
     * Wiki-Daten gelten deren Werte (Data Dragon ist bei einzelnen Werten ungenau); weicht Data Dragon ab, nennt
     * {@code dd} dessen Wert. Danach folgen die Zusatzdaten aus dem Wiki (Angriffstempo-Ratio, Windup).
     */
    static List<Map<String, Object>> baseRows(Champion c, WikiChampionData w) {
        BaseStats s = c.stats();
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(statRow("Leben", s.hp(), s.hpPerLevel(), w, WikiChampionData::hpBase, WikiChampionData::hpLvl));
        rows.add(extra(statRow("Lebensreg. (5 s)", s.hpRegen(), s.hpRegenPerLevel(), w, WikiChampionData::hp5Base,
                WikiChampionData::hp5Lvl)));
        if (s.mp() > 0) {
            String res = c.resource().isBlank() ? "Ressource" : c.resource();
            rows.add(statRow(res, s.mp(), s.mpPerLevel(), w, WikiChampionData::mpBase, WikiChampionData::mpLvl));
            rows.add(extra(statRow(res + "-Reg. (5 s)", s.mpRegen(), s.mpRegenPerLevel(), w, WikiChampionData::mp5Base,
                WikiChampionData::mp5Lvl)));
        }
        rows.add(statRow("Angriffsschaden", s.attackDamage(), s.attackDamagePerLevel(), w, WikiChampionData::damBase, WikiChampionData::damLvl));
        boolean wikiAs = w != null && w.asBase() > 0;
        double asBase = wikiAs ? w.asBase() : s.attackSpeed();
        double asLvl = wikiAs ? w.asLvl() : s.attackSpeedPerLevel();
        List<String> attackSpeed = new ArrayList<>();
        for (int level = StatCalculator.MIN_LEVEL; level <= StatCalculator.TOP_MAX_LEVEL; level++) {
            attackSpeed.add(Text.num(StatCalculator.attackSpeedAtLevel(asBase, asLvl, level), 3));
        }
        Map<String, Object> as = obj("label", "Angriffstempo", "base", Text.num(asBase),
                "perLevel", "+" + Text.num(asLvl) + " %", "values", attackSpeed);
        if (differs(s.attackSpeed(), s.attackSpeedPerLevel(), asBase, asLvl)) {
            as.put("dd", Text.num(s.attackSpeed()) + " / +" + Text.num(s.attackSpeedPerLevel()) + " %");
        }
        rows.add(extra(as));
        rows.add(statRow("Rüstung", s.armor(), s.armorPerLevel(), w, WikiChampionData::armBase, WikiChampionData::armLvl));
        rows.add(statRow("Magieresistenz", s.spellBlock(), s.spellBlockPerLevel(), w, WikiChampionData::mrBase, WikiChampionData::mrLvl));
        rows.add(extra(statRow("Reichweite", s.attackRange(), 0, w, WikiChampionData::range, d -> 0)));
        rows.add(statRow("Lauftempo", s.moveSpeed(), 0, w, WikiChampionData::ms, d -> 0));
        if (w != null) {
            rows.add(extra(fixedRow("Angriffstempo-Ratio", Text.num(w.asRatio()))));
            w.windupPercent().ifPresent(p -> rows.add(extra(fixedRow("Windup", Text.percent(p)))));
        }
        return rows;
    }

    /** Zusatzzeilen für „Werte mit Build“ (Angriffstempo-Ratio, Windup); leer ohne Wiki. */
    static List<Map<String, Object>> wikiExtraRows(WikiChampionData d) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (d != null) {
            rows.add(extra(row("Angriffstempo-Ratio", Text.num(d.asRatio()), "")));
            d.windupPercent().ifPresent(p -> rows.add(extra(row("Windup", Text.percent(p), ""))));
        }
        return rows;
    }

    /** Zusatzangaben aus dem Wiki unter der Tabelle (Positionen, adaptiver Typ, Nah-/Fernkampf), leer ohne. */
    static String wikiInfo(WikiChampionData d) {
        if (d == null) {
            return "";
        }
        List<String> info = new ArrayList<>();
        if (!d.positions().isEmpty()) {
            info.add("Positionen: " + String.join(", ", d.positions()));
        }
        if (!d.adaptiveType().isBlank()) {
            info.add("Adaptiv: " + d.adaptiveType());
        }
        if (!d.rangeType().isBlank()) {
            info.add(d.rangeType());
        }
        return String.join(" · ", info);
    }

    /** Markiert eine Zeile als Zusatzwert: Die Tabelle zeigt sie erst nach dem Aufklappen. */
    private static Map<String, Object> extra(Map<String, Object> row) {
        row.put("extra", true);
        return row;
    }

    /** Überschrift, unter der die Oberfläche die Zeile führt; ohne Block ist es ein Wert des Champions. */
    private static Map<String, Object> block(String name, Map<String, Object> row) {
        row.put("block", name);
        return row;
    }

    private static Map<String, Object> fixedRow(String label, String value) {
        return obj("label", label, "base", value, "perLevel", "–",
                "values", Collections.nCopies(StatCalculator.TOP_MAX_LEVEL - StatCalculator.MIN_LEVEL + 1, value));
    }

    private static boolean differs(double ddBase, double ddLvl, double base, double lvl) {
        return Math.abs(ddBase - base) > 1e-6 || Math.abs(ddLvl - lvl) > 1e-6;
    }

    /** @param w Wiki-Daten oder {@code null}, siehe {@link BaseStat#of} */
    private static Map<String, Object> statRow(String label, double ddBase, double ddLvl, WikiChampionData w,
                                               ToDoubleFunction<WikiChampionData> wikiBase,
                                               ToDoubleFunction<WikiChampionData> wikiPerLevel) {
        BaseStat stat = BaseStat.of(ddBase, ddLvl, w, wikiBase, wikiPerLevel);
        double base = stat.base();
        double perLevel = stat.perLevel();
        Map<String, Object> row = statRow(label, base, perLevel);
        if (differs(ddBase, ddLvl, base, perLevel)) {
            row.put("dd", Text.num(ddBase) + (ddLvl == 0 && perLevel == 0 ? "" : " / +" + Text.num(ddLvl)));
        }
        return row;
    }

    private static Map<String, Object> statRow(String label, double base, double perLevel) {
        List<String> values = new ArrayList<>();
        for (int level = StatCalculator.MIN_LEVEL; level <= StatCalculator.TOP_MAX_LEVEL; level++) {
            values.add(Text.num(StatCalculator.statAtLevel(base, perLevel, level), 1));
        }
        return obj("label", label, "base", Text.num(base), "perLevel", perLevel == 0 ? "–" : "+" + Text.num(perLevel),
                "values", values);
    }

    /** Wogegen gerechnet wird; {@code target} {@code null} = ohne Ziel. */
    record Against(Target target, List<Item> build, int level, int championStacks) {
        static final Against NOTHING = new Against(null, List.of(), 1, 0);
    }

    /** Zusatzzeilen: Heilung voll gestapelter Keystones und der Schaden einzelner Angriffe. */
    static Map<String, Object> noteRow(RuneNotes.Note note) {
        return block("Weitere Effekte", row(note.label(), note.value(), note.condition()));
    }

    static List<Map<String, Object>> hitRows(List<RuneProcs.Proc> procs, FinalStats f, AdaptiveType adaptiveType,
                                             Against against, List<AttackHits.Hit> championHits,
                                             List<SupportEffects.Support> support) {
        List<Map<String, Object>> rows = new ArrayList<>();
        support.forEach(s -> rows.add(block("Heilung und Schilde",
                row(s.label(), Text.num(s.value(), 1), s.shield() ? "Schild" : "Heilung"))));
        procs.stream().filter(RuneProcs.Proc::heal).forEach(p -> rows.add(block("Heilung und Schilde", row(p.label(),
                p.percent() ? Text.num(p.value()) + " % vom Schaden" : Text.num(p.value(), 1), "Heilung"))));
        double heal = f.bonus().get(StatType.ATTACK_HEAL);
        if (heal > 0) {
            rows.add(block("Heilung und Schilde",
                    row("Passive: Heilung durch Angriffe", Text.num(heal, 1) + " % vom Schaden", "an Champions")));
        }
        List<AttackHits.Hit> hits = new ArrayList<>(AttackHits.of(against.build(), f, procs, adaptiveType,
                against.target()));
        hits.addAll(championHits);
        for (AttackHits.Hit hit : hits) {
            String kind = switch (hit.type()) {
                case PHYSICAL -> " physisch";
                case MAGIC -> " magisch";
                case TRUE -> " absolut";
            };
            rows.add(block("Schaden je Treffer", row(hit.label(), Text.num(hit.raw(), 1) + kind,
                    against.target() == null ? "vor Resistenzen" : "am Ziel "
                            + Text.num(against.target().dealt(hit.raw(), hit.type(), f, against.build()), 1))));
        }
        return rows;
    }

    /** Endwerte eines Levels mit dem Build. */
    static List<Map<String, Object>> finalRows(FinalStats f) {
        return finalRows(f, "Mana", true);
    }

    /** @param resource Name der Ressource wie in den Grundwerten (z. B. „Energy“); leer = „Ressource“ */
    static List<Map<String, Object>> finalRows(FinalStats f, String resource, boolean usesMana) {
        String res = resource.isBlank() ? "Ressource" : resource;
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(finalRow("Leben", f.maxHealth(), f.bonusHealth(), 0));
        rows.add(extra(row("Lebensreg. (5 s)", Text.num(f.healthRegen(), 1),
                regenBonus(f, StatType.HEALTH_REGEN, StatType.HEALTH_REGEN_FLAT))));
        if (f.maxMana() > 0) {
            rows.add(finalRow(res, f.maxMana(), f.bonusMana(), 0));
            rows.add(extra(row(res + "-Reg. (5 s)", Text.num(f.manaRegen(), 1),
                    usesMana ? regenBonus(f, StatType.MANA_REGEN, StatType.MANA_REGEN_FLAT) : "–")));
        }
        rows.add(finalRow("Angriffsschaden", f.totalAd(), f.bonusAd(), 1));
        rows.add(finalRow("Fähigkeitsstärke", f.abilityPower(), f.abilityPower(), 0));
        rows.add(finalRow("Rüstung", f.armor(), f.bonusArmor(), 1));
        rows.add(finalRow("Magieresistenz", f.magicResist(), f.bonusMagicResist(), 1));
        String as = Text.num(f.attackSpeed(), 3) + (f.attackSpeedRaw() > f.attackSpeed() + 1e-9
                ? " (roh " + Text.num(f.attackSpeedRaw(), 3) + ", gekappt)" : "");
        rows.add(extra(row("Angriffstempo", as, "+" + Text.num(f.bonusAttackSpeed(), 1) + " %")));
        rows.add(extra(row("Reichweite", Text.num(f.attackRange()), "")));
        rows.add(row("Lauftempo", Text.num(f.moveSpeed(), 1),
                f.moveSpeedRaw() != f.moveSpeed() ? "roh " + Text.num(f.moveSpeedRaw(), 1) : ""));
        rows.add(row("Ability Haste", hasteText(f.abilityHaste()), Text.percent(f.cooldownReduction()) + " CDR"));
        addSpecificHaste(rows, "Haste Grundfähigkeiten", f, StatType.BASIC_ABILITY_HASTE);
        addSpecificHaste(rows, "Haste Ultimate", f, StatType.ULTIMATE_HASTE);
        addSpecificHaste(rows, "Haste Immobilisierungen", f, StatType.IMMOBILIZE_ABILITY_HASTE);
        if (f.summonerSpellHaste() > 0) {
            double h = f.summonerSpellHaste();
            rows.add(extra(row("Haste Beschwörerzauber", Text.num(h), Text.percent(CooldownCalculator.uncappedReduction(h)) + " kürzer")));
        }
        rows.add(row("Krit-Chance", Text.num(f.critChance()) + " %", ""));
        if (f.healShieldPower() > 0) {
            rows.add(extra(row("Heil- und Schildstärke", Text.num(f.healShieldPower()) + " %", "")));
        }
        addPercentRow(rows, "Lebensraub", f, StatType.LIFE_STEAL);
        addPercentRow(rows, "Zähigkeit", f, StatType.TENACITY);
        addPercentRow(rows, "Verlangsamungsresistenz", f, StatType.SLOW_RESIST);
        rows.add(extra(row("Eff. Leben (physisch)", Text.num(f.effectiveHealthPhysical(), 0), "")));
        rows.add(extra(row("Eff. Leben (magisch)", Text.num(f.effectiveHealthMagic(), 0), "")));
        return rows;
    }

    /** Bonus der Regeneration aus dem Build: Prozent der Grundregeneration und flache Werte, sonst „–“. */
    private static String regenBonus(FinalStats f, StatType percent, StatType flat) {
        List<String> parts = new ArrayList<>();
        if (f.bonus().get(percent) != 0) {
            parts.add("+" + Text.num(f.bonus().get(percent)) + " % Grund");
        }
        if (f.bonus().get(flat) != 0) {
            parts.add("+" + Text.num(f.bonus().get(flat), 1));
        }
        return parts.isEmpty() ? "–" : String.join(", ", parts);
    }

    private static void addSpecificHaste(List<Map<String, Object>> rows, String label, FinalStats f, StatType type) {
        if (f.bonus().has(type)) {
            double total = f.hasteWith(type);
            rows.add(extra(row(label, hasteText(total), Text.percent(CooldownCalculator.cooldownReduction(total)) + " CDR")));
        }
    }

    /** Prozentwert aus Items und Runen, nur wenn vorhanden. */
    private static void addPercentRow(List<Map<String, Object>> rows, String label, FinalStats f, StatType type) {
        if (f.bonus().has(type)) {
            rows.add(extra(row(label, Text.num(f.bonus().get(type)) + " %", "")));
        }
    }

    /** Haste mit Hinweis, wenn der Cap von 500 greift. */
    private static String hasteText(double haste) {
        return haste > CooldownCalculator.HASTE_CAP
                ? Text.num(haste) + " (gekappt auf " + Text.num(CooldownCalculator.HASTE_CAP) + ")" : Text.num(haste);
    }

    private static Map<String, Object> finalRow(String label, double total, double bonus, int decimals) {
        return row(label, Text.num(total, decimals), bonus == 0 ? "–" : "+" + Text.num(bonus, decimals));
    }

    private static Map<String, Object> row(String label, String total, String bonus) {
        return obj("label", label, "total", total, "bonus", bonus);
    }

    static Map<String, Object> buildTotals(BuildTotals totals, int jackStacks, double jackAdaptive,
                                           List<ItemEffects.Control> itemStacks) {
        return obj("itemCount", totals.itemCount(), "gold", totals.totalGold(),
                "stats", Dto.statRows(totals.stats()), "unparsed", totals.unparsed(),
                "jackStacks", jackStacks, "jackAdaptive", jackAdaptive,
                "jackAdaptiveAd", jackAdaptive * AdaptiveType.AD_PER_POINT, "itemStacks", itemStacks);
    }

    // ------------------------------------------------------------------ Wiki-Fähigkeiten und Schadensvorschau

    static Map<String, List<Map<String, Object>>> wikiAbilities(List<WikiAbility> abilities, FinalStats stats) {
        return wikiAbilities(abilities, stats, Against.NOTHING);
    }

    static Map<String, List<Map<String, Object>>> wikiAbilities(List<WikiAbility> abilities, FinalStats stats,
                                                                Against against) {
        Map<String, List<Map<String, Object>>> bySlot = new LinkedHashMap<>();
        for (WikiAbility a : abilities) {
            bySlot.computeIfAbsent(a.slot().name(), s -> new ArrayList<>()).add(wikiAbility(a, stats, against));
        }
        return bySlot;
    }

    private static Map<String, Object> wikiAbility(WikiAbility a, FinalStats stats, Against against) {
        List<String> facts = new ArrayList<>();
        addFact(facts, "Abklingzeit", a.cooldownText());
        addFact(facts, "Kosten", (a.costText() + " " + a.costType()).strip());
        addFact(facts, "Reichweite", a.rangeText());
        addFact(facts, "Zauberzeit", a.castTime());
        addFact(facts, "Schadensart", a.damageType());
        int ranks = a.levelings().stream().mapToInt(l -> l.valuesPerRank().size()).max().orElse(0);
        return obj("name", a.name(), "facts", String.join(" · ", facts), "ranks", ranks, "cooldowns", a.cooldownValues(),
                "levelings", a.levelings().stream().map(l -> leveling(l, stats, a, against)).toList());
    }

    private static final Pattern PERCENT_PER = Pattern.compile("%\\s*per ");
    /** „% maximum health“ hinter „2 – 3.2“, „% AP“ hinter „10 / 16“. */
    private static final Pattern UNIT = Pattern.compile("\\d(%[^()\\d]*)$");
    /** Skalierung in einer Skalierung: „(+ 4% (+ 3% per 100 AP) of target's current health)“. */
    private static final Pattern NESTED_RATIO = Pattern.compile("\\(\\+[^()]*\\(");

    /**
     * Spalte „Ratios“: die erkannten Skalierungen. Fehlt dabei etwas, gilt der Wiki-Text, sonst stünde z. B. ein
     * Prozentwert ohne Einheit oder von „4 % (+ 3 % je 100 AP)“ nur der innere Teil da.
     */
    static String ratioText(WikiLeveling l, String ratios) {
        String text = l.text();
        // „*“ stammt von nicht aufgelösten Wiki-Rechnungen; daraus lässt sich nichts Lesbares ausschneiden.
        if (text.indexOf('*') >= 0) {
            return ratios;
        }
        int open = text.indexOf('(');
        if (open >= 0 && NESTED_RATIO.matcher(text).find()) {
            return text.substring(open);
        }
        if (!ratios.isEmpty()) {
            return ratios;
        }
        Matcher unit = UNIT.matcher(text);
        if (unit.find()) {
            return unit.group(1).strip();
        }
        return open >= 0 && text.indexOf('%', open) >= 0 ? text.substring(open) : "";
    }

    /** Ein Wert mit allem, was ihn ergänzt: Skalierungen, Champion-Stapel, Anteile am Leben. */
    private record Computed(WikiLeveling leveling, WikiAbilityMath.Preview preview, HealthShare share,
                            List<Double> previews, boolean complete, boolean fromText, String levelRatios,
                            List<Double> flat) {

        /** Schaden je Rang vor Resistenzen gegen dieses Ziel. */
        List<Double> damage(Target target) {
            boolean whole = share != null && share.wholeValue() != null;
            List<Double> raw = previews.isEmpty() ? leveling.valuesPerRank() : previews;
            List<Double> result = new ArrayList<>();
            for (int rank = 0; rank < raw.size(); rank++) {
                // Ist der Wert ein Anteil am Leben, kommen feste Skalierungen („+ 120 % AD“) daneben dazu.
                double fixed = whole && rank < flat.size() ? flat.get(rank) : 0;
                double damage = whole ? (raw.get(rank) - fixed) / 100 * target.health(share.wholeValue()) + fixed
                        : raw.get(rank);
                if (share != null) {
                    for (HealthShare.Part part : share.parts()) {
                        damage += part.percentPerRank().get(rank) / 100 * target.health(part.health());
                    }
                }
                result.add(damage);
            }
            return result;
        }
    }

    private static Computed compute(WikiLeveling l, FinalStats stats, WikiAbility a, Against against) {
        int ranks = l.valuesPerRank().isEmpty() ? WikiLevelingParser.defaultRanks(a.slot()) : l.valuesPerRank().size();
        HealthShare share = HealthShare.of(l, ranks, stats, a.champion(), against.championStacks()).orElse(null);
        // Ein fester Wert in Level-Stufen neben einem Lebens-Anteil (Shen Q) gilt je Rang gleich.
        if (l.valuesPerRank().isEmpty() && share != null && !l.levelValues().isEmpty()) {
            double flat = l.levelValues().get(Math.max(1, Math.min(18, against.level())) - 1);
            l = new WikiLeveling(l.label(), Collections.nCopies(ranks, flat), l.ratios(), l.text());
        }
        String levelRatios = null;
        boolean fromText = false;
        List<Double> levelTotals = null;
        if (l.valuesPerRank().isEmpty() && l.label().toLowerCase(Locale.ROOT).contains("damage")) {
            var byLevel = TextDamage.byLevel(l.text(), l.levelValues(), ranks, against.level(), stats).orElse(null);
            if (byLevel != null) {
                l = new WikiLeveling(l.label(), byLevel.flat(), List.of(), "");
                levelRatios = byLevel.ratios();
                levelTotals = byLevel.total();
            }
        }
        WikiAbilityMath.Preview preview = WikiAbilityMath.preview(l, stats, a.champion());
        List<Double> previews = preview.values();
        boolean complete = share == null ? preview.complete() : share.complete();
        if (levelTotals != null) {
            previews = levelTotals;
            complete = true;
            fromText = true;
        } else {
            var ofAd = TextDamage.ofAttackDamage(l, previews, stats).orElse(null);
            if (ofAd != null) {
                previews = ofAd;
                fromText = true;
            }
        }
        List<Double> stacked = ChampionStacks.flat(l, l.valuesPerRank().size(), stats, against.championStacks());
        if (!stacked.isEmpty()) {
            List<Double> base = previews.isEmpty() ? l.valuesPerRank() : previews;
            previews = new ArrayList<>();
            for (int rank = 0; rank < base.size(); rank++) {
                previews.add(base.get(rank) + stacked.get(rank));
            }
            complete = true;
        }
        return new Computed(l, preview, share, previews, complete, fromText, levelRatios,
                flatPart(l, previews.isEmpty() ? l.valuesPerRank().size() : previews.size(), stats, a.champion()));
    }

    /**
     * Schaden je Fähigkeit für die Kampf-Rechnung. Ränge wie üblich: R auf 6, 11 und 16, die Grundfähigkeiten erst je
     * einmal, dann Q vor W vor E.
     */
    static List<Fight.Cast> casts(List<WikiAbility> abilities, FinalStats stats, Against against, int[] ranks) {
        AbilitySlot[] slots = {AbilitySlot.Q, AbilitySlot.W, AbilitySlot.E, AbilitySlot.R};
        List<Fight.Cast> casts = new ArrayList<>();
        for (int i = 0; i < slots.length; i++) {
            AbilitySlot slot = slots[i];
            if (ranks[i] == 0) {
                continue;
            }
            for (WikiAbility a : abilities) {
                if (a.slot() != slot) {
                    continue;
                }
                Fight.Cast cast = cast(a, ranks[i] - 1, stats, against);
                if (cast != null) {
                    casts.add(cast);
                    // Je Taste zählt eine Form (bei Formwechslern die erste).
                    break;
                }
            }
        }
        return casts;
    }

    static int[] skillRanks(int level) {
        int[] ranks = new int[4];
        ranks[3] = level >= 16 ? 3 : level >= 11 ? 2 : level >= 6 ? 1 : 0;
        int points = level - ranks[3];
        int cap = Math.min(5, (level + 1) / 2);
        for (int i = 0; i < 3 && points > 0; i++, points--) {
            ranks[i] = 1;
        }
        for (int i = 0; i < 3; i++) {
            int add = Math.max(0, Math.min(points, cap - ranks[i]));
            ranks[i] += add;
            points -= add;
        }
        return ranks;
    }

    private static Fight.Cast cast(WikiAbility a, int rank, FinalStats stats, Against against) {
        List<WikiLeveling> rows = new ArrayList<>(a.levelings().stream()
                .filter(l -> l.label().toLowerCase(Locale.ROOT).contains("damage")).toList());
        // Eine Summen-Zeile vor Einzeltreffern.
        rows.sort(java.util.Comparator.comparing(l -> !l.label().toLowerCase(Locale.ROOT).startsWith("total")));
        for (WikiLeveling row : rows) {
            Computed c = compute(row, stats, a, against);
            String label = c.leveling().label();
            boolean whole = c.share() != null && c.share().wholeValue() != null;
            var type = Target.damageType(label, whole || c.fromText() ? "" : c.leveling().text(), a.damageType());
            if (type.isEmpty()) {
                continue;
            }
            List<Double> raw = against.target() != null ? c.damage(against.target().forLabel(label))
                    : c.previews().isEmpty() ? c.leveling().valuesPerRank() : c.previews();
            // Ein Anteil am Leben ergibt ohne Ziel keinen Schaden.
            if (raw.isEmpty() || whole && against.target() == null) {
                continue;
            }
            double value = raw.get(Math.min(rank, raw.size() - 1));
            // Amumu: Verfluchte Ziele nehmen 10 % des magischen Schadens (vor Resistenzen) zusätzlich absolut.
            double curse = a.champion().equals("Amumu") && type.get() == Target.Damage.MAGIC ? value * 0.1 : 0;
            if (against.target() != null) {
                value = against.target().forLabel(label).dealt(value, type.get(), stats, against.build());
            }
            value += curse;
            double amp = stats.bonus().get(StatType.ABILITY_DAMAGE_AMP)
                    + (a.slot() == AbilitySlot.R ? stats.bonus().get(StatType.ULT_AMP) : 0);
            double cooldown = cooldown(a, rank, stats);
            // Unter 1 s gilt die Abklingzeit meist nicht gegen dasselbe Ziel (Yasuo E): dann zählt eine Wirkung.
            return new Fight.Cast(a.name(), value * (1 + amp / 100), cooldown < 1 ? 0 : cooldown,
                    a.slot() != AbilitySlot.R);
        }
        return null;
    }

    /** Abklingzeit auf diesem Rang (ab 0) mit Haste; 0 = keine. */
    static double cooldown(WikiAbility a, int rank, FinalStats stats) {
        List<Double> cooldowns = a.cooldownValues();
        double cooldown = cooldowns.isEmpty() ? firstNumber(a.cooldownText())
                : cooldowns.get(Math.min(rank, cooldowns.size() - 1));
        return a.staticCooldown() ? cooldown : cooldown * 100 / (100 + stats.abilityHaste(a.slot(), a.immobilizes()));
    }

    /** Erste Zahl einer Abklingzeit, die nicht je Rang angegeben ist („4 to 1.48 …“, Yasuo Q); 0 = keine. */
    private static double firstNumber(String text) {
        var m = java.util.regex.Pattern.compile("\\d+(?:\\.\\d+)?").matcher(text == null ? "" : text);
        return m.find() ? Double.parseDouble(m.group()) : 0;
    }

    /** Zeilen „Kampf“ unter „Werte mit Build“. */
    static List<Map<String, Object>> fightRows(Fight.Result r, boolean target) {
        String note = target ? "am Ziel" : "vor Resistenzen";
        String head = "Kampf " + Text.num(r.seconds()) + " s: ";
        return List.of(block("Kampf", row(head + "Angriffe (" + r.attacks() + ")", Text.num(r.autos(), 0), note)),
                block("Kampf", row(head + "Items, Runen, Passive", Text.num(r.hits(), 0), note)),
                block("Kampf", row(head + "Fähigkeiten", Text.num(r.abilities(), 0), note)),
                block("Kampf", row(head + "Gesamtschaden", Text.num(r.total(), 0), note)),
                block("Kampf", row(head + "Schaden pro Sekunde", Text.num(r.perSecond(), 0), note)));
    }

    /** Heilung und Schild einer Fähigkeit mit Heil- und Schildstärke. */
    private static void supportValues(Computed c, FinalStats stats, WikiAbility a, Map<String, Object> result) {
        String label = c.leveling().label().toLowerCase(Locale.ROOT);
        boolean support = label.contains("heal") && !label.contains("health") || label.contains("shield");
        // „Shield Duration“ oder Prozentwerte sind keine Mengen.
        if (!support || label.contains("duration") || label.contains("percentage") || c.leveling().text().endsWith("%")) {
            return;
        }
        double power = stats.healShieldPower()
                + (a.slot() == AbilitySlot.R ? stats.bonus().get(StatType.ULT_AMP) : 0);
        if (power <= 0) {
            return;
        }
        List<Double> raw = c.previews().isEmpty() ? c.leveling().valuesPerRank() : c.previews();
        result.put("support", raw.stream().map(v -> Text.num(v * (1 + power / 100), 1)).toList());
    }

    /** Fester Schaden aus Skalierungen auf Werte des Angreifers, je Rang. */
    private static List<Double> flatPart(WikiLeveling l, int ranks, FinalStats stats, String champion) {
        List<Double> flat = new ArrayList<>(Collections.nCopies(ranks, 0.0));
        for (WikiRatio ratio : l.ratios()) {
            var stat = ScalingStat.parse(ratio.stat(), champion);
            if (stat.isEmpty() || ratio.percentsPerRank().isEmpty()) {
                continue;
            }
            for (int rank = 0; rank < ranks; rank++) {
                double percent = ratio.percentsPerRank().get(Math.min(rank, ratio.percentsPerRank().size() - 1));
                flat.set(rank, flat.get(rank) + percent / 100 * stat.get().valueFrom(stats));
            }
        }
        return flat;
    }

    /** „am Ziel“: fester Schaden plus Anteile am Leben, nach Resistenzen. */
    private static void targetValues(Computed c, FinalStats stats, WikiAbility a, Against against,
                                     Map<String, Object> result) {
        String label = c.leveling().label();
        boolean whole = c.share() != null && c.share().wholeValue() != null;
        Target target = against.target().forLabel(label);
        Target.damageType(label, whole || c.fromText() ? "" : c.leveling().text(), a.damageType()).ifPresent(type -> {
            List<Double> raw = c.damage(target);
            boolean mixed = label.toLowerCase(Locale.ROOT).contains("mixed");
            List<Double> trueRow = mixed ? trueShare(label, stats, a, against, target) : List.of();
            List<String> dealt = new ArrayList<>();
            for (int rank = 0; rank < raw.size(); rank++) {
                double value = 0;
                if (mixed) {
                    double ap = 0;
                    for (WikiRatio r : c.leveling().ratios()) {
                        if (r.stat().equals("AP") && !r.percentsPerRank().isEmpty()) {
                            ap += r.percentsPerRank().get(Math.min(rank, r.percentsPerRank().size() - 1)) / 100
                                    * stats.abilityPower();
                        }
                    }
                    double trueDamage = rank < trueRow.size() ? trueRow.get(rank) : 0;
                    for (var part : MixedDamage.split(raw.get(rank), trueDamage, ap, a.damageType()).entrySet()) {
                        value += target.dealt(part.getValue(), part.getKey(), stats, against.build());
                    }
                } else {
                    value = target.dealt(raw.get(rank), type, stats, against.build());
                }
                // Gilt nur für Fähigkeiten, nicht für Angriffe und Item-Schaden.
                double amp = stats.bonus().get(StatType.ABILITY_DAMAGE_AMP)
                        + (a.slot() == AbilitySlot.R ? stats.bonus().get(StatType.ULT_AMP) : 0);
                dealt.add(Text.num(value * (1 + amp / 100), 1));
            }
            result.put("target", dealt);
            result.put("targetComplete", c.complete());
        });
    }

    /** Die Zeile mit dem absoluten Anteil neben einem Mischschaden (K'Sante W, Syndra W, Gangplank R). */
    private static List<Double> trueShare(String mixedLabel, FinalStats stats, WikiAbility a, Against against,
                                          Target target) {
        boolean maximum = mixedLabel.toLowerCase(Locale.ROOT).contains("maximum");
        List<WikiLeveling> rows = a.levelings().stream().filter(l -> {
            String label = l.label().toLowerCase(Locale.ROOT);
            return label.contains("true") && label.contains("damage") && !label.contains("mixed");
        }).toList();
        return rows.stream().filter(l -> l.label().toLowerCase(Locale.ROOT).contains("maximum") == maximum).findFirst()
                .or(() -> rows.stream().findFirst())
                .map(l -> compute(l, stats, a, against).damage(target))
                .orElse(List.of());
    }

    private static void addFact(List<String> facts, String label, String value) {
        if (value != null && !value.isBlank()) {
            facts.add(label + ": " + value);
        }
    }

    private static Map<String, Object> leveling(WikiLeveling original, FinalStats stats, WikiAbility a,
                                                Against against) {
        Computed c = compute(original, stats, a, against);
        WikiLeveling l = c.leveling();
        if (l.valuesPerRank().isEmpty()) {
            return obj("label", l.label(), "text", l.text());
        }
        List<String> values = l.valuesPerRank().stream().map(Text::num).toList();
        List<String> ratioParts = new ArrayList<>();
        for (WikiRatio r : l.ratios()) {
            // „je 100 AP“ gibt es mit und ohne Prozentzeichen; der Wiki-Text sagt, welches gemeint ist.
            boolean flat = r.stat().startsWith("per ") && !PERCENT_PER.matcher(l.text()).find();
            ratioParts.add("+ " + Text.perRank(r.percentsPerRank()) + (flat ? " " : " % ") + r.stat());
        }
        Map<String, Object> result = obj("label", l.label(), "values", values,
                "ratios", c.levelRatios() != null ? c.levelRatios() : ratioText(l, String.join(", ", ratioParts)),
                "previews", c.previews().stream().map(v -> Text.num(v, 1)).toList(),
                "complete", c.preview().complete() || c.previews() != c.preview().values());
        supportValues(c, stats, a, result);
        if (against.target() != null) {
            targetValues(c, stats, a, against, result);
        }
        return result;
    }
}
