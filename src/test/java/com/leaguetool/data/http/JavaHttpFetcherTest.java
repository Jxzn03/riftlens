package com.leaguetool.data.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** Prüft {@link JavaHttpFetcher} gegen einen lokalen Server auf 127.0.0.1 (kein Netz nach außen). */
class JavaHttpFetcherTest {

    private HttpServer server;
    private String base;
    private final CountDownLatch stop = new CountDownLatch(1);
    /** Wert des Accept-Encoding-Headers je Anfrage (leer, wenn nicht gesendet). */
    private final List<String> acceptEncodings = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hang", this::hangAfterHeaders);
        server.createContext("/text", this::plainOrGzip);
        server.createContext("/umleitung", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1/Hide on bush/KR1");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        stop.countDown();
        server.stop(0);
    }

    /** Schickt die Header und 10 Bytes, lässt den Rest des Bodys hängen. */
    private void hangAfterHeaders(HttpExchange ex) throws IOException {
        ex.sendResponseHeaders(200, 1000);
        OutputStream out = ex.getResponseBody();
        out.write(new byte[10]);
        out.flush();
        try {
            stop.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        ex.close();
    }

    /** Liefert gzip nur, wenn der Client es verlangt. */
    private void plainOrGzip(HttpExchange ex) throws IOException {
        String accept = ex.getRequestHeaders().getFirst("Accept-Encoding");
        acceptEncodings.add(accept == null ? "" : accept);
        byte[] plain = "{\"größe\":\"Ärger\"}".getBytes(StandardCharsets.UTF_8);
        byte[] body = plain;
        if (accept != null && accept.contains("gzip")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
                gzip.write(plain);
            }
            body = bytes.toByteArray();
            ex.getResponseHeaders().add("Content-Encoding", "gzip");
        }
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    @Test
    void hangingBodyEndsWithTimeoutInsteadOfBlockingForever() {
        JavaHttpFetcher fetcher = new JavaHttpFetcher(Duration.ofSeconds(2), Duration.ofSeconds(10),
                Duration.ofMillis(500));
        assertTimeoutPreemptively(Duration.ofSeconds(8), () ->
                assertThrows(HttpTimeoutException.class, () -> fetcher.get(base + "/hang", Map.of())));
    }

    @Test
    void getTextCompressedAsksForGzipAndReturnsThePlainText() throws IOException {
        JavaHttpFetcher fetcher = new JavaHttpFetcher();
        assertEquals("{\"größe\":\"Ärger\"}", fetcher.getTextCompressed(base + "/text"));
        assertEquals(List.of("gzip"), acceptEncodings);
    }

    @Test
    void getTextSendsNoAcceptEncodingAndStaysUnchanged() throws IOException {
        JavaHttpFetcher fetcher = new JavaHttpFetcher();
        assertEquals("{\"größe\":\"Ärger\"}", fetcher.getText(base + "/text"));
        assertEquals(List.of(""), acceptEncodings, "andere Quellen (z. B. Lolalytics) bekommen keinen neuen Header");
        assertFalse(fetcher.get(base + "/text", Map.of()).header("Content-Encoding").isPresent());
    }

    /** Fehler entstehen auf einem Thread des HttpClient; das Protokoll braucht den Aufrufer, um private Texte zu erkennen. */
    @Test
    void failuresCarryTheCallersStack() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new JavaHttpFetcher().get(base + "/umleitung", Map.of()));
        assertTrue(Arrays.stream(e.getSuppressed()).flatMap(s -> Arrays.stream(s.getStackTrace()))
                .anyMatch(f -> f.getClassName().equals(getClass().getName())), () -> Arrays.toString(e.getSuppressed()));
    }

    @Test
    void interruptionsAreExpectedButFailuresAreNot() {
        assertTrue(Failures.isExpected(new IOException("Abfrage unterbrochen", new InterruptedException())));
        assertFalse(Failures.isExpected(new IOException("Seite geändert?")));
    }
}
