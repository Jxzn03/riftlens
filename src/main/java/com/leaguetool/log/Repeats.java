package com.leaguetool.log;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Fasst gleiche Meldungen zusammen: innerhalb von {@link #WINDOW} erscheint eine nur einmal, die Zahl der übrigen
 * folgt beim nächsten Auftreten nach Ablauf, beim Verdrängen aus der Merktabelle oder beim Beenden.
 * Nicht threadsicher; der Aufrufer synchronisiert.
 */
final class Repeats {

    static final Duration WINDOW = Duration.ofMinutes(10);
    /** Höchstzahl gemerkter Meldungen; die am längsten nicht gesehene fällt zuerst heraus. */
    static final int LIMIT = 200;

    private static final class Seen {
        private final String head;
        private Instant since;
        private int suppressed;

        private Seen(String head, Instant since) {
            this.head = head;
            this.since = since;
        }
    }

    private final Clock clock;
    private final Map<String, Seen> seen = new LinkedHashMap<>(16, 0.75f, true);

    Repeats(Clock clock) {
        this.clock = clock;
    }

    /**
     * @param key  Merkmal der Meldung
     * @param head ihre Kurzfassung für die spätere Zusammenfassung
     * @return leer, wenn die Meldung unterdrückt wird; sonst die Zusammenfassungen, die vor ihr zu schreiben sind
     */
    Optional<List<String>> admit(String key, String head) {
        Instant now = clock.instant();
        List<String> summaries = new ArrayList<>();
        Seen entry = seen.get(key);
        if (entry == null) {
            seen.put(key, new Seen(head, now));
            if (seen.size() > LIMIT) {
                Iterator<Seen> eldest = seen.values().iterator();
                summarize(eldest.next(), summaries);
                eldest.remove();
            }
        } else if (now.isBefore(entry.since.plus(WINDOW))) {
            entry.suppressed++;
            return Optional.empty();
        } else {
            summarize(entry, summaries);
            entry.since = now;
        }
        return Optional.of(summaries);
    }

    /** Alle noch offenen Zusammenfassungen (beim Beenden). */
    List<String> drain() {
        List<String> summaries = new ArrayList<>();
        seen.values().forEach(entry -> summarize(entry, summaries));
        return summaries;
    }

    private static void summarize(Seen entry, List<String> into) {
        if (entry.suppressed > 0) {
            into.add(entry.head + " … " + entry.suppressed + "-mal wiederholt");
            entry.suppressed = 0;
        }
    }
}
