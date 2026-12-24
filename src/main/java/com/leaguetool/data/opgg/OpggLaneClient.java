package com.leaguetool.data.opgg;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.http.SingleFlight;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.http.FailurePause;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.data.http.HttpResult;
import com.leaguetool.data.http.HttpStatusException;
import com.leaguetool.data.http.Interrupts;
import com.leaguetool.model.Role;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * Lane-Einschätzung eines Matchups vom öffentlichen MCP-Server von OP.GG ({@code lol_get_lane_matchup_guide}).
 *
 * <p>Nur dieses eine Werkzeug wird genutzt, die Website wird nie abgerufen. Gesendet werden nur Rolle und zwei
 * Champion-Namen. Von der großen Antwort (rund 50 KB) bleiben nur die Lane-Felder im Cache. Abrufe laufen mit
 * Mindestabstand; nach einem Fehlschlag gibt es eine Pause statt weiterer Versuche.
 */
public final class OpggLaneClient {

    public static final String URL = "https://mcp-api.op.gg/mcp";
    /** Ordner der Einträge im Cache-Scope {@link FileCache#GLOBAL}. */
    public static final String CACHE_DIR = "opgg";
    static final Duration MAX_AGE = Duration.ofDays(7);
    private static final Duration MIN_INTERVAL = Duration.ofMillis(500);
    private static final String PREFIX = "lane_v1_";
    /** JSON-RPC-Fehler für eine Rolle oder einen Champion, den OP.GG nicht kennt (am 15.12.2026 geprüft). */
    private static final int INVALID_REQUEST = -32600;

    /**
     * Sicht des ersten Champions. Ältere Einträge im Cache haben noch weitere Felder.
     *
     * @param lane      wer die Lane gewinnt: 1 = erster, -1 = Gegner, 0 = ausgeglichen, {@code null} = keine Angabe
     * @param soloKill  wer im Duell öfter tötet, gleiche Werte
     * @param tip       Tipp gegen den Gegner auf Englisch, sonst leer
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LaneGuide(Integer lane, Integer soloKill, String tip) {
    }

    private static final System.Logger LOG = System.getLogger(OpggLaneClient.class.getName());

    private final HttpFetcher http;
    private final FileCache cache;
    private final Duration minInterval;
    private final Supplier<Instant> notBefore;
    private final SingleFlight refreshes = new SingleFlight();
    private final Executor refreshExecutor;
    private final Object throttleLock = new Object();
    private long nextRequestNanos = System.nanoTime();
    private final FailurePause pause = new FailurePause("OP.GG", Duration.ofMinutes(10));

    public OpggLaneClient(HttpFetcher http, FileCache cache, Supplier<Instant> notBefore) {
        this(http, cache, notBefore, MIN_INTERVAL, task -> Thread.ofVirtual().name("opgg-refresh").start(task));
    }

    /**
     * @param minInterval     Abstand zwischen zwei Anfragen (Tests: 0)
     * @param refreshExecutor führt Erneuerungen im Hintergrund aus (Tests: sofort)
     */
    OpggLaneClient(HttpFetcher http, FileCache cache, Supplier<Instant> notBefore, Duration minInterval,
                   Executor refreshExecutor) {
        this.http = Objects.requireNonNull(http, "http");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.notBefore = Objects.requireNonNull(notBefore, "notBefore");
        this.minInterval = minInterval;
        this.refreshExecutor = refreshExecutor;
    }

    /** Champion mit Data-Dragon-Key und englischem Namen. */
    public record Champ(int key, String englishName) {
    }

    /**
     * Einschätzung aus dem Cache, sonst aus dem Netz. Ein veralteter Eintrag kommt sofort und wird im Hintergrund erneuert.
     *
     * @throws IOException ohne Eintrag und Netz, bei einer geänderten Antwort oder während der Pause nach einem Fehler
     */
    public LaneGuide guide(Role role, Champ mine, Champ opponent) throws IOException {
        String key = CACHE_DIR + "/" + PREFIX + position(role) + "_" + mine.key() + "_" + opponent.key() + ".json";
        FileCache.IoSupplier<String> fetch = () -> Json.MAPPER.writeValueAsString(fetch(role, mine, opponent));
        Optional<String> existing = cache.readText(FileCache.GLOBAL, key);
        if (existing.isPresent()) {
            refreshIfOld(key, fetch);
            return Json.MAPPER.readValue(existing.get(), LaneGuide.class);
        }
        String json = cache.getFreshOrStale(FileCache.GLOBAL, key, MAX_AGE, notBefore.get(), fetch).content();
        return Json.MAPPER.readValue(json, LaneGuide.class);
    }

    /** Höchstens eine Erneuerung je Eintrag gleichzeitig; schlägt sie fehl, bleibt der alte Eintrag. */
    private void refreshIfOld(String key, FileCache.IoSupplier<String> fetch) throws IOException {
        if (cache.isFresh(FileCache.GLOBAL, key, MAX_AGE, notBefore.get())) {
            return;
        }
        refreshes.submit(key, refreshExecutor, () -> {
            try {
                cache.writeText(FileCache.GLOBAL, key, fetch.get());
            } catch (IOException | RuntimeException e) {
                LOG.log(System.Logger.Level.DEBUG, "OP.GG-Eintrag nicht erneuert", e);
            }
        });
    }

    private LaneGuide fetch(Role role, Champ mine, Champ opponent) throws IOException {
        pause.check();
        throttle();
        try {
            String request = Json.MAPPER.writeValueAsString(Json.obj("jsonrpc", "2.0", "id", 1, "method", "tools/call",
                    "params", Json.obj("name", "lol_get_lane_matchup_guide", "arguments", Json.obj(
                            "position", position(role), "my_champion", apiName(mine.englishName()),
                            "opponent_champion", apiName(opponent.englishName()), "lang", "en_US",
                            "client_app", "RiftLens"))));
            HttpResult result = http.post(URL, Map.of("Content-Type", "application/json",
                    "Accept", "application/json, text/event-stream", "Accept-Encoding", "gzip"), request);
            if (!result.isSuccess()) {
                throw new HttpStatusException(URL, result.status(), null);
            }
            return parse(result.text());
        } catch (IOException | RuntimeException e) {
            if (!(e instanceof MatchupMissing)) {
                pause.start(e);
                if (e instanceof IOException && !Failures.isExpected(e)) {
                    LOG.log(System.Logger.Level.INFO, "OP.GG: Lane-Einschätzung nicht geladen", e);
                }
            }
            if (e instanceof RuntimeException) {
                LOG.log(System.Logger.Level.WARNING, "OP.GG: unerwarteter Fehler bei der Lane-Einschätzung", e);
            }
            throw e;
        }
    }

    /** OP.GG kennt das Matchup nicht; andere Matchups gehen weiter. */
    private static final class MatchupMissing extends IOException {
        private MatchupMissing(String message) {
            super(message);
        }
    }

    /**
     * @throws MatchupMissing wenn OP.GG nur dieses Matchup nicht kennt. Jeder andere Fehler (Werkzeug umbenannt, Felder
     *                        geändert) ist eine {@link IOException} und löst die Pause aus. Bei seltenen Matchups sind die
     *                        Lane-Felder vorhanden, aber {@code null}.
     */
    static LaneGuide parse(String body) throws IOException {
        JsonNode root = tree(body);
        JsonNode result = root.path("result");
        if (root.path("error").path("code").asInt() == INVALID_REQUEST || result.path("isError").asBoolean()) {
            throw new MatchupMissing("OP.GG: keine Daten zu diesem Matchup");
        }
        if (root.has("error")) {
            throw new IOException("OP.GG: " + root.path("error").path("message").asText("Fehler der Schnittstelle"));
        }
        StringBuilder text = new StringBuilder();
        result.path("content").forEach(part -> text.append(part.path("text").asText("")));
        JsonNode guide = tree(text.toString());
        JsonNode data = guide.path("data");
        if (!data.isObject() || !data.has("lane_advantage_champion")) {
            throw new IOException("OP.GG: Lane-Felder fehlen in der Antwort (Schnittstelle geändert?)");
        }
        String mine = guide.path("my_champion").asText();
        String opponent = guide.path("opponent_champion").asText();
        return new LaneGuide(side(data.path("lane_advantage_champion").asText(""), mine, opponent),
                side(data.path("lane_solo_kill_advantage_champion").asText(""), mine, opponent),
                data.path("opponent_champion_tip").asText("").strip());
    }

    private static JsonNode tree(String json) throws IOException {
        try {
            JsonNode node = Json.MAPPER.readTree(json);
            if (node != null && node.isObject()) {
                return node;
            }
        } catch (JsonProcessingException e) {
            // wie eine Antwort ohne Objekt
        }
        throw new IOException("OP.GG: Antwort nicht lesbar (Schnittstelle geändert?)");
    }

    private static Integer side(String value, String mine, String opponent) {
        if (value.equalsIgnoreCase("EVEN")) {
            return 0;
        }
        return value.isEmpty() ? null : value.equals(mine) ? Integer.valueOf(1) : value.equals(opponent) ? Integer.valueOf(-1) : null;
    }

    static String position(Role role) {
        return switch (role) {
            case TOP -> "top";
            case JUNGLE -> "jungle";
            case MIDDLE -> "mid";
            case BOTTOM -> "adc";
            case UTILITY -> "support";
        };
    }

    /** Schreibweise der Schnittstelle: {@code Kai'Sa} → {@code KAISA}, {@code Nunu & Willump} → {@code NUNU_WILLUMP}. */
    static String apiName(String englishName) {
        return Normalizer.normalize(englishName, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("['’.&]", "")
                .toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_|_$", "");
    }

    /** Reserviert den nächsten Platz und wartet außerhalb der Sperre. */
    private void throttle() throws IOException {
        long waitNanos;
        synchronized (throttleLock) {
            long now = System.nanoTime();
            waitNanos = Math.max(0, nextRequestNanos - now);
            nextRequestNanos = now + waitNanos + minInterval.toNanos();
        }
        if (waitNanos > 0) {
            try {
                Thread.sleep(Duration.ofNanos(waitNanos));
            } catch (InterruptedException e) {
                throw Interrupts.toIo(e, "Abgebrochen");
            }
        }
    }
}
