package com.leaguetool.log;

import com.leaguetool.testutil.MovableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RepeatsTest {

    private final MovableClock clock = new MovableClock(Instant.parse("2026-12-24T10:00:00Z"));
    private final Repeats repeats = new Repeats(clock);

    private static final Optional<List<String>> WRITE = Optional.of(List.of());
    private static final Optional<List<String>> SKIP = Optional.empty();

    @Test
    void repetitionsWithinTenMinutesAreCountedAndReportedAfterwards() {
        assertEquals(WRITE, repeats.admit("a", "A"));
        assertEquals(SKIP, repeats.admit("a", "A"));
        clock.advance(Duration.ofMinutes(9));
        assertEquals(SKIP, repeats.admit("a", "A"));
        assertEquals(WRITE, repeats.admit("b", "B"));
        clock.advance(Duration.ofMinutes(1));
        assertEquals(Optional.of(List.of("A … 2-mal wiederholt")), repeats.admit("a", "A"));
        assertEquals(SKIP, repeats.admit("a", "A"));
    }

    @Test
    void drainReportsOpenCountsOnce() {
        repeats.admit("a", "A");
        repeats.admit("a", "A");
        repeats.admit("b", "B");
        assertEquals(List.of("A … 1-mal wiederholt"), repeats.drain());
        assertEquals(List.of(), repeats.drain());
    }

    @Test
    void theTableIsLimitedAndAnEvictedCountIsNotLost() {
        repeats.admit("alt", "ALT");
        repeats.admit("alt", "ALT");
        for (int i = 1; i < Repeats.LIMIT; i++) {
            assertEquals(WRITE, repeats.admit("k" + i, "K"));
        }
        assertEquals(Optional.of(List.of("ALT … 1-mal wiederholt")), repeats.admit("neu", "NEU"));
        assertEquals(WRITE, repeats.admit("alt", "ALT"));
    }
}
