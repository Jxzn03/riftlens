package com.leaguetool.log;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RotatingFileTest {

    @TempDir
    Path home;

    private Path logs() {
        return home.resolve("logs");
    }

    private Path file(String name) {
        return logs().resolve(name);
    }

    private List<String> names() throws IOException {
        try (Stream<Path> files = Files.list(logs())) {
            return files.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void entriesAreAppendedAsUtf8() throws IOException {
        RotatingFile log = new RotatingFile(logs());
        log.append("Größe 1");
        new RotatingFile(logs()).append("zwei");
        assertEquals("Größe 1\nzwei\n", Files.readString(file("riftlens.log"), StandardCharsets.UTF_8));
    }

    @Test
    void fullFileMovesToThePreviousOneAndNeverMoreThanTwoExist() throws IOException {
        RotatingFile log = new RotatingFile(logs(), 100);
        String a = "a".repeat(59);
        String b = "b".repeat(59);
        String c = "c".repeat(59);
        log.append(a);
        log.append(b);
        assertEquals(b + "\n", Files.readString(file("riftlens.log")));
        assertEquals(a + "\n", Files.readString(file("riftlens.1.log")));
        log.append(c);
        assertEquals(c + "\n", Files.readString(file("riftlens.log")));
        assertEquals(b + "\n", Files.readString(file("riftlens.1.log")));
        assertEquals(List.of("riftlens.1.log", "riftlens.log"), names());
    }

    @Test
    void theDefaultLimitIsOneMegabytePerFile() throws IOException {
        RotatingFile log = new RotatingFile(logs());
        String entry = "x".repeat(10_000);
        for (int i = 0; i < 250; i++) {
            log.append(entry);
        }
        assertEquals(List.of("riftlens.1.log", "riftlens.log"), names());
        for (String name : names()) {
            assertTrue(Files.size(file(name)) <= RotatingFile.MAX_BYTES, name);
        }
    }

    @Test
    void oneEntryIsCappedWithoutSplittingACharacter() throws IOException {
        new RotatingFile(logs()).append("€".repeat(20_000));
        byte[] written = Files.readAllBytes(file("riftlens.log"));
        assertTrue(written.length <= RotatingFile.MAX_ENTRY, Integer.toString(written.length));
        String text = new String(written, StandardCharsets.UTF_8);
        assertArrayEquals(written, text.getBytes(StandardCharsets.UTF_8));
        assertTrue(text.endsWith("€…\n"), "Schnitt an der Zeichengrenze");
    }

    @Test
    void parallelWritersKeepTheLimitAndWholeLines() throws Exception {
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            String line = String.valueOf((char) ('a' + t)).repeat(99);
            RotatingFile log = new RotatingFile(logs(), 5_000);
            threads.add(Thread.ofPlatform().start(() -> {
                for (int i = 0; i < 60; i++) {
                    log.append(line);
                }
            }));
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertEquals(List.of("riftlens.1.log", "riftlens.log"), names());
        for (String name : names()) {
            assertTrue(Files.size(file(name)) <= 5_000, name);
            for (String line : Files.readAllLines(file(name))) {
                assertEquals(99, line.length());
                assertEquals(99, line.chars().filter(c -> c == line.charAt(0)).count(), line);
            }
        }
    }

    @Test
    void anInterruptedThreadStillWritesAndStaysInterrupted() throws IOException {
        Thread.currentThread().interrupt();
        try {
            new RotatingFile(logs()).append("da");
        } finally {
            assertTrue(Thread.interrupted());
        }
        assertEquals("da\n", Files.readString(file("riftlens.log")));
    }

    @Test
    void aFileInPlaceOfTheFolderIsIgnored() throws IOException {
        Files.writeString(logs(), "Datei statt Ordner");
        new RotatingFile(logs()).append("weg");
        assertEquals("Datei statt Ordner", Files.readString(logs()));
    }

    @Test
    void aReadOnlyFileIsLeftAlone() throws IOException {
        RotatingFile log = new RotatingFile(logs());
        log.append("alt");
        assertTrue(file("riftlens.log").toFile().setWritable(false));
        try {
            log.append("neu");
            assertEquals("alt\n", Files.readString(file("riftlens.log")));
        } finally {
            assertTrue(file("riftlens.log").toFile().setWritable(true));
        }
    }

    @Test
    void theLimitHoldsWhenThePreviousFileCannotBeReplaced() throws IOException {
        Files.createDirectories(file("riftlens.1.log").resolve("belegt"));
        RotatingFile log = new RotatingFile(logs(), 100);
        for (int i = 0; i < 10; i++) {
            log.append(("zeile " + i + " ").repeat(8));
        }
        assertTrue(Files.size(file("riftlens.log")) <= 100);
        String text = Files.readString(file("riftlens.log"));
        assertTrue(text.contains("zeile 9"), text);
        assertFalse(text.contains("zeile 0"), text);
    }

    /** Eine zweite Instanz kann die Datei sperren; die App darf darauf nicht spürbar warten. */
    @Test
    void aLockedFileHardlyDelaysTheCaller() throws Exception {
        RotatingFile log = new RotatingFile(logs());
        log.append("alt");
        String holder = """
                import java.nio.channels.*; import java.nio.file.*;
                class Holder { public static void main(String[] a) throws Exception {
                    try (var c = FileChannel.open(Path.of(a[0]), StandardOpenOption.WRITE); var l = c.lock()) {
                        System.out.println("gesperrt"); System.in.read(); } } }
                """;
        Path source = Files.writeString(home.resolve("Holder.java"), holder);
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                source.toString(), file("riftlens.log").toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            assertEquals("gesperrt", process.inputReader().readLine());
            long start = System.nanoTime();
            for (int i = 0; i < 100; i++) {
                log.append("verworfen");
            }
            long millis = (System.nanoTime() - start) / 1_000_000;
            assertTrue(millis < 2000, millis + " ms für 100 Einträge");
        } finally {
            process.getOutputStream().close();
            process.waitFor();
        }
        log.append("neu");
        assertEquals("alt\nneu\n", Files.readString(file("riftlens.log")));
    }
}
