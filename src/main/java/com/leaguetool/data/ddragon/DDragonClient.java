package com.leaguetool.data.ddragon;

import com.leaguetool.util.IoFunction;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.model.Champion;
import com.leaguetool.model.ChampionDetail;
import com.leaguetool.model.Item;
import com.leaguetool.model.RuneTree;
import com.leaguetool.model.SummonerSpell;
import com.leaguetool.util.Patches;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Client für Riots Data Dragon (statische Spieldaten). Patch-Dateien sind unveränderlich und werden
 * cache-first geladen; {@code versions.json} wird netz-first mit Cache-Fallback geladen.
 */
public final class DDragonClient {

    private static final System.Logger LOG = System.getLogger(DDragonClient.class.getName());

    public static final String BASE_URL = "https://ddragon.leagueoflegends.com";

    private static final Duration VERSIONS_MAX_AGE = Duration.ofHours(6);
    private static final String VERSIONS_KEY = "ddragon/versions.json";
    private static final String CHAMPIONS = "champion.json";
    private static final String ITEMS = "item.json";
    private static final String RUNES = "runesReforged.json";
    private static final String SPELLS = "summoner.json";
    /** Übersichtsdaten, die ein Patch für den Start braucht. */
    private static final List<String> OVERVIEW_FILES = List.of(CHAMPIONS, ITEMS, RUNES, SPELLS);

    private final HttpFetcher http;
    private final FileCache cache;
    private final String locale;
    private final String baseUrl;
    private final DDragonParser parser = new DDragonParser();

    private volatile boolean versionsFromStaleCache;

    public DDragonClient(HttpFetcher http, FileCache cache, String locale) {
        this(http, cache, locale, BASE_URL);
    }

    /** Konstruktor mit abweichender Basis-URL (Tests). */
    public DDragonClient(HttpFetcher http, FileCache cache, String locale, String baseUrl) {
        if (locale == null || !locale.matches("[a-z]{2}_[A-Z]{2}")) {
            throw new IllegalArgumentException("Ungültige Data-Dragon-Sprache: " + locale);
        }
        this.http = http;
        this.cache = cache;
        this.locale = locale;
        this.baseUrl = baseUrl;
    }

    /**
     * @param checkNow {@code true} fragt versions.json sofort neu ab (beim Programmstart, damit ein neuer Patch beim
     *                 ersten Start erkannt wird); ohne Netz gilt der Cache
     */
    public List<String> versions(boolean checkNow) throws IOException {
        Duration maxAge = checkNow ? Duration.ZERO : VERSIONS_MAX_AGE;
        FileCache.CacheResult r = cache.getFreshOrStale(FileCache.GLOBAL, VERSIONS_KEY, maxAge, () -> {
            String text = http.getTextCompressed(baseUrl + "/api/versions.json");
            regularVersions(text); // validieren, bevor gecacht wird
            return text;
        });
        versionsFromStaleCache = r.stale();
        try {
            return regularVersions(r.content());
        } catch (IOException e) {
            cache.delete(FileCache.GLOBAL, VERSIONS_KEY);
            throw e;
        }
    }

    private List<String> regularVersions(String json) throws IOException {
        List<String> versions = parser.parseVersions(json).stream().filter(Patches::isRegularVersion).toList();
        if (versions.isEmpty()) {
            throw new IOException("versions.json enthält keine gültigen Versionen");
        }
        return versions;
    }

    /**
     * Aktueller Patch = erste Version in versions.json. Ohne Netz und ohne gecachte versions.json wird
     * der neueste Patch-Ordner im Cache verwendet.
     */
    public String latestPatch() throws IOException {
        return latestPatch(false);
    }

    /** Wie {@link #latestPatch()}; {@code checkNow} siehe {@link #versions(boolean)}. */
    public String latestPatch(boolean checkNow) throws IOException {
        try {
            return versions(checkNow).get(0);
        } catch (IOException e) {
            List<String> cached = cache.cachedPatches();
            if (!cached.isEmpty()) {
                versionsFromStaleCache = true;
                return cached.get(0);
            }
            throw e;
        }
    }

    /** {@code true}, wenn die letzte Versionsabfrage mangels Netz aus dem Cache kam. */
    public boolean isOffline() {
        return versionsFromStaleCache;
    }

    /** {@code true}, wenn die Übersichtsdaten (Champions, Items, Runen, Spells) dieses Patches lokal vorliegen. */
    public boolean isCached(String patch) {
        return OVERVIEW_FILES.stream().allMatch(f -> cache.contains(patch, dataKey(f)));
    }

    /** Patches, deren Übersichtsdaten vollständig im Cache liegen (neueste zuerst). */
    public List<String> cachedPatchesWithData() throws IOException {
        return cache.cachedPatches().stream().filter(this::isCached).toList();
    }

    public List<Champion> champions(String patch) throws IOException {
        return overviewFile(patch, CHAMPIONS, parser::parseChampions);
    }

    public ChampionDetail championDetail(String patch, String championId) throws IOException {
        Champion.requireValidId(championId);
        return patchFile(patch, "champion/" + championId + ".json", parser::parseChampionDetail);
    }

    public List<Item> items(String patch) throws IOException {
        return overviewFile(patch, ITEMS, parser::parseItems);
    }

    public List<RuneTree> runeTrees(String patch) throws IOException {
        return overviewFile(patch, RUNES, parser::parseRuneTrees);
    }

    public List<SummonerSpell> summonerSpells(String patch) throws IOException {
        return overviewFile(patch, SPELLS, parser::parseSummonerSpells);
    }

    /** Übersichtsdatei eines Patches; eine leere Liste gilt als unbrauchbar (wird weder gecacht noch verwendet). */
    private <T> List<T> overviewFile(String patch, String file, IoFunction<String, List<T>> parse) throws IOException {
        return patchFile(patch, file, json -> {
            List<T> list = parse.apply(json);
            if (list.isEmpty()) {
                throw new IOException(file + " enthält keine Daten");
            }
            return list;
        });
    }

    /**
     * Lädt eine Patch-Datei cache-first. Antworten werden erst nach erfolgreichem Parsen gecacht; ein
     * unbrauchbarer Cache-Eintrag (z. B. abgeschnitten) wird verworfen und neu geladen.
     */
    private <T> T patchFile(String patch, String file, IoFunction<String, T> parse) throws IOException {
        if (!Patches.isRegularVersion(patch)) {
            throw new IllegalArgumentException("Ungültige Patch-Version: " + patch);
        }
        String key = dataKey(file);
        Optional<String> cached = cache.readText(patch, key);
        if (cached.isPresent()) {
            try {
                return parse.apply(cached.get());
            } catch (IOException | RuntimeException corrupt) {
                LOG.log(System.Logger.Level.WARNING,
                        "Beschädigter Data-Dragon-Eintrag verworfen, Patch " + patch, corrupt);
                cache.delete(patch, key);
            }
        }
        String fresh = http.getTextCompressed(baseUrl + "/cdn/" + patch + "/data/" + locale + "/" + file);
        T result = parse.apply(fresh);
        cache.writeText(patch, key, fresh);
        return result;
    }

    private String dataKey(String file) {
        return "data/" + locale + "/" + file;
    }
}
