package com.leaguetool.data.lcu;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.util.Errors;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Liest bei eingeschaltetem Abgleich regelmäßig die Champion-Auswahl des League-Clients und meldet Änderungen. Nur
 * lesend und nur über {@link LcuEndpoint}; das Tempo entspricht DraftGap (in der Auswahl jede Sekunde, sonst seltener).
 */
public final class LcuSync implements AutoCloseable {

    /** Zustand des Abgleichs mit dem Text, den das Fenster dazu zeigt. */
    public enum Status {
        /** Abgleich ausgeschaltet. */
        OFF("Abgleich mit dem League-Client ist aus."),
        /** Gerade eingeschaltet, die erste Abfrage läuft noch. */
        CONNECTING("Suche den League-Client …"),
        NO_CLIENT("Kein laufender League-Client gefunden. Liegt League in einem anderen Ordner, ihn in den Optionen eintragen."),
        /** Client gefunden, aber (noch) nicht erreichbar; die Meldung nennt zusätzlich die Ursache. */
        UNREACHABLE("League-Client nicht erreichbar"),
        IDLE("Verbunden, keine Champion-Auswahl."),
        CHAMP_SELECT("Champion-Auswahl läuft.");

        private final String text;

        Status(String text) {
            this.text = text;
        }
    }

    /**
     * @param champSelect die laufende Auswahl; genau bei {@link Status#CHAMP_SELECT} vorhanden, sonst {@code null}
     * @param pickable    Champions, die der eigene Account in dieser Auswahl spielen darf; leer, wenn unbekannt
     */
    public record State(Status status, String message, ChampSelect champSelect, List<Integer> pickable) {

        public State {
            if ((champSelect != null) != (status == Status.CHAMP_SELECT)) {
                throw new IllegalArgumentException("Auswahl nur im Zustand CHAMP_SELECT: " + status);
            }
            pickable = List.copyOf(pickable);
        }

        static State of(Status status) {
            return new State(status, status.text, null, List.of());
        }

        static State unreachable(Exception cause) {
            return new State(Status.UNREACHABLE, Status.UNREACHABLE.text + ": " + Errors.message(cause), null, List.of());
        }

        static State champSelect(ChampSelect champSelect, List<Integer> pickable) {
            return new State(Status.CHAMP_SELECT, Status.CHAMP_SELECT.text, champSelect, pickable);
        }
    }

    static final long CHAMP_SELECT_DELAY_MS = 1000;
    static final long IDLE_DELAY_MS = 2000;
    static final long NO_CLIENT_DELAY_MS = 4000;

    private final Supplier<Optional<LcuLockfile>> locator;
    private final Function<LcuLockfile, LcuTransport> connect;
    private final Consumer<State> listener;
    private final Scheduler scheduler;

    private volatile State state = State.of(Status.OFF);
    private boolean enabled;
    /** Zählt jedes Ein-/Ausschalten: ein laufender Abgleich einer früheren Runde plant keine Folge mehr. */
    private long generation;
    private Future<?> next;
    private LcuTransport transport;

    /**
     * @param locator  findet den Zugang des laufenden Clients
     * @param connect  baut zu einem Zugang die Verbindung
     * @param listener erhält jeden geänderten Zustand
     */
    public LcuSync(Supplier<Optional<LcuLockfile>> locator, Function<LcuLockfile, LcuTransport> connect,
                   Consumer<State> listener) {
        this(locator, connect, listener, Scheduler.daemonThread());
    }

    /** @param scheduler plant die Abfragen; Tests lösen sie von Hand aus */
    LcuSync(Supplier<Optional<LcuLockfile>> locator, Function<LcuLockfile, LcuTransport> connect,
            Consumer<State> listener, Scheduler scheduler) {
        this.locator = locator;
        this.connect = connect;
        this.listener = listener;
        this.scheduler = scheduler;
    }

    /** Plant die nächste Abfrage. */
    interface Scheduler extends AutoCloseable {

        /** @return Handle zum Abbrechen der geplanten Abfrage */
        Future<?> schedule(Runnable task, long delayMs);

        @Override
        void close();

        /** Ein eigener Daemon-Thread, damit Abfragen nie parallel laufen. */
        static Scheduler daemonThread() {
            ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name("lt-lcu").factory());
            return new Scheduler() {
                @Override
                public Future<?> schedule(Runnable task, long delayMs) {
                    return executor.schedule(task, delayMs, TimeUnit.MILLISECONDS);
                }

                @Override
                public void close() {
                    executor.shutdownNow();
                }
            };
        }
    }

    public State state() {
        return state;
    }

    public synchronized void setEnabled(boolean value) {
        if (value == enabled) {
            return;
        }
        enabled = value;
        generation++;
        if (next != null) {
            next.cancel(false);
            next = null;
        }
        if (value) {
            // Sofort als eingeschaltet melden, sonst springt der Schalter bis zur ersten Abfrage zurück.
            update(State.of(Status.CONNECTING));
            long gen = generation;
            next = scheduler.schedule(() -> tick(gen), 0);
        } else {
            transport = null;
            update(State.of(Status.OFF));
        }
    }

    private void tick(long gen) {
        try {
            pollOnce();
        } finally {
            // Auch nach einem Fehler weiter abfragen, sonst endet die Kette still (der Executor verwirft ihn).
            synchronized (this) {
                // Nur die Kette der aktuellen Runde läuft weiter, sonst entstünden nach schnellem Aus/An zwei Ketten.
                // Geplant wird nur beim Einschalten, gleiche Runde heißt also auch: noch eingeschaltet.
                if (gen == generation) {
                    long delay = switch (state.status()) {
                        case CHAMP_SELECT -> CHAMP_SELECT_DELAY_MS;
                        case IDLE -> IDLE_DELAY_MS;
                        default -> NO_CLIENT_DELAY_MS;
                    };
                    try {
                        next = scheduler.schedule(() -> tick(gen), delay);
                    } catch (RejectedExecutionException e) {
                        // geschlossen (App endet): keine weitere Abfrage
                    }
                }
            }
        }
    }

    /** Ein Abgleich: fragt den Client einmal ab und meldet den Zustand, falls er sich geändert hat. */
    synchronized State pollOnce() {
        if (!enabled) {
            return state;
        }
        update(poll());
        return state;
    }

    private State poll() {
        try {
            if (transport == null) {
                Optional<LcuLockfile> lockfile = locator.get();
                if (lockfile.isEmpty()) {
                    return State.of(Status.NO_CLIENT);
                }
                transport = connect.apply(lockfile.get());
            }
            Optional<JsonNode> session = transport.get(LcuEndpoint.CHAMP_SELECT_SESSION);
            if (session.isEmpty()) {
                return State.of(Status.IDLE);
            }
            ChampSelect champSelect = ChampSelect.parse(session.get());
            // Einmal je Auswahl lesen: Läuft dieselbe Auswahl weiter, gilt die Liste aus dem letzten Stand.
            ChampSelect last = state.champSelect();
            List<Integer> pickable = last != null && last.gameId() == champSelect.gameId() ? state.pickable() : pickable();
            return State.champSelect(champSelect, pickable);
        } catch (IOException | RuntimeException e) {
            // Neu gestarteter Client hat einen neuen Port und ein neues Passwort: beim nächsten Mal neu suchen.
            transport = null;
            return State.unreachable(e);
        }
    }

    private List<Integer> pickable() throws IOException {
        List<Integer> ids = new ArrayList<>();
        transport.get(LcuEndpoint.PICKABLE_CHAMPIONS).ifPresent(list -> list.forEach(id -> {
            if (id.asInt(0) > 0) {
                ids.add(id.asInt());
            }
        }));
        return ids;
    }

    private void update(State value) {
        if (!value.equals(state)) {
            state = value;
            listener.accept(value);
        }
    }

    @Override
    public void close() {
        scheduler.close();
    }
}
