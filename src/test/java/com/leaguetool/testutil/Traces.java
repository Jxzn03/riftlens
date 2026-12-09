package com.leaguetool.testutil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Vergleicht einen Ablauf-Mitschnitt mit {@code snapshots/<name>.txt}; der neue Stand liegt in {@code target/snapshots}. */
public final class Traces {

    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    private Traces() {
    }

    public static void assertTrace(String name, String actual) throws IOException {
        // Zufällige IDs in der Reihenfolge ihres Auftretens durchzählen.
        Map<String, String> ids = new LinkedHashMap<>();
        Matcher m = UUID.matcher(actual.replace("\r\n", "\n"));
        String normalized = m.replaceAll(r -> ids.computeIfAbsent(r.group(), k -> "id" + (ids.size() + 1)));
        Path out = Path.of("target", "snapshots", name + ".txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, normalized);
        try (InputStream in = Traces.class.getResourceAsStream("/snapshots/" + name + ".txt")) {
            String expected = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            assertEquals(expected, normalized, "Abweichung von snapshots/" + name + ".txt, neu: " + out);
        }
    }
}
