package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.testutil.Await;
import com.leaguetool.testutil.Browser;
import com.leaguetool.testutil.Page;
import com.leaguetool.util.Json;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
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

    /** Draft-Optionen überdauern einen Neustart, das Brett nicht; ungültige gespeicherte Werte ergeben den Standard. */
    @Test
    void draftOptionsSurviveARestart() throws Exception {
        Path file = server.context().settings().uiStateFile();
        page.click("Draft").see("0 von 10 Picks").click("Champion wählen").type("ahri").enter().see("1 von 10 Picks");
        page.eval("""
                (() => {
                  const select = document.querySelector('select[aria-label="Mindest-Pickrate"]');
                  select.value = '0.02';
                  select.dispatchEvent(new Event('change', { bubbles: true }));
                  return true;
                })()""");
        page.click("Draft-Optionen").click("Bilanz rollenunabhängig").click("Ähnliche Champions einrechnen");
        Await.until("Draft-Optionen gespeichert", () -> {
            if (!Files.isRegularFile(file)) {
                return false; // erstes Speichern steht noch aus
            }
            JsonNode saved = Json.MAPPER.readTree(Files.readString(file)).path("draftOptions");
            return saved.path("ownAnyRole").asBoolean() && !saved.path("similarChampions").asBoolean(true)
                    && saved.path("minPickRate").asText().equals("0.02");
        });

        restart();
        page.click("Draft").see("0 von 10 Picks").see("Ohne ähnliche Champions").see("Bilanz rollenunabhängig");
        assertEquals("0.02", minPickRate());
        assertNoProblems();

        Files.writeString(file, "{\"draftOptions\":{\"minPickRate\":\"7\",\"ownAnyRole\":\"ja\",\"similarChampions\":null}}");
        restart();
        page.click("Draft").see("0 von 10 Picks").gone("Bilanz rollenunabhängig").gone("Ohne ähnliche Champions");
        assertEquals("auto", minPickRate());
        assertNoProblems();
    }

    /** Schließt die Seite und öffnet sie mit dem gespeicherten Zustand neu. */
    private void restart() throws Exception {
        page.close();
        page = browser.open(server.restartUrl());
        page.see("Patch 26.22 geladen");
    }

    private String minPickRate() {
        return page.eval("document.querySelector('select[aria-label=\"Mindest-Pickrate\"]').value").asText();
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

    /** Lange Match-Listen rendern nur Zeilen in der Nähe, sehen aber beim Scrollen und Suchen aus wie die ganze Liste. */
    @Test
    void longListsRenderOnlyRowsNearTheView() {
        page.eval("""
                (async () => {
                  const { html, render } = await import('/vendor/htm-preact.js');
                  const { LongList } = await import('/js/ui.js');
                  const host = document.createElement('div');
                  host.className = 'page';
                  host.id = 'long';
                  host.style.cssText = 'position:fixed;inset:0;height:600px;z-index:99';
                  document.body.append(host);
                  const items = Array.from({ length: 500 }, (_, i) => i);
                  const row = (i) => html`<button type="button" key=${i} class="long-row" style=${`height:${i > 11 && i < 14 ? 60 : 40}px;flex:none`}>Zeile ${i}</button>`;
                  render(html`<${LongList} name="test" cls="match-list" items=${items} row=${row} keeps=${(i) => i === 255} />`, host);
                  return true;
                })()""");
        page.see("Zeile 9").see("Zeile 25");
        assertTrue(page.eval("document.querySelectorAll('.long-row').length").asInt() < 150);
        assertEquals(500 * 45 - 5 + 40, page.eval("document.querySelector('#long > div').offsetHeight").asInt(), "Höhe der ganzen Liste");
        assertTrue(page.text().contains("Zeile 255"), "aufgeklappte Zeilen bleiben stehen");

        page.eval("(() => { document.querySelector('#long').scrollTop = 350 * 45; return true; })()");
        page.see("Zeile 355").gone("Zeile 25 ");
        assertTrue(page.eval("document.querySelectorAll('.long-row').length").asInt() < 150);
        assertEquals(500 * 45 - 5 + 40, page.eval("document.querySelector('#long > div').offsetHeight").asInt(),
                "Platzhalter behalten die gemessene Höhe");

        page.press("f", 70, 2).see("Zeile 137");
        assertEquals(500, page.eval("document.querySelectorAll('.long-row').length").asInt(), "zum Suchen steht alles da");
        assertNoProblems();
    }
}
