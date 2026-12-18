package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.riot.RiotAccount;
import com.leaguetool.data.riot.RiotApiException;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Was beim Aufklappen eines Matches passiert: Teilnehmer (aus dem Cache, sonst ein match-v5-Aufruf, ein Stand ohne
 * erweiterte Werte wird beim Aufklappen neu geladen), aktuelle Riot-ID eines Teilnehmers (account-v1, nur auf Klick) und
 * der Verlauf (Timeline) samt Wertung. Gespeichert wird in {@link MatchParticipants} und {@link MatchTimeline}.
 *
 * <p>Riot erreicht das Modul nur über {@link Riot}, gebunden an die Plattform des Matches; {@code null} heißt
 * „Riot-API nicht eingerichtet“. Das Modul wirft {@link RiotNotConfigured} nur, wenn es Riot gebraucht hätte: Der Cache
 * antwortet auch ohne Key. Fehler von Riot bleiben {@link RiotApiException}, außer „kennt es nicht“ (404): Das wird zu
 * {@link NotFound} mit dem Text für die jeweilige Anfrage.
 */
public final class MatchDetails {

    private static final String MATCH_GONE = "Riot kennt dieses Match nicht mehr.";
    private static final String PLAYER_GONE = "Riot kennt diesen Spieler nicht mehr.";
    private static final String NO_TIMELINE = "Riot hat für dieses Match keine Timeline.";
    private static final String NO_RIOT_ID = "Für diesen Spieler kennt Riot keine Riot-ID.";
    private static final String BOT = "Für KI-Spieler gibt es kein Profil.";

    /** So viele Anfragen bleiben beim Nachholen für Klicks des Nutzers frei. */
    private static final int RESERVED_REQUESTS = 20;

    private final FileCache cache;
    private final String platformId;
    private final Riot riot;

    private MatchDetails(FileCache cache, String platformId, Riot riot) {
        this.cache = cache;
        this.platformId = platformId;
        this.riot = riot;
    }

    /**
     * @param platformId nur für die Einträge im {@link RiotIdIndex}
     * @param riot       Riot an der Plattform des Matches, {@code null}, wenn die Riot-API nicht eingerichtet ist
     */
    public static MatchDetails of(FileCache cache, String platformId, Riot riot) {
        return new MatchDetails(cache, platformId, riot);
    }

    // ------------------------------------------------------------------ Naht zu Riot

    /** Was die Match-Ansicht von Riot braucht; im Betrieb über den Riot-Client, im Test eine Attrappe. */
    public interface Riot {

        /** Bremst Riots Rate-Limit so, dass {@code requests} Anfragen mindestens die Meldeschwelle lang warten müssten? */
        boolean throttled(int requests);

        /**
         * match-v5: das ganze MatchDto.
         *
         * @param retry {@code false}, wenn es auch ohne die Antwort geht: dann bei Rate-Limit oder Fehler sofort scheitern
         */
        JsonNode match(String id, boolean retry) throws IOException;

        /** match-v5 timeline: das ganze TimelineDto; {@code retry} wie in {@link #match}. */
        JsonNode timeline(String id, boolean retry) throws IOException;

        /** account-v1: Konto zu einer PUUID. */
        RiotAccount accountByPuuid(String puuid) throws IOException;
    }

    // ------------------------------------------------------------------ Ergebnisse und Fehler

    /** Aktuelle Riot-ID eines Teilnehmers (Feldnamen wie in der JSON-Antwort). */
    public record RiotIdRef(String riotId, String platform) {
    }

    /** Verlauf eines Matches und dazu die Wertung je Spieler und Messpunkt (leer ohne gespeicherte Teilnehmer). */
    public record Timeline(String id, List<Integer> times, List<MatchTimeline.Player> players,
                           List<MatchTimeline.Event> events, Map<Integer, List<Double>> scores) {
    }

    /** Riot oder der Cache kennt das Gesuchte nicht (404); die Meldung ist für die Anzeige gedacht. */
    public static final class NotFound extends RuntimeException {
        NotFound(String message) {
            super(message);
        }
    }

    /** Für KI-Spieler gibt es kein Profil. */
    public static final class BotPlayer extends RuntimeException {
        BotPlayer() {
            super(BOT);
        }
    }

    /** Das Modul bräuchte Riot, die Riot-API ist aber nicht eingerichtet; den Hinweis dazu kennt der Aufrufer. */
    public static final class RiotNotConfigured extends RuntimeException {
        RiotNotConfigured() {
            super("Riot-API nicht eingerichtet");
        }
    }

    // ------------------------------------------------------------------ Teilnehmer

    /**
     * Alle Teilnehmer: aus dem Cache, sonst ein match-v5-Aufruf (dann gespeichert). Mit {@code expand} wird ein
     * gespeicherter Stand ohne erweiterte Werte neu geladen. Geht das nicht (Riot nicht eingerichtet, Rate-Limit, offline,
     * Riot kennt es nicht mehr oder meldet einen Fehler), bleibt es ohne Meldung beim alten Stand; nur nach einem
     * Abbruch ({@code cancelled}) wird der Fehler weitergereicht. Ebenso kommt mit {@code expand} das Gold nach 15 Minuten
     * für die Wertung dazu (einmal je Match ein Timeline-Aufruf).
     *
     * @param viewed angezeigte Konten (PUUIDs, hervorgehoben)
     * @param own    eigene Konten (PUUIDs)
     * @throws NotFound         Riot kennt das Match nicht mehr
     * @throws RiotNotConfigured nichts gespeichert und Riot nicht eingerichtet
     */
    public MatchParticipants.View participants(String id, Set<String> viewed, Set<String> own, boolean expand,
                                               BooleanSupplier cancelled) throws IOException {
        Optional<JsonNode> stored = storedParticipants(id);
        if (stored.isPresent() && expand && !MatchParticipants.isDetailed(stored.get())) {
            stored = Optional.of(upgrade(id, stored.get(), cancelled));
        }
        JsonNode participants = stored.isPresent() ? stored.get() : fetch(id, MATCH_GONE);
        if (expand) {
            try {
                participants = withLaneGold(id, participants);
            } catch (NotFound | IOException e) {
                // Ohne Timeline gilt die Wertung ohne diesen Wert.
                if (cancelled.getAsBoolean() && e instanceof IOException io) {
                    throw io;
                }
            }
        }
        return MatchParticipants.view(id, participants, viewed, own);
    }

    /**
     * Holt das Gold nach 15 Minuten für gespeicherte Matches nach, der Reihe nach. Hört ohne Meldung auf, sobald
     * abgebrochen wurde, Riot einen Fehler meldet oder weniger als {@value #RESERVED_REQUESTS} Anfragen ohne Warten frei sind.
     */
    public void loadLaneGold(List<String> ids, BooleanSupplier cancelled) {
        for (String id : ids) {
            if (cancelled.getAsBoolean() || riot == null || riot.throttled(RESERVED_REQUESTS)) {
                return;
            }
            try {
                Optional<JsonNode> stored = MatchParticipants.read(cache, id);
                if (stored.isPresent()) {
                    withLaneGold(id, stored.get());
                }
            } catch (NotFound e) {
                // Riot hat für dieses Match keine Timeline: weiter mit dem nächsten.
            } catch (IOException e) {
                return;
            }
        }
    }

    /** Ergänzt das Gold nach 15 Minuten, wenn die Wertung es braucht und es ohne Warten zu haben ist. */
    private JsonNode withLaneGold(String id, JsonNode stored) throws IOException {
        if (!MatchRating.lacksLaneGold(MatchParticipants.view(id, stored, Set.of(), Set.of()), stored.path("gameMode").asText(""))) {
            return stored;
        }
        Optional<MatchTimeline.View> timeline = MatchTimeline.read(cache, id);
        if (timeline.isEmpty() && (riot == null || riot.throttled(1))) {
            return stored;
        }
        return MatchParticipants.withGold15(cache, id, stored, timeline.isPresent() ? timeline.get() : storedTimeline(id, false));
    }

    /**
     * Aktuelle Riot-ID des Teilnehmers auf Platz {@code slot}. Gespeichert wird nichts neu aufgerüstet. Bremst das
     * Rate-Limit, wird ohne account-v1 die zuletzt bekannte Riot-ID genommen (gespeichertes Profil, sonst die aus dem
     * Match), damit ein gespeicherter Spieler sofort aus dem Cache erscheint (Nutzerwunsch 05.12.2026); sie wird im
     * {@link RiotIdIndex} vermerkt.
     *
     * @throws BotPlayer         der Platz ist ein KI-Spieler oder unbekannt
     * @throws NotFound          Riot kennt Match oder Spieler nicht mehr oder liefert keine Riot-ID
     * @throws RiotNotConfigured Riot wäre nötig, ist aber nicht eingerichtet
     */
    public RiotIdRef playerRiotId(String id, int slot) throws IOException {
        Optional<JsonNode> cached = storedParticipants(id);
        JsonNode stored = cached.isPresent() ? cached.get() : fetch(id, PLAYER_GONE);
        String puuid = MatchParticipants.puuid(stored, slot).orElseThrow(BotPlayer::new);
        // Erst jetzt: Ein gespeichertes Match mit KI-Spieler antwortet auch ohne Key.
        requireRiot();
        try {
            if (riot.throttled(1)) {
                Optional<String> known = knownRiotId(stored, slot, puuid);
                if (known.isPresent()) {
                    return new RiotIdRef(known.get(), platformId);
                }
            }
            RiotAccount account = riot.accountByPuuid(puuid);
            RiotIdIndex.put(cache, platformId, account.gameName(), account.tagLine(), puuid, System.currentTimeMillis());
            if (account.gameName().isBlank()) {
                throw new NotFound(NO_RIOT_ID);
            }
            return new RiotIdRef(account.gameName() + "#" + account.tagLine(), platformId);
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new NotFound(PLAYER_GONE);
            }
            throw e;
        }
    }

    /** Gespeicherte Teilnehmer; ein Treffer zählt als benutzt (Änderungszeit für das Aufräumen). */
    private Optional<JsonNode> storedParticipants(String id) {
        Optional<JsonNode> stored = MatchParticipants.read(cache, id);
        if (stored.isPresent()) {
            cache.touch(FileCache.GLOBAL, MatchParticipants.cacheKey(id));
        }
        return stored;
    }

    /** match-v5-Abruf und Speichern; {@code gone} ist die Meldung, wenn Riot das Match nicht mehr kennt. */
    private JsonNode fetch(String id, String gone) throws IOException {
        requireRiot();
        try {
            JsonNode info = riot.match(id, true).path("info");
            MatchParticipants.tryStore(cache, id, info);
            return MatchParticipants.compact(info);
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new NotFound(gone);
            }
            throw e;
        }
    }

    /**
     * Lädt ein ohne erweiterte Werte gespeichertes Match neu. Geht das nicht, bleibt es ohne Meldung beim alten Stand;
     * nach einem Abbruch wird der Fehler weitergereicht.
     */
    private JsonNode upgrade(String id, JsonNode old, BooleanSupplier cancelled) throws IOException {
        if (riot == null || riot.throttled(1)) {
            return old;
        }
        try {
            JsonNode info = riot.match(id, false).path("info");
            if (info.path("participants").isEmpty()) {
                return old;
            }
            MatchParticipants.tryStore(cache, id, info);
            return MatchParticipants.compact(info);
        } catch (IOException e) {
            if (cancelled.getAsBoolean()) {
                throw e;
            }
            return old;
        }
    }

    /**
     * Zuletzt bekannte Riot-ID eines Teilnehmers ohne Riot-Aufruf: aus seinem gespeicherten Profil, sonst wie im Match
     * gespeichert. Wird im Index vermerkt, damit die folgende Abfrage den gespeicherten Stand findet.
     */
    private Optional<String> knownRiotId(JsonNode stored, int slot, String puuid) {
        Optional<StoredProfile> profile = HistoryStore.shared(cache, puuid).profile();
        JsonNode player = stored.path("players").path(slot);
        String name = profile.map(StoredProfile::name).orElse(player.path("name").asText(""));
        String tag = profile.map(StoredProfile::tag).orElse(player.path("tag").asText(""));
        if (name.isBlank() || tag.isBlank()) {
            return Optional.empty();
        }
        RiotIdIndex.put(cache, platformId, name, tag, puuid, System.currentTimeMillis());
        return Optional.of(name + "#" + tag);
    }

    // ------------------------------------------------------------------ Timeline

    /**
     * Verlauf eines Matches: aus dem Cache (auch ohne Key), sonst ein match-v5-Aufruf (dann gespeichert). Die Wertung
     * braucht die gespeicherten Teilnehmer (beim Aufklappen geladen), sonst bleibt sie leer.
     *
     * @throws NotFound          Riot hat für das Match keine Timeline
     * @throws RiotNotConfigured nichts gespeichert und Riot nicht eingerichtet
     */
    public Timeline timeline(String id) throws IOException {
        MatchTimeline.View view = storedTimeline(id, true);
        Map<Integer, List<Double>> scores = MatchParticipants.read(cache, id)
                .map(stored -> MatchRating.curve(MatchParticipants.view(id, stored, Set.of(), Set.of()),
                        stored.path("gameMode").asText(""), view))
                .orElse(Map.of());
        return new Timeline(id, view.times(), view.players(), view.events(), scores);
    }

    private MatchTimeline.View storedTimeline(String id, boolean retry) throws IOException {
        Optional<MatchTimeline.View> stored = MatchTimeline.read(cache, id);
        if (stored.isPresent()) {
            cache.touch(FileCache.GLOBAL, MatchTimeline.cacheKey(id));
            return stored.get();
        }
        requireRiot();
        try {
            MatchTimeline.View view = MatchTimeline.compact(id, riot.timeline(id, retry))
                    .orElseThrow(() -> new NotFound(NO_TIMELINE));
            MatchTimeline.tryStore(cache, view);
            return view;
        } catch (RiotApiException e) {
            if (e.isNotFound()) {
                throw new NotFound(NO_TIMELINE);
            }
            throw e;
        }
    }

    private void requireRiot() {
        if (riot == null) {
            throw new RiotNotConfigured();
        }
    }
}
