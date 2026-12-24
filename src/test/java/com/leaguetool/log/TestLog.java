package com.leaguetool.log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.locks.LockSupport;

/**
 * Richtet für einen Test das Protokoll ein und stellt beim Schließen {@code System.err}, Handler, Stufen und den Handler
 * für unbehandelte Ausnahmen wieder her. Die Konsolenausgabe wird dabei mitgeschnitten.
 */
public final class TestLog implements AutoCloseable {

    private final Path home;
    private final PrintStream originalError = System.err;
    private final ByteArrayOutputStream console = new ByteArrayOutputStream();
    private final AppLog.Installation installation;

    private TestLog(Path home, Clock clock) {
        this.home = home;
        System.setErr(new PrintStream(console, true, StandardCharsets.UTF_8));
        installation = AppLog.attach(home, clock);
    }

    public static TestLog install(Path home) {
        return new TestLog(home, Clock.systemDefaultZone());
    }

    public static TestLog install(Path home, Clock clock) {
        return new TestLog(home, clock);
    }

    public Path file() {
        return home.resolve("logs").resolve("riftlens.log");
    }

    /** Inhalt der Protokolldatei; leer, wenn es sie nicht gibt. */
    public String text() {
        // Unter Windows sperrt ein laufender Schreibvorgang auch Leser: kurz wiederholen.
        long end = System.nanoTime() + 2_000_000_000L;
        while (true) {
            try {
                return Files.isRegularFile(file()) ? Files.readString(file()) : "";
            } catch (IOException e) {
                if (System.nanoTime() > end) {
                    throw new AssertionError(e);
                }
                LockSupport.parkNanos(1_000_000);
            }
        }
    }

    /** Was zusätzlich auf das ursprüngliche {@code System.err} ging. */
    public String console() {
        return console.toString(StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        installation.close();
        System.setErr(originalError);
    }
}
