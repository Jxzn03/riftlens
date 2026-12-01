package com.leaguetool.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** {@code index.html} kündigt jedes Modul per {@code modulepreload} an, damit der Browser sie parallel lädt. */
class IndexModulePreloadTest {

    private static final Pattern PRELOAD = Pattern.compile("<link rel=\"modulepreload\" href=\"([^\"]+)\">");

    @Test
    void indexPreloadsEveryModule() throws IOException, URISyntaxException {
        Path web = Path.of(IndexModulePreloadTest.class.getResource("/com/leaguetool/web/index.html").toURI()).getParent();
        String index = Files.readString(web.resolve("index.html"), StandardCharsets.UTF_8);
        Set<String> preloaded = new TreeSet<>();
        Matcher matcher = PRELOAD.matcher(index);
        while (matcher.find()) {
            preloaded.add(matcher.group(1));
        }

        Set<String> expected = new TreeSet<>();
        expected.add("/vendor/htm-preact.js");
        try (Stream<Path> files = Files.list(web.resolve("js"))) {
            // main.js steht schon als Einstiegsskript in der Seite.
            files.map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".js") && !name.equals("main.js"))
                    .forEach(name -> expected.add("/js/" + name));
        }
        assertEquals(expected, preloaded);
        assertTrue(index.contains("<script type=\"module\" src=\"/js/main.js\"></script>"));
    }
}
