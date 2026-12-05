package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.riot.LeagueEntry;
import com.leaguetool.data.riot.RiotAccount;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * Fragt einen Summoner über die Riot-API ab: Profil, Ränge, Meisterschaft, die letzten Matches (bis
 * {@value #MAX_MATCHES}) und häufige Mitspieler.
 *
 * <p>Matches ändern sich nicht mehr und landen in der {@link SummonerHistory} des Spielers. Wiederholte Abfragen
 * kosten dadurch nur die fünf Profil-Aufrufe, je 100 Matches eine Seite Match-IDs und die neuen Spiele. Der erste
 * Abruf großer Mengen dauert wegen des Rate-Limits (Dev-Key: 100 Anfragen in 2 Minuten) mehrere Minuten.
 */
final class SummonerLookup {

    static final int MAX_MATCHES = 1000;
    /** Riots Obergrenze je Aufruf der Match-ID-Liste. */
    private static final int PAGE_SIZE = 100;
    /** Ab so vielen gemeinsamen Spielen gilt ein Teamkollege als häufiger Mitspieler (Duo/Premade). */
    static final int MIN_SHARED_GAMES = 3;
    private static final int MAX_MATES = 15;
    private static final int MAX_NAME_LOOKUPS = 10;
    /**
     * Zwischendurch höchstens so oft speichern (Nanosekunden), damit ein abgebrochener langer Abruf (Fenster zu, Update,
     * Absturz) nicht von vorn beginnt. Zeitbasiert statt nach Anzahl: Bei etwa 1 s je Match gingen sonst bis zu 50 verloren.
     */
    static final long SAVE_INTERVAL_NANOS = 5_000_000_000L;
    private static final System.Logger LOG = System.getLogger(SummonerLookup.class.getName());
    /** Eine Sperre je PUUID: Abfragen desselben Spielers laufen nacheinander und laden Matches nur einmal. */
    private static final ConcurrentMap<String, ReentrantLock> LOCKS = new ConcurrentHashMap<>();
    /** So viele gelesene Historien (nach Dateistand) bleiben für lesende Aufrufer im Speicher. */
    private static final int READ_CACHE_SIZE = 4;
    private static final Map<String, CachedHistory> READ_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedHistory> eldest) {
                    return size() > READ_CACHE_SIZE;
                }
            });
    /** Wie lange ein bei account-v1 nicht auflösbarer Mitspieler nicht erneut gefragt wird (Millisekunden). */
    static final long UNRESOLVED_MILLIS = 6L * 60 * 60 * 1000;
    private static final int MAX_UNRESOLVED = 500;
    /** Mitspieler-PUUID zu Ablaufzeitpunkt: nur im Speicher, nur um Abrufe zu sparen. */
    private static final ConcurrentMap<String, Long> UNRESOLVED = new ConcurrentHashMap<>();
    /** Matches unter dieser Dauer (Sekunden) gelten als Remake. */
    private static final int MIN_DURATION_SEC = 300;
    private static final int PARALLEL_DOWNLOADS = 4;
    private static final int PRACTICE_TOOL_QUEUE = 3140;
    /** Nach Riots offizieller Liste (static.developer.riotgames.com/docs/lol/queues.json). */
    private static final Map<Integer, String> QUEUES = Map.ofEntries(
            Map.entry(0, "Custom Games"), Map.entry(1710, "Arena"), Map.entry(400, "Normal Draft"), Map.entry(420, "Ranked Solo/Duo"), Map.entry(430, "Normal Blind"),
            Map.entry(440, "Ranked Flex"), Map.entry(450, "ARAM"), Map.entry(480, "Swiftplay"), Map.entry(490, "Quickplay"),
            Map.entry(700, "Clash"), Map.entry(710, "5v5 Teamranked"), Map.entry(720, "ARAM Clash"), Map.entry(900, "ARURF"), Map.entry(1020, "One for All"),
            Map.entry(1300, "Nexus Blitz"), Map.entry(1700, "Arena"), Map.entry(1900, "URF"), Map.entry(830, "Coop vs. KI"),
            Map.entry(840, "Coop vs. KI"), Map.entry(850, "Coop vs. KI"), Map.entry(870, "Coop vs. KI"),
            Map.entry(880, "Coop vs. KI"), Map.entry(890, "Coop vs. KI"), Map.entry(2300, "Brawl"),
            Map.entry(2400, "ARAM: Mayhem"), Map.entry(3100, "Custom Games"), Map.entry(3130, "Custom Games"));
    /** Position aus match-v5 ({@code teamPosition}) → Beschriftung (z. B. {@code MIDDLE} → „Mid“). */
    private static final Map<String, String> POSITIONS = Arrays.stream(Role.values())
            .collect(Collectors.toUnmodifiableMap(Role::name, Role::label));
    private static final Map<String, String> RANKED_QUEUES = Map.of("RANKED_SOLO_5x5", "Solo/Duo", "RANKED_FLEX_SR", "Flex");

    private final RiotApiClient api;
    private final FileCache cache;
    private final String patch;
    private final Progress progress;
    private final LongSupplier clock;
    private final long saveIntervalNanos;
    /** Abbruch durch den Nutzer: das Laden neuer Matches endet, das bisher Geladene bleibt gespeichert und wird angezeigt. */
    private BooleanSupplier cancelRequested = () -> false;
    /** Hat der Abbruch das Laden tatsächlich verkürzt? */
    private volatile boolean stopped;

    /** Gelesene Historie samt Dateistand, mit dem sie gültig bleibt. */
    private record CachedHistory(long modified, long size, SummonerHistory history) {
    }

    /** Fortschritt beim Laden: {@code done} von {@code total} neuen Matches, {@code cached} kamen aus dem Cache. */
    @FunctionalInterface
    interface Progress {
        void report(int done, int total, int cached);

        /**
         * Wie {@link #report}, dazu {@code waitSeconds}: so lange hält Riots Rate-Limit die Downloads gerade auf
         * (0 = kein spürbares Warten). Standard: ohne Wartezeit weitergeben.
         */
        default void report(int done, int total, int cached, int waitSeconds) {
            report(done, total, cached);
        }
    }

    /** Ab dieser Wartezeit auf das Rate-Limit wird sie angezeigt; kürzere Pausen gehören zum normalen Takt. */
    static final int RATE_LIMIT_NOTICE_SECONDS = 2;

    SummonerLookup(RiotApiClient api, FileCache cache, String patch, Progress progress) {
        this(api, cache, patch, progress, System::nanoTime, SAVE_INTERVAL_NANOS);
    }

    /** Mit eigener Uhr und eigenem Speicherabstand (Tests). */
    SummonerLookup(RiotApiClient api, FileCache cache, String patch, Progress progress, LongSupplier clock,
                   long saveIntervalNanos) {
        this.api = api;
        this.cache = cache;
        this.patch = patch;
        this.progress = progress;
        this.clock = clock;
        this.saveIntervalNanos = saveIntervalNanos;
    }

    /** Abbruch-Signal (z. B. Knopf „Abbrechen“); wird beim Laden der Matches regelmäßig abgefragt. */
    SummonerLookup cancelWhen(BooleanSupplier cancelRequested) {
        this.cancelRequested = Objects.requireNonNull(cancelRequested);
        return this;
    }

    private boolean cancelled() {
        if (cancelRequested.getAsBoolean()) {
            stopped = true;
        }
        return stopped;
    }

    /**
     * Profil-Aufrufe einer Abfrage (Konto, Summoner, Ränge, Meisterschaft, erste ID-Seite). Müssten sie zusammen
     * mindestens {@value #RATE_LIMIT_NOTICE_SECONDS} s auf das Rate-Limit warten, kommt ein schon gespeicherter
     * Summoner sofort aus dem Cache (Nutzerwunsch 05.12.2026).
     */
    static final int LOOKUP_REQUESTS = 5;

    Map<String, Object> lookup(String riotId, int matchCount) throws IOException {
        return lookup(riotId, matchCount, true);
    }

    /** {@code preferCache}: im Rate-Limit einen gespeicherten Summoner sofort zeigen (aus bei „Neu abfragen“). */
    Map<String, Object> lookup(String riotId, int matchCount, boolean preferCache) throws IOException {
        String[] id = parseRiotId(riotId);
        String platform = api.platform().id();
        Optional<String> known = RiotIdIndex.puuid(cache, platform, id[0], id[1]);
        if (preferCache && known.isPresent() && api.nanosUntilAvailable(LOOKUP_REQUESTS) >= RATE_LIMIT_NOTICE_SECONDS * 1_000_000_000L) {
            Optional<Map<String, Object>> cached = cachedLookup(known.get());
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        try {
            RiotAccount account = account(id[0], id[1]);
            JsonNode summoner = summoner(account);
            List<LeagueEntry> ranked = api.leagueEntriesByPuuid(account.puuid());
            JsonNode masteries = api.championMasteries(account.puuid());
            RiotIdIndex.put(cache, platform, account.gameName(), account.tagLine(), account.puuid(), System.currentTimeMillis());
            List<Map<String, Object>> rankedRows = ranked.stream()
                    .filter(e -> e.queueType() != null && e.queueType().startsWith("RANKED_")).map(SummonerLookup::ranked).toList();
            List<Map<String, Object>> masteryRows = mastery(masteries);
            int iconId = summoner.path("profileIconId").asInt();
            ObjectNode profile = Json.MAPPER.createObjectNode().put("name", account.gameName()).put("tag", account.tagLine())
                    .put("level", summoner.path("summonerLevel").asInt()).put("icon", iconId).put("at", System.currentTimeMillis());
            profile.set("ranked", Json.MAPPER.valueToTree(rankedRows));
            profile.set("mastery", Json.MAPPER.valueToTree(masteryRows));
            Matches matches = matches(account.puuid(), matchCount, profile, true);
            // "puuid" nur für den Aufrufer (eigenes Konto erkennen); SummonerEndpoint entfernt es vor der Antwort.
            return Dto.obj(
                    "puuid", account.puuid(), "gameName", account.gameName(), "tagLine", account.tagLine(), "platform", platform,
                    "level", summoner.path("summonerLevel").asInt(),
                    "icon", Dto.patchIcon(patch, "profileicon", iconId + ".png"),
                    "ranked", rankedRows,
                    "mastery", masteryRows,
                    "matches", matches.rows(), "mates", matches.mates(), "minSharedGames", MIN_SHARED_GAMES,
                    "cancelled", stopped);
        } catch (RiotApiException e) {
            throw new ApiException(e.isAuthProblem() ? 403 : 502, e.getMessage());
        } catch (IOException e) {
            // Abgebrochen, während eine Profil-Anfrage auf das Rate-Limit wartete: gespeicherten Stand zeigen.
            if (cancelled() && known.isPresent()) {
                Thread.interrupted();
                Optional<Map<String, Object>> cached = cachedLookup(known.get());
                if (cached.isPresent()) {
                    return cached.get();
                }
            }
            throw e;
        }
    }

    /**
     * Summoner nur aus dem Cache: gespeichertes Profil (Stand der letzten Abfrage) und alle gespeicherten Matches, ohne
     * Riot-Aufruf. Leer, wenn die Historie kein Profil hat (ältere Dateien).
     */
    Optional<Map<String, Object>> cachedLookup(String puuid) throws IOException {
        if (loadHistory(cache, puuid).profile().isEmpty()) {
            return Optional.empty();
        }
        Matches matches = matches(puuid, 0, null, false);
        JsonNode profile = loadHistory(cache, puuid).profile().orElseThrow();
        return Optional.of(Dto.obj(
                "puuid", puuid, "gameName", profile.path("name").asText(), "tagLine", profile.path("tag").asText(),
                "platform", api.platform().id(), "level", profile.path("level").asInt(),
                "icon", Dto.patchIcon(patch, "profileicon", profile.path("icon").asInt() + ".png"),
                "ranked", Json.MAPPER.convertValue(profile.path("ranked"), List.class),
                "mastery", Json.MAPPER.convertValue(profile.path("mastery"), List.class),
                "matches", matches.rows(), "mates", matches.mates(), "minSharedGames", MIN_SHARED_GAMES,
                "cancelled", stopped, "fromCache", true, "cachedAt", profile.path("at").asLong()));
    }

    /** {@code Name#TAG} in Name und Tag; getrennt wird am letzten {@code #}. */
    static String[] parseRiotId(String raw) {
        String value = raw == null ? "" : raw.trim();
        int hash = value.lastIndexOf('#');
        if (hash <= 0 || hash == value.length() - 1) {
            throw new ApiException(400, "Bitte die Riot-ID im Format Name#TAG eingeben.");
        }
        return new String[] {value.substring(0, hash).trim(), value.substring(hash + 1).trim()};
    }

    private RiotAccount account(String name, String tag) throws IOException {
        try {
            return api.accountByRiotId(name, tag);
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new ApiException(404, "Riot-ID „" + name + "#" + tag + "“ wurde nicht gefunden.");
            }
            throw e;
        }
    }

    private JsonNode summoner(RiotAccount account) throws IOException {
        try {
            return api.summonerByPuuid(account.puuid());
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new ApiException(404, account.gameName() + "#" + account.tagLine()
                        + " hat auf " + api.platform().name() + " kein LoL-Konto. Bitte die Region prüfen.");
            }
            throw e;
        }
    }

    /**
     * Anzeigename einer Ranked-Warteschlange: Solo/Duo und Flex fest, Team-Warteschlangen (z. B. 5v5 Teamranked) als
     * „Teamranked 5v5“, andere lesbar aus dem Riot-Namen. Liefert league-v4 sie mit, erscheinen sie ohne weiteren Aufruf.
     */
    static String queueLabel(String queueType) {
        String known = RANKED_QUEUES.get(queueType);
        if (known != null) {
            return known;
        }
        if (queueType.contains("TEAM")) {
            return "Teamranked 5v5";
        }
        String name = queueType.replaceFirst("^RANKED_", "").replace('_', ' ').toLowerCase(Locale.ROOT);
        return name.isEmpty() ? queueType : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    static Map<String, Object> ranked(LeagueEntry e) {
        int games = e.wins() + e.losses();
        return Dto.obj("queue", queueLabel(e.queueType()), "tier", e.tier() == null ? "" : e.tier().label(),
                "division", e.tier() != null && e.tier().isApex() ? "" : e.rank(), "lp", e.leaguePoints(),
                "wins", e.wins(), "losses", e.losses(), "winRate", games == 0 ? 0 : (double) e.wins() / games);
    }

    /**
     * Alle Meisterschaften des Kontos, wie Riot sie liefert (Punkte absteigend, wie bei op.gg). {@code grades} sind
     * die Noten der laufenden Saison-Meilensteine, {@code untilNext} wird nach Stufe 10 negativ (Punkte über der Stufe).
     */
    static List<Map<String, Object>> mastery(JsonNode masteries) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JsonNode m : masteries) {
            List<String> grades = new ArrayList<>();
            m.path("milestoneGrades").forEach(g -> grades.add(g.asText()));
            JsonNode next = m.path("nextSeasonMilestone");
            Map<String, Integer> required = new TreeMap<>();
            next.path("requireGradeCounts").fields().forEachRemaining(e -> required.put(e.getKey(), e.getValue().asInt()));
            rows.add(Dto.obj("championKey", m.path("championId").asInt(), "level", m.path("championLevel").asInt(),
                    "points", m.path("championPoints").asLong(), "lastPlayed", m.path("lastPlayTime").asLong(),
                    "sinceLevel", m.path("championPointsSinceLastLevel").asLong(),
                    "untilNext", m.path("championPointsUntilNextLevel").asLong(),
                    "tokens", m.path("tokensEarned").asInt(), "seasonMilestone", m.path("championSeasonMilestone").asInt(),
                    "grades", grades, "required", required, "rewardMarks", next.path("rewardMarks").asInt(0)));
        }
        return rows;
    }

    // ------------------------------------------------------------------ Alle eigenen Konten

    /**
     * Match-Zeilen aller eigenen Konten nur aus dem Cache, neueste zuerst. Jede Zeile trägt die Kontonummer
     * ({@code account}) und eine eindeutige {@code id} (ein Spiel zweier eigener Konten zusammen zählt für beide).
     * Mitspieler werden über alle Konten nach PUUID zusammengezählt; eigene Konten zählen nicht als Mitspieler.
     */
    static Map<String, Object> combinedMatches(FileCache cache, List<String> puuids) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<List<String>> rowMates = new ArrayList<>();
        Map<String, Integer> games = new HashMap<>();
        Map<String, SummonerHistory.Mate> known = new HashMap<>();
        for (int a = 0; a < puuids.size(); a++) {
            SummonerHistory history = loadHistory(cache, puuids.get(a));
            for (JsonNode m : history.matches()) {
                if (isExcluded(m.path("queueId").asInt())) {
                    continue;
                }
                String id = m.path("id").asText("");
                Map<String, Object> row = matchRow(id + "-" + a, m, m.path("p"));
                row.put("account", a);
                // Zeilen-ID ist je Konto eindeutig; die Teilnehmer gehören zur reinen Match-ID.
                row.put("matchId", id);
                List<String> mates = new ArrayList<>();
                for (JsonNode ref : m.path("mates")) {
                    SummonerHistory.Mate mate = history.mate(ref.asInt());
                    if (mate == null || mate.puuid().isBlank() || puuids.contains(mate.puuid())) {
                        continue;
                    }
                    mates.add(mate.puuid());
                    known.merge(mate.puuid(), mate, (old, now) -> old.name().isBlank() ? now : old);
                    if (!(Boolean) row.get("remake")) {
                        games.merge(mate.puuid(), 1, Integer::sum);
                    }
                }
                rows.add(row);
                rowMates.add(mates);
            }
        }
        List<String> selected = games.entrySet().stream()
                .filter(e -> e.getValue() >= MIN_SHARED_GAMES)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(MAX_MATES).map(Map.Entry::getKey).toList();
        Map<String, Integer> position = new HashMap<>();
        List<Map<String, Object>> mates = new ArrayList<>();
        for (String puuid : selected) {
            position.put(puuid, mates.size());
            SummonerHistory.Mate mate = known.get(puuid);
            mates.add(Dto.obj("name", mate.name(), "tag", mate.tag()));
        }
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).put("mates", rowMates.get(i).stream().map(position::get).filter(Objects::nonNull).toList());
        }
        rows.sort(Comparator.comparingLong((Map<String, Object> r) -> ((Number) r.get("startedAt")).longValue()).reversed());
        return Dto.obj("matches", rows, "mates", mates, "minSharedGames", MIN_SHARED_GAMES);
    }

    /**
     * Meisterschaft mehrerer Konten je Champion: Punkte zusammengezählt, Stufe, Fortschritt und Noten vom Konto mit der
     * höchsten Stufe (bei Gleichstand mehr Punkte), zuletzt gespielt das jüngste Datum. Sortiert nach Punkten.
     */
    static List<Map<String, Object>> combinedMastery(List<List<Map<String, Object>>> perAccount) {
        Map<Integer, Map<String, Object>> best = new HashMap<>();
        Map<Integer, Long> points = new HashMap<>();
        Map<Integer, Long> lastPlayed = new HashMap<>();
        Map<Integer, Integer> accounts = new HashMap<>();
        Comparator<Map<String, Object>> rank = Comparator.<Map<String, Object>>comparingInt(m -> (Integer) m.get("level"))
                .thenComparingLong(m -> ((Number) m.get("points")).longValue());
        for (List<Map<String, Object>> list : perAccount) {
            for (Map<String, Object> m : list) {
                int key = (Integer) m.get("championKey");
                best.merge(key, m, (old, now) -> rank.compare(now, old) > 0 ? now : old);
                points.merge(key, ((Number) m.get("points")).longValue(), Long::sum);
                lastPlayed.merge(key, ((Number) m.get("lastPlayed")).longValue(), Math::max);
                accounts.merge(key, 1, Integer::sum);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        best.forEach((key, m) -> {
            Map<String, Object> row = new LinkedHashMap<>(m);
            row.put("points", points.get(key));
            row.put("lastPlayed", lastPlayed.get(key));
            row.put("accounts", accounts.get(key));
            out.add(row);
        });
        out.sort(Comparator.comparingLong((Map<String, Object> m) -> ((Number) m.get("points")).longValue()).reversed()
                .thenComparingInt(m -> (Integer) m.get("championKey")));
        return out;
    }

    // ------------------------------------------------------------------ Matches

    /** Matches der Abfrage und daraus die häufigen Mitspieler. */
    private record Matches(List<Map<String, Object>> rows, List<Map<String, Object>> mates) {
    }

    /**
     * Eine Match-Zeile der Antwort mit ihrem gespeicherten Match ({@code mates}-Verweise) und dem Remake-Merkmal.
     * Die Zeilen-Map bleibt veränderbar: {@link #mates} hängt ihr die Verweise an.
     */
    private record MatchRow(Map<String, Object> row, JsonNode stored, boolean remake) {
        static MatchRow of(Map<String, Object> row, JsonNode stored) {
            return new MatchRow(row, stored, (Boolean) row.get("remake"));
        }
    }

    /**
     * Remakes und Übungstool zählen nicht zur Wertung: Für jedes solche Spiel wird ein älteres nachgeladen, damit die
     * angefragte Anzahl gewerteter Spiele zusammenkommt (höchstens {@value #MAX_TOP_UP} zusätzliche Matches). Von Riot
     * nicht mehr gelieferte Matches (404) werden nicht ersetzt.
     */
    static final int MAX_TOP_UP = 30;

    /**
     * Abfragen desselben Spielers laufen nacheinander: Die zweite liest die fertige Datei der ersten, lädt keine Matches
     * doppelt und überschreibt deren Ergebnis nicht. Andere Spieler blockieren sich nicht.
     */
    private Matches matches(String puuid, int count, JsonNode profile, boolean fetchNew) throws IOException {
        ReentrantLock lock = LOCKS.computeIfAbsent(puuid, k -> new ReentrantLock());
        try {
            lock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Abfrage unterbrochen");
        }
        try {
            return matchesLocked(puuid, count, profile, fetchNew);
        } finally {
            lock.unlock();
        }
    }

    private Matches matchesLocked(String puuid, int count, JsonNode profile, boolean fetchNew) throws IOException {
        // Frische, private Instanz: Diese Abfrage verändert sie, gelesene (gecachte) Instanzen bleiben unberührt.
        SummonerHistory history = readHistory(cache, puuid);
        if (profile != null) {
            history.setProfile(profile);
        }
        List<String> ids = new ArrayList<>();
        try {
            boolean more = fetchNew && fetch(history, puuid, ids, count);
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
        } catch (IOException | RuntimeException e) {
            if (!(e instanceof IOException) || !cancelled()) {
                // Bereits geladene Matches nicht verlieren, z. B. wenn der Key mitten im Abruf abläuft.
                try {
                    save(history);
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
        List<MatchRow> found = new ArrayList<>();
        for (String id : ids) {
            history.match(id).filter(m -> !isExcluded(m.path("queueId").asInt()))
                    .ifPresent(m -> found.add(MatchRow.of(matchRow(id, m, m.path("p")), m)));
        }
        // Dazu alle übrigen gespeicherten Matches (Nutzerwunsch 05.12.2026): Die Anzahl bestimmt nur, wie weit neu
        // geladen wird; was schon im Cache liegt, wird immer gezeigt, ohne die Auswahl hochstellen zu müssen.
        // Die abgefragten bleiben in Riots Reihenfolge (neueste zuerst), die übrigen folgen nach Startzeit absteigend.
        Set<String> listed = new HashSet<>(ids);
        List<MatchRow> older = new ArrayList<>();
        for (JsonNode m : history.matches()) {
            String id = m.path("id").asText("");
            if (!id.isEmpty() && !listed.contains(id) && !isExcluded(m.path("queueId").asInt())) {
                older.add(MatchRow.of(matchRow(id, m, m.path("p")), m));
            }
        }
        older.sort(Comparator.comparingLong((MatchRow r) -> ((Number) r.row().get("startedAt")).longValue()).reversed());
        found.addAll(older);
        List<Map<String, Object>> mates = mates(history, found);
        // Das Ergebnis steht fest: ein Fehler beim Speichern (Virenscanner, Platte voll) verwirft es nicht.
        // save() hat die Historie wieder als geändert markiert, der nächste Abruf schreibt sie erneut.
        trySave(history);
        return new Matches(found.stream().map(MatchRow::row).toList(), mates);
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
        download(history, new ArrayList<>(missing), ids.size() - missing.size());
        return page.size() == size;
    }

    /** Geladene Matches ohne Wertung (Remake oder Übungstool). */
    private static int skipped(SummonerHistory history, List<String> ids) {
        int skipped = 0;
        for (String id : ids) {
            JsonNode m = history.match(id).orElse(null);
            if (m != null && (isExcluded(m.path("queueId").asInt()) || isRemake(m, m.path("p")))) {
                skipped++;
            }
        }
        return skipped;
    }

    /** Übungstool (PRACTICETOOL, Queue 3140) zählt nicht zur Wertung und erscheint weder in Spielen noch bei Mitspielern. */
    static boolean isExcluded(int queueId) {
        return queueId == PRACTICE_TOOL_QUEUE;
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

    /** Match-Zeilen eines Kontos nur aus dem Cache (ohne Übungstool), z. B. weitere eigene Konten für Empfehlungen. */
    static List<Map<String, Object>> cachedRows(FileCache cache, String puuid) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JsonNode m : loadHistory(cache, puuid).matches()) {
            if (!isExcluded(m.path("queueId").asInt())) {
                rows.add(matchRow("", m, m.path("p")));
            }
        }
        return rows;
    }

    /**
     * Gespeicherte Historie des Spielers (ohne Abruf) oder eine leere, nur für lesende Aufrufer: Die Instanz wird nach
     * Dateistand (Änderungszeit und Größe) wiederverwendet und darf nicht verändert werden. Wer Matches nachlädt,
     * nimmt {@link #readHistory}.
     */
    static SummonerHistory loadHistory(FileCache cache, String puuid) {
        Optional<Path> file = cache.file(FileCache.GLOBAL, SummonerHistory.cacheKey(puuid));
        if (file.isEmpty()) {
            return new SummonerHistory(puuid);
        }
        String key = file.get().toAbsolutePath().toString();
        try {
            long modified = Files.getLastModifiedTime(file.get()).toMillis();
            long size = Files.size(file.get());
            CachedHistory cached = READ_CACHE.get(key);
            if (cached != null && cached.modified() == modified && cached.size() == size) {
                return cached.history();
            }
            SummonerHistory history = SummonerHistory.read(puuid, Files.readAllBytes(file.get()));
            READ_CACHE.put(key, new CachedHistory(modified, size, history));
            return history;
        } catch (IOException e) {
            // Beschädigte Datei: neu aufbauen, die Matches werden erneut geladen.
            READ_CACHE.remove(key);
            return new SummonerHistory(puuid);
        }
    }

    /** Frische, private Instanz aus der Datei (ohne Lese-Cache) oder eine leere; für Abfragen, die sie verändern. */
    private static SummonerHistory readHistory(FileCache cache, String puuid) {
        Optional<Path> file = cache.file(FileCache.GLOBAL, SummonerHistory.cacheKey(puuid));
        if (file.isPresent()) {
            try {
                return SummonerHistory.read(puuid, Files.readAllBytes(file.get()));
            } catch (IOException e) {
                // Beschädigte Datei: neu aufbauen, die Matches werden erneut geladen.
            }
        }
        return new SummonerHistory(puuid);
    }

    /** Speichert, ohne bei einem Fehler abzubrechen (Zwischenstand und Abschluss); der Fehler wird protokolliert. */
    private void trySave(SummonerHistory history) {
        try {
            save(history);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Match-Historie konnte nicht gespeichert werden: " + e.getMessage(), e);
        }
    }

    private void save(SummonerHistory history) throws IOException {
        byte[] gzip = history.changedGzip();
        if (gzip == null) {
            return;
        }
        try {
            cache.writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey(history.puuid()), gzip);
        } catch (IOException e) {
            history.markDirty();
            throw e;
        }
    }

    /**
     * Übernimmt ein Match aus dem früheren Cache (eine Datei je Match, alle Teilnehmer ohne Riot-ID). Dort wird
     * nichts mehr geschrieben; die Dateien bleiben für die Historien anderer Spieler lesbar. Nur noch Ersatz, wenn Riot
     * das Match nicht mehr liefert: Der alte Cache kennt weder Positionen noch Teams (Schema 1, ohne Lane-Gegner).
     */
    private boolean adoptLegacy(SummonerHistory history, String id) {
        try {
            Optional<String> legacy = cache.readText(FileCache.GLOBAL, SummonerHistory.LEGACY_PREFIX + id + ".json");
            return legacy.isPresent() && history.add(id, Json.MAPPER.readTree(legacy.get()), 1);
        } catch (IOException e) {
            return false;
        }
    }

    /** Lädt die fehlenden Matches parallel; das Rate-Limit regelt der Client, eine spürbare Wartezeit wird gemeldet. */
    private void download(SummonerHistory history, List<String> missing, int cached) throws IOException {
        AtomicInteger done = new AtomicInteger();
        AtomicInteger shownWait = new AtomicInteger();
        progress.report(0, missing.size(), cached);
        if (missing.isEmpty() || cancelled()) {
            return;
        }
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS, Thread.ofPlatform().daemon().name("lt-summoner").factory());
        try {
            List<Future<?>> downloads = new ArrayList<>();
            for (String id : missing) {
                downloads.add(pool.submit(() -> {
                    fetchMatch(history, id);
                    int wait = rateLimitWait();
                    shownWait.set(wait);
                    progress.report(done.incrementAndGet(), missing.size(), cached, wait);
                    return null;
                }));
            }
            // Beim Warten (alle 200 ms): Ändert sich die Wartezeit auf das Rate-Limit, den Fortschritt neu melden.
            Runnable tick = () -> {
                int wait = rateLimitWait();
                if (shownWait.getAndSet(wait) != wait) {
                    progress.report(done.get(), missing.size(), cached, wait);
                }
            };
            long lastSave = clock.getAsLong();
            for (Future<?> download : downloads) {
                if (!awaitUnlessCancelled(download, tick)) {
                    // Abbruch: laufende Abrufe unterbrechen und kurz auf sie warten, damit danach niemand mehr die
                    // Historie verändert. Fertige Matches bleiben, der Rest kommt bei der nächsten Abfrage.
                    pool.shutdownNow();
                    awaitTermination(pool);
                    return;
                }
                if (clock.getAsLong() - lastSave >= saveIntervalNanos) {
                    trySave(history);
                    lastSave = clock.getAsLong();
                }
            }
        } finally {
            // Bei einem Fehler nicht auf die restlichen (gedrosselten) Abrufe warten.
            pool.shutdownNow();
        }
    }

    /** Sekunden, die das Rate-Limit die nächste Anfrage noch aufhält; unter {@value #RATE_LIMIT_NOTICE_SECONDS} s gilt 0. */
    private int rateLimitWait() {
        int seconds = (int) Math.ceil(api.nanosUntilAvailable() / 1e9);
        return seconds >= RATE_LIMIT_NOTICE_SECONDS ? seconds : 0;
    }

    /**
     * Wartet auf einen Abruf; prüft dabei alle {@value #CANCEL_POLL_MILLIS} ms den Abbruch und ruft {@code tick}.
     *
     * @return {@code false} bei Abbruch
     */
    private boolean awaitUnlessCancelled(Future<?> download, Runnable tick) throws IOException {
        while (true) {
            if (cancelled()) {
                return false;
            }
            try {
                download.get(CANCEL_POLL_MILLIS, TimeUnit.MILLISECONDS);
                return true;
            } catch (TimeoutException e) {
                tick.run();
            } catch (InterruptedException e) {
                if (cancelled()) {
                    // Abbrechen unterbricht auch das Warten; das Unterbrechungs-Flag ist damit schon gelöscht.
                    return false;
                }
                Thread.currentThread().interrupt();
                throw new IOException("Abfrage unterbrochen", e);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof IOException io) {
                    throw io;
                }
                throw new IOException(WebContext.message(e), e);
            }
        }
    }

    static final long CANCEL_POLL_MILLIS = 200;

    private static void awaitTermination(ExecutorService pool) {
        try {
            pool.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void fetchMatch(SummonerHistory history, String id) throws IOException {
        try {
            JsonNode info = api.match(id).path("info");
            if (!history.add(id, info)) {
                history.markGone(id);
                return;
            }
            storeParticipants(cache, id, info);
        } catch (RiotApiException e) {
            if (!e.isNotFound()) {
                throw e;
            }
            // Riot kennt das Match nicht mehr: ein vorhandener (veralteter) Eintrag oder der alte Cache bleibt lesbar.
            if (history.match(id).isEmpty()) {
                adoptLegacy(history, id);
            }
            history.markGone(id);
        }
    }

    /**
     * Teilnehmer des Matches in eine eigene Datei (zum Aufklappen in der Match-Liste), aus derselben Antwort ohne
     * weiteren Aufruf. Ein Fehler beim Speichern wird nur protokolliert: Beim Aufklappen wird das Match dann nachgeladen.
     */
    static void storeParticipants(FileCache cache, String id, JsonNode info) {
        try {
            MatchParticipants.store(cache, id, info);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Teilnehmer von " + id + " nicht gespeichert: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ Mitspieler

    /**
     * Teamkollegen mit mindestens {@value #MIN_SHARED_GAMES} gemeinsamen Spielen (ohne Remakes), häufigste zuerst.
     * Jede Match-Zeile bekommt {@code mates} mit Verweisen in diese Liste; die Winrate je Duo rechnet die Anzeige,
     * damit der Modus-Filter mitwirkt.
     */
    private List<Map<String, Object>> mates(SummonerHistory history, List<MatchRow> found) throws IOException {
        Map<Integer, Integer> games = new HashMap<>();
        for (MatchRow m : found) {
            if (!m.remake()) {
                m.stored().path("mates").forEach(ref -> games.merge(ref.asInt(), 1, Integer::sum));
            }
        }
        List<Integer> selected = games.entrySet().stream()
                .filter(e -> e.getValue() >= MIN_SHARED_GAMES)
                .sorted(Map.Entry.<Integer, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(MAX_MATES).map(Map.Entry::getKey).toList();
        resolveNames(history, selected);
        Map<Integer, Integer> position = new HashMap<>();
        List<Map<String, Object>> result = new ArrayList<>();
        for (int ref : selected) {
            SummonerHistory.Mate mate = history.mate(ref);
            position.put(ref, result.size());
            result.add(Dto.obj("name", mate.name(), "tag", mate.tag()));
        }
        for (MatchRow m : found) {
            List<Integer> refs = new ArrayList<>();
            m.stored().path("mates").forEach(ref -> {
                Integer pos = position.get(ref.asInt());
                if (pos != null) {
                    refs.add(pos);
                }
            });
            m.row().put("mates", refs);
        }
        return result;
    }

    /** Fehlende Riot-IDs (Mitspieler aus dem alten Cache) über account-v1 nachtragen, höchstens wenige Aufrufe. */
    private void resolveNames(SummonerHistory history, List<Integer> refs) throws IOException {
        int lookups = 0;
        for (int ref : refs) {
            SummonerHistory.Mate mate = history.mate(ref);
            if (!mate.name().isBlank() || lookups >= MAX_NAME_LOOKUPS || isUnresolved(mate.puuid())) {
                continue;
            }
            lookups++;
            try {
                RiotAccount account = api.accountByPuuid(mate.puuid());
                if (account.gameName().isBlank()) {
                    markUnresolved(mate.puuid());
                } else {
                    history.rename(ref, account.gameName(), account.tagLine());
                }
            } catch (RiotApiException e) {
                if (e.isAuthProblem()) {
                    throw e;
                }
                // Konto unbekannt (gelöscht, gesperrt): ohne Namen anzeigen und eine Zeit lang nicht erneut fragen.
                // Andere Fehler (Server, Rate-Limit) können vorübergehend sein und werden beim nächsten Mal wiederholt.
                if (e.isNotFound()) {
                    markUnresolved(mate.puuid());
                }
            }
        }
    }

    private static boolean isUnresolved(String puuid) {
        Long until = UNRESOLVED.get(puuid);
        if (until == null) {
            return false;
        }
        if (until <= System.currentTimeMillis()) {
            UNRESOLVED.remove(puuid, until);
            return false;
        }
        return true;
    }

    private static void markUnresolved(String puuid) {
        if (UNRESOLVED.size() >= MAX_UNRESOLVED) {
            long now = System.currentTimeMillis();
            UNRESOLVED.values().removeIf(until -> until <= now);
            if (UNRESOLVED.size() >= MAX_UNRESOLVED) {
                UNRESOLVED.clear();
            }
        }
        UNRESOLVED.put(puuid, System.currentTimeMillis() + UNRESOLVED_MILLIS);
    }

    /** Nur für Tests: vergessene Namenssuchen zurücksetzen. */
    static void forgetUnresolved() {
        UNRESOLVED.clear();
    }

    /**
     * Spieldauer in Sekunden oder -1, wenn {@code gameDuration} fehlt. Ohne {@code gameEndTimestamp} (alte Matches)
     * liefert Riot Millisekunden.
     */
    static long durationSeconds(JsonNode info) {
        JsonNode duration = info.path("gameDuration");
        if (!duration.isNumber()) {
            return -1;
        }
        long value = duration.asLong();
        JsonNode end = info.path("gameEndTimestamp");
        boolean seconds = !end.isMissingNode() && !end.isNull();
        return seconds ? value : value / 1000;
    }

    /** Remake: unter 5 Minuten oder vorzeitig aufgegeben; zählt in keiner Wertung. */
    static boolean isRemake(JsonNode info, JsonNode p) {
        return Math.max(0, durationSeconds(info)) < MIN_DURATION_SEC || p.path("gameEndedInEarlySurrender").asBoolean(false);
    }

    private static Map<String, Object> matchRow(String id, JsonNode info, JsonNode p) {
        long duration = Math.max(0, durationSeconds(info));
        boolean remake = isRemake(info, p);
        int queue = info.path("queueId").asInt();
        long ended = info.path("gameEndTimestamp").asLong(info.path("gameCreation").asLong() + duration * 1000);
        List<Integer> items = new ArrayList<>();
        for (int slot = 0; slot <= 6; slot++) {
            int item = p.path("item" + slot).asInt();
            if (item > 0) {
                items.add(item);
            }
        }
        List<Integer> spells = new ArrayList<>();
        for (String field : List.of("summoner1Id", "summoner2Id")) {
            if (p.path(field).asInt() > 0) {
                spells.add(p.path(field).asInt());
            }
        }
        Map<String, Object> row = Dto.obj("id", id, "queueId", queue, "mode", modeLabel(queue, info.path("gameMode").asText("")),
                "remake", remake, "championKey", p.path("championId").asInt(), "championName", p.path("championName").asText(""),
                "win", p.path("win").asBoolean(), "kills", p.path("kills").asInt(), "deaths", p.path("deaths").asInt(),
                "assists", p.path("assists").asInt(),
                "cs", p.path("totalMinionsKilled").asInt() + p.path("neutralMinionsKilled").asInt(),
                "durationSec", duration, "endedAt", ended, "startedAt", info.path("gameCreation").asLong(),
                "position", POSITIONS.getOrDefault(p.path("teamPosition").asText(""), ""),
                "items", items, "spells", spells);
        if (info.path("x").asInt() >= SummonerHistory.SCHEMA) {
            row.putAll(details(info, p));
        }
        return row;
    }

    /**
     * Werte für Champions-Tabelle und Spielstil (wie op.gg): Seite, Kill-Beteiligung, Schaden und Anteil, Sicht,
     * Gold, Mehrfachkills, Lane-Vorsprung und der Champion des Lane-Gegners. Fehlende Riot-Felder bleiben {@code null}.
     */
    static Map<String, Object> details(JsonNode info, JsonNode p) {
        JsonNode c = p.path("c");
        int teamKills = info.path("tk").asInt();
        // Ausdrücklich Double: ein gemischter Bedingungsausdruck würde null in double auspacken.
        Double kp = null;
        if (c.path("killParticipation").isNumber()) {
            kp = Math.min(1, c.path("killParticipation").asDouble());
        } else if (teamKills > 0) {
            kp = Math.min(1, (double) (p.path("kills").asInt() + p.path("assists").asInt()) / teamKills);
        }
        Double damageShare = c.path("teamDamagePercentage").isNumber() ? Double.valueOf(c.path("teamDamagePercentage").asDouble()) : null;
        Integer soloKills = c.path("soloKills").isNumber() ? Integer.valueOf(c.path("soloKills").asInt()) : null;
        Boolean laneLead = info.path("o").isObject() && c.path("laningPhaseGoldExpAdvantage").isNumber()
                ? Boolean.valueOf(c.path("laningPhaseGoldExpAdvantage").asInt() > 0) : null;
        JsonNode opponent = info.path("o");
        int team = p.path("teamId").asInt();
        return Dto.obj("side", team == 100 ? "blue" : team == 200 ? "red" : "",
                "kp", kp,
                "damage", p.path("totalDamageDealtToChampions").asLong(),
                "damageShare", damageShare,
                "damageTaken", p.path("totalDamageTaken").asLong(), "gold", p.path("goldEarned").asLong(),
                "vision", p.path("visionScore").asInt(), "wardsPlaced", p.path("wardsPlaced").asInt(),
                "wardsKilled", p.path("wardsKilled").asInt(),
                "controlWards", p.path("visionWardsBoughtInGame").asInt(p.path("detectorWardsPlaced").asInt()),
                "multi", List.of(p.path("doubleKills").asInt(), p.path("tripleKills").asInt(),
                        p.path("quadraKills").asInt(), p.path("pentaKills").asInt()),
                "soloKills", soloKills, "laneLead", laneLead,
                "opponent", opponent.isObject() ? Dto.obj("key", opponent.path("championId").asInt(),
                        "name", opponent.path("championName").asText("")) : null);
    }

    /** Queue als Klartext; nicht dokumentierte Queues zeigen Spielmodus und Nummer statt einer geratenen Bezeichnung. */
    static String modeLabel(int queueId, String gameMode) {
        String label = QUEUES.get(queueId);
        if (label != null) {
            return label;
        }
        // Riot vergibt für Arena immer wieder neue Queue-Nummern (1700, 1710, 1750); der Spielmodus bleibt CHERRY.
        if ("CHERRY".equals(gameMode)) {
            return "Arena";
        }
        if (gameMode == null || gameMode.isBlank()) {
            return "Queue " + queueId;
        }
        return ("CLASSIC".equals(gameMode) ? "Summoner's Rift" : gameMode) + " (Queue " + queueId + ")";
    }
}
