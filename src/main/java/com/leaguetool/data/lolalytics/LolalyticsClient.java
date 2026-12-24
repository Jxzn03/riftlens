package com.leaguetool.data.lolalytics;

import com.leaguetool.data.http.Failures;
import com.leaguetool.data.http.SingleFlight;
import com.leaguetool.util.IoFunction;
import com.leaguetool.data.http.Interrupts;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.model.Role;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Holt Tierliste, Champion-Seiten (Build) und die Team-Schnittstelle (Draft-Synergien) von Lolalytics (nur privater
 * Eigengebrauch, Anzeige in der App).
 *
 * <p>Rücksicht auf den Betreiber: ehrlicher User-Agent des Fetchers, mindestens {@link #MIN_INTERVAL}
 * zwischen zwei Anfragen, Antworten werden {@link #MAX_AGE} lang gecacht (bei Netzfehler gilt auch ein
 * älterer Cache-Eintrag). Es gibt keine Umgehung von Schutzmaßnahmen: Wird der Zugriff verweigert, wird
 * der Fehler gemeldet.
 */
public final class LolalyticsClient {

    private static final System.Logger LOG = System.getLogger(LolalyticsClient.class.getName());

    public static final String DEFAULT_TIER = "emerald_plus";
    public static final String BASE_URL = "https://lolalytics.com/lol/tierlist/";
    public static final Duration MIN_INTERVAL = Duration.ofSeconds(2);
    public static final Duration MAX_AGE = Duration.ofHours(12);
    /** Pause nach einer fehlgeschlagenen Erneuerung im Hintergrund. */
    static final Duration REFRESH_PAUSE = Duration.ofMinutes(10);
    /** So oft prüft die wartende Erneuerung im Hintergrund, ob ein Abruf Vorrang braucht. */
    private static final long BACKGROUND_POLL_MS = 100;
    /** Datenschnittstelle der Website; liefert die Team-Werte, die nicht in der Seite stehen. Nicht dokumentiert. */
    static final String TEAM_API_URL = "https://a1.lolalytics.com/mega/";
    /** Ordner der Einträge im Cache-Scope {@link FileCache#GLOBAL}. */
    private static final String CACHE_DIR = "lolalytics";
    // Schlüssel-Präfixe mit Format-Version: Ein neues Format bekommt ein neues Präfix, alte Einträge räumt pruneCache weg.
    private static final String TIER_LIST_PREFIX = "full_v4_";
    private static final String BUILD_PREFIX = "build_v4_";
    private static final String TEAM_PREFIX = "team_v2_";   // v2: mit Delta 1/2 (Pairings im Champions-Tab)
    private static final String MATCHUP_PREFIX = "vs_v1_";
    private static final List<String> CURRENT_PREFIXES = List.of(TIER_LIST_PREFIX, BUILD_PREFIX, TEAM_PREFIX, MATCHUP_PREFIX);
    /**
     * Build-Einträge von vorher haben keine komplette Skillung bis Level 15 ({@code skill15}; davor auch keine
     * Itemplätze 1–2). Statt eines neuen Präfixes (würde den ganzen Cache verwerfen) gelten sie als veraltet: Mit
     * {@link Read#STALE_THEN_REFRESH} erscheinen sie sofort und werden einmal im Hintergrund erneuert, sonst wie nach einem Patchwechsel
     * neu geholt. Keine zusätzlichen Anfragen über die normale Erneuerung hinaus, nur früher.
     */
    static final Instant BUILD_FORMAT_SINCE = Instant.parse("2026-11-26T14:35:00Z");
    /** Ältere Einträge löscht {@link #pruneCache}; sie gelten nach Patchwechsel und 12 h ohnehin als veraltet. */
    public static final Duration CACHE_RETENTION = Duration.ofDays(30);

    private final HttpFetcher http;
    private final FileCache cache;
    private final Duration minInterval;
    /** Letzter Patchwechsel: ältere Statistik-Einträge gelten als veraltet (nicht für die Team-Werte des Drafts). */
    private volatile Supplier<Instant> notBefore = () -> Instant.EPOCH;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    /** Laufende Abrufe, auf die jemand wartet; die Erneuerung im Hintergrund lässt ihnen den Vortritt. */
    private final AtomicInteger foreground = new AtomicInteger();
    private final SingleFlight refreshes = new SingleFlight();
    private final Map<String, Long> refreshPausedUntil = new ConcurrentHashMap<>();
    /** Zuletzt geparste Cache-Inhalte; spart nur das erneute Parsen, an Lesen und Abrufen ändert sich nichts. */
    private final ParsedMemo parsed = new ParsedMemo(ParsedMemo.DEFAULT_CAPACITY);
    /**
     * Eigene Sperren für die Drosselung und den Erneuerungs-Thread statt des Monitors {@code this}: Das Einplanen einer
     * Erneuerung ({@link Read#STALE_THEN_REFRESH}) wartet so nie auf einen Abruf, der gerade gedrosselt wird. Die Abrufe bleiben
     * über {@link #throttleLock} serialisiert; Abstand und Abrufzahl ändern sich nicht.
     */
    private final Object throttleLock = new Object();
    private final Object executorLock = new Object();
    private Executor refreshExecutor;
    private long lastRequestNanos;
    private boolean requestedBefore;

    public LolalyticsClient(HttpFetcher http, FileCache cache) {
        this(http, cache, MIN_INTERVAL);
    }

    /** @param minInterval Mindestabstand zwischen zwei Anfragen; außerhalb von Tests immer {@link #MIN_INTERVAL} */
    public LolalyticsClient(HttpFetcher http, FileCache cache, Duration minInterval) {
        this.http = Objects.requireNonNull(http, "http");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.minInterval = Objects.requireNonNull(minInterval, "minInterval");
    }

    /**
     * Grenze für veraltete Einträge nach einem Patchwechsel. Gilt für Tierlisten und Champion-Statistiken; die
     * Team-Werte ({@link #teammates}) behalten ihre 12 Stunden (Vorgabe für die Draft-Synergien).
     */
    public void setNotBefore(Supplier<Instant> notBefore) {
        this.notBefore = Objects.requireNonNull(notBefore, "notBefore");
    }

    /** Name einer Rolle in den URLs von Lolalytics. */
    public static String lane(Role role) {
        return LolalyticsLane.of(role).param();
    }

    /** Rolle zu einer Lane ({@link #lane(Role)}); leer für {@code all}, leer oder {@code null}. */
    public static Optional<Role> role(String lane) {
        return Arrays.stream(Role.values()).filter(r -> lane(r).equals(lane)).findFirst();
    }

    /** {@code true} für eine der fünf Lanes ({@link #lane(Role)}), nicht für {@code all} oder leer. */
    public static boolean isLane(String lane) {
        return role(lane).isPresent();
    }

    /**
     * Räumt den Cache auf, ohne Inhalte zu lesen und ohne Abruf: löscht Einträge alter Formate (Präfix nicht mehr
     * aktuell) und Einträge, die älter als {@link #CACHE_RETENTION} sind.
     *
     * @return Anzahl gelöschter Dateien
     */
    public int pruneCache(Instant now) throws IOException {
        Instant limit = now.minus(CACHE_RETENTION);
        int removed = 0;
        for (String name : cache.list(FileCache.GLOBAL, CACHE_DIR)) {
            String key = CACHE_DIR + "/" + name;
            // Unter der Sperre des Eintrags: Ein gleichzeitiger Abruf schreibt ihn nicht gerade neu.
            synchronized (lock(key)) {
                boolean current = CURRENT_PREFIXES.stream().anyMatch(name::startsWith);
                boolean old = cache.lastModified(FileCache.GLOBAL, key).map(t -> t.isBefore(limit)).orElse(false);
                if (!current || old) {
                    cache.delete(FileCache.GLOBAL, key);
                    removed++;
                }
            }
        }
        return removed;
    }

    /**
     * Wie gelesen wird. Die Modi {@code CACHED_…} rufen nie im Vordergrund ab und liefern {@code null}, wenn kein
     * passender Eintrag vorliegt; die übrigen liefern immer einen Wert oder einen Fehler.
     */
    public enum Read {
        /** Frischer Eintrag, sonst Abruf; bei Netzfehler gilt auch ein älterer Eintrag. */
        FETCH,
        /**
         * Ein vorhandener Eintrag sofort, auch veraltet (älter als {@link #MAX_AGE} oder vor dem Patchwechsel); ein
         * veralteter wird einmal im Hintergrund erneuert. Ohne Eintrag wie {@link #FETCH}. Abrufzahl und Drosselung
         * bleiben gleich, nur wartet niemand auf den Abruf.
         */
        STALE_THEN_REFRESH,
        /** Wie {@link #STALE_THEN_REFRESH}, aber ohne Eintrag {@code null} statt eines Abrufs. */
        CACHED_THEN_REFRESH,
        /**
         * Nur ein frischer Eintrag, kein Abruf und keine Erneuerung. Liefert genau dann etwas, wenn {@link #FETCH} ohne
         * Abruf auskäme.
         */
        CACHED_FRESH,
        /** Eintrag auch veraltet, kein Abruf und keine Erneuerung. */
        CACHED_ANY
    }

    /**
     * Vollständige Tierliste mit allen Champions (aus dem eingebetteten Seitenzustand, ein Abruf genügt).
     *
     * @param lane {@link LolalyticsLane#ALL} (je Champion die Hauptlane) oder eine einzelne Lane
     * @return {@code null} nur bei {@code CACHED_…} ohne passenden Eintrag
     */
    public LolalyticsFullTierList fullTierList(LolalyticsSegment segment, LolalyticsLane lane, LolalyticsPeriod period, Read read)
            throws IOException {
        return read(tierListSource(segment, lane, period), read, LolalyticsState::parseTierList);
    }

    private Source tierListSource(LolalyticsSegment segment, LolalyticsLane lane, LolalyticsPeriod period) {
        String t = safe(segment.tier(), DEFAULT_TIER);
        String l = lane.param();
        // "v4": enthält PBI und Lane-Anteil; ältere Cache-Einträge ohne diese Felder dürfen nicht weiterverwendet werden.
        String key = CACHE_DIR + "/" + TIER_LIST_PREFIX + keyPart(t, segment) + "_" + l + "_" + period.cacheSuffix() + ".json";
        String url = BASE_URL + "?tier=" + t + "&lane=" + l + patchQuery(period) + regionQuery(segment);
        return new Source(key, url, notBefore.get(), LolalyticsState::extractTierList);
    }

    /**
     * Statistik eines Champions (Builds, Runen, Spells, Skill-Reihenfolgen).
     *
     * @param slug Pfadname aus {@link LolalyticsFullTierList#slugs()}
     * @param lane eine Lane oder {@link LolalyticsLane#MAIN} für die Hauptlane des Champions
     * @return {@code null} nur bei {@code CACHED_…} ohne passenden Eintrag
     */
    public LolalyticsBuild build(String slug, LolalyticsSegment segment, LolalyticsLane lane, LolalyticsPeriod period, Read read)
            throws IOException {
        return read(buildSource(slug, segment, lane, period), read, LolalyticsState::parseBuild);
    }

    /**
     * Liegt für diese Seite nur ein veralteter Eintrag vor? {@link Read#STALE_THEN_REFRESH} liefert dann die alten Werte
     * und erneuert sie. Prüft nur das Alter der Datei, ohne Abruf; {@code false} ohne Eintrag.
     */
    public boolean buildOutdated(String slug, LolalyticsSegment segment, LolalyticsLane lane, LolalyticsPeriod period) throws IOException {
        Source source = buildSource(slug, segment, lane, period);
        return cache.lastModified(FileCache.GLOBAL, source.key()).isPresent()
                && !cache.isFresh(FileCache.GLOBAL, source.key(), MAX_AGE, source.notBefore());
    }

    private Source buildSource(String slug, LolalyticsSegment segment, LolalyticsLane lane, LolalyticsPeriod period) {
        requireSlug(slug);
        String t = safe(segment.tier(), DEFAULT_TIER);
        // "v4": enthält Matchups mit Delta-Werten, Schaden, Spieldauer und Itemplätze; ältere Cache-Einträge haben diese Felder nicht.
        String key = CACHE_DIR + "/" + BUILD_PREFIX + slug + "_" + keyPart(t, segment) + "_" + lane.keyPart() + "_" + period.cacheSuffix() + ".json";
        String url = "https://lolalytics.com/lol/" + slug + "/build/?tier=" + t + (lane == LolalyticsLane.MAIN ? "" : "&lane=" + lane.param())
                + patchQuery(period) + regionQuery(segment);
        Instant boundary = notBefore.get();
        return new Source(key, url, boundary.isAfter(BUILD_FORMAT_SINCE) ? boundary : BUILD_FORMAT_SINCE, LolalyticsState::extractBuild);
    }

    /**
     * Statistik eines Champions nur aus Spielen gegen einen bestimmten Gegner (30 Tage), für die Empfehlungen im
     * Lane-Verlauf. Gleiche Drosselung und gleicher Cache wie {@link #build}; die Liste der Gegner ist leer.
     *
     * @return {@code null} nur bei {@code CACHED_…} ohne passenden Eintrag
     */
    public LolalyticsBuild matchup(String slug, String opponentSlug, LolalyticsSegment segment, LolalyticsLane lane,
                                   LolalyticsLane opponentLane, Read read) throws IOException {
        requireSlug(slug);
        requireSlug(opponentSlug);
        String t = safe(segment.tier(), DEFAULT_TIER);
        String l = lane.param();
        String vs = opponentLane.param();
        String key = CACHE_DIR + "/" + MATCHUP_PREFIX + slug + "_" + l + "_" + opponentSlug + "_" + vs + "_" + keyPart(t, segment) + "_30d.json";
        String url = "https://lolalytics.com/lol/" + slug + "/vs/" + opponentSlug + "/build/?tier=" + t + "&lane=" + l + "&vslane=" + vs
                + patchQuery(LolalyticsPeriod.LAST_30_DAYS) + regionQuery(segment);
        return read(new Source(key, url, notBefore.get(), LolalyticsState::extractMatchup), read, LolalyticsState::parseBuild);
    }

    /**
     * Team-Werte eines Champions der letzten 30 Tage. Steht nicht in der Seite, sondern kommt wie im Browser von der
     * Datenschnittstelle der Website; es gelten dieselbe Drosselung und derselbe Cache wie für die Seiten.
     *
     * @return {@code null} nur bei {@code CACHED_…} ohne passenden Eintrag
     */
    public LolalyticsPairs teammates(String slug, LolalyticsSegment segment, LolalyticsLane lane, Read read) throws IOException {
        return read(teamSource(slug, segment, lane), read, LolalyticsState::parseTeam);
    }

    private static Source teamSource(String slug, LolalyticsSegment segment, LolalyticsLane lane) {
        requireSlug(slug);
        String t = safe(segment.tier(), DEFAULT_TIER);
        String l = lane.param();
        String key = CACHE_DIR + "/" + TEAM_PREFIX + slug + "_" + keyPart(t, segment) + "_" + l + "_30d.json";
        String url = TEAM_API_URL + "?ep=build-team&v=1&patch=" + LolalyticsPeriod.LAST_30_DAYS.patchParam() + "&c=" + slug
                + "&lane=" + l + "&tier=" + t + "&queue=ranked&region=" + segment.region();
        // Bewusst ohne Patch-Grenze: Für Draft-Synergien und Pairings gelten 12 h Cache (Vorgabe des Nutzers).
        return new Source(key, url, Instant.EPOCH, LolalyticsState::extractTeam);
    }

    private static void requireSlug(String slug) {
        if (slug == null || !slug.matches("[a-z0-9]{1,30}")) {
            throw new IllegalArgumentException("Ungültiger Champion-Pfad: " + slug);
        }
    }

    private static String patchQuery(LolalyticsPeriod period) {
        return period.patchParam() == null ? "" : "&patch=" + period.patchParam();
    }

    /** Rang-Bereich im Cache-Schlüssel; ein Server hängt sein Kürzel an, global bleibt der bisherige Schlüssel. */
    private static String keyPart(String tier, LolalyticsSegment segment) {
        return segment.isGlobal() ? tier : tier + "-" + segment.region();
    }

    /** Server in den URLs der Seiten; global ohne Parameter wie bisher. */
    private static String regionQuery(LolalyticsSegment segment) {
        return segment.isGlobal() ? "" : "&region=" + segment.region();
    }

    /** Ein Cache-Eintrag samt Herkunft; {@code notBefore} ist die Patch-Grenze, ab der er als veraltet gilt. */
    private record Source(String key, String url, Instant notBefore, IoFunction<String, String> extractor) {
    }

    /** Liest den Eintrag wie {@code read} verlangt und parst ihn ({@link ParsedMemo}); {@code null} ohne Eintrag. */
    private <T> T read(Source source, Read read, IoFunction<String, T> parser) throws IOException {
        String json = switch (read) {
            case FETCH -> cachedExtract(source);
            case STALE_THEN_REFRESH -> {
                String existing = readAndRefresh(source);
                yield existing != null ? existing : cachedExtract(source);
            }
            case CACHED_THEN_REFRESH -> readAndRefresh(source);
            case CACHED_FRESH -> freshOnly(source);
            case CACHED_ANY -> readAny(source);
        };
        return json == null ? null : parsed.parse(source.key(), json, parser);
    }

    /** Nur ein frischer Eintrag; unter der Sperre des Eintrags, damit ein laufender Abruf ihn nicht gerade ersetzt. */
    private String freshOnly(Source source) throws IOException {
        synchronized (lock(source.key())) {
            return cache.isFresh(FileCache.GLOBAL, source.key(), MAX_AGE, source.notBefore()) ? readAny(source) : null;
        }
    }

    /** Vorhandener Eintrag, auch veraltet; ein veralteter wird einmal im Hintergrund erneuert ({@link #refreshIfOld}). */
    private String readAndRefresh(Source source) throws IOException {
        String existing = readAny(source);
        if (existing != null) {
            refreshIfOld(source);
        }
        return existing;
    }

    /** Einträge werden atomar geschrieben, das Lesen eines alten Eintrags braucht keine Sperre. */
    private String readAny(Source source) throws IOException {
        return cache.readText(FileCache.GLOBAL, source.key()).orElse(null);
    }

    private Object lock(String key) {
        return locks.computeIfAbsent(key, k -> new Object());
    }

    /**
     * Holt die Seite höchstens einmal gleichzeitig je Eintrag und speichert nur die extrahierten Daten. Unbrauchbare
     * Antworten landen so gar nicht erst im Cache; ein älterer gültiger Eintrag bleibt dann erhalten.
     */
    private String cachedExtract(Source source) throws IOException {
        foreground.incrementAndGet();
        try {
            synchronized (lock(source.key())) {
                return cache.getFreshOrStale(FileCache.GLOBAL, source.key(), MAX_AGE, source.notBefore(), () -> {
                    throttle(false);
                    return source.extractor().apply(http.getText(source.url()));
                }).content();
            }
        } finally {
            foreground.decrementAndGet();
        }
    }

    // ------------------------------------------------------------------ Erneuerung im Hintergrund

    /**
     * Ersetzt den Thread für die Erneuerung im Hintergrund. Tests übergeben {@code Runnable::run}, dann läuft sie sofort
     * im aufrufenden Thread.
     */
    public void setRefreshExecutor(Executor executor) {
        synchronized (executorLock) {
            this.refreshExecutor = Objects.requireNonNull(executor, "executor");
        }
    }

    private Executor refreshExecutor() {
        synchronized (executorLock) {
            if (refreshExecutor == null) {
                refreshExecutor = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("lolalytics-refresh").factory());
            }
            return refreshExecutor;
        }
    }

    /**
     * Stellt einen veralteten Eintrag einmal zur Erneuerung an. Schlägt sie fehl (z. B. gesperrt), bleibt der alte
     * Eintrag und es gibt {@link #REFRESH_PAUSE} lang keinen neuen Versuch.
     */
    private void refreshIfOld(Source source) throws IOException {
        String key = source.key();
        if (cache.isFresh(FileCache.GLOBAL, key, MAX_AGE, source.notBefore())) {
            return;
        }
        Long pausedUntil = refreshPausedUntil.get(key);
        if (pausedUntil != null && pausedUntil - System.nanoTime() > 0) {
            return;
        }
        refreshes.submit(key, refreshExecutor(), () -> {
            try {
                // Den Platz in der Drosselung außerhalb der Sperre des Eintrags reservieren: Ein wartender Abruf
                // desselben Eintrags hängt so nie hinter der Erneuerung.
                if (!cache.isFresh(FileCache.GLOBAL, key, MAX_AGE, source.notBefore())) {
                    throttle(true);
                }
                synchronized (lock(key)) {
                    if (!cache.isFresh(FileCache.GLOBAL, key, MAX_AGE, source.notBefore())) {
                        cache.writeText(FileCache.GLOBAL, key, source.extractor().apply(http.getText(source.url())));
                    }
                }
                refreshPausedUntil.remove(key);
            } catch (IOException | RuntimeException e) {
                refreshPausedUntil.put(key, System.nanoTime() + REFRESH_PAUSE.toNanos());
                if (!Failures.isExpected(e)) {
                    LOG.log(System.Logger.Level.WARNING, "Lolalytics: Erneuerung im Hintergrund gescheitert", e);
                }
            }
        });
    }

    /**
     * Reserviert den nächsten Platz: mindestens {@link #minInterval} nach dem Start der vorigen Anfrage. Gewartet wird
     * außerhalb der Sperre, damit ein Abruf, auf den jemand wartet, den frei werdenden Platz sofort bekommt.
     *
     * @param background Erneuerung im Hintergrund: reserviert nur, solange kein solcher Abruf läuft, und prüft das beim
     *                   Warten laufend. Die Abstände zwischen zwei Anfragen bleiben dieselben.
     */
    private void throttle(boolean background) throws IOException {
        while (true) {
            long waitMs;
            synchronized (throttleLock) {
                waitMs = background && foreground.get() > 0 ? BACKGROUND_POLL_MS
                        : requestedBefore ? minInterval.toMillis() - (System.nanoTime() - lastRequestNanos) / 1_000_000 : 0;
                if (waitMs <= 0) {
                    requestedBefore = true;
                    lastRequestNanos = System.nanoTime();
                    return;
                }
            }
            try {
                Thread.sleep(background ? Math.min(waitMs, BACKGROUND_POLL_MS) : waitMs);
            } catch (InterruptedException e) {
                throw Interrupts.toIo(e, "Abgebrochen");
            }
        }
    }

    private static String safe(String v, String fallback) {
        if (v == null || v.isBlank()) {
            return fallback;
        }
        String s = v.trim().toLowerCase(Locale.ROOT);
        if (!s.matches("[a-z0-9_]{1,30}")) {
            throw new IllegalArgumentException("Ungültiger Wert: " + v);
        }
        return s;
    }
}
