package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.riot.RiotAccount;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.util.ImagePaths;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Fragt einen Summoner über die Riot-API ab: Profil, Ränge, Meisterschaft, die letzten Matches (bis
 * {@value #MAX_MATCHES}) und häufige Mitspieler. Hier liegt nur der Ablauf; Dateien in {@link HistoryStore}, Downloads
 * in {@link MatchDownloader}, Auswertung in {@link MatchOverview}.
 *
 * <p>Matches ändern sich nicht mehr und landen in der {@link SummonerHistory} des Spielers. Wiederholte Abfragen
 * kosten dadurch nur die fünf Profil-Aufrufe, je 100 Matches eine Seite Match-IDs und die neuen Spiele. Der erste
 * Abruf großer Mengen dauert wegen des Rate-Limits (Dev-Key: 100 Anfragen in 2 Minuten) mehrere Minuten.
 */
public final class SummonerLookup {

    public static final int MAX_MATCHES = 1000;
    /** Riots Obergrenze je Aufruf der Match-ID-Liste. */
    private static final int PAGE_SIZE = 100;
    /**
     * Zwischendurch höchstens so oft speichern (Nanosekunden), damit ein abgebrochener langer Abruf (Fenster zu, Update,
     * Absturz) nicht von vorn beginnt. Zeitbasiert statt nach Anzahl: Bei etwa 1 s je Match gingen sonst bis zu 50 verloren.
     */
    static final long SAVE_INTERVAL_NANOS = 5_000_000_000L;
    /** Ab dieser Wartezeit auf das Rate-Limit wird sie angezeigt; kürzere Pausen gehören zum normalen Takt. */
    public static final int RATE_LIMIT_NOTICE_SECONDS = 2;
    /**
     * Profil-Aufrufe einer Abfrage (Konto, Summoner, Ränge, Meisterschaft, erste ID-Seite). Müssten sie zusammen
     * mindestens {@value #RATE_LIMIT_NOTICE_SECONDS} s auf das Rate-Limit warten, kommt ein schon gespeicherter
     * Summoner sofort aus dem Cache (Nutzerwunsch 05.12.2026).
     */
    static final int LOOKUP_REQUESTS = 5;
    /**
     * Remakes und Übungstool zählen nicht zur Wertung: Für jedes solche Spiel wird ein älteres nachgeladen, damit die
     * angefragte Anzahl gewerteter Spiele zusammenkommt (höchstens {@value #MAX_TOP_UP} zusätzliche Matches). Von Riot
     * nicht mehr gelieferte Matches (404) werden nicht ersetzt.
     */
    static final int MAX_TOP_UP = 30;

    private final RiotApiClient api;
    private final FileCache cache;
    private final String patch;
    private final MatchDownloader downloader;
    /** Abbruch durch den Nutzer: das Laden neuer Matches endet, das bisher Geladene bleibt gespeichert und wird angezeigt. */
    private BooleanSupplier cancelRequested = () -> false;
    /** Hat der Abbruch das Laden tatsächlich verkürzt? */
    private volatile boolean stopped;

    /**
     * Fortschritt beim Laden: {@code done} von {@code total} neuen Matches, {@code cached} kamen aus dem Cache;
     * {@code waitSeconds}: so lange hält Riots Rate-Limit die Downloads gerade auf (0 = kein spürbares Warten).
     */
    @FunctionalInterface
    public interface Progress {
        void report(int done, int total, int cached, int waitSeconds);
    }

    /** Ergebnis einer Abfrage. Die PUUID bleibt im Backend; an die Oberfläche geht nur {@code data}. */
    public record Result(String puuid, Data data) {
    }

    /**
     * Profil mit Matches für die Anzeige.
     *
     * @param fromCache {@code true} beim gespeicherten Stand; {@code cachedAt} dann dessen Zeitpunkt (0 = unbekannt).
     *                  Beide fehlen in der Antwort bei einer frischen Abfrage.
     */
    public record Data(String gameName, String tagLine, String platform, int level, String icon, List<RankedEntry> ranked,
                List<Mastery> mastery, List<MatchRow> matches, List<MatchOverview.MateName> mates, int minSharedGames,
                boolean cancelled, @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean fromCache,
                @JsonInclude(JsonInclude.Include.NON_DEFAULT) long cachedAt) {
    }

    public SummonerLookup(RiotApiClient api, FileCache cache, String patch, Progress progress) {
        this(api, cache, patch, progress, System::nanoTime, SAVE_INTERVAL_NANOS);
    }

    /** Mit eigener Uhr und eigenem Speicherabstand (Tests). */
    SummonerLookup(RiotApiClient api, FileCache cache, String patch, Progress progress, LongSupplier clock,
                   long saveIntervalNanos) {
        this.api = api;
        this.cache = cache;
        this.patch = patch;
        this.downloader = new MatchDownloader(api, cache, progress, this::cancelled, clock, saveIntervalNanos);
    }

    /** Abbruch-Signal (z. B. Knopf „Abbrechen“); wird beim Laden der Matches regelmäßig abgefragt. */
    public SummonerLookup cancelWhen(BooleanSupplier cancelRequested) {
        this.cancelRequested = Objects.requireNonNull(cancelRequested);
        return this;
    }

    private boolean cancelled() {
        if (cancelRequested.getAsBoolean()) {
            stopped = true;
        }
        return stopped;
    }

    /** {@code preferCache}: im Rate-Limit einen gespeicherten Summoner sofort zeigen (aus bei „Neu abfragen“). */
    public Result lookup(String riotId, int matchCount, boolean preferCache) throws IOException {
        RiotId id = RiotId.parse(riotId);
        String platform = api.platform().id();
        Optional<String> known = RiotIdIndex.puuid(cache, platform, id.name(), id.tag());
        if (preferCache && known.isPresent() && api.nanosUntilAvailable(LOOKUP_REQUESTS) >= RATE_LIMIT_NOTICE_SECONDS * 1_000_000_000L) {
            Optional<Result> cached = cachedLookup(known.get());
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        try {
            return fetchProfile(id.name(), id.tag(), matchCount);
        } catch (RiotApiException e) {
            throw e; // Antwort von Riot, kein Abbruch: kein Rückfall auf den Cache
        } catch (IOException e) {
            // Abgebrochen, während eine Profil-Anfrage auf das Rate-Limit wartete: gespeicherten Stand zeigen.
            if (cancelled() && known.isPresent()) {
                Thread.interrupted();
                Optional<Result> cached = cachedLookup(known.get());
                if (cached.isPresent()) {
                    return cached.get();
                }
            }
            throw e;
        }
    }

    private Result fetchProfile(String name, String tag, int matchCount) throws IOException {
        RiotAccount account = account(name, tag);
        JsonNode summoner = summoner(account);
        List<RankedEntry> ranked = RankedEntry.ranked(api.leagueEntriesByPuuid(account.puuid()));
        List<Mastery> mastery = Mastery.of(api.championMasteries(account.puuid()));
        String platform = api.platform().id();
        RiotIdIndex.put(cache, platform, account.gameName(), account.tagLine(), account.puuid(), System.currentTimeMillis());
        int level = summoner.path("summonerLevel").asInt();
        int iconId = summoner.path("profileIconId").asInt();
        StoredProfile profile = new StoredProfile(account.gameName(), account.tagLine(), level, iconId,
                System.currentTimeMillis(), ranked, mastery);
        MatchOverview overview = refresh(account.puuid(), matchCount, profile);
        return new Result(account.puuid(), new Data(account.gameName(), account.tagLine(), platform, level, icon(iconId),
                ranked, mastery, overview.matches(), overview.mates(), MatchOverview.MIN_SHARED_GAMES, stopped, false, 0));
    }

    /**
     * Summoner nur aus dem Cache: gespeichertes Profil (Stand der letzten Abfrage) und alle gespeicherten Matches, ohne
     * Riot-Aufruf. Leer, wenn die Historie kein Profil hat (ältere Dateien).
     */
    Optional<Result> cachedLookup(String puuid) throws IOException {
        SummonerHistory history = HistoryStore.shared(cache, puuid);
        Optional<StoredProfile> stored = history.profile();
        if (stored.isEmpty()) {
            return Optional.empty();
        }
        StoredProfile profile = stored.get();
        MatchOverview overview = MatchOverview.of(history, List.of(), MatchOverview.NameResolver.NONE);
        return Optional.of(new Result(puuid, new Data(profile.name(), profile.tag(), api.platform().id(), profile.level(),
                icon(profile.icon()), profile.ranked(), profile.mastery(), overview.matches(), overview.mates(),
                MatchOverview.MIN_SHARED_GAMES, stopped, true, profile.at())));
    }

    private String icon(int iconId) {
        return ImagePaths.patchIcon(patch, "profileicon", iconId + ".png");
    }

    private RiotAccount account(String name, String tag) throws IOException {
        try {
            return api.accountByRiotId(name, tag);
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new SummonerNotFoundException("Riot-ID „" + name + "#" + tag + "“ wurde nicht gefunden.");
            }
            throw e;
        }
    }

    private JsonNode summoner(RiotAccount account) throws IOException {
        try {
            return api.summonerByPuuid(account.puuid());
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new SummonerNotFoundException(account.gameName() + "#" + account.tagLine()
                        + " hat auf " + api.platform().name() + " kein LoL-Konto. Bitte die Region prüfen.");
            }
            throw e;
        }
    }

    // ------------------------------------------------------------------ Matches

    /** Merkt das Profil, lädt neue Matches nach, wertet die Historie aus und speichert sie. */
    private MatchOverview refresh(String puuid, int count, StoredProfile profile) throws IOException {
        return HistoryStore.locked(puuid, () -> {
            // Frische, private Instanz: Diese Abfrage verändert sie, gelesene (gecachte) Instanzen bleiben unberührt.
            SummonerHistory history = HistoryStore.read(cache, puuid);
            history.setProfile(profile);
            List<String> ids = new ArrayList<>();
            try {
                loadNewest(history, puuid, ids, count);
            } catch (IOException | RuntimeException e) {
                if (!(e instanceof IOException) || !cancelled()) {
                    // Bereits geladene Matches nicht verlieren, z. B. wenn der Key mitten im Abruf abläuft.
                    try {
                        HistoryStore.save(cache, history);
                    } catch (IOException suppressed) {
                        e.addSuppressed(suppressed);
                    }
                    throw e;
                }
                // Abbruch, während eine Anfrage auf das Rate-Limit wartete: weiter mit dem bis dahin Geladenen.
            }
            if (cancelled()) {
                // Die Unterbrechung des Abbruchs gilt nur dem Warten; Speichern und Auswerten laufen normal weiter.
                Thread.interrupted();
            }
            // Nach einem Abbruch wird nichts mehr nachgefragt, auch keine Namen.
            MatchOverview overview = MatchOverview.of(history, ids, cancelled() ? MatchOverview.NameResolver.NONE
                    : (loaded, refs) -> MateNames.resolve(api, loaded, refs));
            // Das Ergebnis steht fest: ein Fehler beim Speichern (Virenscanner, Platte voll) verwirft es nicht.
            // Die Historie bleibt dann als geändert markiert, der nächste Abruf schreibt sie erneut.
            HistoryStore.trySave(cache, history);
            return overview;
        });
    }

    /** Die neuesten {@code count} gewerteten Matches laden; ihre IDs kommen in Riots Reihenfolge nach {@code ids}. */
    private void loadNewest(SummonerHistory history, String puuid, List<String> ids, int count) throws IOException {
        boolean more = fetch(history, puuid, ids, count);
        int extra = 0;
        int need = count - ids.size() + skipped(history, ids);
        while (more && need > 0 && extra < MAX_TOP_UP && !cancelled()) {
            int size = Math.min(need, MAX_TOP_UP - extra);
            int before = ids.size();
            try {
                more = fetch(history, puuid, ids, size);
            } catch (IOException e) {
                // Nachladen ist nur eine Ergänzung: die bisherigen Matches reichen für die Antwort.
                break;
            }
            extra += ids.size() - before;
            need = count - ids.size() + skipped(history, ids);
        }
    }

    /**
     * Die nächsten {@code size} Match-IDs ab {@code ids.size()} anhängen und fehlende Matches laden.
     * @return ob Riot volle Seiten geliefert hat, es also ältere Matches geben kann
     */
    private boolean fetch(SummonerHistory history, String puuid, List<String> ids, int size) throws IOException {
        List<String> page = matchIds(puuid, ids.size(), size);
        List<String> fresh = page.stream().filter(id -> !ids.contains(id)).toList();
        ids.addAll(fresh);
        List<String> missing = fresh.stream().filter(id -> !history.contains(id)).toList();
        downloader.download(history, missing, ids.size() - missing.size());
        return page.size() == size;
    }

    /** Geladene Matches ohne Wertung (Remake oder Übungstool). */
    private static int skipped(SummonerHistory history, List<String> ids) {
        return (int) ids.stream().flatMap(id -> history.match(id).map(m -> MatchRow.of(id, m)).stream())
                .filter(m -> MatchRow.isExcluded(m.queueId()) || m.remake()).count();
    }

    /** Match-IDs ab {@code start}, seitenweise zu je {@value #PAGE_SIZE} (Riots Obergrenze je Aufruf). */
    private List<String> matchIds(String puuid, int start, int count) throws IOException {
        Set<String> ids = new LinkedHashSet<>();
        for (int offset = 0; offset < count && !cancelled(); offset += PAGE_SIZE) {
            int size = Math.min(PAGE_SIZE, count - offset);
            List<String> page = api.recentMatchIds(puuid, start + offset, size);
            ids.addAll(page);
            if (page.size() < size) {
                break;
            }
        }
        return ids.stream().limit(count).toList();
    }
}
