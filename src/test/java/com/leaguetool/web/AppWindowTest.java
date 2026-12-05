package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
    void trimProfileRemovesDownloadedComponentsButKeepsTheProfile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path profile)
            throws Exception {
        java.nio.file.Files.createDirectories(profile.resolve("component_crx_cache/x"));
        java.nio.file.Files.writeString(profile.resolve("component_crx_cache/x/a.crx"), "crx");
        java.nio.file.Files.createDirectories(profile.resolve("Default"));
        java.nio.file.Files.writeString(profile.resolve("Default/Preferences"), "{}");
        java.nio.file.Files.writeString(profile.resolve("lockfile"), "");

        org.junit.jupiter.api.Assertions.assertTrue(AppWindow.trimProfile(profile));

        org.junit.jupiter.api.Assertions.assertFalse(java.nio.file.Files.exists(profile.resolve("component_crx_cache")));
        org.junit.jupiter.api.Assertions.assertTrue(java.nio.file.Files.exists(profile.resolve("Default/Preferences")));
    }

    @Test
    void trimProfileLeavesAProfileInUseAlone(@org.junit.jupiter.api.io.TempDir java.nio.file.Path profile) throws Exception {
        java.nio.file.Files.createDirectories(profile.resolve("component_crx_cache"));
        // Wie Chromium unter Windows: lockfile ist offen und lässt sich nicht löschen (java.io teilt kein Löschrecht).
        try (var lock = new java.io.FileOutputStream(profile.resolve("lockfile").toFile())) {
            org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name", "").startsWith("Windows"));
            org.junit.jupiter.api.Assertions.assertFalse(AppWindow.trimProfile(profile));
        }
        org.junit.jupiter.api.Assertions.assertTrue(java.nio.file.Files.exists(profile.resolve("component_crx_cache")));
    }
}
