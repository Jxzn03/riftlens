package com.leaguetool.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.data.riot.LeagueEntry;
import com.leaguetool.data.riot.Platform;
import com.leaguetool.data.riot.RiotAccount;
import com.leaguetool.data.riot.RiotApiClient;
import com.leaguetool.data.riot.RiotApiException;
import com.leaguetool.draft.MasteryCurve;
import com.leaguetool.model.Champion;
import com.leaguetool.model.Role;
import com.leaguetool.summoner.ChampionStats;
import com.leaguetool.summoner.HistoryStore;
import com.leaguetool.summoner.Mastery;
import com.leaguetool.summoner.MatchOverview;
import com.leaguetool.summoner.MatchParticipants;
import com.leaguetool.summoner.MatchRating;
import com.leaguetool.summoner.MatchRow;
import com.leaguetool.summoner.MatchTimeline;
import com.leaguetool.summoner.OwnAccounts;
import com.leaguetool.summoner.OwnMatchups;
import com.leaguetool.summoner.RankedEntry;
import com.leaguetool.summoner.RankedQueue;
import com.leaguetool.summoner.RiotId;
import com.leaguetool.summoner.RiotIdIndex;
import com.leaguetool.summoner.StoredProfile;
import com.leaguetool.summoner.SummonerHistory;
import com.leaguetool.summoner.SummonerLookup;
import com.leaguetool.summoner.SummonerNotFoundException;
import com.leaguetool.summoner.SummonerRecommendations;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Endpunkte des Summoner-Tabs (Riot-API). Getrennt vom Draft und vom League-Client: keine Daten aus der
 * Champion-Auswahl, keine automatischen Abfragen anderer Spieler.
 *
 * <ul>
 *   <li>{@code GET summoner?riotId=&platform=&count=}: Profil, Matches, alle Meisterschaften, Empfehlungen</li>
 *   <li>{@code POST summoner/cancel}: bricht das Laden neuer Matches laufender Abfragen ab (Antwort mit dem Geladenen)</li>
 *   <li>{@code GET summoner/own}: eigene Konten und ihre gemeinsame Matchup-Bilanz aus dem Cache (kein Abruf, für den Draft)</li>
 *   <li>{@code POST summoner/own}: eigenes Konto hinzufügen ({@code riotId}, {@code platform}) oder mit {@code remove: true} entfernen</li>
 *   <li>{@code GET summoner/live?riotId=&platform=}: laufendes Spiel (Spectator-v5) mit Name und Rang aller Spieler;
 *       ohne Riot-ID das eigene Konto Nr. {@code account} (Standard 0). 1 bis 2 Aufrufe plus einer je Spieler.</li>
 *   <li>{@code GET summoner/live/<n>/champion}: Winrate des Spielers {@code n} mit seinem Champion in den letzten
 *       {@value ChampionStats#RECENT_MATCHES} Ranked-Spielen, nur auf Knopfdruck (bis zu 21 Aufrufe)</li>
 *   <li>{@code GET summoner/match/<matchId>}: alle Teilnehmer eines Matches (beim Aufklappen); aus dem Cache, sonst ein
 *       match-v5-Aufruf. Ein Stand ohne erweiterte Werte wird dabei neu geladen, wenn das ohne Warten möglich ist.</li>
 *   <li>{@code GET summoner/match/<matchId>/timeline}: Verlauf des Matches, nur beim Öffnen des Reiters; aus dem Cache,
 *       sonst ein match-v5-Aufruf</li>
 *   <li>{@code GET summoner/match/<matchId>/player/<n>}: aktuelle Riot-ID des Teilnehmers {@code n} (account-v1), nur
 *       auf Klick, damit die Oberfläche sein Profil abfragen kann</li>
 * </ul>
 */
final class SummonerEndpoint {

    private final WebContext ctx;
    /** Letztes abgefragtes Live-Spiel; PUUIDs bleiben im Backend, die Oberfläche kennt nur die Platznummer. */
    private volatile LiveSession live;
    /** PUUIDs des zuletzt angezeigten Profils (bei „Alle meine Konten“ alle eigenen), für die Hervorhebung im Match. */
    private volatile Set<String> viewed = Set.of();
    /** Laufende Riot-Anfragen (Abfrage, Teilnehmer/Spieler-Klick, Live-Spiel) für {@code POST summoner/cancel}. */
    private final Cancellations cancellations = new Cancellations();

    SummonerEndpoint(WebContext ctx) {
        this.ctx = ctx;
    }

    private record LiveSession(Platform platform, long gameId, int queueId, List<String> puuids, List<Integer> champions) {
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
        } catch (SummonerNotFoundException e) {
            throw new ApiException(404, e.getMessage());
        } catch (RiotApiException e) {
            throw new ApiException(e.isAuthProblem() ? 403 : 502, e.getMessage());
        }
    }

    private Object route(String method, List<String> path, Map<String, String> params, byte[] body) throws IOException {
        String sub = path.size() > 1 ? path.get(1) : "";
        // Die eigene Bilanz liest nur den Cache und braucht keinen Key (Draft).
        if ("GET".equals(method) && "own".equals(sub)) {
            return own();
        }
        // Alle eigenen Konten zusammen: Matches aus dem Cache auch ohne Key, Ränge und Meisterschaft nur mit Key.
        if ("GET".equals(method) && "combined".equals(sub)) {
            return combined(StatsEndpoint.segment(params.get("laTier"), params.get("laRegion")));
        }
        // Teilnehmer eines Matches: aus dem Cache auch ohne Key, nachladen und Profil öffnen nur mit Key.
        if ("GET".equals(method) && "match".equals(sub)) {
            return cancellations.run(cancel -> match(path, cancel));
        }
        // Abbrechen des Ladens neuer Matches: ohne Körper und ohne Key-Prüfung.
        if ("POST".equals(method) && "cancel".equals(sub)) {
            return Json.obj("cancelled", cancellations.cancelAll());
        }
        JsonNode request = "POST".equals(method) ? Input.jsonObject(body) : null;
        // Gespeicherte Wertungen, ohne Key und ohne Riot-Abruf.
        if (request != null && "ratings".equals(sub)) {
            Set<String> own = OwnAccounts.puuids(ctx.settings().ownAccounts());
            return SummonerRatings.ratings(ctx.cache(), request,
                    SummonerRatings.profile(ctx.cache(), request, own, viewed), own);
        }
        // Entfernen des eigenen Kontos geht auch ohne Key.
        if (request != null && "own".equals(sub) && request.path("remove").asBoolean(false)) {
            return setOwn(request);
        }
        requireRiotConfigured();
        return switch (method + " " + sub) {
            case "GET " -> {
                int count = (int) Input.doubleParam(params, "count", 50);
                int limited = Math.max(1, Math.min(SummonerLookup.MAX_MATCHES, count));
                LolalyticsSegment segment = StatsEndpoint.segment(params.get("laTier"), params.get("laRegion"));
                yield cancellations.run(cancel -> lookup(params, limited, segment, cancel));
            }
            case "POST own" -> setOwn(request);
            case "GET live" -> cancellations.run(cancel -> path.size() > 2 ? liveChampion(path) : live(params));
            default -> throw new ApiException(404, "Unbekannter Endpunkt");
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

    // ------------------------------------------------------------------ Profil

    /** Antwort von {@code GET summoner}: das Profil und dazu die Empfehlungen. */
    private record ProfileResponse(@JsonUnwrapped SummonerLookup.Data data, Recommendations recommendations, boolean own) {
    }

    /** Empfehlungen samt Hinweis, ob Lolalytics überhaupt aktiviert ist (sonst erklärt die Oberfläche das Fehlen). */
    private record Recommendations(@JsonUnwrapped SummonerRecommendations.Result result, boolean lolalytics) {
    }

    private record AccountMatches(String riotId, String platform, long matches) {
    }

    /**
     * Antwort von {@code GET summoner/combined}: ein Profil wie bei einem einzelnen Konto, dazu die Konten.
     *
     * @param riotNote warum Ränge oder Meisterschaft fehlen oder nicht aktuell sind, sonst {@code null}
     */
    private record CombinedResponse(@JsonUnwrapped SummonerLookup.Data data, boolean combined, List<AccountMatches> accounts,
                                    String riotNote, boolean own, Recommendations recommendations) {
    }

    private Object lookup(Map<String, String> params, int count, LolalyticsSegment segment, AtomicBoolean cancel) throws IOException {
        Platform platform = platform(params.get("platform"));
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
        ctx.pruneCacheLater();
        List<AppSettings.OwnAccount> accounts = ctx.settings().ownAccounts();
        // Eigenes Konto per PUUID: bleibt auch nach einer Namensänderung erkannt.
        boolean own = OwnAccounts.isOwn(accounts, puuid);
        // Weitere eigene Konten fließen nur bei einem eigenen Konto in die Empfehlungen ein (nur Cache), nie bei fremden.
        List<MatchRow> otherRows = new ArrayList<>();
        if (own) {
            for (AppSettings.OwnAccount a : accounts) {
                if (!a.puuid().equals(puuid)) {
                    otherRows.addAll(MatchOverview.rows(HistoryStore.shared(ctx.cache(), a.puuid())));
                }
            }
        }
        SummonerLookup.Data data = result.data();
        return new ProfileResponse(data, recommendations(data.matches(), data.mastery(), otherRows, segment), own);
    }

    private Recommendations recommendations(List<MatchRow> rows, List<Mastery> masteries, List<MatchRow> otherRows,
                                                LolalyticsSegment segment) {
        GameData data = ctx.awaitData();
        Map<Integer, List<String>> tags = new HashMap<>();
        for (Champion c : data.champions()) {
            tags.put(c.key(), c.tags());
        }
        Map<Integer, Integer> mastery = new HashMap<>();
        masteries.forEach(m -> mastery.put(m.championKey(), m.level()));
        Optional<LolalyticsClient> client = ctx.lolalytics();
        Map<Role, LolalyticsFullTierList> lists = new EnumMap<>(Role.class);
        if (client.isPresent()) {
            for (Role role : Role.values()) {
                try {
                    // Nur Cache, auch veraltet: Empfehlungen lösen nie einen Lolalytics-Abruf aus.
                    LolalyticsFullTierList list = client.get().fullTierList(segment, LolalyticsClient.lane(role),
                            LolalyticsPeriod.LAST_30_DAYS, LolalyticsClient.Read.CACHED_ANY);
                    if (list == null) {
                        list = client.get().fullTierList(segment, LolalyticsClient.lane(role), LolalyticsPeriod.CURRENT_PATCH,
                                LolalyticsClient.Read.CACHED_ANY);
                    }
                    if (list != null) {
                        lists.put(role, list);
                    }
                } catch (IOException e) {
                    // Beschädigter Eintrag: Rolle ohne Meta-Werte.
                }
            }
        }
        return new Recommendations(SummonerRecommendations.compute(rows, otherRows, mastery, tags, lists),
                client.isPresent());
    }

    // ------------------------------------------------------------------ Alle eigenen Konten

    /**
     * Übersicht über alle eigenen Konten zusammen: Matches und Mitspieler nur aus dem Cache (auch ohne Key). Ist die
     * Riot-API eingerichtet, kommen je Konto Ränge (league-v4) und Meisterschaft (champion-mastery-v4) dazu, also
     * höchstens zwei Aufrufe je Konto. Bremst das Rate-Limit oder schlägt der Abruf fehl, kommen beide aus dem
     * gespeicherten Profil der letzten Abfrage, ohne zu warten.
     */
    private Object combined(LolalyticsSegment segment) {
        List<AppSettings.OwnAccount> accounts = ctx.settings().ownAccounts();
        if (accounts.isEmpty()) {
            throw new ApiException(400, "Noch keine eigenen Konten festgelegt. Ein Konto abfragen und „Als mein Konto festlegen“ wählen.");
        }
        List<String> puuids = accounts.stream().map(AppSettings.OwnAccount::puuid).toList();
        MatchOverview overview = MatchOverview.combined(
                puuids.stream().map(puuid -> HistoryStore.shared(ctx.cache(), puuid)).toList(), puuids);
        viewed = OwnAccounts.puuids(accounts);
        List<RankedEntry> ranked = new ArrayList<>();
        List<List<Mastery>> masteries = new ArrayList<>();
        String riotNote = null;
        if (!riotConfigured()) {
            riotNote = "Ränge und Meisterschaft nur mit aktivierter Riot-API; Matches kommen aus dem Speicher.";
        } else {
            List<String> missing = new ArrayList<>();
            boolean keyRejected = false;
            for (AppSettings.OwnAccount a : accounts) {
                RiotApiClient client = ctx.riotClient(platform(a.platform()));
                if (!keyRejected) {
                    // Im Rate-Limit nicht warten: die Übersicht soll sofort erscheinen.
                    if (client.nanosUntilAvailable(2) >= SummonerLookup.RATE_LIMIT_NOTICE_SECONDS * 1_000_000_000L) {
                        riotNote = "Riots Rate-Limit bremst gerade: Ränge und Mastery Points sind vom Stand der letzten Abfrage.";
                    } else {
                        try {
                            List<RankedEntry> entries = RankedEntry.ranked(client.leagueEntriesByPuuid(a.puuid()));
                            masteries.add(Mastery.of(client.championMasteries(a.puuid())));
                            entries.forEach(entry -> ranked.add(entry.forAccount(a.riotId())));
                            continue;
                        } catch (IOException | RuntimeException e) {
                            riotNote = "Ränge und Mastery Points teils vom Stand der letzten Abfrage: " + e.getMessage();
                            keyRejected = e instanceof RiotApiException r && r.isAuthProblem();
                        }
                    }
                }
                Optional<StoredProfile> stored = HistoryStore.shared(ctx.cache(), a.puuid()).profile();
                if (stored.isPresent()) {
                    stored.get().ranked().forEach(entry -> ranked.add(entry.forAccount(a.riotId())));
                    masteries.add(stored.get().mastery());
                } else {
                    missing.add(a.riotId());
                }
            }
            if (!missing.isEmpty()) {
                riotNote += " Nichts gespeichert für " + String.join(", ", missing) + ".";
            }
        }
        List<AccountMatches> accountRows = new ArrayList<>();
        for (int i = 0; i < accounts.size(); i++) {
            int index = i;
            long games = overview.matches().stream().filter(m -> m.account() == index).count();
            accountRows.add(new AccountMatches(accounts.get(i).riotId(), accounts.get(i).platform(), games));
        }
        List<Mastery> mastery = Mastery.combine(masteries);
        // Alle Konten gleich gewichtet: es gibt kein „angezeigtes“ Konto, das doppelt zählen könnte.
        SummonerLookup.Data data = new SummonerLookup.Data("Alle meine Konten", "", "", 0, null, ranked, mastery,
                overview.matches(), overview.mates(), MatchOverview.MIN_SHARED_GAMES, false, false, 0);
        return new CombinedResponse(data, true, accountRows, riotNote, false,
                recommendations(overview.matches(), mastery, List.of(), segment));
    }

    // ------------------------------------------------------------------ Eigenes Konto

    /**
     * Eigene Konten, die gemeinsame Bilanz und die Mastery Points aller eigenen Konten (Haupt- und Zweitkonten
     * zusammengezählt), nur aus dem Cache. {@code mastery.missing} nennt Konten ohne gespeicherte Mastery Points.
     */
    private Object own() {
        List<AppSettings.OwnAccount> accounts = ctx.settings().ownAccounts();
        List<MatchRow> matches = new ArrayList<>();
        List<Map<String, Object>> out = new ArrayList<>();
        List<List<Mastery>> masteries = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (AppSettings.OwnAccount a : accounts) {
            SummonerHistory history = HistoryStore.shared(ctx.cache(), a.puuid());
            matches.addAll(MatchOverview.rows(history));
            List<Mastery> mastery = history.profile().map(StoredProfile::mastery).orElse(List.of());
            if (mastery.isEmpty()) {
                missing.add(a.riotId());
            } else {
                masteries.add(mastery);
            }
            out.add(Json.obj("riotId", a.riotId(), "platform", a.platform(), "matches", history.matches().size()));
        }
        return Json.obj("accounts", out, "max", AppSettings.MAX_OWN_ACCOUNTS,
                "matchups", accounts.isEmpty() ? null : OwnMatchups.of(matches),
                "mastery", masteries.isEmpty() ? null : ownMastery(Mastery.combine(masteries), missing));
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
        List<AppSettings.OwnAccount> accounts = new ArrayList<>(settings.ownAccounts());
        if (body.path("remove").asBoolean(false)) {
            String platformId = body.path("platform").asText("").toLowerCase(Locale.ROOT);
            accounts.removeIf(a -> a.riotId().equalsIgnoreCase(raw) && (platformId.isEmpty() || a.platform().equals(platformId)));
            settings.setOwnAccounts(accounts);
            settings.save();
            return own();
        }
        RiotId id = RiotId.parse(raw);
        Platform platform = platform(body.path("platform").asText(""));
        RiotAccount account;
        try {
            account = ctx.riotClient(platform).accountByRiotId(id.name(), id.tag());
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new ApiException(404, "Riot-ID „" + raw + "“ wurde nicht gefunden.");
            }
            throw e;
        }
        AppSettings.OwnAccount added = new AppSettings.OwnAccount(account.gameName() + "#" + account.tagLine(), platform.id(), account.puuid());
        // Dasselbe Konto (PUUID) ersetzt seinen alten Eintrag, z. B. nach einer Namensänderung.
        int index = -1;
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).puuid().equals(added.puuid())) {
                index = i;
            }
        }
        if (index >= 0) {
            accounts.set(index, added);
        } else if (accounts.size() >= AppSettings.MAX_OWN_ACCOUNTS) {
            throw new ApiException(400, "Höchstens " + AppSettings.MAX_OWN_ACCOUNTS + " eigene Konten möglich.");
        } else {
            accounts.add(added);
        }
        settings.setOwnAccounts(accounts);
        settings.save();
        return own();
    }

    // ------------------------------------------------------------------ Teilnehmer eines Matches

    /**
     * {@code match/<id>}: alle Teilnehmer, aus dem Cache oder mit einem match-v5-Aufruf (dann gespeichert);
     * {@code match/<id>/player/<n>}: aktuelle Riot-ID des Teilnehmers (account-v1);
     * {@code match/<id>/timeline}: Verlauf ({@link #timeline}). Vor jedem Abruf muss die Riot-API eingerichtet sein.
     */
    private Object match(List<String> path, AtomicBoolean cancel) throws IOException {
        String id = path.size() > 2 ? path.get(2) : "";
        if (!MatchParticipants.isMatchId(id)) {
            throw new ApiException(400, "Ungültige Match-ID");
        }
        Platform platform = platform(id.substring(0, id.indexOf('_')));
        String action = path.size() > 3 ? path.get(3) : "";
        if ("timeline".equals(action)) {
            return timelineResponse(id, timeline(id, platform));
        }
        Optional<JsonNode> stored = MatchParticipants.read(ctx.cache(), id);
        if (stored.isPresent()) {
            ctx.cache().touch(FileCache.GLOBAL, MatchParticipants.cacheKey(id));
            // Nur beim Aufklappen, nicht beim Name-Klick.
            if (!"player".equals(action) && !MatchParticipants.isDetailed(stored.get())) {
                stored = Optional.of(upgrade(id, platform, stored.get(), cancel));
            }
        }
        try {
            if (stored.isEmpty()) {
                requireRiotConfigured();
                JsonNode info = ctx.riotClient(platform).match(id).path("info");
                stored = Optional.of(MatchParticipants.compact(info));
                MatchParticipants.tryStore(ctx.cache(), id, info);
            }
            if (path.size() > 4 && "player".equals(path.get(3))) {
                int slot = Input.intValue(path.get(4), 400, "Ungültiger Spieler");
                String puuid = MatchParticipants.puuid(stored.get(), slot)
                        .orElseThrow(() -> new ApiException(400, "Für KI-Spieler gibt es kein Profil."));
                requireRiotConfigured();
                RiotApiClient api = ctx.riotClient(platform);
                // Rate-Limit: ohne account-v1 die zuletzt bekannte Riot-ID nehmen (gespeichertes Profil, sonst die aus dem
                // Match), damit ein gespeicherter Spieler sofort aus dem Cache erscheint (Nutzerwunsch 05.12.2026).
                if (api.nanosUntilAvailable(1) >= SummonerLookup.RATE_LIMIT_NOTICE_SECONDS * 1_000_000_000L) {
                    Optional<String> known = knownRiotId(stored.get(), slot, puuid, platform);
                    if (known.isPresent()) {
                        return Json.obj("riotId", known.get(), "platform", platform.id());
                    }
                }
                RiotAccount account = api.accountByPuuid(puuid);
                RiotIdIndex.put(ctx.cache(), platform.id(), account.gameName(), account.tagLine(), puuid, System.currentTimeMillis());
                if (account.gameName().isBlank()) {
                    throw new ApiException(404, "Für diesen Spieler kennt Riot keine Riot-ID.");
                }
                return Json.obj("riotId", account.gameName() + "#" + account.tagLine(), "platform", platform.id());
            }
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new ApiException(404, path.size() > 4 ? "Riot kennt diesen Spieler nicht mehr." : "Riot kennt dieses Match nicht mehr.");
            }
            throw e;
        }
        return MatchParticipants.view(id, stored.get(), viewed, OwnAccounts.puuids(ctx.settings().ownAccounts()));
    }

    /**
     * Lädt ein ohne erweiterte Werte gespeichertes Match neu. Geht das nicht (Riot nicht eingerichtet, Rate-Limit,
     * offline, Riot kennt es nicht mehr oder meldet einen Fehler), bleibt es ohne Meldung beim alten Stand.
     */
    private JsonNode upgrade(String id, Platform platform, JsonNode old, AtomicBoolean cancel) throws IOException {
        if (!riotConfigured()) {
            return old;
        }
        RiotApiClient api = ctx.riotClient(platform);
        if (api.nanosUntilAvailable(1) >= SummonerLookup.RATE_LIMIT_NOTICE_SECONDS * 1_000_000_000L) {
            return old;
        }
        try {
            JsonNode info = api.match(id).path("info");
            if (info.path("participants").isEmpty()) {
                return old;
            }
            MatchParticipants.tryStore(ctx.cache(), id, info);
            return MatchParticipants.compact(info);
        } catch (IOException e) {
            if (cancel.get()) {
                throw e;
            }
            return old;
        }
    }

    /** Antwort von {@code match/<id>/timeline}: der Verlauf und dazu die Wertung je Spieler und Messpunkt. */
    record TimelineResponse(String id, List<Integer> times, List<MatchTimeline.Player> players,
                            List<MatchTimeline.Event> events, Map<Integer, List<Double>> scores) {
    }

    /** Die Wertung braucht die gespeicherten Teilnehmer (beim Aufklappen geladen), sonst bleibt sie leer. */
    private TimelineResponse timelineResponse(String id, MatchTimeline.View timeline) {
        Map<Integer, List<Double>> scores = MatchParticipants.read(ctx.cache(), id)
                .map(stored -> MatchRating.curve(MatchParticipants.view(id, stored, Set.of(), Set.of()),
                        stored.path("gameMode").asText(""), timeline))
                .orElse(Map.of());
        return new TimelineResponse(id, timeline.times(), timeline.players(), timeline.events(), scores);
    }

    /** Verlauf eines Matches: aus dem Cache (auch ohne Key), sonst ein match-v5-Aufruf. */
    private MatchTimeline.View timeline(String id, Platform platform) throws IOException {
        Optional<MatchTimeline.View> stored = MatchTimeline.read(ctx.cache(), id);
        if (stored.isPresent()) {
            ctx.cache().touch(FileCache.GLOBAL, MatchTimeline.cacheKey(id));
            return stored.get();
        }
        requireRiotConfigured();
        String missing = "Riot hat für dieses Match keine Timeline.";
        try {
            MatchTimeline.View view = MatchTimeline.compact(id, ctx.riotClient(platform).matchTimeline(id))
                    .orElseThrow(() -> new ApiException(404, missing));
            MatchTimeline.tryStore(ctx.cache(), view);
            return view;
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new ApiException(404, missing);
            }
            throw e;
        }
    }

    /**
     * Zuletzt bekannte Riot-ID eines Teilnehmers ohne Riot-Aufruf: aus seinem gespeicherten Profil, sonst wie im Match
     * gespeichert. Wird im Index vermerkt, damit die folgende Abfrage den gespeicherten Stand findet.
     */
    private Optional<String> knownRiotId(JsonNode stored, int slot, String puuid, Platform platform) {
        Optional<StoredProfile> profile = HistoryStore.shared(ctx.cache(), puuid).profile();
        JsonNode player = stored.path("players").path(slot);
        String name = profile.map(StoredProfile::name).orElse(player.path("name").asText(""));
        String tag = profile.map(StoredProfile::tag).orElse(player.path("tag").asText(""));
        if (name.isBlank() || tag.isBlank()) {
            return Optional.empty();
        }
        RiotIdIndex.put(ctx.cache(), platform.id(), name, tag, puuid, System.currentTimeMillis());
        return Optional.of(name + "#" + tag);
    }

    // ------------------------------------------------------------------ Live-Spiel

    private Object live(Map<String, String> params) throws IOException {
        String raw = params.getOrDefault("riotId", "").trim();
        List<AppSettings.OwnAccount> accounts = ctx.settings().ownAccounts();
        Platform platform;
        String puuid;
        String label;
        try {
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
            RiotApiClient api = ctx.riotClient(platform);
            Optional<JsonNode> game = api.activeGame(puuid);
            if (game.isEmpty()) {
                live = null;
                return Json.obj("inGame", false, "riotId", label, "platform", platform.id());
            }
            return liveGame(api, platform, game.get(), puuid, accounts, label);
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new ApiException(404, "Riot-ID „" + raw + "“ wurde nicht gefunden.");
            }
            throw e;
        }
    }

    private Object liveGame(RiotApiClient api, Platform platform, JsonNode game, String puuid,
                            List<AppSettings.OwnAccount> accounts, String label) throws IOException {
        int queueId = game.path("gameQueueConfigId").asInt();
        List<String> puuids = new ArrayList<>();
        List<Integer> champions = new ArrayList<>();
        Map<Integer, List<Map<String, Object>>> teams = new HashMap<>();
        for (JsonNode p : game.path("participants")) {
            String playerPuuid = p.path("puuid").asText("");
            boolean bot = p.path("bot").asBoolean(false) || playerPuuid.isBlank();
            int slot = puuids.size();
            puuids.add(bot ? "" : playerPuuid);
            champions.add(p.path("championId").asInt());
            String riotId = p.path("riotId").asText("");
            int hash = riotId.lastIndexOf('#');
            Map<RankedQueue, RankedEntry> ranked = new EnumMap<>(RankedQueue.class);
            if (!bot) {
                for (LeagueEntry e : api.leagueEntriesByPuuid(playerPuuid)) {
                    RankedQueue.byRiotName(e.queueType()).ifPresent(q -> ranked.put(q, RankedEntry.of(e, null)));
                }
            }
            boolean self = playerPuuid.equals(puuid);
            Map<String, Object> player = Json.obj("slot", slot, "bot", bot,
                    "name", hash > 0 ? riotId.substring(0, hash) : riotId, "tag", hash > 0 ? riotId.substring(hash + 1) : "",
                    "championKey", p.path("championId").asInt(),
                    "spells", List.of(p.path("spell1Id").asInt(), p.path("spell2Id").asInt()),
                    "solo", ranked.get(RankedQueue.SOLO), "flex", ranked.get(RankedQueue.FLEX), "self", self);
            if (!bot && OwnAccounts.isOwn(accounts, playerPuuid)) {
                // Eigenes Konto: Champion-Winrate gratis aus der gespeicherten Historie.
                player.put("champion", ownChampionStats(playerPuuid, p.path("championId").asInt(), queueId));
            }
            teams.computeIfAbsent(p.path("teamId").asInt(), t -> new ArrayList<>()).add(player);
        }
        live = new LiveSession(platform, game.path("gameId").asLong(), queueId, List.copyOf(puuids), List.copyOf(champions));
        Map<Integer, List<Integer>> bans = new HashMap<>();
        for (JsonNode b : game.path("bannedChampions")) {
            if (b.path("championId").asInt() > 0) {
                bans.computeIfAbsent(b.path("teamId").asInt(), t -> new ArrayList<>()).add(b.path("championId").asInt());
            }
        }
        List<Map<String, Object>> outTeams = new ArrayList<>();
        for (int teamId : List.of(100, 200)) {
            if (teams.containsKey(teamId)) {
                outTeams.add(Json.obj("side", teamId == 100 ? "blue" : "red", "players", teams.get(teamId),
                        "bans", bans.getOrDefault(teamId, List.of())));
            }
        }
        return Json.obj("inGame", true, "riotId", label, "platform", platform.id(), "queueId", queueId,
                "mode", MatchRow.modeLabel(queueId, game.path("gameMode").asText("")),
                "startedAt", game.path("gameStartTime").asLong(), "length", game.path("gameLength").asLong(),
                "teams", outTeams, "championMatches", ChampionStats.RECENT_MATCHES);
    }

    /** Eigene Spiele mit dem Champion in der Queue des Live-Spiels (Ranked: Solo/Duo bzw. Flex), aus dem Cache. */
    private Map<String, Object> ownChampionStats(String puuid, int champion, int queueId) {
        RankedQueue queue = RankedQueue.forLiveGame(queueId);
        ChampionStats stats = ChampionStats.stored(HistoryStore.shared(ctx.cache(), puuid), champion, queue.id());
        return Json.obj("games", stats.games(), "wins", stats.wins(), "source", "history", "queue", queue.label());
    }

    private Object liveChampion(List<String> path) throws IOException {
        LiveSession session = live;
        int slot = Input.intValue(path.size() > 2 ? path.get(2) : "", 400, "Ungültiger Spieler");
        if (session == null || slot < 0 || slot >= session.puuids().size()) {
            throw new ApiException(409, "Das Live-Spiel ist nicht mehr aktuell. Bitte neu abfragen.");
        }
        String puuid = session.puuids().get(slot);
        if (puuid.isBlank()) {
            throw new ApiException(400, "Für KI-Spieler gibt es keine Statistik.");
        }
        int champion = session.champions().get(slot);
        RankedQueue queue = RankedQueue.forLiveGame(session.queueId());
        RiotApiClient api = ctx.riotClient(session.platform());
        ChampionStats stats = ChampionStats.recent(api, puuid, champion, queue.id());
        return Json.obj("slot", slot, "games", stats.games(), "wins", stats.wins(), "recent", stats.recent(), "recentWins", stats.recentWins(),
                "source", "recent", "queue", queue.label());
    }

    private Platform platform(String id) {
        return Platform.fromId(id == null ? "" : id.toLowerCase(Locale.ROOT)).orElseGet(ctx::platform);
    }
}
