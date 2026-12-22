package com.leaguetool.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.GameData;
import com.leaguetool.draft.Draft;
import com.leaguetool.draft.DraftArchive;
import com.leaguetool.draft.DraftArchive.Entry;
import com.leaguetool.draft.FearlessArchive;
import com.leaguetool.draft.FearlessSeries.Result;
import com.leaguetool.draft.RoleOrder;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.draft.Trash;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * {@code GET /api/draft-archive} listet die archivierten Drafts, {@code POST /api/draft-archive} nimmt einen
 * vollständigen Draft vom Brett auf (wenn er neu genug ist), {@code DELETE /api/draft-archive/<id>} entfernt einen.
 *
 * <p>Nur lokal: Die Daten kommen ausschließlich vom Draft-Brett (Champions, feste Rollen, Bans, die eigene Rolle) und liegen in
 * {@code draft-archive.json} im Nutzerordner. Es gibt dafür keine Abfrage beim League-Client, bei Riot oder Lolalytics.
 */
final class DraftArchiveEndpoint {

    private final WebContext ctx;
    private final FearlessArchive archive;

    DraftArchiveEndpoint(WebContext ctx, FearlessArchive archive) {
        this.ctx = ctx;
        this.archive = archive;
    }

    private record ArchiveList(int limit, int minChanges, List<Map<String, Object>> entries, long trashDays,
                               List<Map<String, Object>> trash) {
    }

    /** Die neue Liste und dazu der geänderte Eintrag. */
    private record EntryUpdated(@JsonUnwrapped ArchiveList list, Map<String, Object> entry) {
    }

    private record RolesUpdated(@JsonUnwrapped ArchiveList list, Map<String, Object> entry, int seriesUpdated) {
    }

    /** {@code GET /api/draft-archive} */
    ArchiveList list() throws IOException {
        int limit = ctx.settings().draftArchiveLimit();
        return new ArchiveList(limit, DraftArchive.MIN_CHANGES,
                archive.drafts().entries(limit).stream().map(DraftArchiveEndpoint::entry).toList(), Trash.RETENTION.toDays(),
                archive.drafts().trash().stream().map(t -> Dto.trashed(entry(t.value()), t.deletedAt(), t.expiresAt())).toList());
    }

    /** {@code POST /api/draft-archive/<id>/restore}: holt einen Eintrag aus dem Papierkorb zurück. */
    Object restore(List<String> path) throws IOException {
        if (path.size() != 3 || !path.get(1).matches(Input.ID_PATTERN) || !"restore".equals(path.get(2))) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        if (!archive.drafts().restore(path.get(1))) {
            throw new ApiException(404, "Draft nicht im Papierkorb");
        }
        return list();
    }

    Object record(JsonNode body) throws IOException {
        GameData data = ctx.awaitData();
        Draft board = BoardInput.board(body, data, "Nur vollständige Drafts werden archiviert.");
        // Eigene Rolle in „Dein Team“ (optional): nur eine Rolle, kein Name und keine ID aus dem Client.
        Role ownRole = Input.optionalEnum(Role.class, body.path("ownRole"), "Ungültige Rolle");
        DraftArchive.Outcome outcome = archive.drafts().record(board, data.patch(), ownRole, ctx.settings().draftArchiveLimit());
        return Json.obj("saved", outcome.saved(), "changes", outcome.changes(), "minChanges", DraftArchive.MIN_CHANGES,
                "entry", entry(outcome.entry()));
    }

    /**
     * {@code PUT /api/draft-archive/<id> {ally, enemy}}: überschreibt nur die festen Rollen eines Eintrags. Andere
     * Champions → 400 (dafür bleibt die normale Aufnahme zuständig). Gleiche Fearless-Spiele gehen mit ({@code seriesUpdated}).
     */
    Object updateRoles(List<String> path, JsonNode body) throws IOException {
        if (path.size() != 2 || !path.get(1).matches(Input.ID_PATTERN)) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        if (body.has("result") && !body.has("ally")) {
            return updateResult(path.get(1), body.path("result"));
        }
        if (body.has("ownRole") && !body.has("ally")) {
            return updateOwnRole(path.get(1), body.path("ownRole"));
        }
        FearlessArchive.RoleUpdate update;
        try {
            List<Slot> ally = BoardInput.storedSlots(body.path("ally"));
            List<Slot> enemy = BoardInput.storedSlots(body.path("enemy"));
            update = archive.updateDraftRoles(path.get(1), ally, enemy,
                    BoardInput.shownRoles(body.path("shownRoles"), ally, enemy));
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, e.getMessage());
        }
        if (update == null) {
            throw new ApiException(404, "Draft nicht im Archiv");
        }
        // Gleiche Spiele einer Fearless-Serie bekommen die Rollen mit (seriesUpdated).
        return new RolesUpdated(list(), entry(update.entry()), update.seriesUpdated());
    }

    /**
     * {@code PUT /api/draft-archive/<id> {result}}: Ergebnis von Hand setzen ({@code WIN|LOSS|null}, Sicht „Dein Team“).
     * Nur lokal; der League-Client wird dafür nicht gefragt.
     */
    private Object updateResult(String id, JsonNode value) throws IOException {
        Result result = Input.optionalEnum(Result.class, value, "Ungültiges Ergebnis");
        return updated(archive.drafts().updateResult(id, result));
    }

    /**
     * {@code PUT /api/draft-archive/<id> {ownRole}}: eigene Rolle in „Dein Team“ von Hand setzen ({@code TOP…UTILITY|null}).
     * Nur die Rolle, keine Namen; nur lokal.
     */
    private Object updateOwnRole(String id, JsonNode value) throws IOException {
        Role role = Input.optionalEnum(Role.class, value, "Ungültige Rolle");
        return updated(archive.drafts().updateOwnRole(id, role));
    }

    /** Antwort nach der Änderung eines Eintrags; {@code null} heißt, es gibt ihn nicht. */
    private Object updated(Entry entry) throws IOException {
        if (entry == null) {
            throw new ApiException(404, "Draft nicht im Archiv");
        }
        return new EntryUpdated(list(), entry(entry));
    }

    /**
     * {@code DELETE /api/draft-archive/<id>} legt in den Papierkorb, {@code …/trash/<id>} löscht daraus endgültig,
     * {@code …/trash} leert ihn.
     */
    Object delete(List<String> path) throws IOException {
        if (path.size() == 2 && "trash".equals(path.get(1))) {
            archive.drafts().emptyTrash();
            return list();
        }
        if (path.size() == 3 && "trash".equals(path.get(1)) && path.get(2).matches(Input.ID_PATTERN)) {
            if (!archive.drafts().purge(path.get(2))) {
                throw new ApiException(404, "Draft nicht im Papierkorb");
            }
            return list();
        }
        if (path.size() != 2 || !path.get(1).matches(Input.ID_PATTERN)) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        if (!archive.drafts().delete(path.get(1))) {
            throw new ApiException(404, "Draft nicht im Archiv");
        }
        return list();
    }

    /**
     * Ein Eintrag für die Anzeige: Teams, in denen alle fünf eine Rolle haben (fest oder die beim Speichern angezeigte
     * Auto-Rolle), Top bis Support geordnet
     * ({@link RoleOrder}, wie bei Fearless); sonst die gespeicherte Reihenfolge. Nur aus Gespeichertem, ohne
     * Vorhersage oder Abfrage; die Datei bleibt unverändert.
     */
    private static Map<String, Object> entry(Entry entry) {
        Draft draft = RoleOrder.sort(entry.draft());
        return Json.obj("id", entry.id(), "savedAt", entry.savedAt().toString(), "patch", entry.patch(),
                "ally", BoardInput.slotsJson(draft.ally()), "enemy", BoardInput.slotsJson(draft.enemy()), "bans", draft.bans(),
                "result", entry.result() == null ? null : entry.result().name(),
                "ownRole", entry.ownRole() == null ? null : entry.ownRole().name());
    }
}
