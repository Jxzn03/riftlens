package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.data.wiki.WikiLeveling;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stapel eines Champions, die in Fähigkeitswerten stehen (Kindred, Cho'Gath, Aurelion Sol, Mel, Nasus). Die Zahlen je
 * Stapel kommen aus dem Wiki-Text, die Anzahl wählt der Nutzer. Anteile am Leben des Ziels rechnet {@link HealthShare}.
 */
public final class ChampionStacks {

    /** @param max Obergrenze des Reglers, nicht die des Spiels */
    public record Info(String label, int max, int step) {
    }

    private record Kind(Pattern pattern, Info info) {
    }

    private static final List<Kind> KINDS = List.of(
            kind("per mark\\b", "Marken (Kindred)", 25, 1),
            kind("per Feast stack", "Feast-Stacks", 20, 1),
            kind("% Stardust", "Stardust", 2000, 25),
            kind("per Overwhelm stack", "Overwhelm-Stacks auf dem Ziel", 30, 1),
            kind("Siphoning Strike stacks", "Siphoning-Strike-Stacks", 1500, 25));

    private static final Pattern OVERWHELM = Pattern.compile("\\(\\+\\s*(\\d+(?:\\.\\d+)?)(?:\\s*–\\s*(\\d+(?:\\.\\d+)?))?"
            + "\\s*\\(\\+\\s*(\\d+(?:\\.\\d+)?)% AP\\) per Overwhelm stack");
    private static final Pattern SIPHON = Pattern.compile("100% of Siphoning Strike stacks");

    private ChampionStacks() {
    }

    private static Kind kind(String regex, String label, int max, int step) {
        return new Kind(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), new Info(label, max, step));
    }

    /** Die Stapelart, die in den Werten dieser Fähigkeiten vorkommt. */
    public static Optional<Info> of(List<WikiAbility> abilities) {
        return KINDS.stream()
                .filter(k -> abilities.stream().flatMap(a -> a.levelings().stream())
                        .anyMatch(l -> k.pattern().matcher(l.text()).find()))
                .map(Kind::info).findFirst();
    }

    /** Fester Schaden aus Stapeln je Rang (Mel R, Nasus Q); leer, wenn der Wert keinen hat. */
    public static List<Double> flat(WikiLeveling l, int ranks, FinalStats attacker, int count) {
        Matcher mel = OVERWHELM.matcher(l.text());
        boolean overwhelm = mel.find();
        if (!overwhelm && !SIPHON.matcher(l.text()).find()) {
            return List.of();
        }
        List<Double> result = new ArrayList<>();
        for (int rank = 0; rank < ranks; rank++) {
            double perStack = 1;
            if (overwhelm) {
                double first = Double.parseDouble(mel.group(1));
                double last = mel.group(2) == null ? first : Double.parseDouble(mel.group(2));
                perStack = first + (last - first) * rank / Math.max(1, ranks - 1)
                        + Double.parseDouble(mel.group(3)) / 100 * attacker.abilityPower();
            }
            result.add(perStack * count);
        }
        return result;
    }
}
