package com.leaguetool.data.http;

import java.io.IOException;
import java.util.Map;

/**
 * Minimale HTTP-Abstraktion, damit Clients in Tests mit Fixtures statt echtem Netz laufen.
 * Unterbrechungen werden als {@link java.io.InterruptedIOException} gemeldet (Interrupt-Flag bleibt gesetzt).
 */
@FunctionalInterface
public interface HttpFetcher {

    /** Führt ein GET aus. Fehlerstatus (4xx/5xx) wird <em>nicht</em> als Exception gemeldet. */
    HttpResult get(String url, Map<String, String> headers) throws IOException;

    /** Führt ein POST mit Text-Body (UTF-8) aus; Fehlerstatus wie bei {@link #get}. Nur der echte Client kann es. */
    default HttpResult post(String url, Map<String, String> headers, String body) throws IOException {
        throw new IOException("POST wird nicht unterstützt: " + url);
    }

    /** GET, das bei Nicht-2xx eine {@link HttpStatusException} wirft. */
    default String getText(String url) throws IOException {
        return successText(url, Map.of());
    }

    /**
     * Wie {@link #getText(String)}, bittet den Server aber um gzip ({@code Accept-Encoding}); der Text ist danach
     * derselbe. Nur für große JSON-Antworten von Wiki und Data Dragon gedacht, nicht für andere Quellen.
     */
    default String getTextCompressed(String url) throws IOException {
        return successText(url, Map.of("Accept-Encoding", "gzip"));
    }

    /** Wie {@link #getText(String)}, aber für Binärdaten (Bilder). */
    default byte[] getBytes(String url) throws IOException {
        HttpResult r = get(url, Map.of());
        if (!r.isSuccess()) {
            throw new HttpStatusException(url, r.status(), null);
        }
        return r.body();
    }

    private String successText(String url, Map<String, String> headers) throws IOException {
        HttpResult r = get(url, headers);
        if (!r.isSuccess()) {
            throw new HttpStatusException(url, r.status(), r.text());
        }
        return r.text();
    }
}
