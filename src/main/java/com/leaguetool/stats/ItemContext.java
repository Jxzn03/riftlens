package com.leaguetool.stats;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Wie Gegner und Mitspieler die Item-Käufe verschieben, mit festen Faktoren ({@code item-context.json}), geeicht an
 * Ranked-Spielen (anonyme Durchschnitte). Je Item und Champion ein Summand auf den Logit der üblichen Kaufrate.
 *
 * <p>Vorhergesagt wird, was gekauft wird, nicht, was gewinnt: Auf ungesehenen Spielen traf die Kaufrate zu, eine höhere
 * Winrate war nur bei Boots schwach angedeutet.
 */
public final class ItemContext {

    private static final String RESOURCE = "/com/leaguetool/stats/item-context.json";
    /** Ab diesem Beitrag gilt ein Champion als Grund für ein Item. */
    private static final double MIN_REASON = 0.25;
    private static final int REASONS = 3;

    /**
     * Die feststehenden Champions eines Drafts aus Sicht eines Spielers.
     *
     * @param champion Champion des Spielers
     * @param role     seine Rolle
     * @param opponent Lane-Gegner
     * @param enemies  übrige Gegner
     * @param allies   Mitspieler ohne den Spieler selbst
     */
    public record Teams(int champion, Role role, int opponent, Set<Integer> enemies, Set<Integer> allies) {

        public Teams {
            enemies = Set.copyOf(enemies);
            allies = Set.copyOf(allies);
        }
    }

    private record Effects(Map<Integer, Double> lane, Map<Integer, Double> enemy, Map<Integer, Double> ally) {
    }

    private static final class Holder {
        static final ItemContext INSTANCE = load();
    }

    private final Map<Integer, Effects> effects = new HashMap<>();
    private final Map<Integer, Integer> alias = new HashMap<>();
    private final Map<Integer, Set<Integer>> exclusive = new HashMap<>();
    private final Map<Integer, Map<Role, Set<Integer>>> situational = new HashMap<>();

    private ItemContext(JsonNode root) {
        root.path("items").fields().forEachRemaining(e -> effects.put(Integer.valueOf(e.getKey()),
                new Effects(numbers(e.getValue().path("lane")), numbers(e.getValue().path("enemy")), numbers(e.getValue().path("ally")))));
        root.path("alias").fields().forEachRemaining(e -> alias.put(Integer.valueOf(e.getKey()), e.getValue().asInt()));
        for (JsonNode pair : root.path("exclusive")) {
            exclusive.computeIfAbsent(pair.get(0).asInt(), k -> new HashSet<>()).add(pair.get(1).asInt());
            exclusive.computeIfAbsent(pair.get(1).asInt(), k -> new HashSet<>()).add(pair.get(0).asInt());
        }
        root.path("situational").fields().forEachRemaining(item -> {
            Map<Role, Set<Integer>> roles = new EnumMap<>(Role.class);
            item.getValue().fields().forEachRemaining(role -> {
                Set<Integer> champions = new HashSet<>();
                role.getValue().forEach(c -> champions.add(c.asInt()));
                roles.put(Role.valueOf(role.getKey()), champions);
            });
            situational.put(Integer.valueOf(item.getKey()), roles);
        });
    }

    /** Aus eigenen Faktoren in der Form von {@code item-context.json}. */
    public static ItemContext of(JsonNode root) {
        return new ItemContext(root);
    }

    public static ItemContext instance() {
        return Holder.INSTANCE;
    }

    private static ItemContext load() {
        try (InputStream in = ItemContext.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException(RESOURCE + " fehlt");
            }
            return new ItemContext(Json.MAPPER.readTree(in));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<Integer, Double> numbers(JsonNode node) {
        Map<Integer, Double> out = new HashMap<>();
        node.fields().forEachRemaining(e -> out.put(Integer.valueOf(e.getKey()), e.getValue().asDouble()));
        return out;
    }

    /** Verschiebung durch den Lane-Gegner. */
    public double opponentShift(int item, Teams teams) {
        Effects e = of(item);
        return e == null ? 0 : e.lane().getOrDefault(teams.opponent(), 0.0) + e.enemy().getOrDefault(teams.opponent(), 0.0);
    }

    /** Verschiebung durch die übrigen Gegner und die Mitspieler. */
    public double teamShift(int item, Teams teams) {
        Effects e = of(item);
        return e == null ? 0 : sum(e.enemy(), teams.enemies()) + sum(e.ally(), teams.allies());
    }

    /** Gegner, wegen denen das Item öfter gekauft wird, größter Beitrag zuerst; Mitspieler verschieben dafür zu wenig. */
    public List<Integer> reasons(int item, Teams teams) {
        Effects e = of(item);
        if (e == null) {
            return List.of();
        }
        Map<Integer, Double> share = new HashMap<>();
        teams.enemies().forEach(c -> share.put(c, e.enemy().getOrDefault(c, 0.0)));
        share.put(teams.opponent(), opponentShift(item, teams));
        return Stream.concat(teams.enemies().stream(), Stream.of(teams.opponent())).distinct().filter(c -> share.get(c) >= MIN_REASON)
                .sorted(Comparator.comparingDouble((Integer c) -> -share.get(c)).thenComparing(Comparator.naturalOrder()))
                .limit(REASONS).toList();
    }

    /** Ob das Item praktisch nie neben einem aus {@code taken} liegt (z. B. Mortal Reminder und Lord Dominik's Regards). */
    public boolean excluded(int item, List<Integer> taken) {
        Set<Integer> never = exclusive.getOrDefault(base(item), Set.of());
        return taken.stream().anyMatch(other -> never.contains(base(other)));
    }

    /**
     * Ob der Champion das Item auf seiner Rolle auch wirklich kauft, wenn die Gegner dafür sprechen (an Eichspielen
     * festgelegt); sonst käme z. B. Randuin's Omen gegen Gangplank bei Champions, die es nie nehmen.
     */
    public boolean situational(int item, Teams teams) {
        return situational.getOrDefault(base(item), Map.of()).getOrDefault(teams.role(), Set.of()).contains(teams.champion());
    }

    private Effects of(int item) {
        return effects.get(base(item));
    }

    private int base(int item) {
        return alias.getOrDefault(item, item);
    }

    private static double sum(Map<Integer, Double> effects, Set<Integer> champions) {
        return champions.stream().mapToDouble(c -> effects.getOrDefault(c, 0.0)).sum();
    }
}
