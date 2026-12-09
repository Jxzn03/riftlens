package com.leaguetool.util;

import java.io.UncheckedIOException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Fehlertexte für Meldungen. */
public final class Errors {

    private Errors() {
    }

    /** Meldung der eigentlichen Ursache (ohne Hüllen aus Nebenläufigkeit), notfalls der Klassenname. */
    public static String message(Throwable error) {
        Throwable t = error;
        while ((t instanceof CompletionException || t instanceof ExecutionException
                || t instanceof UncheckedIOException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage() == null || t.getMessage().isBlank() ? t.getClass().getSimpleName() : t.getMessage();
    }
}
