package com.leaguetool.util;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonFileTest {

    @TempDir
    Path dir;

    private static ObjectNode root(int version) {
        return Json.MAPPER.createObjectNode().put("version", version);
    }

    @Test
    void missingFileReadsEmptyAndIsCreatedOnWrite() throws IOException {
        JsonFile file = new JsonFile(dir.resolve("store.json"));
        assertTrue(file.read().isEmpty());

        file.write(root(1));

        assertEquals(1, new JsonFile(file.path()).read().orElseThrow().path("version").asInt());
        assertFalse(Files.exists(dir.resolve("store.json.bad")));
    }

    @Test
    void brokenFileIsSetAsideBeforeTheNextWrite() throws IOException {
        Path path = dir.resolve("store.json");
        Files.writeString(path, "{ kaputt", StandardCharsets.UTF_8);
        JsonFile file = new JsonFile(path);

        assertTrue(file.read().isEmpty());
        assertEquals("{ kaputt", Files.readString(path), "Lesen allein ändert nichts");

        file.write(root(2));

        assertEquals("{ kaputt", Files.readString(dir.resolve("store.json.bad")));
        assertEquals(2, file.read().orElseThrow().path("version").asInt());
    }

    @Test
    void nonObjectRootCountsAsBroken() throws IOException {
        Path path = dir.resolve("store.json");
        Files.writeString(path, "[1, 2]", StandardCharsets.UTF_8);
        JsonFile file = new JsonFile(path);

        assertTrue(file.read().isEmpty());
        file.write(root(1));

        assertEquals("[1, 2]", Files.readString(dir.resolve("store.json.bad")));
    }

    @Test
    void readableFileIsNeverSetAside() throws IOException {
        Path path = dir.resolve("store.json");
        JsonFile file = new JsonFile(path);
        file.write(root(1));
        file.read();
        file.write(root(2));

        assertFalse(Files.exists(dir.resolve("store.json.bad")));
    }
}
