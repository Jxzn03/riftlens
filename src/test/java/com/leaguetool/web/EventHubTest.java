package com.leaguetool.web;

import com.leaguetool.util.Json;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;

class EventHubTest {

    @Test
    void publishAfterCloseDoesNotThrow() {
        EventHub hub = new EventHub(Json.MAPPER);
        hub.close();
        assertDoesNotThrow(() -> hub.publish("data-changed", Map.of("version", 1)));
    }

    @Test
    void publishWhileClosingDoesNotThrow() throws Exception {
        // Beenden mitten im Veröffentlichen (Shutdown-Hook gegen Worker-Thread): kein Fehler beim Aufrufer.
        for (int round = 0; round < 50; round++) {
            EventHub hub = new EventHub(Json.MAPPER);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            CountDownLatch started = new CountDownLatch(1);
            Thread publisher = Thread.ofPlatform().start(() -> {
                started.countDown();
                try {
                    for (int i = 0; i < 200; i++) {
                        hub.publish("progress", Map.of("step", i));
                    }
                } catch (Throwable t) {
                    failure.set(t);
                }
            });
            started.await();
            hub.close();
            publisher.join(5000);
            assertNull(failure.get(), () -> "Veröffentlichen beim Beenden warf: " + failure.get());
        }
    }
}
