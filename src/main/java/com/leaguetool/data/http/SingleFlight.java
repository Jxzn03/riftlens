package com.leaguetool.data.http;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Höchstens eine laufende Aufgabe je Schlüssel, etwa die Erneuerung eines veralteten Cache-Eintrags im Hintergrund.
 * Drosselung, Pausen und Fehlerbehandlung bleiben bei der Aufgabe; jeder Client hat seine eigene Instanz.
 */
public final class SingleFlight {

    private final Set<String> running = ConcurrentHashMap.newKeySet();

    /** Übergibt {@code task} an {@code executor}; läuft für {@code key} schon eine Aufgabe, passiert nichts. */
    public void submit(String key, Executor executor, Runnable task) {
        if (!running.add(key)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    task.run();
                } finally {
                    running.remove(key);
                }
            });
        } catch (RuntimeException e) {
            running.remove(key);
            throw e;
        }
    }
}
