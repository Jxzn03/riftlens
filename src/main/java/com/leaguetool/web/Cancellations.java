package com.leaguetool.web;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Laufende Anfragen, die sich gemeinsam abbrechen lassen. */
final class Cancellations {

    /** Eine Anfrage, die das Abbruch-Signal mitbekommt. */
    @FunctionalInterface
    interface Call<T> {
        T run(AtomicBoolean cancel) throws IOException;
    }

    /** Abbruch-Signal und der Thread, der (z. B. im Rate-Limit) wartet. */
    private record Running(AtomicBoolean flag, Thread thread) {
    }

    /** Zugriff nur unter der Sperre auf die Menge selbst. */
    private final Set<Running> running = new HashSet<>();

    /**
     * Bricht alle laufenden Anfragen ab: Das Signal beendet das Laden neuer Matches (Antwort mit dem Geladenen), die
     * Unterbrechung beendet auch Anfragen, die gerade auf Riots Rate-Limit warten. Danach wird nichts nachgeladen.
     *
     * @return Anzahl der getroffenen Anfragen
     */
    int cancelAll() {
        synchronized (running) {
            for (Running r : running) {
                r.flag().set(true);
                r.thread().interrupt();
            }
            return running.size();
        }
    }

    /** Führt {@code call} abbrechbar aus; scheitert er durch den Abbruch, wird daraus 409. */
    <T> T run(Call<T> call) throws IOException {
        Running r = new Running(new AtomicBoolean(), Thread.currentThread());
        synchronized (running) {
            running.add(r);
        }
        try {
            return call.run(r.flag());
        } catch (IOException | RuntimeException e) {
            if (r.flag().get()) {
                throw new ApiException(409, "Abfrage abgebrochen.");
            }
            throw e;
        } finally {
            // Erst austragen, dann das Flag löschen: Danach kann kein Abbruch diesen (Server-)Thread mehr treffen.
            synchronized (running) {
                running.remove(r);
            }
            Thread.interrupted();
        }
    }
}
