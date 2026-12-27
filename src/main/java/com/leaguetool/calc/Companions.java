package com.leaguetool.calc;

import com.leaguetool.model.Item;
import com.leaguetool.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Begleiter (Naafiri, Zyra, Yorick, Heimerdinger), Smolders Stapelschaden und die entwickelten Jungle-Begleiter.
 * Die Zahlen stehen im Wikitext der jeweiligen Seite ({@link #pages}); passt ein Text nicht mehr, fehlt die Zeile.
 */
public final class Companions {

    public static final String SMOLDER_PAGE = "Template:Data Smolder/Dragon Practice";
    public static final String SMOLDER_E_PAGE = "Template:Data Smolder/Flap, Flap, Flap";

    private static final Map<String, List<String>> CHAMPION_PAGES = Map.of(
            "Naafiri", List.of("Naafiri"), "Zyra", List.of("Zyra"), "Yorick", List.of("Yorick"),
            "Heimerdinger", List.of("Heimerdinger"), "Smolder", List.of(SMOLDER_PAGE, SMOLDER_E_PAGE));
    private static final Map<Integer, String> JUNGLE = Map.of(1101, "Scorchclaw Pup", 1102, "Gustwalker Hatchling",
            1103, "Mosstomper Seedling");

    /** Zusatzschaden je Wirkung einer Fähigkeit (Name wie im Wiki), vor Resistenzen. */
    public record Bonus(String ability, double raw, Target.Damage type) {
    }

    public record Result(List<AttackHits.Hit> hits, List<SupportEffects.Support> support, List<RuneNotes.Note> notes,
                         List<Bonus> bonus) {
    }

    private static final Pattern PET = Pattern.compile("\\{\\{Infobox/Pet\\s*\\|name\\s*=\\s*([^\\r\\n|]+)");
    private static final Pattern DAMAGE_LINE = Pattern.compile("\\|damage\\s*=([^\\r\\n]*)");
    private static final String N = "(\\d+(?:\\.\\d+)?)";
    private static final Pattern GROWTH = Pattern.compile("\\{\\{pplevel\\|" + N + "\\+\\(" + N + "/17\\)\\*\\(x-1\\)");
    private static final Pattern LEVELS = Pattern.compile("\\{\\{pplevel\\|" + N + " to " + N);
    private static final Pattern RANKS = Pattern.compile("\\{\\{ap\\|" + N + " to " + N + "(?: (\\d))?\\}\\}");
    private static final Pattern RANK_LIST = Pattern.compile("\\{\\{ap\\|(\\d+(?:\\|\\d+)+)\\}\\}");
    private static final Pattern RATIO = Pattern.compile("\\(\\+\\s*" + N + "%\\s*(?:of '''[^)]+?''' )?"
            + "(?:'''bonus''' )?(AD|AP)\\)");
    private static final Pattern BEAM = Pattern.compile("fires a beam.*?dealing ([^\\r\\n]*)");
    private static final Pattern EMBER = Pattern.compile("equal to \\{\\{as\\|" + N + "% of the target's '''maximum'''");
    private static final Pattern SHIELD = Pattern.compile("Gain a \\{\\{pp\\|" + N + " to " + N + "\\}\\} shield");
    private static final Pattern TENACITY = Pattern.compile("gain " + N + "% \\{\\{tip\\|tenacity");
    private static final Pattern GAIT = Pattern.compile("While in a brush.*?" + N + "% '''bonus'''.*?effect to "
            + "\\{\\{as\\|" + N + "%");
    private static final Pattern SMOLDER_Q = Pattern.compile("Smolder\\}\\}'': Deals[^\\r\\n]*?critical damage\\|" + N
            + " to " + N + "\\|" + N + " to " + N);
    private static final Pattern SMOLDER_W = Pattern.compile("Explosions deal[^\\r\\n]*?" + N + "% of");

    private static final Pattern SMOLDER_E = Pattern.compile("Attacks each deal[^\\r\\n]*?critical damage\\|" + N
            + " to " + N + "\\|" + N + " to " + N);
    private static final Pattern BOLTS = Pattern.compile("fires up to (\\d+) .*?\\+ 1 per (\\d+) ");
    private static final Pattern PER_HIT = Pattern.compile("Damage per Hit\\|\\{\\{ap\\|" + N + " to " + N
            + "\\}\\} \\{\\{as\\|\\(\\+ " + N + "% AD\\)");

    private Companions() {
    }

    /** Wiki-Seiten, die für diesen Champion und Build gelesen werden. */
    public static List<String> pages(String champion, List<Item> build) {
        List<String> pages = new ArrayList<>(CHAMPION_PAGES.getOrDefault(champion, List.of()));
        build.stream().map(i -> JUNGLE.get(i.id())).filter(Objects::nonNull).distinct().forEach(pages::add);
        return pages;
    }

    /**
     * @param ranks   Ränge in Q, W, E, R
     * @param passive Level-Werte der Passive (Naafiri: Anzahl der Packmates)
     * @param stacks  Smolders Dragon-Practice-Stapel
     */
    public static Result of(String champion, Map<String, String> pages, FinalStats f, int[] ranks,
                            List<Double> passive, int stacks, Target target) {
        Result result = new Result(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        String page = pages.getOrDefault(champion, "");
        switch (champion) {
            case "Naafiri" -> {
                double hit = pet(page, "Packmate", f, 0);
                add(result, "Packmate, je Angriff", hit, Target.Damage.PHYSICAL);
                if (!passive.isEmpty()) {
                    int count = passive.get(Math.min(passive.size(), f.level()) - 1).intValue();
                    add(result, "Rudel (" + count + " Packmates), je Angriffswelle", count * hit,
                            Target.Damage.PHYSICAL);
                }
            }
            case "Zyra" -> {
                add(result, "Thorn Spitter, je Angriff", pet(page, "Thorn Spitter", f, 0), Target.Damage.MAGIC);
                add(result, "Vine Lasher, je Angriff", pet(page, "Vine Lasher", f, 0), Target.Damage.MAGIC);
            }
            case "Yorick" -> {
                add(result, "Mist Walker, je Angriff", pet(page, "Mist Walker", f, 0), Target.Damage.PHYSICAL);
                if (ranks[3] > 0) {
                    add(result, "Maiden of the Mist, je Angriff", pet(page, "Maiden of the Mist", f, ranks[3]),
                            Target.Damage.MAGIC);
                }
            }
            case "Heimerdinger" -> {
                if (ranks[0] > 0) {
                    add(result, "H-28G Turret, je Schuss", pet(page, "H-28G Evolution Turret", f, ranks[0]),
                            Target.Damage.MAGIC);
                    Matcher beam = BEAM.matcher(page);
                    if (beam.find()) {
                        add(result, "H-28G Turret, je Strahl", damage(beam.group(1), f, ranks[0]), Target.Damage.MAGIC);
                    }
                }
                if (ranks[3] > 0) {
                    add(result, "H-28Q Apex Turret, je Schuss", pet(page, "H-28Q Apex Turret", f, ranks[3]),
                            Target.Damage.MAGIC);
                }
            }
            case "Smolder" -> {
                smolder(result, pages.getOrDefault(SMOLDER_PAGE, ""), f, stacks);
                flap(result, pages, f, ranks[2], stacks);
            }
            default -> {
                // nur Jungle-Begleiter
            }
        }
        jungle(result, pages, f, target);
        return result;
    }

    private static void add(Result result, String label, double raw, Target.Damage type) {
        if (raw > 0) {
            result.hits().add(new AttackHits.Hit(label, raw, type));
        }
    }

    /** Schaden eines Begleiters aus seiner Infobox; 0, wenn er nicht lesbar ist. */
    static double pet(String page, String name, FinalStats f, int rank) {
        Matcher m = PET.matcher(page);
        while (m.find()) {
            if (m.group(1).trim().equals(name)) {
                Matcher line = DAMAGE_LINE.matcher(page);
                return line.find(m.end()) ? damage(line.group(1), f, rank) : 0;
            }
        }
        return 0;
    }

    /** Grundwert nach Level oder Rang plus Anteile an zusätzlichem AD oder an AP. */
    private static double damage(String text, FinalStats f, int rank) {
        double base;
        Matcher m;
        if ((m = GROWTH.matcher(text)).find()) {
            base = n(m, 1) + n(m, 2) * StatCalculator.growthMultiplier(f.level()) / 17;
        } else if ((m = LEVELS.matcher(text)).find()) {
            base = n(m, 1) + (n(m, 2) - n(m, 1)) * (f.level() - 1) / 17.0;
        } else if (rank > 0 && (m = RANKS.matcher(text)).find()) {
            int count = m.group(3) == null ? 5 : Integer.parseInt(m.group(3));
            base = n(m, 1) + (n(m, 2) - n(m, 1)) * (Math.min(rank, count) - 1) / Math.max(1, count - 1);
        } else if (rank > 0 && (m = RANK_LIST.matcher(text)).find()) {
            String[] values = m.group(1).split("\\|");
            base = Double.parseDouble(values[Math.min(rank, values.length) - 1]);
        } else {
            return 0;
        }
        Matcher ratio = RATIO.matcher(text);
        while (ratio.find()) {
            base += n(ratio, 1) / 100 * (ratio.group(2).equals("AD") ? f.bonusAd() : f.abilityPower());
        }
        return base;
    }

    private static void smolder(Result result, String page, FinalStats f, int stacks) {
        Matcher q = SMOLDER_Q.matcher(page);
        if (q.find()) {
            bonus(result, "Super Scorcher Breath", "Q", critPercent(q, f) / 100 * stacks);
        }
        Matcher w = SMOLDER_W.matcher(page);
        if (w.find()) {
            bonus(result, "Achooo!", "W", n(w, 1) / 100 * stacks);
        }
    }

    /** Anteil, der mit der Krit-Chance wächst; der Zusatz wächst mit dem Krit-Schaden darüber hinaus. */
    private static double critPercent(Matcher m, FinalStats f) {
        double crit = Math.min(1, f.critChance() / 100);
        return n(m, 1) + (n(m, 2) - n(m, 1)) * crit + n(m, 4) * crit * f.bonus().get(StatType.CRIT_DAMAGE) / 100;
    }

    /**
     * Smolders E: Die Kampf-Rechnung zählt aus den Wirkungswerten nur ein Geschoss. Hier kommen die übrigen und der
     * Stapelschaden aller Geschosse dazu, unter der Annahme, dass alle dasselbe Ziel treffen.
     */
    private static void flap(Result result, Map<String, String> pages, FinalStats f, int rank, int stacks) {
        String page = pages.getOrDefault(SMOLDER_E_PAGE, "");
        Matcher bolts = BOLTS.matcher(page);
        Matcher hit = PER_HIT.matcher(page);
        if (rank <= 0 || !bolts.find() || !hit.find()) {
            return;
        }
        int count = Integer.parseInt(bolts.group(1)) + stacks / Integer.parseInt(bolts.group(2));
        double base = n(hit, 1) + (n(hit, 2) - n(hit, 1)) * (Math.min(rank, 5) - 1) / 4;
        double physical = base + n(hit, 3) / 100 * f.totalAd();
        Matcher m = SMOLDER_E.matcher(pages.getOrDefault(SMOLDER_PAGE, ""));
        double magic = m.find() ? critPercent(m, f) / 100 * stacks : 0;
        result.bonus().add(new Bonus("Flap, Flap, Flap", (count - 1) * physical, Target.Damage.PHYSICAL));
        if (magic > 0) {
            result.bonus().add(new Bonus("Flap, Flap, Flap", count * magic, Target.Damage.MAGIC));
            add(result, "Dragon Practice bei E, Zusatz je Geschoss", magic, Target.Damage.MAGIC);
        }
        result.notes().add(new RuneNotes.Note("E: Geschosse", String.valueOf(count),
                "in der Kampf-Rechnung treffen alle dasselbe Ziel"));
    }

    private static void bonus(Result result, String ability, String slot, double raw) {
        if (raw > 0) {
            result.bonus().add(new Bonus(ability, raw, Target.Damage.MAGIC));
            result.hits().add(new AttackHits.Hit("Dragon Practice bei " + slot + ", Zusatz", raw, Target.Damage.MAGIC));
        }
    }

    private static void jungle(Result result, Map<String, String> pages, FinalStats f, Target target) {
        Matcher ember = EMBER.matcher(pages.getOrDefault("Scorchclaw Pup", ""));
        if (ember.find()) {
            if (target != null) {
                add(result, "Scorchclaw: Brennen bei vollen Ember-Stapeln", n(ember, 1) / 100 * target.maxHealth(),
                        Target.Damage.TRUE);
            } else {
                result.notes().add(new RuneNotes.Note("Scorchclaw: Brennen bei vollen Ember-Stapeln",
                        ember.group(1) + " % vom Leben des Ziels", "über 4 s"));
            }
        }
        String moss = pages.getOrDefault("Mosstomper Seedling", "");
        Matcher shield = SHIELD.matcher(moss);
        if (shield.find()) {
            double value = n(shield, 1) + (n(shield, 2) - n(shield, 1)) * (f.level() - 1) / 17.0;
            result.support().add(new SupportEffects.Support("Mosstomper: Schild",
                    value * (1 + f.healShieldPower() / 100), true));
        }
        Matcher tenacity = TENACITY.matcher(moss);
        if (tenacity.find()) {
            result.notes().add(new RuneNotes.Note("Mosstomper: Zähigkeit und Verlangsamungsresistenz",
                    tenacity.group(1) + " %", "solange der Schild hält und 3 s danach"));
        }
        Matcher gait = GAIT.matcher(pages.getOrDefault("Gustwalker Hatchling", ""));
        if (gait.find()) {
            result.notes().add(new RuneNotes.Note("Gustwalker: Lauftempo im Gebüsch",
                    "+" + Text.num(n(gait, 1)) + " %", "nach großem Monster " + Text.num(n(gait, 2)) + " %"));
        }
    }

    private static double n(Matcher m, int group) {
        return Double.parseDouble(m.group(group));
    }
}
