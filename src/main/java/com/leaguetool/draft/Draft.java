package com.leaguetool.draft;

import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Ein Draft vom Brett: zwei Teams mit festen Rollen und die Bans. Grundlage von Draft-Archiv und Fearless-Serien. */
public record Draft(List<Slot> ally, List<Slot> enemy, List<Integer> bans) {

    public static final int TEAM_SIZE = 5;
    public static final int MAX_BANS = 10;

    public Draft {
        ally = List.copyOf(ally);
        enemy = List.copyOf(enemy);
        bans = List.copyOf(bans);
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
    Draft alignedTo(Draft stored) {
        return stored.sameSides(this) ? this : new Draft(enemy, ally, bans);
    }

    /**
     * Dieser Draft mit den festen Rollen von {@code newAlly}/{@code newEnemy}. Erlaubt ist nur ein Wechsel der Rollen: Jede
     * Seite muss genau dieselben Champions haben (keine vertauschten Seiten); die Reihenfolge kommt aus den neuen Teams.
     *
     * @throws IllegalArgumentException wenn sich Champions unterscheiden oder eine Rolle in einem Team doppelt vorkommt
     */
    public Draft withRoles(List<Slot> newAlly, List<Slot> newEnemy) {
        return new Draft(teamWithRoles(ally, newAlly), teamWithRoles(enemy, newEnemy), bans);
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
