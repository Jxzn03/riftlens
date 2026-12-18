package com.leaguetool.data.riot;

import com.leaguetool.data.http.Interrupts;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.data.http.HttpResult;
import com.leaguetool.data.http.OfflineAwareFetcher;
import com.leaguetool.model.Tier;
import com.leaguetool.util.Json;
import com.leaguetool.util.Text;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Zugriff auf die benötigten Riot-API-Endpunkte über HTTP. Vor jeder Anfrage wird der {@link RateLimiter}
 * befragt (Dev-Key: 20 req/s, 100 req/2 min). Fehlerstatus wird als {@link RiotApiException} gemeldet.
 *
 * <ul>
 *   <li>HTTP 429: {@code Retry-After} (Sekunden, Standard 1) wird beachtet, der Limiter global pausiert,
 *       bis zu 5 Wiederholungen.</li>
 *   <li>HTTP 500/502/503/504: bis zu 3 Wiederholungen mit Backoff 1 s, 2 s, 4 s.</li>
 *   <li>Netzfehler (Timeout, Verbindungsabbruch, DNS): wie 5xx mit gemeinsamem Zähler; Abbruch und Offline-Modus nicht.</li>
 *   <li>sonstige Fehlerstatus: {@link RiotApiException} mit deutscher Meldung.</li>
 * </ul>
 *
 * Der API-Key wird bei jeder Anfrage neu vom Supplier gelesen (Änderungen in den Einstellungen wirken sofort)
 * und nur im Header {@code X-Riot-Token} gesendet, nie in URLs oder Meldungen.
 */
public final class RiotApiClient {

    /** league-v4 Queue-Name für Ranked Solo/Duo. */
    public static final String RANKED_SOLO_QUEUE = "RANKED_SOLO_5x5";
    /** match-v5 Queue-ID für Ranked Solo/Duo. */
    public static final int RANKED_SOLO_QUEUE_ID = 420;

    static final int MAX_RATE_LIMIT_RETRIES = 5;
    static final int MAX_SERVER_RETRIES = 3;
    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final long MAX_RETRY_AFTER_SECONDS = 600;
    private static final Set<Integer> RETRYABLE_SERVER_STATUS = Set.of(500, 502, 503, 504);

    private final HttpFetcher http;
    private final Supplier<Optional<String>> apiKey;
    private final Platform platform;
    private final RateLimiter limiter;
    private final RateLimiter.TimeSource time;

    public RiotApiClient(HttpFetcher http, Supplier<Optional<String>> apiKey, Platform platform, RateLimiter limiter) {
        this(http, apiKey, platform, limiter, limiter.timeSource());
    }

    /** Konstruktor mit eigener Zeitquelle für Backoff und Retry-After (Tests). */
    public RiotApiClient(HttpFetcher http, Supplier<Optional<String>> apiKey, Platform platform, RateLimiter limiter,
                         RateLimiter.TimeSource time) {
        this.http = http;
        this.apiKey = apiKey;
        this.platform = platform;
        this.limiter = limiter;
        this.time = time;
    }

    public Platform platform() {
        return platform;
    }

    /** Wartezeit in Nanosekunden (auch nach HTTP 429), bis {@code count} Anfragen ohne Warten möglich wären (0 = sofort). */
    public long nanosUntilAvailable(int count) {
        return limiter.nanosUntilAvailable(count);
    }

    /** league-v4 Apex-Liga ({@code challengerleagues} usw.); Einträge nach League Points absteigend. */
    public List<LeagueEntry> apexLeague(String queue, Tier tier) throws IOException {
        String path = switch (tier) {
            case CHALLENGER -> "challengerleagues";
            case GRANDMASTER -> "grandmasterleagues";
            case MASTER -> "masterleagues";
            default -> throw new IllegalArgumentException(tier.label() + " ist kein Apex-Tier");
        };
        String url = platform.platformBaseUrl() + "/lol/league/v4/" + path + "/by-queue/" + segment(queue);
        JsonNode root = getJson(url);
        String listQueue = root.path("queue").asText(queue);
        Tier listTier = parseTier(root.path("tier").asText(""), tier);
        List<LeagueEntry> result = new ArrayList<>();
        for (JsonNode e : root.path("entries")) {
            result.add(parseEntry(e, listQueue, listTier));
        }
        result.sort(Comparator.comparingInt(LeagueEntry::leaguePoints).reversed());
        return result;
    }

    /** account-v1 {@code /riot/account/v1/accounts/by-riot-id/{gameName}/{tagLine}}. */
    public RiotAccount accountByRiotId(String gameName, String tagLine) throws IOException {
        JsonNode root = getJson(platform.accountBaseUrl() + "/riot/account/v1/accounts/by-riot-id/"
                + segment(gameName) + "/" + segment(tagLine));
        String puuid = text(root, "puuid");
        if (puuid == null) {
            throw new IOException("Antwort von account-v1 enthält keine puuid");
        }
        return new RiotAccount(puuid, root.path("gameName").asText(gameName), root.path("tagLine").asText(tagLine));
    }

    /**
     * match-v5 {@code /lol/match/v5/matches/by-puuid/{puuid}/ids} einer Queue, neueste zuerst.
     *
     * @param count 1..100
     */
    public List<String> matchIdsByPuuid(String puuid, int queueId, int start, int count) throws IOException {
        return matchIds(puuid, "?queue=" + queueId + "&start=" + start + "&count=" + count, start, count);
    }

    /** match-v5 {@code /lol/match/v5/matches/{matchId}} (rohes MatchDto). */
    public JsonNode match(String matchId) throws IOException {
        return match(matchId, true);
    }

    /** @param retry {@code false}: bei Rate-Limit, Server- oder Netzfehler sofort scheitern statt warten und wiederholen */
    public JsonNode match(String matchId, boolean retry) throws IOException {
        return getJson(platform.matchBaseUrl() + "/lol/match/v5/matches/" + segment(matchId), retry);
    }

    /** match-v5 {@code /lol/match/v5/matches/{matchId}/timeline} (rohes TimelineDto); {@code retry} wie in {@link #match(String, boolean)}. */
    public JsonNode matchTimeline(String matchId, boolean retry) throws IOException {
        return getJson(platform.matchBaseUrl() + "/lol/match/v5/matches/" + segment(matchId) + "/timeline", retry);
    }

    /** lol-status-v4 {@code /lol/status/v4/platform-data}: günstiger Aufruf zur Key-Prüfung. */
    public JsonNode platformStatus() throws IOException {
        return getJson(platform.platformBaseUrl() + "/lol/status/v4/platform-data");
    }

    // ---------------------------------------------------------------- Summoner-Abfrage

    /** summoner-v4 {@code /lol/summoner/v4/summoners/by-puuid/{puuid}} (Level, Profil-Icon). */
    public JsonNode summonerByPuuid(String puuid) throws IOException {
        return getJson(platform.platformBaseUrl() + "/lol/summoner/v4/summoners/by-puuid/" + segment(puuid));
    }

    /** league-v4 {@code /lol/league/v4/entries/by-puuid/{puuid}}: Ranglisten-Einträge eines Spielers. */
    public List<LeagueEntry> leagueEntriesByPuuid(String puuid) throws IOException {
        List<LeagueEntry> result = new ArrayList<>();
        for (JsonNode e : getJson(platform.platformBaseUrl() + "/lol/league/v4/entries/by-puuid/" + segment(puuid))) {
            result.add(parseEntry(e, "", null));
        }
        return result;
    }

    /** champion-mastery-v4: die {@code count} Champions mit der höchsten Meisterschaft. */
    public JsonNode topChampionMasteries(String puuid, int count) throws IOException {
        return getJson(platform.platformBaseUrl() + "/lol/champion-mastery/v4/champion-masteries/by-puuid/"
                + segment(puuid) + "/top?count=" + count);
    }

    /** champion-mastery-v4: alle Meisterschaften des Kontos, Punkte absteigend (ein Aufruf). */
    public JsonNode championMasteries(String puuid) throws IOException {
        return getJson(platform.platformBaseUrl() + "/lol/champion-mastery/v4/champion-masteries/by-puuid/" + segment(puuid));
    }

    /**
     * spectator-v5 {@code /lol/spectator/v5/active-games/by-summoner/{puuid}}: laufendes Spiel des Spielers oder leer,
     * wenn er gerade nicht spielt (HTTP 404).
     */
    public Optional<JsonNode> activeGame(String puuid) throws IOException {
        try {
            return Optional.of(getJson(platform.platformBaseUrl() + "/lol/spectator/v5/active-games/by-summoner/" + segment(puuid)));
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /** account-v1 {@code /riot/account/v1/accounts/by-puuid/{puuid}}: aktuelle Riot-ID zu einer PUUID. */
    public RiotAccount accountByPuuid(String puuid) throws IOException {
        JsonNode root = getJson(platform.accountBaseUrl() + "/riot/account/v1/accounts/by-puuid/" + segment(puuid));
        return new RiotAccount(puuid, root.path("gameName").asText(""), root.path("tagLine").asText(""));
    }

    /**
     * match-v5: Match-IDs über alle Spielmodi, neueste zuerst. Riot liefert höchstens 100 je Aufruf; ältere Seiten
     * folgen über {@code start}.
     */
    public List<String> recentMatchIds(String puuid, int start, int count) throws IOException {
        return matchIds(puuid, "?start=" + start + "&count=" + count, start, count);
    }

    private List<String> matchIds(String puuid, String query, int start, int count) throws IOException {
        if (count < 1 || count > 100) {
            throw new IllegalArgumentException("count muss zwischen 1 und 100 liegen: " + count);
        }
        if (start < 0) {
            throw new IllegalArgumentException("start darf nicht negativ sein: " + start);
        }
        List<String> ids = new ArrayList<>();
        for (JsonNode id : getJson(platform.matchBaseUrl() + "/lol/match/v5/matches/by-puuid/" + segment(puuid) + "/ids" + query)) {
            if (id.isTextual()) {
                ids.add(id.asText());
            }
        }
        return ids;
    }

    // ---------------------------------------------------------------- HTTP

    /** GET mit Key, Rate-Limit und Wiederholungen; liefert den JSON-Body. */
    JsonNode getJson(String url) throws IOException {
        return getJson(url, true);
    }

    private JsonNode getJson(String url, boolean retry) throws IOException {
        int maxRateLimitRetries = retry ? MAX_RATE_LIMIT_RETRIES : 0;
        int maxServerRetries = retry ? MAX_SERVER_RETRIES : 0;
        String key = apiKey.get().map(String::trim).filter(k -> !k.isEmpty()).orElseThrow(() ->
                new RiotApiException(401, "Kein Riot-API-Key konfiguriert (Einstellungen oder Umgebungsvariable "
                        + "RIOT_API_KEY). Einen Dev-Key gibt es unter developer.riotgames.com."));
        Map<String, String> headers = Map.of("X-Riot-Token", key, "Accept", "application/json");
        int rateLimitRetries = 0;
        int serverRetries = 0;
        while (true) {
            acquire(url);
            HttpResult r;
            try {
                r = http.get(url, headers);
            } catch (OfflineAwareFetcher.OfflineException e) {
                throw e;
            } catch (IOException e) {
                // Timeout, Verbindungsabbruch, DNS: wie ein 5xx mit begrenztem Backoff wiederholen (derselbe GET).
                // Eine Unterbrechung (InterruptedIOException, außer dem Socket-Timeout) bricht dagegen sofort ab.
                boolean interrupted = e instanceof InterruptedIOException && !(e instanceof SocketTimeoutException)
                        || Thread.currentThread().isInterrupted();
                if (interrupted || serverRetries >= maxServerRetries) {
                    throw e;
                }
                sleep((1L << serverRetries) * NANOS_PER_SECOND, url);
                serverRetries++;
                continue;
            }
            if (r.isSuccess()) {
                try {
                    return Json.MAPPER.readTree(r.body());
                } catch (IOException e) {
                    throw new IOException("Ungültige JSON-Antwort der Riot-API für " + path(url), e);
                }
            }
            int status = r.status();
            if (status == 429) {
                boolean giveUp = rateLimitRetries >= maxRateLimitRetries;
                if (!giveUp || !retry) {
                    // Auch ohne Wiederholung: Die nächsten Anfragen müssen die Sperre kennen.
                    limiter.pauseUntil(time.nanoTime() + retryAfterSeconds(r) * NANOS_PER_SECOND);
                }
                if (giveUp) {
                    throw new RiotApiException(429, "Rate-Limit überschritten (HTTP 429), auch nach "
                            + maxRateLimitRetries + " Wiederholungen: " + path(url));
                }
                rateLimitRetries++;
                continue;
            }
            if (RETRYABLE_SERVER_STATUS.contains(status)) {
                if (serverRetries >= maxServerRetries) {
                    throw new RiotApiException(status, "Riot-Server-Fehler (HTTP " + status + "), auch nach "
                            + maxServerRetries + " Wiederholungen: " + path(url));
                }
                sleep((1L << serverRetries) * NANOS_PER_SECOND, url);
                serverRetries++;
                continue;
            }
            throw error(status, url);
        }
    }

    private void acquire(String url) throws InterruptedIOException {
        try {
            limiter.acquire();
        } catch (InterruptedException e) {
            throw Interrupts.toIo(e, "Abgebrochen: " + path(url));
        }
    }

    private void sleep(long nanos, String url) throws InterruptedIOException {
        try {
            time.sleepNanos(nanos);
        } catch (InterruptedException e) {
            throw Interrupts.toIo(e, "Abgebrochen: " + path(url));
        }
    }

    private static long retryAfterSeconds(HttpResult r) {
        Optional<String> header = r.header("Retry-After");
        if (header.isEmpty()) {
            return 1;
        }
        try {
            double seconds = Double.parseDouble(header.get().trim());
            if (!Double.isFinite(seconds) || seconds < 0) {
                return 1;
            }
            return Math.min(MAX_RETRY_AFTER_SECONDS, (long) Math.ceil(seconds));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static RiotApiException error(int status, String url) {
        String p = path(url);
        String message = switch (status) {
            case 400 -> "Ungültige Anfrage an die Riot-API (HTTP 400): " + p;
            case 401 -> "Riot-API-Key fehlt oder wird nicht akzeptiert (HTTP 401)";
            case 403 -> "Key ungültig oder abgelaufen (Dev-Keys laufen nach 24 h ab) (HTTP 403)";
            case 404 -> "Daten nicht gefunden (HTTP 404): " + p;
            case 405 -> "Methode nicht erlaubt (HTTP 405): " + p;
            case 415 -> "Nicht unterstütztes Format (HTTP 415): " + p;
            default -> "Riot-API-Fehler (HTTP " + status + "): " + p;
        };
        return new RiotApiException(status, message);
    }

    // ---------------------------------------------------------------- Parsing

    private static LeagueEntry parseEntry(JsonNode e, String defaultQueue, Tier defaultTier) {
        return new LeagueEntry(
                text(e, "puuid"),
                e.path("queueType").asText(defaultQueue),
                parseTier(e.path("tier").asText(""), defaultTier),
                e.path("rank").asText(defaultTier != null && defaultTier.isApex() ? "I" : ""),
                e.path("leaguePoints").asInt(0),
                e.path("wins").asInt(0),
                e.path("losses").asInt(0));
    }

    private static Tier parseTier(String text, Tier fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            return Tier.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** Textfeld oder {@code null}, wenn es fehlt, {@code null} oder leer ist. */
    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asText("");
        return s.isBlank() ? null : s;
    }

    /** URL-Kodierung eines Pfadsegments (Leerzeichen als {@code %20}, nicht {@code +}). */
    static String segment(String value) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("Leeres Pfadsegment");
        }
        return Text.urlEncode(value);
    }

    /** Pfad ohne Host für Meldungen. */
    private static String path(String url) {
        int idx = url.indexOf(".api.riotgames.com");
        return idx >= 0 ? url.substring(idx + ".api.riotgames.com".length()) : url;
    }
}
