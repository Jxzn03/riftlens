package com.leaguetool.draft;

import com.leaguetool.data.lolalytics.LolalyticsBuild.LengthBucket;
import com.leaguetool.model.Role;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.leaguetool.draft.LaneModel.DUEL_EDGE;
import static com.leaguetool.draft.LaneModel.EVEN_LEAD;

/**
 * Spielweise für eine Lane aus Verlauf, 1 gegen 1 und Spieldauer zusammen. Eine Regel aus den Werten von
 * {@link LaneModel}, keine eigens gemessene Vorhersage.
 *
 * @param title kurze Empfehlung
 * @param text  Begründung in ganzen Sätzen
 */
public record LanePlan(String title, String text) {

    /** Ab diesem Vorteil (Prozentpunkte) zählt ein Spieldauer-Abschnitt, im Mittel aller späten ab {@link #LATE_MEAN}. */
    private static final double LATE_EDGE = 0.3;
    private static final double LATE_MEAN = 0.5;
    /** Unter diesem Wert heißt ein später Vorteil „leicht“. */
    private static final double SLIGHT = 2.5;
    /** Erste Minute (Index 2 = Minute 3), ab der der Verlauf zählt, und erster später Abschnitt (ab Minute 25). */
    private static final int FIRST_MINUTE = 2;
    private static final int FIRST_LATE = 3;
    private static final int MIN_GOLD = 100;

    /**
     * Wortwahl je Lane: Der Support farmt nicht, im 2 gegen 2 geht es um Kämpfe statt Duelle.
     *
     * @param fights was man früh sucht oder meidet
     * @param safe   sichere Spielweise
     * @param help   worauf man wartet, wenn auch das späte Spiel nicht hilft
     * @param you    Anrede mit Verb
     */
    private enum Style {
        FARMER("Duelle", "sicher farmen", "auf den Jungler warten", "bist du"),
        JUNGLE("Duelle", "sicher farmen", "nur mit dem Team kämpfen", "bist du"),
        SUPPORT("Kämpfe", "den ADC schützen", "auf den Jungler warten", "bist du"),
        DUO("Kämpfe", "sicher stehen", "auf den Jungler warten", "seid ihr");

        private final String fights;
        private final String safe;
        private final String help;
        private final String you;

        Style(String fights, String safe, String help, String you) {
            this.fights = fights;
            this.safe = safe;
            this.help = help;
            this.you = you;
        }

        static Style of(Role role) {
            return switch (role) {
                case JUNGLE -> JUNGLE;
                case UTILITY -> SUPPORT;
                case TOP, MIDDLE, BOTTOM -> FARMER;
            };
        }
    }

    /** Letzte Abschnitte mit derselben Seite vorne: Vorzeichen, Startminute, kleinster und größter Vorteil. */
    private record Late(int side, int from, double low, double high) {
    }

    /** Ein direktes Duell. */
    static LanePlan of(LaneModel.Lane lane, String enemyName) {
        return plan(Style.of(lane.role()), lane.curve(), (lane.duel()[0] + lane.duel()[1]) / 2 - 0.5, enemyName);
    }

    /**
     * Ein direktes Duell, bei dem eine andere Quelle den Gegner vorne sieht (oder umgekehrt): Der Verlauf bis Minute 14
     * zählt dann nicht, nur die Spieldauer.
     */
    static LanePlan ofOpen(LaneModel.Lane lane, String enemyName) {
        Style style = Style.of(lane.role());
        Late late = late(lane.curve().late());
        if (late.side() == 0) {
            return new LanePlan("Vorsichtig abtasten", "Früh nichts erzwingen und erst in kurzen Kämpfen prüfen, wer stärker ist.");
        }
        return late.side() > 0
                ? new LanePlan(title(0, 1), early(style, 0, 0, 1) + " " + late(style, late, enemyName))
                : new LanePlan("Nur klare Chancen nutzen", "Früh nichts erzwingen, aber klare Chancen nutzen. " + late(style, late, enemyName));
    }

    /** Die Botlane als 2 gegen 2. */
    static LanePlan ofDuo(LaneModel.Curve curve) {
        return plan(Style.DUO, curve, 0, "das Gegner-Duo");
    }

    private static LanePlan plan(Style style, LaneModel.Curve curve, double duel, String enemyName) {
        double[] total = curve.total();
        double sum = 0;
        double gold = 0;
        for (int i = FIRST_MINUTE; i < total.length; i++) {
            sum += total[i];
            double here = total[i] * curve.spread().get(i);
            gold = Math.abs(here) > Math.abs(gold) ? here : gold;
        }
        int early = side(sum / (total.length - FIRST_MINUTE), EVEN_LEAD);
        early = early == 0 ? side(duel, DUEL_EDGE) : early;
        Late late = late(curve.late());
        List<String> text = new ArrayList<>();
        text.add(early(style, early, duel, late.side()));
        if (late.side() != 0) {
            text.add(late(style, late, enemyName));
        }
        long rounded = Math.round(Math.abs(gold) / 50) * 50;
        if (early != 0 && rounded >= MIN_GOLD && Math.signum(gold) == early) {
            text.add(early < 0 ? "Ein Rückstand von rund " + rounded + " Gold ist normal und kein Grund, etwas zu erzwingen."
                    : "Ein Vorsprung von rund " + rounded + " Gold ist normal: in Türme und Objectives umsetzen.");
        }
        return new LanePlan(title(early, late.side()), String.join(" ", text));
    }

    private static int side(double value, double edge) {
        return value >= edge ? 1 : value <= -edge ? -1 : 0;
    }

    private static Late late(List<Double> lengths) {
        if (lengths.isEmpty()) {
            return new Late(0, 0, 0, 0);
        }
        int side = side(lengths.getLast(), LATE_EDGE);
        int from = lengths.size();
        double low = Double.MAX_VALUE;
        double high = 0;
        double sum = 0;
        while (side != 0 && from > FIRST_LATE && side(lengths.get(from - 1), LATE_EDGE) == side) {
            from--;
            double value = Math.abs(lengths.get(from));
            low = Math.min(low, value);
            high = Math.max(high, value);
            sum += value;
        }
        return side == 0 || sum / (lengths.size() - from) < LATE_MEAN ? new Late(0, 0, 0, 0) : new Late(side, LengthBucket.START_MINUTES.get(from), low, high);
    }

    private static String title(int early, int late) {
        if (early > 0) {
            return late < 0 ? "Früh Druck machen" : "Offensiv spielen";
        }
        if (early < 0) {
            return late > 0 ? "Sicher spielen, auf später setzen" : "Defensiv spielen, Hilfe holen";
        }
        return late > 0 ? "Ruhig spielen, auf später setzen" : late < 0 ? "Früh Chancen nutzen" : "Ausgeglichen spielen";
    }

    private static String early(Style style, int early, double duel, int late) {
        if (early < 0) {
            return "Früh keine " + style.fights + " suchen, " + style.safe + " und "
                    + (late > 0 ? "das Spiel lang werden lassen." : style.help + ".");
        }
        if (early > 0) {
            return (duel <= -DUEL_EDGE ? "Früh Druck machen, aber 1 gegen 1 meiden" : "Früh " + style.fights + " suchen und Druck machen")
                    + (late < 0 ? ", um das Spiel schnell zu entscheiden." : ".");
        }
        return late > 0 ? "Früh nichts erzwingen, " + style.safe + " und das Spiel lang werden lassen."
                : late < 0 ? "Früh nach Chancen suchen und das Spiel schnell entscheiden." : "Kein Abschnitt spricht klar für eine Seite.";
    }

    private static String late(Style style, Late late, String enemyName) {
        String low = String.format(Locale.GERMANY, "+%.1f", late.low());
        String high = String.format(Locale.GERMANY, "+%.1f", late.high());
        return "Ab etwa Minute " + late.from() + " " + (late.side() < 0 ? "ist " + enemyName : style.you) + " im Vorteil"
                + (late.high() < SLIGHT ? ", wenn auch nur leicht" : "") + " (" + (low.equals(high) ? high : low + " bis " + high) + " Punkte).";
    }
}
