package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.model.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Heilung und Schilde aus Items und Runen, für sich und Verbündete, mit Heil- und Schildstärke. Die Item-Zahlen kommen
 * aus dem Item-Text des Wikis; ist er nicht mehr lesbar, fehlt die Zeile.
 */
public final class SupportEffects {

    /** @param shield Schild statt Heilung */
    public record Support(String label, double value, boolean shield) {
    }

    private interface Amount {
        double of(Matcher m, FinalStats f, boolean melee);
    }

    private record Def(int itemId, String item, String label, boolean shield, Pattern pattern, Amount amount) {
    }

    private static final String N = "(\\d+(?:\\.\\d+)?)";
    private static final List<Def> DEFS = new ArrayList<>();

    private static void def(int id, String item, String label, boolean shield, String regex, Amount amount) {
        String full = regex.replace("{L}", N + " – " + N + " \\(based on level\\)").replace("{N}", N);
        DEFS.add(new Def(id, item, label, shield, Pattern.compile(full, Pattern.CASE_INSENSITIVE), amount));
    }

    static {
        def(3190, "Locket of the Iron Solari", "Devotion, je Champion", true, "a shield for {L}",
                (m, f, melee) -> byLevel(m, 1, f));
        def(3107, "Redemption", "Intervention, je Verbündetem", false, "are healed for {L}",
                (m, f, melee) -> byLevel(m, 1, f));
        def(3222, "Mikael's Blessing", "Purify", false, "heal the target for {L}",
                (m, f, melee) -> byLevel(m, 1, f));
        def(3876, "Solstice Sleigh", "Bonus-Leben, du und ein Verbündeter", true, "and {L} bonus health",
                (m, f, melee) -> byLevel(m, 1, f));
        def(6617, "Moonstone Renewer", "Kette: Anteil deiner Heilung in %", false, "granting them {N}% of the heal",
                (m, f, melee) -> n(m, 1));
        def(6620, "Echoes of Helia", "Soul Charges, höchstens", false, "up to {L}\\. Healing",
                (m, f, melee) -> byLevel(m, 1, f));
        def(2530, "Diadem of Songs", "Heilung je Sekunde", false, "for {N}% of your maximum mana",
                (m, f, melee) -> n(m, 1) / 100 * f.maxMana());
        def(6673, "Immortal Shieldbow", "Lifeline", true, "absorbs {N} to {N} for 11 melee / {N}\\*{N} to",
                (m, f, melee) -> (n(m, 1) + (n(m, 2) - n(m, 1)) / 10 * Math.max(0, f.level() - 8))
                        * (melee ? 1 : n(m, 4)));
        def(3155, "Hexdrinker", "Lifeline, magisch", true, "absorbs {N} to {N} melee / {N} to {N} ranged",
                (m, f, melee) -> byLevel(m, melee ? 1 : 3, f));
        def(3156, "Maw of Malmortius", "Lifeline, magisch", true,
                "absorbs {N} melee / {N} ranged \\(\\+ {N}% melee / {N}% ranged bonus AD\\)",
                (m, f, melee) -> n(m, melee ? 1 : 2) + n(m, melee ? 3 : 4) / 100 * f.bonusAd());
        def(3040, "Seraph's Embrace", "Lifeline", true, "equal to {N}% maximum mana",
                (m, f, melee) -> n(m, 1) / 100 * f.maxMana());
        def(3053, "Sterak's Gage", "Lifeline", true, "equal to {N}% of bonus health",
                (m, f, melee) -> n(m, 1) / 100 * f.bonusHealth());
        def(6692, "Eclipse", "Ever Rising Moon", true,
                "shield for {N} melee / {N} ranged \\(\\+ {N}% melee / {N}% ranged bonus AD\\)",
                (m, f, melee) -> n(m, melee ? 1 : 2) + n(m, melee ? 3 : 4) / 100 * f.bonusAd());
        def(2504, "Kaenic Rookern", "Schild gegen Magie", true, "equal to {N}% of maximum health",
                (m, f, melee) -> n(m, 1) / 100 * f.maxHealth());
        def(3121, "Fimbulwinter", "Schild bei vollem Mana", true, "a {N} \\(\\+ {N}% current mana\\) shield",
                (m, f, melee) -> n(m, 1) + n(m, 2) / 100 * f.maxMana());
        def(3072, "Bloodthirster", "Schild aus Überheilung, höchstens", true, "a shield for up to {L}",
                (m, f, melee) -> byLevel(m, 1, f));
        def(6610, "Sundered Sky", "Heilung ohne fehlendes Leben", false, "heal you for {N}% melee / {N}% ranged base AD",
                (m, f, melee) -> n(m, melee ? 1 : 2) / 100 * (f.totalAd() - f.bonusAd()));
        def(6333, "Death's Dance", "Heilung nach Takedown", false, "heals you for {N}% bonus AD",
                (m, f, melee) -> n(m, 1) / 100 * f.bonusAd());
        def(2502, "Unending Despair", "Heilung, vor Resistenzen", false,
                "equal to {N}% of your bonus health to them and heal yourself equal to {N}%",
                (m, f, melee) -> n(m, 1) / 100 * f.bonusHealth() * n(m, 2) / 100);
        def(2525, "Protoplasm Harness", "Lifeline", false,
                "heal yourself for {L} \\(\\+ {N}% bonus armor\\) \\(\\+ {N}% bonus magic resistance\\)",
                (m, f, melee) -> byLevel(m, 1, f) + n(m, 3) / 100 * f.bonusArmor()
                        + n(m, 4) / 100 * f.bonusMagicResist());
        def(3083, "Warmog's Armor", "Regeneration je Sekunde (ab 2000 Bonus-Leben)", false,
                "Regenerate {N}% maximum health every {N} seconds",
                (m, f, melee) -> f.bonusHealth() < 2000 ? 0 : n(m, 1) / 100 * f.maxHealth() / n(m, 2));
        def(3137, "Cryptbloom", "Nova bei Takedown, du und Verbündete", false,
                "champions hit for {N} \\(\\+ {N}% AP\\)",
                (m, f, melee) -> n(m, 1) + n(m, 2) / 100 * f.abilityPower());
        def(3803, "Catalyst of Aeons", "Heilung je Fähigkeit", false, "heal for {L} per cast",
                (m, f, melee) -> byLevel(m, 1, f));
        def(3173, "Chainlaced Crushers", "Schild gegen Magie", true,
                "absorbs {L} \\(\\+ {N}% bonus health\\) magic",
                (m, f, melee) -> byLevel(m, 1, f) + n(m, 3) / 100 * f.bonusHealth());
        def(3174, "Armored Advance", "Schild gegen physisch", true,
                "absorbs {L} \\(\\+ {N}% bonus health\\) physical",
                (m, f, melee) -> byLevel(m, 1, f) + n(m, 3) / 100 * f.bonusHealth());
        def(3026, "Guardian Angel", "Wiederbelebung", false, "heal for {N}% of base health",
                (m, f, melee) -> n(m, 1) / 100 * (f.maxHealth() - f.bonusHealth()));
    }

    private SupportEffects() {
    }

    private static double n(Matcher m, int group) {
        return Double.parseDouble(m.group(group));
    }

    private static double byLevel(Matcher m, int group, FinalStats f) {
        return n(m, group) + (n(m, group + 1) - n(m, group)) * (f.level() - 1) / 17.0;
    }

    public static List<Support> of(List<Item> build, RunePage page, FinalStats f) {
        boolean melee = ChampionBuildCalculator.isMelee(f.attackRange());
        double power = 1 + f.healShieldPower() / 100;
        List<Support> result = new ArrayList<>();
        for (Def d : DEFS) {
            if (build.stream().noneMatch(i -> i.id() == d.itemId())) {
                continue;
            }
            Matcher m = d.pattern().matcher(WikiValues.itemText(d.item()));
            if (!m.find()) {
                continue;
            }
            // Die Moonstone-Zeile ist ein Prozentwert, keine Menge.
            double value = d.amount().of(m, f, melee) * (d.itemId() == 6617 ? 1 : power);
            if (value > 0) {
                result.add(new Support(d.item() + ": " + d.label(), value, d.shield()));
            }
        }
        double half = f.maxHealth() / 2;
        // Font of Life, Absorb Life, Triumph und Second Wind: Werte laut Wiki, Data Dragon nennt sie nicht alle.
        for (int id : page.runes()) {
            if (id == 8463) {
                result.add(new Support("Font of Life: Heilung, du und ein Verbündeter",
                        RuneEffects.byLevel(10, 50, f.level()) * (melee ? 1 : 0.7) * power, false));
            } else if (id == 9101) {
                int level = f.level();
                double heal = 1 + 0.25 * Math.min(4, level - 1) + Math.max(0, Math.min(5, level - 5))
                        + 2 * Math.max(0, level - 10);
                result.add(new Support("Absorb Life: Heilung je getötetem Gegner", heal * power, false));
            } else if (id == 9111) {
                result.add(new Support("Triumph: Heilung je Takedown (bei halbem Leben)",
                        (0.025 * f.maxHealth() + 0.05 * half) * power, false));
            } else if (id == 8444) {
                result.add(new Support("Second Wind: Heilung über 10 s (bei halbem Leben)", 0.04 * half * power, false));
            }
        }
        for (int id : page.runes()) {
            double[] p = RuneEffects.params(id);
            if (id == 8465) {
                result.add(new Support("Guardian: Schild, du und ein Verbündeter", (RuneEffects.byLevel(p[0], p[1],
                        f.level()) + p[2] / 100 * f.abilityPower() + p[3] / 100 * f.bonusHealth()) * power, true));
            } else if (id == 8214) {
                result.add(new Support("Summon Aery: Schild für Verbündete", (RuneEffects.byLevel(p[4], p[5],
                        f.level()) + p[2] * f.abilityPower() + p[3] * f.bonusAd()) * power, true));
            }
        }
        return result;
    }
}
