package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Heilung, Schilde und übrige Wirkungen der Champion-Passiven, gelesen aus den Wiki-Texten. Passt ein Text nicht mehr
 * zum Muster, fehlt die Zeile.
 */
public final class ChampionSupport {

    /** Zeilen für „Heilung und Schilde“ und für „Weitere Effekte“. */
    public record Result(List<SupportEffects.Support> support, List<RuneNotes.Note> notes) {
    }

    /** Was ein Treffer des Musters ergibt. */
    private interface Rule {
        void add(Context c);
    }

    private static final class Context {
        private final Matcher m;
        private final WikiAbility ability;
        private final FinalStats f;
        private final Target target;
        private final Result result;

        private Context(Matcher m, WikiAbility ability, FinalStats f, Target target, Result result) {
            this.m = m;
            this.ability = ability;
            this.f = f;
            this.target = target;
            this.result = result;
        }

        double n(int group) {
            return Double.parseDouble(m.group(group));
        }

        /** „A – B (based on level)“, linear von Level 1 bis 18. */
        double byLevel(int group) {
            return n(group) + (n(group + 1) - n(group)) * (f.level() - 1) / 17.0;
        }

        /** Wert der ersten Level-Tabelle des Texts; NaN ohne Tabelle. */
        double table() {
            List<List<Double>> tables = ability.levelTables();
            return tables.isEmpty() ? Double.NaN : tables.get(0).get(Math.min(tables.get(0).size(), f.level()) - 1);
        }

        private double power() {
            return 1 + f.healShieldPower() / 100;
        }

        void heal(String label, double value) {
            if (value > 0) {
                result.support().add(new SupportEffects.Support(ability.name() + ": " + label, value * power(), false));
            }
        }

        void shield(String label, double value) {
            if (value > 0) {
                result.support().add(new SupportEffects.Support(ability.name() + ": " + label, value * power(), true));
            }
        }

        void note(String label, String value, String condition) {
            result.notes().add(new RuneNotes.Note(ability.name() + ": " + label, value, condition));
        }
    }

    private record Def(String champion, Pattern pattern, Rule rule) {
    }

    private static final String N = "(\\d+(?:\\.\\d+)?)";
    private static final List<Def> DEFS = new ArrayList<>();

    private static void def(String champion, String regex, Rule rule) {
        String full = regex.replace("{L}", N + "%? – " + N + "%? \\(based on level\\)").replace("{N}", N);
        DEFS.add(new Def(champion, Pattern.compile(full), rule));
    }

    static {
        def("Ahri", "consumes them to heal herself for {L} \\(\\+ {N}% AP\\)",
                c -> c.heal("Heilung bei 9 Stapeln", c.byLevel(1) + c.n(3) / 100 * c.f.abilityPower()));
        def("Ahri", "consumes their essence to heal herself for {L} \\(\\+ {N}% AP\\)",
                c -> c.heal("Heilung bei Takedown", c.byLevel(1) + c.n(3) / 100 * c.f.abilityPower()));
        def("Alistar", "heal himself for {N}% of his maximum health and nearby allied champions for {N}% of", c -> {
            c.heal("Heilung", c.n(1) / 100 * c.f.maxHealth());
            c.heal("Heilung je Verbündetem", c.n(2) / 100 * c.f.maxHealth());
        });
        def("Blitzcrank", "shield equal to {N}% of maximum mana",
                c -> c.shield("Schild", c.n(1) / 100 * c.f.maxMana()));
        def("Camille", "shield equal to {L} of her maximum health",
                c -> c.shield("Schild", c.byLevel(1) / 100 * c.f.maxHealth()));
        def("Gragas", "heals himself for {N}% of his maximum health",
                c -> c.heal("Heilung", c.n(1) / 100 * c.f.maxHealth()));
        def("Maokai", "heal him for", c -> c.heal("Heilung", c.table() / 100 * c.f.maxHealth()));
        def("Garen", "regenerates an additional", c -> c.heal("Regeneration alle 5 s",
                c.table() / 100 * c.f.maxHealth()));
        def("Rakan", "shield for {L} \\(\\+ {N}% AP\\)",
                c -> c.shield("Schild", c.byLevel(1) + c.n(3) / 100 * c.f.abilityPower()));
        def("Shen", "shield for {L} \\(\\+ {N}% bonus health\\)",
                c -> c.shield("Schild", c.byLevel(1) + c.n(3) / 100 * c.f.bonusHealth()));
        def("Vi", "shield equal to {N}% of her maximum health",
                c -> c.shield("Schild", c.n(1) / 100 * c.f.maxHealth()));
        def("Yuumi", "consumed to heal her for {L} \\(\\+ {N}% AP\\)",
                c -> c.heal("Heilung, du und der Verbündete", c.byLevel(1) + c.n(3) / 100 * c.f.abilityPower()));
        def("RekSai", "heal for {L} of {L} maximum health", c -> c.heal("Heilung bei voller Fury",
                c.byLevel(1) / 100 * c.byLevel(3) / 100 * c.f.maxHealth()));
        def("Evelynn", "heals herself for {L} every second",
                c -> c.heal("Heilung je Sekunde im Demon Shade", c.byLevel(1)));
        def("Trundle", "heals himself for {L} of their maximum health", c -> {
            if (c.target != null) {
                c.heal("Heilung je Gegnertod", c.byLevel(1) / 100 * c.target.maxHealth());
            }
        });
        def("Viego", "heals himself for {N}% \\(\\+ {N}% per 100 bonus AD\\) \\(\\+ {N}% per 100 AP\\) "
                + "\\(\\+ {N}% per 100 bonus health\\) \\(\\+ {N}% per 100% bonus attack speed", c -> {
            if (c.target != null) {
                double percent = c.n(1) + c.n(2) * c.f.bonusAd() / 100 + c.n(3) * c.f.abilityPower() / 100
                        + c.n(4) * c.f.bonusHealth() / 100 + c.n(5) * c.f.bonusAttackSpeed() / 100;
                c.heal("Heilung je Mist Wraith", percent / 100 * c.target.maxHealth());
            }
        });
        def("Morgana", "heals herself for {N}% of the post-mitigation damage",
                c -> c.note("Heilung aus Fähigkeitsschaden", num(c.n(1)) + " %", ""));
        def("Kassadin", "takes {N}% reduced magic damage",
                c -> c.note("weniger magischer Schaden", num(c.n(1)) + " %", ""));
        def("Fizz", "damage taken by {N} \\(\\+ {N}% AP\\), up to a maximum of {N}%", c -> c.note(
                "weniger Schaden je Treffer", num(c.n(1) + c.n(2) / 100 * c.f.abilityPower()),
                "höchstens " + num(c.n(3)) + " %"));
        def("Malzahar", "reduces incoming damage from non-minions by {N}%",
                c -> c.note("Schadensminderung", num(c.n(1)) + " %", "bis zum ersten Treffer"));
        def("Nami", "grant {N} \\(\\+ {N}% AP\\) bonus movement speed", c -> c.note(
                "Lauftempo für Verbündete", "+" + num(c.n(1) + c.n(2) / 100 * c.f.abilityPower()), "1,5 s"));
        def("Milio", "deal {L} of enchanted target's AD bonus magic damage and apply a burn that deals {L} "
                + "\\(\\+ {N}% of Milio's AP\\)", c -> c.note("Brennen für Verbündete",
                num(c.byLevel(3) + c.n(5) / 100 * c.f.abilityPower()) + " magisch",
                "dazu " + num(c.byLevel(1)) + " % von deren AD"));
        def("Xayah", "and {L} AD physical damage to other enemies",
                c -> c.note("Feder auf weitere Gegner", num(c.byLevel(1) / 100 * c.f.totalAd()) + " physisch", ""));
    }

    private ChampionSupport() {
    }

    public static boolean has(String champion) {
        return DEFS.stream().anyMatch(d -> d.champion().equals(champion));
    }

    public static Result of(String champion, List<WikiAbility> abilities, FinalStats f, Target target) {
        Result result = new Result(new ArrayList<>(), new ArrayList<>());
        for (Def d : DEFS) {
            if (!d.champion().equals(champion)) {
                continue;
            }
            for (WikiAbility a : abilities) {
                Matcher m = a.slot() == AbilitySlot.P ? d.pattern().matcher(a.description().replace('\n', ' ')) : null;
                if (m != null && m.find()) {
                    d.rule().add(new Context(m, a, f, target, result));
                    break;
                }
            }
        }
        return result;
    }

    private static String num(double v) {
        return v == Math.rint(v) ? Text.num(v) : Text.num(v, 1);
    }
}
