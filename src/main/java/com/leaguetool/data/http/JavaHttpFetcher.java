package com.leaguetool.data.http;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.GZIPInputStream;

/** {@link HttpFetcher} auf Basis von {@link java.net.http.HttpClient}. */
public final class JavaHttpFetcher implements HttpFetcher {

    public static final String USER_AGENT = "RiftLens (open-source desktop app)";
    /** Gesamtfrist für einen Abruf samt Body (Header-Frist: 30 s). */
    static final Duration DEFAULT_TOTAL_TIMEOUT = Duration.ofSeconds(90);

    /**
     * Entsteht im Hintergrund: Der erste HttpClient eines Programmlaufs kostet rund 80 ms (TLS), auf die der Start
     * sonst warten müsste. Der erste Abruf wartet, falls er noch nicht fertig ist.
     */
    private final CompletableFuture<HttpClient> client;
    private final Duration requestTimeout;
    private final Duration totalTimeout;

    public JavaHttpFetcher() {
        this(Duration.ofSeconds(10), Duration.ofSeconds(30));
    }

    public JavaHttpFetcher(Duration connectTimeout, Duration requestTimeout) {
        this(connectTimeout, requestTimeout, DEFAULT_TOTAL_TIMEOUT);
    }

    /**
     * @param requestTimeout bis die Antwort-Header da sind (Eigenschaft des JDK-Clients)
     * @param totalTimeout   Gesamtfrist je Abruf inklusive Body: ein Server, der nach den Headern hängt, blockiert
     *                       sonst unbegrenzt
     */
    public JavaHttpFetcher(Duration connectTimeout, Duration requestTimeout, Duration totalTimeout) {
        this.client = CompletableFuture.supplyAsync(() -> HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
        this.requestTimeout = requestTimeout;
        this.totalTimeout = totalTimeout;
    }

    @Override
    public HttpResult get(String url, Map<String, String> headers) throws IOException {
        return send(url, headers, HttpRequest.newBuilder(URI.create(url)).GET());
    }

    @Override
    public HttpResult post(String url, Map<String, String> headers, String body) throws IOException {
        return send(url, headers, HttpRequest.newBuilder(URI.create(url)).POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private HttpResult send(String url, Map<String, String> headers, HttpRequest.Builder builder) throws IOException {
        builder.timeout(requestTimeout).header("User-Agent", USER_AGENT);
        headers.forEach(builder::header);
        CompletableFuture<HttpResponse<byte[]>> future =
                client.join().sendAsync(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        try {
            HttpResponse<byte[]> response = future.get(totalTimeout.toMillis(), TimeUnit.MILLISECONDS);
            return new HttpResult(response.statusCode(), decode(response), response.headers().map());
        } catch (TimeoutException e) {
            future.cancel(true); // bricht den Austausch samt hängendem Body ab
            throw new HttpTimeoutException("Zeitüberschreitung beim Abruf von " + url);
        } catch (InterruptedException e) {
            future.cancel(true);
            throw Interrupts.toIo(e, "Abgebrochen: " + url);
        } catch (ExecutionException e) {
            // Die Ausnahme entstand auf einem Thread des HttpClient. Der angehängte Stapel zeigt, wer abgerufen hat;
            // ohne ihn hielte das Protokoll auch den Text eines privaten Abrufs für unbedenklich.
            if (e.getCause() != null) {
                e.getCause().addSuppressed(new IOException("Aufrufer"));
            }
            throw Futures.cause(e);
        }
    }

    /** Entpackt gzip-Antworten (nur, wenn der Aufrufer {@code Accept-Encoding: gzip} gesendet hat). */
    private static byte[] decode(HttpResponse<byte[]> response) throws IOException {
        byte[] body = response.body();
        boolean gzip = response.headers().firstValue("Content-Encoding")
                .filter(v -> v.trim().equalsIgnoreCase("gzip")).isPresent();
        if (!gzip || body.length == 0) {
            return body;
        }
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
            return in.readAllBytes();
        }
    }
}
