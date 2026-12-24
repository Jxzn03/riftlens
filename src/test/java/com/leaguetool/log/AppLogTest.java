package com.leaguetool.log;

import com.leaguetool.testutil.MovableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppLogTest {

    private static final System.Logger LOG = System.getLogger("com.leaguetool.probe.Probe");

    @TempDir
    Path home;

    private static long count(String text, String part) {
        return text.lines().filter(line -> line.contains(part)).count();
    }

    @Test
    void startLineNamesVersionsAndSystem() {
        try (TestLog log = TestLog.install(home)) {
            String text = log.text();
            assertTrue(text.contains("INFO log.AppLog: RiftLens "), text);
            assertTrue(text.contains("Java " + Runtime.version()), text);
            assertTrue(text.contains(System.getProperty("os.name")), text);
            assertEquals(Optional.of(home.resolve("logs")), AppLog.folder());
            assertTrue(log.console().contains("RiftLens "), "auch auf das ursprüngliche System.err");
        }
        assertEquals(Optional.empty(), AppLog.folder());
    }

    @Test
    void ownMessagesFromInfoOthersFromWarning() {
        try (TestLog log = TestLog.install(home)) {
            LOG.log(System.Logger.Level.INFO, "eigene Auskunft");
            LOG.log(System.Logger.Level.DEBUG, "eigenes Detail");
            System.getLogger("fremd.Lib").log(System.Logger.Level.INFO, "fremde Auskunft");
            System.getLogger("fremd.Lib").log(System.Logger.Level.WARNING, "fremde Warnung");
            String text = log.text();
            assertTrue(text.contains("INFO probe.Probe: eigene Auskunft"), text);
            assertFalse(text.contains("eigenes Detail"), text);
            assertFalse(text.contains("fremde Auskunft"), text);
            assertTrue(text.contains("WARNING fremd.Lib: fremde Warnung"), text);
        }
    }

    @Test
    void exceptionsComeWithClassAndStack() {
        try (TestLog log = TestLog.install(home)) {
            LOG.log(System.Logger.Level.WARNING, "ging schief", new IOException("Platte voll"));
            String text = log.text();
            assertTrue(text.contains("WARNING probe.Probe: ging schief\n    java.io.IOException: Platte voll\n"), text);
            assertTrue(text.contains("        at com.leaguetool.log.AppLogTest."), text);
        }
    }

    @Test
    void theConfiguredKeyNeverAppears() {
        try (TestLog log = TestLog.install(home)) {
            AppLog.secret(() -> Optional.of("ganz-geheimer-wert"));
            LOG.log(System.Logger.Level.WARNING, "Key ganz-geheimer-wert", new IOException("ganz-geheimer-wert"));
            System.err.println("Key ganz-geheimer-wert");
            assertFalse(log.text().contains("geheimer"), log.text());
            assertFalse(log.console().contains("geheimer"), log.console());
        }
    }

    @Test
    void repetitionsAreSummedUpOnReturnAndAtTheEnd() throws IOException {
        MovableClock clock = new MovableClock(Instant.parse("2026-12-24T10:00:00Z"));
        try (TestLog log = TestLog.install(home, clock)) {
            Runnable fail = () -> LOG.log(System.Logger.Level.WARNING, "immer wieder", new IOException("x"));
            for (int i = 0; i < 4; i++) {
                fail.run();
            }
            assertEquals(1, count(log.text(), "immer wieder"));
            clock.advance(Duration.ofMinutes(11));
            fail.run();
            assertTrue(log.text().contains("WARNING probe.Probe: immer wieder … 3-mal wiederholt"), log.text());
            fail.run();
            assertFalse(log.text().contains("1-mal wiederholt"), log.text());
        }
        String closed = Files.readString(home.resolve("logs").resolve("riftlens.log"));
        assertTrue(closed.contains("immer wieder … 1-mal wiederholt"), closed);
    }

    @Test
    void systemErrGoesFilteredIntoTheFile() {
        try (TestLog log = TestLog.install(home)) {
            System.err.println("Datei Aatrox.json fehlt");
            System.err.print("erste Hälfte ");
            System.err.print("zweite Hälfte\n");
            System.err.printf("Zahl %d%n", 7);
            new IllegalStateException("Spieler Faker\nnoch Chovy").printStackTrace();
            String text = log.text();
            assertTrue(text.contains("WARNING stderr: Datei <Datei>.json fehlt"), text);
            assertTrue(text.contains("WARNING stderr: erste Hälfte zweite Hälfte"), text);
            assertTrue(text.contains("WARNING stderr: Zahl 7"), text);
            assertTrue(text.contains("WARNING stderr: java.lang.IllegalStateException\n    at "), text);
            assertFalse(text.contains("Faker") || text.contains("Chovy") || text.contains("Aatrox"), text);
        }
    }

    @Test
    void uncaughtExceptionsAreLoggedWithTheThreadName() throws InterruptedException {
        try (TestLog log = TestLog.install(home)) {
            Thread thread = Thread.ofPlatform().name("lt-probe").start(() -> {
                throw new IllegalStateException("unerwartet");
            });
            thread.join();
            String text = log.text();
            assertTrue(text.contains("SEVERE log.Uncaught: Unbehandelte Ausnahme in Thread lt-probe"), text);
            assertTrue(text.contains("java.lang.IllegalStateException: unerwartet"), text);
        }
    }

    @Test
    void theSameFailureOnAnotherPoolThreadCountsAsARepetition() throws InterruptedException {
        try (TestLog log = TestLog.install(home)) {
            for (int i = 1; i <= 3; i++) {
                Thread thread = Thread.ofPlatform().name("lt-web-worker-" + i).start(() -> {
                    throw new IllegalStateException("unerwartet");
                });
                thread.join();
            }
            assertEquals(1, count(log.text(), "Unbehandelte Ausnahme"), log.text());
        }
    }

    @Test
    void loggingThatWritesToSystemErrDoesNotLoop() {
        try (TestLog log = TestLog.install(home)) {
            AppLog.secret(() -> {
                System.err.println("aus dem Protokollieren selbst");
                return Optional.empty();
            });
            LOG.log(System.Logger.Level.WARNING, "trotzdem da");
            System.err.println("auch das");
            assertEquals(1, count(log.text(), "trotzdem da"));
            assertEquals(1, count(log.text(), "auch das"));
        }
    }

    @Test
    void anUnusableFolderDoesNotDisturbAnyone() throws IOException {
        Files.writeString(home.resolve("logs"), "Datei statt Ordner");
        try (TestLog log = TestLog.install(home)) {
            LOG.log(System.Logger.Level.WARNING, "nur Konsole", new IOException("x"));
            System.err.println("auch nur Konsole");
            assertTrue(log.console().contains("nur Konsole"), log.console());
        }
        assertEquals("Datei statt Ordner", Files.readString(home.resolve("logs")));
    }

    @Test
    void closingRestoresTheFormerState() {
        Logger root = Logger.getLogger("");
        PrintStream error = System.err;
        Thread.UncaughtExceptionHandler uncaught = Thread.getDefaultUncaughtExceptionHandler();
        Handler[] handlers = root.getHandlers();
        Level level = root.getLevel();
        Level own = Logger.getLogger("com.leaguetool").getLevel();
        TestLog.install(home).close();
        assertSame(error, System.err);
        assertSame(uncaught, Thread.getDefaultUncaughtExceptionHandler());
        assertArrayEquals(handlers, root.getHandlers());
        assertEquals(level, root.getLevel());
        assertEquals(own, Logger.getLogger("com.leaguetool").getLevel());
    }

    @Test
    void installingTwiceDoesNotStack() {
        Handler[] handlers = Logger.getLogger("").getHandlers();
        try (TestLog first = TestLog.install(home.resolve("eins"));
             TestLog second = TestLog.install(home.resolve("zwei"))) {
            LOG.log(System.Logger.Level.WARNING, "einmal");
            assertEquals(1, count(second.text(), "einmal"));
            assertEquals(0, count(first.text(), "einmal"));
            assertEquals(List.of(Optional.of(home.resolve("zwei").resolve("logs"))), List.of(AppLog.folder()));
        }
        assertArrayEquals(handlers, Logger.getLogger("").getHandlers());
    }
}
