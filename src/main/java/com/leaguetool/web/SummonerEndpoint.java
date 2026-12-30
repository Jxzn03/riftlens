package com.leaguetool.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.CachedTierLists;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.data.lolalytics.LolalyticsLane;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.data.riot.Platform;
import com.leaguetool.data.riot.RiotAccount;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.draft.MasteryCurve;
import com.leaguetool.model.Role;
import com.leaguetool.summoner.ChampionStats;
import com.leaguetool.summoner.LiveGame;
import com.leaguetool.summoner.Mastery;
import com.leaguetool.summoner.MatchDetails;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.MatchRow;
import com.leaguetool.summoner.OwnAccountBook;
import com.leaguetool.summoner.OwnMatchups;
import com.leaguetool.summoner.RiotId;
import com.leaguetool.summoner.SummonerFavorites;
import com.leaguetool.summoner.SummonerHistory;
import com.leaguetool.summoner.SummonerLookup;
import com.leaguetool.summoner.SummonerNotFoundException;
import com.leaguetool.summoner.SummonerRecommendations;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Endpunkte des Summoner-Tabs (Riot-API). Getrennt vom Draft und vom League-Client: keine Daten aus der
 * Champion-Auswahl, keine automatischen Abfragen anderer Spieler.
 *
 * <ul>
 *   <li>{@code GET summoner?riotId=&platform=&count=}: Profil, Matches, alle Meisterschaften, Empfehlungen</li>
 *   <li>{@code POST summoner/cancel}: bricht das Laden neuer Matches laufender Abfragen ab (Antwort mit dem Geladenen)</li>
 *   <li>{@code POST summoner/moments}: Zeitpunkte je Match für die Rekorde, nur aus dem Cache ({@link SummonerMoments})</li>
 *   <li>{@code POST summoner/evaluation}: woran der Spieler am besten arbeitet, nur aus dem Cache ({@link SummonerEvaluation})</li>
 *   <li>{@code GET summoner/own}: eigene Konten und ihre gemeinsame Matchup-Bilanz aus dem Cache (kein Abruf, für den Draft)</li>
 *   <li>{@code POST summoner/own}: eigenes Konto hinzufügen ({@code riotId}, {@code platform}) oder mit {@code remove: true} entfernen</li>
 *   <li>{@code GET summoner/live?riotId=&platform=}: laufendes Spiel (Spectator-v5) mit Name und Rang aller Spieler;
 *       ohne Riot-ID das eigene Konto Nr. {@code account} (Standard 0). 1 bis 2 Aufrufe plus einer je Spieler.</li>
 *   <li>{@code GET summoner/live/<n>/champion}: Winrate des Spielers {@code n} mit seinem Champion in den letzten
 *       {@value ChampionStats#RECENT_MATCHES} Ranked-Spielen, nur auf Knopfdruck (bis zu 21 Aufrufe)</li>
 *   <li>{@code GET summoner/match/<matchId>}: alle Teilnehmer eines Matches (beim Aufklappen); aus dem Cache, sonst ein
 *       match-v5-Aufruf. Ein Stand ohne erweiterte Werte wird dabei neu geladen, wenn das ohne Warten möglich ist,
 *       ebenso kommen die Zeitpunkte für die Rekorde dazu (Timeline)
 *       (Fachlogik der drei Match-Pfade: {@link MatchDetails}).</li>
 *   <li>{@code GET summoner/match/<matchId>/timeline}: Verlauf des Matches beim Öffnen des Reiters; aus dem Cache,
 *       sonst ein match-v5-Aufruf</li>
 *   <li>{@code GET summoner/match/<matchId>/player/<n>}: aktuelle Riot-ID des Teilnehmers {@code n} (account-v1), nur
 *       auf Klick, damit die Oberfläche sein Profil abfragen kann</li>
 * </ul>
 */
final class SummonerEndpoint {

    private static final System.Logger LOG = System.getLogger(SummonerEndpoint.class.getName());

    /**
     * Für so viele der neuesten Spiele eines eigenen Kontos oder Favoriten wird die Timeline nach der Antwort nachgeladen
     * (Zeitpunkte für die Rekorde).
     */
    private static final int TIMELINE_MATCHES = 20;

    private final WebContext ctx;
    /** Letztes abgefragtes Live-Spiel; PUUIDs bleiben im Backend, die Oberfläche kennt nur die Platznummer. */
    private volatile LiveGame.Session live;
    /** PUUIDs des zuletzt angezeigten Profils (bei „Alle meine Konten“ alle eigenen), für die Hervorhebung im Match. */
    private volatile Set<String> viewed = Set.of();
    /** Laufende Riot-Anfragen (Abfrage, Teilnehmer/Spieler-Klick, Live-Spiel) für {@code POST summoner/cancel}. */
    private final Cancellations cancellations = new Cancellations();
    /** Abbruch-Signal des letzten Nachladens im Hintergrund; eine neue Abfrage beendet es und bekommt die Anfragen. */
    private final AtomicReference<AtomicBoolean> momentsLoad = new AtomicReference<>(new AtomicBoolean());

    SummonerEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    // ------------------------------------------------------------------ Routen

    /**
     * {@code GET|POST summoner/…}. Fehler an einer Stelle: keine Riot-ID 400, unbekannter Summoner 404, Fehlerantworten von
     * Riot 403 (ungültiger Key), sonst 502.
     */
    Object handle(String method, List<String> path, Map<String, String> params, byte[] body) throws IOException {
        try {
            return route(method, path, params, body);
        } catch (RiotId.Invalid e) {
            throw new ApiException(400, e.getMessage());
        } catch (OwnAccountBook.NoAccounts | OwnAccountBook.LimitReached e) {
            throw new ApiException(400, e.getMessage());
        } catch (SummonerNotFoundException e) {
            throw new ApiException(404, e.getMessage());
        } catch (RiotApiException e) {
            if (!e.isAuthProblem() && !e.isNotFound()) {
                LOG.log(System.Logger.Level.INFO, "Riot-Abfrage fehlgeschlagen (Status " + e.status() + ")", e);
            }
            throw new ApiException(e.isAuthProblem() ? 403 : 502, e.getMessage());
        }
    }

    private Object route(String method, List<String> path, Map<String, String> params, byte[] body) throws IOException {
        String sub = path.size() > 1 ? path.get(1) : "";
        // Abbrechen kommt ohne Körper; jedes andere POST bringt ein JSON-Objekt mit.
        JsonNode request = "POST".equals(method) && !"cancel".equals(sub) ? Input.jsonObject(body) : null;
        // Jeder Fall, der einen Key braucht, prüft das selbst.
        return switch (method + " " + sub) {
            // Die eigene Bilanz liest nur den Cache und braucht keinen Key (Draft).
            case "GET own" -> own();
            // Alle eigenen Konten zusammen: Matches aus dem Cache auch ohne Key, Ränge und Meisterschaft nur mit Key.
            case "GET combined" -> combined(Input.lolalyticsSegment(params.get("laTier"), params.get("laRegion")));
            // Teilnehmer eines Matches: aus dem Cache auch ohne Key, nachladen und Profil öffnen nur mit Key.
            case "GET match" -> cancellations.run(cancel -> match(path, cancel));
            // Abbrechen des Ladens neuer Matches: ohne Körper und ohne Key-Prüfung.
            case "POST cancel" -> Json.obj("cancelled", cancellations.cancelAll());
            // Gespeicherte Wertungen, ohne Key und ohne Riot-Abruf.
            case "POST ratings" -> {
                Set<String> own = book().puuids();
                yield SummonerRatings.ratings(ctx.cache(), request,
                        SummonerRatings.profile(ctx.cache(), request, own, viewed), own);
            }
            // Gespeicherte Zeitpunkte für die Rekorde, ebenso nur aus dem Cache.
            case "POST moments" -> SummonerMoments.moments(ctx.cache(), request,
                    SummonerRatings.profile(ctx.cache(), request, book().puuids(), viewed));
            // Ebenso nur aus dem Cache: Vergleich mit den direkten Gegnern.
            case "POST evaluation" -> SummonerEvaluation.evaluation(ctx.cache(), request,
                    SummonerRatings.profile(ctx.cache(), request, book().puuids(), viewed));
            case "POST own" -> {
                // Entfernen des eigenen Kontos geht auch ohne Key.
                if (!request.path("remove").asBoolean(false)) {
                    requireRiotConfigured();
                }
                yield setOwn(request);
            }
            case "GET " -> {
                requireRiotConfigured();
                int count = (int) Input.doubleParam(params, "count", 50);
                int limited = Math.max(1, Math.min(SummonerLookup.MAX_MATCHES, count));
                LolalyticsSegment segment = Input.lolalyticsSegment(params.get("laTier"), params.get("laRegion"));
                yield cancellations.run(cancel -> lookup(params, limited, segment, cancel));
            }
            case "GET live" -> {
                requireRiotConfigured();
                yield cancellations.run(cancel -> path.size() > 2 ? liveChampion(path) : live(params));
            }
            default -> {
                requireRiotConfigured();
                throw new ApiException(404, "Unbekannter Endpunkt");
            }
        };
    }

    /** 412, wenn die Riot-API nicht eingerichtet ist. */
    void requireRiotConfigured() {
        if (!riotConfigured()) {
            throw new ApiException(412, "Für diese Funktion in den Optionen die Riot-API aktivieren und einen "
                    + "API-Key eintragen (oder die Umgebungsvariable " + AppSettings.ENV_RIOT_KEY
                    + " setzen). Kostenlose Dev-Keys gibt es unter developer.riotgames.com.");
        }
    }

    private boolean riotConfigured() {
        return ctx.settings().riotApiKey().isPresent() && ctx.riotApi().isPresent();
    }

    /** Die eigenen Konten laut Einstellungen; ohne eingerichtete Riot-API ohne Riot-Zugang (nur Cache). */
    private OwnAccountBook book() {
        return OwnAccountBook.of(ctx.settings().ownAccounts(), ctx.cache(),
                riotConfigured() ? new RiotApiPort(id -> ctx.riotClient(platform(id))) : null);
    }

    // ------------------------------------------------------------------ Profil

    /** Antwort von {@code GET summoner}: das Profil und dazu die Empfehlungen. */
    private record ProfileResponse(@JsonUnwrapped SummonerLookup.Data data, Recommendations recommendations, boolean own) {
    }

    /** Empfehlungen samt Hinweis, ob Lolalytics überhaupt aktiviert ist (sonst erklärt die Oberfläche das Fehlen); {@code roles}: je Position. */
    private record Recommendations(@JsonUnwrapped SummonerRecommendations.Result result, boolean lolalytics,
                                   Map<Role, SummonerRecommendations.Result> roles) {
    }

    /**
     * Antwort von {@code GET summoner/combined}: ein Profil wie bei einem einzelnen Konto, dazu die Konten.
     *
     * @param riotNote warum Ränge oder Meisterschaft fehlen oder nicht aktuell sind, sonst {@code null}
     */
    private record CombinedResponse(@JsonUnwrapped SummonerLookup.Data data, boolean combined, List<OwnAccountBook.AccountMatches> accounts,
                                    String riotNote, boolean own, Recommendations recommendations) {
    }

    private Object lookup(Map<String, String> params, int count, LolalyticsSegment segment, AtomicBoolean cancel) throws IOException {
        Platform platform = platform(params.get("platform"));
        momentsLoad.get().set(true);
        // waitSeconds > 0: Riots Rate-Limit hält die Downloads gerade so lange auf (Anzeige in Gelb).
        SummonerLookup.Progress progress = (done, total, cached, waitSeconds) -> ctx.publish("summoner-progress",
                Json.obj("done", done, "total", total, "cached", cached, "waitSeconds", waitSeconds));
        SummonerLookup.Result result = new SummonerLookup(ctx.riotClient(platform), ctx.cache(), ctx.awaitData().patch(), progress)
                .cancelWhen(cancel::get)
                .lookup(params.get("riotId"), count, !"1".equals(params.get("fresh")));
        String puuid = result.puuid();
        viewed = Set.of(puuid);
        // Zuletzt abgefragt = zuletzt gelöscht, wenn die Grenze der Historien erreicht ist.
        ctx.cache().touch(FileCache.GLOBAL, SummonerHistory.cacheKey(puuid));
        ctx.cachePruning().globalLater();
        OwnAccountBook book = book();
        // Eigenes Konto per PUUID: bleibt auch nach einer Namensänderung erkannt.
        boolean own = book.isOwn(puuid);
        // Weitere eigene Konten fließen nur bei einem eigenen Konto in die Empfehlungen ein (nur Cache), nie bei fremden.
        List<MatchRow> otherRows = book.otherRows(puuid);
        SummonerLookup.Data data = result.data();
        if (!cancel.get() && (own || SummonerFavorites.contains(ctx.settings().uiStateFile(), platform.id(),
                data.gameName(), data.tagLine()))) {
            loadMomentsLater(platform, data.matches().stream().limit(TIMELINE_MATCHES).map(MatchRow::id).toList());
        }
        return new ProfileResponse(data, recommendations(data.matches(), data.mastery(), otherRows, segment), own);
    }

    /**
     * Zeitpunkte für die Rekorde im Hintergrund, damit das Profil sofort erscheint. Kam etwas dazu, fragt die Oberfläche
     * sie nach dem Ereignis {@code summoner-moments} neu ab.
     */
    private void loadMomentsLater(Platform platform, List<String> ids) {
        MatchDetails details = MatchDetails.of(ctx.cache(), platform.id(), new MatchRiotPort(ctx.riotClient(platform)));
        AtomicBoolean cancel = new AtomicBoolean();
        momentsLoad.getAndSet(cancel).set(true);
        ctx.background().execute(() -> {
            if (details.loadMoments(ids, cancel::get)) {
                ctx.publish("summoner-moments", Map.of());
            }
        });
    }

    private Recommendations recommendations(List<MatchRow> rows, List<Mastery> masteries, List<MatchRow> otherRows,
                                                LolalyticsSegment segment) {
        GameData data = ctx.awaitData();
        Optional<LolalyticsClient> client = ctx.lolalytics();
        Map<Role, LolalyticsFullTierList> lists = new EnumMap<>(Role.class);
        if (client.isPresent()) {
            for (Role role : Role.values()) {
                try {
                    // Nur Cache, auch veraltet: Empfehlungen lösen nie einen Lolalytics-Abruf aus.
                    CachedTierLists.first(client.get(), segment, LolalyticsLane.of(role), LolalyticsPeriod.LAST_30_DAYS,
                            Function.identity()).ifPresent(list -> lists.put(role, list));
                } catch (IOException e) {
                    // Beschädigter Eintrag: Rolle ohne Meta-Werte.
                }
            }
        }
        return new Recommendations(SummonerRecommendations.compute(rows, otherRows, masteries, data, lists),
                client.isPresent(), SummonerRecommendations.byRole(rows, otherRows, masteries, data, lists));
    }

    // ------------------------------------------------------------------ Alle eigenen Konten

    /** Übersicht aller eigenen Konten ({@link OwnAccountBook#combined}); dazu die Empfehlungen aus dem Cache. */
    private Object combined(LolalyticsSegment segment) {
        OwnAccountBook book = book();
        OwnAccountBook.Combined result = book.combined();
        viewed = book.puuids();
        SummonerLookup.Data data = result.data();
        return new CombinedResponse(data, true, result.accounts(), result.riotNote(), false,
                recommendations(data.matches(), data.mastery(), List.of(), segment));
    }

    // ------------------------------------------------------------------ Eigenes Konto

    /** Eigene Konten, gemeinsame Bilanz und Mastery Points aller Konten, nur aus dem Cache ({@link OwnAccountBook#own}). */
    private Object own() {
        OwnAccountBook.Own own = book().own();
        return Json.obj("accounts", own.accounts(), "max", own.max(),
                "matchups", own.accounts().isEmpty() ? null : OwnMatchups.of(own.matchRows()),
                "mastery", own.mastery() == null ? null : ownMastery(own.mastery(), own.missing()));
    }

    /** Übung je Champion für den Draft; {@code unknownRating} gilt für Champions ganz ohne Punkte. */
    private static Map<String, Object> ownMastery(List<Mastery> combined, List<String> missing) {
        return Json.obj("champions", combined.stream().map(m -> Json.obj("key", m.championKey(), "points", m.points(),
                        "lastPlayed", m.lastPlayed(), "rating", MasteryCurve.rating(m.points()))).toList(),
                "unknownRating", MasteryCurve.rating(0), "missing", missing);
    }

    /** Body {@code {riotId, platform}} fügt ein Konto hinzu, mit {@code remove: true} wird es entfernt (ohne Abruf). */
    private Object setOwn(JsonNode body) throws IOException {
        String raw = body.path("riotId").asText("").trim();
        AppSettings settings = ctx.settings();
        OwnAccountBook next;
        if (body.path("remove").asBoolean(false)) {
            next = book().without(raw, body.path("platform").asText(""));
        } else {
            RiotId id = RiotId.parse(raw);
            Platform platform = platform(body.path("platform").asText(""));
            RiotAccount account = RiotApiException.orNotFound(
                    () -> ctx.riotClient(platform).accountByRiotId(id.name(), id.tag()), () -> riotIdNotFound(raw));
            next = book().with(new AppSettings.OwnAccount(account.gameName() + "#" + account.tagLine(), platform.id(), account.puuid()));
        }
        settings.setOwnAccounts(next.accounts());
        settings.save();
        return own();
    }

    // ------------------------------------------------------------------ Teilnehmer eines Matches

    /**
     * {@code match/<id>}: alle Teilnehmer, aus dem Cache oder mit einem match-v5-Aufruf (dann gespeichert);
     * {@code match/<id>/player/<n>}: aktuelle Riot-ID des Teilnehmers (account-v1);
     * {@code match/<id>/timeline}: Verlauf. Die Fachlogik liegt in {@link MatchDetails}; vor jedem Abruf muss die
     * Riot-API eingerichtet sein (412), der Cache antwortet auch ohne.
     */
    private Object match(List<String> path, AtomicBoolean cancel) throws IOException {
        String id = path.size() > 2 ? path.get(2) : "";
        if (!MatchParticipants.isMatchId(id)) {
            throw new ApiException(400, "Ungültige Match-ID");
        }
        Platform platform = platform(id.substring(0, id.indexOf('_')));
        String action = path.size() > 3 ? path.get(3) : "";
        MatchDetails details = MatchDetails.of(ctx.cache(), platform.id(),
                riotConfigured() ? new MatchRiotPort(ctx.riotClient(platform)) : null);
        try {
            if ("timeline".equals(action)) {
                return details.timeline(id);
            }
            if (path.size() > 4 && "player".equals(action)) {
                return details.playerRiotId(id, Input.intValue(path.get(4), 400, "Ungültiger Spieler"));
            }
            // Aufrüsten nur beim Aufklappen, nicht beim Name-Klick.
            return details.participants(id, viewed, book().puuids(), !"player".equals(action), cancel::get);
        } catch (MatchDetails.NotFound e) {
            throw new ApiException(404, e.getMessage());
        } catch (MatchDetails.BotPlayer e) {
            throw new ApiException(400, e.getMessage());
        } catch (MatchDetails.RiotNotConfigured e) {
            requireRiotConfigured();
            throw e;
        }
    }

    // ------------------------------------------------------------------ Live-Spiel

    private Object live(Map<String, String> params) throws IOException {
        String raw = params.getOrDefault("riotId", "").trim();
        OwnAccountBook book = book();
        List<AppSettings.OwnAccount> accounts = book.accounts();
        return RiotApiException.orNotFound(() -> {
            Platform platform;
            String puuid;
            String label;
            if (raw.isEmpty()) {
                int index = (int) Math.max(0, Input.intValue(params.getOrDefault("account", "0"), 400, "Ungültiges Konto"));
                if (index >= accounts.size()) {
                    throw new ApiException(400, "Kein eigenes Konto gespeichert. Bitte eine Riot-ID eingeben oder im "
                            + "Summoner-Tab ein Konto als eigenes festlegen.");
                }
                AppSettings.OwnAccount own = accounts.get(index);
                platform = platform(own.platform());
                puuid = own.puuid();
                label = own.riotId();
            } else {
                RiotId id = RiotId.parse(raw);
                platform = platform(params.get("platform"));
                RiotAccount account = ctx.riotClient(platform).accountByRiotId(id.name(), id.tag());
                puuid = account.puuid();
                label = account.gameName() + "#" + account.tagLine();
            }
            Optional<LiveGame.Snapshot> game = LiveGame.load(new LiveGameRiotPort(ctx.riotClient(platform)), ctx.cache(),
                    platform, puuid, label, book::isOwn);
            live = game.map(LiveGame.Snapshot::session).orElse(null);
            return game.<Object>map(LiveGame.Snapshot::view)
                    .orElseGet(() -> Json.obj("inGame", false, "riotId", label, "platform", platform.id()));
        }, () -> riotIdNotFound(raw));
    }

    private static ApiException riotIdNotFound(String raw) {
        return new ApiException(404, "Riot-ID „" + raw + "“ wurde nicht gefunden.");
    }

    private Object liveChampion(List<String> path) throws IOException {
        LiveGame.Session session = live;
        int slot = Input.intValue(path.size() > 2 ? path.get(2) : "", 400, "Ungültiger Spieler");
        if (session == null || slot < 0 || slot >= session.puuids().size()) {
            throw new ApiException(409, "Das Live-Spiel ist nicht mehr aktuell. Bitte neu abfragen.");
        }
        if (session.puuids().get(slot).isBlank()) {
            throw new ApiException(400, "Für KI-Spieler gibt es keine Statistik.");
        }
        return LiveGame.championRecord(new LiveGameRiotPort(ctx.riotClient(session.platform())), session, slot);
    }

    private Platform platform(String id) {
        return Platform.fromId(id == null ? "" : id.toLowerCase(Locale.ROOT)).orElseGet(ctx::platform);
    }
}
