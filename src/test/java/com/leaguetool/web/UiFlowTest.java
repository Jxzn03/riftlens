package com.leaguetool.web;

import com.leaguetool.testutil.Await;
import com.leaguetool.testutil.Browser;
import com.leaguetool.testutil.Page;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Die wichtigsten Abläufe der Oberfläche in einem echten Browser ohne Fenster gegen den echten Server mit festen
 * Beispieldaten ({@link UiServer}), ohne Netz. Geprüft wird nur, was ein Nutzer sieht und anklickt, damit die Tests
 * auch für eine neue Oberfläche gelten. Ohne Edge oder Chrome werden sie übersprungen.
 */
class UiFlowTest {

    @TempDir
    static Path home;
    private static UiServer server;
    private static Browser browser;

    private Page page;

    @BeforeAll
    static void startBrowser() throws Exception {
        Optional<Path> executable = Browser.find();
        Assumptions.assumeTrue(executable.isPresent(), "Weder Edge noch Chrome gefunden: Tests der Oberfläche übersprungen.");
        server = UiServer.start(home);
        browser = Browser.start(executable.get());
    }

    @AfterAll
    static void stopBrowser() {
        if (browser != null) {
            browser.close();
        }
        if (server != null) {
            server.close();
        }
    }

    @BeforeEach
    void openApp() throws Exception {
        page = browser.open(server.url());
        page.see("Patch 26.22 geladen");
    }

    @AfterEach
    void closePage() {
        page.close();
    }

    private void assertNoProblems() {
        assertEquals(List.of(), page.problems(), "Fehler in der Konsole");
    }

    @Test
    void everyTabOpensWithoutConsoleErrors() {
        page.click("Draft").see("Dein Team").see("Beste Picks");
        page.click("Champions").see("3 von 3 Champions").see("Aatrox");
        page.click("Items").see("Rabadon's Deathcap");
        page.click("Simulator").see("Champion wählen").see("Dummy").see("Squishy");
        page.click("Summoner").see("Gib eine Riot-ID ein");
        assertNoProblems();
    }

    @Test
    void quickSearchOpensAnItem() {
        page.press("k", 75, 2).type("zhonya").see("3250 Gold").enter();
        page.see("Baut aus").see("In den Build");
        assertNoProblems();
    }

    @Test
    void itemsTabSharesTheBuildWithTheSimulator() {
        page.click("Items").see("Build-Rechner").click("Item hinzufügen").type("rabadon").enter().see("3.500 Gold");
        page.click("Zum Simulator").see("3.500 Gold");
        assertNoProblems();
    }

    @Test
    void championOpensWithDetails() {
        page.click("Champions").clickText("Ahri").see("Orb of Deception").click("Match-Statistik").see("579.664 Spiele").see("Core-Build");
        assertNoProblems();
    }

    @Test
    void draftPickBringsSuggestions() {
        page.click("Draft").see("0 von 10 Picks").click("Champion wählen").type("ahri").enter();
        page.see("1 von 10 Picks").see("Top 5 für dein Team");
        assertNoProblems();
    }

    @Test
    void championDetailsOpenAsAWindow() {
        page.click("Champions").clickText("Ahri").see("Orb of Deception").click("Im Detail").see("Fähigkeiten: Ahri");
        page.click("In den Simulator").gone("Fähigkeiten: Ahri").see("Gegner überlebt");
        assertNoProblems();
    }

    @Test
    void simulatorFightsADummy() {
        page.click("Simulator").click("Champion wählen (Ich)").type("ahri").enter().see("Gegner überlebt");
        page.click("Item hinzufügen").type("rabadon").enter().see("3.500 Gold");
        page.click("Item hinzufügen").type("zhonya").enter().see("6.750 Gold");
        page.click("Basiswerte").see("Alle Level").see("pro Level").click("Werte").see("Fähigkeitsstärke").click("Level-Verlauf").see("Schaden je Level");
        assertNoProblems();
    }

    @Test
    void simulatorFightsAnotherChampion() {
        page.click("Simulator").click("Champion wählen (Ich)").type("ahri").enter().see("Gegner überlebt");
        page.click("Champion").see("Gegner wählen").click("Champion wählen (Gegner)").type("aatrox").enter();
        page.click("Duell").see("Schaden des Gegners").see("Gegner beginnt");
        assertNoProblems();
    }

    @Test
    void enemyGetsTheUsualRunesAndItems() {
        page.click("Simulator").see("Squishy").click("Champion").click("Champion wählen (Gegner)").type("ahri").enter();
        page.see("Gold"); // Core-Build des Gegners
        page.click("Runen bearbeiten (Gegner)").see("Verrechnete Werte"); // erscheint nur mit gewählten Runen
        assertNoProblems();
    }

    @Test
    void matchOpensWithBothTeams() {
        page.click("Summoner").click("Riot-ID, z. B. Name#EUW").type(UiServer.RIOT_ID).click("Abfragen");
        page.see("Level 321");
        page.clickText("Sieg").see("Blaues Team").see("Rotes Team").see("Mitspieler 9");
        assertNoProblems();
    }

    @Test
    void settingsAreSaved() {
        page.click("Optionen").see("Offline-Modus");
        assertFalse(server.context().settings().updateCheckEnabled());
        page.click("Beim Start nach Updates suchen").click("Speichern").see("Einstellungen gespeichert");
        assertTrue(server.context().settings().updateCheckEnabled());
        assertNoProblems();
    }

    @Test
    void brokenViewShowsAHintAndLeavesTheRestUsable() throws Exception {
        page.click("Simulator").see("Squishy").answer("/api/battle", "{\"me\":null,\"fight\":{\"mine\":null}}");
        page.click("Champion wählen (Ich)").type("ahri").enter();
        page.see("Diese Ansicht konnte nicht angezeigt werden");

        page.click("Champions").see("3 von 3 Champions").gone("Diese Ansicht konnte nicht angezeigt werden");
        page.click("Simulator").see("Diese Ansicht konnte nicht angezeigt werden");

        page.answerNormally().click("Neu laden").see("geladen").click("Erneut versuchen").see("Gegner überlebt");
        Await.until("Fehler im Protokoll", () -> server.log().contains("Fehler in der Oberfläche (render, simulator): TypeError"));
        assertFalse(server.log().contains("Ahri"), server.log());
    }

    @Test
    void logFolderIsReachableFromTheSettings() {
        page.click("Optionen").see("wird nie automatisch verschickt").click("Protokollordner öffnen");
        assertNoProblems();
    }

    /** Ein Programmfehler beim Verarbeiten einer Antwort sieht für den Nutzer wie ein Ladefehler aus, muss aber ins Protokoll. */
    @Test
    void errorsWhileReadingAnAnswerAreLogged() throws Exception {
        page.click("Summoner").answer("/api/summoner?", "null");
        page.click("Riot-ID, z. B. Name#EUW").type(UiServer.RIOT_ID).click("Abfragen");
        Await.until("Fehler im Protokoll", () -> server.log().contains("Fehler in der Oberfläche (error, summoner): TypeError"));
        assertFalse(server.log().contains("Testspieler"), server.log());
    }
}
