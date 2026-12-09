package com.leaguetool.data.lcu;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LcuSyncTest {

    private static final LcuLockfile LOCKFILE = new LcuLockfile(50_000, "geheim");

    private Optional<LcuLockfile> found = Optional.of(LOCKFILE);
    private final AtomicInteger lookups = new AtomicInteger();
    private final FakeClient client = new FakeClient();
    private final List<LcuSync.State> published = new ArrayList<>();
    private RuntimeException connectFailure;
    private final LcuSync sync = new LcuSync(() -> {
        lookups.incrementAndGet();
        return found;
    }, lockfile -> {
        if (connectFailure != null) {
            throw connectFailure;
        }
        return client;
    }, published::add, new ManualScheduler());

    /** Plant nur; Abfragen laufen erst über {@link #runNext()}, ohne Thread und ohne Wartezeit. */
    static final class ManualScheduler implements LcuSync.Scheduler {
        final List<FutureTask<Void>> tasks = new ArrayList<>();
        final List<Long> delays = new ArrayList<>();

        @Override
        public Future<?> schedule(Runnable task, long delayMs) {
            FutureTask<Void> future = new FutureTask<>(task, null);
            tasks.add(future);
            delays.add(delayMs);
            return future;
        }

        /** Geplante, weder abgebrochene noch gelaufene Abfragen. */
        long pending() {
            return tasks.stream().filter(t -> !t.isDone()).count();
        }

        void runNext() {
            FutureTask<Void> task = tasks.stream().filter(t -> !t.isDone()).findFirst().orElseThrow();
            task.run();
        }

        long lastDelay() {
            return delays.get(delays.size() - 1);
        }

        @Override
        public void close() {
        }
    }

    /** Antwortet wie der Client; merkt sich jede Abfrage. */
    private static final class FakeClient implements LcuTransport {
        JsonNode session;
        JsonNode pickable = ChampSelectTest.json("[103, 59, 412]");
        IOException failure;
        final List<LcuEndpoint> calls = new ArrayList<>();

        @Override
        public Optional<JsonNode> get(LcuEndpoint endpoint) throws IOException {
            calls.add(endpoint);
            if (failure != null) {
                throw failure;
            }
            return Optional.ofNullable(endpoint == LcuEndpoint.CHAMP_SELECT_SESSION ? session : pickable);
        }
    }

    @AfterEach
    void close() {
        sync.close();
    }

    /** Ein Abgleich synchron im Test, unabhängig vom Planer. */
    private LcuSync.State poll() {
        return sync.pollOnce();
    }

    @Test
    void offUntilEnabledAndNoRequestsWhileOff() {
        assertEquals(LcuSync.Status.OFF, sync.state().status());
        assertEquals(LcuSync.Status.OFF, poll().status());
        assertTrue(client.calls.isEmpty());
        assertEquals(0, lookups.get());
    }

    @Test
    void followsTheClientThroughChampSelect() {
        found = Optional.empty();
        sync.setEnabled(true);
        assertEquals(LcuSync.Status.NO_CLIENT, poll().status());

        found = Optional.of(LOCKFILE);
        assertEquals(LcuSync.Status.IDLE, poll().status());

        client.session = ChampSelectTest.json(ChampSelectTest.DRAFT);
        LcuSync.State state = poll();
        assertEquals(LcuSync.Status.CHAMP_SELECT, state.status());
        assertEquals(103, state.champSelect().ally().get(1).champion());
        assertEquals(List.of(103, 59, 412), state.pickable());

        client.session = null;
        assertEquals(LcuSync.Status.IDLE, poll().status());
        assertTrue(poll().pickable().isEmpty());
    }

    @Test
    void enablingReportsConnectingRightAway() {
        sync.setEnabled(true);
        assertEquals(LcuSync.Status.CONNECTING, sync.state().status(), "Der Schalter bleibt sofort an");
        assertEquals(LcuSync.Status.CONNECTING, published.get(published.size() - 1).status());
        assertTrue(client.calls.isEmpty(), "Abgefragt wird erst im nächsten Abgleich");
    }

    @Test
    void onlyChangesArePublished() {
        sync.setEnabled(true);
        client.session = ChampSelectTest.json(ChampSelectTest.DRAFT);
        poll();
        int count = published.size();
        poll();
        poll();
        assertEquals(count, published.size(), "Gleicher Stand, keine neue Meldung");
    }

    @Test
    void pickableChampionsAreReadOncePerChampSelect() {
        sync.setEnabled(true);
        client.session = ChampSelectTest.json(ChampSelectTest.DRAFT);
        poll();
        poll();
        poll();
        assertEquals(1, client.calls.stream().filter(e -> e == LcuEndpoint.PICKABLE_CHAMPIONS).count());
    }

    @Test
    void pickableChampionsAreReadAgainForANewChampSelectAndAfterReconnecting() {
        sync.setEnabled(true);
        client.session = ChampSelectTest.json(ChampSelectTest.DRAFT);
        poll();
        ((ObjectNode) client.session).put("gameId", 999_999);
        assertEquals(List.of(103, 59, 412), poll().pickable());
        assertEquals(2, pickableCalls(), "Neue Auswahl: Liste neu lesen");

        client.failure = new IOException("Verbindung abgelehnt");
        poll();
        client.failure = null;
        assertEquals(List.of(103, 59, 412), poll().pickable());
        assertEquals(3, pickableCalls(), "Nach neuer Verbindung einmal neu lesen");
    }

    private long pickableCalls() {
        return client.calls.stream().filter(e -> e == LcuEndpoint.PICKABLE_CHAMPIONS).count();
    }

    @Test
    void unreachableClientIsLookedUpAgain() {
        sync.setEnabled(true);
        poll();
        client.failure = new IOException("Verbindung abgelehnt");
        LcuSync.State state = poll();
        assertEquals(LcuSync.Status.UNREACHABLE, state.status());
        assertTrue(state.message().contains("Verbindung abgelehnt"));
        assertTrue(!state.message().contains("geheim"), "Das Passwort erscheint nie in Meldungen");

        int before = lookups.get();
        client.failure = null;
        assertEquals(LcuSync.Status.IDLE, poll().status());
        assertEquals(before + 1, lookups.get(), "Neuer Start des Clients: Zugang neu lesen");
    }

    @Test
    void champSelectBelongsOnlyToTheChampSelectState() {
        ChampSelect cs = ChampSelect.parse(ChampSelectTest.json(ChampSelectTest.DRAFT));
        assertThrows(IllegalArgumentException.class,
                () -> new LcuSync.State(LcuSync.Status.IDLE, "", cs, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new LcuSync.State(LcuSync.Status.CHAMP_SELECT, "", null, List.of()));
    }

    @Test
    void failingConnectionSetupIsReportedAndRetried() {
        sync.setEnabled(true);
        connectFailure = new IllegalStateException("TLS für den League-Client nicht einrichtbar");
        LcuSync.State state = poll();
        assertEquals(LcuSync.Status.UNREACHABLE, state.status());
        assertTrue(state.message().contains("TLS"));

        connectFailure = null;
        assertEquals(LcuSync.Status.IDLE, poll().status(), "Beim nächsten Abgleich neu verbinden");
    }

    @Test
    void disablingStopsAndForgetsTheConnection() {
        sync.setEnabled(true);
        client.session = ChampSelectTest.json(ChampSelectTest.DRAFT);
        poll();
        sync.setEnabled(false);
        assertEquals(LcuSync.Status.OFF, sync.state().status());
        int calls = client.calls.size();
        poll();
        assertEquals(calls, client.calls.size());
    }

    @Test
    void onlyTheAllowedReadOnlyEndpointsAreUsed() {
        sync.setEnabled(true);
        client.session = ChampSelectTest.json(ChampSelectTest.DRAFT);
        poll();
        assertTrue(EnumSet.allOf(LcuEndpoint.class).containsAll(client.calls));
        assertEquals(List.of("/lol-champ-select/v1/session", "/lol-champ-select/v1/pickable-champion-ids"),
                EnumSet.allOf(LcuEndpoint.class).stream().map(LcuEndpoint::path).toList(),
                "Neue Endpunkte nur nach Prüfung, siehe docs/client-sync.md");
    }

    @Test
    void pollingPaceFollowsTheState() {
        ManualScheduler scheduler = new ManualScheduler();
        try (LcuSync chain = new LcuSync(() -> found, lockfile -> client, state -> { }, scheduler)) {
            chain.setEnabled(true);
            assertEquals(0, scheduler.lastDelay(), "Erste Abfrage sofort");

            found = Optional.empty();
            scheduler.runNext();
            assertEquals(LcuSync.NO_CLIENT_DELAY_MS, scheduler.lastDelay());

            found = Optional.of(LOCKFILE);
            scheduler.runNext();
            assertEquals(LcuSync.IDLE_DELAY_MS, scheduler.lastDelay());

            client.session = ChampSelectTest.json(ChampSelectTest.DRAFT);
            scheduler.runNext();
            assertEquals(LcuSync.CHAMP_SELECT_DELAY_MS, scheduler.lastDelay());
            assertEquals(1, scheduler.pending());

            chain.setEnabled(false);
            assertEquals(0, scheduler.pending(), "Ausschalten bricht die geplante Abfrage ab");
        }
    }

    @Test
    void chainContinuesWhenTheListenerFails() {
        ManualScheduler scheduler = new ManualScheduler();
        AtomicInteger notified = new AtomicInteger();
        try (LcuSync chain = new LcuSync(() -> found, lockfile -> client, state -> {
            if (notified.incrementAndGet() > 1) {
                throw new IllegalStateException("Ereignis nicht zustellbar");
            }
        }, scheduler)) {
            chain.setEnabled(true);
            scheduler.runNext();
            assertEquals(1, scheduler.pending(), "Die nächste Abfrage ist trotz Fehler geplant");
        }
    }

    @Test
    void quickOffOnDuringARunningPollDoesNotCreateASecondPollingChain() {
        ManualScheduler scheduler = new ManualScheduler();
        AtomicInteger lookupCalls = new AtomicInteger();
        AtomicReference<LcuSync> holder = new AtomicReference<>();
        Supplier<Optional<LcuLockfile>> locator = () -> {
            if (lookupCalls.incrementAndGet() == 1) {
                // Der Abgleich läuft gerade und hält den Monitor; Aus und An kommen währenddessen (hier
                // wiederbetretend aus demselben Thread, damit die Reihenfolge feststeht).
                holder.get().setEnabled(false);
                holder.get().setEnabled(true);
            }
            return Optional.of(LOCKFILE);
        };
        try (LcuSync chain = new LcuSync(locator, lockfile -> client, state -> { }, scheduler)) {
            holder.set(chain);
            chain.setEnabled(true);
            scheduler.runNext();
            assertEquals(1, scheduler.pending(), "Nur die Kette der neuen Runde plant weiter");
        }
    }
}
