package com.leaguetool.update;

import com.leaguetool.config.AppSettings;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.util.AppVersion;
import com.leaguetool.util.Errors;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.security.PublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Automatisches Update über GitHub-Releases: beim Start (abschaltbar) oder von Hand prüfen, ob es ein neueres Release
 * gibt; auf Wunsch das ZIP laden, Ed25519-Signatur ({@link ReleaseSignature}), Prüfsumme und Inhalt prüfen, entpacken
 * und über den Updater ({@link UpdateInstaller}) den App-Ordner austauschen und RiftLens neu starten. Jede
 * Zustandsänderung geht als Ereignis {@code update} an die Fenster. Arbeitsordner: {@code <home>/update}
 * (Log {@code update.log}).
 */
public final class UpdateService implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(UpdateService.class.getName());

    /** Laufende Tätigkeit; ohne Tätigkeit {@code IDLE}. */
    public enum Phase { IDLE, CHECKING, DOWNLOADING, EXTRACTING, RESTARTING }

    /** Wobei der letzte Fehler auftrat. */
    private enum Action { CHECK, INSTALL }

    private record Failure(Action action, String text) {
    }

    /** Zeit für das Fenster, die Meldung „startet neu“ zu zeigen, bevor die App endet. */
    private static final long RESTART_DELAY_MS = 1500;

    private final AppSettings settings;
    private final HttpFetcher http;
    private final UpdatePackage.Download download;
    private final UpdateInstaller.Launcher launcher;
    private final Optional<Path> installDir;
    private final Predicate<Path> replaceable;
    private final PublicKey releaseKey;
    private final String currentText;
    private final Optional<Version> current;
    private final BiConsumer<String, Object> events;
    private final UpdateWorkspace workspace;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("lt-update").factory());

    /**
     * @param at      wann gesucht wurde
     * @param blocker warum sich das Release nicht automatisch installieren lässt, sonst leer
     */
    private record Check(GitHubRelease latest, Instant at, Optional<String> blocker) {
    }

    private volatile Runnable restart = () -> { };
    private Phase phase = Phase.IDLE;
    /** Ergebnis der letzten Suche; {@code null}, solange keine gelungen ist. */
    private Check lastCheck;
    private Failure failure;
    private double progress;
    private final UpdateWorkspace.Outcome lastResult;
    private long seq;

    /**
     * @param releaseKey öffentlicher Release-Schlüssel; {@code null} = keine automatische Installation
     */
    UpdateService(AppSettings settings, HttpFetcher http, UpdatePackage.Download download, UpdateInstaller.Launcher launcher,
            Optional<Path> installDir, Predicate<Path> replaceable, PublicKey releaseKey, String currentVersion,
            BiConsumer<String, Object> events) {
        this.settings = settings;
        this.http = http;
        this.download = download;
        this.launcher = launcher;
        this.installDir = installDir;
        this.replaceable = replaceable;
        this.releaseKey = releaseKey;
        this.currentText = currentVersion == null ? "" : currentVersion;
        this.current = Version.parse(currentText);
        this.events = events;
        this.workspace = new UpdateWorkspace(settings.home());
        this.lastResult = workspace.finishPreviousUpdate(currentText);
    }

    /**
     * Dienst für die laufende App.
     *
     * @param http   Abruf der Release-Info (beachtet den Offline-Modus)
     * @param events Ereignisse an die Fenster
     */
    public static UpdateService create(AppSettings settings, HttpFetcher http, BiConsumer<String, Object> events) {
        PublicKey key;
        try {
            key = ReleaseSignature.publicKey();
        } catch (IOException e) {
            key = null;
        }
        return new UpdateService(settings, http, GitHubClient::openDownload, UpdateInstaller::launchPowerShell,
                UpdateInstaller.detectInstallDir(), UpdateInstaller::replaceable, key, AppVersion.get(), events);
    }

    /** Beendet die App nach dem Start des Updaters (Fenster schließen, Prozess beenden). */
    public void onRestart(Runnable action) {
        restart = action;
    }

    /** Prüfung beim Programmstart, sofern in den Einstellungen erlaubt und nicht offline. */
    public void checkOnStartup() {
        if (settings.updateCheckEnabled() && !settings.offline()) {
            check();
        }
    }

    /** Startet eine Prüfung im Hintergrund (läuft schon etwas, bleibt es dabei) und liefert den Zustand. */
    public synchronized Map<String, Object> check() {
        if (phase != Phase.IDLE) {
            return stateLocked();
        }
        if (settings.offline()) {
            fail(Action.CHECK, "Offline-Modus aktiv, keine Update-Prüfung");
            return stateLocked();
        }
        begin(Phase.CHECKING);
        worker.execute(this::runCheck);
        return stateLocked();
    }

    /**
     * Startet Download und Installation des gefundenen Releases. Danach beendet sich die App, der Updater tauscht den
     * Ordner und startet die neue Version.
     *
     * @throws IllegalStateException wenn gerade etwas läuft, kein Update vorliegt oder es sich nicht installieren lässt
     */
    public synchronized Map<String, Object> install() {
        if (phase != Phase.IDLE) {
            throw new IllegalStateException("Es läuft bereits eine Update-Aktion");
        }
        if (!available()) {
            throw new IllegalStateException("Kein neueres Release gefunden");
        }
        if (settings.offline()) {
            throw new IllegalStateException("Offline-Modus aktiv, kein Download möglich");
        }
        // Beim Klick erneut prüfen: Ordner und Rechte können sich seit der Suche geändert haben.
        GitHubRelease release = lastCheck.latest();
        Optional<String> blocker = Optional.ofNullable(hint(release));
        lastCheck = new Check(release, lastCheck.at(), blocker);
        if (blocker.isPresent()) {
            publishLocked();
            throw new IllegalStateException(blocker.get());
        }
        progress = 0;
        begin(Phase.DOWNLOADING);
        worker.execute(() -> runInstall(release));
        return stateLocked();
    }

    /** Nach dem Speichern der Einstellungen: Fenster bekommen den neuen Stand des Schalters. */
    public synchronized void settingsChanged() {
        publishLocked();
    }

    /** Aktueller Zustand für die Oberfläche. */
    public synchronized Map<String, Object> state() {
        return stateLocked();
    }

    // ------------------------------------------------------------------ Prüfen

    private void runCheck() {
        try {
            // Mit dem Testschalter update.prerelease auch Pre-Releases; alle Prüfungen bleiben gleich.
            GitHubRelease release = GitHubClient.latest(http, settings.updatePrereleaseEnabled());
            String hint = isNewer(release) ? hint(release) : null;
            synchronized (this) {
                lastCheck = new Check(release, Instant.now(), Optional.ofNullable(hint));
                phase = Phase.IDLE;
                publishLocked();
            }
        } catch (IOException | RuntimeException e) {
            if (!Failures.isExpected(e)) {
                LOG.log(System.Logger.Level.INFO, "Update-Prüfung fehlgeschlagen", e);
            }
            fail(Action.CHECK, "Update-Prüfung fehlgeschlagen: " + Errors.message(e));
        }
    }

    private boolean available() {
        return lastCheck != null && isNewer(lastCheck.latest());
    }

    private boolean isNewer(GitHubRelease release) {
        return current.isPresent() && release.version().isNewerThan(current.get());
    }

    /** Grund, warum sich das Release nicht automatisch installieren lässt, oder {@code null}. */
    private String hint(GitHubRelease release) {
        if (installDir.isEmpty()) {
            return "Automatische Updates gehen nur in der installierten Version (RiftLens.exe). Neue Version bitte von GitHub laden.";
        }
        if (releaseKey == null) {
            return "Dieser RiftLens-Version fehlt der Signaturschlüssel für automatische Updates. Neue Version bitte von GitHub laden.";
        }
        if (release.asset() == null) {
            return "Das Release enthält kein passendes Windows-Paket. Bitte von GitHub laden.";
        }
        if (release.asset().signatureUrl() == null) {
            return "Das Release ist nicht signiert, RiftLens installiert es deshalb nicht automatisch. Bitte von GitHub laden.";
        }
        String foreign = foreignHint(installDir.get(), List.of());
        if (foreign != null) {
            return foreign;
        }
        if (!replaceable.test(installDir.get())) {
            return "Keine Schreibrechte im Ordner " + installDir.get().getParent() + ". Bitte von Hand aktualisieren.";
        }
        return null;
    }

    /**
     * Der Updater ersetzt den ganzen Programmordner. Liegen dort fremde Dateien (z. B. weil RiftLens direkt auf den
     * Desktop entpackt wurde), gingen sie verloren: dann nicht automatisch installieren.
     */
    private static String foreignHint(Path dir, List<String> packageEntries) {
        List<String> foreign;
        try {
            foreign = UpdateInstaller.foreignEntries(dir, packageEntries);
        } catch (IOException e) {
            return "Programmordner " + dir + " ist nicht lesbar. Bitte von Hand aktualisieren.";
        }
        if (foreign.isEmpty()) {
            return null;
        }
        String names = String.join(", ", foreign.subList(0, Math.min(3, foreign.size()))) + (foreign.size() > 3 ? ", …" : "");
        return "Im Programmordner " + dir + " liegen fremde Dateien (" + names + "). Das Update ersetzt den ganzen Ordner, "
                + "darum installiert RiftLens nur in einen eigenen Ordner. Dateien verschieben oder von Hand aktualisieren.";
    }

    // ------------------------------------------------------------------ Installieren

    private void runInstall(GitHubRelease release) {
        try {
            try (FileChannel lock = workspace.tryLock()) {
                if (lock == null) {
                    throw new IOException("Ein anderes RiftLens-Fenster installiert gerade ein Update");
                }
                workspace.trimLog();
                workspace.log("Update " + currentText + " -> " + release.version() + ": Download " + release.asset().url());
                Path app = UpdatePackage.fetch(download, releaseKey, release, workspace, this::onProgress,
                        () -> setPhase(Phase.EXTRACTING));
                startUpdater(app, release.version());
                setPhase(Phase.RESTARTING);
                Thread.sleep(RESTART_DELAY_MS);
                restart.run();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Update-Installation fehlgeschlagen", e);
            try {
                workspace.log("FEHLER: " + Errors.message(e));
            } catch (IOException ignored) {
                // Meldung kommt trotzdem in der Oberfläche an
            }
            fail(Action.INSTALL, "Update fehlgeschlagen: " + Errors.message(e));
        }
    }

    /**
     * Übergibt das entpackte Paket an den Updater. {@code pending.properties} verschwindet nur, wenn dieser nicht
     * startet: Läuft er, wartet er darauf, dass erst die neue Version die Datei entfernt.
     */
    private void startUpdater(Path app, Version version) throws IOException {
        Path target = installDir.orElseThrow();
        List<String> packageEntries = UpdatePackage.entries(app);
        String foreign = foreignHint(target, packageEntries);
        if (foreign != null) {
            throw new IOException(foreign);
        }
        workspace.writePending(version);
        try {
            List<Long> pids = new ArrayList<>();
            ProcessHandle self = ProcessHandle.current();
            pids.add(self.pid());
            self.parent().ifPresent(p -> pids.add(p.pid())); // jpackage-Starter, der den Java-Prozess startet
            workspace.log("Paket geprüft, starte Updater für " + target);
            launcher.launch(new UpdateInstaller.Plan(app, target, workspace.log(), workspace.pending(), pids,
                    List.copyOf(UpdateInstaller.allowedEntries(packageEntries)), inheritedHome()));
        } catch (IOException | RuntimeException e) {
            workspace.discardPending();
            throw e;
        }
    }
    /** {@code LEAGUETOOL_HOME} der laufenden App: Der Updater startet die neue Version außerhalb dieser Umgebung. */
    private static String inheritedHome() {
        String env = System.getenv("LEAGUETOOL_HOME");
        return env == null || env.isBlank() ? null : env;
    }

    private synchronized void onProgress(double fraction) {
        double clamped = Math.max(0, Math.min(1, fraction));
        if (clamped - progress >= 0.01 || (clamped >= 1 && progress < 1)) {
            progress = clamped;
            publishLocked();
        }
    }

    private synchronized void setPhase(Phase next) {
        phase = next;
        publishLocked();
    }

    // ------------------------------------------------------------------ Zustand

    /** Neue Tätigkeit: Der letzte Fehler ist damit erledigt. */
    private synchronized void begin(Phase next) {
        failure = null;
        setPhase(next);
    }

    private synchronized void fail(Action action, String text) {
        failure = new Failure(action, text);
        setPhase(Phase.IDLE);
    }

    private void publishLocked() {
        seq++;
        events.accept("update", stateLocked());
    }

    private Map<String, Object> stateLocked() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", seq);
        m.put("current", currentText);
        m.put("phase", phase.name().toLowerCase(Locale.ROOT));
        m.put("autoCheck", settings.updateCheckEnabled());
        m.put("checkedAt", lastCheck == null ? null : lastCheck.at().toString());
        Map<String, Object> release = null;
        if (lastCheck != null) {
            GitHubRelease latest = lastCheck.latest();
            release = new LinkedHashMap<>();
            release.put("version", latest.version().toString());
            release.put("name", latest.name());
            release.put("url", latest.pageUrl());
            release.put("notes", latest.notes());
            release.put("size", latest.asset() == null ? null : latest.asset().size());
        }
        m.put("latest", release);
        boolean available = available();
        m.put("available", available);
        String installHint = available ? lastCheck.blocker().orElse(null) : null;
        m.put("canInstall", available && installHint == null);
        m.put("installHint", installHint);
        m.put("progress", progress);
        m.put("error", failure == null ? null : failure.text());
        m.put("errorKind", failure == null ? null : failure.action().name().toLowerCase(Locale.ROOT));
        m.put("lastResult", lastResult);
        m.put("releasesUrl", GitHubRelease.RELEASES_PAGE);
        return m;
    }

    @Override
    public void close() {
        worker.shutdownNow();
    }
}
