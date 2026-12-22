package com.leaguetool.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Ordner samt Inhalt löschen. */
public final class FileTrees {

    private FileTrees() {
    }

    /**
     * Löscht einen Ordner samt Inhalt; fehlt er, passiert nichts. Scheitert ein Eintrag, bricht das Löschen mit dem
     * Fehler ab, damit nichts unbemerkt liegen bleibt.
     */
    public static void delete(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        for (Path p : deepestFirst(dir)) {
            Files.deleteIfExists(p);
        }
    }

    /**
     * Löscht, was sich löschen lässt: gesperrte Dateien (Windows) und nicht leere Ordner bleiben für den nächsten
     * Versuch liegen.
     *
     * @throws IOException wenn sich {@code dir} nicht auflisten lässt (auch wenn es fehlt)
     */
    public static void deleteQuietly(Path dir) throws IOException {
        for (Path p : deepestFirst(dir)) {
            try {
                Files.deleteIfExists(p);
            } catch (IOException ignored) {
                // beim nächsten Versuch erneut
            }
        }
    }

    /** Tiefste Pfade zuerst, damit die Ordner beim Löschen leer sind. */
    private static List<Path> deepestFirst(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.sorted(Comparator.reverseOrder()).toList();
        }
    }
}
