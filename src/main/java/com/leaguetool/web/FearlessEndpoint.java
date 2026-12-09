package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.GameData;
import com.leaguetool.draft.DraftArchive;
import com.leaguetool.draft.DraftArchive.Draft;
import com.leaguetool.draft.FearlessArchive;
import com.leaguetool.draft.FearlessSeries;
import com.leaguetool.draft.FearlessSeries.Format;
import com.leaguetool.draft.FearlessSeries.Game;
import com.leaguetool.draft.FearlessSeries.Result;
import com.leaguetool.draft.FearlessStore;
import com.leaguetool.draft.RoleOrder;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.draft.Trash;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Fearless-Serien (Hard Fearless) für den Draft-Tab:
 * <ul>
 *   <li>{@code GET /api/fearless}: laufende Serie, ihre Sperren und die beendeten Serien</li>
 *   <li>{@code POST /api/fearless {format, maxGames?, label}}: Serie starten (Spielzahl nur bei {@code OPEN})</li>
 *   <li>{@code POST /api/fearless/game {ally, enemy, bans, result}}: Spiel abschließen; {@code POST /api/fearless/<id>/game {draftId}}:
 *   Archiv-Draft an eine nicht volle Serie anhängen</li>
 *   <li>{@code DELETE /api/fearless/game}: letztes Spiel zurücknehmen, liefert dessen Draft</li>
 *   <li>{@code POST /api/fearless/end}: Serie beenden</li>
 *   <li>{@code PUT /api/fearless/<id> {label, maxGames, order}}: umbenennen, Spielzahl (offen) ändern bzw. Spiele neu ordnen, {@code DELETE /api/fearless/<id>}: Serie (auch laufende) in den
 *   Papierkorb legen, laufende ohne Spiel verwerfen</li>
 *   <li>{@code DELETE /api/fearless/<id>/game/<n>}: ein einzelnes Spiel ohne Papierkorb aus der Serie lösen (z. B. falsch
 *   zugeordnet), der Draft bleibt im Archiv</li>
 *   <li>{@code PUT /api/fearless/<id>/game/<n> {result} bzw. {ally, enemy}}: Ergebnis bzw. feste Rollen eines Spiels ändern</li>
 *   <li>{@code POST /api/fearless/<id>/restore}: Serie aus dem Papierkorb zurückholen, {@code DELETE /api/fearless/trash/<id>}:
 *   endgültig löschen, {@code DELETE /api/fearless/trash}: Papierkorb leeren</li>
 * </ul>
 *
 * <p>Nur lokal in {@code fearless-series.json}. Die Daten kommen ausschließlich vom Draft-Brett und aus der Eingabe des Nutzers;
 * es gibt keine Abfrage beim League-Client, bei Riot oder Lolalytics. Die Bezeichnung geht nirgendwohin hinaus. Die
 * Reihenfolge Top bis Support kommt nur aus den festgelegten Rollen ({@link RoleOrder}).
 */
final class FearlessEndpoint {

    private final WebContext ctx;
    private final FearlessArchive archive;
    private final FearlessStore store;
    private final DraftArchive drafts;

    FearlessEndpoint(WebContext ctx, FearlessArchive archive, DraftArchive drafts) {
        this.ctx = ctx;
        this.archive = archive;
        this.store = archive.series();
        this.drafts = drafts;
    }

    Object handle(String method, List<String> path, JsonNode body) throws IOException {
        archive.backfill();
        return switch (path.size()) {
            case 1 -> allSeries(method, body);
            case 2 -> oneSegment(method, path.get(1), body);
            case 3 -> twoSegments(method, path.get(1), path.get(2), body);
            case 4 -> oneGame(method, path.get(1), path.get(2), path.get(3), body);
            default -> throw unknown();
        };
    }

    /** {@code /api/fearless} */
    private Object allSeries(String method, JsonNode body) throws IOException {
        return switch (method) {
            case "GET" -> state();
            case "POST" -> start(body);
            default -> throw unknown();
        };
    }

    /** {@code /api/fearless/game|end|trash|<id>} */
    private Object oneSegment(String method, String sub, JsonNode body) throws IOException {
        return switch (method + " " + sub) {
            case "POST game" -> addGame(body);
            case "DELETE game" -> undo();
            case "POST end" -> end();
            case "DELETE trash" -> emptyTrash();
            default -> {
                if (!isId(sub)) {
                    throw unknown();
                }
                yield switch (method) {
                    case "PUT" -> update(sub, body);
                    case "DELETE" -> delete(sub);
                    default -> throw unknown();
                };
            }
        };
    }

    /** {@code /api/fearless/<id>/game|restore} und {@code /api/fearless/trash/<id>} */
    private Object twoSegments(String method, String first, String second, JsonNode body) throws IOException {
        if ("POST".equals(method) && isId(first) && "game".equals(second)) {
            return addDraftTo(first, body);
        }
        if ("POST".equals(method) && isId(first) && "restore".equals(second)) {
            return restore(first);
        }
        if ("DELETE".equals(method) && "trash".equals(first) && isId(second)) {
            return purge(second);
        }
        throw unknown();
    }

    /** {@code /api/fearless/<id>/game/<n>} */
    private Object oneGame(String method, String id, String segment, String rawNumber, JsonNode body) throws IOException {
        if (!isId(id) || !"game".equals(segment)) {
            throw unknown();
        }
        int number = Input.intValue(rawNumber, 404, "Unbekannter Endpunkt");
        return switch (method) {
            case "DELETE" -> removeGame(id, number);
            case "PUT" -> body.has("result") ? updateGameResult(id, number, body)
                    : body.path("replace").asBoolean(false) ? replaceGame(id, number, body) : updateGameRoles(id, number, body);
            default -> throw unknown();
        };
    }

    private static boolean isId(String segment) {
        return segment.matches(Input.ID_PATTERN);
    }

    private static ApiException unknown() {
        return new ApiException(404, "Unbekannter Endpunkt");
    }

    /** Aufruf am Speicher, der eine Regel der Serie verletzen kann. */
    @FunctionalInterface
    private interface StoreCall<T> {
        T run() throws IOException;
    }

    /**
     * Regelverletzungen des Speichers als Antwort: ungültige Angabe → {@code invalidStatus}, unpassender Zustand → 409.
     */
    private static <T> T checked(int invalidStatus, StoreCall<T> call) throws IOException {
        try {
            return call.run();
        } catch (IllegalArgumentException e) {
            throw new ApiException(invalidStatus, e.getMessage());
        } catch (IllegalStateException e) {
            throw new ApiException(409, e.getMessage());
        }
    }

    private static <T> T checked(StoreCall<T> call) throws IOException {
        return checked(400, call);
    }

    /** {@code value} eines Speicheraufrufs; {@code null} heißt, die Serie gibt es nicht. */
    private static <T> T found(T value) {
        if (value == null) {
            throw new ApiException(404, "Serie nicht gefunden");
        }
        return value;
    }

    private int limit() {
        return ctx.settings().fearlessSeriesLimit();
    }

    /** Die Serie mit je Team nach Rolle geordneten Spielen (nur Anzeige, gespeichert bleibt die Reihenfolge). */
    private static FearlessSeries ordered(FearlessSeries series) {
        return series.withGames(series.games().stream().map(FearlessEndpoint::ordered).toList());
    }

    private static Game ordered(Game game) {
        return new Game(game.number(), game.playedAt(), game.patch(), RoleOrder.sort(game.draft(), game.shownRoles()), game.result(),
                game.shownRoles());
    }

    Map<String, Object> state() throws IOException {
        FearlessSeries active = store.active().map(FearlessEndpoint::ordered).orElse(null);
        return Json.obj(
                "active", active == null ? null : series(active),
                // Je Spiel zuerst dein Team, dann der Gegner, jeweils Top bis Support (Sperrleiste im Tab).
                "locked", active == null ? List.of() : locked(active.locked()),
                "finished", store.finished(limit()).stream().map(s -> series(ordered(s))).toList(),
                "trashDays", Trash.RETENTION.toDays(),
                "trash", trash(),
                "formats", Arrays.stream(Format.values()).map(Format::name).toList(),
                "maxLabelLength", FearlessSeries.MAX_LABEL_LENGTH,
                "maxGames", FearlessSeries.MAX_GAMES);
    }

    /** Papierkorb: gelöschte Serien, zuletzt gelöschte zuerst. */
    private List<Map<String, Object>> trash() throws IOException {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Trash.Item<FearlessSeries> t : store.trash()) {
            items.add(Dto.trashed(series(ordered(t.value())), t.deletedAt(), t.expiresAt()));
        }
        return items;
    }

    /** {@code POST /api/fearless/<id>/restore} */
    private Object restore(String id) throws IOException {
        Integer restored = archive.restore(id);
        if (restored == null) {
            throw new ApiException(404, "Serie nicht im Papierkorb");
        }
        Map<String, Object> response = state();
        response.put("draftsRestored", restored);
        return response;
    }

    /** {@code DELETE /api/fearless/trash/<id>} */
    private Object purge(String id) throws IOException {
        if (!store.purge(id)) {
            throw new ApiException(404, "Nicht im Papierkorb");
        }
        return state();
    }

    private Object emptyTrash() throws IOException {
        store.emptyTrash();
        return state();
    }

    private Object end() throws IOException {
        store.end(limit());
        return state();
    }

    /**
     * {@code DELETE /api/fearless/<id>/game/<n>}: löst ein (z. B. falsch zugeordnetes) Spiel ohne Papierkorb aus der
     * Serie; die übrigen Spiele rücken nach, ihre Sperren folgen daraus. Der Draft bleibt unter „Drafts“: Fehlt er dort
     * ganz (auch nicht im Papierkorb), wird er aus dem Spiel neu angelegt ({@code draftRecreated}).
     */
    private Object removeGame(String id, int number) throws IOException {
        FearlessArchive.Synced synced = found(checked(404, () -> archive.removeGame(id, number)));
        Map<String, Object> response = state();
        response.put("draftRecreated", synced.recreated());
        return response;
    }

    /**
     * {@code PUT /api/fearless/<id>/game/<n> {replace: true, ally, enemy, bans, shownRoles}}: ersetzt den Draft eines Spiels
     * (z. B. aus dem Archiv geladen, ein Pick korrigiert); Ergebnis und Zeitpunkt bleiben. Champion aus einem anderen Spiel
     * der Serie oder unvollständig → 400. Gleiche Archiv-Drafts werden mit ersetzt ({@code draftsUpdated}); gibt es keinen,
     * wird er aus dem Spiel neu angelegt ({@code draftsRecreated}).
     */
    private Object replaceGame(String id, int number, JsonNode body) throws IOException {
        GameData data = ctx.awaitData();
        Draft board = BoardInput.board(body, data, "Nur vollständige Drafts zählen als Game.");
        Map<Integer, Role> shownRoles = BoardInput.shownRoles(body.path("shownRoles"), board.ally(), board.enemy());
        FearlessArchive.Synced synced = found(checked(() -> archive.replaceGameDraft(id, number, board, shownRoles)));
        return synced(synced);
    }

    private Map<String, Object> synced(FearlessArchive.Synced synced) throws IOException {
        Map<String, Object> response = state();
        response.put("draftsUpdated", synced.updated());
        response.put("draftsRecreated", synced.recreated());
        return response;
    }

    /**
     * {@code PUT /api/fearless/<id>/game/<n> {ally, enemy}}: überschreibt nur die festen Rollen des Spiels. Andere
     * Champions → 400.
     */
    private Object updateGameRoles(String id, int number, JsonNode body) throws IOException {
        List<Slot> ally = BoardInput.storedSlots(body.path("ally"));
        List<Slot> enemy = BoardInput.storedSlots(body.path("enemy"));
        return synced(found(checked(() -> archive.updateGameRoles(id, number, ally, enemy))));
    }

    /**
     * {@code PUT /api/fearless/<id>/game/<n> {result}}: Ergebnis ändern ({@code WIN|LOSS|null}). Liefert {@code reopened},
     * wenn eine beendete Serie dadurch wieder läuft, und {@code reopenBlocked}, wenn das an einer anderen laufenden scheitert.
     */
    private Object updateGameResult(String id, int number, JsonNode body) throws IOException {
        Result result = result(body);
        FearlessStore.ResultChange change = found(checked(() -> store.updateGameResult(id, number, result)));
        Map<String, Object> response = state();
        response.put("reopened", change.reopened());
        response.put("reopenBlocked", change.blocked());
        response.put("ended", !change.series().active());
        return response;
    }

    private static Result result(JsonNode body) {
        return Input.optionalEnum(Result.class, body.path("result"), "Ungültiges Ergebnis");
    }

    private Object start(JsonNode body) throws IOException {
        Format format = Input.enumValue(Format.class, body.path("format").asText(""), "Ungültiges Format");
        int maxGames = maxGames(format, body.path("maxGames"));
        String label = label(body);
        checked(() -> store.start(format, maxGames, label, limit()));
        return state();
    }

    /** {@code POST /api/fearless/game {ally, enemy, bans, result, shownRoles}}: schließt das Brett als Spiel der laufenden Serie ab. */
    private Object addGame(JsonNode body) throws IOException {
        GameData data = ctx.awaitData();
        Draft board = BoardInput.board(body, data, "Nur vollständige Drafts zählen als Game.");
        Result result = result(body);
        Map<Integer, Role> shownRoles = BoardInput.shownRoles(body.path("shownRoles"), board.ally(), board.enemy());

        FearlessSeries active = store.active().orElseThrow(() -> new ApiException(409, "Es läuft keine Fearless-Serie."));
        requireFree(active, board, data);
        FearlessArchive.Added added = checked(() -> archive.addGame(board, result, data.patch(), shownRoles, limit()));
        FearlessSeries updated = added.series();
        Map<String, Object> response = state();
        // Das Spiel steht auch unter „Drafts“ (dort als Spiel der Serie gekennzeichnet).
        response.put("draftRecorded", added.recorded());
        response.put("game", updated.games().size());
        response.put("ended", !updated.active());
        response.put("series", series(ordered(updated)));
        return response;
    }

    /**
     * {@code POST /api/fearless/<id>/game {draftId}}: trägt einen Draft aus dem Archiv als letztes Spiel einer laufenden oder
     * beendeten Serie nach (z. B. nach versehentlichem Entfernen), mit seinem Speicherdatum und Patch, ohne Ergebnis. Volle
     * Serie → 409, gesperrte Champions → 400, unbekannte Serie oder unbekannter Draft → 404.
     */
    private Object addDraftTo(String id, JsonNode body) throws IOException {
        GameData data = ctx.awaitData();
        DraftArchive.Entry entry = drafts.entry(body.path("draftId").asText(""))
                .orElseThrow(() -> new ApiException(404, "Draft nicht gefunden"));
        FearlessSeries series = found(store.series(id).orElse(null));
        requireFree(series, entry.draft(), data);
        FearlessSeries updated = found(checked(() -> store.addGameTo(id, RoleOrder.sort(entry.draft(), entry.shownRoles()),
                entry.patch(), entry.shownRoles(), entry.savedAt())));
        Map<String, Object> response = state();
        response.put("game", updated.games().size());
        response.put("ended", series.active() && !updated.active());
        return response;
    }

    /** 400 mit den Namen, wenn Champions des Drafts in der Serie schon gespielt wurden. */
    private static void requireFree(FearlessSeries series, Draft draft, GameData data) {
        List<String> conflicts = series.conflicts(draft).entrySet().stream()
                .map(e -> data.championName(e.getKey()) + " (Game " + e.getValue() + ")").toList();
        if (!conflicts.isEmpty()) {
            throw new ApiException(400, "In dieser Serie schon gespielt: " + String.join(", ", conflicts));
        }
    }

    private Object undo() throws IOException {
        Game game = checked(() -> store.undoLastGame(limit()));
        Map<String, Object> response = state();
        response.put("undone", game(ordered(game)));
        return response;
    }

    /**
     * {@code PUT /api/fearless/<id>}: {@code label} umbenennen, {@code maxGames} (nur offene Serien, nicht unter der
     * Zahl gespielter Spiele) und/oder {@code order} (Spielnummern neu geordnet). {@code ended}: eine laufende Serie hat
     * mit der neuen Spielzahl alle Spiele und ist beendet; {@code reopened}/{@code reopenBlocked} wie bei Ergebnissen.
     */
    private Object update(String id, JsonNode body) throws IOException {
        JsonNode order = body.path("order");
        JsonNode maxGames = body.path("maxGames");
        boolean rename = body.has("label");
        if (!rename && order.isMissingNode() && maxGames.isMissingNode()) {
            throw new ApiException(400, "Bezeichnung, Anzahl Games oder Reihenfolge erwartet.");
        }
        String label = rename ? label(body) : null;
        if (!maxGames.isMissingNode() && !maxGames.isInt()) {
            throw new ApiException(400, "Die Anzahl Games muss eine ganze Zahl sein.");
        }
        Integer games = maxGames.isMissingNode() ? null : maxGames.asInt();
        List<Integer> numbers = order.isMissingNode() ? null : gameNumbers(order);
        boolean wasActive = store.active().map(s -> s.id().equals(id)).orElse(false);
        FearlessStore.ResultChange change = found(checked(() -> store.edit(id, games, series -> {
            FearlessSeries reordered = numbers == null ? series : series.withOrder(numbers);
            return rename ? reordered.withLabel(label) : reordered;
        })));
        Map<String, Object> response = state();
        response.put("ended", wasActive && !change.series().active());
        // Mehr Spiele für eine volle, beendete Serie: Sie läuft wieder (oder nicht, weil schon eine andere läuft).
        response.put("reopened", change.reopened());
        response.put("reopenBlocked", change.blocked());
        return response;
    }

    private static List<Integer> gameNumbers(JsonNode order) {
        if (!order.isArray()) {
            throw new ApiException(400, "Die Reihenfolge muss eine Liste von Game-Nummern sein.");
        }
        List<Integer> numbers = new ArrayList<>();
        for (JsonNode n : order) {
            if (!n.isInt()) {
                throw new ApiException(400, "Die Reihenfolge muss eine Liste von Game-Nummern sein.");
            }
            numbers.add(n.asInt());
        }
        return numbers;
    }

    /** Legt die Serie (laufende ohne Spiel: verworfen) in den Papierkorb, ihre Spiele im Draft-Archiv (gleiche zehn Champions) ebenfalls. */
    private Object delete(String id) throws IOException {
        Integer moved = archive.delete(id, limit());
        if (moved == null) {
            throw new ApiException(404, "Serie nicht gefunden");
        }
        Map<String, Object> response = state();
        response.put("draftsMoved", moved);
        return response;
    }

    // ------------------------------------------------------------------ Hilfen

    /** Gewählte Spielzahl einer offenen Serie (1 bis {@link FearlessSeries#MAX_GAMES}); fehlt sie oder ist es Bo3/Bo5, 0 = Standard. */
    private static int maxGames(Format format, JsonNode node) {
        if (format != Format.OPEN || node.isMissingNode() || node.isNull()) {
            return 0;
        }
        if (!node.canConvertToInt() || !node.isIntegralNumber() || node.asInt() < 1 || node.asInt() > FearlessSeries.MAX_GAMES) {
            throw new ApiException(400, "Die Anzahl Games muss zwischen 1 und " + FearlessSeries.MAX_GAMES + " liegen.");
        }
        return node.asInt();
    }

    private static String label(JsonNode body) {
        JsonNode label = body.path("label");
        if (label.isMissingNode() || label.isNull()) {
            return null;
        }
        if (!label.isTextual()) {
            throw new ApiException(400, "Die Bezeichnung muss Text sein.");
        }
        return label.asText();
    }

    private static List<Map<String, Object>> locked(Map<Integer, Integer> locked) {
        return locked.entrySet().stream().map(e -> Json.obj("champion", e.getKey(), "game", e.getValue())).toList();
    }

    private static Map<String, Object> series(FearlessSeries series) {
        return Json.obj(
                "id", series.id(),
                "label", series.label(),
                "format", series.format().name(),
                "maxGames", series.maxGames(),
                "winsNeeded", series.format().winsNeeded(),
                "startedAt", series.startedAt().toString(),
                "endedAt", series.endedAt() == null ? null : series.endedAt().toString(),
                "wins", series.wins(),
                "losses", series.losses(),
                "nextGame", series.nextGame(),
                "games", series.games().stream().map(FearlessEndpoint::game).toList());
    }

    private static Map<String, Object> game(Game game) {
        Draft draft = game.draft();
        return Json.obj(
                "number", game.number(),
                "playedAt", game.playedAt().toString(),
                "patch", game.patch(),
                "result", game.result() == null ? null : game.result().name(),
                "ally", BoardInput.slotsJson(draft.ally()),
                "enemy", BoardInput.slotsJson(draft.enemy()),
                "bans", draft.bans());
    }
}
