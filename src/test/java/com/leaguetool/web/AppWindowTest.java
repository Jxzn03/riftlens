package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AppWindowTest {

    private static final AppWindow.PositionCheck ANYWHERE = (x, y, w, h) -> true;
    private static final AppWindow.PositionCheck NOWHERE = (x, y, w, h) -> false;

    private static JsonNode window(String json) throws Exception {
        return Json.MAPPER.readTree(json);
    }

    @Test
    void startsMaximizedWithoutSavedWindow() {
        assertEquals(List.of("--start-maximized"), AppWindow.placementArgs(null, ANYWHERE));
    }

    @Test
    void startsMaximizedWhenLastClosedMaximized() throws Exception {
        assertEquals(List.of("--start-maximized"),
                AppWindow.placementArgs(window("{\"maximized\":true,\"x\":10,\"y\":10,\"width\":1200,\"height\":800}"), ANYWHERE));
    }

    @Test
    void restoresSavedSizeAndPosition() throws Exception {
        assertEquals(List.of("--window-size=1280,860", "--window-position=-1500,40"),
                AppWindow.placementArgs(window("{\"maximized\":false,\"x\":-1500,\"y\":40,\"width\":1280,\"height\":860}"), ANYWHERE));
    }

    @Test
    void dropsPositionThatIsNoLongerOnAnyScreen() throws Exception {
        assertEquals(List.of("--window-size=1280,860"),
                AppWindow.placementArgs(window("{\"maximized\":false,\"x\":4000,\"y\":40,\"width\":1280,\"height\":860}"), NOWHERE));
    }

    @Test
    void tinyOrBrokenSizesFallBackToMaximized() throws Exception {
        assertEquals(List.of("--start-maximized"),
                AppWindow.placementArgs(window("{\"maximized\":false,\"x\":0,\"y\":0,\"width\":200,\"height\":100}"), ANYWHERE));
        assertEquals(List.of("--start-maximized"), AppWindow.placementArgs(window("\"kaputt\""), ANYWHERE));
    }

    @Test
    void browserStartsWithoutExtensionsInItsOwnProfile(@TempDir Path profile) {
        List<String> args = AppWindow.browserArgs("http://127.0.0.1:1/", profile);
        assertTrue(args.contains("--disable-extensions"));
        assertTrue(args.contains("--user-data-dir=" + profile));
    }

    @Test
    void onlyWebAddressesMayBeOpenedInTheDefaultBrowser() {
        assertEquals("https://www.youtube.com/watch?v=a&t=5", AppWindow.externalLink("https://www.youtube.com/watch?v=a&t=5"));
        for (String bad : List.of("", "/local", "file:///C:/Windows/System32/calc.exe", "javascript:alert(1)", "ms-settings:display",
                "https:foo", "https://name:geheim@example.org/", "https://example.org/a b")) {
            assertNull(AppWindow.externalLink(bad), bad);
        }
    }

    @Test
    void trimProfileRemovesDownloadedComponentsButKeepsTheProfile(@TempDir Path profile)
            throws Exception {
        Files.createDirectories(profile.resolve("component_crx_cache/x"));
        Files.writeString(profile.resolve("component_crx_cache/x/a.crx"), "crx");
        Files.createDirectories(profile.resolve("Default"));
        Files.writeString(profile.resolve("Default/Preferences"), "{}");
        Files.writeString(profile.resolve("lockfile"), "");

        assertTrue(AppWindow.trimProfile(profile));

        assertFalse(Files.exists(profile.resolve("component_crx_cache")));
        assertTrue(Files.exists(profile.resolve("Default/Preferences")));
    }

    @Test
    void trimProfileLeavesAProfileInUseAlone(@TempDir Path profile) throws Exception {
        Files.createDirectories(profile.resolve("component_crx_cache"));
        // Wie Chromium unter Windows: lockfile ist offen und lässt sich nicht löschen (java.io teilt kein Löschrecht).
        try (var lock = new FileOutputStream(profile.resolve("lockfile").toFile())) {
            assumeTrue(System.getProperty("os.name", "").startsWith("Windows"));
            assertFalse(AppWindow.trimProfile(profile));
        }
        assertTrue(Files.exists(profile.resolve("component_crx_cache")));
    }
}
