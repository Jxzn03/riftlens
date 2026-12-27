package com.leaguetool.calc;

import com.leaguetool.util.Text;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.leaguetool.calc.StatType.*;

/**
 * Werte, die Runen und Rune-Shards dem Build-Rechner geben.
 *
 * <p>Fest im Code steht nur, <em>wie</em> eine Rune wirkt; ihre Zahlen ({@link Definition#defaults()}) erneuert der
 * Patch-Abgleich ({@code RuneEffectUpdater}) beim ersten Start nach einem Patchwechsel: Runen aus den
 * Data-Dragon-Texten ({@link Definition#source()}), Shards samt Reihen aus der Wiki-Seite „Rune“. Mitgeliefert ist der
 * Stand von Patch 16.22. Arten:
 * <ul>
 *   <li>{@link Kind#ALWAYS}: immer aktiv, höchstens vom Level abhängig (Transcendence, Health-Scaling-Shard).</li>
 *   <li>{@link Kind#STACKS}: je Stapel; wie viele, wählt der Nutzer (Legend: Haste, Ultimate Hunter).</li>
 *   <li>{@link Kind#TOGGLE}: nur unter einer Bedingung, als Schalter (Conditioning nach 12 Minuten).</li>
 * </ul>
 * Runen ohne Champion-Wert tragen nur ihre Zahlen; ihre Zeilen baut {@link RuneNotes}.
 */
public final class RuneEffects {

    /** Wann ein Effekt wirkt. */
    public enum Kind { ALWAYS, STACKS, TOGGLE }

    /** Wert eines Effekts auf einem Level bei {@code s} Stapeln (Schalter: 0 oder 1) mit den Zahlen {@code p}. */
    @FunctionalInterface
    interface Value {
        double at(int level, int s, double[] p);
    }

    record Effect(StatType type, Value value) {
    }

    /**
     * Wirkung einer Rune oder eines Shards.
     *
     * @param defaults  mitgelieferte Zahlen (Patch 16.22)
     * @param stackLabel Beschriftung der Eingabe: bei STACKS der Name der Stapel, bei TOGGLE der des Schalters, bei
     *                   ALWAYS leer
     * @param source    Muster im Data-Dragon-Text; seine Gruppen sind die Zahlen in Reihenfolge von {@code defaults}
     *                  ({@code null} bei Shards, deren Werte aus dem Wiki kommen)
     * @param shard     Statistik-Shard statt Rune
     * @param maxStacks größte Stapelzahl aus den Zahlen (ALWAYS 0, TOGGLE 1; siehe die Fabriken unten)
     * @param summary   Kurzbeschreibung aus den Zahlen
     */
    public record Definition(int id, String name, Kind kind, String stackLabel, double[] defaults, Pattern source,
                             ToIntFunction<double[]> maxStacks, Function<double[], String> summary,
                             List<Effect> effects, boolean shard) {
    }

    /** Rune oder Shard mit den aktuell gültigen Zahlen (für Anzeige und Rechnung). */
    public record Entry(int id, String name, Kind kind, int maxStacks, String stackLabel, String summary) {
    }

    /** Shard-Reihen laut Patch 16.22: Offensive, Flex, Defensive (IDs wie {@code perks.statPerks}). */
    public static final List<List<Integer>> DEFAULT_SHARD_ROWS = List.of(
            List.of(5008, 5005, 5007),
            List.of(5008, 5010, 5001),
            List.of(5011, 5013, 5001));

    private static final String N = "(\\d+(?:\\.\\d+)?)";

    /** Magical Footwear: wirkt nur mit Stiefeln im Build. */
    public static final int FOOTWEAR_ID = 8304;
    public static final int BONE_PLATING = 8473;

    private static final List<Definition> DEFINITIONS = List.of(
            // ---- Shards (Wiki "Rune")
            shard(5008, "Adaptive Force", 9, p -> "+" + n(p[0]) + " adaptive Kraft", fixed(ADAPTIVE_FORCE, 0)),
            shard(5005, "Attack Speed", 10, p -> "+" + n(p[0]) + " % Angriffstempo", fixed(ATTACK_SPEED, 0)),
            shard(5007, "Ability Haste", 8, p -> "+" + n(p[0]) + " Fähigkeitstempo", fixed(ABILITY_HASTE, 0)),
            shard(5010, "Move Speed", 2.5, p -> "+" + n(p[0]) + " % Lauftempo", fixed(MOVE_SPEED_PERCENT, 0)),
            shard(5001, "Health Scaling", 10, p -> "+" + n(p[0]) + " Leben je Level (" + n(p[0]) + "–" + n(p[0] * StatCalculator.MAX_LEVEL) + ")",
                    new Effect(RUNE_HEALTH, (level, s, p) -> p[0] * level)),
            shard(5011, "Health", 65, p -> "+" + n(p[0]) + " Leben", fixed(RUNE_HEALTH, 0)),
            shard(5013, "Tenacity and Slow Resist", 15, p -> "+" + n(p[0]) + " % Zähigkeit und Verlangsamungsresistenz",
                    fixed(TENACITY, 0), fixed(SLOW_RESIST, 0)),

            // ---- Precision
            stacks(8010, "Conqueror", "Conqueror-Stacks", new double[] {1.8, 4, 12, 8, 5},
                    "gaining " + N + " ?- ?" + N + " Adaptive Force per stack\\. Stacks up to " + N + " times.*?heal for " + N + "% of the damage you deal to champions \\(" + N + "% for ranged",
                    p -> (int) p[2], p -> "+" + n(p[0]) + "–" + n(p[1]) + " adaptive Kraft je Stack (je nach Level), höchstens " + n(p[2]) + " Stacks; voll " + n(p[3]) + " % / " + n(p[4]) + " % Heilung (Nah-/Fernkampf)",
                    new Effect(ADAPTIVE_FORCE, (level, s, p) -> s * byLevel(p[0], p[1], level))),
            stacks(8008, "Lethal Tempo", "Lethal-Tempo-Stacks", new double[] {6, 4, 6, 9, 30},
                    "\\[" + N + "% Melee \\|\\| " + N + "% Ranged\\] Attack Speed for \\d+ seconds, up to " + N + ".*?deal \\[" + N + " ?- ?" + N + " Melee",
                    p -> (int) p[2], p -> "+" + n(p[0]) + " % (Nahkampf) bzw. +" + n(p[1]) + " % (Fernkampf) Angriffstempo je Stack; voll ein Bolzen je Angriff",
                    new Effect(ATTACK_SPEED_MELEE, (level, s, p) -> p[0] * s),
                    new Effect(ATTACK_SPEED_RANGED, (level, s, p) -> p[1] * s)),
            stacks(9104, "Legend: Alacrity", "Legend-Stacks", new double[] {3, 1.5, 10},
                    "Gain " + N + "% attack speed plus an additional " + N + "% for every Legend stack \\(max " + N + " stacks\\)",
                    p -> (int) p[2], p -> "+" + n(p[0]) + " % Angriffstempo, +" + n(p[1]) + " % je Stack",
                    new Effect(ATTACK_SPEED, (level, s, p) -> p[0] + p[1] * s)),
            stacks(9105, "Legend: Haste", "Legend-Stacks", new double[] {1.5, 10},
                    "Gain " + N + " basic ability haste for every Legend stack \\(max " + N + " stacks\\)",
                    p -> (int) p[1], p -> "+" + n(p[0]) + " Fähigkeitstempo für Grundfähigkeiten je Stack",
                    new Effect(BASIC_ABILITY_HASTE, (level, s, p) -> p[0] * s)),
            stacks(9103, "Legend: Bloodline", "Legend-Stacks", new double[] {0.45, 15, 85},
                    "Gain " + N + "% Life Steal for every Legend stack \\(max " + N + " stacks\\)\\. At maximum Legend stacks, gain " + N + " max health",
                    p -> (int) p[1], p -> "+" + n(p[0]) + " % Lebensraub je Stack, bei " + n(p[1]) + " Stacks +" + n(p[2]) + " Leben",
                    new Effect(LIFE_STEAL, (level, s, p) -> p[0] * s),
                    new Effect(RUNE_HEALTH, (level, s, p) -> s >= p[1] ? p[2] : 0)),

            // ---- Domination
            stacks(8106, "Ultimate Hunter", "Bounty-Hunter-Stacks (je Gegner einmal)", new double[] {6, 5},
                    "Your ultimate gains " + N + " Ability Haste, plus an additional " + N + " Ability Haste per Bounty Hunter stack",
                    p -> 5, p -> "+" + n(p[0]) + " Fähigkeitstempo für die Ultimate, +" + n(p[1]) + " je Stack",
                    new Effect(ULTIMATE_HASTE, (level, s, p) -> p[0] + p[1] * s)),

            // ---- Sorcery
            stacks(8226, "Manaflow Band", "Treffer mit Mana-Bonus", new double[] {25, 250},
                    "permanently increases your maximum mana by " + N + ", up to " + N + " mana",
                    p -> (int) Math.round(p[1] / p[0]), p -> "+" + n(p[0]) + " Mana je Stack, höchstens " + n(p[1]),
                    new Effect(MANA, (level, s, p) -> p[0] * s)),
            always(8210, "Transcendence", new double[] {5, 5, 8, 5},
                    "Level " + N + ": \\+" + N + " Ability Haste.*?Level " + N + ": \\+" + N + " Ability Haste",
                    p -> "+" + n(p[1]) + " Fähigkeitstempo ab Level " + n(p[0]) + ", +" + n(p[1] + p[3]) + " ab Level " + n(p[2]),
                    new Effect(ABILITY_HASTE, (level, s, p) -> (level >= p[0] ? p[1] : 0) + (level >= p[2] ? p[3] : 0))),
            always(8234, "Celerity", new double[] {7, 1},
                    "All movement bonuses are " + N + "% more effective on you and gain " + N + "% Move Speed",
                    p -> "+" + n(p[1]) + " % Lauftempo, Lauftempo-Boni wirken " + n(p[0]) + " % stärker",
                    fixed(MOVE_SPEED_PERCENT, 1), fixed(MOVE_BONUS_AMP, 0)),
            // Adaptiv: 1 AP entspricht einem Punkt adaptiver Kraft, darum zählen die AP-Werte.
            toggle(8233, "Absolute Focus", "über 70 % Leben", new double[] {18, 30, 1.8, 3},
                    "up to " + N + " Attack Damage or " + N + " Ability Power.*?Grants " + N + " Attack Damage or " + N + " Ability Power at level 1",
                    p -> n(p[3]) + "–" + n(p[1]) + " adaptive Kraft (je nach Level)",
                    new Effect(ADAPTIVE_FORCE, (level, s, p) -> byLevel(p[3], p[1], level))),
            toggle(8232, "Waterwalking", "im Fluss", new double[] {10, 13, 30},
                    "Gain " + N + " Move Speed and " + N + " - " + N + " Adaptive Force",
                    p -> "+" + n(p[0]) + " Lauftempo und " + n(p[1]) + "–" + n(p[2]) + " adaptive Kraft (je nach Level)",
                    fixed(MOVE_SPEED, 0), new Effect(ADAPTIVE_FORCE, (level, s, p) -> byLevel(p[1], p[2], level))),
            // 8, 24, 48, 80, 120, 168 AP (Dreieckszahlen × erster Wert); die AD-Werte entsprechen 0,6 je Punkt.
            stacks(8236, "Gathering Storm", "abgelaufene 10 Minuten", new double[] {8},
                    "10 min: \\+ ?" + N + " AP",
                    p -> 6, p -> n(p[0]) + " / " + n(p[0] * 3) + " / " + n(p[0] * 6) + " / … adaptive Kraft je 10 Minuten",
                    new Effect(ADAPTIVE_FORCE, (level, s, p) -> p[0] * s * (s + 1) / 2)),

            // ---- Resolve
            toggle(8429, "Conditioning", "nach 12 Minuten", new double[] {12, 8, 8, 3},
                    "After " + N + " min gain \\+" + N + " Armor and \\+" + N + " Magic Resist and increase your Armor and Magic Resist by " + N + "%",
                    p -> "nach " + n(p[0]) + " Minuten +" + n(p[1]) + " Rüstung und +" + n(p[2]) + " Magieresistenz, danach +" + n(p[3]) + " %",
                    fixed(ARMOR, 1), fixed(MAGIC_RESIST, 2), fixed(RESIST_PERCENT, 3)),
            stacks(8451, "Overgrowth", "Stacks je Vasallen/Monster-Paket", new double[] {3, 8, 120, 3.5},
                    "gaining " + N + " maximum health for every " + N + "\\..*?absorbed " + N + " monsters or enemy minions, gain an additional " + N + "% maximum health",
                    p -> (int) Math.round(p[2] / p[1]), p -> "+" + n(p[0]) + " Leben je " + n(p[1]) + " Vasallen/Monster, bei " + n(p[2]) + " +" + n(p[3]) + " % Leben",
                    new Effect(RUNE_HEALTH, (level, s, p) -> p[0] * s),
                    new Effect(MAX_HEALTH_PERCENT, (level, s, p) -> s * p[1] >= p[2] ? p[3] : 0)),
            toggle(8242, "Unflinching", "unter Kontrolleffekt", new double[] {10},
                    "Gain " + N + " Armor and Magic Resist when crowd controlled",
                    p -> "+" + n(p[0]) + " Rüstung und Magieresistenz",
                    fixed(ARMOR, 0), fixed(MAGIC_RESIST, 0)),

            always(8453, "Revitalize", new double[] {5},
                    "Gain " + N + "% Heal and Shield Power",
                    p -> "+" + n(p[0]) + " % Heil- und Schildstärke",
                    fixed(HEAL_SHIELD_POWER, 0)),

            // ---- Bedingte Werte und Schadensverstärkung
            toggle(9923, "Hail of Blades", "Angriffe aktiv", new double[] {90, 60, 10, 2, 20, 0.12, 0.1},
                    "(?s)Gain " + N + "% \\(" + N + "% for ranged.*?Cooldown: " + N + "s.*?On-Hit Damage: " + N + " - " + N + " \\(\\+" + N
                            + " bonus AD, \\+" + N + " AP\\)",
                    p -> "+" + n(p[0]) + " % (Fernkampf " + n(p[1]) + " %) Angriffstempo und " + n(p[3]) + "–" + n(p[4])
                            + " absoluter Schaden je Angriff",
                    fixed(ATTACK_SPEED_MELEE, 0), fixed(ATTACK_SPEED_RANGED, 1)),
            stacks(8105, "Relentless Hunter", "Bounty-Hunter-Stacks, außerhalb des Kampfs", new double[] {8},
                    "Gain " + N + " Move Speed out of combat per Bounty Hunter stack",
                    p -> 5, p -> "+" + n(p[0]) + " Lauftempo je Stack außerhalb des Kampfs",
                    new Effect(MOVE_SPEED, (level, s, p) -> p[0] * s)),
            stacks(8410, "Approach Velocity", "1 = fremde Kontrolle, 2 = eigene", new double[] {7.5, 15},
                    "(?s)Gain " + N + "% Move Speed towards.*?increased to " + N + "%",
                    p -> 2, p -> "+" + n(p[0]) + " % bzw. " + n(p[1]) + " % Lauftempo auf verlangsamte Gegner zu",
                    new Effect(MOVE_SPEED_PERCENT, (level, s, p) -> s >= 2 ? p[1] : s == 1 ? p[0] : 0)),
            stacks(8437, "Grasp of the Undying", "ausgelöste Grasps", new double[] {3.5, 1.3, 5, 40},
                    "(?s)equal to " + N + "% of your max health.*?Heal you for " + N + "% of your max health.*?"
                            + "increase your health by " + N + ".*?are " + N + "% effective",
                    p -> 200, p -> "+" + n(p[2]) + " Leben je Auslösung, Schaden " + n(p[0]) + " % des maximalen Lebens",
                    new Effect(RUNE_HEALTH_MELEE, (level, s, p) -> p[2] * s),
                    new Effect(RUNE_HEALTH_RANGED, (level, s, p) -> p[2] * p[3] / 100 * s)),
            toggle(8439, "Aftershock", "nach Immobilisierung", new double[] {45, 75, 25, 120, 8, 20, 80, 150},
                    "(?s)by " + N + " \\+ " + N + "% of your Bonus Resists.*?Damage: " + N + " - " + N + " \\(\\+" + N
                            + "% of your bonus health\\).*?Cooldown: " + N + "s.*?capped at: " + N + "-" + N,
                    p -> "+" + n(p[0]) + " + " + n(p[1]) + " % der Bonus-Resistenzen, höchstens " + n(p[6]) + "–" + n(p[7]),
                    fixed(SHOCK_RESIST_FLAT, 0), fixed(SHOCK_RESIST_PERCENT, 1),
                    new Effect(SHOCK_RESIST_CAP, (level, s, p) -> byLevel(p[6], p[7], level))),
            toggle(8021, "Fleet Footwork", "nach Energized-Angriff", new double[] {15, 160, 0.1, 0.05, 20, 60, 75},
                    "(?s)heal you for " + N + " - " + N + " \\(\\+" + N + " Bonus AD, \\+" + N + " AP\\) and grant " + N
                            + "% Move Speed.*?Healing is " + N + "% effective and Move Speed is " + N + "%",
                    p -> "+" + n(p[4]) + " % Lauftempo, Heilung " + n(p[0]) + "–" + n(p[1]),
                    fixed(MOVE_SPEED_PERCENT_MELEE, 4),
                    new Effect(MOVE_SPEED_PERCENT_RANGED, (level, s, p) -> p[4] * p[6] / 100)),
            toggle(8230, "Stormraider's Surge", "ausgelöst", new double[] {48, 50, 75},
                    "(?s)grants " + N + "% Move Speed and " + N + "% Slow Resistance.*?Move Speed is " + N + "%",
                    p -> "+" + n(p[0]) + " % Lauftempo und " + n(p[1]) + " % Verlangsamungsresistenz",
                    fixed(MOVE_SPEED_PERCENT_MELEE, 0),
                    new Effect(MOVE_SPEED_PERCENT_RANGED, (level, s, p) -> p[0] * p[2] / 100),
                    fixed(SLOW_RESIST, 1)),
            stacks(8275, "Nimbus Cloak", "Lauftempo in % nach Beschwörerzauber", new double[] {15, 45},
                    "Increase: " + N + "% - " + N + "% Move Speed",
                    p -> (int) p[1], p -> "+" + n(p[0]) + "–" + n(p[1]) + " % Lauftempo nach einem Beschwörerzauber",
                    new Effect(MOVE_SPEED_PERCENT, (level, s, p) -> s)),
            toggle(8005, "Press the Attack", "ausgelöst", new double[] {40, 160, 8},
                    "(?s)deals " + N + " - " + N + " bonus adaptive damage.*?amplifies your damage dealt by " + N + "%",
                    p -> n(p[0]) + "–" + n(p[1]) + " Schaden, danach +" + n(p[2]) + " % Schaden",
                    fixed(DAMAGE_AMP, 2)),
            toggle(8369, "First Strike", "aktiv", new double[] {7},
                    "deal " + N + "% extra damage against champions",
                    p -> "+" + n(p[0]) + " % Schaden", fixed(DAMAGE_AMP, 0)),
            toggle(8014, "Coup de Grace", "Ziel unter 40 % Leben", new double[] {8, 40},
                    "Deal " + N + "% more damage to champions who have less than " + N + "%",
                    p -> "+" + n(p[0]) + " % Schaden unter " + n(p[1]) + " % Leben des Ziels", fixed(DAMAGE_AMP, 0)),
            toggle(8017, "Cut Down", "Ziel über 60 % Leben", new double[] {8, 60},
                    "Deal " + N + "% more damage to champions who have more than " + N + "%",
                    p -> "+" + n(p[0]) + " % Schaden über " + n(p[1]) + " % Leben des Ziels", fixed(DAMAGE_AMP, 0)),
            stacks(8299, "Last Stand", "eigenes fehlendes Leben in %", new double[] {5, 11, 60, 30},
                    "(?s)Deal " + N + "% - " + N + "% increased damage.*?below " + N + "% health.*?at " + N + "% health",
                    p -> (int) (100 - p[3]), p -> "+" + n(p[0]) + "–" + n(p[1]) + " % Schaden unter " + n(p[2]) + " % Leben",
                    new Effect(DAMAGE_AMP, (level, s, p) -> s < 100 - p[2] ? 0
                            : p[0] + (p[1] - p[0]) * (s - (100 - p[2])) / (p[2] - p[3]))),

            // ---- Nur Schaden oder Heilung je Auslösung (siehe RuneProcs)
            always(8112, "Electrocute", new double[] {70, 240, 0.1, 0.05, 20},
                    "Damage: " + N + " - " + N + " \\(\\+" + N + " bonus AD, \\+" + N + " AP\\).*?Cooldown: " + N,
                    p -> n(p[0]) + "–" + n(p[1]) + " adaptiver Schaden"),
            stacks(8128, "Dark Harvest", "geerntete Seelen", new double[] {30, 11, 0.1, 0.05, 35},
                    "Dark Harvest damage: " + N + " \\(\\+" + N + " damage per soul\\) \\(\\+" + N + " bonus AD\\) \\(\\+" + N
                            + " AP\\).*?Cooldown: " + N,
                    p -> 100, p -> n(p[0]) + " Schaden, +" + n(p[1]) + " je Seele"),
            always(8126, "Cheap Shot", new double[] {10, 45, 4},
                    "deals " + N + " - " + N + " bonus true damage.*?Cooldown: " + N,
                    p -> n(p[0]) + "–" + n(p[1]) + " absoluter Schaden"),
            always(8143, "Sudden Impact", new double[] {20, 80, 10},
                    "deal a bonus " + N + " - " + N + " True Damage.*?Cooldown: " + N,
                    p -> n(p[0]) + "–" + n(p[1]) + " absoluter Schaden"),
            always(8139, "Taste of Blood", new double[] {16, 40, 0.1, 0.05},
                    "Healing: " + N + "-" + N + " \\(\\+" + N + " bonus AD, \\+" + N + " AP\\)",
                    p -> n(p[0]) + "–" + n(p[1]) + " Heilung"),
            always(8229, "Arcane Comet", new double[] {15, 100, 0.05, 0.1, 20, 8},
                    "Adaptive Damage: " + N + " - " + N + " based on level \\(\\+" + N + " AP and \\+" + N + " bonus AD\\).*?Cooldown: " + N + " - " + N,
                    p -> n(p[0]) + "–" + n(p[1]) + " adaptiver Schaden"),
            always(8214, "Summon Aery", new double[] {10, 50, 0.05, 0.1, 20, 100},
                    "(?s)dealing " + N + " - " + N + " based on level \\(\\+" + N + " AP\\) \\(\\+" + N
                            + " bonus AD\\).*?shielding them for " + N + " - " + N,
                    p -> n(p[0]) + "–" + n(p[1]) + " adaptiver Schaden"),
            always(8465, "Guardian", new double[] {40, 150, 20, 6},
                    "Shield: " + N + " - " + N + " \\+ " + N + "% of your ability power \\+ " + N + "% of your bonus health",
                    p -> "Schild " + n(p[0]) + "–" + n(p[1])),
            always(8401, "Shield Bash", new double[] {5, 30, 2.5},
                    "deals " + N + " - " + N + " \\(\\+" + N + "% Bonus Health\\)",
                    p -> n(p[0]) + "–" + n(p[1]) + " Schaden nach einem neuen Schild"),
            always(8237, "Scorch", new double[] {20, 40, 10},
                    "dealing " + N + " - " + N + " bonus magic damage.*?Cooldown: " + N,
                    p -> n(p[0]) + "–" + n(p[1]) + " magischer Schaden"),
            always(8992, "Deathfire Touch", new double[] {3, 12, 2.5, 7},
                    "for " + N + " - " + N + " based on level \\(\\+" + N + "% AP\\) \\(\\+" + N + "% bonus AD\\)",
                    p -> n(p[0]) + "–" + n(p[1]) + " magischer Schaden je Sekunde"),
            // ---- Sorcery: nur Ultimate
            stacks(8224, "Axiom Arcanist", "1 = Einzelziel, 2 = Flächenschaden", new double[] {12, 8},
                    "Your Ultimate has " + N + "% increased damage, healing, and shielding.*?reduced to a " + N + "% increase",
                    p -> 2, p -> "Ultimate +" + n(p[0]) + " % (Fläche +" + n(p[1]) + " %) Schaden, Heilung und Schild",
                    new Effect(ULT_AMP, (level, s, p) -> s >= 2 ? p[1] : s == 1 ? p[0] : 0)),
            // Data Dragon nennt nur die Namen der Elixiere; Wert laut Wiki, ohne Abgleich je Patch.
            fixedToggle(8313, "Triple Tonic", "Elixir of Force getrunken", 25,
                    "+15 AD oder +25 AP (adaptiv), 60 s ab Level 6", new Effect(ADAPTIVE_FORCE, (level, s, p) -> p[0])),

            // ---- Inspiration
            stacks(8345, "Biscuit Delivery", "verbrauchte oder verkaufte Kekse", new double[] {2, 6, 30},
                    "every " + N + " min(?:s|utes)?, until " + N + " min.*?max health by " + N,
                    p -> (int) (p[1] / p[0]), p -> "+" + n(p[2]) + " Leben je Keks, höchstens " + n(Math.floor(p[1] / p[0])),
                    new Effect(RUNE_HEALTH, (level, s, p) -> p[2] * s)),
            // Stapel = „Stiefel im Build“, gesetzt von RunePage.
            rune(FOOTWEAR_ID, "Magical Footwear", Kind.ALWAYS, "", new double[] {10},
                    "additional " + N + " Move Speed", p -> 1,
                    p -> "+" + n(p[0]) + " Lauftempo auf Stiefel im Build",
                    new Effect[] {new Effect(MOVE_SPEED, (level, s, p) -> p[0] * s)}),
            always(8009, "Presence of Mind", new double[] {6, 50, 80, 6, 15},
                    "restores " + N + "\\s*-\\s*" + N + " \\(" + N + "% for ranged\\) mana or " + N + " energy.*?restore " + N + "%",
                    p -> "Mana bei Schaden " + n(p[0]) + "–" + n(p[1]) + ", bei Takedown " + n(p[4]) + " %"),
            always(8473, "Bone Plating", new double[] {3, 30, 60, 55},
                    "next " + N + " spells or attacks.*?deal " + N + "\\s*-\\s*" + N + " \\(based on level\\) less damage.*?Cooldown: " + N,
                    p -> n(p[0]) + " Treffer mit je " + n(p[1]) + "–" + n(p[2]) + " weniger Schaden"),
            always(8446, "Demolish", new double[] {85, 28, 50, 20},
                    N + " \\(\\+" + N + "% max Health\\) Melee \\|\\| " + N + " \\(\\+" + N + "% max Health\\) Ranged",
                    p -> "Turmschaden " + n(p[0]) + " + " + n(p[1]) + " % Leben (Fernkampf " + n(p[2]) + " + " + n(p[3]) + " %)"),
            always(8351, "Glacial Augment", new double[] {20, 90, 6, 7, 15},
                    "slow enemies for " + N + "% \\(\\+" + N + "%.*?\\(\\+" + N + "% per 100 Ability Power\\) \\(\\+" + N + "%.*?reduce their damage by " + N + "%",
                    p -> "Verlangsamung ab " + n(p[0]) + " %, " + n(p[4]) + " % weniger Schaden an Verbündeten"),
            always(8352, "Time Warp Tonic", new double[] {40},
                    "grants " + N + "% of its health restoration",
                    p -> n(p[0]) + " % der Trankheilung sofort"),
            always(8135, "Treasure Hunter", new double[] {50, 20, 130},
                    "additional\\s+" + N + " gold.*?by\\s+" + N + " gold.*?up to\\s+" + N + " gold",
                    p -> "Zusatzgold je Bounty-Hunter-Stack, " + n(p[0]) + " bis " + n(p[2])),
            always(8321, "Cash Back", new double[] {7.5},
                    "Get " + N + "% Gold back",
                    p -> n(p[0]) + " % Gold zurück für legendäre Items"),
            always(8140, "Grisly Mementos", new double[] {18, 6},
                    "up to " + N + " total.*?Gain " + N + " Trinket Haste",
                    p -> "+" + n(p[1]) + " Trinket-Tempo je Takedown"),
            always(8141, "Deep Ward", new double[] {30, 45, 45, 150},
                    "\\+\\[" + N + " - " + N + "\\]s increased duration \\(\\+\\[" + N + " - " + N + "\\]s",
                    p -> "Tiefe Wards halten " + n(p[0]) + "–" + n(p[1]) + " s länger"),
            always(8137, "Sixth Sense", new double[] {11, 10, 250},
                    "Level " + N + ": Also reveal the ward for " + N + "s.*?" + N + " second Cooldown",
                    p -> "Findet unentdeckte Wards, alle " + n(p[2]) + " s"),
            always(8360, "Unsealed Spellbook", new double[] {25, 6},
                    "swap cooldown by " + N + "s.*?available at " + N + " mins",
                    p -> "Beschwörerzauber tauschen, -" + n(p[0]) + " s je neuem Zauber"),
            always(8306, "Hextech Flashtraption", new double[] {2, 20, 10},
                    "Channel for " + N + "s.*?Cooldown: " + N + "s. Goes on a " + N + "s cooldown",
                    p -> "Hexflash, Abklingzeit " + n(p[1]) + " s"),
            always(8347, "Cosmic Insight", new double[] {18, 10},
                    "\\+" + N + " Summoner Spell Haste.*?\\+" + N + " Item Haste",
                    p -> "+" + n(p[0]) + " Beschwörerzauber-Tempo, +" + n(p[1]) + " Item-Tempo",
                    fixed(SUMMONER_SPELL_HASTE, 0), fixed(ITEM_HASTE, 1)),
            stacks(JackStacks.RUNE_ID, "Jack Of All Trades", "verschiedene Werte aus Items", new double[] {1, 8, 20, 5, 10},
                    "Each stack grants you " + N + " Ability Haste.*?Gain " + N + " or " + N + " bonus Adaptive Force at " + N + " and " + N + " stacks",
                    p -> 15, RuneEffects::jackSummary,
                    new Effect(ABILITY_HASTE, (level, s, p) -> p[0] * s),
                    new Effect(ADAPTIVE_FORCE, (level, s, p) -> s >= p[4] ? p[2] : s >= p[3] ? p[1] : 0)));

    private static final Map<Integer, Definition> BY_ID =
            DEFINITIONS.stream().collect(Collectors.toUnmodifiableMap(Definition::id, Function.identity()));

    /** Gültige Zahlen je ID und Shard-Reihen; ein Objekt, damit Leser nie eine halb ersetzte Mischung sehen. */
    private record State(Map<Integer, double[]> params, List<List<Integer>> shardRows) {
    }

    private static volatile State state = new State(defaults(), DEFAULT_SHARD_ROWS);

    private RuneEffects() {
    }

    public static List<Definition> definitions() {
        return DEFINITIONS;
    }

    public static Optional<Definition> definition(int id) {
        return Optional.ofNullable(BY_ID.get(id));
    }

    /** Mitgelieferte Zahlen je ID (Kopie). */
    public static Map<Integer, double[]> defaults() {
        Map<Integer, double[]> out = new HashMap<>();
        DEFINITIONS.forEach(d -> out.put(d.id(), d.defaults().clone()));
        return out;
    }

    /** Aktuelle Shard-Reihen. */
    public static List<List<Integer>> shardRows() {
        return state.shardRows();
    }

    /**
     * Ersetzt die gültigen Zahlen und Shard-Reihen. Fehlende oder unpassende Einträge behalten die mitgelieferten
     * Zahlen.
     */
    public static void install(Map<Integer, double[]> params, List<List<Integer>> rows) {
        Map<Integer, double[]> next = defaults();
        params.forEach((id, p) -> {
            Definition d = BY_ID.get(id);
            if (d != null && p != null && p.length == d.defaults().length) {
                next.put(id, p.clone());
            }
        });
        state = new State(next, rows == null || rows.size() != 3 ? DEFAULT_SHARD_ROWS : rows.stream().map(List::copyOf).toList());
    }

    /** Aktuell gültige Zahlen einer Rune. */
    static double[] params(int id) {
        return state.params().get(id);
    }

    /** Bone Plating auf diesem Level: weniger Schaden je Treffer und Zahl der Treffer. */
    public static double[] bonePlating(int level) {
        double[] p = params(BONE_PLATING);
        return new double[] {byLevel(p[1], p[2], level), p[0]};
    }

    /** Alle Runen und Shards mit den aktuell gültigen Zahlen. */
    public static List<Entry> all() {
        Map<Integer, double[]> params = state.params();
        return DEFINITIONS.stream().map(d -> entry(d, params.get(d.id()))).toList();
    }

    private static Entry entry(Definition d, double[] p) {
        return new Entry(d.id(), d.name(), d.kind(), maxStacks(d, p), d.stackLabel(), d.summary().apply(p));
    }

    /** Höchste Stapelzahl; getrennt von {@link #entry}, damit die Rechnung nicht je Level die Beschreibung formatiert. */
    private static int maxStacks(Definition d, double[] p) {
        return Math.max(0, d.maxStacks().applyAsInt(p));
    }

    /**
     * Bonus-Werte einer Runenseite auf einem Level.
     *
     * @param runes  gewählte Runen (doppelte zählen einmal)
     * @param shards gewählte Shards je Reihe (derselbe Shard in zwei Reihen zählt zweimal)
     * @param stacks Stapel bzw. Schalter (0/1) je Runen-ID; fehlend = 0
     */
    public static StatBlock stats(List<Integer> runes, List<Integer> shards, Map<Integer, Integer> stacks, int level) {
        int lvl = StatCalculator.clampLevel(level);
        State current = state;
        Map<Integer, double[]> params = current.params();
        List<List<Integer>> rows = current.shardRows();
        StatBlock block = StatBlock.EMPTY;
        for (int id : new LinkedHashSet<>(runes)) {
            Definition d = BY_ID.get(id);
            if (d != null && !d.shard()) {
                block = block.plus(stats(d, params.get(id), lvl, stacks.getOrDefault(id, 0)));
            }
        }
        for (int i = 0; i < Math.min(shards.size(), rows.size()); i++) {
            int id = shards.get(i);
            Definition d = BY_ID.get(id);
            if (d != null && d.shard() && rows.get(i).contains(id)) {
                block = block.plus(stats(d, params.get(id), lvl, 0));
            }
        }
        return block;
    }

    private static StatBlock stats(Definition d, double[] p, int level, int stacks) {
        int s = Math.max(0, Math.min(maxStacks(d, p), stacks));
        if (d.kind() == Kind.TOGGLE && s == 0) {
            return StatBlock.EMPTY;
        }
        StatBlock block = StatBlock.EMPTY;
        for (Effect effect : d.effects()) {
            double v = effect.value().at(level, s, p);
            if (v != 0) {
                block = block.plus(StatBlock.of(effect.type(), v));
            }
        }
        return block;
    }

    /** Linear von {@code from} (Level 1) bis {@code to} (Level 18). */
    static double byLevel(double from, double to, int level) {
        int lvl = StatCalculator.clampLevel(level);
        return from + (to - from) * (lvl - 1) / (StatCalculator.MAX_LEVEL - 1);
    }

    /** Jack of All Trades wie im Wiki: Herkunft der Stacks und die Boni auch als AD bzw. AP. */
    private static String jackSummary(double[] p) {
        return "1 Stack je verschiedener Werteart aus Items, je Stack +" + n(p[0]) + " Fähigkeitstempo. Ab " + n(p[3])
                + " Stacks " + adaptive(p[1]) + "; ab " + n(p[4]) + " Stacks zusätzlich " + adaptive(p[2] - p[1])
                + ", zusammen " + adaptive(p[2]) + " (adaptiv)";
    }

    private static String adaptive(double force) {
        // Auf eine Nachkommastelle, sonst Gleitkomma-Reste wie 7.199999
        double ad = Math.round(force * AdaptiveType.AD_PER_POINT * 10) / 10.0;
        return "+" + n(ad) + " AD oder +" + n(force) + " AP";
    }

    private static String n(double v) {
        return Text.num(v);
    }

    /** Effekt mit der Zahl an Stelle {@code index}. */
    private static Effect fixed(StatType type, int index) {
        return new Effect(type, (level, s, p) -> p[index]);
    }

    private static Definition shard(int id, String name, double value, Function<double[], String> summary, Effect... effects) {
        return new Definition(id, name, Kind.ALWAYS, "", new double[] {value}, null, p -> 0, summary, List.of(effects), true);
    }

    /** Schalter ohne auswertbaren Data-Dragon-Text; der Wert bleibt beim Abgleich unverändert. */
    private static Definition fixedToggle(int id, String name, String condition, double value, String summary,
                                          Effect... effects) {
        return new Definition(id, name, Kind.TOGGLE, condition, new double[] {value}, null, p -> 1, p -> summary,
                List.of(effects), false);
    }

    private static Definition always(int id, String name, double[] defaults, String regex,
                                     Function<double[], String> summary, Effect... effects) {
        return rune(id, name, Kind.ALWAYS, "", defaults, regex, p -> 0, summary, effects);
    }

    private static Definition toggle(int id, String name, String condition, double[] defaults, String regex,
                                     Function<double[], String> summary, Effect... effects) {
        return rune(id, name, Kind.TOGGLE, condition, defaults, regex, p -> 1, summary, effects);
    }

    private static Definition stacks(int id, String name, String stackLabel, double[] defaults, String regex,
                                     ToIntFunction<double[]> maxStacks, Function<double[], String> summary,
                                     Effect... effects) {
        return rune(id, name, Kind.STACKS, stackLabel, defaults, regex, maxStacks, summary, effects);
    }

    private static Definition rune(int id, String name, Kind kind, String stackLabel, double[] defaults, String regex,
                                   ToIntFunction<double[]> maxStacks, Function<double[], String> summary,
                                   Effect[] effects) {
        return new Definition(id, name, kind, stackLabel, defaults,
                Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL), maxStacks, summary, List.of(effects), false);
    }
}
