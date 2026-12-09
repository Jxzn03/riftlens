package com.leaguetool.update;

import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.data.http.HttpResult;
import com.leaguetool.data.http.JavaHttpFetcher;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Map;

/** Zugriff auf GitHub: Release-Info abfragen und Release-Dateien herunterladen. */
final class GitHubClient {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    /** Längste Pause ohne Daten beim Download; danach Abbruch statt endlosem Warten. */
    private static final int READ_TIMEOUT_MS = 30_000;

    private GitHubClient() {
    }

    /** Neuestes Release; mit {@code prerelease} auch Pre-Releases. */
    static GitHubRelease latest(HttpFetcher http, boolean prerelease) throws IOException {
        HttpResult r = http.get(prerelease ? GitHubRelease.LIST_API : GitHubRelease.LATEST_API,
                Map.of("Accept", "application/vnd.github+json", "X-GitHub-Api-Version", "2022-11-28"));
        if (r.status() == 404) {
            throw new IOException("Auf GitHub ist noch kein Release veröffentlicht");
        }
        if (r.status() == 403 || r.status() == 429) {
            throw new IOException("GitHub-Abfragelimit erreicht, bitte später erneut versuchen");
        }
        if (!r.isSuccess()) {
            throw new IOException("GitHub antwortet mit HTTP " + r.status());
        }
        var json = Json.MAPPER.readTree(r.body());
        return prerelease ? GitHubRelease.parseNewest(json) : GitHubRelease.parse(json);
    }

    /**
     * Download über HTTPS. GitHub leitet auf seinen Speicher um; {@link HttpURLConnection} folgt nur Weiterleitungen
     * im selben Protokoll (also nie auf HTTP) und bricht anders als {@code HttpClient} ab, wenn
     * {@value #READ_TIMEOUT_MS} ms lang keine Daten kommen.
     */
    static InputStream openDownload(String url) throws IOException {
        if (!url.startsWith(GitHubRelease.DOWNLOAD_PREFIX)) {
            throw new IOException("Download nur von " + GitHubRelease.RELEASES_PAGE);
        }
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", JavaHttpFetcher.USER_AGENT);
        connection.setRequestProperty("Accept", "application/octet-stream");
        int status = connection.getResponseCode();
        if (status != 200) {
            connection.disconnect();
            throw new IOException("Download fehlgeschlagen: HTTP " + status);
        }
        if (!"https".equalsIgnoreCase(connection.getURL().getProtocol())) {
            connection.disconnect();
            throw new IOException("Download nur über HTTPS");
        }
        return connection.getInputStream();
    }
}
