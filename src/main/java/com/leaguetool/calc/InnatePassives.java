package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.data.wiki.WikiExpr;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.leaguetool.calc.StatType.*;

/**
 * Passiven, deren Zahlen im Beschreibungstext des Wikis stehen. Hier steht nur, welcher Satz welchen Wert ändert; die
 * Zahlen kommen bei jedem Laden aus dem Wiki und folgen so jedem Patch. Passt ein Satz nicht mehr, wird die Passive
 * nicht eingerechnet und gemeldet, ein alter Wert bleibt nirgends stehen.
 */
public final class InnatePassives {

    /**
     * @param stats    Werte aller lesbaren Passiven
     * @param controls Regler für bedingte oder gestapelte Passiven
     * @param applied  Namen der immer wirkenden, eingerechneten Passiven
     * @param unread   Passiven, deren Wiki-Text sich geändert hat
     */
    public record Result(StatBlock stats, List<ChampionPassives.Info> controls, List<String> applied,
                         List<String> unread) {
    }

    /** Zahlen des Satzes, dazu Level und Reglerstand. */
    private static final class Context {
        private final Matcher m;
        private final WikiAbility ability;
        private final int level;
        private final int value;
        private int stacks;
        private StatBlock stats = StatBlock.EMPTY;

        private Context(Matcher m, WikiAbility ability, int level, int value) {
            this.m = m;
            this.ability = ability;
            this.level = level;
            this.value = value;
        }

        double n(int group) {
            return Double.parseDouble(m.group(group));
        }

        /** „A – B (based on level)“: Stufen aus der Vorlage mit denselben Enden, sonst linear. */
        double byLevel(int group) {
            double from = n(group);
            double to = n(group + 1);
            for (List<Double> table : ability.levelTables()) {
                if (Math.abs(table.get(0) - from) < 1e-6 && Math.abs(table.get(table.size() - 1) - to) < 1e-6) {
                    return table.get(level - 1);
                }
            }
            return from + (to - from) * (level - 1) / 17.0;
        }

        /** Tabelle, die mit diesem Wert beginnt; ohne Treffer der Wert selbst. */
        double tableFrom(double first) {
            return ability.levelTables().stream().filter(t -> Math.abs(t.get(0) - first) < 1e-6).findFirst()
                    .map(t -> t.get(level - 1)).orElse(first);
        }

        /** Wert der Wertezeile auf diesem Rang (ab 1); ohne Zeile oder Rang 0 nichts. */
        double row(String label, int rank) {
            return ability.levelings().stream().filter(l -> l.label().equals(label) && !l.valuesPerRank().isEmpty())
                    .findFirst().filter(l -> rank > 0)
                    .map(l -> l.valuesPerRank().get(Math.min(rank, l.valuesPerRank().size()) - 1)).orElse(0.0);
        }

        void add(StatType type, double amount) {
            stats = stats.plus(StatBlock.of(type, amount));
        }
    }

    /**
     * @param max Obergrenze des Reglers, 0 = wirkt immer
     * @param key fester Schlüssel in {@code passives=}, sonst {@code null}
     */
    private record Def(String slot, String condition, int max, String key, Pattern pattern,
                       Consumer<Context> effect) {
    }

    /** Schlüssel für Stapel, die auch Fähigkeitswerte ändern (siehe {@link ChampionStacks}). */
    public static final String STACKS = "stacks";

    private static final String N = "(-?\\d+(?:\\.\\d+)?)";
    /** „10% – 20% (based on level)“ als zwei Gruppen. */
    private static final String L = N + "%? – " + N + "%? \\(based on level\\)";
    private static final Map<String, List<Def>> DEFS = new java.util.HashMap<>();

    private InnatePassives() {
    }

    private static void def(String champion, String slot, String condition, int max, String regex,
                            Consumer<Context> effect) {
        def(champion, slot, condition, max, null, regex, effect);
    }

    private static void def(String champion, String slot, String condition, int max, String key, String regex,
                            Consumer<Context> effect) {
        String pattern = regex.replace("{L}", L).replace("{N}", N);
        DEFS.computeIfAbsent(champion, c -> new ArrayList<>())
                .add(new Def(slot, condition, max, key, Pattern.compile(pattern, Pattern.CASE_INSENSITIVE), effect));
    }

    private static void always(String champion, String regex, Consumer<Context> effect) {
        def(champion, "P", "", 0, regex, effect);
    }

    private static void when(String champion, String condition, int max, String regex, Consumer<Context> effect) {
        def(champion, "P", condition, max, regex, effect);
    }

    /** Ein Satz mit „X – Y nach Level“ als Lauftempo oder Angriffstempo, per Schalter. */
    private static void toggleLevel(String champion, String condition, String regex, StatType type) {
        when(champion, condition, 1, regex, c -> c.add(type, c.byLevel(1) * c.value));
    }

    private static void toggle(String champion, String condition, String regex, StatType type) {
        when(champion, condition, 1, regex, c -> c.add(type, c.n(1) * c.value));
    }

    static {
        // ---- immer aktiv
        always("Nasus", "gains {L} life steal", c -> c.add(LIFE_STEAL, c.byLevel(1)));
        always("Diana", "Diana gains {L} bonus attack speed", c -> c.add(ATTACK_SPEED, c.byLevel(1)));
        always("Rammus", "sum of {N}% total armor and {N}% total magic resistance", c -> {
            c.add(AD_PER_ARMOR, c.n(1));
            c.add(AD_PER_MAGIC_RESIST, c.n(2));
        });
        always("Hecarim", "equal to {L} of his bonus movement speed", c -> c.add(AD_PER_BONUS_MOVE_SPEED, c.byLevel(1)));
        always("Jhin", "equal to {L} \\(\\+ {N}% per 1% critical strike chance\\) \\(\\+ {N}% per 1% bonus attack speed\\) AD",
                c -> {
                    c.add(AD_PERCENT, c.byLevel(1));
                    c.add(AD_PERCENT_PER_CRIT, c.n(3));
                    c.add(AD_PERCENT_PER_BONUS_AS, c.n(4));
                });
        always("Pyke", "gains 1 bonus attack damage per {N} bonus health", c -> c.add(HEALTH_TO_AD, 100 / c.n(1)));
        always("Vladimir", "\\({N}% bonus health\\) as ability power and \\({N}% AP\\) as bonus health", c -> {
            c.add(AP_PER_BONUS_HEALTH, c.n(1));
            c.add(HEALTH_PER_AP, c.n(2));
        });
        always("Ryze", "maximum mana by \\({N}% per 100 AP\\)", c -> c.add(MANA_PERCENT_PER_100_AP, c.n(1)));
        always("Cassiopeia", "movement speed bonuses by {N} \\+ {N}\\*\\(x-1\\)%",
                c -> c.add(MOVE_BONUS_AMP, c.n(1) + c.n(2) * (c.level - 1)));
        always("Tristana", "gain {L} bonus range", c -> c.add(ATTACK_RANGE, c.byLevel(1)));
        always("Kayle", "Level {N} - Arisen: Kayle becomes ranged and gains {N} bonus attack range",
                c -> c.add(ATTACK_RANGE, c.level >= c.n(1) ? c.n(2) : 0));
        always("Kayle", "Level {N} - Transcendent: Kayle gains an additional {N} bonus attack range",
                c -> c.add(ATTACK_RANGE, c.level >= c.n(1) ? c.n(2) : 0));
        for (String champion : new String[] {"Yasuo", "Yone"}) {
            always(champion, "critical strike chance is doubled", c -> c.add(CRIT_DOUBLE, 1));
        }
        def("Aphelios", "P", "Hauptwaffe (1 Calibrum, 2 Severum, 3 Gravitum, 4 Infernum, 5 Crescendum)", 5,
                Aphelios.KEY, "arsenal of {N} Moonstone Weapons", c -> {
                });
        def("Kayn", "P", "Form (1 Rhaast, 2 Shadow Assassin)", 2, Kayn.KEY, "deal {L} of post-mitigation",
                c -> c.add(SHADOW_AMP, c.value == 2 ? c.byLevel(1) : 0));
        def("Aphelios", "P", "Chakrams (Crescendum)", 20, Aphelios.CHAKRAMS, "arsenal of {N} Moonstone Weapons", c -> {
        });
        // ---- Stapel
        when("Veigar", "Stacks", 1000, "Veigar gains {N} ability power", c -> c.add(ABILITY_POWER, c.n(1) * c.value));
        when("Thresh", "Seelen", 300, "gains {N} ability power and {N} bonus armor", c -> {
            c.add(ABILITY_POWER, c.n(1) * c.value);
            c.add(ARMOR, c.n(2) * c.value);
        });
        when("Senna", "Nebel", 200, "gains {N} bonus attack damage\\. For every {N} stacks, she also gains {N} bonus "
                + "attack range and {N}% critical", c -> {
            c.add(ATTACK_DAMAGE, c.n(1) * c.value);
            double steps = Math.floor(c.value / c.n(2));
            c.add(ATTACK_RANGE, steps * c.n(3));
            c.add(CRIT_CHANCE, steps * c.n(4));
        });
        when("Shyvana", "Stacks", 200, "Shyvana gains {N} bonus armor and {N} bonus magic resistance", c -> {
            c.add(ARMOR, c.n(1) * c.value);
            c.add(MAGIC_RESIST, c.n(2) * c.value);
        });
        when("Swain", "Seelenfragmente", 100, "Swain gains {N} bonus health", c -> c.add(RUNE_HEALTH, c.n(1) * c.value));
        when("Sona", "Accelerando-Stacks", 120, "Sona gains {N} basic ability haste, up to {N}",
                c -> c.add(BASIC_ABILITY_HASTE, Math.min(c.n(2), c.n(1) * c.value)));
        when("Ezreal", "Stacks", 5, "Ezreal gains {N}% bonus attack speed, up to a maximum of {N}%",
                c -> c.add(ATTACK_SPEED, Math.min(c.n(2), c.n(1) * c.value)));
        when("Irelia", "Stacks", 4, "Irelia gains {L} bonus attack speed", c -> c.add(ATTACK_SPEED, c.byLevel(1) * c.value));
        when("Jax", "Stacks", 8, "Jax gains {L} bonus attack speed", c -> c.add(ATTACK_SPEED, c.byLevel(1) * c.value));
        when("Volibear", "Stacks", 5, "Volibear gains {N}% \\(\\+ {N}% per 100 AP\\) bonus attack speed", c -> {
            c.add(ATTACK_SPEED, c.n(1) * c.value);
            c.add(AS_PER_100_AP, c.n(2) * c.value);
        });
        when("Kayle", "Zeal-Stacks", 5, "For each stack, she gains {N}% bonus attack speed, up to a maximum of {N}%",
                c -> c.add(ATTACK_SPEED, Math.min(c.n(2), c.n(1) * c.value)));
        when("Zaahen", "Determination-Stacks", 12, "bonus attack damage equal to {L} AD",
                c -> c.add(AD_PERCENT, c.byLevel(1) * c.value * (c.value >= 12 ? 2 : 1)));
        when("Samira", "Style-Stacks", 6, "Samira gains {L} bonus movement speed",
                c -> c.add(MOVE_SPEED_PERCENT, c.byLevel(1) * c.value));
        when("Bard", "Chimes eingesammelt, außerhalb des Kampfs (Stacks)", 10,
                "as well as {N}% bonus movement speed.*?additional {N}% bonus movement speed, up to a total of {N}%",
                c -> c.add(MOVE_SPEED_PERCENT, c.value == 0 ? 0 : Math.min(c.n(3), c.n(1) + c.n(2) * (c.value - 1))));
        def("Sion", "W", "erledigte Gegner", 300, "Sion gains {N} bonus health whenever",
                c -> c.add(RUNE_HEALTH, c.n(1) * c.value));
        when("MonkeyKing", "Stone-Skin-Stacks", 5, "up to a maximum of {L} bonus armor",
                c -> {
                    // Die erste Level-Tabelle ist der Grundwert ohne Stacks, der Satz nennt das Maximum.
                    double max = c.byLevel(1);
                    double base = c.ability.levelTables().isEmpty() ? max
                            : c.ability.levelTables().get(0).get(c.level - 1);
                    c.add(ARMOR, base + (max - base) * c.value / 5);
                });
        when("Ornn", "Meisterwerk-Items (10 % wirken immer)", 5,
                "by {N}% from all sources, further increased by {N}% each time", c -> {
                    c.add(BONUS_RESIST_AMP, c.n(1) + c.n(2) * c.value);
                    c.add(BONUS_HEALTH_AMP, c.n(1) + c.n(2) * c.value);
                });
        // ---- Bedingungen
        when("Darius", "Noxian Might", 1, "Noxian Might: Darius gains {N} .*?bonus attack damage",
                c -> c.add(ATTACK_DAMAGE, c.tableFrom(c.n(1)) * c.value));
        when("Syndra", "Transcendence erreicht", 1, "increasing her ability power by {N}%",
                c -> c.add(ABILITY_POWER_AMP, c.n(1) * c.value));
        when("Sejuani", "Frost Armor", 1, "{N} \\(\\+ {N}% bonus armor\\) bonus armor", c -> {
            c.add(RESIST_FLAT, c.n(1) * c.value);
            c.add(BONUS_RESIST_AMP, c.n(2) * c.value);
        });
        when("Olaf", "fehlendes Leben in % (höchstens 70)", 70,
                "of (50\\+[^%]+)% bonus attack speed and (8\\+[^%]+)% life steal", c -> {
                    double share = c.value / 70.0;
                    c.add(ATTACK_SPEED, WikiExpr.tryEval(c.m.group(1), c.level).orElse(0) * share);
                    c.add(LIFE_STEAL, WikiExpr.tryEval(c.m.group(2), c.level).orElse(0) * share);
                });
        when("Tryndamere", "Wut in %", 100, "Tryndamere gains {L} critical strike chance",
                c -> c.add(CRIT_CHANCE, (c.byLevel(1) * c.value) / 100));
        toggleLevel("Akali", "läuft aus dem Ring", "gains {L} bonus movement speed", MOVE_SPEED_PERCENT);
        toggleLevel("Ekko", "nach Resonance", "Ekko {L} bonus movement speed", MOVE_SPEED_PERCENT);
        toggleLevel("Fiora", "nach Vital", "grant her {L} bonus movement speed", MOVE_SPEED_PERCENT);
        toggleLevel("Gangplank", "nach Trial by Fire", "gains {L} bonus movement speed", MOVE_SPEED_PERCENT);
        toggleLevel("Taliyah", "nahe Gelände", "gains {L} bonus movement speed", MOVE_SPEED_PERCENT);
        toggleLevel("Mordekaiser", "Darkness Rise aktiv", "gains {L} bonus movement speed", MOVE_SPEED_PERCENT);
        toggleLevel("Rengar", "nach Empowerment", "with {L} bonus movement speed", MOVE_SPEED_PERCENT);
        toggleLevel("Sivir", "nach Treffer", "grant her {L} bonus movement speed", MOVE_SPEED);
        toggleLevel("Kled", "läuft auf Gegner zu", "gains {L} bonus movement speed while facing", MOVE_SPEED);
        toggleLevel("Teemo", "nach Tarnung", "gains {L} bonus attack speed", ATTACK_SPEED);
        toggle("Heimerdinger", "nahe eigenem Turm", "gains {N}% bonus movement speed", MOVE_SPEED_PERCENT);
        toggle("Jinx", "nach Takedown", "gains {N}% bonus movement speed", MOVE_SPEED_PERCENT);
        toggle("Soraka", "läuft zu verwundetem Verbündeten", "gains {N}% bonus movement speed", MOVE_SPEED_PERCENT);
        toggle("Jayce", "nach Formwechsel", "{N} bonus movement speed", MOVE_SPEED);
        toggle("LeeSin", "nach Fähigkeit", "gain {N}% bonus attack speed", ATTACK_SPEED);
        toggle("Galio", "verstärkter Angriff", "gain {N}% bonus attack speed", ATTACK_SPEED);
        toggle("Udyr", "nach Fähigkeit", "gain {N}% bonus attack speed", ATTACK_SPEED);
        toggle("Sylas", "Unshackled", "gains {N}% bonus attack speed", ATTACK_SPEED);
        toggle("Belveth", "nach Fähigkeit", "{N}% bonus attack speed for", ATTACK_SPEED);
        toggle("Ambessa", "verstärkter Angriff", "{N}% bonus attack speed", ATTACK_SPEED);
        when("Nunu", "Call of the Freljord", 1, "Gain {N}% bonus attack speed and {N}% bonus movement speed", c -> {
            c.add(ATTACK_SPEED, c.n(1) * c.value);
            c.add(MOVE_SPEED_PERCENT, c.n(2) * c.value);
        });
        when("Vayne", "1 = läuft auf Gegner zu, 2 = mit Final Hour", 2,
                "gains {N} bonus movement speed.*?increased to {N}",
                c -> c.add(MOVE_SPEED, c.value == 2 ? c.n(2) : c.n(1) * c.value));
        when("Nidalee", "1 = im Gebüsch, 2 = Richtung Gegner", 2,
                "gains ghosting and {N}% bonus movement speed, increased to {N}%",
                c -> c.add(MOVE_SPEED_PERCENT, c.value == 2 ? c.n(2) : c.n(1) * c.value));
        def("Nocturne", "E", "läuft auf verängstigtes Ziel zu", 1,
                "gains {N}% bonus movement speed while facing nearby feared",
                c -> c.add(MOVE_SPEED_PERCENT, c.n(1) * c.value));
        def("Khazix", "Q", "Q evolviert", 1, "gains {N} bonus range on his basic attacks",
                c -> c.add(ATTACK_RANGE, c.n(1) * c.value));
        // ---- Passiven an Fähigkeiten: Werte aus den Zeilen, der Regler ist der Rang, 0 = aus
        def("Qiyana", "W", "Element in der Hand, Rang", 5, "gains bonus attack speed, {N} bonus attack range", c -> {
            c.add(ATTACK_SPEED, c.row("Bonus Attack Speed", c.value));
            c.add(ATTACK_RANGE, c.value == 0 ? 0 : c.n(1));
        });
        def("Qiyana", "W", "außerhalb des Kampfs am Element, Rang", 5, "near the Element currently being held",
                c -> c.add(MOVE_SPEED_PERCENT, c.row("Bonus Movement Speed", c.value)));
        def("Orianna", "E", "Ball an Orianna, Rang", 5, "The Ball grants bonus armor", c -> {
            double bonus = c.row("Bonus Resistances", c.value);
            c.add(ARMOR, bonus);
            c.add(MAGIC_RESIST, bonus);
        });
        def("Zoe", "W", "nach Zauber, Rang", 5, "Wheeeee",
                c -> c.add(MOVE_SPEED_PERCENT, c.row("Bonus Movement Speed", c.value)));
        def("Rell", "W", "aufgesessen, Rang", 5, "Mounted Alacrity",
                c -> c.add(MOVE_SPEED, c.row("Bonus Movement Speed", c.value)));
        // ---- Fähigkeiten ohne eigene Wertezeile
        def("Poppy", "W", "2 = unter 40 % Leben", 2, "magic resistance by {N}%, doubled to {N}%",
                c -> c.add(RESIST_PERCENT, c.value == 2 ? c.n(2) : c.n(1) * c.value));
        def("Rell", "W", "abgesessen", 1, "Dismounted, she gains {N}% bonus armor, {N}% bonus magic resistance, "
                + "{N}% bonus attack speed, and {N} bonus attack range", c -> {
            // Rüstung und Magieresistenz haben denselben Prozentwert.
            c.add(BONUS_RESIST_AMP, c.n(1) * c.value);
            c.add(ATTACK_SPEED, c.n(3) * c.value);
            c.add(ATTACK_RANGE, c.n(4) * c.value);
        });
        rest();
    }

    /** Passiven mit eigenen Formeln. */
    private static void rest() {
        when("Varus", "1 = nach Kill, 2 = nach Champion-Takedown", 2, "gains {L} bonus attack speed as well as bonus "
                + "attack damage and ability power equal to {N}% of his total bonus attack speed.*?grant him {N}% "
                + "bonus attack speed.*?equal to {N}% of his total bonus attack speed, and an increased attack speed "
                + "cap of {N}", c -> {
            if (c.value > 0) {
                boolean champion = c.value == 2;
                c.add(ATTACK_SPEED, champion ? c.n(4) : c.byLevel(1));
                c.add(AD_AP_PER_BONUS_AS, champion ? c.n(5) : c.n(3));
                c.add(ATTACK_SPEED_LIMIT, champion ? c.n(6) : 0);
            }
        });
        // Die Punkte je Wert stehen als Wertezeilen an der Passive.
        String points = "spend his skill points to gain";
        when("Aphelios", "Punkte in Angriffsschaden", 6, points,
                c -> c.add(ATTACK_DAMAGE, c.row("Bonus Attack Damage", c.value)));
        when("Aphelios", "Punkte in Angriffstempo", 6, points,
                c -> c.add(ATTACK_SPEED, c.row("Bonus Attack Speed", c.value)));
        when("Aphelios", "Punkte in Lethality", 6, points, c -> c.add(LETHALITY, c.row("Lethality", c.value)));
        toggle("Aphelios", "in der Haupthand", "gains {N} bonus attack range while Calibrum is his main weapon",
                ATTACK_RANGE);
        def("Nilah", "Q", "", 0, "Nilah gains {L} armor penetration.*?Formless Blade heal her for {L} of the "
                + "post-mitigation damage", c -> {
            // Beide wachsen laut Wiki mit der Krit-Chance; die Zahlen sind die Werte bei 100 %.
            c.add(ARMOR_PEN_PER_CRIT, c.n(2));
            c.add(ATTACK_HEAL_PER_CRIT, c.n(4));
        });
        always("Janna", "deal bonus magic damage equal to {N}% of her bonus movement speed",
                c -> c.add(ON_HIT_MAGIC_PER_BONUS_MOVE_SPEED, c.n(1)));
        def("Elise", "R", "Spinnenform", 1, "gaining {N} base movement speed, melee basic attacks with {N} range",
                c -> {
                    c.add(MOVE_SPEED, c.n(1) * c.value);
                    c.add(BASE_ATTACK_RANGE, c.n(2) * c.value);
                });
        always("Briar", "Briar has no base health regeneration", c -> c.add(NO_BASE_HEALTH_REGEN, 1));
        when("Briar", "fehlendes Leben in %", 100, "she gains {L} \\(\\+ {L} per {N} bonus health\\) increased "
                + "self-healing", c -> {
            double share = c.value / 100.0;
            c.add(HEAL_RECEIVED_AMP, c.n(2) * share);
            c.add(HEAL_AMP_PER_BONUS_HEALTH, c.n(4) * share * 100 / c.n(5));
        });
        // Stufen laut Wiki: ab 4 Marken, danach alle 3 Marken 25 mehr; der Klartext nennt nur Anfang und Ende.
        def("Kindred", "P", "Marken", 25, STACKS, "gains {L} bonus range", c -> c.add(ATTACK_RANGE,
                c.value < 4 ? 0 : Math.min(c.n(2), c.n(1) + 25 * ((c.value - 4) / 3))));
        def("Chogath", "R", "Feast-Stacks (R-Rang nach Level)", 30, STACKS,
                "bonus attack range and increased size, capping at {N} bonus attack range", c -> {
                    int rank = c.level >= 16 ? 3 : c.level >= 11 ? 2 : c.level >= 6 ? 1 : 0;
                    c.add(RUNE_HEALTH, c.row("Bonus Health Per Stack", rank) * c.value);
                    c.add(ATTACK_RANGE, Math.min(c.n(1), c.row("Bonus Attack Range Per Stack", rank) * c.value));
                });
        always("Belveth", "allowed to exceed the attack speed cap", c -> c.add(ATTACK_SPEED_LIMIT, 10));
        when("Belveth", "Lavender-Stacks", 300, "For each stack, Bel'Veth gains", c -> c.add(ATTACK_SPEED,
                c.ability.levelTables().isEmpty() ? 0 : c.ability.levelTables().get(0).get(c.level - 1) * c.value));
        when("Anivia", "im Ei (Rebirth)", 1, "gains {L} bonus armor and bonus magic resistance", c -> {
            c.add(ARMOR, c.byLevel(1) * c.value);
            c.add(MAGIC_RESIST, c.byLevel(1) * c.value);
        });
        when("Rumble", "überhitzt", 1, "gains (30\\+[^%]+)% bonus attack speed and empowers his basic attacks to "
                + "deal {L} \\(\\+ {N}% AP\\) \\(\\+ {N}% of the target's maximum health\\)", c -> {
            c.add(ATTACK_SPEED, WikiExpr.tryEval(c.m.group(1), c.level).orElse(0) * c.value);
            c.add(ON_HIT_MAGIC, c.byLevel(2) * c.value);
            c.add(ON_HIT_MAGIC_PER_AP, c.n(4) * c.value);
            c.add(ON_HIT_TARGET_HEALTH, c.n(5) * c.value);
        });
        when("Singed", "an Champions vorbei (Stacks)", 25, "gains {N}% bonus movement speed, up to a maximum of {N}%",
                c -> c.add(MOVE_SPEED_PERCENT, Math.min(c.n(2), c.n(1) * c.value)));
        when("Akshan", "zweiten Schuss abgebrochen", 1,
                "gains {L} × \\(1 \\+ {N}% bonus attack speed\\) bonus movement speed", c -> {
                    c.add(MOVE_SPEED, c.byLevel(1) * c.value);
                    c.add(MOVE_SPEED_PER_BONUS_AS, c.byLevel(1) * c.n(3) / 100 * c.value);
                });
        buffs();
    }

    /** Aktive Buffs; der Regler ist der Rang, 0 = nicht aktiv. */
    private static void buffs() {
        def("Singed", "R", "aktiv, Rang", 3, "Singed empowers himself for", c -> {
            double bonus = c.row("Bonus Stats", c.value);
            c.add(ABILITY_POWER, bonus);
            c.add(ARMOR, bonus);
            c.add(MAGIC_RESIST, bonus);
            c.add(MOVE_SPEED, bonus);
            // Je 0,5 s, die Anzeige gilt je 5 s.
            double regen = c.row("HP/Mana Regenerated per 0.5 Seconds", c.value) * 10;
            c.add(HEALTH_REGEN_FLAT, regen);
            c.add(MANA_REGEN_FLAT, regen);
        });
        def("Elise", "W", "Skittering Frenzy aktiv, Rang", 5, "Elise and her Spiderlings gain bonus attack speed",
                c -> c.add(ATTACK_SPEED, c.row("Bonus Attack Speed", c.value)));
        def("Briar", "W", "Blood Frenzy aktiv, Rang", 5, "gains ghosting, bonus attack speed and bonus movement speed",
                c -> {
                    c.add(ATTACK_SPEED, c.row("Bonus Attack Speed", c.value));
                    c.add(MOVE_SPEED_PERCENT, c.row("Bonus Movement Speed", c.value));
                });
        def("Kindred", "Q", "aktiv (zählt die Marken)", 1,
                "gaining {N}% \\(\\+ {N}% per mark\\) bonus attack speed",
                c -> c.add(ATTACK_SPEED, (c.n(1) + c.n(2) * c.stacks) * c.value));
        def("Belveth", "R", "True Form, Rang", 3, "assumes her True Form", c -> {
            c.add(RUNE_HEALTH, c.row("Bonus Health", c.value));
            c.add(ATTACK_RANGE, c.row("Bonus Attack Range", c.value));
            c.add(TOTAL_ATTACK_SPEED, c.row("Increased Total Attack Speed", c.value));
        });
    }

    public static boolean has(String champion) {
        return DEFS.containsKey(champion);
    }

    /** {@code true}, wenn der Regler {@link #STACKS} den eigenen Stapel-Regler der Fähigkeiten ersetzt. */
    public static boolean hasStacks(String champion) {
        return DEFS.getOrDefault(champion, List.of()).stream().anyMatch(d -> STACKS.equals(d.key()));
    }

    /**
     * @param values Reglerstände je Schlüssel
     * @param level  Champion-Level
     */
    public static Result of(String champion, List<WikiAbility> abilities, Map<String, Integer> values, int level) {
        StatBlock stats = StatBlock.EMPTY;
        List<ChampionPassives.Info> controls = new ArrayList<>();
        List<String> applied = new ArrayList<>();
        List<String> unread = new ArrayList<>();
        List<Def> defs = DEFS.getOrDefault(champion, List.of());
        for (int i = 0; i < defs.size(); i++) {
            Def def = defs.get(i);
            List<WikiAbility> slot = abilities.stream().filter(a -> a.slot().name().equals(def.slot())).toList();
            if (slot.isEmpty()) {
                continue;
            }
            String key = def.key() != null ? def.key() : def.slot() + i;
            int value = Math.max(0, Math.min(def.max(), values.getOrDefault(key, 0)));
            Context found = null;
            WikiAbility source = null;
            for (WikiAbility a : slot) {
                Matcher m = def.pattern().matcher(a.description().replace('\n', ' '));
                if (m.find()) {
                    source = a;
                    found = new Context(m, a, Math.max(1, Math.min(18, level)), value);
                    break;
                }
            }
            if (found == null) {
                unread.add(slot.get(0).name());
                continue;
            }
            found.stacks = Math.max(0, values.getOrDefault(STACKS, 0));
            def.effect().accept(found);
            stats = stats.plus(found.stats);
            if (def.max() == 0) {
                applied.add(source.name());
            } else {
                controls.add(new ChampionPassives.Info(key, source.name() + ": " + def.condition(), def.max()));
            }
        }
        return new Result(stats, controls, applied.stream().distinct().toList(), unread);
    }
}
