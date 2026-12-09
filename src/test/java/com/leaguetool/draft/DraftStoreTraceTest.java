package com.leaguetool.draft;

import com.leaguetool.draft.DraftArchive.Draft;
import com.leaguetool.draft.FearlessSeries.Format;
import com.leaguetool.draft.FearlessSeries.Result;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.MovableClock;
import com.leaguetool.testutil.Traces;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static com.leaguetool.draft.FearlessSeriesTest.draft;

/** Hält Dateiinhalt und Rückgabe nach jeder Aktion an Fearless-Serien und Draft-Archiv fest. */
class DraftStoreTraceTest {

    private static final int LIMIT = 3;

    @TempDir
    Path tmp;

    private final MovableClock clock = new MovableClock(Instant.parse("2026-11-16T18:00:00Z"));
    private final StringBuilder trace = new StringBuilder();
    private Path file;

    private void step(String action, Object result) throws IOException {
        trace.append("=== ").append(action).append(" -> ").append(result).append('\n')
                .append(Files.exists(file) ? Files.readString(file) : "(keine Datei)").append('\n');
        clock.advance(Duration.ofMinutes(1));
    }

    private static Draft withRoles(Draft draft) {
        Role[] roles = Role.values();
        List<Slot> ally = new java.util.ArrayList<>();
        List<Slot> enemy = new java.util.ArrayList<>();
        for (int i = 0; i < roles.length; i++) {
            ally.add(new Slot(draft.ally().get(i).champion(), roles[i]));
            enemy.add(new Slot(draft.enemy().get(i).champion(), roles[i]));
        }
        return new Draft(ally, enemy, draft.bans());
    }

    @Test
    void fearlessSeries() throws IOException {
        file = tmp.resolve("fearless-series.json");
        FearlessStore store = new FearlessStore(file, clock);
        Map<Integer, Role> shown = Map.of(1, Role.TOP);

        String a = store.start(Format.BO3, 0, "A", LIMIT).id();
        step("start A", a);
        step("game", store.addGame(draft(0, 90), Result.WIN, "16.22", shown, LIMIT));
        step("game", store.addGame(draft(10), null, "16.22", Map.of(), LIMIT));
        step("result entscheidet", store.updateGameResult(a, 2, Result.WIN));
        step("result oeffnet wieder", store.updateGameResult(a, 2, Result.LOSS));
        step("undo", store.undoLastGame(LIMIT));
        step("end", store.end(LIMIT));
        step("undo beendete", store.undoLastGame(LIMIT));
        step("game", store.addGame(draft(10), Result.LOSS, "16.22", Map.of(), LIMIT));
        step("end", store.end(LIMIT));

        String b = store.start(Format.OPEN, 3, "B", LIMIT).id();
        step("start B", b);
        step("game", store.addGame(draft(20), null, "16.23", Map.of(), LIMIT));
        step("game", store.addGame(draft(30), null, "16.23", Map.of(), LIMIT));
        step("maxGames voll", store.edit(b, 2, s -> s.withLabel("B2")));
        step("maxGames mehr", store.edit(b, 4, s -> s));
        step("order", store.edit(b, null, s -> s.withOrder(List.of(2, 1))));
        step("rename beendete", store.edit(a, null, s -> s.withLabel("A2")));
        step("rollen", store.updateGameRoles(b, 1, withRoles(draft(30)).ally(), withRoles(draft(30)).enemy()));
        step("rollen passend", store.updateRolesMatching(withRoles(draft(20))));
        step("rollen unveraendert", store.updateRolesMatching(withRoles(draft(20))));
        step("draft ersetzen", store.replaceGameDraft(b, 1, draft(40), Map.of()));
        step("game entfernen", store.removeGame(b, 1));
        step("nachtragen beendete", store.addGameTo(a, draft(50), "16.23", Map.of(), clock.instant()));
        step("nachtragen laufende", store.addGameTo(b, draft(60), "16.23", Map.of(), clock.instant()));
        step("andere laeuft", store.edit(a, null, s -> s));
        step("result blockiert", store.updateGameResult(a, 2, null));
        step("delete laufende", store.delete(b, LIMIT));
        step("delete beendete", store.delete(a, LIMIT));
        step("restore", store.restore(a));
        step("purge", store.purge(b));
        for (int i = 0; i < LIMIT + 1; i++) {
            store.start(Format.BO3, 0, "voll " + i, LIMIT);
            store.addGame(draft(0), null, "16.23", Map.of(), LIMIT);
            step("end mit Grenze", store.end(LIMIT));
        }
        String c = store.start(Format.BO3, 0, null, LIMIT).id();
        step("delete ohne Spiel", store.delete(c, LIMIT));
        step("delete", store.delete(store.finished(1).get(0).id(), LIMIT));
        clock.advance(Duration.ofDays(8));
        step("abgelaufen", store.trash());
        step("leeren", store.emptyTrash());

        Traces.assertTrace("draft-fearless-store", trace.toString());
    }

    @Test
    void archive() throws IOException {
        file = tmp.resolve("draft-archive.json");
        DraftArchive archive = new DraftArchive(file, clock);
        Map<Integer, Role> shown = Map.of(1, Role.TOP);

        String a = archive.record(draft(0, 90), "16.22", shown, Role.MIDDLE, LIMIT).entry().id();
        step("record", a);
        step("variante", archive.record(draft(1), "16.22", Map.of(), null, LIMIT).saved());
        String b = archive.record(draft(10), null, Map.of(), null, LIMIT).entry().id();
        step("record", b);
        step("result", archive.updateResult(a, Result.WIN));
        step("result gleich", archive.updateResult(a, Result.WIN));
        step("eigene Rolle", archive.updateOwnRole(b, Role.TOP));
        step("rollen", archive.updateRoles(a, withRoles(draft(0)).ally(), withRoles(draft(0)).enemy(), Map.of()));
        step("rollen passend", archive.updateRolesMatching(withRoles(draft(10)), Map.of()));
        step("rollen unveraendert", archive.updateRolesMatching(withRoles(draft(10)), Map.of()));
        Draft swapped = new Draft(draft(0).enemy(), draft(0).ally(), List.of());
        step("ersetzen vertauscht", archive.replaceMatching(swapped, draft(20), Map.of()));
        step("rekonstruieren", archive.reconstruct(draft(30), Instant.parse("2026-11-01T00:00:00Z"), "16.21", shown));
        step("rekonstruieren vorhanden", archive.reconstruct(draft(30), clock.instant(), "16.21", Map.of()));
        step("delete", archive.delete(b));
        step("restore", archive.restore(b));
        step("delete passend", archive.deleteMatching(List.of(draft(10), draft(30))));
        step("restore passend", archive.restoreMatching(List.of(draft(30))));
        step("purge", archive.purge(b));
        step("record", archive.record(draft(40), "16.23", Map.of(), null, 2).saved());
        step("delete", archive.delete(a));
        clock.advance(Duration.ofDays(8));
        step("abgelaufen", archive.trash());
        step("leeren", archive.emptyTrash());

        Traces.assertTrace("draft-archive-store", trace.toString());
    }
}
