package com.leaguetool.log;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Was in den mitgelieferten JS-Dateien steht: ihre Pfade, die Wörter im Code und die darin definierten Namen. Nur daraus
 * darf {@link LogFilter} etwas aus einer Fehlermeldung der Oberfläche übernehmen. Kommentare, Texte und reguläre
 * Ausdrücke zählen nicht mit, sie können Champion- oder Spielernamen enthalten. Gelesen wird erst beim ersten Zugriff.
 *
 * @param files   Pfade wie {@code /js/draft.js}
 * @param words   alle Wörter im Code
 * @param defined Namen hinter {@code function}, {@code const}, {@code let} und {@code class}
 */
record UiSources(Set<String> files, Set<String> words, Set<String> defined) {

    static final String RESOURCE_ROOT = "/com/leaguetool/web";

    /** Ein Jar listet keine Ordner: Die Dateien stehen in {@code index.html} (Vorab-Laden und Einstieg). */
    private static final Pattern SCRIPT = Pattern.compile(
            "<(?:link rel=\"modulepreload\" href|script type=\"module\" src)=\"(/js/[a-z0-9-]++\\.js)\"");
    private static final Pattern WORD = Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*+");
    private static final Pattern DEFINITION = Pattern.compile(
            "(?<![\\p{L}\\p{N}_$.])(?:function|const|let|class)(?:\\s*+\\*\\s*+|\\s++)([\\p{L}_$][\\p{L}\\p{N}_$]*+)");
    /** Nach diesen Wörtern beginnt ein {@code /} einen regulären Ausdruck und ist keine Division. */
    private static final Set<String> BEFORE_REGEX = Set.of("return", "typeof", "case", "do", "else", "in", "of", "new",
            "delete", "void", "throw", "instanceof", "yield", "await");

    private static final class Shipped {
        private static final UiSources INSTANCE = load();
    }

    static UiSources shipped() {
        return Shipped.INSTANCE;
    }

    private static UiSources load() {
        Set<String> files = new LinkedHashSet<>();
        Set<String> words = new LinkedHashSet<>();
        Set<String> defined = new LinkedHashSet<>();
        Matcher script = SCRIPT.matcher(read("/index.html"));
        while (script.find()) {
            String file = script.group(1);
            files.add(file);
            String code = scan(read(file)).code();
            WORD.matcher(code).results().forEach(word -> words.add(word.group()));
            DEFINITION.matcher(code).results().forEach(definition -> defined.add(definition.group(1)));
        }
        return new UiSources(Set.copyOf(files), Set.copyOf(words), Set.copyOf(defined));
    }

    /** Inhalt einer mitgelieferten Datei; fehlt sie, leer (dann bleibt eben nichts aus ihr stehen). */
    static String read(String path) {
        try (InputStream in = UiSources.class.getResourceAsStream(RESOURCE_ROOT + path)) {
            return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    /** Code ohne Kommentare und Literale; {@code complete}: am Ende war nichts mehr offen. */
    record Scan(String code, boolean complete) {
    }

    /**
     * Einfacher Durchlauf durch JavaScript: Zeichenketten, Text in Template-Literalen (der Code in {@code ${…}} bleibt),
     * Kommentare und reguläre Ausdrücke werden zu Leerzeichen.
     */
    static Scan scan(String js) {
        StringBuilder code = new StringBuilder(js.length());
        // Klammertiefe der umgebenden Ebenen, je offenem ${…} eine.
        Deque<Integer> outer = new ArrayDeque<>();
        int depth = 0;
        boolean template = false;
        boolean complete = true;
        // Ob das Letzte ein Wert war; dann ist ein folgendes / eine Division.
        boolean value = false;
        int length = js.length();
        int i = 0;
        while (i < length) {
            char c = js.charAt(i);
            char next = i + 1 < length ? js.charAt(i + 1) : 0;
            if (template) {
                if (c == '\\') {
                    i += 2;
                } else if (c == '`') {
                    template = false;
                    value = true;
                    i++;
                } else if (c == '$' && next == '{') {
                    template = false;
                    outer.push(depth);
                    depth = 0;
                    value = false;
                    code.append(' ');
                    i += 2;
                } else {
                    i++;
                }
                continue;
            }
            if (c == '/' && next == '/') {
                int end = js.indexOf('\n', i);
                i = end < 0 ? length : end;
            } else if (c == '/' && next == '*') {
                int end = js.indexOf("*/", i + 2);
                complete &= end >= 0;
                i = end < 0 ? length : end + 2;
                code.append(' ');
            } else if (c == '"' || c == '\'') {
                int end = literalEnd(js, i);
                complete &= end >= 0;
                i = end < 0 ? length : end + 1;
                value = true;
                code.append(' ');
            } else if (c == '/' && !value && literalEnd(js, i) >= 0) {
                i = literalEnd(js, i) + 1;
                while (i < length && Character.isLetter(js.charAt(i))) {
                    i++; // Flags
                }
                value = true;
                code.append(' ');
            } else if (c == '`') {
                template = true;
                code.append(' ');
                i++;
            } else if (Character.isLetterOrDigit(c) || c == '_' || c == '$') {
                int end = i + 1;
                while (end < length && (Character.isLetterOrDigit(js.charAt(end)) || js.charAt(end) == '_'
                        || js.charAt(end) == '$')) {
                    end++;
                }
                String word = js.substring(i, end);
                code.append(word);
                value = !BEFORE_REGEX.contains(word);
                i = end;
            } else if (c == '}' && depth == 0 && !outer.isEmpty()) {
                depth = outer.pop();
                template = true;
                code.append(' ');
                i++;
            } else {
                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                }
                if (!Character.isWhitespace(c)) {
                    value = c == ')' || c == ']' || c == '}';
                }
                code.append(c);
                i++;
            }
        }
        return new Scan(code.toString(), complete && !template && outer.isEmpty() && depth == 0);
    }

    /** Ende der Zeichenkette oder des regulären Ausdrucks ab {@code start}; -1, wenn es nicht in derselben Zeile liegt. */
    private static int literalEnd(String js, int start) {
        char quote = js.charAt(start);
        boolean set = false;
        for (int i = start + 1; i < js.length(); i++) {
            char c = js.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '\n') {
                return -1;
            } else if (quote == '/' && (c == '[' || c == ']')) {
                set = c == '['; // in [...] beendet / den Ausdruck nicht
            } else if (c == quote && !set) {
                return i;
            }
        }
        return -1;
    }
}
