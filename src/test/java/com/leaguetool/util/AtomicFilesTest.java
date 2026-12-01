package com.leaguetool.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AtomicFilesTest {

    @TempDir
    Path dir;

    @Test
    void createsTheFileAndReturnsItsPath() throws Exception {
        Path target = dir.resolve("neu.json");

        assertEquals(target, AtomicFiles.write(target, "{}".getBytes(StandardCharsets.UTF_8)));

        assertEquals("{}", Files.readString(target));
    }

    @Test
    void replacesTheWholeContentOfAnExistingFile() throws Exception {
        Path target = dir.resolve("alt.json");
        Files.writeString(target, "ein sehr langer alter Inhalt, der komplett verschwinden muss");

        AtomicFiles.write(target, "kurz".getBytes(StandardCharsets.UTF_8));

        assertArrayEquals("kurz".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(target));
    }

    @Test
    void leavesNoTemporaryFileBehind() throws Exception {
        Path target = dir.resolve("daten.json");
        AtomicFiles.write(target, new byte[]{1, 2, 3});
        AtomicFiles.write(target, new byte[]{4, 5});

        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of("daten.json"), files.map(p -> p.getFileName().toString()).toList());
        }
    }

    @Test
    void createsMissingParentFolders() throws Exception {
        Path target = dir.resolve("a").resolve("b").resolve("c.txt");

        AtomicFiles.write(target, "x".getBytes(StandardCharsets.UTF_8));

        assertEquals("x", Files.readString(target));
    }

    @Test
    void writesAnEmptyFile() throws Exception {
        Path target = dir.resolve("leer.txt");

        AtomicFiles.write(target, new byte[0]);

        assertEquals(0, Files.size(target));
    }
}
