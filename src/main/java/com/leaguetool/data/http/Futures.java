package com.leaguetool.data.http;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/** Warten auf Hintergrundaufgaben, die IOException werfen: Fehler kommen so an, wie die Aufgabe sie geworfen hat. */
public final class Futures {

    private Futures() {
    }

    /**
     * Ergebnis der Aufgabe. IOException und RuntimeException der Aufgabe werden unverändert weitergeworfen.
     *
     * @param interruptMessage Meldung der {@link java.io.InterruptedIOException} bei Unterbrechung
     */
    public static <T> T await(Future<T> future, String interruptMessage) throws IOException {
        try {
            return future.get();
        } catch (InterruptedException e) {
            throw Interrupts.toIo(e, interruptMessage);
        } catch (ExecutionException e) {
            throw cause(e);
        }
    }

    /** Ursache einer fehlgeschlagenen Aufgabe: IOException als Rückgabe, RuntimeException geworfen, sonst verpackt. */
    public static IOException cause(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof IOException io) {
            return io;
        }
        if (cause instanceof RuntimeException re) {
            throw re;
        }
        return new IOException(cause);
    }
}
