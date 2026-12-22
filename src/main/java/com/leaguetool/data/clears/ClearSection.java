package com.leaguetool.data.clears;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;
import java.util.Optional;

/** Abschnitt eines Saison-Blatts, in dem ein Clear steht. */
public enum ClearSection {
    META("Meta junglers:"),
    OFF("Off-meta junglers:"),
    NON("Non-meta junglers:"),
    OUTDATED("Outdated clears:");

    private final String heading;

    ClearSection(String heading) {
        this.heading = heading;
    }

    /** Leer für Abschnitte ohne Clears (Hilfen, Anhang). */
    static Optional<ClearSection> of(String heading) {
        for (ClearSection section : values()) {
            if (section.heading.equalsIgnoreCase(heading)) {
                return Optional.of(section);
            }
        }
        return Optional.empty();
    }

    /** Name in Cache und Antwort. */
    @JsonValue
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    static ClearSection fromKey(String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
