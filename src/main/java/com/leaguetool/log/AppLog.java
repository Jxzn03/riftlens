package com.leaguetool.log;

import com.leaguetool.util.AppVersion;

import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Protokolldatei {@code <home>/logs/riftlens.log}: Die App läuft unter {@code javaw} ohne Konsole, Meldungen gingen
 * sonst verloren. Gesammelt werden {@code java.util.logging} (darüber auch {@code System.Logger}), unbehandelte
 * Ausnahmen und {@code System.err}; jede Zeile geht durch {@link LogFilter}. Ohne {@link #install} bleibt alles beim
 * Verhalten des JDK.
 */
public final class AppLog {

    static final String UNCAUGHT_LOGGER = "com.leaguetool.log.Uncaught";

    private static final String FOLDER = "logs";
    private static final Logger ROOT = Logger.getLogger("");
    /** Fest gehalten: java.util.logging hält Logger samt Stufe nur schwach. */
    private static final Logger OWN = Logger.getLogger("com.leaguetool");
    private static final Logger LOG = Logger.getLogger(AppLog.class.getName());
    private static final Logger UNCAUGHT = Logger.getLogger(UNCAUGHT_LOGGER);

    private static Installation current;

    private AppLog() {
    }

    /** Richtet das Protokoll unter {@code home} ein; so früh wie möglich aufrufen. */
    public static synchronized void install(Path home) {
        attach(home, Clock.systemDefaultZone());
    }

    /** Ordner der Protokolldateien; leer, solange kein Protokoll eingerichtet ist. */
    public static synchronized Optional<Path> folder() {
        return Optional.ofNullable(current).map(installation -> installation.folder);
    }

    /** Der eingestellte Riot-Key, damit er nie im Protokoll landet (nach dem Laden der Einstellungen setzen). */
    public static synchronized void secret(Supplier<Optional<String>> key) {
        if (current != null) {
            current.filter.secret(key);
        }
    }

    /**
     * Ein Fehler aus der Oberfläche. Die Werte sind beliebiger Text aus dem Browser und werden nur gefiltert
     * geschrieben; ohne eingerichtetes Protokoll geschieht nichts.
     */
    public static void uiError(String kind, String view, String name, String message, String stack) {
        Installation installation;
        synchronized (AppLog.class) {
            installation = current;
        }
        if (installation != null) {
            installation.handler.uiError(kind, view, name, message, stack);
        }
    }

    /** Wie {@link #install}, mit Uhr und Rückweg für Tests. */
    static synchronized Installation attach(Path home, Clock clock) {
        if (current != null) {
            current.close();
        }
        current = new Installation(home.resolve(FOLDER), clock);
        LOG.info(() -> "RiftLens " + (AppVersion.get().isEmpty() ? "(Version unbekannt)" : AppVersion.get())
                + " gestartet " + OffsetDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)
                + ", Java " + Runtime.version() + ", " + System.getProperty("os.name") + " "
                + System.getProperty("os.version"));
        return current;
    }

    /** Eingerichtetes Protokoll; {@link #close} stellt den vorigen Zustand wieder her. */
    static final class Installation implements AutoCloseable {

        private final Path folder;
        private final LogFilter filter = new LogFilter(System.getProperty("user.home"));
        private final LogHandler handler;
        private final List<Handler> replaced = new ArrayList<>();
        private final Level rootLevel = ROOT.getLevel();
        private final Level ownLevel = OWN.getLevel();
        private final PrintStream originalError = System.err;
        private final Thread.UncaughtExceptionHandler originalUncaught = Thread.getDefaultUncaughtExceptionHandler();
        private final Thread shutdown;

        private Installation(Path folder, Clock clock) {
            this.folder = folder;
            String env = System.getenv("RIOT_API_KEY");
            filter.secret(() -> Optional.ofNullable(env));
            handler = new LogHandler(filter, new RotatingFile(folder), originalError, clock);
            for (Handler existing : ROOT.getHandlers()) {
                ROOT.removeHandler(existing);
                replaced.add(existing);
            }
            ROOT.addHandler(handler);
            ROOT.setLevel(Level.WARNING);
            OWN.setLevel(Level.INFO);
            System.setErr(new ErrorStream(handler::errorOutput));
            Thread.setDefaultUncaughtExceptionHandler((thread, error) ->
                    UNCAUGHT.log(Level.SEVERE, "Unbehandelte Ausnahme in Thread " + thread.getName(), error));
            shutdown = new Thread(handler::flush, "lt-log");
            Runtime.getRuntime().addShutdownHook(shutdown);
        }

        @Override
        public void close() {
            synchronized (AppLog.class) {
                if (current != this) {
                    return;
                }
                current = null;
                handler.flush();
                System.setErr(originalError);
                Thread.setDefaultUncaughtExceptionHandler(originalUncaught);
                ROOT.removeHandler(handler);
                replaced.forEach(ROOT::addHandler);
                ROOT.setLevel(rootLevel);
                OWN.setLevel(ownLevel);
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdown);
                } catch (IllegalStateException e) {
                    // Die JVM beendet sich gerade.
                }
            }
        }
    }
}
