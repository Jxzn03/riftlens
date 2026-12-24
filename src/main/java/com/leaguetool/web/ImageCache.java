package com.leaguetool.web;

import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.ddragon.ImageRef;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.data.http.HttpStatusException;
import com.leaguetool.util.Errors;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Bilddateien: aus dem Cache oder einmal heruntergeladen. */
final class ImageCache {

    private static final System.Logger LOG = System.getLogger(ImageCache.class.getName());

    /** So lange wird ein fehlgeschlagener Bild-Abruf nicht wiederholt. */
    static final long RETRY_NANOS = TimeUnit.MINUTES.toNanos(10);

    private final FileCache cache;
    private final HttpFetcher http;
    private final AppSettings settings;
    private final Executor background;
    private final Map<String, CompletableFuture<Path>> downloads = new ConcurrentHashMap<>();
    /** Bild-URL → {@link System#nanoTime()}, bis zu dem ein fehlgeschlagener Abruf nicht wiederholt wird. */
    private final Map<String, Long> failedImages = new ConcurrentHashMap<>();

    ImageCache(FileCache cache, HttpFetcher http, AppSettings settings, Executor background) {
        this.cache = cache;
        this.http = http;
        this.settings = settings;
        this.background = background;
    }

    /**
     * Bilddatei aus dem Cache; fehlt sie, wird sie (je URL nur einmal gleichzeitig) heruntergeladen. Ein
     * fehlgeschlagener Abruf wird {@link #RETRY_NANOS} lang nicht wiederholt (außer im Offline-Modus, dort
     * scheitert er ohnehin sofort und soll nach dem Umschalten gleich wieder versucht werden).
     *
     * @throws IOException wenn das Bild weder im Cache liegt noch geladen werden kann
     */
    Path get(ImageRef ref) throws IOException {
        Optional<Path> existing = cache.file(ref.cacheScope(), ref.cacheKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        Long until = failedImages.get(ref.url());
        if (until != null) {
            if (until - System.nanoTime() > 0) {
                throw new IOException("Bild zuletzt nicht verfügbar");
            }
            failedImages.remove(ref.url(), until);
        }
        CompletableFuture<Path> future = downloads.computeIfAbsent(ref.url(), url ->
                CompletableFuture.supplyAsync(() -> {
                    try {
                        return cache.writeBytes(ref.cacheScope(), ref.cacheKey(), http.getBytes(url));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }, background));
        future.whenComplete((path, error) -> {
            if (error != null && !settings.offline()) {
                failedImages.put(ref.url(), System.nanoTime() + RETRY_NANOS);
                // Ein fehlendes Bild (HTTP-Status) ist normal; Platten- und Programmfehler sähen sonst genauso aus.
                Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
                if (!(cause instanceof UncheckedIOException io && io.getCause() instanceof HttpStatusException)
                        && !Failures.isExpected(cause)) {
                    LOG.log(System.Logger.Level.INFO, "Bilder konnten nicht geladen oder gespeichert werden", cause);
                }
            }
            downloads.remove(ref.url(), future);
        });
        try {
            return future.get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Unterbrochen", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException(Errors.message(e), e);
        }
    }
}
