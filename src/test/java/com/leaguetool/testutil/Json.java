package com.leaguetool.testutil;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.UncheckedIOException;

/** JSON für Tests: derselbe Mapper wie im Programm, dazu Kurzformen ohne geprüfte Exceptions. */
public final class Json {

    public static final ObjectMapper MAPPER = com.leaguetool.util.Json.MAPPER;

    private Json() {
    }

    /** Parst JSON-Text; ungültiger Text ist ein Fehler im Test. */
    public static JsonNode tree(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Schreibt einen Wert als JSON-Text. */
    public static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }
}
