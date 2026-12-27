package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Aphelios' Waffen: Fähigkeit der gewählten Hauptwaffe, Ultimate und Besonderheiten beim Angriff. */
public final class Aphelios {

    /** Regler der Passive: 1–5 in der Reihenfolge der Waffen, 0 = Calibrum. */
    public static final String KEY = "waffe";
    private static final String[] WEAPONS = {"Calibrum", "Severum", "Gravitum", "Infernum", "Crescendum"};
    private static final String[] Q_ANCHORS = {"fires a bolt of energy in the target direction that deals ",
            "Attacks alternate between Severum and [^,]*, each dealing ",
            "expunges all enemies with [^.]*?, dealing ", "unleashes a wave of energy[^.]*?, dealing ",
            "autonomously attacks[^.]*?, dealing "};

    private Aphelios() {
    }

    public static int weapon(int value) {
        return Math.max(1, Math.min(WEAPONS.length, value)) - 1;
    }

    /** Fähigkeiten im Kampf: Q der Hauptwaffe und das Ultimate. */
    public static List<Fight.Cast> casts(int weapon, List<WikiAbility> abilities, FinalStats f, Target target,
                                         List<Item> build, int rRank) {
        List<Fight.Cast> casts = new ArrayList<>();
        for (WikiAbility a : abilities) {
            String text = a.description().replace('\n', ' ');
            boolean q = a.slot() == AbilitySlot.Q;
            Matcher m = Pattern.compile(q ? Q_ANCHORS[weapon] : "smites the area[^.]*?, dealing ").matcher(text);
            if (!q && (a.slot() != AbilitySlot.R || rRank == 0) || !m.find()) {
                continue;
            }
            ChampionHits.Parsed parsed = ChampionHits.parse(text.substring(m.end()), a.levelTables(), f, target);
            if (parsed == null) {
                continue;
            }
            Target.Damage type = parsed.type() != null ? parsed.type() : Target.Damage.PHYSICAL;
            double damage = dealt(parsed.raw(), type, f, build, target);
            if (weapon == 0) {
                // Die Fähigkeit markiert, der nächste Angriff verbraucht die Marke; das Ultimate hat eine stärkere.
                double mark = q ? mark(abilities, f, target)
                        : formula(abilities, "Applies an empowered mark that deals ", f, target);
                damage += dealt(mark + f.totalAd(), Target.Damage.PHYSICAL, f, build, target);
            } else if (!q && weapon == 3) {
                damage += dealt(formula(abilities, "The initial blast deals ", f, target), Target.Damage.PHYSICAL, f, build,
                        target);
            }
            if (q && weapon == 1) {
                // Onslaught: 6 Angriffe, +2 je 100 % Bonus-Angriffstempo.
                damage *= 6 + Math.floor(2 * f.bonusAttackSpeed() / 100);
            } else if (q && weapon == 4) {
                // Der Geschützturm schießt 4 s lang.
                damage *= 1 + Math.floor(4 * f.attackSpeed());
            } else if (!q || weapon == 3) {
                // Ultimate und Duskwave hängen je einen Angriff an.
                damage += dealt(f.totalAd(), Target.Damage.PHYSICAL, f, build, target);
            }
            double amp = f.bonus().get(StatType.ABILITY_DAMAGE_AMP) + (q ? 0 : f.bonus().get(StatType.ULT_AMP));
            // Die Abklingzeit der Waffen wächst mit dem Level: letzte Level-Tabelle des Texts.
            List<Double> cooldowns = a.cooldownValues();
            if (cooldowns.isEmpty() && q && !a.levelTables().isEmpty()) {
                List<Double> byLevel = a.levelTables().get(a.levelTables().size() - 1);
                cooldowns = List.of(byLevel.get(Math.min(byLevel.size(), f.level()) - 1));
            }
            double cooldown = cooldowns.isEmpty() ? 0 : cooldowns.get(0) * 100 / (100 + f.abilityHaste(a.slot(), false));
            casts.add(new Fight.Cast(a.name(), damage * (1 + amp / 100), cooldown, q));
        }
        return casts;
    }

    private static double dealt(double raw, Target.Damage type, FinalStats f, List<Item> build, Target target) {
        return target == null ? raw : target.dealt(raw, type, f, build);
    }

    /** Regler der Chakrams (Crescendum). */
    public static final String CHAKRAMS = "chakrams";

    /** Besonderheiten der Hauptwaffe beim Angriff: Infernum, Crescendum (Chakrams) und die Calibrum-Marke. */
    public static AttackStyle style(int weapon, int chakrams, List<WikiAbility> abilities, FinalStats f, Target target,
                                    AttackStyle normal) {
        if (weapon == 0) {
            double mark = mark(abilities, f, target);
            return mark <= 0 ? normal : with(normal, normal.physical(), "Autoangriff: Calibrum-Marke, zusätzlich", mark);
        }
        for (WikiAbility a : abilities) {
            if (weapon == 3) {
                Matcher m = Pattern.compile("fire bolt deals (\\d+)% AD").matcher(a.description());
                if (m.find()) {
                    double physical = normal.physical() * Double.parseDouble(m.group(1)) / 100;
                    return with(normal, physical, "Autoangriff: Infernum, je Angriff", physical);
                }
            }
            if (weapon == 4 && chakrams > 0 && a.description().contains("Crescendum are empowered")
                    && !a.levelTables().isEmpty()) {
                double physical = normal.physical() * (1 + chakramBonus(a.levelTables().get(0), chakrams) / 100);
                return with(normal, physical, "Autoangriff: Crescendum mit " + chakrams + " Chakrams", physical);
            }
        }
        return normal;
    }

    private static AttackStyle with(AttackStyle normal, double physical, String label, double row) {
        return new AttackStyle(physical, normal.magic(), normal.critFactor(),
                List.of(new AttackHits.Hit(label, row, Target.Damage.PHYSICAL)));
    }

    /** Zusatzschaden in % AD; die Tabelle beginnt bei 0 Chakrams, darüber hinaus gilt der letzte Schritt. */
    static double chakramBonus(List<Double> table, int chakrams) {
        if (chakrams < table.size()) {
            return table.get(Math.max(0, chakrams));
        }
        int last = table.size() - 1;
        return table.get(last) + (table.get(last) - table.get(last - 1)) * (chakrams - last);
    }

    /** Zusatzschaden einer verbrauchten Calibrum-Marke. */
    private static double mark(List<WikiAbility> abilities, FinalStats f, Target target) {
        return formula(abilities, "consume the marks from all targets, dealing ", f, target);
    }

    private static double formula(List<WikiAbility> abilities, String anchor, FinalStats f, Target target) {
        for (WikiAbility a : abilities) {
            String text = a.description().replace('\n', ' ');
            Matcher m = Pattern.compile(anchor).matcher(text);
            if (m.find()) {
                ChampionHits.Parsed parsed = ChampionHits.parse(text.substring(m.end()), a.levelTables(), f, target);
                return parsed == null ? 0 : parsed.raw();
            }
        }
        return 0;
    }

    /** Severum heilt einen Anteil des verursachten Schadens. */
    public static List<SupportEffects.Support> healing(int weapon, List<WikiAbility> abilities, FinalStats f,
                                                       List<Item> build, AttackStyle style, Target target) {
        if (weapon != 1) {
            return List.of();
        }
        String share = "(\\d+(?:\\.\\d+)?)% – (\\d+(?:\\.\\d+)?)% \\(based on level\\)";
        Pattern pattern = Pattern.compile("heal Aphelios for " + share + " of the post-mitigation damage dealt, increased to "
                + share);
        for (WikiAbility a : abilities) {
            Matcher m = pattern.matcher(a.description().replace('\n', ' '));
            if (m.find()) {
                double step = (f.level() - 1) / 17.0;
                double auto = Double.parseDouble(m.group(1))
                        + (Double.parseDouble(m.group(2)) - Double.parseDouble(m.group(1))) * step;
                double ability = Double.parseDouble(m.group(3))
                        + (Double.parseDouble(m.group(4)) - Double.parseDouble(m.group(3))) * step;
                double power = 1 + f.healShieldPower() / 100;
                double hit = dealt(style.physical() * style.critFactor(), Target.Damage.PHYSICAL, f, build, target);
                return List.of(new SupportEffects.Support("Severum: Heilung je Angriff", auto / 100 * hit * power, false),
                        new SupportEffects.Support("Severum: Heilung in % des Fähigkeitsschadens", ability * power, false));
            }
        }
        return List.of();
    }
}
