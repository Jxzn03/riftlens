package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.lcu.LcuLocator;
import com.leaguetool.data.riot.Platform;
import com.leaguetool.log.AppLog;
import com.leaguetool.util.AtomicFiles;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Einstellungen ({@code settings}) und Zustand der Oberfläche ({@code ui-state}). */
final class SettingsEndpoint {

    private static final List<String> LOCALES = List.of("en_US", "de_DE", "en_GB", "fr_FR", "es_ES", "it_IT", "pl_PL");
    private static final int MAX_UI_STATE = 64 * 1024;

    private final WebContext ctx;

    SettingsEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    /** Liest bewusst von der Platte, damit auch von Hand geänderte Einstellungen angezeigt werden. */
    Object settings() throws IOException {
        AppSettings s = AppSettings.load(ctx.settings().home());
        return Json.obj(
                "locale", s.locale(), "locales", LOCALES,
                "offline", s.offline(), "wikiEnabled", s.wikiEnabled(),
                "lolalyticsEnabled", s.lolalyticsEnabled(),
                "opggEnabled", s.opggEnabled(),
                "riotEnabled", s.riotEnabled(),
                // Der Key selbst verlässt das Backend nie.
                "hasStoredKey", !s.storedRiotApiKey().isBlank(), "riotReady", s.riotEnabled() && s.riotApiKey().isPresent(),
                "envKeyName", AppSettings.ENV_RIOT_KEY,
                "platform", Platform.orDefault(s.platform()).id(),
                "platforms", Arrays.stream(Platform.values()).map(Platform::id).toList(),
                "lcuFolder", s.lcuFolder(),
                "draftArchiveLimit", s.draftArchiveLimit(), "draftArchiveLimits", AppSettings.DRAFT_ARCHIVE.allowed(),
                "draftArchiveDefault", AppSettings.DRAFT_ARCHIVE.fallback(),
                "fearlessSeriesLimit", s.fearlessSeriesLimit(), "fearlessSeriesLimits", AppSettings.FEARLESS_SERIES.allowed(),
                "fearlessSeriesDefault", AppSettings.FEARLESS_SERIES.fallback(),
                "updateCheck", s.updateCheckEnabled(), "updatePrerelease", s.updatePrereleaseEnabled(),
                "lcuDetected", ctx.lcuLocator().detectedInstallFolder().map(Path::toString).orElse(null),
                "file", s.file().toString(),
                "logFolder", AppLog.folder().map(Path::toString).orElse(null));
    }

    Object save(byte[] body) throws IOException {
        JsonNode n = Input.jsonObject(body);
        AppSettings s = ctx.settings();
        // Erst prüfen, dann ändern: Ein abgelehnter Ordner darf keine anderen Einstellungen verstellen.
        String lcuFolder = lcuFolder(n.get("lcuFolder"));
        // Nur diese Werte fließen ins Laden ein (Data-Dragon-Sprache, Offline-Patch, Wiki-Abgleich); alle übrigen
        // liest der Server erst je Anfrage.
        String oldLocale = s.locale();
        boolean oldOffline = s.offline();
        boolean oldWiki = s.wikiEnabled();
        String locale = n.path("locale").asText("");
        if (locale.matches("[a-z]{2}_[A-Z]{2}")) {
            s.setLocale(locale);
        }
        s.setOffline(n.path("offline").asBoolean());
        s.setWikiEnabled(n.path("wikiEnabled").asBoolean());
        s.setLolalyticsEnabled(n.path("lolalyticsEnabled").asBoolean());
        if (n.path("opggEnabled").isBoolean()) {
            s.setOpggEnabled(n.path("opggEnabled").asBoolean());
        }
        s.setRiotEnabled(n.path("riotEnabled").asBoolean());
        // Fehlendes Feld: Key unverändert lassen (aktuellen Stand von der Platte übernehmen).
        JsonNode key = n.get("riotApiKey");
        if (key != null && !key.isNull()) {
            s.setStoredRiotApiKey(key.asText());
        } else {
            s.setStoredRiotApiKey(AppSettings.load(s.home()).storedRiotApiKey());
        }
        Platform.fromId(n.path("platform").asText("")).ifPresent(p -> s.setPlatform(p.id()));
        if (n.path("draftArchiveLimit").isInt()) {
            s.setDraftArchiveLimit(n.path("draftArchiveLimit").asInt());
        }
        if (n.path("fearlessSeriesLimit").isInt()) {
            s.setFearlessSeriesLimit(n.path("fearlessSeriesLimit").asInt());
        }
        if (lcuFolder != null) {
            s.setLcuFolder(lcuFolder);
        }
        if (n.path("updateCheck").isBoolean()) {
            s.setUpdateCheckEnabled(n.path("updateCheck").asBoolean());
        }
        boolean channelChanged = n.path("updatePrerelease").isBoolean()
                && n.path("updatePrerelease").asBoolean() != s.updatePrereleaseEnabled();
        if (channelChanged) {
            s.setUpdatePrereleaseEnabled(n.path("updatePrerelease").asBoolean());
        }
        s.save();
        ctx.updates().settingsChanged();
        if (channelChanged && !s.offline()) {
            ctx.updates().check(); // Ergebnis des anderen Kanals (stabil bzw. Pre-Release) sofort ersetzen
        }
        if (!oldLocale.equals(s.locale()) || oldOffline != s.offline() || oldWiki != s.wikiEnabled()) {
            ctx.rebuildServices();
            ctx.reload();
        }
        return settings();
    }

    /**
     * League-Ordner für den Client-Abgleich: {@code null} bei fehlendem Feld (unverändert), leer = automatisch suchen.
     *
     * @throws ApiException wenn im angegebenen Ordner kein Client liegt
     */
    private static String lcuFolder(JsonNode field) {
        if (field == null || field.isNull()) {
            return null;
        }
        String input = field.asText("").trim();
        if (input.isEmpty()) {
            return "";
        }
        Path folder = LcuLocator.normalize(input)
                .orElseThrow(() -> new ApiException(400, "Ungültiger Pfad für den League-Ordner"));
        if (!LcuLocator.isInstallFolder(folder)) {
            throw new ApiException(400, "Im Ordner " + folder + " liegt kein LeagueClient.exe");
        }
        return folder.toString();
    }

    private Path uiStateFile() {
        return ctx.settings().uiStateFile();
    }

    byte[] readUiState() throws IOException {
        Path file = uiStateFile();
        return Files.isRegularFile(file) ? Files.readAllBytes(file) : "{}".getBytes(StandardCharsets.UTF_8);
    }

    Object writeUiState(byte[] body) throws IOException {
        if (body.length > MAX_UI_STATE) {
            throw new ApiException(413, "Zustand zu groß");
        }
        Input.jsonObject(body);
        AtomicFiles.write(uiStateFile(), body);
        return Map.of("ok", true);
    }
}
