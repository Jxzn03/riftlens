package com.leaguetool.draft;

import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Ein Draft vom Brett: zwei Teams mit festen Rollen und die Bans. Grundlage von Draft-Archiv und Fearless-Serien.
 *
 * @param shownRoles Champion → Rolle, die das Brett beim Speichern automatisch zeigte; nur für Champions ohne feste
 *                   Rolle und nur zum Ordnen Top bis Support ({@link RoleOrder})
 */
public record Draft(List<Slot> ally, List<Slot> enemy, List<Integer> bans, Map<Integer, Role> shownRoles) {

    public static final int TEAM_SIZE = 5;
    public static final int MAX_BANS = 10;

    public Draft {
        ally = List.copyOf(ally);
        enemy = List.copyOf(enemy);
        bans = List.copyOf(bans);
        shownRoles = openShown(ally, enemy, shownRoles);
    }

    /** Ein Draft ohne angezeigte Auto-Rollen. */
    public Draft(List<Slot> ally, List<Slot> enemy, List<Integer> bans) {
        this(ally, enemy, bans, Map.of());
    }

    /** Dieser Draft mit den angezeigten Auto-Rollen {@code shown}; die bisherigen entfallen. */
    public Draft withShownRoles(Map<Integer, Role> shown) {
        return new Draft(ally, enemy, bans, shown);
    }

    /** Ob Teams (samt festen Rollen und Reihenfolge) und Bans gleich sind; angezeigte Auto-Rollen zählen nicht. */
    boolean sameBoard(Draft other) {
        return ally.equals(other.ally) && enemy.equals(other.enemy) && bans.equals(other.bans);
    }

    /** Nur die angezeigten Auto-Rollen von Champions, die keine feste Rolle haben. */
    private static Map<Integer, Role> openShown(List<Slot> ally, List<Slot> enemy, Map<Integer, Role> shown) {
        if (shown == null || shown.isEmpty()) {
            return Map.of();
        }
        Map<Integer, Role> open = new HashMap<>();
        Stream.concat(ally.stream(), enemy.stream())
                .filter(slot -> slot.forcedRole() == null && shown.get(slot.champion()) != null)
                .forEach(slot -> open.put(slot.champion(), shown.get(slot.champion())));
        return Map.copyOf(open);
    }

    public boolean complete() {
        return ally.size() == TEAM_SIZE && enemy.size() == TEAM_SIZE;
    }

    /**
     * Wie viele Champions ausgetauscht werden müssen, um aus diesem Draft {@code other} zu machen. Rollen, Reihenfolge
     * und Bans zählen nicht; ein Draft mit vertauschten Seiten gilt als derselbe.
     */
    public int changes(Draft other) {
        int direct = missing(ally, other.ally) + missing(enemy, other.enemy);
        int swapped = missing(ally, other.enemy) + missing(enemy, other.ally);
        return Math.min(direct, swapped);
    }

    /** Ob {@code other} dieselben zehn Champions hat (auch mit vertauschten Seiten). */
    public boolean sameChampions(Draft other) {
        return changes(other) == 0;
    }

    private static int missing(List<Slot> from, List<Slot> to) {
        Set<Integer> champions = new HashSet<>();
        from.forEach(slot -> champions.add(slot.champion()));
        return (int) to.stream().filter(slot -> !champions.contains(slot.champion())).count();
    }

    /** Ob „Dein Team“ in beiden Drafts dieselben Champions hat. */
    boolean sameSides(Draft other) {
        return ally.size() == other.ally.size() && missing(ally, other.ally) == 0;
    }

    /** Dieser Draft mit den Seiten in der Ausrichtung von {@code stored} (dieselben zehn Champions). */
    private Draft alignedTo(Draft stored) {
        return stored.sameSides(this) ? this : new Draft(enemy, ally, bans, shownRoles);
    }

    /**
     * Dieser Draft mit den festen Rollen und der Reihenfolge von {@code changed}, auch wenn dort die Seiten vertauscht
     * sind; leer, wenn {@code changed} andere Champions hat.
     */
    Optional<Draft> withRolesOf(Draft changed) {
        if (!sameChampions(changed)) {
            return Optional.empty();
        }
        Draft aligned = changed.alignedTo(this);
        return Optional.of(withRoles(aligned.ally, aligned.enemy));
    }

    /**
     * Dieser Draft mit den festen Rollen von {@code newAlly}/{@code newEnemy}. Erlaubt ist nur ein Wechsel der Rollen: Jede
     * Seite muss genau dieselben Champions haben (keine vertauschten Seiten); die Reihenfolge kommt aus den neuen Teams.
     *
     * @throws IllegalArgumentException wenn sich Champions unterscheiden oder eine Rolle in einem Team doppelt vorkommt
     */
    public Draft withRoles(List<Slot> newAlly, List<Slot> newEnemy) {
        return new Draft(teamWithRoles(ally, newAlly), teamWithRoles(enemy, newEnemy), bans, shownRoles);
    }

    private static List<Slot> teamWithRoles(List<Slot> stored, List<Slot> changed) {
        Map<Integer, Role> roles = new HashMap<>();
        Set<Role> used = new HashSet<>();
        for (Slot slot : changed) {
            if (roles.containsKey(slot.champion())) {
                throw new IllegalArgumentException("Ein Champion kann nur einmal gewählt werden.");
            }
            if (slot.forcedRole() != null && !used.add(slot.forcedRole())) {
                throw new IllegalArgumentException("Jede Rolle kann je Team nur einmal fest vergeben werden.");
            }
            roles.put(slot.champion(), slot.forcedRole());
        }
        if (roles.size() != stored.size() || !stored.stream().allMatch(s -> roles.containsKey(s.champion()))) {
            throw new IllegalArgumentException("Nur Rollen lassen sich überschreiben; bei anderen Champions entsteht ein neuer Draft.");
        }
        // Reihenfolge wie auf dem Brett: So zeigen die Listen das Team so, wie es beim Speichern zu sehen war.
        return List.copyOf(changed);
    }
}
