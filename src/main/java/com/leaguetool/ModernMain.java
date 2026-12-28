package com.leaguetool;

import com.leaguetool.config.AppSettings;
import com.leaguetool.log.AppLog;
import com.leaguetool.web.AppWindow;
import com.leaguetool.web.SmokeTest;
import com.leaguetool.web.WebContext;
import com.leaguetool.web.WebServer;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * Einstiegspunkt der App: lokaler Server (nur 127.0.0.1) plus ein eigenes Edge-/Chrome-App-Fenster.
 *
 * <p>Parameter: {@code --no-window} (nur Server, URL auf stdout, kein automatisches Beenden),
 * {@code --port=N} (Standard: freier Port), {@code --smoke-test} (prüft alle Endpunkte und beendet sich).
 */
public final class ModernMain {

    private static final System.Logger LOG = System.getLogger(ModernMain.class.getName());

    private ModernMain() {
    }

    public static void main(String[] args) throws Exception {
        List<String> options = List.of(args);
        int port = options.stream().filter(o -> o.startsWith("--port="))
                .map(o -> Integer.parseInt(o.substring("--port=".length())))
                .findFirst().orElse(0);
        // Neben dem Protokoll: Beides lädt viele Klassen, und der Browser wartet auf die Adresse.
        FutureTask<WebServer.Reserved> reserving = new FutureTask<>(() -> WebServer.reserve(port));
        Thread.ofPlatform().name("lt-port").start(reserving);
        // Vor allem anderen: Auch Startfehler sollen im Protokoll stehen. Was main verlässt, meldet der Handler für
        // unbehandelte Ausnahmen; das Programm scheitert dann wie ohne Protokoll.
        try {
            AppLog.install(AppSettings.defaultHome());
        } catch (RuntimeException | LinkageError e) {
            // ohne Protokoll weiter
        }
        boolean smoke = options.contains("--smoke-test");
        boolean window = !smoke && !options.contains("--no-window");

        AppSettings settings = AppSettings.load(AppSettings.defaultHome());
        AppLog.secret(settings::riotApiKey);
        // Der Browser braucht selbst rund 200 ms bis zur ersten Anfrage: Er startet, sobald die Adresse feststeht, und
        // die App wird nebenher fertig.
        WebServer.Reserved reserved;
        try {
            reserved = reserving.get();
        } catch (ExecutionException e) {
            throw new IOException("Port " + port + " nicht belegbar", e.getCause());
        }
        if (!smoke) {
            System.out.println("RiftLens: " + reserved.entryUrl());
        }
        FutureTask<Boolean> opening = new FutureTask<>(
                () -> AppWindow.open(reserved.entryUrl(), settings.browserProfileDir(), settings.uiStateFile()));
        if (window) {
            Thread.ofPlatform().name("lt-window").start(opening);
        }
        try {
            start(settings, reserved, smoke, window);
        } catch (Exception | Error e) {
            if (window) {
                awaitWindow(opening);
                AppWindow.closeOpened(); // sonst bliebe ein Fenster mit einer Fehlerseite stehen
            }
            throw e;
        }
        if (window && !awaitWindow(opening)) {
            LOG.log(System.Logger.Level.WARNING, "Kein Browser gefunden, das Fenster öffnet sich nicht");
            System.out.println("Kein Browser gefunden. Bitte die URL oben manuell öffnen.");
        }
    }

    /** Wartet auf den Start des Browsers; {@code false}, wenn sich keiner starten ließ. */
    private static boolean awaitWindow(FutureTask<Boolean> opening) throws InterruptedException {
        try {
            return opening.get();
        } catch (ExecutionException e) {
            LOG.log(System.Logger.Level.WARNING, "Fenster nicht geöffnet", e);
            return false;
        }
    }

    private static void start(AppSettings settings, WebServer.Reserved reserved, boolean smoke, boolean window)
            throws Exception {
        WebContext ctx = new WebContext(settings);
        ctx.reload(); // vor dem Server: läuft auf eigenem Thread, während die Endpunkte entstehen
        WebServer server = WebServer.start(ctx, reserved);
        if (window) {
            server.exitWhenClosed(() -> System.exit(0));
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.close();
            ctx.close();
        }, "modern-shutdown"));

        if (smoke) {
            int code = SmokeTest.run(server);
            System.exit(code);
        }
        // Nach dem Start des Updaters: Fenster schließen und beenden, der Updater tauscht dann den App-Ordner.
        ctx.updates().onRestart(() -> {
            AppWindow.closeOpened();
            System.exit(0);
        });
        ctx.updates().checkOnStartup();
    }
}
