package com.leaguetool.summoner;

import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Die eigenen Konten als unveränderlicher Schnappschuss und alles, was die Fachlogik dazu weiß: Erkennung nach PUUID
 * (die Riot-ID kann sich ändern, die PUUID nicht), Hinzufügen und Entfernen, die Bilanz aus dem Cache ({@link #own}) und
 * die Übersicht aller Konten ({@link #combined}) mit Rückfall aufs gespeicherte Profil. Gespeichert wird nicht hier:
 * Wer {@link #with} oder {@link #without} aufruft, schreibt {@link #accounts()} selbst in die Einstellungen.
 *
 * <p>Riot erreicht das Modul nur über {@link RiotPort}; {@code null} heißt „Riot-API nicht eingerichtet“. Die Konten
 * werden nacheinander abgefragt, je Konto höchstens zwei Aufrufe, und nie im Rate-Limit gewartet.
 */
public final class OwnAccountBook {

    private final List<AppSettings.OwnAccount> accounts;
    private final FileCache cache;
    private final RiotPort riot;

    private OwnAccountBook(List<AppSettings.OwnAccount> accounts, FileCache cache, RiotPort riot) {
        this.accounts = List.copyOf(accounts);
        this.cache = cache;
        this.riot = riot;
    }

    /** @param riot {@code null}, wenn die Riot-API nicht eingerichtet ist */
    public static OwnAccountBook of(List<AppSettings.OwnAccount> accounts, FileCache cache, RiotPort riot) {
        return new OwnAccountBook(accounts, cache, riot);
    }

    // ------------------------------------------------------------------ Naht zu Riot

    /** Was die Übersicht von Riot braucht; im Betrieb über den Riot-Client, im Test eine Attrappe. */
    public interface RiotPort {

        /** Wartezeit in Nanosekunden, bis {@code requests} Anfragen auf der Plattform ohne Warten möglich wären. */
        long nanosUntilAvailable(String platformId, int requests);

        /** Ränge (league-v4) und alle Meisterschaften (champion-mastery-v4) eines Kontos: zwei Aufrufe. */
        Fetched fetch(String platformId, String puuid) throws FetchFailed;

        record Fetched(List<RankedEntry> ranked, List<Mastery> mastery) {
        }

        /** Abruf gescheitert; {@link #getMessage()} ist die Meldung der Ursache, unverändert. */
        final class FetchFailed extends Exception {

            private final boolean keyRejected;

            public FetchFailed(String message, boolean keyRejected) {
                super(message);
                this.keyRejected = keyRejected;
            }

            /** Riot hat den Key abgelehnt (401/403): weitere Konten werden gar nicht erst gefragt. */
            public boolean keyRejected() {
                return keyRejected;
            }
        }
    }

    // ------------------------------------------------------------------ Ergebnisse

    /** Ein Konto mit der Zahl seiner gespeicherten Matches (Feldnamen wie in der JSON-Antwort). */
    public record AccountMatches(String riotId, String platform, long matches) {
    }

    /**
     * Eigene Konten für den Draft, nur aus dem Cache.
     *
     * @param matchRows Zeilen aller Konten (für die Matchup-Bilanz)
     * @param mastery   Mastery Points aller Konten zusammen, {@code null} ohne gespeicherte Punkte
     * @param missing   Konten ohne gespeicherte Mastery Points
     */
    public record Own(List<AccountMatches> accounts, int max, List<MatchRow> matchRows, List<Mastery> mastery,
                      List<String> missing) {
    }

    /**
     * Übersicht aller Konten: ein Profil wie bei einem einzelnen Konto, dazu die Konten.
     *
     * @param riotNote warum Ränge oder Meisterschaft fehlen oder nicht aktuell sind, sonst {@code null}
     */
    public record Combined(SummonerLookup.Data data, List<AccountMatches> accounts, String riotNote) {
    }

    /** Beim Hinzufügen eines neuen Kontos ist die Grenze erreicht. */
    public static final class LimitReached extends RuntimeException {
        LimitReached() {
            super("Höchstens " + AppSettings.MAX_OWN_ACCOUNTS + " eigene Konten möglich.");
        }
    }

    /** Die Übersicht braucht mindestens ein eigenes Konto. */
    public static final class NoAccounts extends RuntimeException {
        NoAccounts() {
            super("Noch keine eigenen Konten festgelegt. Ein Konto abfragen und „Als mein Konto festlegen“ wählen.");
        }
    }

    // ------------------------------------------------------------------ Fragen

    public List<AppSettings.OwnAccount> accounts() {
        return accounts;
    }

    /** Ist die PUUID eines der eigenen Konten? */
    public boolean isOwn(String puuid) {
        return puuid != null && !puuid.isBlank() && accounts.stream().anyMatch(a -> a.puuid().equals(puuid));
    }

    public Set<String> puuids() {
        return accounts.stream().map(AppSettings.OwnAccount::puuid).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Zeilen der anderen eigenen Konten, wenn {@code viewedPuuid} selbst eines ist (nur Cache); sonst leer, denn bei
     * fremden Konten fließen eigene Spiele nie in die Empfehlungen ein.
     */
    public List<MatchRow> otherRows(String viewedPuuid) {
        List<MatchRow> rows = new ArrayList<>();
        if (isOwn(viewedPuuid)) {
            for (AppSettings.OwnAccount a : accounts) {
                if (!a.puuid().equals(viewedPuuid)) {
                    rows.addAll(MatchOverview.rows(HistoryStore.shared(cache, a.puuid())));
                }
            }
        }
        return rows;
    }

    // ------------------------------------------------------------------ Ändern

    /**
     * Mit dem Konto: Dasselbe Konto (PUUID) ersetzt seinen alten Eintrag an derselben Stelle, z. B. nach einer
     * Namensänderung; sonst wird es angehängt. Die Grenze gilt nur für neue Konten.
     */
    public OwnAccountBook with(AppSettings.OwnAccount added) {
        List<AppSettings.OwnAccount> next = new ArrayList<>(accounts);
        int index = -1;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).puuid().equals(added.puuid())) {
                index = i;
            }
        }
        if (index >= 0) {
            next.set(index, added);
        } else if (next.size() >= AppSettings.MAX_OWN_ACCOUNTS) {
            throw new LimitReached();
        } else {
            next.add(added);
        }
        return new OwnAccountBook(next, cache, riot);
    }

    /** Ohne die Konten mit dieser Riot-ID (Groß-/Kleinschreibung egal); {@code platformIdOrEmpty} leer = jede Plattform. */
    public OwnAccountBook without(String riotId, String platformIdOrEmpty) {
        String platformId = platformIdOrEmpty == null ? "" : platformIdOrEmpty.toLowerCase(Locale.ROOT);
        List<AppSettings.OwnAccount> next = new ArrayList<>(accounts);
        next.removeIf(a -> a.riotId().equalsIgnoreCase(riotId) && (platformId.isEmpty() || a.platform().equals(platformId)));
        return new OwnAccountBook(next, cache, riot);
    }

    // ------------------------------------------------------------------ Bilanz und Übersicht

    /**
     * Eigene Konten, Zeilen und Mastery Points aller Konten (Haupt- und Zweitkonten zusammengezählt), nur aus dem
     * Cache, nie von Riot. {@link Own#missing} nennt Konten ohne gespeicherte Mastery Points.
     */
    public Own own() {
        List<MatchRow> matches = new ArrayList<>();
        List<AccountMatches> out = new ArrayList<>();
        List<List<Mastery>> masteries = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (AppSettings.OwnAccount a : accounts) {
            SummonerHistory history = HistoryStore.shared(cache, a.puuid());
            matches.addAll(MatchOverview.rows(history));
            List<Mastery> mastery = history.profile().map(StoredProfile::mastery).orElse(List.of());
            if (mastery.isEmpty()) {
                missing.add(a.riotId());
            } else {
                masteries.add(mastery);
            }
            out.add(new AccountMatches(a.riotId(), a.platform(), history.matches().size()));
        }
        return new Own(out, AppSettings.MAX_OWN_ACCOUNTS, matches,
                masteries.isEmpty() ? null : Mastery.combine(masteries), missing);
    }

    /**
     * Übersicht über alle eigenen Konten zusammen: Matches und Mitspieler nur aus dem Cache. Ist Riot eingerichtet,
     * kommen je Konto Ränge und Meisterschaft dazu (höchstens zwei Aufrufe, nacheinander). Bremst das Rate-Limit oder
     * schlägt der Abruf fehl, kommen beide aus dem gespeicherten Profil der letzten Abfrage, ohne zu warten; nach einem
     * abgelehnten Key wird Riot für die übrigen Konten nicht mehr gefragt.
     *
     * @throws NoAccounts ohne eigene Konten
     */
    public Combined combined() {
        if (accounts.isEmpty()) {
            throw new NoAccounts();
        }
        List<String> puuids = accounts.stream().map(AppSettings.OwnAccount::puuid).toList();
        MatchOverview overview = MatchOverview.combined(
                puuids.stream().map(puuid -> HistoryStore.shared(cache, puuid)).toList(), puuids);
        List<RankedEntry> ranked = new ArrayList<>();
        List<List<Mastery>> masteries = new ArrayList<>();
        String riotNote = null;
        if (riot == null) {
            riotNote = "Ränge und Meisterschaft nur mit aktivierter Riot-API; Matches kommen aus dem Speicher.";
        } else {
            List<String> missing = new ArrayList<>();
            boolean keyRejected = false;
            for (AppSettings.OwnAccount a : accounts) {
                if (!keyRejected) {
                    // Im Rate-Limit nicht warten: die Übersicht soll sofort erscheinen.
                    if (riot.nanosUntilAvailable(a.platform(), 2) >= SummonerLookup.RATE_LIMIT_NOTICE_SECONDS * 1_000_000_000L) {
                        riotNote = "Riots Rate-Limit bremst gerade: Ränge und Mastery Points sind vom Stand der letzten Abfrage.";
                    } else {
                        try {
                            RiotPort.Fetched fetched = riot.fetch(a.platform(), a.puuid());
                            masteries.add(fetched.mastery());
                            fetched.ranked().forEach(entry -> ranked.add(entry.forAccount(a.riotId())));
                            continue;
                        } catch (RiotPort.FetchFailed e) {
                            riotNote = "Ränge und Mastery Points teils vom Stand der letzten Abfrage: " + e.getMessage();
                            keyRejected = e.keyRejected();
                        }
                    }
                }
                Optional<StoredProfile> stored = HistoryStore.shared(cache, a.puuid()).profile();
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
        // Alle Konten gleich gewichtet: es gibt kein „angezeigtes“ Konto, das doppelt zählen könnte.
        SummonerLookup.Data data = new SummonerLookup.Data("Alle meine Konten", "", "", 0, null, ranked,
                Mastery.combine(masteries), overview.matches(), overview.mates(), MatchOverview.MIN_SHARED_GAMES,
                false, false, 0);
        return new Combined(data, accountRows, riotNote);
    }
}
