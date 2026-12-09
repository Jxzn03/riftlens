package com.leaguetool.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.Map;

/** Kleine Helfer zum Einlesen von Anfrage-Werten; Fehler werden zu {@link ApiException} mit festem Status. */
final class Input {

    /** Form der IDs von Archiv-Einträgen und Fearless-Serien (UUID). */
    static final String ID_PATTERN = "[0-9a-f-]{36}";

    private Input() {
    }

    /** Enum-Wert zum Namen; unbekannter Name → 400 mit {@code message}. */
    static <E extends Enum<E>> E enumValue(Class<E> type, String value, String message) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, message);
        }
    }

    /** Anfragekörper als JSON-Objekt; kaputtes JSON ist eine ungültige Anfrage (400), kein Fehler externer Daten. */
    static JsonNode jsonObject(byte[] body) throws IOException {
        JsonNode node;
        try {
            node = body.length == 0 ? null : Json.MAPPER.readTree(body);
        } catch (JsonProcessingException e) {
            throw new ApiException(400, "Ungültiges JSON in der Anfrage");
        }
        if (node == null || !node.isObject()) {
            throw new ApiException(400, "JSON-Objekt erwartet");
        }
        return node;
    }

    /** Wie {@link #enumValue}, aber {@code null} bei fehlendem, leerem oder {@code null}-Wert. */
    static <E extends Enum<E>> E optionalEnum(Class<E> type, JsonNode value, String message) {
        return value.isNull() || value.asText("").isEmpty() ? null : enumValue(type, value.asText(), message);
    }

    /** Kommazahl aus dem Parameter {@code name}; fehlend oder nicht endlich → {@code fallback}, keine Zahl → 400. */
    static double doubleParam(Map<String, String> params, String name, double fallback) {
        String raw = params.get(name);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            double value = Double.parseDouble(raw);
            return Double.isFinite(value) ? value : fallback;
        } catch (NumberFormatException e) {
            throw new ApiException(400, "Ungültiger Wert für " + name + ": " + raw);
        }
    }

    /** Ganze Zahl aus {@code raw} (ohne Trimmen); keine Zahl → {@code status} mit {@code message}. */
    static int intValue(String raw, int status, String message) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new ApiException(status, message);
        }
    }
}
