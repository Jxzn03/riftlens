package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;

import com.leaguetool.util.FileTrees;
import com.leaguetool.util.Json;

import java.awt.Desktop;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.awt.Rectangle;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Öffnet die Oberfläche als eigenes Fenster ohne Browser-Leisten (App-Modus von Edge/Chrome) mit einem
 * eigenen Profil, damit sie vom normalen Browser getrennt bleibt.
 */
public final class AppWindow {

    private static final System.Logger LOG = System.getLogger(AppWindow.class.getName());

    private AppWindow() {
    }

    /** Kleinere gespeicherte Fenster gelten als unbrauchbar; dann startet das Fenster maximiert. */
    private static final int MIN_WIDTH = 640;
    private static final int MIN_HEIGHT = 420;
    private static final String MAXIMIZED = "--start-maximized";
    /** Obergrenze des Browser-Caches im eigenen Profil; ohne sie nimmt Chromium einen Anteil der freien Platte. */
    static final long DISK_CACHE_BYTES = 50L << 20;
    /**
     * Ordner nachgeladener Browser-Komponenten (Edge: Shopping, Wallet, Herkunftsdaten u. a.), die die Oberfläche nicht
     * braucht. Seit {@code --disable-component-update} kommen sie nicht wieder; vorhandene werden einmal gelöscht.
     */
    static final List<String> COMPONENT_DIRS = List.of("component_crx_cache", "ProvenanceData", "Edge Entity Extraction",
            "Edge Wallet", "Edge Shopping", "Subresource Filter", "extensions_crx_cache", "OnDeviceHeadSuggestModel",
            "optimization_guide_model_store", "WidevineCdm");
    /** Zuletzt gestarteter Browser-Prozess (nur der eigene App-Fenster-Browser mit eigenem Profil). */
    private static volatile Process opened;

    /** Feste Startparameter des App-Fensters, ohne Größe und Position. */
    static List<String> browserArgs(String url, Path profile) {
        return List.of("--app=" + url,
                "--user-data-dir=" + profile,
                "--no-first-run",
                "--no-default-browser-check",
                // Begrenzt das Profil: Browser-Cache fest statt eines Anteils der Platte, keine
                // nachgeladenen Browser-Komponenten (die Oberfläche läuft nur auf 127.0.0.1).
                "--disk-cache-size=" + DISK_CACHE_BYTES,
                "--disable-component-update",
                // Im Profil installierte Erweiterungen (gemessen: ein Werbeblocker) kosten sonst über 200 MB Arbeitsspeicher.
                "--disable-extensions");
    }

    /**
     * Schließt das selbst geöffnete App-Fenster regulär (vor dem Neustart durch ein Update). Unter Windows über
     * {@code taskkill} ohne {@code /F}: Das schickt dem Fenster eine normale Schließen-Nachricht, der Browser beendet
     * sich sauber. Hat der Browser die Seite an eine schon laufende Instanz übergeben, passiert nichts.
     */
    public static void closeOpened() {
        Process process = opened;
        if (process == null || !process.isAlive()) {
            return;
        }
        try {
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
                String root = System.getenv("SystemRoot");
                Path taskkill = Path.of(root == null || root.isBlank() ? "C:\\Windows" : root, "System32", "taskkill.exe");
                new ProcessBuilder(taskkill.toString(), "/PID", Long.toString(process.pid()))
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start().waitFor(5, TimeUnit.SECONDS);
            } else {
                process.destroy();
            }
            process.waitFor(3, TimeUnit.SECONDS);
        } catch (IOException e) {
            // Fenster bleibt offen und zeigt „Verbindung getrennt“
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Löscht nachgeladene Browser-Komponenten ({@link #COMPONENT_DIRS}) im eigenen Profil, aber nur, wenn kein Browser
     * es gerade benutzt: Chromium hält dann {@code lockfile} offen, unter Windows lässt sie sich nicht löschen. Der
     * Browser-Cache selbst bleibt; ihn kürzt Chromium auf {@link #DISK_CACHE_BYTES}. Fehler lassen das Profil, wie es ist.
     *
     * @return {@code true}, wenn aufgeräumt wurde (Profil frei)
     */
    static boolean trimProfile(Path profile) {
        // Linux/macOS: Chromium markiert ein benutztes Profil mit dem Link SingletonLock.
        if (Files.exists(profile.resolve("SingletonLock"), LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try {
            Files.deleteIfExists(profile.resolve("lockfile"));
        } catch (IOException e) {
            return false;
        }
        for (String dir : COMPONENT_DIRS) {
            Path p = profile.resolve(dir);
            if (!Files.isDirectory(p)) {
                continue;
            }
            try {
                FileTrees.deleteQuietly(p);
            } catch (IOException | RuntimeException ignored) {
                // beim nächsten Start erneut
            }
        }
        return true;
    }

    /**
     * Öffnet das Fenster maximiert oder in der zuletzt gespeicherten Größe und Lage.
     *
     * @param uiState {@code ui-state.json} der Oberfläche; ihr Feld {@code window} schreibt {@code core.js}
     * @return {@code false}, wenn weder ein passender Browser noch ein Standard-Browser startbar war
     */
    public static boolean open(String url, Path profile, Path uiState) {
        List<String> placement = placementArgs(readWindow(uiState), AppWindow::onScreen);
        for (Path exe : candidates()) {
            if (Files.isExecutable(exe)) {
                try {
                    Files.createDirectories(profile);
                    trimProfile(profile);
                    List<String> command = new ArrayList<>(List.of(exe.toString()));
                    command.addAll(browserArgs(url, profile));
                    command.addAll(placement);
                    // Arbeitsordner im Profil: sonst erbt der Browser den App-Ordner und sperrt ihn für das Update.
                    opened = new ProcessBuilder(command)
                            .directory(profile.toFile())
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                            .redirectError(ProcessBuilder.Redirect.DISCARD)
                            .start();
                    return true;
                } catch (IOException e) {
                    // nächsten Kandidaten versuchen
                    LOG.log(System.Logger.Level.WARNING, "Browserfenster nicht startbar", e);
                }
            }
        }
        return openInDefaultBrowser(url);
    }

    /**
     * Prüft einen Link der Oberfläche: nur vollständige Webadressen, nie Dateien, Programme oder Anmeldedaten.
     *
     * @return die Adresse oder {@code null}, wenn sie nicht geöffnet werden darf
     */
    static String externalLink(String url) {
        try {
            URI uri = new URI(url);
            boolean web = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
            return web && uri.getHost() != null && uri.getUserInfo() == null ? uri.toASCIIString() : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** Öffnet eine Adresse im Standard-Browser des Nutzers; {@code false}, wenn das nicht ging. */
    static boolean openInDefaultBrowser(String url) {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            // Nicht über Desktop.browse: Ein dadurch gestarteter Browser erbt den App-Ordner und sperrt ihn für das Update.
            String root = System.getenv("SystemRoot");
            Path system = Path.of(root == null || root.isBlank() ? "C:\\Windows" : root, "System32");
            try {
                new ProcessBuilder(system.resolve("rundll32.exe").toString(), "url.dll,FileProtocolHandler", url)
                        .directory(system.toFile())
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
                return true;
            } catch (IOException | SecurityException e) {
                LOG.log(System.Logger.Level.WARNING, "Standard-Browser nicht über rundll32 startbar", e);
            }
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                return true;
            }
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            LOG.log(System.Logger.Level.WARNING, "Standard-Browser nicht startbar", e);
            // try Linux fallback below
        }

        // Linux fallback: try xdg-open
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            try {
                Path xdg = Path.of("/usr/bin", "xdg-open");
                if (Files.isExecutable(xdg)) {
                    new ProcessBuilder(xdg.toString(), url)
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                            .redirectError(ProcessBuilder.Redirect.DISCARD)
                            .start();
                    return true;
                }
            } catch (IOException | SecurityException e) {
                // ignore
            }
        }
        return false;
    }

    /**
     * Startparameter für die Fensterlage: maximiert, wenn nichts Brauchbares gespeichert ist oder das Fenster maximiert
     * war; sonst die gespeicherte Größe und, falls sie auf einem Bildschirm liegt, die Position.
     */
    static List<String> placementArgs(JsonNode window, PositionCheck onScreen) {
        if (window == null || !window.isObject() || window.path("maximized").asBoolean(false)) {
            return List.of(MAXIMIZED);
        }
        int width = window.path("width").asInt(0);
        int height = window.path("height").asInt(0);
        if (width < MIN_WIDTH || height < MIN_HEIGHT) {
            return List.of(MAXIMIZED);
        }
        List<String> args = new ArrayList<>(List.of("--window-size=" + width + "," + height));
        if (window.path("x").isNumber() && window.path("y").isNumber()) {
            int x = window.path("x").asInt();
            int y = window.path("y").asInt();
            if (onScreen.visible(x, y, width, height)) {
                args.add("--window-position=" + x + "," + y);
            }
        }
        return args;
    }

    /** Ob ein Fenster an dieser Stelle sichtbar wäre (z. B. nach Abziehen eines zweiten Bildschirms nicht mehr). */
    @FunctionalInterface
    interface PositionCheck {
        boolean visible(int x, int y, int width, int height);
    }

    private static JsonNode readWindow(Path uiState) {
        try {
            return Files.isRegularFile(uiState) ? Json.MAPPER.readTree(uiState.toFile()).get("window") : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** Mindestens die Titelleiste (oberer Streifen) muss auf einem Bildschirm liegen, damit man das Fenster greifen kann. */
    private static boolean onScreen(int x, int y, int width, int height) {
        try {
            Rectangle titleBar = new Rectangle(x, y, width, 40);
            for (GraphicsDevice device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
                Rectangle overlap = device.getDefaultConfiguration().getBounds().intersection(titleBar);
                if (!overlap.isEmpty() && overlap.width >= 100) {
                    return true;
                }
            }
            return false;
        } catch (HeadlessException | SecurityException e) {
            return false;
        }
    }

    private static List<Path> candidates() {
        List<Path> result = new ArrayList<>();
        for (String env : List.of("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA")) {
            String base = System.getenv(env);
            if (base != null && !base.isBlank()) {
                result.add(Path.of(base, "Microsoft", "Edge", "Application", "msedge.exe"));
                result.add(Path.of(base, "Google", "Chrome", "Application", "chrome.exe"));
            }
        }
        result.add(Path.of("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"));
        result.add(Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"));
        for (String name : List.of("microsoft-edge", "google-chrome", "chromium", "chromium-browser")) {
            result.add(Path.of("/usr/bin", name));
        }
        return result;
    }
}
