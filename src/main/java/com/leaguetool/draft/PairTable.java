package com.leaguetool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.DraftPriors.Kind;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Vorwissen über Paare aus ähnlichen Champions: Hat ein Duo oder Matchup wenige Spiele, zieht {@link DraftAnalyzer} es
 * damit nicht zu „keine Besonderheit“, sondern zu dem, was vergleichbare Champions erwarten lassen.
 *
 * <p>Je Champion und Rolle stehen zehn Zahlen, je Beziehung zweier Rollen eine Gewichtstabelle; der erwartete Überschuss
 * eines Paares ist {@code Vektor · Gewichte · Vektor}. Dazu kommt je Pick eine Korrektur: Die eigene Seite eines
 * Champions zählt nur Spieler ab Emerald und überschätzt manche; wie ihn die Seiten der Gegner sehen, trifft besser zu.
 *
 * <p>Die Zahlen stammen nur aus Lolalytics (Emerald+, 30 Tage) und liegen dem Programm bei. An getrennten Ranked-Spielen
 * sagt der Draft damit Siege besser voraus. Neue Champions fehlen darin und laufen ohne Vorwissen.
 */
public final class PairTable {

    /** Rang-Bereich der Zahlen. Die Korrektur gleicht dessen Rang-Grenze aus und passt zu keinem anderen. */
    public static final String TIER = "emerald_plus";
    private static final String RESOURCE = "/com/leaguetool/draft/pair-table.json";
    private static final int ROLES = Role.values().length;

    /** @param vector leer, wenn der Pick zu selten für eine eigene Schätzung ist */
    private record Champion(double correction, double[] vector) {
    }

    private record Relation(double spread, double[][] weights) {
    }

    private static final class Holder {
        static final PairTable INSTANCE = load();
    }

    private final String patch;
    private final Map<Pick, Champion> champions = new HashMap<>();
    /** Je Art und Rollenpaar mit erster Rolle ≤ zweiter. */
    private final Relation[][][] relations = new Relation[Kind.values().length][ROLES][ROLES];

    PairTable(JsonNode root) {
        patch = root.path("patch").asText();
        for (Role role : Role.values()) {
            root.path("champions").path(role.name()).fields().forEachRemaining(e -> {
                double[] row = numbers(e.getValue());
                double[] vector = new double[row.length - 1];
                System.arraycopy(row, 1, vector, 0, vector.length);
                champions.put(new Pick(Integer.parseInt(e.getKey()), role), new Champion(row[0], vector));
            });
        }
        for (Role a : Role.values()) {
            for (Role b : Role.values()) {
                if (a.ordinal() <= b.ordinal()) {
                    relations[Kind.MATCHUP.ordinal()][a.ordinal()][b.ordinal()] = relation(root.path("matchups"), a, b);
                }
                if (a.ordinal() < b.ordinal()) {
                    relations[Kind.DUO.ordinal()][a.ordinal()][b.ordinal()] = relation(root.path("duos"), a, b);
                }
            }
        }
    }

    public static PairTable instance() {
        return Holder.INSTANCE;
    }

    private static PairTable load() {
        try (InputStream in = PairTable.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException(RESOURCE + " fehlt");
            }
            return new PairTable(Json.MAPPER.readTree(in));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Relation relation(JsonNode source, Role a, Role b) {
        JsonNode node = source.path(a.name() + "-" + b.name());
        double[][] weights = new double[node.path("weights").size()][];
        for (int i = 0; i < weights.length; i++) {
            weights[i] = numbers(node.path("weights").get(i));
        }
        double spread = node.path("spread").asDouble();
        if (weights.length == 0 || spread <= 0) {
            throw new IllegalArgumentException("Beziehung " + a + "/" + b + " fehlt in der Tabelle");
        }
        return new Relation(spread, weights);
    }

    private static double[] numbers(JsonNode array) {
        double[] values = new double[array.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = array.get(i).asDouble();
        }
        return values;
    }

    /** Patch der Lolalytics-Zahlen, aus denen die Tabelle stammt. */
    public String patch() {
        return patch;
    }

    /** Rating-Punkte, um die die eigene Seite den Pick überschätzt; 0, wenn er fehlt. */
    public double correction(Pick pick) {
        Champion champion = champions.get(pick);
        return champion == null ? 0 : champion.correction();
    }

    /**
     * Erwarteter Überschuss eines Paares in Rating-Punkten, beim Matchup aus Sicht von {@code a}; 0, wenn über einen der
     * beiden nichts bekannt ist.
     */
    public double expectedExcess(Kind kind, Pick a, Pick b) {
        if (a.role().ordinal() > b.role().ordinal()) {
            double mirrored = expectedExcess(kind, b, a);
            return kind == Kind.MATCHUP ? -mirrored : mirrored;
        }
        Champion first = champions.get(a);
        Champion second = champions.get(b);
        if (first == null || second == null || first.vector().length == 0 || second.vector().length == 0) {
            return 0;
        }
        double[][] weights = defined(kind, a.role(), b.role()).weights();
        double sum = 0;
        for (int i = 0; i < weights.length; i++) {
            double row = 0;
            for (int j = 0; j < weights[i].length; j++) {
                row += weights[i][j] * second.vector()[j];
            }
            sum += first.vector()[i] * row;
        }
        return sum;
    }

    /** Prior-Spiele, mit denen ein Paar zu seinem erwarteten Überschuss gezogen wird: aus der Streuung um das Vorwissen. */
    public double priorGames(Kind kind, Role a, Role b, double expectedWinRate) {
        return DraftPriors.priorGames(defined(kind, a, b).spread(), expectedWinRate);
    }

    private Relation defined(Kind kind, Role a, Role b) {
        Relation relation = relations[kind.ordinal()][Math.min(a.ordinal(), b.ordinal())][Math.max(a.ordinal(), b.ordinal())];
        if (relation == null) {
            throw new IllegalArgumentException("Keine Beziehung für " + kind + " " + a + "/" + b);
        }
        return relation;
    }
}
