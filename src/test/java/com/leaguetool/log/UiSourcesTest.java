package com.leaguetool.log;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Wörter und Namen der mitgelieferten Oberfläche, aus denen Fehlermeldungen übernommen werden dürfen. */
class UiSourcesTest {

    private static final Path JS = Path.of("src", "main", "resources", "com", "leaguetool", "web", "js");

    private static List<String> words(String js) {
        return Stream.of(UiSources.scan(js).code().split("[^\\p{L}\\p{N}_$]+")).filter(w -> !w.isEmpty()).toList();
    }

    @Test
    void commentsAndLiteralsAreNotCode() {
        assertEquals(List.of("const", "a", "b"), words("const a = 'Faker' + \"Chovy\\\"x\" + b; // Ahri\n/* Zed\n*/"));
        assertEquals(List.of("x", "y", "z", "w"), words("x(`Faker ${y} und ${ {z} ? `Zed ${w}` : ''} Ahri`)"));
        assertEquals(List.of("s", "replace", "return", "test", "t", "a", "b", "c"),
                words("s.replace(/['`]Faker[/\"]/g, ''); return /Zed'/.test(t); a = b / c;"));
    }

    @Test
    void openLiteralsAreReported() {
        for (String js : List.of("a = 'Faker", "a = `x ${b", "/* Faker", "a = `Faker", "function f() {")) {
            assertFalse(UiSources.scan(js).complete(), js);
        }
    }

    @Test
    void everyShippedFileIsListedAndReadToTheEnd() throws IOException {
        Set<String> files;
        try (Stream<Path> found = Files.list(JS)) {
            files = found.map(p -> "/js/" + p.getFileName()).filter(p -> p.endsWith(".js")).collect(Collectors.toSet());
        }
        assertEquals(files, UiSources.shipped().files());
        for (String file : files) {
            String source = Files.readString(JS.resolve(file.substring("/js/".length())), StandardCharsets.UTF_8);
            assertTrue(UiSources.scan(source).complete(), file);
        }
    }

    @Test
    void wordsAndDefinitionsComeFromTheCode() {
        UiSources sources = UiSources.shipped();
        assertTrue(sources.words().containsAll(List.of("role", "map", "data", "length", "undefined")));
        assertTrue(sources.defined().containsAll(List.of("DraftView", "App", "loadData", "connectEvents", "store")));
        // Champion-Namen stehen nur in Texten (jungle-data.js).
        assertFalse(sources.words().contains("aatrox"));
        assertFalse(sources.words().contains("yasuo"));
    }
}
