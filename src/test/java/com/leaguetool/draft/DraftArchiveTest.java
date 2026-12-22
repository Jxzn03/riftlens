package com.leaguetool.draft;

import com.leaguetool.draft.DraftArchive.Outcome;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.MovableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DraftArchiveTest {

    private static final int LIMIT = 10;

    private static final Instant START = Instant.parse("2026-11-14T12:00:00Z");

    @TempDir
    Path tmp;

    private Path file() {
        return tmp.resolve("draft-archive.json");
    }

    private DraftArchive archive() {
        return new DraftArchive(file(), new MovableClock(START));
    }

    /** Die ersten fünf Champions sind das eigene Team, die übrigen fünf der Gegner. */
    private static Draft draft(int... champions) {
        List<Slot> ally = IntStream.range(0, 5).mapToObj(i -> new Slot(champions[i], null)).toList();
        List<Slot> enemy = IntStream.range(5, 10).mapToObj(i -> new Slot(champions[i], null)).toList();
        return new Draft(ally, enemy, List.of());
    }

    @Nested
    @DisplayName("Speichern, Varianten, Grenze")
    class Recording {

        @Test
        void completeDraftIsStoredLocallyWithRolesAndBans() throws IOException {
            Draft draft = new Draft(
                    List.of(new Slot(1, Role.TOP), new Slot(2, null), new Slot(3, Role.MIDDLE), new Slot(4, null), new Slot(5, null)),
                    List.of(new Slot(6, null), new Slot(7, null), new Slot(8, null), new Slot(9, null), new Slot(10, null)),
                    List.of(11, 12));

            Outcome outcome = archive().record(draft, "16.22.1", null, LIMIT);

            assertTrue(outcome.saved());
            List<DraftArchive.Entry> reloaded = archive().entries(LIMIT);
            assertEquals(1, reloaded.size());
            assertEquals(draft, reloaded.get(0).draft(), "Rollen, Reihenfolge und Bans bleiben erhalten");
            assertEquals("16.22.1", reloaded.get(0).patch());
            assertEquals(Instant.parse("2026-11-14T12:00:00Z"), reloaded.get(0).savedAt());
            String stored = Files.readString(file());
            assertFalse(stored.contains("name") || stored.contains("puuid"), "Nur Champion-Keys, Rollen und Bans");
        }

        @Test
        void incompleteDraftIsRejected() {
            Draft partial = new Draft(List.of(new Slot(1, null)), List.of(), List.of());
            assertThrows(IllegalArgumentException.class, () -> archive().record(partial, "16.22.1", null, LIMIT));
            assertFalse(Files.exists(file()));
        }

        @Test
        void variantsWithFewerThanThreeChangesAreNotStored() throws IOException {
            DraftArchive archive = archive();
            Outcome original = archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT);

            Outcome oneChange = archive.record(draft(99, 2, 3, 4, 5, 6, 7, 8, 9, 10), "16.22.1", null, LIMIT);
            Outcome twoChanges = archive.record(draft(99, 98, 3, 4, 5, 6, 7, 8, 9, 10), "16.22.1", null, LIMIT);

            assertFalse(oneChange.saved());
            assertEquals(1, oneChange.changes());
            assertEquals(original.entry().id(), oneChange.entry().id(), "Antwort nennt den ähnlichen Eintrag");
            assertFalse(twoChanges.saved());
            assertEquals(2, twoChanges.changes());
            assertEquals(1, archive.entries(LIMIT).size());
            assertEquals(TestDrafts.draft(0), archive.entries(LIMIT).get(0).draft(), "Das Original bleibt unverändert");
        }

        @Test
        void threeChangesMakeANewDraft() throws IOException {
            DraftArchive archive = archive();
            archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT);

            Outcome changed = archive.record(draft(99, 98, 3, 4, 5, 6, 7, 8, 9, 97), "16.22.1", null, LIMIT);

            assertTrue(changed.saved());
            assertEquals(2, archive.entries(LIMIT).size());
            assertEquals(changed.entry().id(), archive.entries(LIMIT).get(0).id(), "Der neueste steht vorn");
        }

        @Test
        void rolesOrderAndSwappedSidesDoNotCountAsChanges() {
            Draft original = TestDrafts.draft(0);
            Draft reordered = new Draft(
                    List.of(new Slot(5, Role.TOP), new Slot(4, null), new Slot(3, null), new Slot(2, null), new Slot(1, Role.UTILITY)),
                    original.enemy(), List.of(42));
            Draft swapped = new Draft(original.enemy(), original.ally(), List.of());

            assertEquals(0, original.changes(reordered));
            assertEquals(0, original.changes(swapped));
            assertEquals(2, original.changes(draft(6, 2, 3, 4, 5, 1, 7, 8, 9, 10)),
                    "Ein Champion von Seite zu Seite getauscht sind zwei Änderungen");
        }

        @Test
        void oldestDraftsFallOutBeyondTheLimit() throws IOException {
            DraftArchive archive = archive();
            List<Draft> drafts = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                drafts.add(TestDrafts.draft(i * 20));
                assertTrue(archive.record(drafts.get(i), "16.22.1", null, LIMIT).saved());
            }

            List<DraftArchive.Entry> entries = archive().entries(100);

            assertEquals(LIMIT, entries.size());
            assertEquals(drafts.get(11), entries.get(0).draft());
            assertEquals(drafts.get(2), entries.get(LIMIT - 1).draft());
        }

        @Test
        void smallerLimitHidesOlderDraftsAndComparesOnlyWithShownOnes() throws IOException {
            DraftArchive archive = archive();
            archive.record(TestDrafts.draft(0), "16.22.1", null, 25);
            for (int i = 1; i <= 10; i++) {
                archive.record(TestDrafts.draft(i * 20), "16.22.1", null, 25);
            }
            assertEquals(10, archive.entries(10).size());
            assertEquals(11, archive.entries(25).size(), "Bis zum nächsten neuen Draft bleibt der älteste gespeichert");

            Outcome again = archive.record(draft(1, 2, 3, 4, 5, 6, 7, 8, 9, 99), "16.22.1", null, 10);

            assertTrue(again.saved(), "Der ausgeblendete Draft verhindert keinen neuen");
            assertEquals(10, archive().entries(100).size(), "Mit dem neuen Draft fallen die ausgeblendeten weg");
        }

        @Test
        void missingSeriesGameIsReconstructedOnlyWhenNoEqualDraftExistsAnywhere() throws IOException {
            DraftArchive archive = archive();
            archive.record(TestDrafts.draft(0), "", null, LIMIT);
            Instant played = Instant.parse("2026-11-10T20:00:00Z");

            assertNull(archive.reconstruct(TestDrafts.draft(0), played, "16.22.1"), "Gleicher Eintrag vorhanden");
            String id = archive.entries(LIMIT).get(0).id();
            archive.delete(id);
            assertNull(archive.reconstruct(TestDrafts.draft(0), played, "16.22.1"), "Liegt im Papierkorb: dort wiederherstellen");
            archive.purge(id);

            DraftArchive.Entry rebuilt = archive.reconstruct(TestDrafts.draft(0), played, "16.22.1");
            assertEquals(played, rebuilt.savedAt(), "Zeitpunkt des Spiels");
            assertEquals("16.22.1", rebuilt.patch());
            archive.record(TestDrafts.draft(20), "", null, LIMIT);
            assertEquals(List.of(TestDrafts.draft(20), TestDrafts.draft(0)), archive().entries(LIMIT).stream().map(DraftArchive.Entry::draft).toList(),
                    "Nach Zeitpunkt einsortiert");
            assertThrows(IllegalArgumentException.class, () -> archive.reconstruct(new Draft(List.of(), List.of(), List.of()), played, ""));
        }

        @Test
        void matchingDraftIsReplacedWithItsIdAndDate() throws IOException {
            DraftArchive archive = archive();
            archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT);
            archive.record(TestDrafts.draft(20), "", null, LIMIT);
            String id = archive.entries(LIMIT).stream().filter(e -> e.draft().ally().get(0).champion() == 1).findFirst().orElseThrow().id();

            Draft changed = draft(31, 2, 3, 4, 5, 6, 7, 8, 9, 10);
            assertEquals(1, archive.replaceMatching(TestDrafts.draft(0), changed));
            DraftArchive.Entry entry = archive().entries(LIMIT).stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
            assertEquals(changed, entry.draft());
            assertEquals("16.22.1", entry.patch(), "Patch und ID bleiben");
            assertEquals(2, archive().entries(LIMIT).size());
            assertEquals(0, archive.replaceMatching(TestDrafts.draft(0), changed), "Alter Stand nicht mehr da");
        }
    }

    @Nested
    @DisplayName("Rollen nachträglich ändern")
    class Roles {

        @Test
        void rolesOfAStoredDraftCanBeOverwrittenButNotItsChampions() throws IOException {
            DraftArchive archive = archive();
            Draft original = new Draft(TestDrafts.draft(0).ally(), TestDrafts.draft(0).enemy(), List.of(20));
            String id = archive.record(original, "16.22.1", null, LIMIT).entry().id();

            // Zeitpunkt, Patch und Bans bleiben, die Reihenfolge kommt vom Brett.
            List<Slot> ally = List.of(new Slot(5, Role.UTILITY), new Slot(1, Role.TOP), new Slot(2, null), new Slot(3, null), new Slot(4, null));
            DraftArchive.Entry updated = archive.updateRoles(id, ally, TestDrafts.draft(0).enemy(), Map.of());
            assertEquals(ally, updated.draft().ally(), "Reihenfolge und Rollen wie auf dem Brett");
            assertEquals(TestDrafts.draft(0).enemy(), updated.draft().enemy());
            assertEquals(List.of(20), updated.draft().bans());

            DraftArchive.Entry reloaded = archive().entries(LIMIT).get(0);
            assertEquals(id, reloaded.id());
            assertEquals("16.22.1", reloaded.patch());
            assertEquals(ally, reloaded.draft().ally(), "Übersteht einen Neustart");
            assertEquals(1, archive().entries(LIMIT).size(), "Kein neuer Eintrag");

            List<Slot> otherChampion = List.of(new Slot(99, null), new Slot(2, null), new Slot(3, null), new Slot(4, null), new Slot(5, null));
            assertThrows(IllegalArgumentException.class, () -> archive.updateRoles(id, otherChampion, TestDrafts.draft(0).enemy(), Map.of()));
            assertThrows(IllegalArgumentException.class, () -> archive.updateRoles(id, TestDrafts.draft(0).enemy(), TestDrafts.draft(0).ally(), Map.of()),
                    "Vertauschte Seiten sind keine Rollenänderung");
            List<Slot> doubleRole = List.of(new Slot(1, Role.TOP), new Slot(2, Role.TOP), new Slot(3, null), new Slot(4, null), new Slot(5, null));
            assertThrows(IllegalArgumentException.class, () -> archive.updateRoles(id, doubleRole, TestDrafts.draft(0).enemy(), Map.of()));
            assertNull(archive.updateRoles("unbekannt", ally, TestDrafts.draft(0).enemy(), Map.of()));
        }

        @Test
        void rolesOfAChangedSeriesGameReachTheSameDraftEvenWithSwappedSides() throws IOException {
            DraftArchive archive = archive();
            archive.record(TestDrafts.draft(0), "", null, LIMIT);
            archive.record(TestDrafts.draft(20), "", null, LIMIT);

            // Das Spiel hat die Seiten vertauscht: dort ist 6..10 das eigene Team.
            List<Slot> gameAlly = List.of(new Slot(6, Role.TOP), new Slot(7, null), new Slot(8, null), new Slot(9, null), new Slot(10, null));
            Draft game = new Draft(gameAlly, TestDrafts.draft(0).ally(), List.of());
            assertEquals(1, archive.updateRolesMatching(game));
            DraftArchive.Entry entry = archive().entries(LIMIT).stream()
                    .filter(e -> e.draft().ally().get(0).champion() == 1).findFirst().orElseThrow();
            assertEquals(Role.TOP, entry.draft().enemy().get(0).forcedRole(), "Rolle landet auf der richtigen Seite");
            assertEquals(0, archive.updateRolesMatching(game), "Schon gleich: nichts zu schreiben");
            assertEquals(0, archive.updateRolesMatching(TestDrafts.draft(40)));
        }

        @Test
        void shownAutoRolesAreStoredOnlyForOpenChampionsAndFollowEveryChange() throws IOException {
            DraftArchive archive = archive();
            Draft draft = new Draft(
                    List.of(new Slot(1, Role.TOP), new Slot(2, null), new Slot(3, null), new Slot(4, null), new Slot(5, null)),
                    TestDrafts.draft(0).enemy(), List.of());
            // Für Champion 1 (fest) wird die Auto-Rolle verworfen, 99 steht nicht im Draft.
            Map<Integer, Role> shown = Map.of(1, Role.JUNGLE, 2, Role.JUNGLE, 6, Role.TOP, 99, Role.MIDDLE);
            String id = archive.record(draft.withShownRoles(shown), "16.22.1", null, LIMIT).entry().id();

            DraftArchive.Entry reloaded = archive().entries(LIMIT).get(0);
            assertEquals(Map.of(2, Role.JUNGLE, 6, Role.TOP), reloaded.draft().shownRoles(), "Nur Champions ohne feste Rolle");
            assertEquals(draft.withShownRoles(reloaded.draft().shownRoles()), reloaded.draft(), "Gespeicherte Reihenfolge unverändert");
            assertTrue(Files.readString(file()).contains("shownRoles"));

            // Alte Dateien ohne das Feld bleiben lesbar.
            archive.record(TestDrafts.draft(20), "", null, LIMIT);
            assertTrue(archive().entries(LIMIT).stream().anyMatch(e -> e.draft().shownRoles().isEmpty()));

            // Rollen überschreiben: die jetzt angezeigten Auto-Rollen ersetzen die gespeicherten.
            List<Slot> ally = List.of(new Slot(1, Role.TOP), new Slot(2, Role.JUNGLE), new Slot(3, null), new Slot(4, null), new Slot(5, null));
            DraftArchive.Entry updated = archive.updateRoles(id, ally, draft.enemy(), Map.of(3, Role.MIDDLE, 2, Role.TOP));
            assertEquals(Map.of(3, Role.MIDDLE), updated.draft().shownRoles(), "2 ist jetzt fest, seine Auto-Rolle fällt weg");
            assertTrue(archive.updateRoles(id, ally, draft.enemy(), Map.of()).draft().shownRoles().isEmpty(), "Ohne Angabe: keine veralteten Rollen");
        }

        @Test
        void ownRoleIsStoredAndSurvivesChangesButNotSwappedSides() throws IOException {
            DraftArchive archive = archive();
            String id = archive.record(TestDrafts.draft(0), "", Role.JUNGLE, LIMIT).entry().id();
            assertEquals(Role.JUNGLE, archive().entries(LIMIT).get(0).ownRole(), "Übersteht einen Neustart");

            // Ohne eigene Rolle kein Feld: alte Dateien bleiben lesbar und gleich.
            archive.record(TestDrafts.draft(20), "", null, LIMIT);
            assertNull(archive().entries(LIMIT).get(0).ownRole());
            assertEquals(1, Files.readString(file()).split("ownRole", -1).length - 1);

            assertEquals(Role.JUNGLE, archive.updateResult(id, FearlessSeries.Result.WIN).ownRole(), "Ergebnis ändern lässt sie");
            List<Slot> ally = List.of(new Slot(1, Role.TOP), new Slot(2, null), new Slot(3, null), new Slot(4, null), new Slot(5, null));
            assertEquals(Role.JUNGLE, archive.updateRoles(id, ally, TestDrafts.draft(0).enemy(), Map.of()).ownRole(), "Rollen ändern lässt sie");

            // Vertauschte Seiten: Die eigene Rolle gehörte zum anderen Team und wird unbekannt.
            archive.replaceMatching(draft(6, 7, 8, 9, 10, 1, 2, 3, 4, 5), draft(6, 7, 8, 9, 10, 31, 2, 3, 4, 5));
            assertNull(archive().entries(LIMIT).stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow().ownRole());
        }

        @Test
        void ownRoleIsSetByHandForOldEntries() throws IOException {
            DraftArchive archive = archive();
            String id = archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT).entry().id();
            archive.updateResult(id, FearlessSeries.Result.LOSS);

            DraftArchive.Entry mine = archive.updateOwnRole(id, Role.MIDDLE);
            assertEquals(Role.MIDDLE, mine.ownRole());
            assertEquals(TestDrafts.draft(0), mine.draft(), "Sonst bleibt alles gleich");
            assertEquals(FearlessSeries.Result.LOSS, mine.result());
            assertEquals(Role.MIDDLE, archive().entries(LIMIT).get(0).ownRole(), "Übersteht einen Neustart");

            assertNull(archive.updateOwnRole(id, null).ownRole(), "Zurück auf unbekannt");
            assertFalse(Files.readString(file()).contains("ownRole"), "Ohne Rolle kein Feld");
            assertNull(archive.updateOwnRole("unbekannt", Role.TOP));
        }
    }

    @Nested
    @DisplayName("Ergebnis")
    class Results {

        @Test
        void resultIsSetByHandAndSurvivesRoleChangesAndRestarts() throws IOException {
            DraftArchive archive = archive();
            String id = archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT).entry().id();
            assertNull(archive.entries(LIMIT).get(0).result(), "Neu ohne Ergebnis");
            assertFalse(Files.readString(file()).contains("result"), "Ohne Ergebnis kein Feld (alte Dateien bleiben gleich)");

            DraftArchive.Entry won = archive.updateResult(id, FearlessSeries.Result.WIN);
            assertEquals(FearlessSeries.Result.WIN, won.result());
            assertEquals(TestDrafts.draft(0), won.draft(), "Sonst bleibt alles gleich");
            assertEquals(FearlessSeries.Result.WIN, archive().entries(LIMIT).get(0).result(), "Übersteht einen Neustart");

            List<Slot> ally = List.of(new Slot(1, Role.TOP), new Slot(2, null), new Slot(3, null), new Slot(4, null), new Slot(5, null));
            assertEquals(FearlessSeries.Result.WIN, archive.updateRoles(id, ally, TestDrafts.draft(0).enemy(), Map.of()).result(), "Rollen ändern lässt das Ergebnis");

            assertNull(archive.updateResult(id, null).result(), "Zurück auf offen");
            assertNull(archive().entries(LIMIT).get(0).result());
            assertNull(archive.updateResult("unbekannt", FearlessSeries.Result.LOSS));
        }

        @Test
        void replacedDraftWithSwappedSidesFlipsItsResult() throws IOException {
            DraftArchive archive = archive();
            String id = archive.record(TestDrafts.draft(0), "", null, LIMIT).entry().id();
            archive.updateResult(id, FearlessSeries.Result.WIN);

            // Das Spiel sieht 6..10 als eigenes Team; nach dem Ersetzen gilt dessen Sicht, das Ergebnis dreht sich mit.
            Draft before = draft(6, 7, 8, 9, 10, 1, 2, 3, 4, 5);
            Draft after = draft(6, 7, 8, 9, 10, 31, 2, 3, 4, 5);
            assertEquals(1, archive.replaceMatching(before, after));
            assertEquals(FearlessSeries.Result.LOSS, archive().entries(LIMIT).get(0).result());
        }
    }

    @Nested
    @DisplayName("Löschen und Papierkorb")
    class DeletionAndTrash {

        @Test
        void deleteRemovesOneEntry() throws IOException {
            DraftArchive archive = archive();
            String first = archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT).entry().id();
            archive.record(TestDrafts.draft(20), "16.22.1", null, LIMIT);

            assertTrue(archive.delete(first));
            assertFalse(archive.delete(first));
            assertEquals(List.of(TestDrafts.draft(20)), archive().entries(LIMIT).stream().map(DraftArchive.Entry::draft).toList());
        }

        @Test
        void deletedEntryGoesToTrashAndCanBeRestoredInItsPlace() throws IOException {
            MovableClock clock = new MovableClock(START);
            DraftArchive archive = new DraftArchive(file(), clock);
            String older = archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT).entry().id();
            clock.advance(Duration.ofMinutes(5));
            String newer = archive.record(TestDrafts.draft(20), "16.22.1", null, LIMIT).entry().id();

            assertTrue(archive.delete(older));
            assertEquals(1, archive.entries(LIMIT).size());
            List<Trash.Item<DraftArchive.Entry>> trash = new DraftArchive(file(), clock).trash();
            assertEquals(1, trash.size(), "Papierkorb steht in der Datei");
            assertEquals(older, trash.get(0).value().id());
            assertEquals(clock.instant().plus(Trash.RETENTION), trash.get(0).expiresAt());

            assertTrue(archive.restore(older));
            assertFalse(archive.restore(older), "Nur einmal wiederherstellbar");
            assertEquals(List.of(newer, older), archive.entries(LIMIT).stream().map(DraftArchive.Entry::id).toList(),
                    "Wieder nach Speicherzeitpunkt einsortiert");
            assertTrue(archive.trash().isEmpty());
        }

        @Test
        void trashIsPurgedAfterSevenDays() throws IOException {
            MovableClock clock = new MovableClock(START);
            DraftArchive archive = new DraftArchive(file(), clock);
            String id = archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT).entry().id();
            archive.delete(id);

            clock.advance(Trash.RETENTION.minusMinutes(1));
            assertEquals(1, new DraftArchive(file(), clock).trash().size(), "Kurz vor Ablauf noch da");
            clock.advance(Duration.ofMinutes(1));
            assertTrue(new DraftArchive(file(), clock).trash().isEmpty(), "Nach 7 Tagen weg");
            assertFalse(Files.readString(file()).contains(id), "Auch aus der Datei entfernt");
            assertFalse(new DraftArchive(file(), clock).restore(id));
        }

        @Test
        void trashCanBePurgedSinglyOrEmptiedAndSurvivesNewDrafts() throws IOException {
            DraftArchive archive = archive();
            String a = archive.record(TestDrafts.draft(0), "", null, LIMIT).entry().id();
            String b = archive.record(TestDrafts.draft(20), "", null, LIMIT).entry().id();
            archive.delete(a);
            archive.delete(b);

            archive.record(TestDrafts.draft(40), "", null, LIMIT);
            assertEquals(2, archive.trash().size(), "Neue Drafts lassen den Papierkorb in Ruhe");
            assertEquals(b, archive.trash().get(0).value().id(), "Zuletzt gelöschter zuerst");
            assertTrue(archive.purge(b));
            assertFalse(archive.purge(b));
            assertEquals(1, archive.emptyTrash());
            assertTrue(new DraftArchive(file()).trash().isEmpty());
        }

        @Test
        void draftInTrashDoesNotBlockTheSameDraftAsNew() throws IOException {
            DraftArchive archive = archive();
            String id = archive.record(TestDrafts.draft(0), "", null, LIMIT).entry().id();
            archive.delete(id);
            assertTrue(archive.record(TestDrafts.draft(0), "", null, LIMIT).saved(), "Der Papierkorb zählt nicht für die Varianten-Regel");
        }

        @Test
        void matchingDraftsMoveToTrashAndBackTogether() throws IOException {
            DraftArchive archive = archive();
            String game = archive.record(TestDrafts.draft(0), "", null, LIMIT).entry().id();
            String other = archive.record(TestDrafts.draft(20), "", null, LIMIT).entry().id();
            Draft swapped = draft(6, 7, 8, 9, 10, 1, 2, 3, 4, 5);

            assertEquals(1, archive.deleteMatching(List.of(swapped, TestDrafts.draft(40))), "Auch mit vertauschten Seiten, nur exakt gleiche");
            assertEquals(List.of(other), archive.entries(LIMIT).stream().map(DraftArchive.Entry::id).toList());
            assertEquals(game, archive.trash().get(0).value().id());
            assertEquals(0, archive.deleteMatching(List.of(TestDrafts.draft(40))));

            assertEquals(1, archive.restoreMatching(List.of(TestDrafts.draft(0))));
            assertEquals(2, archive.entries(LIMIT).size());
            assertTrue(archive.trash().isEmpty());
        }
    }

    @Nested
    @DisplayName("Unlesbare Dateien")
    class BrokenFiles {

        @Test
        void unreadableFileIsKeptAsideInsteadOfOverwritten() throws IOException {
            Files.writeString(file(), "{ kaputt");
            DraftArchive archive = archive();

            assertTrue(archive.entries(LIMIT).isEmpty());
            archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT);

            assertEquals("{ kaputt", Files.readString(tmp.resolve("draft-archive.json.bad")));
            assertEquals(1, archive().entries(LIMIT).size());
        }

        @Test
        void validJsonOfTheWrongShapeIsKeptAsideToo() throws IOException {
            for (String content : List.of("[]", "\"x\"", "null", "")) {
                Files.deleteIfExists(tmp.resolve("draft-archive.json.bad"));
                Files.writeString(file(), content);
                DraftArchive archive = archive();
                assertTrue(archive.entries(LIMIT).isEmpty());
                archive.record(TestDrafts.draft(0), "16.22.1", null, LIMIT);
                assertEquals(content, Files.readString(tmp.resolve("draft-archive.json.bad")));
            }
        }

        @Test
        void damagedEntriesAreSkipped() throws IOException {
            Files.writeString(file(), """
                    {"version":1,"entries":[
                      {"id":"a","savedAt":"2026-11-14T12:00:00Z","patch":"16.22.1","ally":[{"champion":1,"role":"TOP"}],"enemy":[],"bans":[]},
                      {"id":"b","savedAt":"2026-11-14T12:00:00Z","patch":"16.22.1",
                       "ally":[{"champion":1,"role":null},{"champion":2},{"champion":3},{"champion":4},{"champion":5}],
                       "enemy":[{"champion":6},{"champion":7},{"champion":8},{"champion":9},{"champion":10}],"bans":[11]}
                    ]}""");

            List<DraftArchive.Entry> entries = archive().entries(LIMIT);

            assertEquals(1, entries.size());
            assertEquals("b", entries.get(0).id());
            assertNull(entries.get(0).draft().ally().get(0).forcedRole());
        }
    }
}
