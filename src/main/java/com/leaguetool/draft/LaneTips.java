package com.leaguetool.draft;

import com.leaguetool.model.Role;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static com.leaguetool.draft.LaneModel.DUEL_EDGE;
import static com.leaguetool.draft.LaneModel.DUEL_LEVELS;

/** Kurze Hinweise zu einer Lane, nur aus Zahlen, die das Modell und die Spieldaten liefern. Die Spielweise: {@link LanePlan}. */
public final class LaneTips {

    /** Ab diesem Zuwachs (in Streuungen) lohnt ein Hinweis auf den Abschnitt. */
    private static final double PHASE_EDGE = 0.06;
    /** Unterschied der Auto-Attack-Reichweite, der den Spielstil der Lane bestimmt. */
    private static final double RANGE_EDGE = 125;

    /** @param good gut für die eigene Seite (sonst eine Warnung) */
    public record Tip(boolean good, String text) {
    }

    private LaneTips() {
    }

    /**
     * @param enemyName  Name des Gegners
     * @param allyRange  Auto-Attack-Reichweite des eigenen Champions
     * @param enemyRange Auto-Attack-Reichweite des Gegners
     */
    public static List<Tip> of(LaneModel.Lane lane, String enemyName, double allyRange, double enemyRange) {
        List<Tip> tips = new ArrayList<>();
        phases(lane, enemyName, tips);
        duels(lane, enemyName, tips);
        range(lane.role(), enemyName, allyRange - enemyRange, tips);
        return List.copyOf(tips);
    }

    /** Im Jungle entscheidet die Reichweite der Autos kein Duell, dort entfällt der Hinweis. */
    private static void range(Role role, String enemyName, double range, List<Tip> tips) {
        if (role == Role.JUNGLE || Math.abs(range) < RANGE_EDGE) {
            return;
        }
        if (range > 0) {
            String when = role == Role.UTILITY ? " immer wieder treffen, ohne dich einzulassen." : " beim Last-Hitten treffen.";
            tips.add(new Tip(true, "Deine Autos reichen " + Math.round(range) + " weiter: " + enemyName + when));
        } else {
            tips.add(new Tip(false, "Die Autos von " + enemyName + " reichen " + Math.round(-range) + " weiter: Abstand halten und kurze Trades suchen."));
        }
    }

    /** Stärkster und schwächster Abschnitt nach dem Zuwachs des Vorsprungs. */
    private static void phases(LaneModel.Lane lane, String enemyName, List<Tip> tips) {
        double[] total = lane.curve().total();
        int[][] levels = {{2, 3}, {4, 5}, {6, 8}};
        double best = 0;
        double worst = 0;
        int[] bestAt = null;
        int[] worstAt = null;
        for (int[] range : levels) {
            double gain = at(total, lane, range[1] + 1) - at(total, lane, range[0]);
            if (gain > best) {
                best = gain;
                bestAt = range;
            }
            if (gain < worst) {
                worst = gain;
                worstAt = range;
            }
        }
        if (best >= PHASE_EDGE) {
            boolean ahead = at(total, lane, bestAt[1] + 1) > 0;
            tips.add(new Tip(true, "Auf Level " + bestAt[0] + "–" + bestAt[1]
                    + (ahead ? " baust du am meisten Vorsprung auf." : " holst du am meisten Rückstand auf.")));
        }
        if (worst <= -PHASE_EDGE) {
            tips.add(new Tip(false, "Auf Level " + worstAt[0] + "–" + worstAt[1] + " holt " + enemyName + " am meisten heraus: dort sicher spielen."));
        }
    }

    private static double at(double[] total, LaneModel.Lane lane, int level) {
        double minute = Math.min(total.length, Math.max(1, lane.curve().levelMinutes().get(level - 1)));
        int low = (int) minute;
        return low >= total.length ? total[total.length - 1] : total[low - 1] + (minute - low) * (total[low] - total[low - 1]);
    }

    private static void duels(LaneModel.Lane lane, String enemyName, List<Tip> tips) {
        if (Arrays.stream(lane.duel()).allMatch(d -> d >= 0.5 + DUEL_EDGE)) {
            tips.add(new Tip(true, "1 gegen 1 bist du bis Level 11 durchgehend im Vorteil."));
            return;
        }
        if (Arrays.stream(lane.duel()).allMatch(d -> d <= 0.5 - DUEL_EDGE)) {
            tips.add(new Tip(false, "1 gegen 1 ist " + enemyName + " bis Level 11 durchgehend im Vorteil: nur mit Hilfe kämpfen."));
            return;
        }
        int best = 0;
        int worst = 0;
        for (int i = 1; i < lane.duel().length; i++) {
            best = lane.duel()[i] > lane.duel()[best] ? i : best;
            worst = lane.duel()[i] < lane.duel()[worst] ? i : worst;
        }
        if (lane.duel()[best] >= 0.5 + DUEL_EDGE) {
            tips.add(new Tip(true, "1 gegen 1 gewinnst du auf Level " + DUEL_LEVELS.get(best) + " öfter (" + percent(lane.duel()[best]) + " der Kills)."));
        }
        if (lane.duel()[worst] <= 0.5 - DUEL_EDGE) {
            tips.add(new Tip(false, "Duelle auf Level " + DUEL_LEVELS.get(worst) + " meiden: " + enemyName + " holt " + percent(1 - lane.duel()[worst]) + " der Kills."));
        }
    }

    private static String percent(double share) {
        return String.format(Locale.GERMANY, "%.0f %%", share * 100);
    }
}
