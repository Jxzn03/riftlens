package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.clears.JungleClears;
import com.leaguetool.data.riot.RiotVerifier;
import com.leaguetool.data.riot.VerificationReport;
import com.leaguetool.draft.DraftArchive;
import com.leaguetool.draft.FearlessArchive;
import com.leaguetool.draft.FearlessStore;
import com.leaguetool.util.Errors;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/** Verteilt die JSON-Endpunkte unter {@code /api} auf die Endpunkt-Klassen. */
final class ApiRoutes {

    private static final System.Logger LOG = System.getLogger(ApiRoutes.class.getName());

    private final WebContext ctx;
    private final ChampionEndpoint champions;
    private final BattleEndpoint battle;
    private final PatchNotesEndpoint patchNotes;
    private final StatsEndpoint stats;
    private final DraftEndpoint draft;
    private final LaneEndpoint lane;
    private final DraftArchiveEndpoint archive;
    private final FearlessEndpoint fearless;
    private final SummonerEndpoint summoner;
    private final PoolEndpoint pool;
    private final SettingsEndpoint settings;
    private final UpdateEndpoint updates;
    private final ClientErrorEndpoint clientErrors = new ClientErrorEndpoint(Clock.systemUTC());
    private final LogFolderEndpoint logs;

    ApiRoutes(WebContext ctx) {
        this.ctx = ctx;
        this.patchNotes = new PatchNotesEndpoint(ctx);
        this.champions = new ChampionEndpoint(ctx, patchNotes);
        this.battle = new BattleEndpoint(ctx, champions);
        this.stats = new StatsEndpoint(ctx);
        this.draft = new DraftEndpoint(ctx);
        this.lane = new LaneEndpoint(ctx);
        // Eine Instanz für beide Endpunkte, sonst veraltet ihr Speicherstand.
        FearlessArchive drafts = new FearlessArchive(new FearlessStore(ctx.settings().fearlessFile()),
                new DraftArchive(ctx.settings().draftArchiveFile()));
        this.archive = new DraftArchiveEndpoint(ctx, drafts);
        this.fearless = new FearlessEndpoint(ctx, drafts);
        this.summoner = new SummonerEndpoint(ctx);
        this.pool = new PoolEndpoint(ctx);
        this.settings = new SettingsEndpoint(ctx);
        this.updates = new UpdateEndpoint(ctx);
        this.logs = new LogFolderEndpoint(ctx);
        ctx.onLcuState(state -> ctx.publish("lcu", ClientSyncEndpoint.json(state)));
    }

    /** Antwort eines Endpunkts: ein zu serialisierendes Objekt oder fertige JSON-Bytes. */
    Object handle(String method, List<String> path, Map<String, String> params, byte[] body) throws Exception {
        String route = method + " " + (path.isEmpty() ? "" : path.get(0));
        return switch (route) {
            case "GET bootstrap" -> bootstrap();
            case "POST reload" -> {
                ctx.reload();
                yield Map.of("ok", true);
            }
            case "GET settings" -> local(settings::settings);
            case "POST settings" -> local(() -> settings.save(body));
            case "GET ui-state" -> local(settings::readUiState);
            case "PUT ui-state" -> local(() -> settings.writeUiState(body));
            case "GET build" -> champions.buildTotals(params);
            case "POST verify" -> verify();
            case "GET summoner", "POST summoner" -> summoner.handle(method, path, params, body);
            case "GET stats" -> stats.handle(path, params);
            case "GET champions" -> champions.champion(path, params);
            case "POST battle" -> battle.handle(path, Input.jsonObject(body));
            case "GET items" -> champions.itemWiki(path);
            case "GET jungle-clears" -> jungleClears(path);
            case "GET patch-notes" -> patchNotes.notes(params);
            case "POST draft" -> draft(body);
            case "GET lane" -> lane.handle(path, params);
            case "POST pool" -> pool(body);
            case "GET draft-archive" -> local(archive::list);
            case "POST draft-archive" -> local(() -> path.size() == 1 ? archive.record(Input.jsonObject(body)) : archive.restore(path));
            case "DELETE draft-archive" -> local(() -> archive.delete(path));
            case "PUT draft-archive" -> local(() -> archive.updateRoles(path, Input.jsonObject(body)));
            case "GET fearless", "DELETE fearless" -> local(() -> fearless.handle(method, path, emptyObject()));
            case "POST fearless", "PUT fearless" -> local(() -> fearless.handle(method, path,
                    body.length == 0 ? emptyObject() : Input.jsonObject(body)));
            case "GET lcu" -> ClientSyncEndpoint.get(ctx);
            case "POST lcu" -> local(() -> ClientSyncEndpoint.set(ctx, Input.jsonObject(body)));
            case "POST open-link" -> openLink(Input.jsonObject(body));
            case "GET update" -> ctx.updates().state();
            case "POST update" -> updates.update(path);
            case "POST client-errors" -> clientErrors.report(body);
            case "POST logs" -> logs.open(path);
            case "GET release-notes" -> local(updates::releaseNotes);
            case "POST release-notes" -> local(() -> updates.releaseNotesSeen(path));
            default -> throw new ApiException(404, "Unbekannter Endpunkt");
        };
    }

    /** {@code GET jungle-clears/<key>}: Clears eines Champions aus der Community-Tabelle. */
    private Object jungleClears(List<String> path) throws IOException {
        if (path.size() != 2) {
            throw new ApiException(404, "Unbekannter Endpunkt");
        }
        var champion = Input.champion(path.get(1), ctx.awaitData());
        JungleClears.Table table = ctx.jungleClears().table();
        return Json.obj("season", table.season(), "fetched", table.fetched(),
                "clears", table.entries().getOrDefault(JungleClears.nameKey(champion.englishName()), List.of()));
    }

    /** {@code POST open-link}: öffnet einen Link der Oberfläche im Standard-Browser statt im Profil des App-Fensters. */
    private static Object openLink(JsonNode request) {
        String url = AppWindow.externalLink(request.path("url").asText(""));
        if (url == null) {
            throw new ApiException(400, "Ungültiger Link");
        }
        if (!AppWindow.openInDefaultBrowser(url)) {
            throw new ApiException(500, "Der Standard-Browser ließ sich nicht öffnen");
        }
        return Map.of("ok", true);
    }

    private static JsonNode emptyObject() {
        return Json.MAPPER.createObjectNode();
    }

    /** Aufruf, der nur lokale Dateien liest oder schreibt. */
    @FunctionalInterface
    private interface LocalCall {
        Object call() throws IOException;
    }

    /**
     * Führt einen Endpunkt aus, der nur lokale Dateien nutzt (Einstellungen, Oberflächen-Zustand, Draft-Archiv,
     * Fearless-Serien). Ein Ein-/Ausgabefehler ist dort kein Fehler einer externen Quelle (502), sondern ein eigener:
     * 500 mit Meldung, protokolliert.
     */
    private static Object local(LocalCall call) {
        try {
            return call.call();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Lokale Datei konnte nicht gelesen oder gespeichert werden", e);
            throw new ApiException(500, "Lokale Datei konnte nicht gelesen oder gespeichert werden: " + Errors.message(e));
        }
    }

    /**
     * Startdaten des aktuellen Snapshots: Daten, Version und Berichte stammen aus einem Stand. Die Antwort wird je
     * Snapshot einmal gleich nach dem Laden serialisiert; hier wird höchstens darauf gewartet.
     */
    private byte[] bootstrap() throws IOException {
        DataLoader.Snapshot s = ctx.awaitSnapshot();
        try {
            return s.bootstrap().get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, "Laden unterbrochen");
        } catch (ExecutionException e) {
            return DataLoader.bootstrapBytes(s); // Vorbauen gescheitert (protokolliert): erneut versuchen
        }
    }

    private Object draft(byte[] body) throws IOException {
        var client = stats.client();
        JsonNode request = Input.jsonObject(body);
        return draft.handle(client, request, Input.lolalyticsSegment(request.path("tier").asText(""), request.path("region").asText("")),
                Input.lolalyticsPeriod(request.path("period").asText("")));
    }

    private Object pool(byte[] body) throws IOException {
        JsonNode request = Input.jsonObject(body);
        return pool.handle(stats.client(), request,
                Input.lolalyticsSegment(request.path("tier").asText(""), request.path("region").asText("")));
    }

    /** {@code POST verify}: prüft die Riot-API mit dem eingetragenen Key. */
    private Object verify() {
        summoner.requireRiotConfigured();
        VerificationReport report = new RiotVerifier().verify(ctx.riotApi().orElseThrow(), ctx.awaitData());
        return Json.obj("allOk", report.allOk(), "checks", report.checks().stream()
                .map(c -> Json.obj("name", c.name(), "ok", c.ok(), "detail", c.detail())).toList());
    }
}
