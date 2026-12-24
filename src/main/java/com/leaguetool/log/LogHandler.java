package com.leaguetool.log;

import java.io.PrintStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

/** Schreibt jede Meldung gefiltert in die Protokolldatei und zusätzlich auf das ursprüngliche {@code System.err}. */
final class LogHandler extends Handler {

    private static final String OWN = "com.leaguetool.";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private final LogFilter filter;
    private final RotatingFile file;
    private final PrintStream console;
    private final Clock clock;
    private final Repeats repeats;
    private final Formatter formatter = new SimpleFormatter();
    /** Schützt vor Endlosschleifen, wenn das Protokollieren selbst etwas meldet. */
    private final ThreadLocal<Boolean> busy = new ThreadLocal<>();
    /** Folgen Stapelzeilen auf eine unterdrückte Zeile von {@code System.err}, entfallen sie mit ihr. */
    private final ThreadLocal<Boolean> dropFrames = new ThreadLocal<>();

    LogHandler(LogFilter filter, RotatingFile file, PrintStream console, Clock clock) {
        this.filter = filter;
        this.file = file;
        this.console = console;
        this.clock = clock;
        this.repeats = new Repeats(clock);
        setLevel(Level.ALL);
    }

    @Override
    public void publish(LogRecord record) {
        if (record == null || busy.get() != null || !wanted(record)) {
            return;
        }
        busy.set(true);
        try {
            String logger = record.getLoggerName() == null ? "" : record.getLoggerName();
            String head = record.getLevel().getName() + " "
                    + filter.text(logger.startsWith(OWN) ? logger.substring(OWN.length()) : logger) + ": "
                    + filter.text(formatter.formatMessage(record));
            Throwable thrown = record.getThrown();
            // Threads eines Pools tragen laufende Nummern; bei unbehandelten Ausnahmen zählen sie nicht zum Merkmal.
            String key = logger.equals(AppLog.UNCAUGHT_LOGGER) ? head.replaceAll("\\d+", "") : head;
            key = thrown == null ? key : key + "|" + thrown.getClass().getName() + "|" + filter.topFrame(thrown);
            emit(key, head, thrown == null ? head : head + "\n" + filter.throwable(thrown));
        } catch (Throwable e) {
            write(stamped(LogFilter.FAILED));
        } finally {
            busy.remove();
        }
    }

    /** Ein Fehler der Oberfläche; die Werte kommen ungeprüft aus dem Browser. */
    void uiError(String kind, String view, String name, String message, String stack) {
        if (busy.get() != null) {
            return;
        }
        busy.set(true);
        try {
            LogFilter.UiEntry entry = filter.uiError(kind, view, name, message, stack);
            String head = "WARNING ui: " + entry.head();
            StringBuilder text = new StringBuilder(head);
            entry.frames().forEach(frame -> text.append("\n    ").append(frame));
            emit(entry.frames().isEmpty() ? head : head + "|" + entry.frames().getFirst(), head, text.toString());
        } catch (Throwable e) {
            write(stamped(LogFilter.FAILED));
        } finally {
            busy.remove();
        }
    }

    /** Ausgabe auf dem ersetzten {@code System.err}. */
    void errorOutput(String chunk) {
        if (busy.get() != null) {
            console.println(chunk); // entsteht beim Protokollieren selbst: nur auf die Konsole
            return;
        }
        busy.set(true);
        try {
            for (LogFilter.ErrorLine line : filter.errorLines(chunk)) {
                if (!line.frame()) {
                    String head = "WARNING stderr: " + line.text();
                    dropFrames.set(!emit(head, head, head));
                } else if (!Boolean.TRUE.equals(dropFrames.get())) {
                    synchronized (this) {
                        write("    " + line.text());
                    }
                }
            }
        } catch (Throwable e) {
            write(stamped(LogFilter.FAILED));
        } finally {
            busy.remove();
        }
    }

    /** Eigene Meldungen ab INFO, alles andere ab WARNING. */
    private static boolean wanted(LogRecord record) {
        String logger = record.getLoggerName();
        Level least = logger != null && logger.startsWith(OWN) ? Level.INFO : Level.WARNING;
        return record.getLevel().intValue() >= least.intValue();
    }

    private synchronized boolean emit(String key, String head, String entry) {
        Optional<List<String>> summaries = repeats.admit(key, head);
        if (summaries.isEmpty()) {
            return false;
        }
        summaries.get().forEach(summary -> write(stamped(summary)));
        write(stamped(entry));
        return true;
    }

    private String stamped(String entry) {
        return TIME.format(LocalDateTime.now(clock)) + " " + entry;
    }

    private void write(String entry) {
        file.append(entry);
        console.println(entry);
    }

    /** Schreibt die offenen Wiederholungszähler. */
    @Override
    public synchronized void flush() {
        repeats.drain().forEach(summary -> write(stamped(summary)));
        console.flush();
    }

    @Override
    public void close() {
        flush();
    }
}
