package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.log.AppLog;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * {@code POST client-errors}: unbehandelte Fehler der Oberfläche ins Protokoll. Der Inhalt ist nicht vertrauenswürdig
 * und geht nur an {@link AppLog#uiError}, dort filtert das Protokoll.
 */
final class ClientErrorEndpoint {

    private static final System.Logger LOG = System.getLogger("com.leaguetool.ui");

    static final int MAX_BODY = 8 * 1024;
    static final int PER_MINUTE = 30;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final Clock clock;
    private Instant windowStart = Instant.MIN;
    private int reported;

    ClientErrorEndpoint(Clock clock) {
        this.clock = clock;
    }

    /** Antwortet auch dann mit Erfolg, wenn die Meldung wegen zu vieler verworfen wird. */
    Object report(byte[] body) {
        if (body.length > MAX_BODY) {
            throw new ApiException(413, "Fehlermeldung zu groß");
        }
        JsonNode error;
        try {
            error = Input.jsonObject(body);
        } catch (IOException e) {
            throw new ApiException(400, "Ungültiges JSON in der Anfrage");
        }
        if (admit()) {
            AppLog.uiError(text(error, "kind"), text(error, "view"), text(error, "name"), text(error, "message"),
                    text(error, "stack"));
        }
        return Map.of("ok", true);
    }

    /** Höchstens {@link #PER_MINUTE} je Fenster von einer Minute; die erste verworfene wird einmal vermerkt. */
    private synchronized boolean admit() {
        Instant now = clock.instant();
        if (now.isBefore(windowStart) || !now.isBefore(windowStart.plus(WINDOW))) {
            windowStart = now;
            reported = 0;
        }
        if (reported > PER_MINUTE) {
            return false;
        }
        if (++reported > PER_MINUTE) {
            LOG.log(System.Logger.Level.WARNING,
                    "Zu viele Fehlermeldungen aus der Oberfläche, weitere werden für bis zu eine Minute verworfen");
            return false;
        }
        return true;
    }

    /** Textfeld; fehlend oder anderer Typ zählt als leer. */
    private static String text(JsonNode error, String field) {
        JsonNode value = error.path(field);
        return value.isTextual() ? value.asText() : "";
    }
}
