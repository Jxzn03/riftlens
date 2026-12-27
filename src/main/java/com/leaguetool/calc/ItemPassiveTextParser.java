package com.leaguetool.calc;

import com.leaguetool.util.Text;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Erkennt immer aktive Item-Effekte in einer Textzeile (englisch, Wiki oder Data Dragon).
 *
 * <p>Eine Zeile muss als Ganzes einem bekannten Satzbau entsprechen. So greift bei bedingten Effekten ("After 5
 * seconds … increase …") kein Muster, und neue Items mit gewohntem Satzbau werden von selbst erkannt.
 */
public final class ItemPassiveTextParser {

    /** Erkannter Effekt ohne Item-Bezug. */
    public record Effect(StatType type, double value) {
    }

    private static final String N = "(\\d+(?:\\.\\d+)?)";
    private static final String TARGET = "(ap|ad|health|hsp|adaptive force)";
    private static final String SOURCE = "(bonus health from items|item health|bonus health|bonus mana|max mana|base ad|ms)";

    private static final Pattern PARENTHESIZED_NUMBER = Pattern.compile("\\(\\d+\\)");
    private static final Pattern FILLER = Pattern.compile("\\b(your|of|total|additional|the|an?)\\b");

    /** Satzbau einer Zeile und die Effekte, die aus seinen Gruppen folgen. */
    private record Rule(Pattern pattern, Function<Matcher, List<Effect>> effects) {
    }

    /** Die Muster schließen sich gegenseitig aus; das erste passende entscheidet. */
    private static final List<Rule> RULES = List.of(
            rule("gain (?:bonus )?" + TARGET + " equal to " + N + "% " + SOURCE,
                    m -> conversion(m.group(1), m.group(3), number(m, 2))),
            rule("gain " + N + "% " + SOURCE + " as (?:bonus )?" + TARGET,
                    m -> conversion(m.group(3), m.group(2), number(m, 1))),
            single("increases? ap by " + N + "%", StatType.ABILITY_POWER_AMP),
            rule("gain " + N + "% hsp and " + N + " ap (?:for every|per) 100% base mana regen(?:eration)?",
                    m -> List.of(new Effect(StatType.HSP_PER_100_BASE_MANA_REGEN, number(m, 1)),
                            new Effect(StatType.AP_PER_100_BASE_MANA_REGEN, number(m, 2)))),
            // Wiki: "13% melee / 10% ranged", Data Dragon: "13%/10%"
            rule("gain " + N + " \\(\\+ " + N + "%(?: melee)? ?/ ?" + N + "%(?: ranged)? bonus ad\\) ability haste",
                    m -> hasteFromAd(number(m, 1), number(m, 2), number(m, 3))),
            rule("gain " + N + " \\(\\+ " + N + "% bonus ad\\) ability haste",
                    m -> hasteFromAd(number(m, 1), number(m, 2), number(m, 2))),
            single("gain " + N + " basic ability haste", StatType.BASIC_ABILITY_HASTE),
            single("gain " + N + " ultimate (?:ability )?haste", StatType.ULTIMATE_HASTE),
            single("abilities with immobilizing effects have their cooldown reduced equivalent to " + N + " ability haste",
                    StatType.IMMOBILIZE_ABILITY_HASTE),
            single("gain " + N + " ability haste for abilities with immobilizing effects", StatType.IMMOBILIZE_ABILITY_HASTE),
            single("gain " + N + " summoner spell haste", StatType.SUMMONER_SPELL_HASTE),
            // Wiki bzw. Data Dragon ("Reduce the effectiveness of Slows by 25%.")
            single("gain " + N + "% slow resist", StatType.SLOW_RESIST),
            single("reduce effectiveness slows by " + N + "%", StatType.SLOW_RESIST),
            single("heals and shields on you are increased by " + N + "%", StatType.HEAL_RECEIVED_AMP),
            single("restore " + N + " health every 5 seconds", StatType.HEALTH_REGEN_FLAT));

    private static final Pattern HAS_DIGIT = Pattern.compile("\\d");
    private static final Pattern STARTS_LIKE_STAT = Pattern.compile("^(gain|increases?)\\b.*");
    private static final Pattern STAT_WORD = Pattern.compile("\\b(ap|ad|health|mana|armor|magic resist(ance)?|ms|ability haste"
            + "|haste|hsp|adaptive force|attack speed|critical strike chance|lethality|magic penetration|armor penetration"
            + "|omnivamp|life steal|tenacity)\\b");
    private static final Pattern CONDITION_WORD = Pattern.compile("\\b(after|when|whenever|while|if|on|upon|against|per|for \\d"
            + "|seconds?|stack\\w*|takedowns?|nearby|attack(s|ing)?|hit|kill\\w*|damag\\w*|champions?|ally|allies|enem\\w*"
            + "|level\\w*|out combat|up to|based on|every|charges?|shields?|heal\\w*|regenerat\\w*|summoner)\\b");

    private static final Map<String, StatType> CONVERSIONS = Map.of(
            "ap<bonus health", StatType.AP_PER_BONUS_HEALTH,
            "ad<bonus health", StatType.AD_PER_BONUS_HEALTH,
            "ap<bonus mana", StatType.AP_PER_BONUS_MANA,
            "ad<max mana", StatType.AD_PER_MAX_MANA,
            "health<bonus mana", StatType.HEALTH_PER_BONUS_MANA,
            "ad<base ad", StatType.AD_PER_BASE_AD,
            "hsp<bonus mana", StatType.HSP_PER_BONUS_MANA,
            "adaptive force<ms", StatType.ADAPTIVE_PER_MOVE_SPEED,
            "health<bonus health from items", StatType.ITEM_HEALTH_AMP,
            "health<item health", StatType.ITEM_HEALTH_AMP);

    private ItemPassiveTextParser() {
    }

    /** Effekte der Zeile; leer, wenn sie keinem bekannten Satzbau entspricht. */
    public static List<Effect> parse(String line) {
        String s = normalize(line);
        for (Rule rule : RULES) {
            Matcher m = rule.pattern().matcher(s);
            if (m.matches()) {
                return rule.effects().apply(m);
            }
        }
        return List.of();
    }

    /**
     * {@code true} für Zeilen, die wie ein dauerhafter Werte-Effekt aussehen, aber nicht erkannt wurden. Zeilen ohne
     * Zahl zählen nicht: In Data Dragon fehlt bei manchen Passiven der Wert, ihn liefert dann das Wiki.
     */
    public static boolean looksPermanent(String line) {
        String s = normalize(line);
        return parse(line).isEmpty() && HAS_DIGIT.matcher(s).find() && STARTS_LIKE_STAT.matcher(s).matches()
                && STAT_WORD.matcher(s).find() && !CONDITION_WORD.matcher(s).find();
    }

    private static Rule rule(String regex, Function<Matcher, List<Effect>> effects) {
        return new Rule(Pattern.compile(regex), effects);
    }

    /** Satzbau mit genau einer Zahl für genau einen Wert. */
    private static Rule single(String regex, StatType type) {
        return rule(regex, m -> List.of(new Effect(type, number(m, 1))));
    }

    private static List<Effect> hasteFromAd(double flat, double melee, double ranged) {
        return List.of(new Effect(StatType.ABILITY_HASTE, flat),
                new Effect(StatType.HASTE_PER_BONUS_AD_MELEE, melee),
                new Effect(StatType.HASTE_PER_BONUS_AD_RANGED, ranged));
    }

    private static List<Effect> conversion(String target, String source, double value) {
        StatType type = CONVERSIONS.get(target + "<" + source);
        return type == null ? List.of() : List.of(new Effect(type, value));
    }

    private static double number(Matcher m, int group) {
        return Double.parseDouble(m.group(group));
    }

    /** Einheitliche Schreibweise, damit Wiki- und Data-Dragon-Texte auf dieselben Muster passen. */
    static String normalize(String line) {
        String s = line.toLowerCase(Locale.ROOT).strip();
        s = PARENTHESIZED_NUMBER.matcher(s).replaceAll(" ");
        s = s.replace("maximum", "max").replace("attack damage", "ad").replace("ability power", "ap")
                .replace("heal and shield power", "hsp").replace("movement speed", "ms").replace("move speed", "ms")
                .replace("grants", "gain").replace("grant", "gain").replace("gains", "gain");
        s = FILLER.matcher(s).replaceAll(" ");
        s = Text.collapseSpaces(s).strip();
        return s.endsWith(".") ? s.substring(0, s.length() - 1).strip() : s;
    }
}
