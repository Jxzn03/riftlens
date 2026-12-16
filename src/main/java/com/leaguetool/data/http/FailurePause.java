package com.leaguetool.data.http;

import java.io.IOException;
import java.time.Duration;

/** Pause nach einem fehlgeschlagenen Abruf, damit eine gestörte Quelle nicht weiter angefragt wird. Threadsicher. */
public final class FailurePause {

    private final String source;
    private final Duration length;
    private volatile long untilNanos = System.nanoTime();

    /** @param source Name der Quelle für die Fehlermeldung */
    public FailurePause(String source, Duration length) {
        this.source = source;
        this.length = length;
    }

    /** @throws IOException während der Pause */
    public void check() throws IOException {
        if (untilNanos - System.nanoTime() > 0) {
            throw new IOException(source + ": Pause nach einem fehlgeschlagenen Abruf");
        }
    }

    /** Beginnt die Pause nach {@code cause}; im Offline-Modus ging keine Anfrage hinaus, dann gibt es keine. */
    public void start(Exception cause) {
        if (!(cause instanceof OfflineAwareFetcher.OfflineException)) {
            start();
        }
    }

    public void start() {
        untilNanos = System.nanoTime() + length.toNanos();
    }
}
