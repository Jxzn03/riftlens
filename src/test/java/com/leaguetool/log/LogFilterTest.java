package com.leaguetool.log;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogFilterTest {

    private static final String HOME = "C:\\Users\\Max Mustermann";
    private static final String PUUID = "Xy7_kQ2mNp-9aBcDeFgHiJkLmNoPqRsTuVwXyZ0123456789abcdefghijklmnopqrstuvwx";
    private static final String KEY = "RGAPI-0a1b2c3d-4e5f-6789-abcd-ef0123456789";

    private final LogFilter filter = new LogFilter(HOME);

    @BeforeEach
    void key() {
        filter.secret(() -> Optional.of(KEY));
    }

    /** Ausnahme mit einem Stapel aus den genannten Klassen. */
    private static <T extends Throwable> T thrownIn(T error, String... classes) {
        StackTraceElement[] stack = new StackTraceElement[classes.length];
        for (int i = 0; i < classes.length; i++) {
            stack[i] = new StackTraceElement(classes[i], "run", "Code.java", i + 1);
        }
        error.setStackTrace(stack);
        return error;
    }

    private static void assertWithout(String text, String... secrets) {
        for (String secret : secrets) {
            assertFalse(text.contains(secret), () -> "enthält \"" + secret + "\": " + text);
        }
    }

    @Nested
    @DisplayName("Riot-Key")
    class Keys {

        @Test
        void keyInTextUrlAndHeaderIsRemoved() {
            for (String raw : List.of("Key " + KEY + " abgelehnt",
                    "GET https://euw1.api.riotgames.com/lol/status?api_key=" + KEY,
                    "Kopfzeilen X-Riot-Token: " + KEY + ", Accept: application/json",
                    "Cookie: session=" + KEY, "apiKey=" + KEY)) {
                assertWithout(filter.text(raw), KEY, "0a1b2c3d", "ef0123456789");
            }
        }

        @Test
        void unknownRiotKeysAreRemovedByTheirPrefix() {
            assertWithout(filter.text("alter Key RGAPI-ffffffff-eeee war falsch"), "ffffffff", "eeee");
        }

        @Test
        void configuredKeyWithoutPrefixIsReplacedLiterally() {
            filter.secret(() -> Optional.of("mein+geheimer/key 42"));
            assertEquals("Wert <Key> abgelehnt", filter.text("Wert mein+geheimer/key 42 abgelehnt"));
            assertWithout(filter.text("q mein%2Bgeheimer%2Fkey+42 x"), "geheimer");
            String trace = filter.throwable(thrownIn(new IOException("mein+geheimer/key 42"), "a.B"));
            assertWithout(trace, "geheimer");
        }

        @Test
        void previousKeyStaysHiddenAfterAChange() {
            filter.secret(() -> Optional.of("erster-schluessel"));
            filter.text("x");
            filter.secret(() -> Optional.of("zweiter-schluessel"));
            assertWithout(filter.text("erster-schluessel und zweiter-schluessel"), "erster", "zweiter");
        }

        @Test
        void failingFilterWritesAFixedTextOnly() {
            filter.secret(() -> {
                throw new IllegalStateException("kaputt");
            });
            assertEquals(LogFilter.FAILED, filter.text("Spieler Faker " + KEY));
            assertWithout(filter.throwable(new IOException("Faker")), "Faker");
            assertEquals(List.of(new LogFilter.ErrorLine(LogFilter.FAILED, false)), filter.errorLines("Faker"));
        }

        @Test
        void tokensAndCookiesAreRemoved() {
            assertWithout(filter.text("Set-Cookie: lt_session_1234=abc123; Path=/"), "abc123");
            assertWithout(filter.text("lt_session_1234=abc123 abgelaufen"), "abc123");
            assertWithout(filter.text("Authorization: Basic cmlvdDpnZWhlaW0="), "cmlvd");
            assertWithout(filter.text("mit Bearer abcdefghij123 und token=zzz999"), "abcdefghij123", "zzz999");
        }
    }

    @Nested
    @DisplayName("Ausnahmen mit Nutzerdaten")
    class Private {

        @Test
        void textsFromPrivateCodeAreOmittedButClassAndStackRemain() {
            for (String origin : List.of("com.leaguetool.summoner.SummonerLookup", "com.leaguetool.data.riot.RiotApiClient",
                    "com.leaguetool.data.lcu.LcuClient", "com.leaguetool.data.lolalytics.LolalyticsClient",
                    "com.leaguetool.data.opgg.OpggLaneClient", "com.leaguetool.draft.DraftAnalyzer",
                    "com.leaguetool.stats.lolalytics.LolalyticsReport", "com.leaguetool.web.SummonerEndpoint",
                    "com.leaguetool.web.DraftEndpoint", "com.leaguetool.web.FearlessEndpoint",
                    "com.leaguetool.web.LaneEndpoint", "com.leaguetool.web.PoolEndpoint",
                    "com.leaguetool.web.ClientSyncEndpoint", "com.leaguetool.web.BoardInput",
                    "com.leaguetool.web.MatchRiotPort", "com.leaguetool.web.LiveGameRiotPort",
                    "com.leaguetool.web.StatsEndpoint", "com.leaguetool.web.RiotApiPort")) {
                String out = filter.throwable(thrownIn(new IOException("Hide on bush und Aatrox"), "java.x.Y", origin));
                assertTrue(out.contains("java.io.IOException: " + LogFilter.OMITTED), out);
                assertTrue(out.contains("at " + origin + ".run(Code.java:2)"), out);
                assertWithout(out, "Hide on bush", "Aatrox");
            }
        }

        @Test
        void riotIdsWithSpacesUmlautsAndHangulNeverAppear() {
            for (String id : List.of("Hide on bush#KR1", "Müller Größe#EUW", "페이커 선수#KR1", "Name#12345")) {
                String out = filter.throwable(thrownIn(new IllegalStateException("Unbekannt: " + id), "a.B"));
                assertTrue(out.contains(LogFilter.OMITTED), out);
                assertWithout(out, id.substring(0, id.indexOf('#')));
                assertEquals(LogFilter.OMITTED, filter.text("Abfrage für " + id));
            }
        }

        @Test
        void quotedNamesInNumberFormatAreRemoved() {
            NumberFormatException e = assertThrows(NumberFormatException.class, () -> Integer.parseInt("Hide on bush"));
            String out = filter.throwable(e);
            assertTrue(out.contains("For input string: \"…\""), out);
            assertWithout(out, "Hide", "bush");
        }

        @Test
        void quotesAreRemovedFromFirstToLast() {
            assertEquals("a \"…\" d", filter.text("a \"Faker\" und \"Chovy\" d"));
            assertEquals("x „…“ y", filter.text("x „Faker“ y"));
            assertEquals("Feld '…' fehlt", filter.text("Feld 'Faker' fehlt"));
            // Ungerade Anzahl: offen, was zitiert ist, also fällt alles ab dem ersten Zeichen weg.
            assertEquals("Text \"…", filter.text("Text \"O'Neil\" fehlt"));
            assertEquals("Kaputt: \"…", filter.text("Kaputt: \"Faker ohne Ende"));
            assertWithout(filter.text("a \"x\" b \"Faker " + "lang ".repeat(3000)), "Faker");
        }

        @Test
        void jacksonTextsAreAlwaysOmitted() {
            JsonProcessingException e = assertThrows(JsonProcessingException.class,
                    () -> Json.MAPPER.readTree("{\"name\": Faker}"));
            String out = filter.throwable(e);
            assertTrue(out.contains(LogFilter.OMITTED), out);
            assertWithout(out, "Faker");
            // auch als Ursache einer anderen Ausnahme
            String wrapped = filter.throwable(thrownIn(new IOException("Antwort mit Faker", e), "a.B"));
            assertWithout(wrapped, "Faker");
        }

        @Test
        void apiExceptionsAndExceptionsWithoutStackAreOmitted() throws Exception {
            Constructor<?> constructor = Class.forName("com.leaguetool.web.ApiException")
                    .getDeclaredConstructor(int.class, String.class);
            constructor.setAccessible(true);
            RuntimeException api = (RuntimeException) constructor.newInstance(502, "Faker nicht gefunden");
            assertWithout(filter.throwable(api), "Faker");
            assertWithout(filter.throwable(thrownIn(new IOException("Faker"))), "Faker");
        }

        @Test
        void oneSensitiveLinkHidesAllTextsIncludingSuppressedOnes() {
            IOException inner = thrownIn(new IOException("innen Faker"), "com.leaguetool.summoner.MatchDetails");
            IOException outer = thrownIn(new IOException("außen Chovy", inner), "a.B");
            String out = filter.throwable(outer);
            assertWithout(out, "Faker", "Chovy");
            assertTrue(out.contains("Ursache: java.io.IOException: " + LogFilter.OMITTED), out);

            IOException main = thrownIn(new IOException("außen Chovy"), "a.B");
            main.addSuppressed(thrownIn(new IllegalStateException("Faker"), "com.leaguetool.draft.Draft"));
            out = filter.throwable(main);
            assertWithout(out, "Faker", "Chovy");
            assertTrue(out.contains("Unterdrückt: java.lang.IllegalStateException"), out);
        }

        @Test
        void aPrivateCallerInTheSuppressedStackHidesTheText() {
            Throwable e = thrownIn(new IllegalArgumentException("Illegal character: https://x.y/Hide on bush/KR1"), "java.net.URI");
            e.addSuppressed(thrownIn(new IOException("Aufrufer"), "com.leaguetool.data.riot.RiotApiClient"));
            String text = filter.throwable(e);
            assertWithout(text, "bush", "KR1");
            assertTrue(text.contains("com.leaguetool.data.riot.RiotApiClient"), text);
        }

        @Test
        void answersOfForeignServersAreCutOff() {
            assertEquals("HTTP 404 für https://ddragon.leagueoflegends.com",
                    filter.text("HTTP 404 für https://ddragon.leagueoflegends.com/cdn/Ahri.json: <title>Ahri/LoL - Not Found</title>"));
            assertEquals("Wiki-API-Fehler", filter.text("Wiki-API-Fehler: Bad title Ahri/Orb of Deception"));
        }

        @Test
        void twoUnquotedPathsAreBothShortened() {
            assertWithout(filter.text("Cannot run C:\\Users\\Fa ker\\msedge.exe (in directory C:\\Users\\Fa ker): error=2"), "Fa ker");
        }

        @Test
        void suppressedExceptionsAppearWithoutTheirText() {
            IOException main = thrownIn(new IOException("harmlos"), "a.B");
            main.addSuppressed(thrownIn(new IllegalStateException("Faker"), "a.C"));
            String out = filter.throwable(main);
            assertTrue(out.contains("java.io.IOException: harmlos"), out);
            assertWithout(out, "Faker");
        }

        @Test
        void causeCyclesAndDeepChainsEnd() {
            IOException a = thrownIn(new IOException("a"), "a.B");
            IOException b = thrownIn(new IOException("b", a), "a.B");
            a.initCause(b);
            assertTrue(filter.throwable(a).contains("Kreis"));

            Throwable deep = thrownIn(new IOException("Ebene 0"), "a.B");
            for (int i = 1; i <= 9; i++) {
                deep = thrownIn(new IOException("Ebene " + i, deep), "a.B");
            }
            String out = filter.throwable(deep);
            assertTrue(out.contains("Ebene 4"), out);
            assertFalse(out.contains("Ebene 3"), out);
            assertTrue(out.contains("weitere ausgelassen"), out);
        }
    }

    @Nested
    @DisplayName("Reine JVM-Texte")
    class Jvm {

        /** Selbst aus heiklem Code bleiben diese Texte: Sie nennen nur Namen aus dem Programm. */
        private String inSummoner(Throwable e) {
            return filter.throwable(thrownIn(e, "com.leaguetool.summoner.MatchRating"));
        }

        @Test
        @SuppressWarnings("null")
        void realJvmMessagesAreKept() {
            String none = null;
            int[] one = new int[1];
            Object text = "a";
            for (RuntimeException e : List.of(
                    assertThrows(NullPointerException.class, () -> none.length()),
                    assertThrows(ArrayIndexOutOfBoundsException.class, () -> one[5] = 0),
                    assertThrows(ClassCastException.class, () -> System.out.println((Integer) text)))) {
                String out = inSummoner(e);
                assertTrue(out.contains(e.getClass().getName() + ": " + e.getMessage()), out);
            }
            assertTrue(inSummoner(new NoClassDefFoundError("com/leaguetool/web/Dto"))
                    .contains(": com/leaguetool/web/Dto"));
            assertTrue(inSummoner(new ClassNotFoundException("com.leaguetool.web.Dto"))
                    .contains(": com.leaguetool.web.Dto"));
        }

        @Test
        void theFormIsCheckedNotOnlyTheClass() {
            for (Throwable e : List.of(new NullPointerException("Cannot find player Faker"),
                    new NullPointerException("Cannot invoke \"Faker\""),
                    new NullPointerException("Faker"),
                    new IndexOutOfBoundsException("Index 3 out of bounds for length 1 of Faker"),
                    new ClassCastException("class Faker cannot be cast to class Chovy"),
                    new NoClassDefFoundError("Faker"),
                    new ClassNotFoundException("Faker Chovy"))) {
                String out = inSummoner(e);
                assertTrue(out.contains(LogFilter.OMITTED), out);
                assertWithout(out, "Faker");
            }
        }
    }

    @Nested
    @DisplayName("Pfade, Adressen, Kennungen")
    class Paths {

        @Test
        void homeAndUserFoldersAreShortened() {
            assertEquals("~/.leaguetool/settings.properties: Zugriff verweigert",
                    filter.text(HOME + "\\.leaguetool\\settings.properties: Zugriff verweigert"));
            assertEquals("~user/…/draft-archive.json", filter.text("C:\\Users\\Erika\\Desktop\\x\\draft-archive.json"));
            assertEquals("~user/.leaguetool/ui-state.json", filter.text("/home/erika/.leaguetool/ui-state.json"));
            assertWithout(filter.text("Zugriff auf " + HOME.toLowerCase() + "\\geheim"), "mustermann", "geheim");
            assertWithout(filter.text("\\\\server\\Faker\\Chovy.txt fehlt"), "Faker", "Chovy");
            assertWithout(filter.text("file:///C:/Users/Erika Muster/Faker.json"), "Erika", "Muster", "Faker");
        }

        @Test
        void bothPathsOfAFailedMoveAreShortened() {
            String out = filter.text(HOME + "\\.leaguetool\\Faker.tmp -> " + HOME
                    + "\\.leaguetool\\settings.properties: Zugriff verweigert");
            assertEquals("~/.leaguetool/<Datei>.tmp -> ~/.leaguetool/settings.properties: Zugriff verweigert", out);
        }

        @Test
        void onlyKnownFileNamesRemain() {
            String cache = HOME + "\\.leaguetool\\cache\\_global\\riot\\history\\" + PUUID + ".json.gz";
            assertEquals("~/.leaguetool/cache/_global/riot/history/<Datei>.gz", filter.text(cache));
            assertEquals("riot/history/<Datei>.gz", filter.text("riot/history/" + PUUID + ".json.gz"));
            assertEquals("cache/_global/lolalytics/…/<Datei>.json",
                    filter.text("cache/_global/lolalytics/aatrox/build/top.json"));
            assertEquals("Bild <Datei>.png fehlt", filter.text("Bild Aatrox.png fehlt"));
            assertEquals("versions.json und settings.properties.bad",
                    filter.text("versions.json und settings.properties.bad"));
            assertEquals("riot/ids.json", filter.text("riot/ids.json"));
        }

        @Test
        void championsAndNamesInUrlsAreCutOff() {
            assertEquals("GET https://a1.lolalytics.com scheiterte", filter.text(
                    "GET https://a1.lolalytics.com/mega/?ep=build-team&c=aatrox&lane=top scheiterte"));
            assertWithout(filter.text("https://europe.api.riotgames.com/riot/account/v1/accounts/by-riot-id/Faker/KR1"),
                    "Faker", "KR1", "by-riot-id");
            assertEquals("https://host.test", filter.text("https://nutzer:passwort@host.test/x"));
            assertWithout(filter.text("Ziel ?name=Faker&tag=KR1"), "Faker", "KR1");
        }

        @Test
        void identifiersAreRemoved() {
            assertEquals("Spieler <Kennung> fehlt", filter.text("Spieler " + PUUID + " fehlt"));
            assertEquals("Match <Match> fehlt, <Match> auch", filter.text("Match EUW1_1234567 fehlt, KR_7654321 auch"));
            assertEquals("Datei <Datei>.gz", filter.text("Datei EUW1_1234567.json.gz"));
        }

        @Test
        void ownEndpointsKeepOnlyTheFirstPart() {
            assertEquals("GET /api/summoner", filter.text("GET /api/summoner"));
            assertEquals("GET /api/summoner/…", filter.text("GET /api/summoner/match/EUW1_1234567/player/3"));
            assertEquals("GET /api/champions/…", filter.text("GET /api/champions/Aatrox"));
        }

        @Test
        void ordinaryTextsStayReadable() {
            for (String text : List.of("Spieldaten geladen: Patch 16.24.1, offline nein",
                    "Ein-/Ausgabefehler und/oder HTTP/1.1 503", "Module:ItemData/data ist leer",
                    "RiftLens 3.0.0 gestartet 2026-12-24T12:00:00+01:00, Java 23.0.2+7-58, Windows 11 10.0",
                    "com.leaguetool.log.AppLog")) {
                assertEquals(text, filter.text(text));
            }
        }

        @Test
        void fileExceptionsLoseTheFileName() {
            NoSuchFileException e = new NoSuchFileException(HOME + "\\.leaguetool\\cache\\champion\\Aatrox.json");
            String out = filter.throwable(new UncheckedIOException(e));
            assertWithout(out, "Aatrox", "Mustermann");
            assertTrue(out.contains("<Datei>.json"), out);
        }
    }

    @Nested
    @DisplayName("Fehler der Oberfläche")
    class UserInterface {

        private String head(String message) {
            return filter.uiError("error", "draft", "TypeError", message, "").head()
                    .replace("Fehler in der Oberfläche (error, draft): TypeError: ", "");
        }

        private List<String> frames(String stack) {
            return filter.uiError("error", "draft", "Error", "", stack).frames();
        }

        @Test
        void knownMessagesOfTheEngineStayReadable() {
            for (String message : List.of("Cannot read properties of undefined (reading 'role')",
                    "Cannot set properties of null (setting 'role')", "data.items.map is not a function",
                    "data is not defined", "data is not iterable", "data is not a constructor",
                    "Cannot access 'data' before initialization", "Assignment to constant variable.",
                    "Maximum call stack size exceeded", "Invalid array length", "Failed to fetch",
                    "Cannot destructure property 'role' of 'data' as it is undefined.",
                    "Cannot destructure property 'role' of 'undefined' as it is undefined.",
                    "The requested module './core.js' does not provide an export named 'store'",
                    "The requested module '/js/core.js' does not provide an export named 'store'",
                    "The requested module '/vendor/htm-preact.js' does not provide an export named 'html'")) {
                assertEquals(message, head(message));
            }
        }

        @Test
        void prefixesAndAddressesAreCutOff() {
            assertEquals("Failed to fetch", head("Uncaught TypeError: Failed to fetch"));
            assertEquals("Failed to fetch", head("Uncaught (in promise) TypeError: Failed to fetch"));
            assertEquals("Failed to fetch dynamically imported module",
                    head("Failed to fetch dynamically imported module: http://127.0.0.1:5000/js/Faker.js"));
            assertEquals(LogFilter.OMITTED, head("Faker: Failed to fetch"));
        }

        @Test
        void onlyWordsOfTheShippedCodeSurviveAsIdentifiers() {
            // Unbekannt, groß geschrieben, nur in Texten einer JS-Datei (Champion) oder mit Leerzeichen
            for (String word : List.of("chovy", "Faker", "Aatrox", "aatrox", "DraftView", "Hide on bush", "0", "",
                    "RGAPI-abc", PUUID)) {
                assertEquals("Cannot read properties of undefined (reading '…')",
                        head("Cannot read properties of undefined (reading '" + word + "')"), word);
                assertEquals("Cannot access '…' before initialization",
                        head("Cannot access '" + word + "' before initialization"), word);
                assertEquals("Cannot destructure property '…' of '…' as it is null.",
                        head("Cannot destructure property '" + word + "' of '" + word + "' as it is null."), word);
            }
            assertEquals("data.….map is not a function", head("data.chovy.map is not a function"));
            assertEquals("… is not defined", head("Faker is not defined"));
            assertEquals("The requested module '…' does not provide an export named '…'",
                    head("The requested module './faker.js' does not provide an export named 'Faker'"));
            assertEquals("The requested module '…' does not provide an export named 'store'",
                    head("The requested module 'http://Faker/js/core.js' does not provide an export named 'store'"));
        }

        @Test
        void everythingElseIsOmitted() {
            for (String message : Arrays.asList(null, "", "Spieler Faker hat keine Daten", "Faker#KR1 is not a function",
                    "data[chovy] is not a function", "Hide on bush is not a function",
                    "Unexpected token 'F', \"Faker#KR1\" is not valid JSON",
                    "Cannot read properties of Faker (reading 'role')", "Failed to fetch Faker",
                    "Failed to fetch\nFaker", "Cannot read properties of undefined (reading 'role') Faker",
                    "data is not a function ".repeat(100))) {
                assertEquals(LogFilter.OMITTED, head(message), message);
            }
        }

        @Test
        void kindViewAndNameComeFromFixedLists() {
            assertEquals("Fehler in der Oberfläche (promise, simulator): RangeError: " + LogFilter.OMITTED,
                    filter.uiError("promise", "simulator", "RangeError", "", "").head());
            for (String raw : Arrays.asList(null, "", "Faker", "Draft", "error\nFaker")) {
                assertEquals("Fehler in der Oberfläche (unbekannt, unbekannt): Fehler: " + LogFilter.OMITTED,
                        filter.uiError(raw, raw, raw, raw, raw).head(), raw);
            }
        }

        @Test
        void stackFramesAreRebuiltWithoutHost() {
            assertEquals(List.of("at DraftView (/js/draft.js:12:34)", "at async loadData (/js/startup.js:1:2)",
                    "at /js/core.js:3:4", "at async /js/core.js:5:6", "at /js/draft.js:7:8",
                    "at /vendor/htm-preact.js:1:999"), frames("""
                    TypeError: Faker ist kaputt
                        at DraftView (http://127.0.0.1:5000/js/draft.js:12:34)
                        at async loadData (http://127.0.0.1:5000/js/startup.js:1:2)
                        at http://127.0.0.1:5000/js/core.js:3:4
                        at async http://127.0.0.1:5000/js/core.js:5:6
                        at Object.Faker [as chovy] (http://Faker:1/js/draft.js:7:8)
                        at zzq (/vendor/htm-preact.js:1:999)
                    """));
        }

        @Test
        void foreignFramesAndNamesNeverAppear() {
            List<String> frames = frames("""
                    at Faker (http://127.0.0.1:5000/js/draft.js:1:1)
                    at aatrox (/js/draft.js:2:2)
                    at DraftView (http://127.0.0.1:5000/js/Faker.js:3:3)
                    at DraftView (http://127.0.0.1:5000/js/faker.js:3:3)
                    at DraftView (http://127.0.0.1:5000/Faker/draft.js:3:3)
                    at DraftView (http://127.0.0.1:5000/js/draft.js?n=Faker:3:3)
                    at DraftView (http://127.0.0.1:5000/js/draft.js:Faker:3)
                    at Array.map (<anonymous>)
                    Faker at DraftView (/js/draft.js:4:4)
                    at DraftView (/js/draft.js:5:5) Faker
                    DraftView@http://127.0.0.1:5000/js/draft.js:6:6
                    """);
            assertEquals(List.of("at /js/draft.js:1:1", "at /js/draft.js:2:2"), frames);
        }

        @Test
        void stackIsLimitedAndHostileInputDoesNotStall() {
            assertEquals(15, frames("at /js/draft.js:1:1\n".repeat(100)).size());
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
                for (String unit : List.of("at ", "(", "a.", "at async ", "http://", ":1", "'")) {
                    filter.uiError("error", "draft", "Error", unit.repeat(20_000), "at " + unit.repeat(20_000));
                    head(unit.repeat(400 / unit.length()) + " is not a function");
                }
            });
        }
    }

    @Nested
    @DisplayName("Form der Ausgabe")
    class Shape {

        @Test
        void lineBreaksCannotFakeLogLines() {
            String out = filter.text("eins\r\n2026-12-24 ERROR zwei\u2028drei\u0007");
            assertFalse(out.contains("\n") || out.contains("\r") || out.contains("\u2028") || out.contains("\u0007"), out);
        }

        @Test
        void longTextsAreCutWithoutLeavingHalfAnIdentifier() {
            assertTrue(filter.text("wort ".repeat(5000)).length() <= 501);
            String out = filter.text("x ".repeat(3990) + "aaaaaaaaaaa " + PUUID);
            assertWithout(out, PUUID.substring(0, 20));
        }

        @Test
        void hostileTextsDoNotStallTheFilter() {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
                for (String unit : List.of("a.", "a/", "a\\", "C:\\", "?=", "a@", "x://", "\"", "-", "_1")) {
                    filter.text(unit.repeat(20_000));
                    filter.errorLines("at " + unit.repeat(20_000));
                }
                filter.throwable(thrownIn(new NullPointerException("Cannot invoke \"" + "a.".repeat(200)), "a.B"));
            });
        }

        @Test
        void stackIsLimitedButKeepsOwnFrames() {
            StackTraceElement[] stack = new StackTraceElement[60];
            for (int i = 0; i < stack.length; i++) {
                String owner = i >= 30 ? "com.leaguetool.web.WebServer" : "java.lib.Deep";
                stack[i] = new StackTraceElement(owner, "m" + i, "X.java", i);
            }
            IOException e = new IOException("x");
            e.setStackTrace(stack);
            List<String> frames = filter.throwable(e).lines().filter(l -> l.strip().startsWith("at ")).toList();
            assertEquals(20, frames.size());
            assertTrue(frames.get(7).contains(".m7("), frames.toString());
            assertTrue(frames.get(8).contains(".m30("), frames.toString());
            assertEquals("at java.lib.Deep.m0(X.java:0)", filter.topFrame(e));
        }

        @Test
        void errorLinesKeepStackAndClassOnly() {
            List<LogFilter.ErrorLine> lines = filter.errorLines("""
                    java.lang.RuntimeException: Spieler Faker
                    zweite Zeile mit Chovy
                    \tat app//com.leaguetool.web.WebServer.api(WebServer.java:1)
                    \t... 3 more
                    Caused by: java.io.IOException: Faker
                    Exception in thread "main" java.lang.IllegalStateException: Faker
                    """);
            assertEquals(List.of("java.lang.RuntimeException",
                    "at app//com.leaguetool.web.WebServer.api(WebServer.java:1)", "... 3 more",
                    "Caused by: java.io.IOException", "Exception in thread: java.lang.IllegalStateException"),
                    lines.stream().map(LogFilter.ErrorLine::text).toList());
        }

        @Test
        void plainErrorLinesAreTreatedLikeMessages() {
            assertEquals(List.of(new LogFilter.ErrorLine("WARNUNG: Datei <Datei>.json", false)),
                    filter.errorLines("WARNUNG: Datei Aatrox.json"));
            assertTrue(filter.errorLines("\tat Faker \"x\"").stream().noneMatch(LogFilter.ErrorLine::frame));
        }
    }
}
