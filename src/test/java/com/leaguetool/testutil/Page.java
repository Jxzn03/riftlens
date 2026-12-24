package com.leaguetool.testutil;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Eine Seite im {@link Browser}. Bedient wird sie wie von einem Menschen: Elemente werden über sichtbaren Text oder ihre
 * Beschriftung gefunden und mit echten Maus- und Tastaturereignissen benutzt, nie über Klassen oder interne Namen.
 * Jeder Schritt wartet, bis er möglich ist.
 */
public final class Page implements AutoCloseable {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    /** Hilfsfunktionen in der Seite: sichtbare Elemente und ihr Name (Beschriftung, sonst Text). */
    private static final String HELPERS = """
            (() => {
              const clean = (s) => (s || '').replace(/\\s+/g, ' ').trim();
              const visible = (e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
              const name = (e) => clean(e.getAttribute('aria-label') || e.innerText || e.placeholder || '');
              const controls = 'button,a,select,input,label,summary,[role=button],[role=tab],[role=radio],[role=option],[role=link],[role=switch],[role=checkbox]';
              const scope = () => { const d = [...document.querySelectorAll('[role=dialog],[role=alertdialog]')].filter(visible); return d.length ? d[d.length - 1] : document.body; };
              const find = (text, root) => {
                const all = [...(root || scope()).querySelectorAll(controls)].filter((e) => visible(e) && !e.disabled);
                return all.find((e) => name(e) === text) || all.find((e) => clean(e.innerText) === text)
                  || all.find((e) => name(e).startsWith(text)) || all.find((e) => name(e).includes(text) || clean(e.innerText).includes(text));
              };
              const point = (e) => {
                e.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' });
                const r = e.getBoundingClientRect(); const x = r.x + r.width / 2; const y = r.y + r.height / 2;
                const hit = document.elementFromPoint(x, y);
                return hit && (e === hit || e.contains(hit) || hit.contains(e)) ? { x, y } : null;
              };
              const text = (t) => [...scope().querySelectorAll('*')].filter((e) => visible(e) && clean(e.innerText) === t).pop();
              return { clean, visible, name, find, text, point, scope };
            })()""";

    private final Browser browser;
    private final String session;
    private final String context;
    private final List<String> problems = new CopyOnWriteArrayList<>();

    Page(Browser browser, String session, String context) {
        this.browser = browser;
        this.session = session;
        this.context = context;
    }

    String session() {
        return session;
    }

    String context() {
        return context;
    }

    /** Fehler der Browser-Konsole und unbehandelte Ausnahmen seit dem Öffnen. */
    public List<String> problems() {
        return List.copyOf(problems);
    }

    void event(String method, JsonNode params) {
        switch (method) {
            case "Runtime.exceptionThrown" -> problems.add("Ausnahme: "
                    + params.path("exceptionDetails").path("exception").path("description").asText(params.toString()));
            case "Runtime.consoleAPICalled" -> {
                if ("error".equals(params.path("type").asText())) {
                    problems.add("console.error: " + params.path("args"));
                }
            }
            case "Log.entryAdded" -> {
                JsonNode entry = params.path("entry");
                if ("error".equals(entry.path("level").asText())) {
                    problems.add(entry.path("text").asText() + " " + entry.path("url").asText());
                }
            }
            default -> { }
        }
    }

    /** Wertet einen Ausdruck in der Seite aus; {@code h} sind die Hilfsfunktionen. */
    public JsonNode eval(String expression) {
        JsonNode result = browser.send(session, "Runtime.evaluate", Map.of("returnByValue", true, "awaitPromise", true,
                "expression", "(() => { const h = " + HELPERS + "; return (" + expression + "); })()"));
        if (result.has("exceptionDetails")) {
            throw new IllegalStateException(expression + ": " + result.path("exceptionDetails"));
        }
        return result.path("result").path("value");
    }

    /** Sichtbarer Text der ganzen Seite. */
    public String text() {
        return eval("h.clean(document.body.innerText)").asText();
    }

    private JsonNode await(String what, String expression) {
        long end = System.nanoTime() + TIMEOUT.toNanos();
        while (true) {
            JsonNode value;
            try {
                value = eval(expression);
            } catch (IllegalStateException e) {
                value = null; // Seite lädt gerade
            }
            if (value != null && !value.isMissingNode() && !value.isNull() && !(value.isBoolean() && !value.asBoolean())) {
                return value;
            }
            if (System.nanoTime() > end) {
                throw new AssertionError(what + " nach " + TIMEOUT.toSeconds() + " s nicht da. Probleme: " + problems
                        + "\nSichtbar: " + text());
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    private static String quote(String text) {
        return Json.write(text);
    }

    /** Wartet auf sichtbaren Text. */
    public Page see(String text) {
        await("Text „" + text + "“", "h.clean(document.body.innerText).toLowerCase().includes(" + quote(text.toLowerCase(Locale.ROOT)) + ")");
        return this;
    }

    /** Wartet, bis der Text nicht mehr zu sehen ist. */
    public Page gone(String text) {
        await("Verschwinden von „" + text + "“", "!h.clean(document.body.innerText).toLowerCase().includes("
                + quote(text.toLowerCase(Locale.ROOT)) + ")");
        return this;
    }

    /** Klickt das Bedienelement mit diesem Namen, im offenen Dialog, sonst auf der Seite. */
    public Page click(String name) {
        return clickAt("Element „" + name + "“", "(() => { const e = h.find(" + quote(name) + "); return e && h.point(e); })()");
    }

    /** Klickt auf sichtbaren Text, z. B. eine Tabellenzeile, die kein eigenes Bedienelement ist. */
    public Page clickText(String text) {
        return clickAt("Text „" + text + "“", "(() => { const e = h.text(" + quote(text) + "); return e && h.point(e); })()");
    }

    /** Klickt an die Stelle, die der Ausdruck als {@code {x, y}} liefert. */
    private Page clickAt(String what, String expression) {
        JsonNode at = await(what, expression);
        for (String type : List.of("mouseMoved", "mousePressed", "mouseReleased")) {
            browser.send(session, "Input.dispatchMouseEvent", Map.of("type", type, "x", at.path("x").asDouble(), "y", at.path("y").asDouble(),
                    "button", "mouseMoved".equals(type) ? "none" : "left", "clickCount", "mouseMoved".equals(type) ? 0 : 1));
        }
        return this;
    }

    /** Lässt den Browser Anfragen, deren Adresse so beginnt, mit diesem JSON beantworten; der Server sieht sie nicht. */
    public Page answer(String path, String json) {
        eval("(() => { const real = window.realFetch || window.fetch; window.realFetch = real;"
                + " window.fetch = (url, options) => (String(url).startsWith(" + quote(path) + ")"
                + " ? Promise.resolve(new Response(" + quote(json) + ")) : real(url, options)); return true; })()");
        return this;
    }

    /** Hebt {@link #answer} auf. */
    public Page answerNormally() {
        eval("(() => { window.fetch = window.realFetch; return true; })()");
        return this;
    }

    /** Schreibt in das gerade aktive Eingabefeld. */
    public Page type(String text) {
        await("aktives Eingabefeld", "document.activeElement && document.activeElement.matches('input,textarea')");
        browser.send(session, "Input.insertText", Map.of("text", text));
        return this;
    }

    public Page press(String key, int code, int modifiers) {
        for (String type : List.of("keyDown", "keyUp")) {
            browser.send(session, "Input.dispatchKeyEvent", Map.of("type", type, "key", key, "windowsVirtualKeyCode", code,
                    "modifiers", modifiers));
        }
        return this;
    }

    public Page enter() {
        return press("Enter", 13, 0);
    }

    @Override
    public void close() {
        // Sonst speichert die Seite beim Schließen noch ihren Zustand, womöglich erst während des nächsten Tests.
        eval("window.fetch = () => new Promise(() => {}), true");
        browser.closePage(this);
    }
}
