package com.leaguetool.web;

import com.leaguetool.calc.AdaptiveType;
import com.leaguetool.calc.BuildTotals;
import com.leaguetool.calc.CooldownCalculator;
import com.leaguetool.calc.FinalStats;
import com.leaguetool.calc.StatCalculator;
import com.leaguetool.calc.StatType;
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
import java.util.Map;
import java.util.function.ToDoubleFunction;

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
     * Grundwerte als Zeilen; jede Zeile enthält die Werte aller 18 Level (der Regler braucht keine Anfrage). Mit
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
        for (int level = StatCalculator.MIN_LEVEL; level <= StatCalculator.MAX_LEVEL; level++) {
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

    private static Map<String, Object> fixedRow(String label, String value) {
        return obj("label", label, "base", value, "perLevel", "–",
                "values", Collections.nCopies(StatCalculator.MAX_LEVEL - StatCalculator.MIN_LEVEL + 1, value));
    }

    private static boolean differs(double ddBase, double ddLvl, double base, double lvl) {
        return Math.abs(ddBase - base) > 1e-6 || Math.abs(ddLvl - lvl) > 1e-6;
    }

    /** @param w Wiki-Daten oder {@code null}; ihre Werte gelten vor Data Dragon */
    private static Map<String, Object> statRow(String label, double ddBase, double ddLvl, WikiChampionData w,
                                               ToDoubleFunction<WikiChampionData> wikiBase,
                                               ToDoubleFunction<WikiChampionData> wikiPerLevel) {
        // Fehlt der Wert im Wiki (0 bei vorhandenem Data-Dragon-Wert), gilt Data Dragon.
        boolean useWiki = w != null && !(wikiBase.applyAsDouble(w) == 0 && ddBase != 0);
        double base = useWiki ? wikiBase.applyAsDouble(w) : ddBase;
        double perLevel = useWiki ? wikiPerLevel.applyAsDouble(w) : ddLvl;
        Map<String, Object> row = statRow(label, base, perLevel);
        if (differs(ddBase, ddLvl, base, perLevel)) {
            row.put("dd", Text.num(ddBase) + (ddLvl == 0 && perLevel == 0 ? "" : " / +" + Text.num(ddLvl)));
        }
        return row;
    }

    private static Map<String, Object> statRow(String label, double base, double perLevel) {
        List<String> values = new ArrayList<>();
        for (int level = StatCalculator.MIN_LEVEL; level <= StatCalculator.MAX_LEVEL; level++) {
            values.add(Text.num(StatCalculator.statAtLevel(base, perLevel, level), 1));
        }
        return obj("label", label, "base", Text.num(base), "perLevel", perLevel == 0 ? "–" : "+" + Text.num(perLevel),
                "values", values);
    }

    /** Endwerte eines Levels mit dem Build. */
    static List<Map<String, Object>> finalRows(FinalStats f) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(finalRow("Leben", f.maxHealth(), f.bonusHealth(), 0));
        rows.add(extra(row("Lebensreg. (5 s)", Text.num(f.healthRegen(), 1),
                regenBonus(f, StatType.HEALTH_REGEN, StatType.HEALTH_REGEN_FLAT))));
        if (f.maxMana() > 0) {
            rows.add(finalRow("Mana", f.maxMana(), f.bonusMana(), 0));
            rows.add(extra(row("Mana-Reg. (5 s)", Text.num(f.manaRegen(), 1),
                    regenBonus(f, StatType.MANA_REGEN, StatType.MANA_REGEN_FLAT))));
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

    static Map<String, Object> buildTotals(BuildTotals totals, int jackStacks, double jackAdaptive) {
        return obj("itemCount", totals.itemCount(), "gold", totals.totalGold(),
                "stats", Dto.statRows(totals.stats()), "unparsed", totals.unparsed(),
                "jackStacks", jackStacks, "jackAdaptive", jackAdaptive,
                "jackAdaptiveAd", jackAdaptive * AdaptiveType.AD_PER_POINT);
    }

    // ------------------------------------------------------------------ Wiki-Fähigkeiten und Schadensvorschau

    static Map<String, List<Map<String, Object>>> wikiAbilities(List<WikiAbility> abilities, FinalStats stats) {
        Map<String, List<Map<String, Object>>> bySlot = new LinkedHashMap<>();
        for (WikiAbility a : abilities) {
            bySlot.computeIfAbsent(a.slot().name(), s -> new ArrayList<>()).add(wikiAbility(a, stats));
        }
        return bySlot;
    }

    private static Map<String, Object> wikiAbility(WikiAbility a, FinalStats stats) {
        List<String> facts = new ArrayList<>();
        addFact(facts, "Abklingzeit", a.cooldownText());
        addFact(facts, "Kosten", (a.costText() + " " + a.costType()).strip());
        addFact(facts, "Reichweite", a.rangeText());
        addFact(facts, "Zauberzeit", a.castTime());
        addFact(facts, "Schadensart", a.damageType());
        int ranks = a.levelings().stream().mapToInt(l -> l.valuesPerRank().size()).max().orElse(0);
        return obj("name", a.name(), "facts", String.join(" · ", facts), "ranks", ranks,
                "levelings", a.levelings().stream().map(l -> leveling(l, stats)).toList());
    }

    private static void addFact(List<String> facts, String label, String value) {
        if (value != null && !value.isBlank()) {
            facts.add(label + ": " + value);
        }
    }

    private static Map<String, Object> leveling(WikiLeveling l, FinalStats stats) {
        if (l.valuesPerRank().isEmpty()) {
            return obj("label", l.label(), "text", l.text());
        }
        List<String> values = l.valuesPerRank().stream().map(Text::num).toList();
        List<String> ratioParts = new ArrayList<>();
        for (WikiRatio r : l.ratios()) {
            ratioParts.add("+ " + Text.perRank(r.percentsPerRank()) + " % " + r.stat());
        }
        WikiAbilityMath.Preview preview = WikiAbilityMath.preview(l, stats);
        return obj("label", l.label(), "values", values, "ratios", String.join(", ", ratioParts),
                "previews", preview.values().stream().map(v -> Text.num(v, 1)).toList(), "complete", preview.complete());
    }
}
