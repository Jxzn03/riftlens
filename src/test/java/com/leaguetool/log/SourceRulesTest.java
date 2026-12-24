package com.leaguetool.log;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regeln für Meldungen im Quelltext: Alles läuft über {@code System.Logger}, Meldungstexte sind fest und tragen keine
 * Ausnahmetexte (die filtert das Protokoll nur, wenn die Ausnahme als Throwable übergeben wird).
 */
class SourceRulesTest {

    private static final Path SOURCES = Path.of("src", "main", "java", "com", "leaguetool");
    private static final Pattern CALL = Pattern.compile("\\bLOG(?:GER)?\\s*\\.\\s*log\\s*\\(");
    /** Namen gefangener oder übergebener Ausnahmen. */
    private static final Pattern CAUGHT = Pattern.compile(
            "(?:catch\\s*\\(\\s*[\\w.]+(?:\\s*\\|\\s*[\\w.]+)*|\\b(?:Throwable|\\w*(?:Exception|Error)))\\s+(\\w+)\\b");

    /** Quelltext ohne Kommentare. */
    private static String code(Path file) {
        try {
            String source = Files.readString(file, StandardCharsets.UTF_8);
            return Pattern.compile("(\"(?:\\\\.|[^\"\\\\\n])*+\"|'(?:\\\\.|[^'\\\\\n])++')|//[^\n]*+|/\\*.*?\\*/",
                    Pattern.DOTALL).matcher(source).replaceAll(m -> m.group(1) == null ? " "
                    : Matcher.quoteReplacement(m.group(1)));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static List<Path> sources() throws IOException {
        try (Stream<Path> files = Files.walk(SOURCES)) {
            return files.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    /** Argumente des Aufrufs, dessen Klammer bei {@code open} beginnt. */
    private static List<String> arguments(String code, int open) {
        List<String> arguments = new ArrayList<>();
        int depth = 0;
        int start = open + 1;
        for (int i = open; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"') {
                for (i++; code.charAt(i) != '"'; i++) {
                    i += code.charAt(i) == '\\' ? 1 : 0;
                }
            } else if (c == '(' || c == '{' || c == '[') {
                depth++;
            } else if (c == ')' || c == '}' || c == ']') {
                if (--depth == 0) {
                    arguments.add(code.substring(start, i).strip());
                    return arguments;
                }
            } else if (c == ',' && depth == 1) {
                arguments.add(code.substring(start, i).strip());
                start = i + 1;
            }
        }
        throw new AssertionError("Klammer nicht geschlossen");
    }

    @Test
    void noPrintStackTraceAndNoSystemErrOutsideTheLog() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path file : sources()) {
            String code = code(file);
            if (code.contains("printStackTrace")) {
                found.add(file + ": printStackTrace");
            }
            boolean allowed = file.startsWith(SOURCES.resolve("log")) || file.endsWith("ReleaseSignature.java");
            if (!allowed && code.contains("System.err")) {
                found.add(file + ": System.err");
            }
        }
        assertEquals(List.of(), found);
    }

    @Test
    void messagesCarryNoExceptionTexts() throws IOException {
        List<String> found = new ArrayList<>();
        int calls = 0;
        for (Path file : sources()) {
            String code = code(file);
            List<String> caught = CAUGHT.matcher(code).results().map(r -> r.group(1)).distinct().toList();
            Matcher call = CALL.matcher(code);
            while (call.find()) {
                calls++;
                List<String> arguments = arguments(code, call.end() - 1);
                String message = arguments.get(1);
                boolean bad = String.join(",", arguments).matches("(?s).*(getMessage|getLocalizedMessage|Errors\\.message).*")
                        || caught.stream().anyMatch(name -> Pattern.compile("\\+\\s*" + name + "\\b(?!\\s*\\.)|\\b" + name
                        + "\\s*\\+|\\b" + name + "\\s*\\.\\s*(toString|getCause)|valueOf\\(\\s*" + name + "\\b")
                        .matcher(message).find());
                if (bad) {
                    found.add(file + ": " + String.join(", ", arguments));
                }
            }
        }
        assertTrue(calls > 20, "Aufrufe gefunden: " + calls);
        assertEquals(List.of(), found);
    }
}
