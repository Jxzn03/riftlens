package com.leaguetool.web;

import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.clears.JungleClears;
import com.leaguetool.data.opgg.OpggLaneClient;
import com.leaguetool.data.GameData;
import com.leaguetool.data.GameDataService;
import com.leaguetool.data.PatchTracker;
import com.leaguetool.calc.sync.UpdateReport;
import com.leaguetool.data.ddragon.DDragonClient;
import com.leaguetool.data.ddragon.ImageRef;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.data.http.JavaHttpFetcher;
import com.leaguetool.data.http.OfflineAwareFetcher;
import com.leaguetool.calc.sync.ItemPassiveUpdater;
import com.leaguetool.data.lcu.LcuHttpTransport;
import com.leaguetool.data.lcu.LcuLocator;
import com.leaguetool.data.lcu.LcuSync;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.riot.Platform;
import com.leaguetool.data.riot.RateLimiter;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.calc.sync.RuneEffectUpdater;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.MatchTimeline;
import com.leaguetool.summoner.SummonerFavorites;
import com.leaguetool.summoner.SummonerHistory;
import com.leaguetool.update.UpdateService;
import com.leaguetool.util.Errors;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

/**
 * Dienste der Oberfläche: Datenquellen, aktueller {@link GameData}-Snapshot und Bild-Cache.
 */
public final class WebContext implements AutoCloseable {

    private static final long LOAD_TIMEOUT_SECONDS = 120;
    /** Ältere Data-Dragon-Patches neben dem aktuellen, die als Rückfall ohne Netz im Cache bleiben. */
    static final int KEEP_OLDER_PATCHES = 1;
    /** So lange wird ein fehlgeschlagener Bild-Abruf nicht wiederholt. */
    static final long IMAGE_RETRY_NANOS = TimeUnit.MINUTES.toNanos(10);

    private final AppSettings settings;
    private final FileCache cache;
    private final HttpFetcher http;
    private final String ddragonBase;
    private final ExecutorService background = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().name("lt-web-worker-", 1).factory());
    /** Ladevorgänge nacheinander: Nur so kann kein überholter Lauf globale Werte nach dem neuesten setzen. */
    private final ExecutorService loader = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("lt-load").factory());
    private final LolalyticsClient lolalytics;
    private final OpggLaneClient opggLane;
    private final JungleClears jungleClears;
    private final ItemPassiveUpdater itemPassives;
    private final RuneEffectUpdater runeEffects;
    private final PatchTracker patchTracker;
    private final LcuSync lcu;
    private final LcuLocator lcuLocator;
    private final RateLimiter riotLimiter = RateLimiter.riotDevKey();
    /** Ab dieser Wartezeit auf das Rate-Limit wird die Oberfläche benachrichtigt (Ereignis {@code riot-wait}). */
    private static final long RIOT_WAIT_NOTICE_NANOS = 2_000_000_000L;
    private final Map<Platform, RiotApiClient> riotClients = new EnumMap<>(Platform.class);
    private final Map<String, CompletableFuture<Path>> downloads = new ConcurrentHashMap<>();
    /** Bild-URL → {@link System#nanoTime()}, bis zu dem ein fehlgeschlagener Abruf nicht wiederholt wird. */
    private final Map<String, Long> failedImages = new ConcurrentHashMap<>();
    private final UpdateService updates;
    private final AtomicBoolean itemDataRefreshing = new AtomicBoolean();

    private volatile GameDataService gameDataService;
    /** Sprache, mit der {@link #gameDataService} lädt. */
    private volatile String serviceLocale;
    private volatile WikiClient wiki;
    private volatile Snapshot snapshot;
    private int dataVersion;
    private volatile BiConsumer<String, Object> events = (name, data) -> { };

    private CompletableFuture<GameData> loading;
    private long generation;
    /** Versionsliste beim ersten Laden nach dem Programmstart frisch abfragen, damit ein neuer Patch sofort zählt. */
    private volatile boolean versionsChecked;
    private volatile PatchTracker.Change lastPatchChange;
    /** Der Cache wird einmal je Programmlauf aufgeräumt, nach dem ersten erfolgreichen Laden. */
    private final AtomicBoolean cachePruned = new AtomicBoolean();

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

    public WebContext(AppSettings settings) {
        this(settings, new JavaHttpFetcher(), DDragonClient.BASE_URL);
    }

    WebContext(AppSettings settings, HttpFetcher fetcher, String ddragonBase) {
        this.settings = settings;
        this.ddragonBase = ddragonBase;
        this.cache = new FileCache(settings.cacheDir());
        this.http = new OfflineAwareFetcher(fetcher, settings::offline);
        this.patchTracker = new PatchTracker(cache);
        this.lolalytics = new LolalyticsClient(http, cache);
        this.lolalytics.setNotBefore(patchTracker::changedAt);
        this.opggLane = new OpggLaneClient(http, cache, patchTracker::changedAt);
        this.jungleClears = new JungleClears(http, cache, patchTracker::changedAt);
        this.itemPassives = new ItemPassiveUpdater(cache);
        this.runeEffects = new RuneEffectUpdater(cache);
        this.lcuLocator = new LcuLocator(settings::lcuFolder);
        this.lcu = new LcuSync(lcuLocator::find, LcuHttpTransport::new, state -> publish("lcu", ClientSyncEndpoint.json(state)));
        this.updates = UpdateService.create(settings, http, this::publish);
        // Spürbares Warten auf Riots Rate-Limit (ab 2 s) an die Oberfläche: Statusleiste und Summoner-Tab zeigen einen
        // gelben Countdown. Gleichzeitig wartende Anfragen melden dasselbe Ende nur einmal (Toleranz 1 s).
        AtomicLong lastUntil = new AtomicLong();
        riotLimiter.setWaitListener(nanos -> {
            if (nanos < RIOT_WAIT_NOTICE_NANOS) {
                return;
            }
            long until = System.currentTimeMillis() + nanos / 1_000_000L;
            long previous = lastUntil.get();
            if (Math.abs(until - previous) >= 1000 && lastUntil.compareAndSet(previous, until)) {
                publish("riot-wait", Json.obj("until", until, "seconds", (int) Math.ceil(nanos / 1e9)));
            }
        });
        rebuildServices();
        // Gespeicherter Stand des Schalters im Draft-Tab; Standard aus.
        lcu.setEnabled(settings.lcuSyncEnabled());
    }

    /** Automatisches Update über GitHub-Releases. */
    public UpdateService updates() {
        return updates;
    }

    /** Abgleich mit dem League-Client (nur lesend, siehe {@code docs/client-sync.md}). */
    LcuSync lcu() {
        return lcu;
    }

    LcuLocator lcuLocator() {
        return lcuLocator;
    }

    void setEvents(BiConsumer<String, Object> events) {
        this.events = events;
    }

    /** Sendet ein Ereignis an alle offenen Fenster. */
    void publish(String name, Object data) {
        events.accept(name, data);
    }

    AppSettings settings() {
        return settings;
    }

    FileCache cache() {
        return cache;
    }

    /** Lane-Einschätzung je Matchup vom MCP-Server von OP.GG. */
    OpggLaneClient opggLane() {
        return opggLane;
    }

    /** Jungle-Clears der Community-Tabelle. */
    JungleClears jungleClears() {
        return jungleClears;
    }

    ItemPassiveUpdater itemPassives() {
        return itemPassives;
    }

    RuneEffectUpdater runeEffects() {
        return runeEffects;
    }

    /** Hintergrund-Threads für blockierende Abrufe (nicht der Common-Pool). */
    Executor background() {
        return background;
    }

    /** Patchwechsel, den dieser Programmlauf erkannt hat, oder {@code null}. */
    PatchTracker.Change patchChange() {
        PatchTracker.Change change = lastPatchChange;
        return change != null && change.isNew() ? change : null;
    }

    synchronized void rebuildServices() {
        serviceLocale = settings.locale();
        gameDataService = new GameDataService(new DDragonClient(http, cache, serviceLocale, ddragonBase));
        wiki = newWikiClient();
    }

    private WikiClient newWikiClient() {
        return new WikiClient(http, cache, WikiClient.API_URL, patchTracker::changedAt);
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
    public synchronized CompletableFuture<GameData> reload() {
        GameDataService service = gameDataService;
        String locale = serviceLocale;
        long gen = ++generation;
        boolean checkVersions = !versionsChecked;
        CompletableFuture<GameData> future = new CompletableFuture<>();
        loading = future;
        try {
            loader.execute(() -> load(gen, service, locale, checkVersions, future));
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
            GameData data = service.loadLatest(checkVersions);
            versionsChecked = true;
            requireCurrent(gen);
            PatchTracker.Change change = patchTracker.observe(data.patch(), data.offline());
            if (change.isNew()) {
                synchronized (this) {
                    wiki = newWikiClient(); // im Speicher gehaltene Wiki-Daten des alten Patches verwerfen
                }
            }
            lastPatchChange = change.isNew() ? change : lastPatchChange;
            WikiClient wikiClient = wiki().orElse(null);
            requireCurrent(gen);
            // Am selben Patch nie auf das Wiki warten (sonst einmal am Tag bis zu den Timeouts); offline wie bisher.
            boolean refreshItemData;
            if (wikiClient != null && !change.isNew() && !settings.offline()) {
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
            if (cachePruned.compareAndSet(false, true)) {
                background.execute(() -> pruneCache(data.patch()));
            }
            Snapshot s = install(gen, data, locale);
            try {
                future.complete(data);
            } finally {
                prepareBootstrap(s); // muss immer enden: bootstrap wartet darauf
            }
            publish("data-changed", Json.obj("version", s.version()));
            if (refreshItemData) {
                refreshItemDataLater(wikiClient);
            }
        } catch (Superseded e) {
            followLatest(future);
        } catch (IOException e) {
            future.completeExceptionally(new UncheckedIOException(e));
        } catch (RuntimeException | Error e) {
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
            System.err.println("Startdaten nicht serialisierbar: " + Errors.message(e));
            e.printStackTrace();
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
            background.execute(() -> {
                try {
                    client.itemData(false);
                } catch (IOException | RuntimeException e) {
                    // ohne Netz bleibt der vorhandene Stand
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
        WikiClient client = wiki().orElse(null);
        if (client == null || settings.offline()) {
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
        publish("data-changed", Json.obj("version", next.version()));
    }

    /**
     * Räumt den Cache auf, ohne Abruf und ohne Inhalte zu lesen: Data Dragon behält den geladenen Patch, neuere und
     * {@link #KEEP_OLDER_PATCHES} ältere; Lolalytics verliert alte Formate und Einträge über 30 Tage (auch bei
     * abgeschaltetem Lolalytics, es wird nur gelöscht). Fehler lassen den Cache wie er ist.
     */
    void pruneCache(String currentPatch) {
        try {
            cache.prunePatches(currentPatch, KEEP_OLDER_PATCHES);
        } catch (IOException | RuntimeException e) {
            // beim nächsten Start erneut
        }
        try {
            lolalytics.pruneCache(Instant.now());
        } catch (IOException | RuntimeException e) {
            // beim nächsten Start erneut
        }
        pruneGlobal(cache, settings);
    }

    /**
     * Obergrenzen der patch-unabhängigen Cache-Ordner, damit keiner unbegrenzt wächst. Zuletzt geschriebene (oder bei
     * Historie, Teilnehmern und Timelines zuletzt benutzte) Einträge bleiben; Gelöschtes wird bei Bedarf neu geladen. Die übrigen
     * Ordner in {@link FileCache#GLOBAL} haben feste Dateien, die nur überschrieben werden; Patch-Ordner räumt
     * {@link FileCache#prunePatches} auf.
     */
    static final List<FileCache.Limit> GLOBAL_LIMITS = List.of(
            // Teilnehmer je Match (wenige KB): reicht für alle Matches einiger großer Profile.
            new FileCache.Limit(MatchParticipants.DIR, 5000, 15L << 20),
            // Timeline je Match, für aufgeklappte Matches und die neuesten eigenen.
            new FileCache.Limit(MatchTimeline.DIR, 500, 10L << 20),
            // Historie je abgefragtem Spieler (bis 1200 Matches, ~0,3 MB); eigene Konten und Summoner-Favoriten bleiben immer.
            new FileCache.Limit("riot/history", 40, 40L << 20),
            // Früherer Match-Cache: wird nur noch gelesen.
            new FileCache.Limit("riot/match", 2000, 20L << 20),
            // Lolalytics: zusätzlich zur Altersgrenze von 30 Tagen (LolalyticsClient.pruneCache) eine Größengrenze.
            new FileCache.Limit("lolalytics", 3000, 150L << 20),
            // Lane-Einschätzung je Matchup (unter 1 KB).
            new FileCache.Limit(OpggLaneClient.CACHE_DIR, 2000, 2L << 20),
            // Rune-Bilder und Splash-Arts.
            new FileCache.Limit("img", 400, 60L << 20),
            // Wiki-Daten, Fähigkeiten je Champion, Patch Notes.
            new FileCache.Limit("wiki", 500, 60L << 20));

    /** Nach einer Summoner-Abfrage: Grenzen im Hintergrund prüfen, damit auch eine lange Sitzung sie einhält. */
    void pruneCacheLater() {
        try {
            background.execute(() -> pruneGlobal(cache, settings));
        } catch (RejectedExecutionException e) {
            // beim Beenden: beim nächsten Start
        }
    }

    static void pruneGlobal(FileCache cache, AppSettings settings) {
        Set<String> own = new HashSet<>();
        settings.ownAccounts().forEach(a -> own.add(SummonerHistory.cacheKey(a.puuid())));
        // Summoner-Favoriten (ui-state.json) wie eigene Konten: ihre Historie bleibt immer (Nutzerwunsch 05.12.2026).
        own.addAll(SummonerFavorites.protectedHistoryKeys(cache, settings.uiStateFile()));
        for (FileCache.Limit limit : GLOBAL_LIMITS) {
            try {
                cache.prune(FileCache.GLOBAL, limit, own::contains);
            } catch (IOException | RuntimeException e) {
                // beim nächsten Start erneut
            }
        }
    }

    /** Lädt die Wiki-Championdaten des neuen Patches im Hintergrund vor; Fehler zeigen sich erst beim Zugriff. */
    private void prefetchWiki(WikiClient client) {
        background.execute(() -> {
            try {
                client.championData();
            } catch (IOException | RuntimeException e) {
                // ohne Netz bleibt der alte Stand nutzbar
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

    GameDataService gameDataService() {
        return gameDataService;
    }

    Optional<WikiClient> wiki() {
        return settings.wikiEnabled() ? Optional.of(wiki) : Optional.empty();
    }

    Optional<LolalyticsClient> lolalytics() {
        return settings.lolalyticsEnabled() ? Optional.of(lolalytics) : Optional.empty();
    }

    /** Riot-API-Client der eingestellten Plattform, sofern die Riot-API aktiviert ist. */
    Optional<RiotApiClient> riotApi() {
        if (!settings.riotEnabled()) {
            return Optional.empty();
        }
        return Optional.of(riotClient(platform()));
    }

    /** Eingestellte Riot-Plattform, sonst EUW1. */
    Platform platform() {
        return Platform.fromId(settings.platform()).orElse(Platform.EUW1);
    }

    /** Der gemeinsame Rate-Limiter (Tests). */
    RateLimiter riotLimiter() {
        return riotLimiter;
    }

    /** Client für eine Plattform; alle Clients teilen sich einen Rate-Limiter (Dev-Key-Limits). */
    synchronized RiotApiClient riotClient(Platform platform) {
        return riotClients.computeIfAbsent(platform, p -> new RiotApiClient(http, settings::riotApiKey, p, riotLimiter));
    }

    /**
     * Bilddatei aus dem Cache; fehlt sie, wird sie (je URL nur einmal gleichzeitig) heruntergeladen. Ein
     * fehlgeschlagener Abruf wird {@link #IMAGE_RETRY_NANOS} lang nicht wiederholt (außer im Offline-Modus, dort
     * scheitert er ohnehin sofort und soll nach dem Umschalten gleich wieder versucht werden).
     *
     * @throws IOException wenn das Bild weder im Cache liegt noch geladen werden kann
     */
    Path image(ImageRef ref) throws IOException {
        Optional<Path> existing = cache.file(ref.cacheScope(), ref.cacheKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        Long until = failedImages.get(ref.url());
        if (until != null) {
            if (until - System.nanoTime() > 0) {
                throw new IOException("Bild zuletzt nicht verfügbar");
            }
            failedImages.remove(ref.url(), until);
        }
        CompletableFuture<Path> future = downloads.computeIfAbsent(ref.url(), url ->
                CompletableFuture.supplyAsync(() -> {
                    try {
                        return cache.writeBytes(ref.cacheScope(), ref.cacheKey(), http.getBytes(url));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }, background));
        future.whenComplete((path, error) -> {
            if (error != null && !settings.offline()) {
                failedImages.put(ref.url(), System.nanoTime() + IMAGE_RETRY_NANOS);
            }
            downloads.remove(ref.url(), future);
        });
        try {
            return future.get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Unterbrochen", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException(Errors.message(e), e);
        }
    }

    @Override
    public void close() {
        lcu.close();
        updates.close();
        loader.shutdownNow();
        background.shutdownNow();
    }
}
