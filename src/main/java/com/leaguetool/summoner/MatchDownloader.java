package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.util.Errors;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Lädt fehlende Matches parallel in eine {@link SummonerHistory}: mit Fortschritt, Abbruch und Zwischenspeichern. Das
 * Rate-Limit regelt der Client.
 */
final class MatchDownloader {

    private static final int PARALLEL_DOWNLOADS = 4;
    private static final long CANCEL_POLL_MILLIS = 200;

    private final RiotApiClient api;
    private final FileCache cache;
    private final SummonerLookup.Progress progress;
    private final BooleanSupplier cancelled;
    private final LongSupplier clock;
    private final long saveIntervalNanos;

    MatchDownloader(RiotApiClient api, FileCache cache, SummonerLookup.Progress progress, BooleanSupplier cancelled,
                    LongSupplier clock, long saveIntervalNanos) {
        this.api = api;
        this.cache = cache;
        this.progress = progress;
        this.cancelled = cancelled;
        this.clock = clock;
        this.saveIntervalNanos = saveIntervalNanos;
    }

    /** Lädt {@code missing}; {@code cached} Matches lagen schon vor. Eine spürbare Wartezeit wird gemeldet. */
    void download(SummonerHistory history, List<String> missing, int cached) throws IOException {
        AtomicInteger done = new AtomicInteger();
        AtomicInteger shownWait = new AtomicInteger();
        progress.report(0, missing.size(), cached, 0);
        if (missing.isEmpty() || cancelled.getAsBoolean()) {
            return;
        }
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS, Thread.ofPlatform().daemon().name("lt-summoner").factory());
        try {
            List<Future<?>> downloads = new ArrayList<>();
            for (String id : missing) {
                downloads.add(pool.submit(() -> {
                    fetchMatch(history, id);
                    int wait = rateLimitWait();
                    shownWait.set(wait);
                    progress.report(done.incrementAndGet(), missing.size(), cached, wait);
                    return null;
                }));
            }
            // Beim Warten (alle 200 ms): Ändert sich die Wartezeit auf das Rate-Limit, den Fortschritt neu melden.
            Runnable tick = () -> {
                int wait = rateLimitWait();
                if (shownWait.getAndSet(wait) != wait) {
                    progress.report(done.get(), missing.size(), cached, wait);
                }
            };
            long lastSave = clock.getAsLong();
            for (Future<?> download : downloads) {
                if (!awaitUnlessCancelled(download, tick)) {
                    // Abbruch: laufende Abrufe unterbrechen und kurz auf sie warten, damit danach niemand mehr die
                    // Historie verändert. Fertige Matches bleiben, der Rest kommt bei der nächsten Abfrage.
                    pool.shutdownNow();
                    awaitTermination(pool);
                    return;
                }
                if (clock.getAsLong() - lastSave >= saveIntervalNanos) {
                    HistoryStore.trySave(cache, history);
                    lastSave = clock.getAsLong();
                }
            }
        } finally {
            // Bei einem Fehler nicht auf die restlichen (gedrosselten) Abrufe warten.
            pool.shutdownNow();
        }
    }

    /** Sekunden, die das Rate-Limit die nächste Anfrage noch aufhält; kurze Pausen gelten als 0. */
    private int rateLimitWait() {
        int seconds = (int) Math.ceil(api.nanosUntilAvailable(1) / 1e9);
        return seconds >= SummonerLookup.RATE_LIMIT_NOTICE_SECONDS ? seconds : 0;
    }

    /**
     * Wartet auf einen Abruf; prüft dabei alle {@value #CANCEL_POLL_MILLIS} ms den Abbruch und ruft {@code tick}.
     *
     * @return {@code false} bei Abbruch
     */
    private boolean awaitUnlessCancelled(Future<?> download, Runnable tick) throws IOException {
        while (true) {
            if (cancelled.getAsBoolean()) {
                return false;
            }
            try {
                download.get(CANCEL_POLL_MILLIS, TimeUnit.MILLISECONDS);
                return true;
            } catch (TimeoutException e) {
                tick.run();
            } catch (InterruptedException e) {
                if (cancelled.getAsBoolean()) {
                    // Abbrechen unterbricht auch das Warten; das Unterbrechungs-Flag ist damit schon gelöscht.
                    return false;
                }
                Thread.currentThread().interrupt();
                throw new IOException("Abfrage unterbrochen", e);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof IOException io) {
                    throw io;
                }
                throw new IOException(Errors.message(e), e);
            }
        }
    }

    private static void awaitTermination(ExecutorService pool) {
        try {
            pool.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void fetchMatch(SummonerHistory history, String id) throws IOException {
        try {
            JsonNode info = api.match(id).path("info");
            if (!history.add(id, info)) {
                history.markGone(id);
                return;
            }
            MatchParticipants.tryStore(cache, id, info);
        } catch (RiotApiException e) {
            if (!e.isNotFound()) {
                throw e;
            }
            // Riot kennt das Match nicht mehr: ein vorhandener (veralteter) Eintrag oder der alte Cache bleibt lesbar.
            if (history.match(id).isEmpty()) {
                adoptLegacy(history, id);
            }
            history.markGone(id);
        }
    }

    /**
     * Übernimmt ein Match aus dem früheren Cache (eine Datei je Match, alle Teilnehmer ohne Riot-ID). Dort wird
     * nichts mehr geschrieben; die Dateien bleiben für die Historien anderer Spieler lesbar. Nur noch Ersatz, wenn Riot
     * das Match nicht mehr liefert: Der alte Cache kennt weder Positionen noch Teams (Schema 1, ohne Lane-Gegner).
     */
    private void adoptLegacy(SummonerHistory history, String id) {
        try {
            Optional<String> legacy = cache.readText(FileCache.GLOBAL, SummonerHistory.LEGACY_PREFIX + id + ".json");
            if (legacy.isPresent()) {
                history.add(id, Json.MAPPER.readTree(legacy.get()), 1);
            }
        } catch (IOException e) {
            // unlesbar: dann fehlt das Match
        }
    }
}
