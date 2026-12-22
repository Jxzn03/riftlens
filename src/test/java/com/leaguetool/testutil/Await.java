package com.leaguetool.testutil;

import java.time.Duration;

/** Wartet auf etwas, das ein anderer Thread erledigt, statt eine feste Zeit zu schlafen. */
public final class Await {

    private static final Duration LIMIT = Duration.ofSeconds(20);
    private static final long POLL_MILLIS = 10;

    /** Bedingung, die beim Prüfen auch Dateien lesen darf. */
    @FunctionalInterface
    public interface Condition {
        boolean met() throws Exception;
    }

    private Await() {
    }

    /** Kehrt zurück, sobald {@code condition} gilt; nach 20 s scheitert der Test mit {@code what}. */
    public static void until(String what, Condition condition) throws Exception {
        long end = System.nanoTime() + LIMIT.toNanos();
        while (!condition.met()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("Zeitüberschreitung: " + what);
            }
            Thread.sleep(POLL_MILLIS);
        }
    }
}
