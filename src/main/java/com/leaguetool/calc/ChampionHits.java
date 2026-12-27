package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.model.AbilitySlot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.leaguetool.calc.Target.Damage.MAGIC;
import static com.leaguetool.calc.Target.Damage.PHYSICAL;
import static com.leaguetool.calc.Target.Damage.TRUE;

/**
 * Schaden aus den Passiven der Champions. Hier steht nur, hinter welchen Worten die Formel beginnt und wie oft sie
 * wirkt; Zahlen und Schadensart kommen aus dem Wiki-Text der Passive. Ist eine Formel nicht vollständig lesbar, fehlt die
 * Zeile und die Passive wird als nicht gelesen gemeldet.
 */
public final class ChampionHits {

    /**
     * @param hits   Zeilen für „Werte mit Build“
     * @param unread Passiven, deren Formel nicht mehr lesbar ist
     */
    public record Result(List<AttackHits.Hit> hits, List<String> unread) {
        public static final Result NONE = new Result(List.of(), List.of());
    }

    private static final int ONCE = 0;
    private static final int EVERY = 1;
    private static final int PER_SECOND = -1;

    /** {@code every}: 0 = je Auslösung, 1 = je Angriff, n = jeder n. Angriff, -1 = je Sekunde. */
    private record Def(String champion, String name, int every, Pattern anchor) {
    }

    private static final List<Def> DEFS = new ArrayList<>();

    private static void def(String champion, int every, String anchor) {
        def(champion, "", every, anchor);
    }

    private static void def(String champion, String name, int every, String anchor) {
        DEFS.add(new Def(champion, name, every, Pattern.compile(anchor)));
    }

    static {
        def("Aatrox", ONCE, "deal bonus magic damage equal to ");
        def("Akali", ONCE, "gain doubled range and deal ");
        def("Akshan", "zweiter Schuss", EVERY, "fires an additional shot after a delay that deals ");
        def("Akshan", "dritter Stapel", ONCE, "consumes them all to deal them ");
        def("Ambessa", ONCE, "50% bonus attack speed, deal ");
        def("Aurora", ONCE, "consumes them all to deal bonus magic damage equal to ");
        def("Bard", "ohne Chimes", ONCE, "consume a Meep on-attack to deal ");
        def("Brand", ONCE, "the target is dealt magic damage equal to ");
        def("Braum", ONCE, "consumes them all to deal ");
        def("Briar", "Blutung je Stapel", ONCE, "The bleed deals ");
        def("Caitlyn", ONCE, "uncancellable windup and deal ");
        def("Corki", EVERY, "basic attacks deal bonus true damage equal to ");
        def("Darius", "Blutung je Stapel", ONCE, "the target is dealt ");
        def("Diana", 3, "cleave nearby enemies, dealing them ");
        def("Ekko", 3, "consumes them all to deal ");
        def("Elise", "Menschenform", EVERY, "Elise's basic attacks deal ");
        def("Fiora", "je Vital", ONCE, "deal bonus true damage equal to ");
        def("Galio", ONCE, "40% bonus attack speed and deal ");
        def("Gangplank", ONCE, "set the target on fire, dealing them ");
        def("Gwen", EVERY, "Needlework deal bonus magic damage equal to ");
        def("Hwei", ONCE, "create an explosion beneath them, dealing ");
        def("Illaoi", "Tentakelschlag", ONCE, "by Illaoi's abilities, dealing ");
        def("Irelia", "volle Stapel", EVERY, "basic attacks are empowered to deal ");
        def("JarvanIV", ONCE, "deal bonus physical damage equal to ");
        def("Jhin", "vierter Schuss", 4, "deals bonus physical damage equal to ");
        def("Kaisa", "ohne Plasma", EVERY, "or Void Seeker deal ");
        def("Kaisa", "Plasma-Explosion", 5, "consumes them all to deal additional magic damage equal to ");
        def("Katarina", "je Dolch", ONCE, "slashes around herself to deal ");
        def("Kayle", "Feuerwelle", EVERY, "wave of fire forward that deals ");
        def("Khazix", ONCE, "against an enemy champion to deal ");
        def("KSante", ONCE, "consume the mark, dealing ");
        def("Leona", ONCE, "consume the mark to deal ");
        def("Lillia", "über 3 s", ONCE, "which deals ");
        def("Locke", EVERY, "basic attacks deal ");
        def("Lucian", "zweiter Schuss", ONCE, "after 0\\.25 seconds, which deals ");
        def("Lulu", "alle drei Geschosse", ONCE, "for a total of ");
        def("Lux", ONCE, "consume the mark to deal ");
        def("MasterYi", "zweiter Schlag", 4, "the second strike dealing ");
        def("Mel", "volle Stapel", ONCE, "for a total possible damage of ");
        def("MissFortune", ONCE, "this also deals ");
        def("Mordekaiser", "Angriff", EVERY, "basic attacks are empowered to deal ");
        def("Mordekaiser", "Aura", PER_SECOND, "movement speed and deals ");
        def("Nautilus", ONCE, "basic attacks are empowered to deal ");
        def("Nocturne", ONCE, "slash in a circle, dealing ");
        def("Orianna", "erster Stapel", EVERY, "basic attacks are empowered to deal ");
        def("Ornn", ONCE, "deal bonus magic damage equal to ");
        def("Poppy", ONCE, "bonus range and dealing ");
        def("Qiyana", ONCE, "basic abilities deal ");
        def("Quinn", ONCE, "consume the mark to deal ");
        def("Renata", ONCE, "also deals bonus magic damage equal to ");
        def("Riven", "je Ladung", ONCE, "deal bonus physical damage equal to ");
        def("Samira", EVERY, "slash and explosives of Flair deal ");
        def("Sejuani", ONCE, "deal bonus magic damage equal to ");
        def("Senna", "Angriff", EVERY, "basic attacks on-hit deal ");
        def("Senna", "Mist-Marke", ONCE, "deal bonus physical damage equal to ");
        def("Seraphine", "je Note", ONCE, "each one dealing ");
        def("Sett", "rechter Schlag", ONCE, "Left Punch's attack speed, and deal ");
        def("Shaco", "von hinten", ONCE, "basic attacks are empowered to deal ");
        def("Skarner", ONCE, "take magic damage equal to ");
        def("Sylas", ONCE, "whirl his chains around him, dealing ");
        def("TahmKench", EVERY, "are empowered to deal ");
        def("Talon", "über 2 s", ONCE, "target to bleed, dealing ");
        def("Taric", ONCE, "reduce|deal (?=\\d+ – \\d+ \\(based on level\\) \\(\\+ \\d+% bonus armor)");
        def("Urgot", "je Bein", ONCE, "fire in a cone, dealing ");
        def("Velkoz", 3, "consumes them all to deal ");
        def("Vex", ONCE, "Gloom's detonation deals ");
        def("Volibear", EVERY, "basic attacks on-hit to deal ");
        def("Warwick", EVERY, "Warwick deals ");
        def("XinZhao", 3, "consumes them all to deal ");
        def("Zed", "Ziel unter 50 %", ONCE, "empowered to deal ");
        def("Ziggs", ONCE, "next basic attack to deal ");
        def("Zoe", ONCE, "become non-projectile and deal ");
        def("Zeri", "aufgeladener Angriff", ONCE, "consume all charge to deal ");
        def("Twitch", "6 Stapel", PER_SECOND, "for a maximum of ");
        def("Lissandra", "Frozen Thrall", ONCE, "they shatter to deal ");
    }

    private ChampionHits() {
    }

    public static boolean has(String champion) {
        return DEFS.stream().anyMatch(d -> d.champion().equals(champion));
    }

    public static Result of(String champion, List<WikiAbility> abilities, FinalStats f, Target target) {
        List<AttackHits.Hit> hits = new ArrayList<>();
        List<String> unread = new ArrayList<>();
        List<WikiAbility> passives = abilities.stream().filter(a -> a.slot() == AbilitySlot.P).toList();
        for (Def def : DEFS) {
            if (!def.champion().equals(champion) || passives.isEmpty()) {
                continue;
            }
            Parsed parsed = null;
            WikiAbility source = passives.get(0);
            for (WikiAbility a : passives) {
                String text = a.description().replace('\n', ' ');
                Matcher m = def.anchor().matcher(text);
                if (m.find()) {
                    source = a;
                    parsed = parse(text.substring(m.end()), a.levelTables(), f, target);
                    // „magic damage equal to …“ nennt die Art vor der Formel.
                    Matcher before = BEFORE.matcher(text.substring(0, m.end()));
                    if (parsed != null && before.find()) {
                        parsed = new Parsed(parsed.raw(), damage(before.group(1)));
                    }
                    break;
                }
            }
            if (parsed == null) {
                unread.add(source.name());
            } else if (parsed.raw() > 0) {
                String extra = switch (def.every()) {
                    case ONCE -> "";
                    case EVERY -> "je Angriff";
                    case PER_SECOND -> "je Sekunde";
                    default -> "jeder " + def.every() + ". Angriff";
                };
                String detail = def.name().isEmpty() ? extra : extra.isEmpty() ? def.name() : def.name() + ", " + extra;
                Target.Damage type = parsed.type() != null ? parsed.type()
                        : source.damageType() != null && source.damageType().toLowerCase(Locale.ROOT).contains("magic")
                        ? MAGIC : PHYSICAL;
                hits.add(new AttackHits.Hit(source.name() + (detail.isEmpty() ? "" : ": " + detail), parsed.raw(), type));
            }
        }
        return new Result(hits, unread);
    }

    record Parsed(double raw, Target.Damage type) {
    }

    private static final String NUMBER = "(\\d+(?:\\.\\d+)?)";
    /** Grundwert: Zahl, optional mit Level-Verlauf in den Schreibweisen des Wikis. */
    private static final Pattern BASE = Pattern.compile("^" + NUMBER + "(%)?"
            + "((?=\\+[\\d.]| (?:–|to|for) )(?:[^(]|\\(x-1\\))*?\\(based on level\\))?");
    /** „(+ 0 to 80) AD“: wächst mit der Krit-Chance (Caitlyn). */
    private static final Pattern CRIT_TERM = Pattern.compile("^ ?\\(\\+ 0 to " + NUMBER + "\\)");
    private static final Pattern TERM = Pattern.compile("^ ?\\(\\+ " + NUMBER + "(%)?(?: – " + NUMBER
            + "%?)?(?: \\(based on level\\))?(?: ([^()]*(?:\\([^()]*\\))?[^()]*))?\\)");
    private static final Pattern UNIT = Pattern.compile("^ ?(bonus AD|AD|AP|of (?:the )?(?:target's|their) "
            + "(maximum|current|missing) health)");
    private static final Pattern BEFORE = Pattern.compile("(physical|magic|true) damage equal to $");
    private static final Pattern TYPE = Pattern.compile("(physical|magic|true) damage");

    /** Formel am Anfang von {@code text}; {@code null}, wenn ein Teil davon unbekannt ist. */
    static Parsed parse(String text, List<List<Double>> tables, FinalStats f, Target target) {
        Matcher base = BASE.matcher(text);
        if (!base.find()) {
            return null;
        }
        double first = Double.parseDouble(base.group(1));
        boolean percent = base.group(2) != null || (base.group(3) != null && base.group(3).contains("%"));
        // „16+4*x“: Level 1 ist schon einen Schritt weiter als die erste Zahl.
        Matcher step = Pattern.compile("^\\+" + NUMBER + "\\*x").matcher(base.group(3) == null ? "" : base.group(3));
        if (step.find()) {
            first += Double.parseDouble(step.group(1));
        }
        double value = base.group(3) == null ? first : atLevel(first, base.group(3), tables, f.level());
        if (Double.isNaN(value)) {
            return null;
        }
        String rest = text.substring(base.end());
        if (rest.startsWith("%")) {
            percent = true;
            rest = rest.substring(1);
        }
        // Einheit direkt am Grundwert („50% AD“, „8% of the target's current health“)
        Matcher unit = UNIT.matcher(rest);
        String of = null;
        if (percent && unit.find()) {
            of = unit.group(1);
            rest = rest.substring(unit.end());
        }
        double terms = 0;
        double percentTerms = 0;
        Matcher crit = CRIT_TERM.matcher(rest);
        if (percent && crit.find()) {
            percentTerms += Double.parseDouble(crit.group(1)) * f.critChance() / 100;
            rest = rest.substring(crit.end());
        }
        Matcher term = TERM.matcher(rest);
        while (term.find()) {
            double amount = Double.parseDouble(term.group(1));
            if (term.group(3) != null) {
                double byTable = atLevel(amount, " – " + term.group(3) + " (based on level)", tables, f.level());
                amount = byTable;
            }
            String stat = term.group(4) == null ? "" : term.group(4).strip();
            boolean isPercent = term.group(2) != null || term.group(3) != null && term.group().contains("%");
            if (isPercent && stat.startsWith("per 100 ")) {
                Double per = stat(stat.substring(8), f);
                if (per == null) {
                    return null;
                }
                percentTerms += amount * per / 100;
            } else if (isPercent && stat.equals("AP per 100 bonus health")) {
                terms += amount / 100 * f.abilityPower() * f.bonusHealth() / 100;
            } else if (!isPercent && stat.startsWith("per ") && stat.contains("Chimes")) {
                terms += 0;
            } else if (isPercent && stat.matches("of (?:the )?target's maximum health")) {
                terms += amount / 100 * health(target, HealthShare.Health.MAXIMUM);
            } else if (isPercent) {
                Double of100 = stat(stat, f);
                if (of100 == null) {
                    return null;
                }
                terms += amount / 100 * of100;
            } else {
                return null;
            }
            rest = rest.substring(term.end());
            term = TERM.matcher(rest);
        }
        if (rest.startsWith(" (+") || rest.startsWith("(+") || rest.startsWith(" to ") || rest.startsWith(" –")) {
            return null;
        }
        value += percentTerms;
        // „5 % (+ …) of the target's maximum health“: die Einheit kann erst hinter den Zusätzen stehen.
        unit = UNIT.matcher(rest);
        if (percent && of == null && unit.find()) {
            of = unit.group(1);
        }
        double raw;
        if (!percent) {
            raw = value + terms;
        } else if (of == null) {
            return null;
        } else if (of.startsWith("of ")) {
            HealthShare.Health kind = of.contains("maximum") ? HealthShare.Health.MAXIMUM
                    : of.contains("current") ? HealthShare.Health.CURRENT : HealthShare.Health.MISSING;
            raw = value / 100 * health(target, kind) + terms;
        } else {
            raw = value / 100 * stat(of, f) + terms;
        }
        Matcher type = TYPE.matcher(rest);
        return new Parsed(raw, type.find() ? damage(type.group(1)) : null);
    }

    private static Target.Damage damage(String word) {
        return switch (word.toLowerCase(Locale.ROOT)) {
            case "magic" -> MAGIC;
            case "true" -> TRUE;
            default -> PHYSICAL;
        };
    }

    /** Level-Tabelle mit passendem ersten Wert; sonst linear zwischen „A – B“. */
    private static double atLevel(double first, String progression, List<List<Double>> tables, int level) {
        for (List<Double> table : tables) {
            if (table.size() >= level && Math.abs(table.get(0) - first) < 0.01) {
                return table.get(level - 1);
            }
        }
        Matcher linear = Pattern.compile("^%? – " + NUMBER + "%? \\(based on level\\)$").matcher(progression);
        return linear.find() ? first + (Double.parseDouble(linear.group(1)) - first) * (level - 1) / 17.0 : Double.NaN;
    }

    private static Double stat(String name, FinalStats f) {
        return switch (name) {
            case "AD" -> f.totalAd();
            case "bonus AD" -> f.bonusAd();
            case "AP" -> f.abilityPower();
            case "bonus health", "of his bonus health" -> f.bonusHealth();
            case "bonus armor" -> f.bonusArmor();
            case "bonus magic resistance" -> f.bonusMagicResist();
            default -> null;
        };
    }

    private static double health(Target target, HealthShare.Health kind) {
        return target == null ? 0 : target.health(kind);
    }
}
