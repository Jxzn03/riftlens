package com.leaguetool.data.wiki;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.http.SingleFlight;
import com.leaguetool.util.IoFunction;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.Champion;
import com.leaguetool.util.Json;
import com.leaguetool.util.Text;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Client für das League-Wiki (MediaWiki-API) für Zusatzdaten: Champion-Basiswerte aus
 * {@code Module:ChampionData/data}, Item-Passiven, Shards, Fähigkeitsdetails aus
 * {@code Template:Data_<Champion>/<Fähigkeit>} sowie Patch-Seiten und Champion-Historien.
 *
 * <p>Antworten werden im {@link FileCache#GLOBAL}-Scope gespeichert und sind je Art eine Frist lang frisch (meist 3
 * Tage, Itemdaten 1 Tag), höchstens aber bis zum nächsten Patchwechsel ({@code notBefore}); danach wird netz-first
 * geladen, bei Fehlern mit Rückfall auf den veralteten Cache. Vorher fragt eine kleine Abfrage die Revisionsnummern der
 * gespeicherten Seiten ab; sind alle unverändert, gilt der Eintrag ohne erneuten Download wieder als frisch. Alle Arten laufen über denselben Weg ({@link #memo}):
 * Das geparste Ergebnis bleibt im Speicher, solange die Cache-Datei frisch und unverändert ist; gleichzeitige Anfragen
 * laden und parsen eine Seite nur einmal. Weiterleitungen (z. B. "The Darkin Blade 2" → "The Darkin Blade") werden
 * von der API aufgelöst ({@code redirects=1}) und nur einmal geliefert. Ausnahme sind die Championdaten
 * ({@link #championData()}): Sie hängen an fast jeder Anfrage, deshalb wird ein veralteter Stand im Speicher sofort
 * geliefert und im Hintergrund erneuert, statt eine Anfrage auf Netz und Parsen warten zu lassen.
 */
public final class WikiClient {

    private static final System.Logger LOG = System.getLogger(WikiClient.class.getName());

    public static final String API_URL = "https://wiki.leagueoflegends.com/en-us/api.php";
    public static final String CHAMPION_DATA_TITLE = "Module:ChampionData/data";

    static final Duration MAX_AGE = Duration.ofDays(3);
    static final String CHAMPION_DATA_KEY = "wiki/championdata.json";
    static final String ITEM_DATA_TITLE = "Module:ItemData/data";
    static final String ITEM_DATA_KEY = "wiki/itemdata.json";
    private static final Duration ITEM_DATA_MAX_AGE = Duration.ofDays(1);
    static final String RUNE_PAGE_TITLE = "Rune";
    static final String RUNE_PAGE_KEY = "wiki/rune.json";
    private static final int MAX_TITLES_PER_QUERY = 50;
    /**
     * Champion-Historien nur einmal je Patch (Nutzervorgabe): Sie gelten bis zum nächsten Patchwechsel
     * ({@code notBefore}), die lange Frist greift praktisch nie.
     */
    private static final Duration ONCE_PER_PATCH = Duration.ofDays(365);
    /**
     * Patch-Seite höchstens einmal täglich, damit nachgetragene Hotfixes erscheinen (Nutzervorgabe); nach einem
     * Patchwechsel sofort neu. Das ist ein Abruf am Tag und nur beim Öffnen der Unterseite, weit unter jeder Drosselung
     * des Wikis.
     */
    private static final Duration PATCH_NOTES_MAX_AGE = Duration.ofHours(24);
    /**
     * Ein mangels Netz veralteter Stand bleibt so lange im Speicher, bevor das Netz erneut versucht wird; sonst würde
     * ohne Netz jede Anfrage das Modul neu lesen und parsen.
     */
    private static final Duration STALE_RETRY = Duration.ofMinutes(1);
    private static final Pattern PATCH_TITLE = Pattern.compile("V\\d{1,2}\\.\\d{1,2}");
    private static final String QUERY = "?action=query&prop=revisions&rvprop=ids%7Ccontent&rvslots=main"
            + "&format=json&formatversion=2&redirects=1&titles=";
    /** Nur Seiteninfos samt {@code lastrevid}, ohne Inhalt: prüft, ob ein veralteter Cache-Eintrag noch stimmt. */
    private static final String INFO_QUERY = "?action=query&prop=info&format=json&formatversion=2&redirects=1&titles=";
    /** Revisionsnummer für eine Seite, die es (noch) nicht gibt. */
    private static final long MISSING = 0L;

    private final HttpFetcher http;
    private final FileCache cache;
    private final String apiUrl;
    private final Supplier<Instant> notBefore;

    /** Eine Sperre je Cache-Schlüssel: gleichzeitige Anfragen holen und parsen dieselbe Seite nur einmal. */
    private final Map<String, ReentrantLock> keyLocks = new ConcurrentHashMap<>();
    /** Geparste Stände je Cache-Schlüssel, siehe {@link #memo}. */
    private final Map<String, Memo<?>> memos = new ConcurrentHashMap<>();
    private final Executor refreshExecutor;
    /** Höchstens eine Erneuerung der Championdaten zugleich. */
    private final SingleFlight refreshes = new SingleFlight();

    /**
     * Ergebnis eines Ladevorgangs samt Veraltet-Status genau dieses Vorgangs.
     *
     * @param stale {@code true}, wenn der Stand mangels Netz aus einem veralteten Cache-Eintrag kam
     */
    public record Loaded<T>(T value, boolean stale) {
    }

    /**
     * Geparster Stand im Speicher.
     *
     * @param modified Änderungszeit der Cache-Datei beim Parsen
     * @param loadedAt Zeitpunkt des Ladens (für {@link #STALE_RETRY})
     */
    private record Memo<T>(Loaded<T> loaded, Instant modified, Instant loadedAt) {
    }

    public WikiClient(HttpFetcher http, FileCache cache) {
        this(http, cache, API_URL);
    }

    /** Konstruktor mit abweichender API-URL (Tests). */
    public WikiClient(HttpFetcher http, FileCache cache, String apiUrl) {
        this(http, cache, apiUrl, () -> Instant.EPOCH);
    }

    /**
     * @param notBefore Zeitpunkt des letzten Patchwechsels: ältere Cache-Einträge gelten als veraltet und werden neu
     *                  geholt (ohne Netz bleiben sie nutzbar)
     */
    public WikiClient(HttpFetcher http, FileCache cache, String apiUrl, Supplier<Instant> notBefore) {
        this(http, cache, apiUrl, notBefore,
                task -> Thread.ofPlatform().daemon().name("lt-wiki-refresh").start(task));
    }

    /** @param refreshExecutor führt die Erneuerung der Championdaten aus ({@link #championData()}); Tests steuern sie */
    WikiClient(HttpFetcher http, FileCache cache, String apiUrl, Supplier<Instant> notBefore,
               Executor refreshExecutor) {
        this.http = http;
        this.cache = cache;
        this.apiUrl = apiUrl;
        this.notBefore = notBefore;
        this.refreshExecutor = refreshExecutor;
    }

    /**
     * Alle Champions aus dem Wiki, Schlüssel ist {@link WikiChampionData#apiName()} (= Data-Dragon-ID). Liegt schon
     * ein geparster Stand im Speicher, kommt er sofort, auch wenn er inzwischen veraltet ist (Frist oder Patchwechsel);
     * die Erneuerung läuft dann einmal im Hintergrund, die nächste Anfrage sieht den neuen Stand. Nur der erste
     * Aufruf ohne Stand wartet auf Cache oder Netz.
     *
     * @throws IOException wenn weder Netz noch Cache verfügbar sind oder das Modul nicht lesbar ist
     */
    public Map<String, WikiChampionData> championData() throws IOException {
        @SuppressWarnings("unchecked")
        Memo<Map<String, WikiChampionData>> seen = (Memo<Map<String, WikiChampionData>>) memos.get(CHAMPION_DATA_KEY);
        if (seen == null) {
            return loadChampionData();
        }
        if (!valid(CHAMPION_DATA_KEY, seen, MAX_AGE)) {
            refreshes.submit(CHAMPION_DATA_KEY, refreshExecutor, this::refreshChampionData);
        }
        return seen.loaded().value();
    }

    private Map<String, WikiChampionData> loadChampionData() throws IOException {
        return memo(CHAMPION_DATA_KEY, MAX_AGE, List.of(CHAMPION_DATA_TITLE),
                json -> nonEmptyModule(json, CHAMPION_DATA_TITLE, lua -> {
                    Map<String, WikiChampionData> champions = WikiChampionData.parseModule(lua);
                    WikiValues.readChampions(lua);
                    return champions;
                }, "Championdaten"),
                parsed -> true).value();
    }

    private void refreshChampionData() {
        try {
            loadChampionData();
        } catch (IOException e) {
            // der alte Stand bleibt im Speicher; die nächste Anfrage versucht es erneut
            if (!Failures.isExpected(e)) {
                LOG.log(System.Logger.Level.INFO, "Championdaten des Wikis nicht erneuert", e);
            }
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Championdaten des Wikis nicht erneuert", e);
        }
    }

    /**
     * Item-Passiven aus {@code Module:ItemData/data}, höchstens einen Tag alt.
     *
     * @param refresh {@code true} lädt neu (z. B. bei einem neuen Patch), ohne Netz bleibt der Cache-Stand; hat ein
     *                anderer Aufrufer während des Wartens schon geladen, gilt dessen Stand
     * @throws IOException wenn weder Netz noch Cache verfügbar sind oder das Modul nicht lesbar ist
     */
    public Map<Integer, WikiItems.Entry> itemData(boolean refresh) throws IOException {
        return memo(ITEM_DATA_KEY, refresh ? Duration.ZERO : ITEM_DATA_MAX_AGE, List.of(ITEM_DATA_TITLE),
                this::parseItemModule, parsed -> true).value();
    }

    /**
     * Liest einen frischen Stand von {@link #itemData(boolean) itemData(false)} schon einmal aus dem Cache in den
     * Speicher. Ist er veraltet oder fehlt er, passiert nichts: Diese Methode löst nie einen Abruf aus.
     */
    public void warmItemData() {
        try {
            if (cache.isFresh(FileCache.GLOBAL, ITEM_DATA_KEY, ITEM_DATA_MAX_AGE, notBefore.get())) {
                itemData(false);
            }
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.DEBUG, "Item-Daten des Wikis nicht vorab gelesen", e); // itemData meldet es selbst
        }
    }

    /**
     * Vorhandener Stand von {@code Module:ItemData/data} ohne Abruf, aber nur, wenn {@link #itemData(boolean)
     * itemData(false)} jetzt aus dem Netz laden würde (Stand älter als einen Tag oder von vor dem Patchwechsel). Ist der
     * Stand frisch oder fehlt ein lesbarer Cache-Eintrag, leer. Merkt sich nichts: Der nächste Aufruf von
     * {@code itemData(false)} holt den neuen Stand (ein Abruf wie bisher).
     */
    public Optional<Map<Integer, WikiItems.Entry>> staleItemData() throws IOException {
        if (cache.isFresh(FileCache.GLOBAL, ITEM_DATA_KEY, ITEM_DATA_MAX_AGE, notBefore.get())) {
            return Optional.empty();
        }
        Optional<String> cached = cache.readText(FileCache.GLOBAL, ITEM_DATA_KEY);
        if (cached.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(parseItemModule(cached.get()));
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Gespeicherte Item-Daten des Wikis unlesbar", e);
            return Optional.empty(); // unlesbar: wie bisher über itemData laden
        }
    }

    /**
     * Shards der Wiki-Seite „Rune“ (Werte und Reihen).
     *
     * @throws IOException wenn weder Netz noch Cache verfügbar sind oder die Tabelle nicht lesbar ist
     */
    public WikiRuneShards.Shards runeShards() throws IOException {
        return memo(RUNE_PAGE_KEY, MAX_AGE, List.of(RUNE_PAGE_TITLE),
                json -> WikiRuneShards.parse(moduleContent(json, RUNE_PAGE_TITLE)), parsed -> true).value();
    }

    /** Wiki-Daten zu einer Data-Dragon-ID (z. B. "MonkeyKing"). */
    public Optional<WikiChampionData> champion(String ddragonId) throws IOException {
        return Optional.ofNullable(championData().get(ddragonId));
    }

    /**
     * Fähigkeiten eines Champions in der Reihenfolge P, Q, W, E, R (mehrere Formen pro Slot in
     * Modul-Reihenfolge). Alle Seiten werden mit einer gebündelten Abfrage geholt; fehlende oder nicht
     * lesbare Seiten werden übersprungen. Unbekannter Champion → leere Liste.
     *
     * @throws IOException wenn weder Netz noch Cache verfügbar sind
     */
    public List<WikiAbility> abilities(String ddragonId) throws IOException {
        Champion.requireValidId(ddragonId);
        Optional<WikiChampionData> champion = champion(ddragonId);
        if (champion.isEmpty()) {
            return List.of();
        }
        List<Request> requests = requests(champion.get());
        if (requests.isEmpty()) {
            return List.of();
        }
        List<String> titles = requests.stream().map(Request::title).toList();
        return memo("wiki/abilities/" + ddragonId + ".json", MAX_AGE, titles,
                json -> parseAbilities(champion.get(), requests, json), ParsedAbilities::complete).value().abilities();
    }

    /**
     * Summoner's-Rift-Abschnitte der Patch-Seite (z. B. {@code V26.23}) samt Hotfixes; leer, solange das Wiki die Seite
     * noch nicht hat. Ein leerer Stand gilt nicht als fertig und wird beim nächsten Aufruf erneut versucht. Ohne Netz
     * bleibt der letzte Stand.
     *
     * @param current {@code true} für den laufenden Patch: höchstens einmal täglich neu (Hotfixes); ältere Patches
     *                ändern sich nicht mehr und werden einmal je Patch geladen
     * @throws IOException wenn weder Netz noch Cache verfügbar sind
     */
    public Loaded<List<WikiPatchNotes.Section>> patchNotes(String patchTitle, boolean current) throws IOException {
        if (patchTitle == null || !PATCH_TITLE.matcher(patchTitle).matches()) {
            throw new IllegalArgumentException("Ungültiger Patch-Titel: " + patchTitle);
        }
        return memo("wiki/patch/" + patchTitle + ".json", current ? PATCH_NOTES_MAX_AGE : ONCE_PER_PATCH,
                List.of(patchTitle), json -> WikiPatchNotes.parsePatchPage(pageContent(json)), parsed -> !parsed.isEmpty());
    }

    /**
     * Patch-Historie eines Champions ({@code <Wiki-Name>/Patch history}), neuester Patch zuerst; nur auf Anfrage und
     * einmal je Patch geladen. Leer bei unbekanntem Champion oder fehlender Seite.
     *
     * @throws IOException wenn weder Netz noch Cache verfügbar sind
     */
    public Loaded<List<WikiPatchNotes.Entry>> championPatchHistory(String ddragonId) throws IOException {
        Champion.requireValidId(ddragonId);
        Optional<WikiChampionData> champion = champion(ddragonId);
        if (champion.isEmpty()) {
            return new Loaded<>(List.of(), false);
        }
        return memo("wiki/patchhistory/" + ddragonId + ".json", ONCE_PER_PATCH,
                List.of(champion.get().wikiName() + "/Patch history"),
                json -> WikiPatchNotes.parseChampionHistory(pageContent(json)), parsed -> true);
    }

    /** URL einer gebündelten Seitenabfrage (Titel URL-kodiert, getrennt durch {@code %7C}). */
    public String queryUrl(List<String> titles) {
        return apiUrl + QUERY + joinTitles(titles);
    }

    /** URL der Abfrage der aktuellen Revisionsnummern (ohne Inhalt). */
    String infoUrl(List<String> titles) {
        return apiUrl + INFO_QUERY + joinTitles(titles);
    }

    private static String joinTitles(List<String> titles) {
        return titles.stream().map(Text::urlEncode).collect(Collectors.joining("%7C"));
    }

    /** Seitentitel {@code Template:Data_<Wiki-Name>/<Fähigkeit>}. */
    public static String abilityPageTitle(String wikiName, String skillName) {
        return "Template:Data_" + wikiName + "/" + skillName;
    }

    // ---------------------------------------------------------------- Laden

    private record Request(AbilitySlot slot, String skillName, String title) {
    }

    /**
     * Geparste Ability-Antwort.
     *
     * @param complete {@code false}, wenn die Antwort nicht alle angefragten Titel enthält (z. B. Cache-Eintrag
     *                 von vor einer Umbenennung)
     */
    private record ParsedAbilities(List<WikiAbility> abilities, boolean complete) {
    }

    /**
     * Lädt einen Eintrag über {@link #load} und hält das Ergebnis im Speicher. Ein vollständiger Stand gilt dort,
     * solange die Cache-Datei frisch ist und dieselbe Änderungszeit hat wie beim Parsen; ein mangels Netz veralteter
     * Stand {@link #STALE_RETRY} lang. Unvollständige Stände (laut {@code complete}) werden nicht gemerkt und beim
     * nächsten Aufruf erneut versucht. Wer auf die Sperre wartet, während ein anderer lädt, übernimmt dessen Stand,
     * statt selbst abzurufen (auch bei {@code maxAge} 0).
     */
    @SuppressWarnings("unchecked")
    private <T> Loaded<T> memo(String key, Duration maxAge, List<String> titles,
                               IoFunction<String, T> parser, Predicate<T> complete) throws IOException {
        Memo<T> seen = (Memo<T>) memos.get(key);
        if (seen != null && valid(key, seen, maxAge)) {
            return seen.loaded();
        }
        ReentrantLock lock = keyLocks.computeIfAbsent(key, k -> new ReentrantLock());
        lock.lock();
        try {
            Memo<T> current = (Memo<T>) memos.get(key);
            if (current != null && (current != seen || valid(key, current, maxAge))) {
                return current.loaded();
            }
            Loaded<T> loaded = load(key, maxAge, titles, parser, complete);
            Optional<Instant> modified = cache.lastModified(FileCache.GLOBAL, key);
            if (modified.isPresent() && complete.test(loaded.value())) {
                memos.put(key, new Memo<>(loaded, modified.get(), Instant.now()));
            } else {
                memos.remove(key);
            }
            return loaded;
        } finally {
            lock.unlock();
        }
    }

    private boolean valid(String key, Memo<?> memo, Duration maxAge) throws IOException {
        if (!cache.lastModified(FileCache.GLOBAL, key).equals(Optional.of(memo.modified()))) {
            return false;
        }
        if (memo.loaded().stale()) {
            return !maxAge.isZero() && memo.loadedAt().plus(STALE_RETRY).isAfter(Instant.now());
        }
        return cache.isFresh(FileCache.GLOBAL, key, maxAge, notBefore.get());
    }

    /**
     * Lädt einen Eintrag aus dem Cache (frisch bis {@code maxAge}, danach netz-first mit Rückfall auf den veralteten
     * Eintrag) und parst ihn. Netzantworten werden vor dem Speichern geparst, damit eine unlesbare Antwort den
     * Cache nicht überschreibt. Ein frischer, aber unlesbarer Eintrag wird verworfen und neu geladen; ein frischer
     * Eintrag, der laut {@code complete} nicht mehr zur Anfrage passt, ebenfalls (ohne Netz bleibt er nutzbar).
     * Ein veralteter Eintrag wird zuerst per {@link #unchangedCache} geprüft: Hat sich keine seiner Seiten geändert,
     * gilt er wieder als frisch, ohne den Inhalt erneut herunterzuladen.
     */
    private <T> Loaded<T> load(String key, Duration maxAge, List<String> titles,
                               IoFunction<String, T> parser, Predicate<T> complete) throws IOException {
        FileCache.IoSupplier<String> fetch = () -> fetchPages(titles);
        List<T> fromNetwork = new ArrayList<>(1);
        FileCache.CacheResult r = cache.getFreshOrStale(FileCache.GLOBAL, key, maxAge, notBefore.get(), () -> {
            Optional<String> unchanged = unchangedCache(key, titles);
            if (unchanged.isPresent()) {
                try {
                    T value = parser.apply(unchanged.get());
                    if (complete.test(value)) {
                        fromNetwork.add(value);
                        return unchanged.get(); // wird neu geschrieben und ist damit wieder frisch
                    }
                } catch (IOException | RuntimeException e) {
                    // nicht lesbar oder unvollständig: wie bisher vollständig laden
                }
            }
            String content = fetch.get();
            fromNetwork.add(parser.apply(content));
            return content;
        });
        if (!r.fromCache() && !fromNetwork.isEmpty()) {
            return new Loaded<>(fromNetwork.get(0), false);
        }
        T cached;
        try {
            cached = parser.apply(r.content());
        } catch (IOException e) {
            if (r.stale()) {
                throw e;
            }
            return new Loaded<>(refresh(key, fetch, parser), false);
        }
        if (!r.stale() && !complete.test(cached)) {
            try {
                return new Loaded<>(refresh(key, fetch, parser), false);
            } catch (IOException e) {
                return new Loaded<>(cached, true);
            }
        }
        return new Loaded<>(cached, r.stale());
    }

    /** Lädt einen Eintrag ohne Cache neu und speichert ihn, wenn er lesbar ist. */
    private <T> T refresh(String key, FileCache.IoSupplier<String> fetch, IoFunction<String, T> parser)
            throws IOException {
        String content = fetch.get();
        T value = parser.apply(content);
        cache.writeText(FileCache.GLOBAL, key, content);
        return value;
    }

    // ---------------------------------------------------------------- Revisionen prüfen

    /**
     * Gespeicherte Antwort zu {@code key}, wenn sich laut Wiki keine ihrer Seiten seit dem Speichern geändert hat: eine
     * kleine Abfrage der Revisionsnummern ({@code prop=info}) statt des ganzen Inhalts (z. B. 444 KB Itemdaten). Leer,
     * wenn kein Eintrag da ist, er keine Revisionsnummern enthält (ältere Einträge), eine Seite neu, geändert oder
     * umgeleitet ist oder die Antwort nicht lesbar ist; dann wird wie bisher vollständig geladen.
     * Abgefragt werden die angefragten {@code titles}, nicht die gespeicherten Zielseiten: Nur so fällt eine geänderte
     * Weiterleitung auf.
     *
     * @throws IOException bei Netzfehlern (der Aufrufer fällt dann auf den veralteten Eintrag zurück)
     */
    private Optional<String> unchangedCache(String key, List<String> titles) throws IOException {
        Optional<String> cached = cache.readText(FileCache.GLOBAL, key);
        if (cached.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Long> stored = storedRevisions(cached.get());
        if (stored.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Long> current = new HashMap<>();
        for (List<String> chunk : chunks(titles)) {
            String json = http.getTextCompressed(infoUrl(chunk));
            Map<String, Long> part = currentRevisions(json);
            if (part.isEmpty()) {
                return Optional.empty();
            }
            current.putAll(part);
        }
        return current.equals(stored) ? cached : Optional.empty();
    }

    /** Revisionen eines gespeicherten Stands ({@code prop=revisions}). */
    private static Map<String, Long> storedRevisions(String json) {
        return revisions(json, true, page -> page.path("revisions").path(0).path("revid").asLong(-1));
    }

    /** Revisionen aus einer {@code prop=info}-Antwort. */
    private static Map<String, Long> currentRevisions(String json) {
        return revisions(json, false, page -> page.path("lastrevid").asLong(-1));
    }

    /**
     * Seitentitel → Revisionsnummer ({@link #MISSING} für fehlende Seiten); leer, wenn eine Nummer fehlt.
     *
     * @param rejectInvalid eine als {@code invalid} gemeldete Seite macht den ganzen Stand unbrauchbar
     * @param revision      Nummer einer vorhandenen Seite, negativ wenn unbrauchbar
     */
    private static Map<String, Long> revisions(String json, boolean rejectInvalid, ToLongFunction<JsonNode> revision) {
        Map<String, Long> out = new HashMap<>();
        try {
            for (JsonNode page : Json.MAPPER.readTree(json).path("query").path("pages")) {
                long number = page.path("missing").asBoolean(false) ? MISSING : revision.applyAsLong(page);
                String title = page.path("title").asText("");
                if (number < 0 || title.isEmpty() || rejectInvalid && page.path("invalid").asBoolean(false)) {
                    return Map.of();
                }
                out.put(title, number);
            }
        } catch (IOException e) {
            return Map.of();
        }
        return out;
    }

    /** Titel in Blöcken, die eine Abfrage annimmt. */
    private static List<List<String>> chunks(List<String> titles) {
        List<List<String>> chunks = new ArrayList<>();
        for (int i = 0; i < titles.size(); i += MAX_TITLES_PER_QUERY) {
            chunks.add(titles.subList(i, Math.min(titles.size(), i + MAX_TITLES_PER_QUERY)));
        }
        return chunks;
    }

    // ---------------------------------------------------------------- Fähigkeiten

    private static List<Request> requests(WikiChampionData champion) {
        List<Request> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (AbilitySlot slot : AbilitySlot.values()) {
            for (String skill : champion.skillNames(slot)) {
                String title = abilityPageTitle(champion.wikiName(), skill);
                if (seen.add(title)) {
                    out.add(new Request(slot, skill, title));
                }
            }
        }
        return out;
    }

    /**
     * Holt alle Titel (gzip, in Blöcken zu max. 50); mehrere Blöcke werden zu einer Antwort zusammengefasst, ein
     * einzelner bleibt unverändert.
     */
    private String fetchPages(List<String> titles) throws IOException {
        if (titles.size() <= MAX_TITLES_PER_QUERY) {
            return http.getTextCompressed(queryUrl(titles));
        }
        ObjectNode merged = Json.MAPPER.createObjectNode();
        ObjectNode query = merged.putObject("query");
        ArrayNode normalized = query.putArray("normalized");
        ArrayNode redirects = query.putArray("redirects");
        ArrayNode pages = query.putArray("pages");
        for (List<String> chunk : chunks(titles)) {
            JsonNode q = queryNode(http.getTextCompressed(queryUrl(chunk)));
            q.path("normalized").forEach(normalized::add);
            q.path("redirects").forEach(redirects::add);
            q.path("pages").forEach(pages::add);
        }
        return Json.MAPPER.writeValueAsString(merged);
    }

    /** Wikitext einer einzelnen Seite (Begleiter, Jungle-Begleiter); leer, wenn es sie nicht gibt. */
    public String pageText(String title) throws IOException {
        return memo("wiki/pages/" + title.replaceAll("[^A-Za-z0-9]+", "_") + ".json", MAX_AGE, List.of(title),
                this::pageContent, text -> !text.isEmpty()).value();
    }

    private ParsedAbilities parseAbilities(WikiChampionData champion, List<Request> requests, String json)
            throws IOException {
        JsonNode query = queryNode(json);
        Map<String, String> normalized = titleMap(query.path("normalized"));
        Map<String, String> redirects = titleMap(query.path("redirects"));
        Map<String, JsonNode> pagesByTitle = new HashMap<>();
        for (JsonNode page : query.path("pages")) {
            pagesByTitle.put(page.path("title").asText(""), page);
        }

        Map<String, WikiAbility> byFinalTitle = new LinkedHashMap<>();
        boolean complete = true;
        for (Request req : requests) {
            String title = normalized.getOrDefault(req.title(), req.title().replace('_', ' '));
            title = redirects.getOrDefault(title, title);
            if (byFinalTitle.containsKey(title)) {
                continue;
            }
            JsonNode page = pagesByTitle.get(title);
            if (page == null) {
                complete = false; // Titel wurde nie abgefragt (z. B. umbenannte Fähigkeit)
                continue;
            }
            if (page.path("missing").asBoolean(false) || page.path("invalid").asBoolean(false)) {
                continue;
            }
            String content = revisionContent(page).asText("");
            if (content.isBlank() || content.stripLeading().regionMatches(true, 0, "#REDIRECT", 0, 9)) {
                continue;
            }
            try {
                byFinalTitle.put(title, WikiAbilityParser.parse(content, champion.wikiName(), req.slot(),
                        req.skillName()));
            } catch (RuntimeException e) {
                // Eine nicht lesbare Seite soll die übrigen Fähigkeiten nicht verhindern.
                LOG.log(System.Logger.Level.WARNING, "Wiki-Seite einer Fähigkeit nicht lesbar", e);
            }
        }
        List<WikiAbility> result = new ArrayList<>(byFinalTitle.values());
        // stabil nach Slot sortieren (Formen innerhalb eines Slots bleiben in Modul-Reihenfolge)
        result.sort((a, b) -> Integer.compare(a.slot().ordinal(), b.slot().ordinal()));
        return new ParsedAbilities(List.copyOf(result), complete);
    }

    private static Map<String, String> titleMap(JsonNode array) {
        Map<String, String> out = new HashMap<>();
        for (JsonNode n : array) {
            out.put(n.path("from").asText(""), n.path("to").asText(""));
        }
        return out;
    }

    // ---------------------------------------------------------------- Antworten lesen

    /** {@code query}-Knoten einer API-Antwort; IOException bei Fehlerantworten. */
    private JsonNode queryNode(String json) throws IOException {
        JsonNode root;
        try {
            root = Json.MAPPER.readTree(json);
        } catch (IOException e) {
            throw new IOException("Ungültige Wiki-Antwort (kein JSON): " + e.getMessage(), e);
        }
        if (root.has("error")) {
            throw new IOException("Wiki-API-Fehler: " + root.path("error").path("info").asText(
                    root.path("error").toString()));
        }
        JsonNode query = root.path("query");
        if (!query.path("pages").isArray()) {
            throw new IOException("Ungültige Wiki-Antwort: 'query.pages' fehlt");
        }
        return query;
    }

    private static JsonNode revisionContent(JsonNode page) {
        return page.path("revisions").path(0).path("slots").path("main").path("content");
    }

    private Map<Integer, WikiItems.Entry> parseItemModule(String json) throws IOException {
        return nonEmptyModule(json, ITEM_DATA_TITLE, lua -> {
            Map<Integer, WikiItems.Entry> items = WikiItems.parseModule(lua);
            WikiValues.readItems(lua);
            return items;
        }, "Itemdaten");
    }

    /**
     * Liest ein Lua-Datenmodul; ein leeres oder nicht lesbares Modul ist ein Fehler, damit es den Cache nicht ersetzt.
     *
     * @param label z. B. „Itemdaten“ für die Meldung
     */
    private <K, V> Map<K, V> nonEmptyModule(String json, String title, Function<String, Map<K, V>> parse, String label)
            throws IOException {
        String lua = moduleContent(json, title);
        Map<K, V> parsed;
        try {
            parsed = parse.apply(lua);
        } catch (IllegalArgumentException e) {
            throw new IOException("Wiki-" + label + " sind nicht lesbar: " + e.getMessage(), e);
        }
        if (parsed.isEmpty()) {
            throw new IOException("Wiki-" + label + " enthalten keine Einträge");
        }
        return Collections.unmodifiableMap(parsed);
    }

    /** Inhalt der (einzigen) Seite einer Antwort; IOException, wenn sie fehlt oder leer ist. */
    private String moduleContent(String json, String title) throws IOException {
        String content = pageContent(json);
        if (content.isBlank()) {
            throw new IOException("Wiki-Seite " + title + " fehlt oder ist leer");
        }
        return content;
    }

    /** Inhalt der (einzigen) Seite einer Antwort; leer, wenn die Seite fehlt. */
    private String pageContent(String json) throws IOException {
        for (JsonNode page : queryNode(json).path("pages")) {
            JsonNode content = revisionContent(page);
            if (content.isTextual()) {
                return content.asText();
            }
        }
        return "";
    }
}
