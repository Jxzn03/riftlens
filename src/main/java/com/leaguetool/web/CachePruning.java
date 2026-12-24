package com.leaguetool.web;

import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.opgg.OpggLaneClient;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.MatchTimeline;
import com.leaguetool.summoner.SummonerFavorites;
import com.leaguetool.summoner.SummonerHistory;

import java.io.IOException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Hält den Cache in seinen Grenzen. */
final class CachePruning {

    private static final System.Logger LOG = System.getLogger(CachePruning.class.getName());

    /** Ältere Data-Dragon-Patches neben dem aktuellen, die als Rückfall ohne Netz im Cache bleiben. */
    static final int KEEP_OLDER_PATCHES = 1;

    private final FileCache cache;
    private final LolalyticsClient lolalytics;
    private final AppSettings settings;
    private final Executor background;
    private final AtomicBoolean firstDone = new AtomicBoolean();

    CachePruning(FileCache cache, LolalyticsClient lolalytics, AppSettings settings, Executor background) {
        this.cache = cache;
        this.lolalytics = lolalytics;
        this.settings = settings;
        this.background = background;
    }

    /**
     * Räumt den Cache auf, ohne Abruf und ohne Inhalte zu lesen: Data Dragon behält den geladenen Patch, neuere und
     * {@link #KEEP_OLDER_PATCHES} ältere; Lolalytics verliert alte Formate und Einträge über 30 Tage (auch bei
     * abgeschaltetem Lolalytics, es wird nur gelöscht). Fehler lassen den Cache wie er ist.
     */
    private void prune(String currentPatch) {
        try {
            cache.prunePatches(currentPatch, KEEP_OLDER_PATCHES);
        } catch (IOException e) {
            // beim nächsten Start erneut
        } catch (RuntimeException e) {
            logFailed(e);
        }
        try {
            lolalytics.pruneCache(Instant.now());
        } catch (IOException e) {
            // beim nächsten Start erneut
        } catch (RuntimeException e) {
            logFailed(e);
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

    /** Räumt nach dem ersten erfolgreichen Laden auf, einmal je Programmlauf. */
    void afterFirstLoad(String currentPatch) {
        if (firstDone.compareAndSet(false, true)) {
            background.execute(() -> prune(currentPatch));
        }
    }

    private static void logFailed(RuntimeException e) {
        LOG.log(System.Logger.Level.WARNING, "Cache-Aufräumen gescheitert", e);
    }

    /** Nach einer Summoner-Abfrage: Grenzen im Hintergrund prüfen, damit auch eine lange Sitzung sie einhält. */
    void globalLater() {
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
            } catch (IOException e) {
                // beim nächsten Start erneut
            } catch (RuntimeException e) {
                logFailed(e);
            }
        }
    }
}
