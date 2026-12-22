package com.leaguetool.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Startdaten für die Endpunkte von Draft-Archiv und Fearless-Serien: gespeicherte Dateien im Test-Home. */
final class DraftFiles {

    /** ID des Archiv-Eintrags bzw. der Serie in den Startdaten. */
    static final String ID = "0b6f3f8e-6f3c-4d39-9a52-3d2f4f0e8a11";

    private DraftFiles() {
    }

    static Path archive(Path home) {
        return home.resolve("draft-archive.json");
    }

    static Path series(Path home) {
        return home.resolve("fearless-series.json");
    }

    static void writeArchive(Path home, String json) throws IOException {
        Files.writeString(archive(home), json);
    }

    static void writeSeries(Path home, String json) throws IOException {
        Files.writeString(series(home), json);
    }

    /** JSON-Felder {@code "ally":[…],"enemy":[…]} mit den Champions {@code base+1 … base+10} ohne Rollen. */
    static String teams(int base) {
        return "\"ally\":[" + champions(base + 1) + "],\"enemy\":[" + champions(base + 6) + "]";
    }

    private static String champions(int first) {
        return IntStream.range(first, first + 5).mapToObj(c -> "{\"champion\":" + c + "}").collect(Collectors.joining(","));
    }
}
