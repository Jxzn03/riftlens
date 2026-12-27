package com.leaguetool.stats;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * Scaling: wie stark ein Champion auf welchem Level ist, wenn das Spiel ausgeglichen steht.
 *
 * <p>Einheit ist die Änderung der Siegchance in Prozentpunkten je Minute gegenüber einem durchschnittlichen Champion
 * derselben Rolle (0 = Durchschnitt). Summen über die Rollen eines Teams sind deshalb erlaubt, der Vergleich zweier
 * Champions auf verschiedenen Rollen nicht. Die Kurven stammen von Machine LoLing (Patch 16.18 bis 16.23), ab Level 13 zur Hälfte
 * mit Kurven aus eigenen Ranked-Spielen gemischt (gemessen an 39.481 ungesehenen Spielen, nirgends schlechter);
 * wo es dort keine gibt, aus eigenen Ranked-Spielen mit Vorwissen aus Spielverhalten, anderen Rollen des Champions und Lolalytics-Winraten.
 * Sie liegen fertig in {@code champion-scaling.json}, hier wird nichts abgerufen.
 */
public final class ChampionScaling {

    private static final String RESOURCE = "/com/leaguetool/stats/champion-scaling.json";
    /** Letzte Minute, bis zu der ein Teamvorteil angegeben wird; danach rechnet jede Rolle mit Level 18. */
    private static final int LAST_MINUTE = 40;
    /** So viele Minuten zählt der {@link #outlook Ausblick}. Gemessen: 25 sagte den Sieger am besten voraus (4 bis 40 geprüft). */
    private static final int OUTLOOK_MINUTES = 25;
    /** Ab diesem Unterschied zwischen frühen und späten Leveln gilt ein Champion nicht mehr als gleichmäßig. */
    private static final double CLEAR_TREND = 0.3;
    /** So weit muss die Mitte über beiden Enden liegen. */
    private static final double CLEAR_PEAK = 0.1;
    /** So viel darf die Mitte über dem stärkeren Ende liegen, ohne dass es seinen Vorrang verliert. */
    private static final double TOLERANCE = 0.05;

    /** In welchem Spielabschnitt ein Champion am stärksten ist. */
    public enum Peak { EARLY, MIDDLE, LATE, EVEN }

    /**
     * @param values Stärke auf Level 1 bis {@link #levels}; Level 1 bis 3 sind in der Quelle großteils hochgerechnet
     * @param own    nur aus eigenen Spielen, nicht von Machine LoLing; ab 30 Spielen, deshalb ungenauer
     */
    public record Curve(int champion, Role role, List<Double> values, Peak peak, boolean own) {
    }

    /**
     * @param levels mittleres Level je Spielminute ab Minute 0, auf jeder Rolle höchstens 18. Auch auf Top: Mit Level 19 und 20 gerechnet
     *               sagte die Siegchance ab Minute 15 messbar schlechter voraus, deshalb zeigt sie nur die Kurve.
     */
    private record RoleCurves(List<Double> levels, Map<Integer, Curve> champions, Map<Integer, Integer> games) {

        double level(double minute) {
            return between(levels, minute);
        }
    }

    private static final class Holder {
        static final ChampionScaling INSTANCE = load();
    }

    private final Map<Role, RoleCurves> roles = new EnumMap<>(Role.class);

    private ChampionScaling(JsonNode root) {
        for (Role role : Role.values()) {
            JsonNode node = root.path("roles").path(role.name());
            Map<Integer, Curve> champions = new HashMap<>();
            Map<Integer, Integer> games = new HashMap<>();
            node.path("champions").fields().forEachRemaining(e -> {
                int champion = Integer.parseInt(e.getKey());
                List<Double> values = numbers(e.getValue().path("values"));
                champions.put(champion, new Curve(champion, role, values, peak(values),
                        e.getValue().path("own").asBoolean()));
                games.put(champion, e.getValue().path("games").asInt());
            });
            roles.put(role, new RoleCurves(numbers(node.path("levels")), champions, games));
        }
    }

    /** Höchstes Level der Rolle: Toplaner können Level 20 erreichen, alle anderen 18. */
    public static int levels(Role role) {
        return role == Role.TOP ? 20 : 18;
    }

    public static ChampionScaling instance() {
        return Holder.INSTANCE;
    }

    private static ChampionScaling load() {
        try (InputStream in = ChampionScaling.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException(RESOURCE + " fehlt");
            }
            return new ChampionScaling(Json.MAPPER.readTree(in));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Leer, wenn der Champion auf dieser Rolle zu selten gespielt wird. */
    public Optional<Curve> curve(int champion, Role role) {
        return Optional.ofNullable(roles.get(role).champions().get(champion));
    }

    /** Alle Kurven eines Champions, die meistgespielte Rolle zuerst. */
    public List<Curve> curves(int champion) {
        return Arrays.stream(Role.values()).flatMap(role -> curve(champion, role).stream())
                .sorted(Comparator.comparing((Curve c) -> roles.get(c.role()).games().get(champion)).reversed()).toList();
    }

    /**
     * Vorteil der eigenen Seite in Prozentpunkten Siegchance je Minute, für jede Spielminute ab 0. Fehlende und seltene
     * Champions zählen als durchschnittlich.
     */
    public List<Double> edge(Map<Role, Integer> allies, Map<Role, Integer> enemies) {
        return IntStream.rangeClosed(0, LAST_MINUTE).mapToObj(m -> edgeAt(allies, enemies, m)).toList();
    }

    /** Summe von {@link #edge} über die nächsten Minuten ab {@code minute}: was die Picks dann noch wert sind. */
    public double outlook(Map<Role, Integer> allies, Map<Role, Integer> enemies, double minute) {
        return IntStream.range(0, OUTLOOK_MINUTES).mapToDouble(m -> edgeAt(allies, enemies, minute + m)).sum();
    }

    private double edgeAt(Map<Role, Integer> allies, Map<Role, Integer> enemies, double minute) {
        return strength(allies, minute) - strength(enemies, minute);
    }

    private double strength(Map<Role, Integer> team, double minute) {
        double sum = 0;
        for (Map.Entry<Role, Integer> pick : team.entrySet()) {
            RoleCurves role = roles.get(pick.getKey());
            Curve curve = role.champions().get(pick.getValue());
            if (curve != null) {
                sum += between(curve.values(), role.level(minute) - 1);
            }
        }
        return sum;
    }

    /** Mittel der Level 4–8, 9–13 und 14–18 im Vergleich, auch auf Top (Level 19 und 20 erreicht nur ein Teil der Spiele). */
    private static Peak peak(List<Double> values) {
        double early = mean(values, 4, 8);
        double middle = mean(values, 9, 13);
        double late = mean(values, 14, 18);
        if (late - early >= CLEAR_TREND && late >= middle - TOLERANCE) {
            return Peak.LATE;
        }
        if (early - late >= CLEAR_TREND && early >= middle - TOLERANCE) {
            return Peak.EARLY;
        }
        return middle - Math.max(early, late) >= CLEAR_PEAK ? Peak.MIDDLE : Peak.EVEN;
    }

    private static double mean(List<Double> values, int from, int to) {
        return values.subList(from - 1, to).stream().mapToDouble(Double::doubleValue).average().orElse(0);
    }

    /** Wert an einer Stelle zwischen zwei Einträgen, an den Enden der Randwert. */
    private static double between(List<Double> values, double position) {
        double at = Math.max(0, Math.min(values.size() - 1, position));
        int low = (int) at;
        int high = Math.min(values.size() - 1, low + 1);
        return values.get(low) + (at - low) * (values.get(high) - values.get(low));
    }

    private static List<Double> numbers(JsonNode array) {
        return IntStream.range(0, array.size()).mapToObj(i -> array.get(i).asDouble()).toList();
    }
}
