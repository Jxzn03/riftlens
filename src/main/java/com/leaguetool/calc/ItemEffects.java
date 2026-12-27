package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.model.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.leaguetool.calc.StatType.*;
import static com.leaguetool.calc.Target.Damage.MAGIC;
import static com.leaguetool.calc.Target.Damage.TRUE;
import static com.leaguetool.calc.Target.Damage.PHYSICAL;

/**
 * Bedingte Item-Effekte (Schalter und Stapel) und Schaden durch Items. Hier steht nur, welcher Satz was bewirkt; die
 * Zahlen kommen aus dem Item-Text des Wikis ({@link WikiValues#itemText}). Ohne Wiki oder nach einer Textänderung wirkt
 * der Effekt nicht und erscheint auch nicht als Regler.
 */
public final class ItemEffects {

    /**
     * Ein Regler.
     *
     * @param key    Schlüssel in {@code stacks=}: Item-ID, für weitere Regler desselben Items + 1 000 000 je Regler
     * @param max    höchster Wert, 1 = Schalter
     */
    public record Control(int key, int itemId, String name, String label, int max) {
    }

    private static final int SECOND = 1_000_000;

    /** Treffer der Zahlen samt Reglerstand, Level und Nah-/Fernkampf. */
    private static final class Context {
        private final Matcher m;
        private final int count;
        private final int level;
        private final boolean melee;
        private double range;
        private double bonusMana;
        private StatBlock stats = StatBlock.EMPTY;

        private Context(Matcher m, int count, int level, boolean melee) {
            this.m = m;
            this.count = count;
            this.level = level;
            this.melee = melee;
        }

        double n(int group) {
            return Double.parseDouble(m.group(group));
        }

        /** „X melee / Y ranged“ ab dieser Gruppe. */
        double rd(int group) {
            return n(melee ? group : group + 1);
        }

        /** „A – B (based on level)“, linear von Level 1 bis 18. */
        double byLevel(int group) {
            return n(group) + (n(group + 1) - n(group)) * (level - 1) / 17.0;
        }

        void add(StatType type, double amount) {
            stats = stats.plus(StatBlock.of(type, amount));
        }
    }

    private record Effect(int key, int itemId, String item, String label, int max, Pattern pattern,
                          Consumer<Context> apply) {
    }

    /** Schaden, der nicht von selbst an jedem Angriff hängt, oder von Werten des Angreifers abhängt. */
    private record Damage(int itemId, String item, String label, Target.Damage type, boolean spellblade,
                          Pattern pattern, Amount amount) {
    }

    private interface Amount {
        double of(Context c, FinalStats f, Target target);
    }

    private static final String N = "(\\d+(?:\\.\\d+)?)";
    private static final List<Effect> EFFECTS = new ArrayList<>();
    private static final List<Damage> DAMAGE = new ArrayList<>();

    private ItemEffects() {
    }

    private static Pattern compile(String regex) {
        return Pattern.compile(regex.replace("{RD}", N + "%? melee / " + N + "%? ranged").replace("{N}", N)
                .replace("{L}", N + "%? – " + N + "%? \\(based on level\\)"), Pattern.CASE_INSENSITIVE);
    }

    private static void effect(int id, String item, String label, int max, String regex, Consumer<Context> apply) {
        long same = EFFECTS.stream().filter(e -> e.itemId() == id && e.max() > 0).count();
        // Yun Tal hat schon einen Regler in ItemStacks; 8010 ist zugleich die Rune Conqueror.
        int offset = id == 3032 || id == 8010 ? 1 : 0;
        int key = max == 0 ? id : (int) (id + (same + offset) * SECOND);
        EFFECTS.add(new Effect(key, id, item, label, max, compile(regex), apply));
    }

    private static void damage(int id, String item, String label, Target.Damage type, String regex, Amount amount) {
        DAMAGE.add(new Damage(id, item, label, type, false, compile(regex), amount));
    }

    private static void spellblade(int id, String item, Target.Damage type, String regex, Amount amount) {
        DAMAGE.add(new Damage(id, item, "Spellblade (" + item + "), zusätzlich", type, true, compile(regex), amount));
    }

    /** Elixiere im Build wirken erst, wenn sie per Schalter als getrunken gelten. */
    static {
        effect(2138, "Elixir of Iron", "getrunken", 1, "Grants {N} bonus health, {N}% Tenacity", c -> {
            c.add(RUNE_HEALTH, c.n(1) * c.count);
            c.add(TENACITY, c.n(2) * c.count);
        });
        effect(2139, "Elixir of Sorcery", "getrunken", 1, "Grants {N}(?: bonus)? ability power",
                c -> c.add(ABILITY_POWER, c.n(1) * c.count));
        effect(2140, "Elixir of Wrath", "getrunken", 1,
                "Grants {N} bonus attack damage and heals for {N}% of physical damage", c -> {
                    c.add(ATTACK_DAMAGE, c.n(1) * c.count);
                    c.add(ATTACK_HEAL, c.n(2) * c.count);
                });
        // Wirkt auf die Abklingzeit wie 30 Tempo auf Grundfähigkeiten; der Mana-Anteil kommt aus den Items.
        effect(2522, "Actualizer", "Mana Made Real aktiv", 1,
                "you gain {N}% \\(\\+ {N}% per 100 bonus mana\\) increased ability.*?progress {N}% faster", c -> {
                    double amp = (c.n(1) + c.n(2) * c.bonusMana / 100) * c.count;
                    c.add(ABILITY_DAMAGE_AMP, amp);
                    c.add(HEAL_SHIELD_POWER, amp);
                    c.add(BASIC_ABILITY_HASTE, c.n(3) * c.count);
                });
        for (int[] boots : new int[][] {{3008}, {3168}}) {
            effect(boots[0], boots[0] == 3008 ? "Gluttonous Greaves" : "Immortal Path", "Champion-Takedowns", 10,
                    "grants you {N}% omnivamp, stacking up to", c -> c.add(OMNIVAMP, c.n(1) * c.count));
        }
        effect(3168, "Immortal Path", "über 50 % Leben", 1, "you deal {N}% increased damage",
                c -> c.add(DAMAGE_AMP, c.n(1) * c.count));
        effect(6665, "Jak'Sho, The Protean", "volle Stapel im Kampf", 1,
                "increase your bonus armor and bonus magic resistance by {N}%",
                c -> c.add(BONUS_RESIST_AMP, c.n(1) * c.count));
        effect(4401, "Force of Nature", "volle Stapel", 1,
                "gain {N} bonus magic resistance and {N}% bonus movement speed", c -> {
                    c.add(MAGIC_RESIST, c.n(1) * c.count);
                    c.add(MOVE_SPEED_PERCENT, c.n(2) * c.count);
                });
        effect(2501, "Overlord's Bloodmail", "fehlendes Leben in % (höchstens 70)", 70,
                "equal to 0% – {N} by \\d+% \\(based on level\\) of your total attack damage",
                c -> c.add(AD_PERCENT, c.n(1) * c.count / 70.0));
        effect(4633, "Riftmaker", "volle Stapel im Kampf", 1,
                "total of {N}% increased damage\\. At maximum stacks, gain {RD} omnivamp", c -> {
                    c.add(DAMAGE_AMP, c.n(1) * c.count);
                    c.add(OMNIVAMP, c.rd(2) * c.count);
                });
        for (int id : new int[] {3147, 6653}) {
            effect(id, id == 3147 ? "Haunting Guise" : "Liandry's Torment", "volle Stapel im Kampf", 1,
                    "deal \\d+% increased damage, stacking up to \\d+ times for a total of {N}%",
                    c -> c.add(DAMAGE_AMP, c.n(1) * c.count));
        }
        effect(3161, "Spear of Shojin", "Focused-Will-Stapel", 4, "deals {N}% increased damage, for a total",
                c -> c.add(ABILITY_DAMAGE_AMP, c.n(1) * c.count));
        effect(4628, "Horizon Focus", "Ziel markiert", 1, "increasing your damage dealt to them by {N}%",
                c -> c.add(DAMAGE_AMP, c.n(1) * c.count));
        effect(4005, "Imperial Mandate", "Ziel immobilisiert", 1, "they take from all sources by {N}%",
                c -> c.add(DAMAGE_AMP, c.n(1) * c.count));
        effect(3877, "Bloodsong", "Ziel geschwächt", 1, "causing them to take {RD} increased damage",
                c -> c.add(DAMAGE_AMP, c.rd(1) * c.count));
        effect(8020, "Abyssal Mask", "Ziel in der Nähe", 1, "receive {N}% increased magic damage",
                c -> c.add(MAGIC_DAMAGE_AMP, c.n(1) * c.count));
        effect(8010, "Bloodletter's Curse", "Vile-Decay-Stapel auf dem Ziel", 4, "inflicts {N}% magic resistance reduction",
                c -> c.add(TARGET_MR_REDUCTION, c.n(1) * c.count));
        effect(2517, "Endless Hunger", "nach Takedown", 1, "grants you {N}% omnivamp for",
                c -> c.add(OMNIVAMP, c.n(1) * c.count));
        effect(6697, "Hubris", "Takedowns (90 s aktiv)", 20,
                "grants you {RD} \\(\\+ {RD} per stack\\) bonus attack damage",
                c -> c.add(ATTACK_DAMAGE, c.count == 0 ? 0 : c.rd(1) + c.rd(3) * c.count));
        effect(3742, "Dead Man's Plate", "volle Bewegung", 1, "granting up to {N} bonus movement speed",
                c -> c.add(MOVE_SPEED, c.n(1) * c.count));
        effect(2524, "Bandlepipes", "Fanfare aktiv", 1,
                "granting you {N} bonus movement speed.*?gain {RD}% bonus attack speed", c -> {
                    c.add(MOVE_SPEED, c.n(1) * c.count);
                    c.add(ATTACK_SPEED, c.rd(2) * c.count);
                });
        effect(3504, "Ardent Censer", "nach Heilung oder Schild", 1,
                "granting {N}% bonus attack speed and {N} bonus magic damage on-hit", c -> {
                    c.add(ATTACK_SPEED, c.n(1) * c.count);
                    c.add(ON_HIT_MAGIC, c.n(2) * c.count);
                });
        effect(6616, "Staff of Flowing Water", "nach Heilung oder Schild", 1,
                "grants you and them {N} ability power and {N} ability haste", c -> {
                    c.add(ABILITY_POWER, c.n(1) * c.count);
                    c.add(ABILITY_HASTE, c.n(2) * c.count);
                });
        effect(3124, "Guinsoo's Rageblade", "Seething-Strike-Stapel", 4, "grant {N}% bonus attack speed for",
                c -> c.add(ATTACK_SPEED, c.n(1) * c.count));
        effect(6657, "Rod of Ages", "Minuten im Besitz", 10,
                "gains {N} bonus health, {N} bonus mana, and {N} ability power", c -> {
                    c.add(HEALTH, c.n(1) * c.count);
                    c.add(MANA, c.n(2) * c.count);
                    c.add(ABILITY_POWER, c.n(3) * c.count);
                });
        int[] tears = {3070, 3004, 3003, 3119, 2526};
        String[] tearNames = {"Tear of the Goddess", "Manamune", "Archangel's Staff", "Winter's Approach",
                "Whispering Circlet"};
        for (int i = 0; i < tears.length; i++) {
            effect(tears[i], tearNames[i], "gesammeltes Mana", 360, "up to (?:a )?(?:maximum of )?{N} bonus mana",
                    c -> c.add(MANA, Math.min(c.n(1), c.count)));
        }
        effect(3084, "Heartsteel", "gesammeltes Leben", 3000, "grant you permanent bonus health",
                c -> c.add(RUNE_HEALTH, c.count));
        effect(3073, "Experimental Hexplate", "Overdrive aktiv", 1,
                "gain {RD} bonus attack speed and {RD} bonus movement speed", c -> {
                    c.add(ATTACK_SPEED, c.rd(1) * c.count);
                    c.add(MOVE_SPEED_PERCENT, c.rd(3) * c.count);
                });
        effect(3032, "Yun Tal Wildarrows", "Flurry aktiv", 1, "grants you {N}% bonus attack speed for",
                c -> c.add(ATTACK_SPEED, c.n(1) * c.count));
        effect(3078, "Trinity Force", "Quicken (nach Angriff)", 1, "grant {N} bonus movement speed",
                c -> c.add(MOVE_SPEED, c.n(1) * c.count));
        effect(3044, "Phage", "nach Angriff", 1, "grant {RD} bonus movement speed",
                c -> c.add(MOVE_SPEED, c.rd(1) * c.count));
        effect(3071, "Black Cleaver", "Fervor (nach Schaden)", 1, "grants you {RD} bonus movement speed",
                c -> c.add(MOVE_SPEED, c.rd(1) * c.count));
        effect(3142, "Youmuu's Ghostblade", "außerhalb des Kampfs", 1,
                "Gain {RD} bonus movement speed while out-of-combat", c -> c.add(MOVE_SPEED, c.rd(1) * c.count));
        effect(3142, "Youmuu's Ghostblade", "Wraith Step aktiv", 1, "Gain {RD} bonus movement speed and ghosting",
                c -> c.add(MOVE_SPEED_PERCENT, c.rd(1) * c.count));
        effect(4629, "Cosmic Drive", "nach Fähigkeitsschaden", 1, "grants you {N} bonus movement speed",
                c -> c.add(MOVE_SPEED, c.n(1) * c.count));
        effect(3095, "Stormrazor", "nach Energized-Angriff", 1, "grants you {N}% bonus movement speed",
                c -> c.add(MOVE_SPEED_PERCENT, c.n(1) * c.count));
        effect(3094, "Rapid Firecannon", "Energized-Angriff bereit", 1, "gain {N}% bonus range, capped at {N}",
                c -> c.add(ATTACK_RANGE, Math.min(c.n(2), c.range * c.n(1) / 100) * c.count));
        effect(2523, "Hexoptics C44", "nach Takedown", 1, "grants you {N} bonus attack range",
                c -> c.add(ATTACK_RANGE, c.n(1) * c.count));
        effect(6699, "Voltaic Cyclosword", "nach Energized-Angriff", 1, "grants you {RD} lethality",
                c -> c.add(LETHALITY, c.rd(1) * c.count));
        effect(3156, "Maw of Malmortius", "Lifeline ausgelöst", 1, "grants you {N}% omnivamp",
                c -> c.add(OMNIVAMP, c.n(1) * c.count));
        effect(2525, "Protoplasm Harness", "Lifeline aktiv", 1, "gain {L} bonus health.*?{N}% bonus movement speed, "
                + "and {N}% tenacity", c -> {
            c.add(RUNE_HEALTH, c.byLevel(1) * c.count);
            c.add(MOVE_SPEED_PERCENT, c.n(3) * c.count);
            c.add(TENACITY, c.n(4) * c.count);
        });
        // Laut Wiki springt der Wert auf Level 11 und 14.
        effect(3302, "Terminus", "Light-Stapel", 3, "Light hits grant {L} bonus armor", c -> {
            double each = c.level >= 14 ? c.n(2) : c.level >= 11 ? (c.n(1) + c.n(2)) / 2 : c.n(1);
            c.add(ARMOR, each * c.count);
            c.add(MAGIC_RESIST, each * c.count);
        });
        effect(3302, "Terminus", "Dark-Stapel", 3, "Dark hits grant {N}% armor penetration", c -> {
            c.add(ARMOR_PENETRATION, c.n(1) * c.count);
            c.add(MAGIC_PENETRATION_PERCENT, c.n(1) * c.count);
        });
        damages();
    }

    private static void damages() {
        // ---- Spellblade: Trinity Force und Essence Reaver rechnet AttackHits
        spellblade(3057, "Sheen", PHYSICAL, "deals {N}% base AD", (c, f, t) -> c.n(1) / 100 * baseAd(f));
        spellblade(6662, "Iceborn Gauntlet", PHYSICAL, "deals {N}% base AD", (c, f, t) -> c.n(1) / 100 * baseAd(f));
        spellblade(3877, "Bloodsong", PHYSICAL, "deals {N}% base AD", (c, f, t) -> c.n(1) / 100 * baseAd(f));
        spellblade(3100, "Lich Bane", MAGIC, "deals {N}% base AD \\(\\+ {N}% AP\\)",
                (c, f, t) -> c.n(1) / 100 * baseAd(f) + c.n(2) / 100 * f.abilityPower());
        spellblade(2510, "Dusk and Dawn", MAGIC, "deals {N}% base AD \\(\\+ {N}% AP\\)",
                (c, f, t) -> c.n(1) / 100 * baseAd(f) + c.n(2) / 100 * f.abilityPower());
        // ---- an jedem Angriff
        damage(3124, "Guinsoo's Rageblade", "je Angriff", MAGIC, "attacks deal {N} bonus magic damage",
                (c, f, t) -> c.n(1));
        damage(3091, "Wit's End", "je Angriff", MAGIC, "attacks deal {N} bonus magic damage", (c, f, t) -> c.n(1));
        damage(3115, "Nashor's Tooth", "je Angriff", MAGIC, "attacks deal {N} \\(\\+ {N}% AP\\) bonus magic",
                (c, f, t) -> c.n(1) + c.n(2) / 100 * f.abilityPower());
        damage(1043, "Recurve Bow", "je Angriff", PHYSICAL, "attacks deal {N} bonus physical damage",
                (c, f, t) -> c.n(1));
        damage(3302, "Terminus", "je Angriff", MAGIC, "deal {N} \\(\\+ {N}% bonus AD\\) \\(\\+ {N}% AP\\) bonus magic",
                (c, f, t) -> c.n(1) + c.n(2) / 100 * f.bonusAd() + c.n(3) / 100 * f.abilityPower());
        damage(3153, "Blade of the Ruined King", "je Angriff (aktuelles Leben)", PHYSICAL,
                "equal to {RD} of the target's current health",
                (c, f, t) -> c.rd(1) / 100 * health(t, HealthShare.Health.CURRENT));
        damage(3748, "Titanic Hydra", "je Angriff", PHYSICAL, "attacks on-hit deal {RD} maximum health bonus",
                (c, f, t) -> c.rd(1) / 100 * f.maxHealth());
        damage(3748, "Titanic Hydra", "Titanic Crescent", PHYSICAL, "empowers Cleave to deal {RD} maximum health",
                (c, f, t) -> c.rd(1) / 100 * f.maxHealth());
        damage(3042, "Muramana", "je Angriff", PHYSICAL, "against champions deal {N}% maximum mana",
                (c, f, t) -> c.n(1) / 100 * f.maxMana());
        damage(3042, "Muramana", "je Fähigkeit", PHYSICAL, "champion ability deals {RD} maximum mana",
                (c, f, t) -> c.rd(1) / 100 * f.maxMana());
        // ---- jeder soundsovielte oder aufgeladene Angriff
        damage(6672, "Kraken Slayer", "jeder 3. Angriff", PHYSICAL,
                "deal {N} \\+ {N}\\*\\(x-1\\) melee / {N}\\*.*?increased by 0% – {N} by", (c, f, t) -> {
                    double base = c.n(1) + c.n(2) * Math.max(0, c.level - 8);
                    double missing = t == null ? 0 : 1 - t.currentPercent() / 100;
                    return base * (c.melee ? 1 : c.n(3)) * (1 + c.n(4) / 100 * missing);
                });
        damage(3181, "Hullbreaker", "jeder 5. Angriff", PHYSICAL,
                "to deal {RD} base AD \\(\\+ {RD} maximum health\\) bonus physical",
                (c, f, t) -> c.rd(1) / 100 * baseAd(f) + c.rd(3) / 100 * f.maxHealth());
        damage(3084, "Heartsteel", "Colossal Consumption", PHYSICAL,
                "to deal {N} \\(\\+ {N}% maximum health\\)", (c, f, t) -> c.n(1) + c.n(2) / 100 * f.maxHealth());
        damage(3095, "Stormrazor", "Energized-Angriff", MAGIC, "deals {N} bonus magic damage", (c, f, t) -> c.n(1));
        damage(3094, "Rapid Firecannon", "Energized-Angriff", MAGIC, "deals {N} bonus magic damage",
                (c, f, t) -> c.n(1));
        damage(3087, "Statikk Shiv", "Energized-Angriff", MAGIC, "dealing {N} bonus magic damage",
                (c, f, t) -> c.n(1));
        damage(6699, "Voltaic Cyclosword", "Energized-Angriff", PHYSICAL, "equal to {RD} of the target's current",
                (c, f, t) -> c.rd(1) / 100 * health(t, HealthShare.Health.CURRENT));
        // ---- Fähigkeiten, Auslöser und Aktive
        damage(6655, "Luden's Echo", "Echo, Hauptziel", MAGIC, "to deal {N} \\(\\+ {N}% AP\\) bonus magic",
                (c, f, t) -> c.n(1) + c.n(2) / 100 * f.abilityPower());
        damage(3145, "Hextech Alternator", "Revved", MAGIC, "deals {N} bonus magic damage", (c, f, t) -> c.n(1));
        damage(3144, "Scout's Slingshot", "Bullseye", MAGIC, "deals {N} bonus magic damage", (c, f, t) -> c.n(1));
        damage(2508, "Fated Ashes", "Brennen gesamt", MAGIC, "for a total of {N}\\.", (c, f, t) -> c.n(1));
        damage(6653, "Liandry's Torment", "Brennen über 3 s", MAGIC,
                "take {N}% of the target's maximum health magic damage every {N} seconds over {N} seconds",
                (c, f, t) -> c.n(1) / 100 * health(t, HealthShare.Health.MAXIMUM) * Math.round(c.n(3) / c.n(2)));
        damage(4646, "Stormsurge", "Squall", MAGIC, "dealing {N} \\(\\+ {N}% AP\\) magic damage",
                (c, f, t) -> c.n(1) + c.n(2) / 100 * f.abilityPower());
        damage(3152, "Hextech Rocketbelt", "Aktive", MAGIC, "are dealt {N} \\(\\+ {N}% AP\\) magic",
                (c, f, t) -> c.n(1) + c.n(2) / 100 * f.abilityPower());
        damage(3146, "Hextech Gunblade", "Aktive", MAGIC, "dealing {L} \\(\\+ {N}% AP\\) magic",
                (c, f, t) -> c.byLevel(1) + c.n(3) / 100 * f.abilityPower());
        damage(3118, "Malignance", "Hatefog je Sekunde", MAGIC, "deals {N} \\(\\+ {N}% AP\\) magic damage every {N}",
                (c, f, t) -> (c.n(1) + c.n(2) / 100 * f.abilityPower()) / c.n(3));
        damage(3068, "Sunfire Aegis", "Immolate je Sekunde", MAGIC, "Deal {N} \\(\\+ {N}% bonus health\\) magic",
                (c, f, t) -> c.n(1) + c.n(2) / 100 * f.bonusHealth());
        damage(6664, "Hollow Radiance", "Immolate je Sekunde", MAGIC, "Deal {N} \\(\\+ {N}% bonus health\\) magic",
                (c, f, t) -> c.n(1) + c.n(2) / 100 * f.bonusHealth());
        damage(6660, "Bami's Cinder", "Immolate je Sekunde", MAGIC, "Deal {N} magic damage every second",
                (c, f, t) -> c.n(1));
        damage(2502, "Unending Despair", "Anguish", MAGIC, "equal to {N}% of your bonus health",
                (c, f, t) -> c.n(1) / 100 * f.bonusHealth());
        damage(3050, "Zeke's Convergence", "Sturm je Sekunde", MAGIC, "deals {N} magic damage every {N} seconds",
                (c, f, t) -> c.n(1) / c.n(2));
        damage(2520, "Bastionbreaker", "Fähigkeitstreffer", TRUE,
                "champion ability deals {RD} \\(\\+ {RD} per 1 lethality\\) bonus true",
                (c, f, t) -> c.rd(1) + c.rd(3) * f.bonus().get(LETHALITY));
        damage(3871, "Zaz'Zak's Realmspike", "Explosion", MAGIC,
                "dealing {N} \\(\\+ {N}% AP\\) \\(\\+ {N}% of each target's maximum health\\) magic",
                (c, f, t) -> c.n(1) + c.n(2) / 100 * f.abilityPower()
                        + c.n(3) / 100 * health(t, HealthShare.Health.MAXIMUM));
        damage(3179, "Umbral Glaive", "Angriff aus dem Verborgenen", TRUE,
                "to deal {N} \\(\\+ {N} per 1 Lethality\\) bonus true",
                (c, f, t) -> c.n(1) + c.n(2) * f.bonus().get(LETHALITY));
        for (int[] hydra : new int[][] {{3074}, {6698}, {3077}, {6631}}) {
            int id = hydra[0];
            String name = id == 3074 ? "Ravenous Hydra" : id == 6698 ? "Profane Hydra" : id == 3077 ? "Tiamat"
                    : "Stridebreaker";
            damage(id, name, "Aktive", PHYSICAL, "Deal {N}% AD physical damage to enemies",
                    (c, f, t) -> c.n(1) / 100 * f.totalAd());
            damage(id, name, "Cleave auf Nebenziele", PHYSICAL, "deal {RD}(?: AD)? ",
                    (c, f, t) -> c.rd(1) / 100 * f.totalAd());
        }
    }

    private static double baseAd(FinalStats f) {
        return f.totalAd() - f.bonusAd();
    }

    private static double health(Target target, HealthShare.Health kind) {
        return target == null ? 0 : target.health(kind);
    }

    private static Matcher match(Pattern pattern, String item) {
        Matcher m = pattern.matcher(WikiValues.itemText(item));
        return m.find() ? m : null;
    }

    private static boolean contains(List<Item> build, int id) {
        return build.stream().anyMatch(i -> i.id() == id);
    }

    /** Regler der Items im Build, deren Wiki-Text lesbar ist. */
    public static List<Control> controls(List<Item> build) {
        return EFFECTS.stream()
                .filter(e -> e.max() > 0 && contains(build, e.itemId()) && match(e.pattern(), e.item()) != null)
                .map(e -> new Control(e.key(), e.itemId(), e.item(), e.label(), e.max())).toList();
    }

    /** Werte der eingeschalteten Effekte; {@code values} je Reglerschlüssel. */
    public static StatBlock stats(List<Item> build, Map<Integer, Integer> values, int level, double attackRange) {
        boolean melee = ChampionBuildCalculator.isMelee(attackRange);
        StatBlock result = StatBlock.EMPTY;
        for (Effect e : EFFECTS) {
            int count = Math.max(0, Math.min(e.max(), values.getOrDefault(e.key(), 0)));
            if (count == 0 || !contains(build, e.itemId())) {
                continue;
            }
            Matcher m = match(e.pattern(), e.item());
            if (m != null) {
                Context c = new Context(m, count, level, melee);
                c.range = attackRange;
                c.bonusMana = BuildCalculator.totals(build).stats().get(StatType.MANA);
                e.apply().accept(c);
                result = result.plus(c.stats);
            }
        }
        return result;
    }

    /** {@code true}, wenn das Item ein Spellblade ist, das hier gerechnet wird. */
    static boolean isSpellblade(int itemId) {
        return DAMAGE.stream().anyMatch(d -> d.spellblade() && d.itemId() == itemId);
    }

    /** Das Spellblade dieses Items; leer ohne lesbaren Text. */
    static List<AttackHits.Hit> spellblade(Item item, FinalStats f) {
        return hits(DAMAGE.stream().filter(d -> d.spellblade() && d.itemId() == item.id()).toList(), f, null);
    }

    /** Schaden der Items im Build außer Spellblade, jedes Item einmal. */
    static List<AttackHits.Hit> damage(List<Item> build, FinalStats f, Target target) {
        return hits(DAMAGE.stream().filter(d -> !d.spellblade() && contains(build, d.itemId())).toList(), f, target);
    }

    private static List<AttackHits.Hit> hits(List<Damage> damage, FinalStats f, Target target) {
        List<AttackHits.Hit> hits = new ArrayList<>();
        for (Damage d : damage) {
            Matcher m = match(d.pattern(), d.item());
            if (m == null) {
                continue;
            }
            Context c = new Context(m, 1, f.level(), ChampionBuildCalculator.isMelee(f.attackRange()));
            double raw = d.amount().of(c, f, target);
            // Anteile am Leben des Ziels ergeben ohne Ziel nichts.
            if (raw > 0) {
                String label = d.spellblade() ? d.label() : d.item() + ": " + d.label();
                hits.add(new AttackHits.Hit(label, raw, d.type()));
            }
        }
        return hits;
    }
}
