package com.leaguetool.log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;

/**
 * Protokolldatei mit fester Grenze: {@code riftlens.log}, beim Überschreiten wandert ihr Inhalt nach
 * {@code riftlens.1.log} (ersetzt die alte). Mehr als zwei Dateien gibt es nie.
 *
 * <p>Jeder Eintrag öffnet, sperrt, hängt an und schließt, damit sich mehrere Programminstanzen nicht in die Quere
 * kommen. Der Wechsel kopiert deshalb unter der Sperre und leert die Datei, statt sie umzubenennen. Jeder Fehler wird
 * geschluckt: Das Protokoll darf die App nie stören.
 */
final class RotatingFile {

    static final String NAME = "riftlens.log";
    static final String PREVIOUS_NAME = "riftlens.1.log";
    static final long MAX_BYTES = 1024 * 1024;
    static final int MAX_ENTRY = 16 * 1024;

    private static final long LOCK_WAIT_NANOS = 50_000_000;
    private static final long LOCK_PAUSE_NANOS = 1_000_000;
    /** Nach vergeblichem Warten versuchen es die folgenden Einträge so lange nur einmal. */
    private static final long NO_WAIT_NANOS = 5_000_000_000L;
    private static final byte[] CUT = "…\n".getBytes(StandardCharsets.UTF_8);
    /** Dateisperren gelten je JVM; innerhalb dieser stellen sich die Threads hier an. */
    private static final Object JVM_LOCK = new Object();
    /** Zeitpunkt des letzten vergeblichen Wartens; nur unter {@link #JVM_LOCK}. */
    private static Long gaveUp;

    private final Path folder;
    private final long maxBytes;

    RotatingFile(Path folder) {
        this(folder, MAX_BYTES);
    }

    RotatingFile(Path folder, long maxBytes) {
        this.folder = folder;
        this.maxBytes = maxBytes;
    }

    /** Hängt einen Eintrag an; scheitert das, fehlt er eben. */
    void append(String entry) {
        // Ein unterbrochener Thread bekäme sonst beim Öffnen des Kanals sofort eine Ausnahme.
        boolean interrupted = Thread.interrupted();
        try {
            byte[] bytes = bytes(entry);
            synchronized (JVM_LOCK) {
                write(bytes);
            }
        } catch (IOException | RuntimeException e) {
            // schreibgeschützt, Platte voll, "logs" ist eine Datei: nichts zu tun, die App läuft weiter
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void write(byte[] bytes) throws IOException {
        Files.createDirectories(folder);
        try (FileChannel channel = FileChannel.open(folder.resolve(NAME), StandardOpenOption.CREATE,
                StandardOpenOption.READ, StandardOpenOption.WRITE);
             FileLock lock = lock(channel)) {
            if (lock == null) {
                return;
            }
            long end = channel.size();
            if (end + bytes.length > maxBytes) {
                keepPrevious(channel, Math.min(end, maxBytes));
                channel.truncate(0);
                end = 0;
            }
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) {
                end += channel.write(buffer, end);
            }
        }
    }

    /** Geht das nicht, ist der alte Inhalt verloren; die Grenze gilt trotzdem. */
    private void keepPrevious(FileChannel current, long size) {
        try (FileChannel previous = FileChannel.open(folder.resolve(PREVIOUS_NAME), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            long done = 0;
            while (done < size) {
                long copied = current.transferTo(done, size - done, previous);
                if (copied <= 0) {
                    break;
                }
                done += copied;
            }
        } catch (IOException | RuntimeException e) {
            // siehe oben
        }
    }

    /** Sperre einer anderen Instanz: kurz warten, aber nie hängen bleiben. */
    private static FileLock lock(FileChannel channel) throws IOException {
        long start = System.nanoTime();
        boolean wait = gaveUp == null || start - gaveUp > NO_WAIT_NANOS;
        while (true) {
            FileLock lock = channel.tryLock();
            if (lock != null) {
                gaveUp = null;
                return lock;
            }
            if (!wait) {
                return null;
            }
            if (System.nanoTime() - start > LOCK_WAIT_NANOS) {
                gaveUp = System.nanoTime();
                return null;
            }
            LockSupport.parkNanos(LOCK_PAUSE_NANOS);
        }
    }

    private byte[] bytes(String entry) {
        byte[] all = (entry + "\n").getBytes(StandardCharsets.UTF_8);
        int max = (int) Math.min(MAX_ENTRY, maxBytes);
        if (all.length <= max) {
            return all;
        }
        int end = Math.max(0, max - CUT.length);
        while (end > 0 && (all[end] & 0xC0) == 0x80) {
            end--; // kein halbes Zeichen
        }
        byte[] cut = Arrays.copyOf(all, end + CUT.length);
        System.arraycopy(CUT, 0, cut, end, CUT.length);
        return cut;
    }
}
