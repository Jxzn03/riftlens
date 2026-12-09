package com.leaguetool.util;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Gemeinsamer, unkonfigurierter {@link ObjectMapper} und kleine JSON-Helfer. */
public final class Json {

    /** Threadsicher, solange er nicht umkonfiguriert wird. */
    public static final ObjectMapper MAPPER = new ObjectMapper();

    private Json() {
    }

    /** Eingerückter JSON-Text (Zeilenenden nach {@code line.separator}). */
    public static String pretty(JsonNode node) throws JsonProcessingException {
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node);
    }

    /** Wie {@link #pretty(JsonNode)}, als UTF-8-Bytes. */
    public static byte[] prettyBytes(JsonNode node) throws JsonProcessingException {
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(node);
    }

    /** Texte eines JSON-Arrays; fehlender Knoten → leere Liste. */
    public static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return out;
    }

    /** Parst JSON, das gültig sein muss (mitgeliefert oder selbst geschrieben); sonst {@link IllegalStateException}. */
    public static JsonNode parseOrThrow(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** JSON-Objekt in Einfügereihenfolge aus Schlüssel-Wert-Paaren; Werte dürfen {@code null} sein. */
    public static Map<String, Object> obj(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    /** JSON gzip-komprimiert, z. B. für Cache-Dateien, die oft gelesen werden. */
    public static byte[] gzip(JsonNode node) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(bytes)) {
            MAPPER.writeValue(out, node);
        }
        return bytes.toByteArray();
    }

    /** Liest gzip-komprimiertes JSON (Gegenstück zu {@link #gzip}). */
    public static JsonNode gunzip(byte[] gzip) throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(gzip))) {
            return MAPPER.readTree(in);
        }
    }
}
