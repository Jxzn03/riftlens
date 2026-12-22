package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.config.AppSettings;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Die eigenen Konten an ihrer Schnittstelle: echter Cache im Temp-Ordner, Riot nur als Attrappe, nie live. */
class OwnAccountBookTest {

    private static final long RATE_LIMITED = SummonerLookup.RATE_LIMIT_NOTICE_SECONDS * 1_000_000_000L;
    private static final String RATE_NOTE = "Riots Rate-Limit bremst gerade: Ränge und Mastery Points sind vom Stand der letzten Abfrage.";

    private static final AppSettings.OwnAccount MAIN = new AppSettings.OwnAccount("Haupt#EUW", "euw1", "p1");
    private static final AppSettings.OwnAccount SMURF = new AppSettings.OwnAccount("Zweit#EUW", "euw1", "p2");
    private static final AppSettings.OwnAccount NA = new AppSettings.OwnAccount("Dritt#NA1", "na1", "p3");

    @TempDir
    Path home;

    private FileCache cache;
    private final FakeRiot riot = new FakeRiot();

    private FileCache cache() {
        if (cache == null) {
            cache = new FileCache(home);
        }
        return cache;
    }

    private OwnAccountBook book(AppSettings.OwnAccount... accounts) {
        return OwnAccountBook.of(List.of(accounts), cache(), riot);
    }

    private static RankedEntry rank(String queue, String tier) {
        return new RankedEntry(queue, tier, "II", 50, 10, 8, 10.0 / 18, null);
    }

    private static Mastery mastery(int champion, long points) {
        return new Mastery(champion, 7, points, 1L, 0, 0, 0, 0, List.of(), Map.of(), 0, null);
    }

    /** Historie mit {@code matches} Spielen (Kennung je Konto) und, wenn angegeben, dem gespeicherten Profil. */
    private void store(String puuid, int matches, StoredProfile profile) throws Exception {
        SummonerHistory history = new SummonerHistory(puuid);
        for (int i = 0; i < matches; i++) {
            ObjectNode info = Json.MAPPER.createObjectNode().put("queueId", 420).put("gameMode", "CLASSIC").put("gameDuration", 1800)
                    .put("gameCreation", 1_700_000_000_000L + i).put("gameEndTimestamp", 1_700_000_000_000L + i);
            ArrayNode participants = info.putArray("participants");
            participants.addObject().put("puuid", puuid).put("teamId", 100).put("championId", 103).put("championName", "Ahri")
                    .put("win", true).put("kills", 5).put("deaths", 1).put("assists", 3);
            for (int foe = 0; foe < 4; foe++) {
                participants.addObject().put("puuid", "foe-" + foe).put("teamId", 200)
                        .put("riotIdGameName", "Foe").put("riotIdTagline", "X");
            }
            assertTrue(history.add(puuid + "_" + i, info));
        }
        if (profile != null) {
            history.setProfile(profile);
        }
        cache().writeBytes(FileCache.GLOBAL, SummonerHistory.cacheKey(puuid), history.changedGzip());
    }

    private static StoredProfile profile(String name, RankedEntry ranked, Mastery... mastery) {
        return new StoredProfile(name, "EUW", 30, 1, 1L, List.of(ranked), List.of(mastery));
    }

    /** Riot als Attrappe: Wartezeit, Ergebnis oder Fehler je PUUID, dazu das Protokoll der Aufrufe. */
    private static final class FakeRiot implements OwnAccountBook.RiotPort {
        long nanos;
        final Map<String, Fetched> results = new HashMap<>();
        final Map<String, FetchFailed> failures = new HashMap<>();
        final List<String> waitChecks = new ArrayList<>();
        final List<String> fetched = new ArrayList<>();

        @Override
        public long nanosUntilAvailable(String platformId, int requests) {
            waitChecks.add(platformId + ":" + requests);
            return nanos;
        }

        @Override
        public Fetched fetch(String platformId, String puuid) throws FetchFailed {
            fetched.add(puuid);
            if (failures.containsKey(puuid)) {
                throw failures.get(puuid);
            }
            return results.get(puuid);
        }
    }

    @Nested
    @DisplayName("Konto erkennen und Zeilen anderer Konten")
    class Questions {

        @Test
        void ownAccountIsRecognisedByPuuidAndBlankNeverMatches() {
            OwnAccountBook book = book(new AppSettings.OwnAccount("Alt#EUW", "euw1", "p1"), SMURF);

            assertTrue(book.isOwn("p1"), "Riot-ID hat sich geändert, die PUUID nicht");
            assertFalse(book.isOwn("p9"));
            assertFalse(book.isOwn(""));
            assertFalse(book.isOwn(" "));
            assertFalse(book.isOwn(null));
            assertEquals(Set.of("p1", "p2"), book.puuids());
        }

        @Test
        void otherRowsAreEmptyForAForeignAccountAndOtherwiseOnlyFromTheOtherAccounts() throws Exception {
            store("p1", 2, null);
            store("p2", 1, null);
            store("p3", 3, null);
            OwnAccountBook book = book(MAIN, SMURF, NA);

            assertEquals(List.of(), book.otherRows("fremd"), "bei fremden Konten fließen eigene Spiele nie ein");
            assertEquals(List.of(), book.otherRows(""));
            assertEquals(4, book.otherRows("p1").size(), "Zweit (1) und Dritt (3), nicht das angesehene Konto");
            assertEquals(3, book.otherRows("p3").size(), "Haupt (2) und Zweit (1)");
            assertEquals(List.of(), book(MAIN).otherRows("p1"), "ein einzelnes Konto hat keine anderen");
        }

        @Test
        void accountsOfASnapshotAreImmutable() {
            List<AppSettings.OwnAccount> source = new ArrayList<>(List.of(MAIN));
            OwnAccountBook book = OwnAccountBook.of(source, cache(), null);
            source.add(SMURF);

            assertEquals(List.of(MAIN), book.accounts(), "spätere Änderungen der Quelle wirken nicht");
            assertThrows(UnsupportedOperationException.class, () -> book.accounts().add(SMURF));
            assertSame(book.accounts(), book.accounts());
        }
    }

    @Nested
    @DisplayName("Konten hinzufügen und entfernen")
    class Changes {

        @Test
        void withReplacesTheSamePuuidInPlaceEvenWhenTheListIsFull() {
            List<AppSettings.OwnAccount> full = IntStream.range(0, AppSettings.MAX_OWN_ACCOUNTS)
                    .mapToObj(i -> new AppSettings.OwnAccount("K" + i + "#EUW", "euw1", "p" + i)).toList();
            OwnAccountBook book = OwnAccountBook.of(full, cache(), null);
            AppSettings.OwnAccount renamed = new AppSettings.OwnAccount("Neu#EUW", "euw1", "p3");

            OwnAccountBook next = book.with(renamed);

            assertEquals(AppSettings.MAX_OWN_ACCOUNTS, next.accounts().size());
            assertEquals(renamed, next.accounts().get(3), "bleibt an seiner Stelle");
            assertEquals("K3#EUW", book.accounts().get(3).riotId(), "der alte Schnappschuss bleibt unverändert");
        }

        @Test
        void withAppendsNewAccountsAndTheLimitOnlyAppliesToThem() {
            assertEquals(List.of(MAIN, SMURF), book(MAIN).with(SMURF).accounts());

            List<AppSettings.OwnAccount> full = IntStream.range(0, AppSettings.MAX_OWN_ACCOUNTS)
                    .mapToObj(i -> new AppSettings.OwnAccount("K" + i + "#EUW", "euw1", "p" + i)).toList();
            OwnAccountBook book = OwnAccountBook.of(full, cache(), null);

            OwnAccountBook.LimitReached e = assertThrows(OwnAccountBook.LimitReached.class, () -> book.with(new AppSettings.OwnAccount("Neu#EUW", "euw1", "neu")));
            assertEquals("Höchstens " + AppSettings.MAX_OWN_ACCOUNTS + " eigene Konten möglich.", e.getMessage());
        }

        @Test
        void withoutMatchesTheRiotIdIgnoringCaseAndThePlatformOnlyWhenGiven() {
            AppSettings.OwnAccount euw = new AppSettings.OwnAccount("Name#EUW", "euw1", "p1");
            AppSettings.OwnAccount na = new AppSettings.OwnAccount("Name#EUW", "na1", "p2");
            OwnAccountBook book = book(euw, na, SMURF);

            assertEquals(List.of(SMURF), book.without("name#euw", "").accounts(), "ohne Plattform: alle mit dieser Riot-ID");
            assertEquals(List.of(na, SMURF), book.without("NAME#EUW", "euw1").accounts());
            assertEquals(List.of(na, SMURF), book.without("Name#EUW", "EUW1").accounts(), "Plattform wie bisher klein geschrieben");
            assertEquals(List.of(euw, na, SMURF), book.without("Name#EUW", "kr").accounts(), "andere Plattform trifft nichts");
            assertEquals(3, book.accounts().size(), "der alte Schnappschuss bleibt unverändert");
        }
    }

    @Nested
    @DisplayName("own(): Bilanz aus dem Cache")
    class Own {

        @Test
        void ownCountsStoredMatchesPerAccountAndNamesAccountsWithoutStoredMastery() throws Exception {
            store("p1", 2, profile("Haupt", rank("Solo/Duo", "Gold"), mastery(103, 250_000), mastery(1, 10_000)));
            store("p2", 1, null);
            OwnAccountBook book = book(MAIN, SMURF);

            OwnAccountBook.Own own = book.own();

            assertEquals(List.of(new OwnAccountBook.AccountMatches("Haupt#EUW", "euw1", 2),
                    new OwnAccountBook.AccountMatches("Zweit#EUW", "euw1", 1)), own.accounts());
            assertEquals(AppSettings.MAX_OWN_ACCOUNTS, own.max());
            assertEquals(3, own.matchRows().size());
            assertEquals(List.of(103, 1), own.mastery().stream().map(Mastery::championKey).toList());
            assertEquals(List.of("Zweit#EUW"), own.missing());
            assertEquals(List.of(), riot.fetched, "own() liest nur den Cache");
            assertEquals(List.of(), riot.waitChecks);
        }

        @Test
        void ownWithoutAnyStoredMasteryHasNone() throws Exception {
            store("p1", 1, null);

            OwnAccountBook.Own own = book(MAIN).own();

            assertNull(own.mastery());
            assertEquals(List.of("Haupt#EUW"), own.missing());
            OwnAccountBook.Own empty = book().own();
            assertEquals(List.of(), empty.accounts());
            assertNull(empty.mastery());
        }
    }

    @Nested
    @DisplayName("combined(): gemeinsame Sicht")
    class Combined {

        @Test
        void combinedWithoutAccountsThrowsNoAccounts() {
            OwnAccountBook.NoAccounts e = assertThrows(OwnAccountBook.NoAccounts.class, () -> book().combined());
            assertEquals("Noch keine eigenen Konten festgelegt. Ein Konto abfragen und „Als mein Konto festlegen“ wählen.", e.getMessage());
        }

        @Test
        void combinedFetchesRanksAndMasteryPerAccountInOrderAndMergesThem() throws Exception {
            store("p1", 2, null);
            store("p2", 1, null);
            riot.results.put("p1", new OwnAccountBook.RiotPort.Fetched(List.of(rank("Solo/Duo", "Gold")), List.of(mastery(103, 100_000))));
            riot.results.put("p2", new OwnAccountBook.RiotPort.Fetched(List.of(rank("Flex", "Silver")), List.of(mastery(103, 20_000), mastery(1, 5_000))));

            OwnAccountBook.Combined combined = book(MAIN, SMURF).combined();

            assertNull(combined.riotNote());
            assertEquals(List.of("p1", "p2"), riot.fetched, "nacheinander, ein Abruf je Konto");
            assertEquals(List.of("euw1:2", "euw1:2"), riot.waitChecks, "vor jedem Konto: Platz für beide Aufrufe?");
            SummonerLookup.Data data = combined.data();
            assertEquals("Alle meine Konten", data.gameName());
            assertEquals(List.of("Haupt#EUW", "Zweit#EUW"), data.ranked().stream().map(RankedEntry::account).toList());
            assertEquals(120_000L, data.mastery().getFirst().points(), "Punkte beider Konten zusammen");
            assertEquals(3, data.matches().size());
            assertEquals(MatchOverview.MIN_SHARED_GAMES, data.minSharedGames());
            assertEquals(List.of(new OwnAccountBook.AccountMatches("Haupt#EUW", "euw1", 2),
                    new OwnAccountBook.AccountMatches("Zweit#EUW", "euw1", 1)), combined.accounts(), "Zeilen je Konto der Übersicht");
        }

        @Test
        void combinedFallsBackToTheStoredProfileWithoutFetchingWhileRateLimited() throws Exception {
            store("p1", 1, profile("Haupt", rank("Solo/Duo", "Gold"), mastery(103, 250_000)));
            riot.nanos = RATE_LIMITED;

            OwnAccountBook.Combined combined = book(MAIN).combined();

            assertEquals(RATE_NOTE, combined.riotNote());
            assertEquals(List.of(), riot.fetched, "im Rate-Limit kein Riot-Aufruf");
            assertEquals(List.of("Gold"), combined.data().ranked().stream().map(RankedEntry::tier).toList());
            assertEquals("Haupt#EUW", combined.data().ranked().getFirst().account());
            assertEquals(250_000L, combined.data().mastery().getFirst().points());
        }

        @Test
        void combinedWaitsLessThanTheNoticeThresholdIsStillFetched() throws Exception {
            store("p1", 1, null);
            riot.nanos = RATE_LIMITED - 1;
            riot.results.put("p1", new OwnAccountBook.RiotPort.Fetched(List.of(), List.of()));

            assertNull(book(MAIN).combined().riotNote());
            assertEquals(List.of("p1"), riot.fetched);
        }

        @Test
        void combinedAfterARejectedKeyDoesNotAskRiotForTheRemainingAccounts() throws Exception {
            store("p1", 1, profile("Haupt", rank("Solo/Duo", "Gold"), mastery(103, 1_000)));
            store("p2", 1, profile("Zweit", rank("Flex", "Silver"), mastery(1, 2_000)));
            store("p3", 1, null);
            riot.failures.put("p1", new OwnAccountBook.RiotPort.FetchFailed("Riot lehnt den API-Key ab (403).", true));

            OwnAccountBook.Combined combined = book(MAIN, SMURF, NA).combined();

            assertEquals(List.of("p1"), riot.fetched, "nach dem abgelehnten Key kein weiterer Aufruf");
            assertEquals(List.of("euw1:2"), riot.waitChecks, "auch die Wartezeit wird nicht mehr erfragt");
            assertEquals("Ränge und Mastery Points teils vom Stand der letzten Abfrage: Riot lehnt den API-Key ab (403)."
                    + " Nichts gespeichert für Dritt#NA1.", combined.riotNote());
            assertEquals(List.of("Haupt#EUW", "Zweit#EUW"), combined.data().ranked().stream().map(RankedEntry::account).toList(),
                    "beide gespeicherten Profile werden genutzt");
        }

        @Test
        void combinedAfterAnOtherFailureStillAsksTheNextAccount() throws Exception {
            store("p1", 1, profile("Haupt", rank("Solo/Duo", "Gold"), mastery(103, 1_000)));
            store("p2", 1, null);
            riot.failures.put("p1", new OwnAccountBook.RiotPort.FetchFailed("Zeitüberschreitung", false));
            riot.results.put("p2", new OwnAccountBook.RiotPort.Fetched(List.of(rank("Flex", "Silver")), List.of(mastery(1, 2_000))));

            OwnAccountBook.Combined combined = book(MAIN, SMURF).combined();

            assertEquals(List.of("p1", "p2"), riot.fetched);
            assertEquals("Ränge und Mastery Points teils vom Stand der letzten Abfrage: Zeitüberschreitung", combined.riotNote());
            assertEquals(List.of("Gold", "Silver"), combined.data().ranked().stream().map(RankedEntry::tier).toList());
        }

        @Test
        void combinedNamesAccountsWithoutAStoredProfile() throws Exception {
            store("p1", 1, profile("Haupt", rank("Solo/Duo", "Gold")));
            riot.nanos = RATE_LIMITED;

            OwnAccountBook.Combined combined = book(MAIN, SMURF, NA).combined();

            assertEquals(RATE_NOTE + " Nichts gespeichert für Zweit#EUW, Dritt#NA1.", combined.riotNote());
            assertEquals(List.of("Haupt#EUW"), combined.data().ranked().stream().map(RankedEntry::account).toList());
        }

        @Test
        void combinedWithoutRiotExplainsItAndNeverTouchesRiot() throws Exception {
            store("p1", 2, profile("Haupt", rank("Solo/Duo", "Gold"), mastery(103, 250_000)));

            OwnAccountBook.Combined combined = OwnAccountBook.of(List.of(MAIN), cache(), null).combined();

            assertEquals("Ränge und Meisterschaft nur mit aktivierter Riot-API; Matches kommen aus dem Speicher.", combined.riotNote());
            assertEquals(List.of(), combined.data().ranked(), "ohne Riot auch keine gespeicherten Ränge, wie bisher");
            assertEquals(2, combined.data().matches().size());
            assertEquals(List.of(new OwnAccountBook.AccountMatches("Haupt#EUW", "euw1", 2)), combined.accounts());
        }
    }
}
