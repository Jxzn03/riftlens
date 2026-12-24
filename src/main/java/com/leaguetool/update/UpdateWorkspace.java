package com.leaguetool.update;

import com.leaguetool.util.AtomicFiles;
import com.leaguetool.util.FileTrees;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Properties;

/**
 * Arbeitsordner {@code <home>/update}: Sperre, Protokoll, Downloads, entpacktes Paket und {@code pending.properties}
 * (Zielversion, solange ein Update läuft).
 */
final class UpdateWorkspace {

    private static final System.Logger LOGGER = System.getLogger(UpdateWorkspace.class.getName());

    static final String DIR = "update";
    static final String LOG = "update.log";
    static final String PENDING = "pending.properties";
    static final String STAGING = "staging";
    /** Sperre gegen zwei RiftLens-Prozesse, die gleichzeitig installieren oder aufräumen. */
    static final String LOCK = "update.lock";
    private static final long MAX_LOG = 256 * 1024;

    /** Ergebnis des letzten Updates für die Meldung nach dem Neustart. */
    public record Outcome(boolean ok, String text) {
    }

    private final Path dir;

    UpdateWorkspace(Path home) {
        this.dir = home.resolve(DIR);
    }

    Path dir() {
        return dir;
    }

    Path log() {
        return dir.resolve(LOG);
    }

    Path pending() {
        return dir.resolve(PENDING);
    }

    Path staging() {
        return dir.resolve(STAGING);
    }

    /**
     * Sperrt den Ordner; Schließen gibt die Sperre frei.
     *
     * @return {@code null}, wenn ein anderer Prozess (oder ein anderer Dienst in dieser JVM) sie hält
     */
    FileChannel tryLock() throws IOException {
        Files.createDirectories(dir);
        FileChannel channel = FileChannel.open(dir.resolve(LOCK), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        boolean locked = false;
        try {
            locked = channel.tryLock() != null;
        } catch (OverlappingFileLockException e) {
            // in dieser JVM gesperrt
        } finally {
            if (!locked) {
                channel.close();
            }
        }
        return locked ? channel : null;
    }

    /** Verwirft ein zu groß gewordenes Protokoll. */
    void trimLog() throws IOException {
        if (Files.isRegularFile(log()) && Files.size(log()) > MAX_LOG) {
            Files.delete(log());
        }
    }

    void log(String text) throws IOException {
        Files.createDirectories(dir);
        String line = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) + " " + text + System.lineSeparator();
        Files.writeString(log(), line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    void writePending(Version target) throws IOException {
        Properties props = new Properties();
        props.setProperty("to", target.toString());
        props.setProperty("at", Instant.now().toString());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        props.store(out, "RiftLens-Update");
        // Atomar: Eine halbe Datei meldete beim nächsten Start ein Update, das nie lief.
        AtomicFiles.write(pending(), out.toByteArray());
    }

    /** Entfernt {@code pending.properties} nach einem Abbruch; ein Fehler dabei verdeckt nicht dessen Ursache. */
    void discardPending() {
        try {
            Files.deleteIfExists(pending());
        } catch (IOException e) {
            // der nächste Start meldet dann das gescheiterte Update
            LOGGER.log(System.Logger.Level.WARNING, "pending.properties des Updates nicht entfernt", e);
        }
    }

    /**
     * Nach einem Neustart: Ergebnis des letzten Updates lesen (Erfolg, wenn diese App die Zielversion ist) und Reste
     * (entpackter Ordner, Downloads) entfernen. Das Löschen von {@code pending.properties} ist zugleich das Zeichen an
     * den Updater, dass die neue Version startet. Installiert gerade ein anderer RiftLens-Prozess, bleibt alles liegen.
     *
     * @return {@code null}, wenn kein Update ausstand
     */
    Outcome finishPreviousUpdate(String currentVersion) {
        if (!Files.isDirectory(dir)) {
            return null;
        }
        Outcome outcome = null;
        try (FileChannel lock = tryLock()) {
            if (lock == null) {
                return null;
            }
            if (Files.isRegularFile(pending())) {
                outcome = takePending(currentVersion);
            }
            FileTrees.delete(staging());
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.{zip,part}")) {
                for (Path f : files) {
                    Files.deleteIfExists(f);
                }
            }
        } catch (IOException | RuntimeException e) {
            // beim nächsten Start erneut
        }
        return outcome;
    }

    private Outcome takePending(String currentVersion) throws IOException {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(pending())) {
            props.load(in);
        }
        Files.deleteIfExists(pending());
        String target = props.getProperty("to", "");
        var current = Version.parse(currentVersion);
        boolean ok = current.isPresent() && Version.parse(target).equals(current);
        return new Outcome(ok, ok ? "RiftLens wurde auf " + target + " aktualisiert."
                : "Update auf " + target + " hat nicht geklappt, es läuft weiter "
                        + (currentVersion.isEmpty() ? "die alte Version" : currentVersion) + ". Details: " + log());
    }
}
