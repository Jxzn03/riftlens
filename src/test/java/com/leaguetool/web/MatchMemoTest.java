package com.leaguetool.web;

import com.leaguetool.cache.FileCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Gemerkte Ergebnisse je Match: gültig nach Dateistand, begrenzt. */
class MatchMemoTest {

    @TempDir
    Path home;
    private FileCache cache;
    private final AtomicInteger reads = new AtomicInteger();

    @BeforeEach
    void setUp() {
        cache = new FileCache(home);
    }

    private void write(String key, String content) throws IOException {
        cache.writeText(FileCache.GLOBAL, key, content);
    }

    private Optional<Integer> ask(MatchMemo<Integer> memo, String key, int champion, Set<String> puuids) {
        return memo.get(cache, List.of(key, key + ".timeline"), champion, puuids, () -> Optional.of(reads.incrementAndGet()));
    }

    @Test
    void readsAgainOnlyWhenOneOfTheFilesChanges() throws IOException {
        MatchMemo<Integer> memo = new MatchMemo<>(10);
        write("a", "1");
        assertEquals(1, ask(memo, "a", 1, Set.of("p")).orElseThrow());
        assertEquals(1, ask(memo, "a", 1, Set.of("p")).orElseThrow());

        write("a", "22");
        assertEquals(2, ask(memo, "a", 1, Set.of("p")).orElseThrow(), "andere Größe");
        Files.setLastModifiedTime(cache.pathFor(FileCache.GLOBAL, "a"), FileTime.fromMillis(1000));
        assertEquals(3, ask(memo, "a", 1, Set.of("p")).orElseThrow(), "andere Zeit");
        write("a.timeline", "neu");
        assertEquals(4, ask(memo, "a", 1, Set.of("p")).orElseThrow(), "zweite Datei kam dazu");
        assertEquals(4, ask(memo, "a", 1, Set.of("p")).orElseThrow());
    }

    @Test
    void championAndAccountsAreSeparate() throws IOException {
        MatchMemo<Integer> memo = new MatchMemo<>(10);
        write("a", "1");
        assertEquals(1, ask(memo, "a", 1, Set.of("p")).orElseThrow());
        assertEquals(2, ask(memo, "a", 2, Set.of("p")).orElseThrow());
        assertEquals(3, ask(memo, "a", 1, Set.of("q")).orElseThrow());
        assertEquals(1, ask(memo, "a", 1, Set.of("p")).orElseThrow());
    }

    @Test
    void unreadableMatchesAreAskedAgain() throws IOException {
        MatchMemo<Integer> memo = new MatchMemo<>(10);
        write("a", "1");
        assertEquals(Optional.empty(), memo.get(cache, List.of("a"), 1, Set.of("p"), () -> null));
        assertEquals(0, memo.size());
        assertEquals(1, memo.get(cache, List.of("a"), 1, Set.of("p"), () -> Optional.of(1)).orElseThrow());
    }

    @Test
    void missingMatchesAreNotKeptAndTheOldestFallOut() throws IOException {
        MatchMemo<Integer> memo = new MatchMemo<>(2);
        ask(memo, "fehlt", 1, Set.of());
        assertEquals(0, memo.size());
        for (String key : List.of("a", "b", "c")) {
            write(key, key);
            ask(memo, key, 1, Set.of());
        }
        assertEquals(2, memo.size());
    }
}
