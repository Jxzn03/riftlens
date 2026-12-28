package com.leaguetool.web;

import com.leaguetool.calc.sync.ItemPassiveUpdater;
import com.leaguetool.calc.sync.RuneEffectUpdater;
import com.leaguetool.calc.sync.UpdateReport;
import com.leaguetool.data.GameData;
import com.leaguetool.data.GameDataService;
import com.leaguetool.data.PatchTracker;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.util.Errors;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Lädt den aktuellen Patch, gleicht Item- und Runenwerte ab und hält den gültigen {@link Snapshot}. */
final class DataLoader implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(DataLoader.class.getName());

    private static final long LOAD_TIMEOUT_SECONDS = 120;

    private final WebContext ctx;
    private final PatchTracker patchTracker;
    private final ItemPassiveUpdater itemPassives;
    private final RuneEffectUpdater runeEffects;
    /** Ladevorgänge nacheinander: Nur so kann kein überholter Lauf globale Werte nach dem neuesten setzen. */
    private final ExecutorService loader = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("lt-load").factory());
    private final AtomicBoolean itemDataRefreshing = new AtomicBoolean();

    private volatile Snapshot snapshot;
    private int dataVersion;
    private CompletableFuture<GameData> loading;
    private long generation;
    /** Versionsliste beim ersten Laden nach dem Programmstart frisch abfragen, damit ein neuer Patch sofort zählt. */
    private volatile boolean versionsChecked;
    private volatile PatchTracker.Change lastPatchChange;

    /**
     * Ein geladener Datenstand mit allem, was {@code bootstrap} braucht, in einem Schritt gesetzt: Daten, Version,
     * Sprache, Berichte der Abgleiche und die einmal serialisierte Antwort.
     */
    record Snapshot(long generation, GameData data, int version, String locale, UpdateReport passives,
                    UpdateReport runes, PatchTracker.Change patchChange, CompletableFuture<byte[]> bootstrap) {

        /** Gleicher Datenstand mit neuen Berichten; die Startdaten sind noch zu serialisieren. */
        Snapshot withReports(UpdateReport newPassives, UpdateReport newRunes) {
            return new Snapshot(generation, data, version, locale, newPassives, newRunes, patchChange, new CompletableFuture<>());
        }

        Snapshot withVersion(int newVersion) {
            return new Snapshot(generation, data, newVersion, locale, passives, runes, patchChange, new CompletableFuture<>());
        }
    }

    /** Ein neuerer Ladevorgang hat den laufenden überholt. */
    private static final class Superseded extends RuntimeException {
        private Superseded() {
            super(null, null, false, false);
        }
    }

    DataLoader(WebContext ctx, PatchTracker patchTracker, ItemPassiveUpdater itemPassives, RuneEffectUpdater runeEffects) {
        this.ctx = ctx;
        this.patchTracker = patchTracker;
        this.itemPassives = itemPassives;
        this.runeEffects = runeEffects;
    }

    /** Patchwechsel, den dieser Programmlauf erkannt hat, oder {@code null}. */
    PatchTracker.Change patchChange() {
        PatchTracker.Change change = lastPatchChange;
        return change != null && change.isNew() ? change : null;
    }

    /**
     * Startet das Laden des aktuellen Patches; ein laufender älterer Ladevorgang wird verworfen.
     *
     * <p>Beim ersten Start nach einem Patchwechsel ({@link PatchTracker}) wird alles Patch-Abhängige erneuert: Data
     * Dragon liegt je Patch im Cache, Item-Passiven und Runenwerte werden neu abgeglichen, Wiki- und Lolalytics-Einträge
     * von vor dem Wechsel gelten als veraltet (Wiki-Championdaten werden gleich vorgeladen, der Rest beim ersten
     * Zugriff). Bei späteren Starts mit demselben Patch gilt der gespeicherte Stand; ist der Wiki-Stand der
     * Item-Passiven dann älter als einen Tag, gilt er vorerst weiter und wird im Hintergrund erneuert
     * ({@code data-changed}, falls sich dadurch etwas ändert).
     *
     * <p>Ladevorgänge laufen nacheinander auf einem eigenen Thread. Ein überholter Lauf bricht vor jedem Seiteneffekt
     * ab (globale Item-/Runenwerte, gespeicherte Stände, Abrufe); sein Future endet mit dem Ergebnis des neuesten.
     */
    synchronized CompletableFuture<GameData> reload() {
        WebContext.Source source = ctx.source();
        long gen = ++generation;
        boolean checkVersions = !versionsChecked;
        CompletableFuture<GameData> future = new CompletableFuture<>();
        loading = future;
        try {
            loader.execute(() -> load(gen, source.service(), source.locale(), checkVersions, future));
        } catch (RejectedExecutionException e) {
            future.completeExceptionally(new IOException("Programm wird beendet", e));
        }
        return future;
    }

    /** Ein Ladevorgang auf {@link #loader}; {@code future} endet mit dem Stand, der danach gilt. */
    private void load(long gen, GameDataService service, String locale, boolean checkVersions,
                      CompletableFuture<GameData> future) {
        try {
            requireCurrent(gen);
            // Neben Data Dragon lesen: Der Abgleich der Item-Passiven unten braucht den Stand gleich danach.
            ctx.wiki().ifPresent(wiki -> ctx.background().execute(wiki::warmItemData));
            GameData data = service.loadLatest(checkVersions);
            versionsChecked = true;
            requireCurrent(gen);
            PatchTracker.Change change = patchTracker.observe(data.patch(), data.offline());
            if (change.isNew()) {
                ctx.renewWiki(); // im Speicher gehaltene Wiki-Daten des alten Patches verwerfen
            }
            lastPatchChange = change.isNew() ? change : lastPatchChange;
            WikiClient wikiClient = ctx.wiki().orElse(null);
            requireCurrent(gen);
            // Am selben Patch nie auf das Wiki warten (sonst einmal am Tag bis zu den Timeouts); offline wie bisher.
            boolean refreshItemData;
            if (wikiClient != null && !change.isNew() && !ctx.settings().offline()) {
                refreshItemData = itemPassives.updateCachedFirst(data, wikiClient);
            } else {
                itemPassives.update(data, wikiClient);
                refreshItemData = false;
            }
            requireCurrent(gen);
            runeEffects.update(data, wikiClient, change.isNew());
            if (change.isNew() && wikiClient != null) {
                prefetchWiki(wikiClient);
            }
            ctx.cachePruning().afterFirstLoad(data.patch());
            Snapshot s = install(gen, data, locale);
            LOG.log(System.Logger.Level.INFO, "Spieldaten geladen: Patch " + data.patch() + ", offline "
                    + (data.offline() ? "ja" : "nein"));
            try {
                future.complete(data);
            } finally {
                prepareBootstrap(s); // muss immer enden: bootstrap wartet darauf
            }
            ctx.publish("data-changed", Json.obj("version", s.version()));
            if (refreshItemData) {
                refreshItemDataLater(wikiClient);
            }
        } catch (Superseded e) {
            followLatest(future);
        } catch (IOException e) {
            if (!ctx.settings().offline() && !Failures.isExpected(e)) {
                LOG.log(System.Logger.Level.INFO, "Spieldaten konnten nicht geladen werden", e);
            }
            future.completeExceptionally(new UncheckedIOException(e));
        } catch (RuntimeException | Error e) {
            LOG.log(System.Logger.Level.WARNING, "Laden der Spieldaten gescheitert", e);
            future.completeExceptionally(e);
        }
    }

    /** Vor jedem Seiteneffekt eines Ladevorgangs: bricht einen überholten Lauf ab. */
    private synchronized void requireCurrent(long gen) {
        if (gen != generation) {
            throw new Superseded();
        }
    }

    /** Überholter Lauf: endet mit dem Ergebnis des neuesten Ladevorgangs. */
    private void followLatest(CompletableFuture<GameData> future) {
        CompletableFuture<GameData> latest;
        synchronized (this) {
            latest = loading;
        }
        latest.whenComplete((data, error) -> {
            if (error != null) {
                future.completeExceptionally(error);
            } else {
                future.complete(data);
            }
        });
    }

    /** Setzt Daten, Version und Berichte in einem Schritt, sofern der Lauf noch der neueste ist. */
    private synchronized Snapshot install(long gen, GameData data, String locale) {
        requireCurrent(gen);
        snapshot = new Snapshot(gen, data, ++dataVersion, locale, itemPassives.latest(), runeEffects.latest(),
                patchChange(), new CompletableFuture<>());
        return snapshot;
    }

    /**
     * Serialisiert die Startdaten gleich nach dem Laden, auf dem Lade-Thread und damit mit genau den Item- und
     * Runenwerten dieses Laufs. Ein Fehler wird protokolliert; {@code bootstrap} versucht es dann selbst.
     */
    private static void prepareBootstrap(Snapshot s) {
        try {
            s.bootstrap().complete(bootstrapBytes(s));
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Startdaten nicht serialisierbar", e);
            s.bootstrap().completeExceptionally(e);
        }
    }

    /** Antwort von {@code GET bootstrap} zu einem Snapshot. */
    static byte[] bootstrapBytes(Snapshot s) throws IOException {
        return Json.MAPPER.writeValueAsBytes(Dto.bootstrap(s.data(), s.locale(), s.version(), s.passives(), s.runes(),
                s.patchChange()));
    }

    /**
     * Erneuert den veralteten Wiki-Stand der Item-Passiven im Hintergrund (ein Abruf wie bisher; ohne Netz bleibt der
     * alte Stand) und gleicht danach auf dem Lade-Thread erneut ab. Läuft schon eine Erneuerung, gilt ihr Abgleich
     * auch für diesen Stand.
     */
    private void refreshItemDataLater(WikiClient client) {
        if (!itemDataRefreshing.compareAndSet(false, true)) {
            return;
        }
        try {
            ctx.background().execute(() -> {
                try {
                    client.itemData(false);
                } catch (IOException e) {
                    // ohne Netz bleibt der vorhandene Stand
                    if (!Failures.isExpected(e)) {
                        LOG.log(System.Logger.Level.INFO, "Item-Daten des Wikis nicht erneuert", e);
                    }
                } catch (RuntimeException e) {
                    LOG.log(System.Logger.Level.WARNING, "Item-Daten des Wikis nicht erneuert", e);
                } finally {
                    itemDataRefreshing.set(false);
                }
                try {
                    loader.execute(this::applyItemDataRefresh);
                } catch (RejectedExecutionException e) {
                    // Programm wird beendet
                }
            });
        } catch (RejectedExecutionException e) {
            itemDataRefreshing.set(false);
        }
    }

    /**
     * Auf dem Lade-Thread: gleicht den aktuellen Snapshot mit dem erneuerten Wiki-Stand ab. Nur wenn sich die
     * Startdaten dadurch ändern, entsteht ein neuer Snapshot mit {@code data-changed}.
     */
    private void applyItemDataRefresh() {
        Snapshot s;
        synchronized (this) {
            s = snapshot;
            if (s == null || s.generation() != generation) {
                return; // ein neuerer Ladevorgang folgt und gleicht selbst ab
            }
        }
        WikiClient client = ctx.wiki().orElse(null);
        if (client == null || ctx.settings().offline()) {
            return;
        }
        // Trifft jetzt den erneuerten Stand (Speicher oder Datei); schlug der Abruf fehl, gilt der alte ohne neuen Abruf.
        itemPassives.updateCachedFirst(s.data(), client);
        Snapshot next = s.withReports(itemPassives.latest(), runeEffects.latest());
        byte[] before = s.bootstrap().isDone() && !s.bootstrap().isCompletedExceptionally() ? s.bootstrap().join() : null;
        prepareBootstrap(next);
        byte[] after = next.bootstrap().isCompletedExceptionally() ? null : next.bootstrap().join();
        if (before != null && Arrays.equals(before, after)) {
            return; // nichts Sichtbares geändert
        }
        synchronized (this) {
            if (snapshot != s) {
                return;
            }
            next = next.withVersion(++dataVersion);
            snapshot = next;
        }
        prepareBootstrap(next);
        ctx.publish("data-changed", Json.obj("version", next.version()));
    }

    /** Lädt die Wiki-Championdaten des neuen Patches im Hintergrund vor; Fehler zeigen sich erst beim Zugriff. */
    private void prefetchWiki(WikiClient client) {
        ctx.background().execute(() -> {
            try {
                client.championData();
            } catch (IOException e) {
                // ohne Netz bleibt der alte Stand nutzbar
                if (!Failures.isExpected(e)) {
                    LOG.log(System.Logger.Level.INFO, "Championdaten des Wikis nicht vorgeladen", e);
                }
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "Championdaten des Wikis nicht vorgeladen", e);
            }
        });
    }

    /** Wartet auf den laufenden Ladevorgang. Schlägt er fehl, bleibt ein vorhandener Snapshot gültig. */
    GameData awaitData() {
        return awaitSnapshot().data();
    }

    /** Wie {@link #awaitData()}, liefert aber den ganzen Snapshot (Daten, Version und Berichte zusammen). */
    Snapshot awaitSnapshot() {
        CompletableFuture<GameData> future;
        synchronized (this) {
            // Prüfen und Starten unter derselben Sperre: Gleichzeitige Erstzugriffe starten genau einen Ladevorgang.
            future = loading != null ? loading : reload();
        }
        try {
            future.get(LOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, "Laden unterbrochen");
        } catch (ExecutionException | TimeoutException e) {
            if (snapshot == null) {
                throw new ApiException(503, "Keine Daten: " + Errors.message(e)
                        + " – Netzwerk prüfen oder Offline-Modus mit vorhandenem Cache nutzen.");
            }
        }
        Snapshot s = snapshot;
        if (s == null) {
            throw new ApiException(503, "Noch keine Spieldaten geladen");
        }
        return s;
    }

    /** Version des aktuellen Snapshots (0 vor dem ersten Laden). */
    int dataVersion() {
        Snapshot s = snapshot;
        return s == null ? 0 : s.version();
    }

    @Override
    public void close() {
        loader.shutdownNow();
    }
}
