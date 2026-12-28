package com.leaguetool.web;

import com.leaguetool.cache.FileCache;
import com.leaguetool.data.ddragon.DDragonClient;
import com.leaguetool.data.ddragon.ImageRef;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.util.Errors;
import com.leaguetool.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lokaler HTTP-Server der modernen Oberfläche (JDK-Server, keine zusätzliche Bibliothek).
 *
 * <p>Andere Programme und Webseiten dürfen nicht zugreifen: Der Server hört nur auf 127.0.0.1, prüft den
 * Host-Header (gegen DNS-Rebinding), verlangt ein zufälliges Sitzungs-Token als Cookie und bei
 * schreibenden Anfragen eine passende {@code Origin}.
 */
public final class WebServer implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(WebServer.class.getName());

    private static final int THREADS = 32;
    private static final int MAX_BODY = 1024 * 1024;
    private static final String RESOURCE_ROOT = "/com/leaguetool/web";
    private static final String PREACT_RESOURCE = "/META-INF/resources/webjars/htm/3.1.1/preact/standalone.module.js";
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
            + "connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
    private static final Pattern STATIC_PATH = Pattern.compile("/(?:js/)?[a-z0-9-]+\\.(?:js|css|svg)");
    private static final Pattern PATCH = Pattern.compile("\\d+\\.\\d+\\.\\d+");
    private static final Pattern IMAGE_FILE = Pattern.compile("[A-Za-z0-9._-]+\\.(?:png|jpg|webp)");
    private static final Pattern RUNE_ICON = Pattern.compile("[A-Za-z0-9._/-]+\\.(?:png|jpg|webp)");
    private static final Pattern SPLASH = Pattern.compile("[A-Za-z0-9]+_0\\.jpg");
    private static final Pattern REQUEST_HEAD = Pattern.compile("[A-Z]{3,7} (?:/api/[a-z-]{1,30}|/(?:img|js)(?=/|$)|/)");
    private static final List<String> IMAGE_GROUPS = List.of("champion", "item", "spell", "passive", "profileicon", "map");

    private final WebContext ctx;
    private final ApiRoutes routes;
    private final EventHub events;
    private final HttpServer server;
    private final ExecutorService executor;
    private final String token;
    private final String host;
    private final String cookieName;
    private final Map<String, Resource> resources = new HashMap<>();

    /**
     * Belegter Port samt Token: Die Adresse steht fest, bevor die App fertig ist. Anfragen warten bis
     * {@link WebServer#start(WebContext, Reserved)} in der Warteschlange des Betriebssystems.
     */
    public static final class Reserved {
        private final HttpServer server;
        private final String token;
        private final String host;

        static {
            // Ohne diesen Schalter hält der Server das Ende einer Antwort zurück, bis der Browser den Anfang bestätigt
            // (Nagle und Delayed ACK): Beim Öffnen des Fensters kostete das rund 45 ms. Muss vor dem ersten HttpServer gelten.
            if (System.getProperty("sun.net.httpserver.nodelay") == null) {
                System.setProperty("sun.net.httpserver.nodelay", "true");
            }
        }

        private Reserved(int port) throws IOException {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
            InetAddress loopback = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
            this.server = HttpServer.create(new InetSocketAddress(loopback, port), 64);
            this.host = "127.0.0.1:" + server.getAddress().getPort();
        }

        /** URL, mit der ein Fenster die Sitzung beginnt (enthält das Token). */
        public String entryUrl() {
            return "http://" + host + "/?t=" + token;
        }
    }

    private WebServer(WebContext ctx, Reserved reserved) {
        this.ctx = ctx;
        this.routes = new ApiRoutes(ctx);
        this.events = new EventHub(Json.MAPPER);
        this.token = reserved.token;
        this.server = reserved.server;
        this.executor = Executors.newFixedThreadPool(THREADS, Thread.ofPlatform().daemon().name("lt-http").factory());
        this.host = reserved.host;
        this.cookieName = "lt_session_" + server.getAddress().getPort();
        server.setExecutor(executor);
        server.createContext("/", this::dispatch);
    }

    /** Belegt einen Port; {@code port == 0} wählt einen freien (mehrere Instanzen sind möglich). */
    public static Reserved reserve(int port) throws IOException {
        return new Reserved(port);
    }

    /** Belegt einen Port wie {@link #reserve(int)} und startet den Server. */
    public static WebServer start(WebContext ctx, int port) throws IOException {
        return start(ctx, reserve(port));
    }

    /** Startet den Server auf dem belegten Port und beantwortet dabei schon wartende Anfragen. */
    public static WebServer start(WebContext ctx, Reserved reserved) {
        WebServer web = new WebServer(ctx, reserved);
        ctx.setEvents(web.events::publish);
        web.server.start();
        return web;
    }

    /** URL, mit der ein Fenster die Sitzung beginnt (enthält das Token). */
    public String entryUrl() {
        return "http://" + host + "/?t=" + token;
    }

    public String baseUrl() {
        return "http://" + host;
    }

    /** Wert des Cookie-Headers einer angemeldeten Sitzung (für Prüfungen). */
    public String sessionCookie() {
        return cookieName + "=" + token;
    }

    /** Beendet die App über {@code action}, sobald das letzte Fenster geschlossen wurde. */
    public void exitWhenClosed(Runnable action) {
        events.exitWhenClosed(action);
    }

    private void dispatch(HttpExchange ex) {
        try {
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            ex.getResponseHeaders().set("Referrer-Policy", "no-referrer");
            if (!host.equals(ex.getRequestHeaders().getFirst("Host"))) {
                sendText(ex, 403, "Forbidden");
                return;
            }
            String path = ex.getRequestURI().getPath();
            String entryToken = "/".equals(path) ? queryParams(ex.getRequestURI().getRawQuery()).get("t") : null;
            if (entryToken != null && matchesToken(entryToken)) {
                ex.getResponseHeaders().add("Set-Cookie", sessionCookie() + "; Path=/; HttpOnly; SameSite=Strict");
                ex.getResponseHeaders().set("Location", "/");
                ex.sendResponseHeaders(302, -1);
                ex.close();
                return;
            }
            if (!hasSession(ex)) {
                sendText(ex, 401, "Bitte die App über ihr Startprogramm öffnen.");
                return;
            }
            boolean reading = "GET".equals(ex.getRequestMethod());
            String origin = ex.getRequestHeaders().getFirst("Origin");
            if (!reading && origin != null && !origin.equals(baseUrl())) {
                sendText(ex, 403, "Forbidden");
                return;
            }
            if (path.equals("/api/events")) {
                events.add(ex);
            } else if (path.startsWith("/api/")) {
                api(ex, path);
            } else if (reading && path.startsWith("/img/")) {
                image(ex, path.substring("/img/".length()));
            } else if (reading) {
                staticFile(ex, path);
            } else {
                sendText(ex, 405, "Method Not Allowed");
            }
        } catch (ApiException e) {
            sendError(ex, e.status(), e.getMessage());
        } catch (IOException e) {
            // Meist: Fenster während der Antwort geschlossen
            ex.close();
        } catch (Exception e) {
            LOG.log(System.Logger.Level.WARNING, "Unerwarteter Fehler bei " + shortRequest(request(ex)), e);
            sendError(ex, 500, Errors.message(e));
        } catch (Error e) {
            // Z. B. NoClassDefFoundError, wenn die Klassendateien während der Laufzeit ersetzt werden (Build im selben
            // Ordner): Ohne Antwort bliebe die Anfrage für immer offen.
            LOG.log(System.Logger.Level.ERROR, "Schwerer Fehler bei " + shortRequest(request(ex)), e);
            sendError(ex, 500, Errors.message(e));
        }
    }

    private boolean matchesToken(String candidate) {
        return MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), candidate.getBytes(StandardCharsets.UTF_8));
    }

    private boolean hasSession(HttpExchange ex) {
        List<String> headers = ex.getRequestHeaders().get("Cookie");
        if (headers == null) {
            return false;
        }
        for (String header : headers) {
            for (String part : header.split(";")) {
                String[] pair = part.trim().split("=", 2);
                if (pair.length == 2 && pair[0].equals(cookieName) && matchesToken(pair[1])) {
                    return true;
                }
            }
        }
        return false;
    }

    private void api(HttpExchange ex, String path) throws Exception {
        List<String> segments = new ArrayList<>();
        for (String s : path.substring("/api/".length()).split("/")) {
            if (!s.isEmpty()) {
                segments.add(s);
            }
        }
        byte[] body;
        try (InputStream in = ex.getRequestBody()) {
            body = in.readNBytes(MAX_BODY + 1);
        }
        if (body.length > MAX_BODY) {
            throw new ApiException(413, "Anfrage zu groß");
        }
        Object result;
        try {
            result = routes.handle(ex.getRequestMethod(), segments, queryParams(ex.getRequestURI().getRawQuery()), body);
        } catch (IOException e) {
            // Fehler beim Abruf externer Daten: Meldung an die Oberfläche statt abgebrochener Verbindung. Ungültige
            // Anfragen (400) und lokale Dateifehler (500) melden die Endpunkte selbst als ApiException.
            logFetchFailure(request(ex), e);
            throw new ApiException(502, Errors.message(e));
        }
        byte[] bytes = responseBytes(result, ex.getRequestMethod() + " " + path);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        send(ex, 200, "application/json; charset=utf-8", bytes);
    }

    /**
     * Antwort als JSON-Bytes. Scheitert die Serialisierung (Programmfehler, kein abgebrochenes Fenster), wird sie
     * protokolliert und als 500 mit Meldung gemeldet, statt die Verbindung abzubrechen oder als 502 zu erscheinen.
     */
    static byte[] responseBytes(Object result, String request) {
        try {
            return result instanceof byte[] raw ? raw : Json.MAPPER.writeValueAsBytes(result);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Antwort auf " + shortRequest(request) + " nicht serialisierbar", e);
            throw new ApiException(500, "Antwort konnte nicht erzeugt werden: " + Errors.message(e));
        }
    }

    private static String request(HttpExchange ex) {
        return ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
    }

    /**
     * Anfrage fürs Protokoll: Methode und erster Pfadteil ({@code GET /api/summoner}). Dahinter stehen Riot-IDs,
     * Match-IDs oder Champions.
     */
    static String shortRequest(String request) {
        Matcher m = REQUEST_HEAD.matcher(request);
        return m.lookingAt() ? m.group() : "eine Anfrage";
    }

    /** Ein Netzfehler, den der Nutzer als 502 sieht; im Offline-Modus und bei Abbruch ohne Meldung. */
    private void logFetchFailure(String request, IOException e) {
        if (!ctx.settings().offline() && !Failures.isExpected(e)
                && !(e instanceof RiotApiException riot && riot.isNotFound())) {
            LOG.log(System.Logger.Level.INFO, "Abruf externer Daten fehlgeschlagen (502): " + shortRequest(request), e);
        }
    }

    private static Map<String, String> queryParams(String raw) {
        Map<String, String> params = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return params;
        }
        for (String pair : raw.split("&")) {
            String[] kv = pair.split("=", 2);
            try {
                params.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                        kv.length == 2 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
            } catch (IllegalArgumentException e) {
                throw new ApiException(400, "Ungültige Anfrage");
            }
        }
        return params;
    }

    private void image(HttpExchange ex, String path) throws IOException {
        ImageRef ref = imageRef(path);
        if (ref == null) {
            sendText(ex, 404, "Not Found");
            return;
        }
        Path file;
        try {
            file = ctx.images().get(ref);
        } catch (IOException e) {
            // Ohne Netz bleiben nicht gecachte Bilder leer (die Oberfläche blendet sie aus). Der Server versucht es
            // erst nach einer Weile wieder, so lange darf auch der Browser die Antwort behalten (offline nicht: Nach
            // dem Umschalten sollen die Bilder gleich kommen).
            ex.getResponseHeaders().set("Cache-Control", ctx.settings().offline() ? "no-store"
                    : "private, max-age=" + TimeUnit.NANOSECONDS.toSeconds(ImageCache.RETRY_NANOS));
            sendText(ex, 404, "Not Found");
            return;
        }
        ex.getResponseHeaders().set("Content-Type", path.endsWith(".jpg") ? "image/jpeg"
                : path.endsWith(".webp") ? "image/webp" : "image/png");
        // URLs enthalten Patch bzw. Dateinamen und ändern sich nicht: der Browser muss nie nachfragen.
        ex.getResponseHeaders().set("Cache-Control", "private, max-age=31536000, immutable");
        long size = Files.size(file);
        ex.sendResponseHeaders(200, size == 0 ? -1 : size);
        try (OutputStream out = ex.getResponseBody()) {
            Files.copy(file, out);
        }
    }

    /** Übersetzt den Bildpfad in eine Data-Dragon-Referenz; nur bekannte Formen sind erlaubt. */
    private static ImageRef imageRef(String path) {
        if (path.contains("..")) {
            return null;
        }
        if (path.startsWith("rune/")) {
            String icon = path.substring("rune/".length());
            return RUNE_ICON.matcher(icon).matches() ? ImageRef.rune(icon) : null;
        }
        if (path.startsWith("splash/")) {
            String file = path.substring("splash/".length());
            return SPLASH.matcher(file).matches()
                    ? new ImageRef(DDragonClient.BASE_URL + "/cdn/img/champion/splash/" + file, FileCache.GLOBAL, "img/splash/" + file)
                    : null;
        }
        String[] parts = path.split("/");
        if (parts.length != 3 || !PATCH.matcher(parts[0]).matches() || !IMAGE_GROUPS.contains(parts[1])
                || !IMAGE_FILE.matcher(parts[2]).matches()) {
            return null;
        }
        return switch (parts[1]) {
            case "champion" -> ImageRef.champion(parts[0], parts[2]);
            case "item" -> ImageRef.item(parts[0], parts[2]);
            case "spell" -> ImageRef.spell(parts[0], parts[2]);
            case "profileicon" -> new ImageRef(DDragonClient.BASE_URL + "/cdn/" + parts[0] + "/img/profileicon/" + parts[2],
                    parts[0], "img/profileicon/" + parts[2]);
            case "map" -> new ImageRef(DDragonClient.BASE_URL + "/cdn/" + parts[0] + "/img/map/" + parts[2],
                    parts[0], "img/map/" + parts[2]);
            default -> ImageRef.passive(parts[0], parts[2]);
        };
    }

    private void staticFile(HttpExchange ex, String path) throws IOException {
        String resource;
        if (path.equals("/") || path.equals("/index.html")) {
            resource = RESOURCE_ROOT + "/index.html";
        } else if (path.equals("/vendor/htm-preact.js")) {
            resource = PREACT_RESOURCE;
        } else if (STATIC_PATH.matcher(path).matches()) {
            resource = RESOURCE_ROOT + path;
        } else {
            sendText(ex, 404, "Not Found");
            return;
        }
        Resource file = resource(resource);
        if (file == null) {
            sendText(ex, 404, "Not Found");
            return;
        }
        // Inhalt kommt aus dem Jar und ändert sich während des Laufs nicht: Der Browser darf ihn behalten, fragt aber
        // jedes Mal nach (no-cache) und bekommt bei gleichem Stand nur 304. Ein Update ändert den ETag.
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("ETag", file.etag());
        ex.getResponseHeaders().set("Content-Security-Policy", CSP);
        if (matchesEtag(ex.getRequestHeaders().getFirst("If-None-Match"), file.etag())) {
            ex.sendResponseHeaders(304, -1);
            ex.close();
            return;
        }
        send(ex, 200, contentType(resource), file.bytes());
    }

    /** {@code If-None-Match} enthält den ETag (auch als Liste oder schwach mit {@code W/}) oder {@code *}. */
    static boolean matchesEtag(String header, String etag) {
        if (header == null) {
            return false;
        }
        for (String candidate : header.split(",")) {
            String tag = candidate.strip();
            if (tag.startsWith("W/")) {
                tag = tag.substring(2);
            }
            if (tag.equals("*") || tag.equals(etag)) {
                return true;
            }
        }
        return false;
    }

    /** Statische Datei mit ETag (Hash des Inhalts). */
    private record Resource(byte[] bytes, String etag) {
    }

    private synchronized Resource resource(String name) throws IOException {
        Resource cached = resources.get(name);
        if (cached != null) {
            return cached;
        }
        try (InputStream in = WebServer.class.getResourceAsStream(name)) {
            if (in == null) {
                return null;
            }
            byte[] bytes = in.readAllBytes();
            Resource file = new Resource(bytes, etag(bytes));
            resources.put(name, file);
            return file;
        }
    }

    private static String etag(byte[] bytes) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            return "\"" + HexFormat.of().formatHex(hash, 0, 16) + "\"";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 fehlt", e);
        }
    }

    private static String contentType(String resource) {
        String name = resource.toLowerCase(Locale.ROOT);
        if (name.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (name.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (name.endsWith(".svg")) {
            return "image/svg+xml";
        }
        return "text/javascript; charset=utf-8";
    }

    private void sendError(HttpExchange ex, int status, String message) {
        try {
            send(ex, status, "application/json; charset=utf-8", Json.MAPPER.writeValueAsBytes(Map.of("error", message)));
        } catch (IOException e) {
            ex.close();
        }
    }

    private void sendText(HttpExchange ex, int status, String text) throws IOException {
        send(ex, status, "text/plain; charset=utf-8", text.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] bytes) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        events.close();
        server.stop(0);
        executor.shutdownNow();
    }
}
