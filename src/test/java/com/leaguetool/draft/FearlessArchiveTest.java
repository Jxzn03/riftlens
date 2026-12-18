package com.leaguetool.draft;

import com.leaguetool.draft.FearlessSeries.Format;
import com.leaguetool.draft.FearlessSeries.Result;
import com.leaguetool.draft.RolePredictor.Slot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FearlessArchiveTest {

    private static final int LIMIT = 20;

    @TempDir
    Path tmp;

    private FearlessArchive archive() {
        return new FearlessArchive(new FearlessStore(tmp.resolve("fearless.json")), new DraftArchive(tmp.resolve("drafts.json")));
    }

    private static Draft draft(int first) {
        return new Draft(slots(first), slots(first + 5), List.of());
    }

    private static List<Slot> slots(int first) {
        return IntStream.range(first, first + 5).mapToObj(c -> new Slot(c, null)).toList();
    }

    @Test
    void gamesOfOlderFilesAreInTheArchiveOnTheFirstAccessOfEitherSide() throws IOException {
        FearlessStore old = new FearlessStore(tmp.resolve("fearless.json"));
        old.start(Format.OPEN, 3, "Scrim", LIMIT);
        old.addGame(draft(1), Result.WIN, "16.22.1", Map.of(), LIMIT);
        String file = Files.readString(tmp.resolve("fearless.json"));
        String versionOne = file.replaceFirst("\"version\"\\s*:\\s*2", "\"version\":1");

        Files.writeString(tmp.resolve("fearless.json"), versionOne);
        assertEquals(1, archive().drafts().entries(LIMIT).size(), "Auch ohne vorherigen Zugriff auf die Serien");

        Files.delete(tmp.resolve("drafts.json"));
        Files.writeString(tmp.resolve("fearless.json"), versionOne);
        FearlessArchive archive = archive();
        archive.series();
        assertEquals(1, new DraftArchive(tmp.resolve("drafts.json")).entries(LIMIT).size());
        assertEquals(1, archive.drafts().entries(LIMIT).size(), "Nur einmal nachgetragen");
    }

    @Test
    void archivedDraftBecomesTheLastGameWithItsDateAndPatch() throws IOException {
        FearlessArchive archive = archive();
        DraftArchive.Entry entry = archive.drafts().record(draft(1), "16.21.1", Map.of(), null, LIMIT).entry();
        String id = archive.series().start(Format.OPEN, 3, "Scrim", LIMIT).id();

        FearlessSeries.Game game = archive.addDraft(id, entry).game(1);
        assertEquals(entry.draft(), game.draft());
        assertEquals(entry.savedAt(), game.playedAt());
        assertEquals("16.21.1", game.patch());
        assertNull(game.result());
        assertNull(archive.addDraft("unbekannt", entry));
        assertEquals(1, archive.drafts().entries(LIMIT).size(), "Kein zweiter Eintrag");
    }
}
