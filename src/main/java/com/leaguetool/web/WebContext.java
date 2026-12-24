package com.leaguetool.web;

import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.clears.JungleClears;
import com.leaguetool.data.opgg.OpggLaneClient;
import com.leaguetool.data.GameData;
import com.leaguetool.data.GameDataService;
import com.leaguetool.data.PatchTracker;
import com.leaguetool.data.ddragon.DDragonClient;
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
import com.leaguetool.update.UpdateService;
import com.leaguetool.util.Json;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Dienste der Oberfläche: Datenquellen, aktueller {@link GameData}-Snapshot und Bild-Cache.
 */
public final class WebContext implements AutoCloseable {

    private final AppSettings settings;
    private final FileCache cache;
    private final HttpFetcher http;
    private final String ddragonBase;
    private final ExecutorService background = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().name("lt-web-worker-", 1).factory());
    private final LolalyticsClient lolalytics;
    private final OpggLaneClient opggLane;
    private final JungleClears jungleClears;
    private final ItemPassiveUpdater itemPassives;
    private final RuneEffectUpdater runeEffects;
    private final PatchTracker patchTracker;
    private final DataLoader loader;
    private final CachePruning cachePruning;
    private final ImageCache images;
    private final LcuSync lcu;
    private final LcuLocator lcuLocator;
    private final RateLimiter riotLimiter = RateLimiter.riotDevKey();
    /** Ab dieser Wartezeit auf das Rate-Limit wird die Oberfläche benachrichtigt (Ereignis {@code riot-wait}). */
    private static final long RIOT_WAIT_NOTICE_NANOS = 2_000_000_000L;
    private final Map<Platform, RiotApiClient> riotClients = new EnumMap<>(Platform.class);
    private final UpdateService updates;

    private volatile GameDataService gameDataService;
    /** Sprache, mit der {@link #gameDataService} lädt. */
    private volatile String serviceLocale;
    private volatile WikiClient wiki;
    private volatile BiConsumer<String, Object> events = (name, data) -> { };
    private volatile Consumer<LcuSync.State> lcuListener = state -> { };
    private volatile LogFolderEndpoint.FolderOpener folderOpener = LogFolderEndpoint::openInFileManager;

    /** Datenquelle und die Sprache, in der sie lädt; zusammen gesetzt. */
    record Source(GameDataService service, String locale) {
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
        this.lcu = new LcuSync(lcuLocator::find, LcuHttpTransport::new, state -> lcuListener.accept(state));
        this.updates = UpdateService.create(settings, http, this::publish);
        this.loader = new DataLoader(this, patchTracker, itemPassives, runeEffects);
        this.cachePruning = new CachePruning(cache, lolalytics, settings, background);
        this.images = new ImageCache(cache, http, settings, background);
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

    LogFolderEndpoint.FolderOpener folderOpener() {
        return folderOpener;
    }

    /** Ersetzt das Öffnen im Dateimanager (Tests). */
    void setFolderOpener(LogFolderEndpoint.FolderOpener opener) {
        this.folderOpener = opener;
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

    /** Wer die geänderten Zustände des Abgleichs mit dem League-Client erhält. */
    void onLcuState(Consumer<LcuSync.State> listener) {
        this.lcuListener = listener;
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
        return loader.patchChange();
    }

    synchronized void rebuildServices() {
        serviceLocale = settings.locale();
        gameDataService = new GameDataService(new DDragonClient(http, cache, serviceLocale, ddragonBase));
        wiki = newWikiClient();
    }

    private WikiClient newWikiClient() {
        return new WikiClient(http, cache, WikiClient.API_URL, patchTracker::changedAt);
    }

    synchronized Source source() {
        return new Source(gameDataService, serviceLocale);
    }

    synchronized void renewWiki() {
        wiki = newWikiClient();
    }

    /** Startet das Laden des aktuellen Patches ({@link DataLoader#reload}). */
    public CompletableFuture<GameData> reload() {
        return loader.reload();
    }

    GameData awaitData() {
        return loader.awaitData();
    }

    DataLoader.Snapshot awaitSnapshot() {
        return loader.awaitSnapshot();
    }

    /** Version des aktuellen Snapshots (0 vor dem ersten Laden). */
    int dataVersion() {
        return loader.dataVersion();
    }

    CachePruning cachePruning() {
        return cachePruning;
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
        return Platform.orDefault(settings.platform());
    }

    /** Der gemeinsame Rate-Limiter (Tests). */
    RateLimiter riotLimiter() {
        return riotLimiter;
    }

    /** Client für eine Plattform; alle Clients teilen sich einen Rate-Limiter (Dev-Key-Limits). */
    synchronized RiotApiClient riotClient(Platform platform) {
        return riotClients.computeIfAbsent(platform, p -> new RiotApiClient(http, settings::riotApiKey, p, riotLimiter));
    }

    ImageCache images() {
        return images;
    }

    @Override
    public void close() {
        lcu.close();
        updates.close();
        loader.close();
        background.shutdownNow();
    }
}
