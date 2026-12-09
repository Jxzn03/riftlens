package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.GameData;
import com.leaguetool.draft.DraftArchive;
import com.leaguetool.draft.DraftArchive.Draft;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Das Draft-Brett in Anfragen und Antworten: Teams, Bans und Rollen. Gemeinsam für Draft, Archiv, Fearless und
 * Pool-Analyse; ungültige Eingaben werden zu {@link ApiException} 400.
 */
final class BoardInput {

    private BoardInput() {
    }

    /**
     * Ein vollständiges Brett aus {@code ally}, {@code enemy} und {@code bans}: Teamgröße, doppelte Champions und
     * Bans werden geprüft (400 mit {@code incompleteMessage} bei unvollständigen Teams).
     */
    static Draft board(JsonNode body, GameData data, String incompleteMessage) {
        List<Slot> ally = slots(body.path("ally"), data);
        List<Slot> enemy = slots(body.path("enemy"), data);
        if (ally.size() != DraftArchive.TEAM_SIZE || enemy.size() != DraftArchive.TEAM_SIZE) {
            throw new ApiException(400, incompleteMessage);
        }
        requireDistinct(ally, enemy);
        return new Draft(ally, enemy, new ArrayList<>(bans(body.path("bans"), data)));
    }

    /** Die Bans in der Reihenfolge der Anfrage. */
    static Set<Integer> bans(JsonNode list, GameData data) {
        return championKeys(list, data, DraftArchive.MAX_BANS, "Höchstens " + DraftArchive.MAX_BANS + " Bans.");
    }

    static List<Slot> slots(JsonNode team, GameData data) {
        requireTeamSize(team.size());
        List<Slot> slots = new ArrayList<>();
        for (JsonNode node : team) {
            Role role = role(node);
            slots.add(new Slot(championKey(node.path("champion"), data), role));
        }
        return slots;
    }

    /**
     * Plätze zum Überschreiben der Rollen eines gespeicherten Drafts. Ohne Abgleich mit den Spieldaten: Erlaubt sind
     * ohnehin nur die Champions, die schon im gespeicherten Draft stehen ({@code DraftArchive.withRoles}).
     */
    static List<Slot> storedSlots(JsonNode team) {
        requireTeamSize(team.isArray() ? team.size() : Integer.MAX_VALUE);
        List<Slot> slots = new ArrayList<>();
        for (JsonNode node : team) {
            if (!node.path("champion").canConvertToInt()) {
                throw new ApiException(400, "Ungültiger Champion");
            }
            slots.add(new Slot(node.path("champion").asInt(), role(node)));
        }
        return slots;
    }

    private static void requireTeamSize(int size) {
        if (size > DraftArchive.TEAM_SIZE) {
            throw new ApiException(400, "Ein Team hat höchstens " + DraftArchive.TEAM_SIZE + " Champions.");
        }
    }

    /** Feste Rolle eines Platzes oder {@code null}. */
    private static Role role(JsonNode slot) {
        return Input.optionalEnum(Role.class, slot.path("role"), "Ungültige Rolle");
    }

    /** Champion-Keys einer Liste (Bans, Fearless-Sperren); mehr als {@code max} → 400 mit {@code tooMany}. */
    static Set<Integer> championKeys(JsonNode list, GameData data, int max, String tooMany) {
        if (list.size() > max) {
            throw new ApiException(400, tooMany);
        }
        Set<Integer> keys = new LinkedHashSet<>();
        list.forEach(node -> keys.add(championKey(node, data)));
        return keys;
    }

    static int championKey(JsonNode node, GameData data) {
        int key = node.asInt(-1);
        if (data.championByKey(key).isEmpty()) {
            throw new ApiException(400, "Unbekannter Champion: " + node.asText());
        }
        return key;
    }

    static void requireDistinct(List<Slot> ally, List<Slot> enemy) {
        Set<Integer> seen = new HashSet<>();
        if (!Stream.concat(ally.stream(), enemy.stream()).allMatch(slot -> seen.add(slot.champion()))) {
            throw new ApiException(400, "Ein Champion kann nur einmal gewählt werden.");
        }
    }

    /**
     * Vom Brett angezeigte Auto-Rollen ({@code {"champion": "ROLE"}}), nur für Picks dieses Spiels ohne feste Rolle. Kommen
     * aus der Analyse, die der Tab ohnehin hatte; hier wird nichts vorhergesagt.
     */
    static Map<Integer, Role> shownRoles(JsonNode node, List<Slot> ally, List<Slot> enemy) {
        Map<Integer, Role> shown = new HashMap<>();
        if (!node.isObject()) {
            return shown;
        }
        Set<Integer> open = new HashSet<>();
        Stream.concat(ally.stream(), enemy.stream()).filter(slot -> slot.forcedRole() == null)
                .forEach(slot -> open.add(slot.champion()));
        node.fields().forEachRemaining(e -> {
            int champion = Input.intValue(e.getKey(), 400, "Ungültige angezeigte Rolle");
            if (open.contains(champion)) {
                shown.put(champion, Input.enumValue(Role.class, e.getValue().asText(""), "Ungültige angezeigte Rolle"));
            }
        });
        return shown;
    }

    /** Slots für eine Antwort: Champion und feste Rolle. */
    static List<Map<String, Object>> slotsJson(List<Slot> slots) {
        return slots.stream().map(slot -> Json.obj("champion", slot.champion(),
                "role", slot.forcedRole() == null ? null : slot.forcedRole().name())).toList();
    }
}
