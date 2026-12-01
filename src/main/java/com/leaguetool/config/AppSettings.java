package com.leaguetool.config;

import com.leaguetool.util.AtomicFiles;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

/**
 * Persistente Einstellungen des Tools ({@code <home>/settings.properties}).
 *
 * <p>Das Home-Verzeichnis ist standardmäßig {@code ~/.leaguetool}; überschreibbar per System-Property
 * {@code -Dleaguetool.home=...} oder Umgebungsvariable {@code LEAGUETOOL_HOME}. Der Riot-API-Key wird
 * nur hier oder in der Umgebungsvariable {@value #ENV_RIOT_KEY} gehalten, niemals im Repository.
 */
public final class AppSettings {

    public static final String ENV_RIOT_KEY = "RIOT_API_KEY";
    public static final String FILE_NAME = "settings.properties";
    /** Wählbare Größen des Draft-Archivs. */
    public static final List<Integer> DRAFT_ARCHIVE_LIMITS = List.of(10, 25, 50, 100, 250, 500, 1000);
    /** Standardgröße des Draft-Archivs ohne gespeicherte Einstellung oder bei unbekanntem Wert. */
    public static final int DRAFT_ARCHIVE_DEFAULT = 100;
    /**
     * Wählbare Zahl beendeter Fearless-Serien. Eigene Grenze, weil jede Fearless-Aktion den ganzen Serienstand überträgt
     * (eine Serie wiegt 3 bis 11 KB); die Games bleiben zusätzlich als Drafts im Archiv.
     */
    public static final List<Integer> FEARLESS_SERIES_LIMITS = List.of(10, 25, 50, 100);
    /** Standardzahl beendeter Fearless-Serien. */
    public static final int FEARLESS_SERIES_DEFAULT = 50;

    private static final String KEY_LOCALE = "ddragon.locale";
    private static final String KEY_OFFLINE = "offline";
    private static final String KEY_WIKI = "wiki.enabled";
    private static final String KEY_LOLALYTICS = "lolalytics.enabled";
    private static final String KEY_LCU_SYNC = "lcu.sync";
    private static final String KEY_LCU_FOLDER = "lcu.folder";
    private static final String KEY_UPDATE_CHECK = "update.check";
    private static final String KEY_UPDATE_PRERELEASE = "update.prerelease";
    private static final String KEY_NOTES_SEEN = "notes.seen";
    private static final String KEY_ARCHIVE_LIMIT = "draft.archive.limit";
    private static final String KEY_FEARLESS_LIMIT = "fearless.series.limit";
    private static final String KEY_RIOT = "riot.enabled";
    private static final String KEY_RIOT_API_KEY = "riot.apiKey";
    private static final String KEY_PLATFORM = "riot.platform";
    /** Präfix der eigenen Konten ({@code riot.own.<n>.*}, ohne Nummer der alte Einzeleintrag). */
    private static final String KEY_OWN = "riot.own.";

    private static final String UI_DIR = "modern-ui";
    private static final String UI_STATE_FILE = "ui-state.json";
    private static final String BROWSER_PROFILE_DIR = "browser-profile";
    private static final String DRAFT_ARCHIVE_FILE = "draft-archive.json";
    private static final String FEARLESS_FILE = "fearless-series.json";

    private final Path home;
    private final Properties props = new Properties();
    /** Gab es die Einstellungsdatei schon beim Start (bestehende Installation statt Erststart)? */
    private boolean existedOnLoad;

    private AppSettings(Path home) {
        this.home = home;
    }

    /** Standard-Home-Verzeichnis (siehe Klassenkommentar). */
    public static Path defaultHome() {
        String prop = System.getProperty("leaguetool.home");
        if (prop != null && !prop.isBlank()) {
            return Path.of(prop);
        }
        String env = System.getenv("LEAGUETOOL_HOME");
        if (env != null && !env.isBlank()) {
            return Path.of(env);
        }
        return Path.of(System.getProperty("user.home"), ".leaguetool");
    }

    /**
     * Lädt die Einstellungen; fehlt die Datei, gelten die Standardwerte. Eine inhaltlich kaputte Datei (z. B. eine
     * unvollständige Unicode-Escape-Folge nach Handbearbeitung) verhindert den Start nicht: Sie wird als
     * {@code settings.properties.bad} beiseitegelegt, es gelten die Standardwerte.
     */
    public static AppSettings load(Path home) throws IOException {
        AppSettings settings = new AppSettings(home);
        Path file = settings.file();
        if (Files.isRegularFile(file)) {
            settings.existedOnLoad = true;
            try (InputStream in = Files.newInputStream(file)) {
                settings.props.load(in);
            } catch (IllegalArgumentException e) {
                settings.props.clear();
                settings.setAsideBroken(file);
            }
        }
        return settings;
    }

    /** Legt die kaputte Einstellungsdatei als {@code .bad} beiseite, damit das nächste Speichern sie nicht überschreibt. */
    private void setAsideBroken(Path file) {
        try {
            Files.move(file, file.resolveSibling(file.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
            System.err.println("RiftLens: " + file + " war nicht lesbar und liegt jetzt als " + file.getFileName()
                    + ".bad daneben; es gelten die Standardwerte.");
        } catch (IOException e) {
            System.err.println("RiftLens: " + file + " ist nicht lesbar und konnte nicht gesichert werden: " + e.getMessage());
        }
    }

    /** Speichert atomar (temporäre Datei + Move). */
    public synchronized void save() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        props.store(out, "RiftLens");
        AtomicFiles.write(file(), out.toByteArray());
    }

    public Path home() {
        return home;
    }

    private boolean bool(String key, boolean defaultValue) {
        return Boolean.parseBoolean(props.getProperty(key, Boolean.toString(defaultValue)));
    }

    private void put(String key, boolean value) {
        props.setProperty(key, Boolean.toString(value));
    }

    public Path file() {
        return home.resolve(FILE_NAME);
    }

    /** Wurzel des Datei-Caches (Data Dragon, Wiki, Bilder). */
    public Path cacheDir() {
        return home.resolve("cache");
    }

    /** Ordner der Oberfläche (Zustand und Browser-Profil des App-Fensters). */
    public Path uiDir() {
        return home.resolve(UI_DIR);
    }

    /** Oberflächen-Zustand ({@code ui-state.json}), Fenstergröße und Einstellungen der Oberfläche. */
    public Path uiStateFile() {
        return uiDir().resolve(UI_STATE_FILE);
    }

    /** Eigenes Browser-Profil des App-Fensters (getrennt vom normalen Browser). */
    public Path browserProfileDir() {
        return uiDir().resolve(BROWSER_PROFILE_DIR);
    }

    /** Draft-Archiv (nur lokal). */
    public Path draftArchiveFile() {
        return home.resolve(DRAFT_ARCHIVE_FILE);
    }

    /** Fearless-Serien (nur lokal). */
    public Path fearlessFile() {
        return home.resolve(FEARLESS_FILE);
    }

    /** Data-Dragon-Sprache, z. B. {@code en_US} oder {@code de_DE}. */
    public synchronized String locale() {
        return props.getProperty(KEY_LOCALE, "en_US");
    }

    public synchronized void setLocale(String locale) {
        props.setProperty(KEY_LOCALE, locale);
    }

    /** Offline-Modus: keine Netzwerkzugriffe, nur Cache. */
    public synchronized boolean offline() {
        return bool(KEY_OFFLINE, false);
    }

    public synchronized void setOffline(boolean offline) {
        put(KEY_OFFLINE, offline);
    }

    /** Zusatzdaten aus dem LoL-Wiki laden. */
    public synchronized boolean wikiEnabled() {
        return bool(KEY_WIKI, true);
    }

    public synchronized void setWikiEnabled(boolean enabled) {
        put(KEY_WIKI, enabled);
    }

    /** Winrates/Pickrates von Lolalytics anzeigen (öffentliche Tierliste, gecacht). */
    public synchronized boolean lolalyticsEnabled() {
        return bool(KEY_LOLALYTICS, true);
    }

    public synchronized void setLolalyticsEnabled(boolean enabled) {
        put(KEY_LOLALYTICS, enabled);
    }

    /** Schalter „Mit League-Client abgleichen“ im Draft-Tab, bleibt über Neustarts erhalten. Standard: aus. */
    public synchronized boolean lcuSyncEnabled() {
        return bool(KEY_LCU_SYNC, false);
    }

    public synchronized void setLcuSyncEnabled(boolean enabled) {
        put(KEY_LCU_SYNC, enabled);
    }

    /** Beim Programmstart auf GitHub nach einer neuen RiftLens-Version suchen. Standard: an. */
    public synchronized boolean updateCheckEnabled() {
        return bool(KEY_UPDATE_CHECK, true);
    }

    public synchronized void setUpdateCheckEnabled(boolean enabled) {
        put(KEY_UPDATE_CHECK, enabled);
    }

    /** Ob es die Einstellungsdatei beim Start schon gab; ohne sie ist es der erste Start dieser Installation. */
    public boolean existedOnLoad() {
        return existedOnLoad;
    }

    /** Zuletzt gezeigte Versionshinweise (Programmversion); leer, solange noch keine gezeigt wurden. */
    public synchronized String releaseNotesSeen() {
        return props.getProperty(KEY_NOTES_SEEN, "");
    }

    public synchronized void setReleaseNotesSeen(String version) {
        props.setProperty(KEY_NOTES_SEEN, version);
    }

    /**
     * Update-Suche berücksichtigt auch Pre-Releases (Testversionen). Schalter in den Einstellungen
     * ({@code update.prerelease}). Standard: aus, nur stabile Releases.
     */
    public synchronized boolean updatePrereleaseEnabled() {
        return bool(KEY_UPDATE_PRERELEASE, false);
    }

    public synchronized void setUpdatePrereleaseEnabled(boolean enabled) {
        put(KEY_UPDATE_PRERELEASE, enabled);
    }

    /** Wie viele vollständige Drafts das Archiv behält (10, 25, 50, 100, 250, 500 oder 1000; Standard 100). */
    public synchronized int draftArchiveLimit() {
        try {
            return draftArchiveLimit(Integer.parseInt(props.getProperty(KEY_ARCHIVE_LIMIT, "")));
        } catch (NumberFormatException e) {
            return DRAFT_ARCHIVE_DEFAULT;
        }
    }

    public synchronized void setDraftArchiveLimit(int limit) {
        props.setProperty(KEY_ARCHIVE_LIMIT, Integer.toString(draftArchiveLimit(limit)));
    }

    /** Erlaubte Archivgröße; unbekannte Werte ergeben den Standard ({@link #DRAFT_ARCHIVE_DEFAULT}). */
    public static int draftArchiveLimit(int requested) {
        return DRAFT_ARCHIVE_LIMITS.contains(requested) ? requested : DRAFT_ARCHIVE_DEFAULT;
    }

    /** Wie viele beendete Fearless-Serien behalten werden (10, 25, 50 oder 100; Standard 50). */
    public synchronized int fearlessSeriesLimit() {
        try {
            return fearlessSeriesLimit(Integer.parseInt(props.getProperty(KEY_FEARLESS_LIMIT, "")));
        } catch (NumberFormatException e) {
            return FEARLESS_SERIES_DEFAULT;
        }
    }

    public synchronized void setFearlessSeriesLimit(int limit) {
        props.setProperty(KEY_FEARLESS_LIMIT, Integer.toString(fearlessSeriesLimit(limit)));
    }

    /** Erlaubte Zahl beendeter Serien; unbekannte Werte ergeben den Standard ({@link #FEARLESS_SERIES_DEFAULT}). */
    public static int fearlessSeriesLimit(int requested) {
        return FEARLESS_SERIES_LIMITS.contains(requested) ? requested : FEARLESS_SERIES_DEFAULT;
    }

    /** Von Hand gewählter League-Ordner für den Client-Abgleich; leer = automatisch suchen. */
    public synchronized String lcuFolder() {
        return props.getProperty(KEY_LCU_FOLDER, "");
    }

    public synchronized void setLcuFolder(String folder) {
        props.setProperty(KEY_LCU_FOLDER, folder == null ? "" : folder.trim());
    }

    /** Riot-API (Summoner-Tab, Verifizierung) verwenden. */
    public synchronized boolean riotEnabled() {
        return bool(KEY_RIOT, false);
    }

    public synchronized void setRiotEnabled(boolean enabled) {
        put(KEY_RIOT, enabled);
    }

    /** Plattform-Routing-Wert, z. B. {@code euw1}. */
    public synchronized String platform() {
        return props.getProperty(KEY_PLATFORM, "euw1");
    }

    public synchronized void setPlatform(String platform) {
        props.setProperty(KEY_PLATFORM, platform);
    }

    /** Höchstzahl eigener Konten (Haupt- und Zweitkonten). */
    public static final int MAX_OWN_ACCOUNTS = 10;

    /**
     * Eigene Konten (Summoner-Tab „Mein Konto“, eigene Matchups im Draft) in der gespeicherten Reihenfolge: Riot-ID
     * {@code Name#TAG}, Plattform und PUUID. Gespeichert als {@code riot.own.<n>.*}; der frühere Einzeleintrag
     * {@code riot.own.riotId} wird als erstes Konto gelesen. Nur lokal, nie aus dem League-Client gelesen.
     */
    public synchronized List<OwnAccount> ownAccounts() {
        List<OwnAccount> accounts = new ArrayList<>();
        ownAccount(KEY_OWN).ifPresent(accounts::add);
        for (int i = 1; i <= MAX_OWN_ACCOUNTS; i++) {
            ownAccount(KEY_OWN + i + ".").filter(a -> !accounts.contains(a)).ifPresent(accounts::add);
        }
        return List.copyOf(accounts.subList(0, Math.min(MAX_OWN_ACCOUNTS, accounts.size())));
    }

    private Optional<OwnAccount> ownAccount(String prefix) {
        String riotId = props.getProperty(prefix + "riotId", "");
        String puuid = props.getProperty(prefix + "puuid", "");
        if (riotId.isBlank() || puuid.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new OwnAccount(riotId, props.getProperty(prefix + "platform", platform()), puuid));
    }

    /** Ersetzt alle eigenen Konten (höchstens {@link #MAX_OWN_ACCOUNTS}); räumt den früheren Einzeleintrag mit ab. */
    public synchronized void setOwnAccounts(List<OwnAccount> accounts) {
        for (String field : List.of("riotId", "platform", "puuid")) {
            props.remove(KEY_OWN + field);
            for (int i = 1; i <= MAX_OWN_ACCOUNTS; i++) {
                props.remove(KEY_OWN + i + "." + field);
            }
        }
        for (int i = 0; i < Math.min(MAX_OWN_ACCOUNTS, accounts.size()); i++) {
            OwnAccount a = accounts.get(i);
            String prefix = KEY_OWN + (i + 1) + ".";
            props.setProperty(prefix + "riotId", a.riotId());
            props.setProperty(prefix + "platform", a.platform());
            props.setProperty(prefix + "puuid", a.puuid());
        }
    }

    /** Eigenes Konto; {@code platform} wie {@link #platform()}, z. B. {@code euw1}. */
    public record OwnAccount(String riotId, String platform, String puuid) {
    }

    /** In den Einstellungen gespeicherter Key (kann leer sein). */
    public synchronized String storedRiotApiKey() {
        return props.getProperty(KEY_RIOT_API_KEY, "");
    }

    public synchronized void setStoredRiotApiKey(String key) {
        if (key == null || key.isBlank()) {
            props.remove(KEY_RIOT_API_KEY);
        } else {
            props.setProperty(KEY_RIOT_API_KEY, key.trim());
        }
    }

    /** Effektiver Riot-API-Key: Einstellungen, sonst Umgebungsvariable {@value #ENV_RIOT_KEY}. */
    public Optional<String> riotApiKey() {
        String stored = storedRiotApiKey();
        if (!stored.isBlank()) {
            return Optional.of(stored);
        }
        String env = System.getenv(ENV_RIOT_KEY);
        return env == null || env.isBlank() ? Optional.empty() : Optional.of(env.trim());
    }
}
