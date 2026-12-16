package com.leaguetool.data.http;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FailurePauseTest {

    @Test
    void blocksOnlyAfterAFailureAndOnlyForItsLength() {
        FailurePause pause = new FailurePause("Quelle", Duration.ofMinutes(1));
        assertDoesNotThrow(pause::check);
        pause.start();
        assertEquals("Quelle: Pause nach einem fehlgeschlagenen Abruf", assertThrows(IOException.class, pause::check).getMessage());

        FailurePause over = new FailurePause("Quelle", Duration.ZERO);
        over.start();
        assertDoesNotThrow(over::check);
    }

    @Test
    void offlineModeDoesNotStartAPause() {
        FailurePause pause = new FailurePause("Quelle", Duration.ofMinutes(1));
        pause.start(new OfflineAwareFetcher.OfflineException("https://example.org"));
        assertDoesNotThrow(pause::check);
        pause.start(new IOException("Zeitüberschreitung"));
        assertThrows(IOException.class, pause::check);
    }
}
