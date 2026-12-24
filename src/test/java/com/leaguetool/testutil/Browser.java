package com.leaguetool.testutil;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Edge oder Chrome ohne Fenster, gesteuert über das DevTools-Protokoll (nur Bordmittel des JDK). Eigenes Profil in einem
 * Temp-Ordner, kein Zugriff auf das Netz außer 127.0.0.1. Beendet nur den selbst gestarteten Prozess.
 */
public final class Browser implements AutoCloseable {

    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(30);

    private final Process process;
    /** Bricht jemand den Testlauf ab, bleibt kein Browser zurück. */
    private final Thread killer;
    private final Path profile;
    private final HttpClient http = HttpClient.newHttpClient();
    private final WebSocket socket;
    private final AtomicInteger ids = new AtomicInteger();
    private final Map<Integer, CompletableFuture<JsonNode>> replies = new ConcurrentHashMap<>();
    private final Map<String, Page> pages = new ConcurrentHashMap<>();

    private Browser(Process process, Path profile, String url) {
        this.process = process;
        this.profile = profile;
        this.killer = new Thread(() -> kill(process));
        Runtime.getRuntime().addShutdownHook(killer);
        this.socket = http.newWebSocketBuilder().buildAsync(URI.create(url), new Listener()).join();
    }

    /** Installierter Edge oder Chrome (Windows, Linux, macOS); leer, wenn keiner da ist. */
    public static Optional<Path> find() {
        List<String> candidates = new ArrayList<>();
        for (String root : new String[] {System.getenv("ProgramFiles(x86)"), System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA")}) {
            if (root != null) {
                candidates.add(root + "/Microsoft/Edge/Application/msedge.exe");
                candidates.add(root + "/Google/Chrome/Application/chrome.exe");
            }
        }
        for (String name : List.of("microsoft-edge", "google-chrome", "chromium", "chromium-browser")) {
            candidates.add("/usr/bin/" + name);
        }
        candidates.add("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge");
        candidates.add("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
        return candidates.stream().map(Path::of).filter(Files::isExecutable).findFirst();
    }

    public static Browser start(Path executable) throws IOException, InterruptedException {
        Path profile = Files.createTempDirectory("riftlens-ui-");
        Process process = new ProcessBuilder(executable.toString(), "--headless=new", "--disable-gpu", "--no-first-run",
                "--no-default-browser-check", "--remote-debugging-port=0", "--user-data-dir=" + profile, "--window-size=1500,1000",
                "--disable-extensions", "--disable-component-update", "--disable-background-networking", "--disable-sync",
                "--host-resolver-rules=MAP * ~NOTFOUND , EXCLUDE 127.0.0.1", "about:blank")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            return new Browser(process, profile, debugUrl(process, profile));
        } catch (IOException | InterruptedException | RuntimeException e) {
            stop(process, profile);
            throw e;
        }
    }

    /** Der Browser schreibt Port und Pfad seiner Steuerung in das Profil, sobald er bereit ist. */
    private static String debugUrl(Process process, Path profile) throws IOException, InterruptedException {
        Path file = profile.resolve("DevToolsActivePort");
        long end = System.nanoTime() + COMMAND_TIMEOUT.toNanos();
        while (System.nanoTime() < end && process.isAlive()) {
            if (Files.isRegularFile(file)) {
                String[] lines = Files.readString(file).split("\\R");
                if (lines.length >= 2 && !lines[1].isBlank()) {
                    return "ws://127.0.0.1:" + lines[0].trim() + lines[1].trim();
                }
            }
            Thread.sleep(20);
        }
        throw new IOException("Browser meldet sich nicht (beendet: " + !process.isAlive() + ")");
    }

    /** Neue Seite in einer eigenen Sitzung (keine Cookies, kein Cache der vorigen). */
    public Page open(String url) {
        String context = send(null, "Target.createBrowserContext", Map.of()).path("browserContextId").asText();
        String target = send(null, "Target.createTarget", Map.of("url", "about:blank", "browserContextId", context,
                "width", 1500, "height", 1000)).path("targetId").asText();
        String session = send(null, "Target.attachToTarget", Map.of("targetId", target, "flatten", true)).path("sessionId").asText();
        Page page = new Page(this, session, context);
        pages.put(session, page);
        for (String domain : List.of("Runtime.enable", "Log.enable", "Page.enable")) {
            send(session, domain, Map.of());
        }
        send(session, "Page.navigate", Map.of("url", url));
        return page;
    }

    void closePage(Page page) {
        send(null, "Target.disposeBrowserContext", Map.of("browserContextId", page.context()));
        pages.remove(page.session());
    }

    JsonNode send(String session, String method, Map<String, ?> params) {
        int id = ids.incrementAndGet();
        ObjectNode message = Json.MAPPER.createObjectNode().put("id", id).put("method", method);
        message.set("params", Json.MAPPER.valueToTree(params));
        if (session != null) {
            message.put("sessionId", session);
        }
        CompletableFuture<JsonNode> reply = new CompletableFuture<>();
        replies.put(id, reply);
        try {
            synchronized (socket) {
                socket.sendText(message.toString(), true).join();
            }
            JsonNode answer = reply.get(COMMAND_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            if (answer.has("error")) {
                throw new IllegalStateException(method + ": " + answer.path("error"));
            }
            return answer.path("result");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(method, e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException(method + " ohne Antwort", e);
        } finally {
            replies.remove(id);
        }
    }

    private void received(String text) {
        JsonNode message;
        try {
            message = Json.MAPPER.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (message.has("id")) {
            CompletableFuture<JsonNode> reply = replies.get(message.path("id").asInt());
            if (reply != null) {
                reply.complete(message);
            }
            return;
        }
        Page page = pages.get(message.path("sessionId").asText());
        if (page != null) {
            page.event(message.path("method").asText(), message.path("params"));
        }
    }

    private final class Listener implements WebSocket.Listener {

        private final StringBuilder buffer = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                received(text);
            }
            webSocket.request(1);
            return null;
        }
    }

    @Override
    public void close() {
        try {
            send(null, "Browser.close", Map.of());
        } catch (RuntimeException e) {
            // schon beendet
        }
        http.shutdownNow();
        stop(process, profile);
        Runtime.getRuntime().removeShutdownHook(killer);
    }

    private static void kill(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static void stop(Process process, Path profile) {
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                kill(process);
                process.waitFor(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // Windows gibt die Dateien des Browsers manchmal erst kurz nach dem Ende frei.
        for (int i = 0; i < 20 && Files.exists(profile); i++) {
            try (Stream<Path> files = Files.walk(profile)) {
                files.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
            } catch (IOException | UncheckedIOException e) {
                // nächster Versuch
            }
            if (Files.exists(profile)) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
