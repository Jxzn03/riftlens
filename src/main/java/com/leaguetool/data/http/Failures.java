package com.leaguetool.data.http;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;

/** Einordnung von Abruffehlern für das Protokoll. */
public final class Failures {

    private Failures() {
    }

    /** Gehört zum Normalbetrieb und wird nicht gemeldet: Offline-Modus oder abgebrochene Abfrage. */
    public static boolean isExpected(Throwable error) {
        int depth = 0;
        for (Throwable t = error; t != null && depth < 10; t = t.getCause(), depth++) {
            if (t instanceof OfflineAwareFetcher.OfflineException
                    || t instanceof InterruptedException
                    || t instanceof InterruptedIOException && !(t instanceof SocketTimeoutException)) {
                return true;
            }
        }
        return false;
    }
}
