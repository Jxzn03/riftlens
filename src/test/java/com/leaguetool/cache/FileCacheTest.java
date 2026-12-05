package com.leaguetool.cache;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ConnectException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileCacheTest {

    @TempDir
    Path tmp;

    @Test
    void writesAndReadsPerPatch() throws IOException {
        FileCache cache = new FileCache(tmp);
        cache.writeText("16.22.1", "data/en_US/item.json", "{}");
        assertEquals("{}", cache.readText("16.22.1", "data/en_US/item.json").orElseThrow());
        assertTrue(cache.readText("16.21.1", "data/en_US/item.json").isEmpty());
        assertTrue(Files.isRegularFile(tmp.resolve("16.22.1/data/en_US/item.json")));
    }

    @Test
    void entriesFromBeforeAPatchChangeAreStaleButRemainFallback() throws IOException {
        FileCache cache = new FileCache(tmp);
        cache.writeText(FileCache.GLOBAL, "wiki/x.json", "alt");
        Files.setLastModifiedTime(cache.pathFor(FileCache.GLOBAL, "wiki/x.json"),
                java.nio.file.attribute.FileTime.from(java.time.Instant.now().minusSeconds(3600)));
        java.time.Instant patchChange = java.time.Instant.now().minusSeconds(60);

        assertTrue(cache.isFresh(FileCache.GLOBAL, "wiki/x.json", Duration.ofDays(3), null));
        assertFalse(cache.isFresh(FileCache.GLOBAL, "wiki/x.json", Duration.ofDays(3), patchChange));

        FileCache.CacheResult offline = cache.getFreshOrStale(FileCache.GLOBAL, "wiki/x.json", Duration.ofDays(3), patchChange,
                () -> { throw new ConnectException("offline"); });
        assertEquals("alt", offline.content());
        assertTrue(offline.stale(), "ohne Netz bleibt der alte Eintrag nutzbar");

        FileCache.CacheResult online = cache.getFreshOrStale(FileCache.GLOBAL, "wiki/x.json", Duration.ofDays(3), patchChange,
                () -> "neu");
        assertEquals("neu", online.content());
        assertTrue(cache.isFresh(FileCache.GLOBAL, "wiki/x.json", Duration.ofDays(3), patchChange));
    }

    @Test
    void freshOrStaleFallsBackToStaleEntry() throws IOException {
        FileCache cache = new FileCache(tmp);
        cache.writeText(FileCache.GLOBAL, "v.json", "old");
        // frisch → kein Abruf
        FileCache.CacheResult fresh = cache.getFreshOrStale(FileCache.GLOBAL, "v.json", Duration.ofHours(1),
                () -> {
                    throw new AssertionError("darf nicht aufgerufen werden");
                });
        assertEquals("old", fresh.content());
        assertFalse(fresh.stale());

        // veraltet + Netzfehler → alter Eintrag
        FileCache.CacheResult stale = cache.getFreshOrStale(FileCache.GLOBAL, "v.json", Duration.ZERO,
                () -> {
                    throw new ConnectException("offline");
                });
        assertEquals("old", stale.content());
        assertTrue(stale.stale());

        // veraltet + Netz ok → neuer Inhalt
        FileCache.CacheResult updated = cache.getFreshOrStale(FileCache.GLOBAL, "v.json", Duration.ZERO, () -> "new");
        assertEquals("new", updated.content());
        assertEquals("new", cache.readText(FileCache.GLOBAL, "v.json").orElseThrow());
    }

    @Test
    void writeFailureKeepsTheFreshlyFetchedContent() throws IOException {
        FileCache cache = new FileCache(tmp);
        // Eine Datei an Stelle des Ordners: Das Schreiben des Eintrags schlägt fehl.
        Files.createDirectories(tmp.resolve(FileCache.GLOBAL));
        Files.writeString(tmp.resolve(FileCache.GLOBAL).resolve("blocked"), "keine Ordner");
        int[] fetches = {0};
        FileCache.CacheResult result = cache.getFreshOrStale(FileCache.GLOBAL, "blocked/x.json", Duration.ofHours(1),
                () -> {
                    fetches[0]++;
                    return "frisch";
                });
        assertEquals("frisch", result.content());
        assertFalse(result.fromCache());
        assertFalse(result.stale());
        assertEquals(1, fetches[0], "genau ein Abruf");
    }

    @Test
    void entryDeletedWhileReadingIsFetchedInsteadOfFailing() throws Exception {
        FileCache cache = new FileCache(tmp);
        Path file = cache.pathFor(FileCache.GLOBAL, "race.json");
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        // Ein zweiter Thread löscht den Eintrag laufend (wie DDragonClient beim Aufräumen).
        Thread deleter = Thread.ofPlatform().daemon().start(() -> {
            while (!stop.get()) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // Windows: Datei gerade geöffnet
                }
            }
        });
        try {
            long end = System.nanoTime() + 300_000_000L;
            while (System.nanoTime() < end) {
                try {
                    cache.writeText(FileCache.GLOBAL, "race.json", "alt");
                    String content = cache.getFreshOrStale(FileCache.GLOBAL, "race.json", Duration.ofHours(1), () -> "neu").content();
                    assertTrue(content.equals("alt") || content.equals("neu"), content);
                } catch (IOException ignored) {
                    // echte Ein-/Ausgabefehler (z. B. Löschen läuft unter Windows) sind erlaubt, nur keine Laufzeitfehler
                }
            }
        } finally {
            stop.set(true);
            deleter.join(2000);
        }
    }

    @Test
    void freshOrStaleWithoutEntryRethrows() {
        FileCache cache = new FileCache(tmp);
        assertThrows(ConnectException.class, () -> cache.getFreshOrStale(FileCache.GLOBAL, "missing.json",
                Duration.ofHours(1), () -> {
                    throw new ConnectException("offline");
                }));
    }

    @Test
    void listsCachedPatchesNewestFirst() throws IOException {
        FileCache cache = new FileCache(tmp);
        cache.writeText("16.9.1", "x", "1");
        cache.writeText("16.22.1", "x", "1");
        cache.writeText("16.10.1", "x", "1");
        cache.writeText(FileCache.GLOBAL, "x", "1");
        assertEquals(List.of("16.22.1", "16.10.1", "16.9.1"), cache.cachedPatches());
    }

    @Test
    void prunesPatchesOlderThanCurrentAndOneFallback() throws IOException {
        FileCache cache = new FileCache(tmp);
        for (String patch : List.of("16.20.1", "16.21.1", "16.22.1", "16.23.1", "16.24.1")) {
            cache.writeText(patch, "img/item/1001.png", "x");
            cache.writeText(patch, "data/en_US/item.json", "{}");
        }
        cache.writeText(FileCache.GLOBAL, "wiki/x.json", "1");
        Files.createDirectories(tmp.resolve("lolpatch_7.20")); // keine reguläre Version: bleibt

        // Aktuell 16.23.1 (z. B. offline geladen): 16.24.1 ist neuer und bleibt, dazu ein älterer als Rückfall.
        assertEquals(List.of("16.21.1", "16.20.1"), cache.prunePatches("16.23.1", 1));
        assertEquals(List.of("16.24.1", "16.23.1", "16.22.1"), cache.cachedPatches());
        assertFalse(Files.exists(tmp.resolve("16.21.1")), "Ordner samt Unterordnern gelöscht");
        assertTrue(cache.contains(FileCache.GLOBAL, "wiki/x.json"));
        assertTrue(Files.isDirectory(tmp.resolve("lolpatch_7.20")));
        assertEquals(List.of(), cache.prunePatches("16.23.1", 1), "nichts mehr zu löschen");
        assertEquals(List.of(), cache.prunePatches("ungültig", 1));
    }

    @Test
    void listsFileNamesOfADirectory() throws IOException {
        FileCache cache = new FileCache(tmp);
        cache.writeText(FileCache.GLOBAL, "dir/a.json", "1");
        cache.writeText(FileCache.GLOBAL, "dir/sub/b.json", "1");
        assertEquals(List.of("a.json"), cache.list(FileCache.GLOBAL, "dir"));
        assertEquals(List.of(), cache.list(FileCache.GLOBAL, "missing"));
    }

    @Test
    void rejectsPathTraversal() {
        FileCache cache = new FileCache(tmp);
        assertThrows(IllegalArgumentException.class, () -> cache.pathFor("16.22.1", "../../etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> cache.pathFor("..", "x"));
        assertTrue(cache.pathFor("16.22.1", "img/champion/Ahri.png").startsWith(tmp.toAbsolutePath().normalize()));
    }

    /** Schreibt einen Eintrag mit festem Änderungszeitpunkt (Sekunden nach {@code base}). */
    private static void write(FileCache cache, String key, int bytes, java.time.Instant base, int seconds) throws IOException {
        Path p = cache.writeBytes(FileCache.GLOBAL, key, new byte[bytes]);
        Files.setLastModifiedTime(p, java.nio.file.attribute.FileTime.from(base.plusSeconds(seconds)));
    }

    @Test
    void pruneKeepsNewestWithinCountSizeAndAge() throws IOException {
        FileCache cache = new FileCache(tmp);
        java.time.Instant base = java.time.Instant.parse("2026-12-01T00:00:00Z");
        write(cache, "riot/participants/A.json.gz", 10, base, 1);
        write(cache, "riot/participants/B.json.gz", 10, base, 2);
        write(cache, "riot/participants/sub/C.json.gz", 10, base, 3);
        write(cache, "riot/participants/D.json.gz", 10, base, 4);
        write(cache, "riot/history/X.json.gz", 10, base, 0);
        Files.writeString(cache.pathFor(FileCache.GLOBAL, "riot/participants/E.json.gz123.tmp"), "laufend");

        int removed = cache.prune(FileCache.GLOBAL, new FileCache.Limit("riot/participants", 2, 1000, null), base, k -> false);

        assertEquals(2, removed);
        assertTrue(cache.contains(FileCache.GLOBAL, "riot/participants/D.json.gz"));
        assertTrue(cache.contains(FileCache.GLOBAL, "riot/participants/sub/C.json.gz"), "Unterordner zählen mit");
        assertFalse(cache.contains(FileCache.GLOBAL, "riot/participants/A.json.gz"));
        assertTrue(cache.contains(FileCache.GLOBAL, "riot/participants/E.json.gz123.tmp"), "laufendes Schreiben bleibt");
        assertTrue(cache.contains(FileCache.GLOBAL, "riot/history/X.json.gz"), "andere Ordner bleiben");

        cache.prune(FileCache.GLOBAL, new FileCache.Limit("riot/participants", 10, 15, null), base, k -> false);
        assertTrue(cache.contains(FileCache.GLOBAL, "riot/participants/D.json.gz"));
        assertFalse(cache.contains(FileCache.GLOBAL, "riot/participants/sub/C.json.gz"), "Größengrenze");

        cache.prune(FileCache.GLOBAL, new FileCache.Limit("riot", 10, 1000, Duration.ofSeconds(2)), base.plusSeconds(3), k -> false);
        assertTrue(cache.contains(FileCache.GLOBAL, "riot/participants/D.json.gz"));
        assertFalse(cache.contains(FileCache.GLOBAL, "riot/history/X.json.gz"), "Altersgrenze");
    }

    @Test
    void pruneSkipsProtectedEntriesAndTouchRanksFirst() throws IOException {
        FileCache cache = new FileCache(tmp);
        java.time.Instant base = java.time.Instant.parse("2026-12-01T00:00:00Z");
        write(cache, "riot/history/own.json.gz", 10, base, 1);
        write(cache, "riot/history/old.json.gz", 10, base, 2);
        write(cache, "riot/history/new.json.gz", 10, base, 3);
        cache.touch(FileCache.GLOBAL, "riot/history/old.json.gz");

        cache.prune(FileCache.GLOBAL, new FileCache.Limit("riot/history", 1, 1000, null), base,
                "riot/history/own.json.gz"::equals);

        assertTrue(cache.contains(FileCache.GLOBAL, "riot/history/own.json.gz"), "geschützt (eigenes Konto)");
        assertTrue(cache.contains(FileCache.GLOBAL, "riot/history/old.json.gz"), "zuletzt benutzt");
        assertFalse(cache.contains(FileCache.GLOBAL, "riot/history/new.json.gz"));
        assertEquals(0, cache.prune(FileCache.GLOBAL, new FileCache.Limit("fehlt", 1, 1, null), base, k -> false));
    }
}
