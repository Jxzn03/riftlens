package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.model.Item;
import com.leaguetool.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Item-Effekte, die weder ein Champion-Wert noch eigener Schaden, Schild oder Heilung sind (Schadensminderung,
 * Verlangsamungen, Rückschaden, Nebenziele). Die Zahlen kommen aus den Wiki-Texten und ziehen mit dem Patch nach.
 */
public final class ItemNotes {

    private interface Value {
        RuneNotes.Note of(Matcher m, FinalStats f, boolean melee);
    }

    private record Def(int itemId, String item, Pattern pattern, Value value) {
    }

    private static final String N = "(\\d+(?:\\.\\d+)?)";
    private static final List<Def> DEFS = new ArrayList<>();

    private static void def(int id, String item, String regex, Value value) {
        String full = regex.replace("{L}", N + " – " + N + " \\(based on level\\)")
                .replace("{RD}", N + "% melee / " + N + "% ranged").replace("{N}", N);
        DEFS.add(new Def(id, item, Pattern.compile(full, Pattern.CASE_INSENSITIVE), value));
    }

    static {
        def(3075, "Thornmail", "deal {N} \\(\\+ {N}% bonus armor\\) magic", (m, f, melee) -> note(
                "Thornmail: Rückschaden je erlittenem Angriff", num(n(m, 1) + n(m, 2) / 100 * f.bonusArmor()) + " magisch",
                "vor Resistenzen"));
        def(3076, "Bramble Vest", "deal {N} magic damage to the attacker", (m, f, melee) -> note(
                "Bramble Vest: Rückschaden je erlittenem Angriff", num(n(m, 1)) + " magisch", "vor Resistenzen"));
        def(3085, "Runaan's Hurricane", "up to {N} enemies.*?each dealing {N}% AD", (m, f, melee) -> note(
                "Runaan's Hurricane: Bolzen auf Nebenziele", num(n(m, 2) / 100 * f.totalAd()) + " physisch",
                "bis " + num(n(m, 1)) + " Ziele"));
        def(3109, "Knight's Vow", "redirect {N}%.*?heal for {N}%", (m, f, melee) -> note(
                "Knight's Vow: Schaden vom Verbündeten übernommen", num(n(m, 1)) + " %",
                "Heilung " + num(n(m, 2)) + " % seines Schadens"));
        def(3082, "Warden's Mail", "reduced by {N}, with a maximum of {N}%", (m, f, melee) -> note(
                "Warden's Mail: weniger Schaden je Angriff", num(n(m, 1)), "höchstens " + num(n(m, 2)) + " %"));
        def(3143, "Randuin's Omen", "critical strikes by {N}%", (m, f, melee) -> note(
                "Randuin's Omen: weniger Schaden durch Krits", num(n(m, 1)) + " %", ""));
        def(3110, "Frozen Heart", "within {N} units by {N}%", (m, f, melee) -> note(
                "Frozen Heart: Angriffstempo der Gegner", "-" + num(n(m, 2)) + " %", "in " + num(n(m, 1)) + " Reichweite"));
        def(6676, "The Collector", "below {N}%", (m, f, melee) -> note(
                "The Collector: Hinrichtung", "unter " + num(n(m, 1)) + " % Leben", ""));
        def(6695, "Serpent's Fang", "duration by {RD}", (m, f, melee) -> note(
                "Serpent's Fang: Schilde des Ziels", "-" + num(melee ? n(m, 1) : n(m, 2)) + " %", ""));
        def(6696, "Axiom Arc", "refunds {N}% \\(\\+ {N}% per 1 Lethality\\)", (m, f, melee) -> note(
                "Axiom Arc: Ultimate-Abklingzeit zurück",
                num(n(m, 1) + n(m, 2) * f.bonus().get(StatType.LETHALITY)) + " %", "bei Takedown"));
        def(2065, "Shurelya's Battlesong", "{N}% bonus movement speed for {N} seconds", (m, f, melee) -> note(
                "Shurelya's Battlesong: Lauftempo für Verbündete", "+" + num(n(m, 1)) + " %", num(n(m, 2)) + " s"));
        def(3139, "Mercurial Scimitar", "grants {N}% bonus total movement speed", (m, f, melee) -> note(
                "Mercurial Scimitar: Lauftempo nach der Aktiven", "+" + num(n(m, 1)) + " %", "löst Kontrolleffekte"));
        def(3869, "Celestial Opposition", "champion damage by {RD}", (m, f, melee) -> note(
                "Celestial Opposition: weniger Champion-Schaden", num(melee ? n(m, 1) : n(m, 2)) + " %", "2 s"));
        def(6694, "Serylda's Grudge", "slows them by {N}%", (m, f, melee) -> note(
                "Serylda's Grudge: Verlangsamung", num(n(m, 1)) + " %", "Ziel unter halbem Leben"));
        def(3116, "Rylai's Crystal Scepter", "slows enemies hit by {N}%", (m, f, melee) -> note(
                "Rylai's Crystal Scepter: Verlangsamung", num(n(m, 1)) + " %", "bei Fähigkeitsschaden"));
        def(3802, "Lost Chapter", "restores {N}% of maximum mana", (m, f, melee) -> note(
                "Lost Chapter: Mana je Levelaufstieg", num(n(m, 1) / 100 * f.maxMana()), ""));
        def(3870, "Dream Maker", "by {L} and the Purple Bubble grants them {L} bonus magic", (m, f, melee) -> {
            double step = (f.level() - 1) / 17.0;
            return note("Dream Maker: Verbündeter, Schutz und Zusatzschaden",
                    num(n(m, 1) + (n(m, 2) - n(m, 1)) * step) + " / " + num(n(m, 3) + (n(m, 4) - n(m, 3)) * step),
                    "alle 8 s");
        });
        for (String[] stasis : new String[][] {{"3157", "Zhonya's Hourglass"}, {"2420", "Seeker's Armguard"}}) {
            def(Integer.parseInt(stasis[0]), stasis[1], "stasis for {N} seconds", (m, f, melee) -> note(
                    stasis[1] + ": Stasis", num(n(m, 1)) + " s", ""));
        }
        for (String[] shield : new String[][] {{"3102", "Banshee's Veil"}, {"3814", "Edge of Night"},
                {"4632", "Verdant Barrier"}}) {
            def(Integer.parseInt(shield[0]), shield[1], "\\({N} second cooldown", (m, f, melee) -> note(
                    shield[1] + ": Zauberschild", "1 Fähigkeit", "alle " + num(n(m, 1)) + " s"));
        }
        for (String[] wounds : new String[][] {{"3123", "Executioner's Calling"}, {"3916", "Oblivion Orb"},
                {"3165", "Morellonomicon"}, {"3033", "Mortal Reminder"}, {"6609", "Chempunk Chainsword"}}) {
            def(Integer.parseInt(wounds[0]), wounds[1], "Grievous Wounds for {N} seconds", (m, f, melee) -> note(
                    wounds[1] + ": Grievous Wounds", "-40 % Heilung", num(n(m, 1)) + " s"));
        }
    }

    private ItemNotes() {
    }

    /** Zeilen zu den Items im Build; ohne lesbaren Wiki-Text fehlt die Zeile. */
    public static List<RuneNotes.Note> of(List<Item> build, FinalStats f) {
        boolean melee = ChampionBuildCalculator.isMelee(f.attackRange());
        List<RuneNotes.Note> notes = new ArrayList<>();
        for (Def d : DEFS) {
            if (build.stream().noneMatch(i -> i.id() == d.itemId())) {
                continue;
            }
            Matcher m = d.pattern().matcher(WikiValues.itemText(d.item()));
            if (m.find()) {
                notes.add(d.value().of(m, f, melee));
            }
        }
        return notes;
    }

    /** Zahl {@code group} aus dem Text eines Items im Build; 0 ohne das Item oder ohne lesbaren Text. */
    public static double number(List<Item> build, int itemId, int group) {
        for (Def d : DEFS) {
            if (d.itemId() == itemId && build.stream().anyMatch(i -> i.id() == itemId)) {
                Matcher m = d.pattern().matcher(WikiValues.itemText(d.item()));
                return m.find() ? n(m, group) : 0;
            }
        }
        return 0;
    }

    private static RuneNotes.Note note(String label, String value, String condition) {
        return new RuneNotes.Note(label, value, condition);
    }

    private static double n(Matcher m, int group) {
        return Double.parseDouble(m.group(group));
    }

    private static String num(double v) {
        return v == Math.rint(v) ? Text.num(v) : Text.num(v, 1);
    }
}
