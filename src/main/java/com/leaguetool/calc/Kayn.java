package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Kayn als Rhaast: Heilung durch Fähigkeiten und die geänderten Schadenswerte von Q und R aus den Wiki-Texten. */
public final class Kayn {

    /** Regler der Passive: 1 = Rhaast, 2 = Shadow Assassin. */
    public static final String KEY = "form";
    public static final int RHAAST = 1;

    private static final String N = "(\\d+(?:\\.\\d+)?)";
    private static final Pattern PASSIVE_HEAL = Pattern.compile("Rhaast heals for " + N + "% \\(\\+ " + N
            + "% per 100 bonus health\\)");
    private static final Pattern SCYTHE = Pattern.compile("deal " + N + "% AD \\(\\+ " + N + "% \\(\\+ " + N
            + "% per 100 bonus AD\\) of the target's maximum health\\)");
    private static final Pattern TRESPASS = Pattern.compile("physical damage equal to " + N + "% \\(\\+ " + N
            + "% per 100 bonus AD\\) of the target's maximum health, and also heals Rhaast for " + N + "% \\(\\+ " + N
            + "% per 100 bonus AD\\)");

    /**
     * @param casts   Fähigkeiten im Kampf mit Rhaasts Schaden bei Q und R
     * @param rows    Schadenszeilen für „Werte mit Build“
     * @param healing Heilzeilen
     */
    public record Result(List<Fight.Cast> casts, List<AttackHits.Hit> rows, List<SupportEffects.Support> healing) {
    }

    private Kayn() {
    }

    public static Result rhaast(List<WikiAbility> abilities, FinalStats f, List<Item> build, Target target,
                                List<Fight.Cast> casts) {
        List<Fight.Cast> changed = new ArrayList<>(casts);
        List<AttackHits.Hit> rows = new ArrayList<>();
        List<SupportEffects.Support> healing = new ArrayList<>();
        double power = 1 + f.healShieldPower() / 100;
        double bonusAd = f.bonusAd() / 100;
        double health = target == null ? 0 : target.maxHealth();
        for (WikiAbility a : abilities) {
            String text = a.description().replace('\n', ' ');
            Matcher m = PASSIVE_HEAL.matcher(text);
            if (a.slot() == AbilitySlot.P && m.find()) {
                double percent = (n(m, 1) + n(m, 2) * f.bonusHealth() / 100) * power;
                healing.add(new SupportEffects.Support("Rhaast: Heilung in % des Fähigkeitsschadens", percent, false));
            }
            m = SCYTHE.matcher(text);
            if (a.slot() == AbilitySlot.Q && m.find()) {
                // Zwei Treffer je Wirkung.
                double raw = 2 * (n(m, 1) / 100 * f.totalAd() + (n(m, 2) + n(m, 3) * bonusAd) / 100 * health);
                replace(changed, rows, a, raw, f, build, target);
            }
            m = TRESPASS.matcher(text);
            if (a.slot() == AbilitySlot.R && m.find() && target != null) {
                replace(changed, rows, a, (n(m, 1) + n(m, 2) * bonusAd) / 100 * health, f, build, target);
                healing.add(new SupportEffects.Support("Rhaast: Heilung durch Umbral Trespass",
                        (n(m, 3) + n(m, 4) * bonusAd) / 100 * health * power, false));
            }
        }
        return new Result(changed, rows, healing);
    }

    private static void replace(List<Fight.Cast> casts, List<AttackHits.Hit> rows, WikiAbility a, double raw,
                                FinalStats f, List<Item> build, Target target) {
        rows.add(new AttackHits.Hit("Rhaast: " + a.name(), raw, Target.Damage.PHYSICAL));
        double dealt = target == null ? raw : target.dealt(raw, Target.Damage.PHYSICAL, f, build);
        double amp = f.bonus().get(StatType.ABILITY_DAMAGE_AMP)
                + (a.slot() == AbilitySlot.R ? f.bonus().get(StatType.ULT_AMP) : 0);
        casts.replaceAll(c -> c.name().equals(a.name())
                ? new Fight.Cast(c.name(), dealt * (1 + amp / 100), c.cooldown(), c.basic()) : c);
    }

    private static double n(Matcher m, int group) {
        return Double.parseDouble(m.group(group));
    }
}
