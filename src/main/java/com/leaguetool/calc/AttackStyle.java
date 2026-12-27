package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.model.AbilitySlot;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Champions, deren normaler Angriff anders rechnet. Ergibt den Schaden eines Angriffs ohne Krit und, was beim Krit
 * dazukommt; die Zahlen stehen in der Wiki-Passive. Ist sie nicht lesbar, gilt der normale Angriff.
 *
 * @param physical   physischer Anteil je Angriff ohne Krit
 * @param magic      magischer Anteil je Angriff
 * @param critFactor mittlerer Faktor durch Krits auf den physischen Anteil (1 = ohne Krit)
 * @param rows       zusätzliche Zeilen für „Werte mit Build“
 */
public record AttackStyle(double physical, double magic, double critFactor, List<AttackHits.Hit> rows) {

    private static final String N = "(\\d+(?:\\.\\d+)?)";

    public static AttackStyle of(String champion, List<WikiAbility> abilities, FinalStats f, Target target) {
        double critChance = f.critChance() / 100;
        // Yasuo und Yone machen mit Krits nur einen Teil des üblichen Schadens (Wiki: crit_mod).
        double critDamage = (2 + f.bonus().get(StatType.CRIT_DAMAGE) / 100) * WikiValues.critMod(champion);
        double factor = 1 + critChance * (critDamage - 1);
        double ad = f.totalAd();
        AttackStyle normal = new AttackStyle(ad, 0, factor, List.of());
        WikiAbility passive = abilities.stream().filter(a -> a.slot() == AbilitySlot.P).findFirst().orElse(null);
        if (passive == null) {
            return normal;
        }
        String text = passive.description().replace('\n', ' ');
        return switch (champion) {
            case "Graves" -> graves(passive, text, ad, factor, f.level(), normal);
            case "Yone" -> {
                Matcher m = Pattern.compile("deal " + N + "% AD physical damage and " + N + "% AD magic damage")
                        .matcher(text);
                // Jeder zweite Angriff führt das Azakana-Schwert.
                yield m.find() ? row(new AttackStyle(ad * (1 + Double.parseDouble(m.group(1)) / 100) / 2,
                        ad * Double.parseDouble(m.group(2)) / 200, factor, List.of()),
                        "Stahl und Azakana im Wechsel, je Angriff") : normal;
            }
            case "Yunara" -> {
                Matcher m = Pattern.compile("deal " + N + "% \\(\\+ " + N + "% per 100 AP\\)").matcher(text);
                if (!m.find()) {
                    yield normal;
                }
                double share = (Double.parseDouble(m.group(1))
                        + Double.parseDouble(m.group(2)) * f.abilityPower() / 100) / 100;
                double extra = critChance * ad * critDamage * share;
                yield new AttackStyle(ad, extra, factor, extra > 0 ? List.of(new AttackHits.Hit(
                        passive.name() + ": Krit-Magieschaden im Schnitt", extra, Target.Damage.MAGIC)) : List.of());
            }
            case "Zeri" -> {
                Matcher m = Pattern.compile("zaps the target, dealing \\S+ \\(\\+ " + N + "% AP\\) magic damage")
                        .matcher(text);
                List<Double> table = passive.levelTables().isEmpty() ? List.of() : passive.levelTables().get(0);
                if (!m.find() || table.size() < f.level()) {
                    yield normal;
                }
                double zap = table.get(f.level() - 1) + Double.parseDouble(m.group(1)) / 100 * f.abilityPower();
                yield row(new AttackStyle(0, zap, 1, List.of()), "Grundangriff, je Angriff");
            }
            default -> normal;
        };
    }

    private static AttackStyle graves(WikiAbility passive, String text, double ad, double factor, int level,
                                      AttackStyle normal) {
        Matcher extra = Pattern.compile("\\*(0\\.\\d+)% AD").matcher(text);
        List<List<Double>> tables = passive.levelTables();
        if (!extra.find() || tables.isEmpty() || tables.get(0).size() < level) {
            return normal;
        }
        double pellet = tables.get(0).get(level - 1);
        // Plausibel ist rund 70 bis 100 % AD für die erste Kugel.
        if (pellet < 50 || pellet > 150) {
            return normal;
        }
        double all = ad * pellet / 100 * (1 + 3 * Double.parseDouble(extra.group(1)));
        return row(new AttackStyle(all, 0, factor, List.of()), "Schrot mit allen vier Kugeln, je Angriff");
    }

    private static AttackStyle row(AttackStyle style, String label) {
        List<AttackHits.Hit> rows = new ArrayList<>();
        if (style.physical() > 0) {
            rows.add(new AttackHits.Hit("Autoangriff: " + label + (style.magic() > 0 ? " (physisch)" : ""),
                    style.physical(), Target.Damage.PHYSICAL));
        }
        if (style.magic() > 0) {
            rows.add(new AttackHits.Hit("Autoangriff: " + label + (style.physical() > 0 ? " (magisch)" : ""),
                    style.magic(), Target.Damage.MAGIC));
        }
        return new AttackStyle(style.physical(), style.magic(), style.critFactor(), rows);
    }
}
