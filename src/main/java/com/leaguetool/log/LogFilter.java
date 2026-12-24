package com.leaguetool.log;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Die einzige Stelle, durch die jede Protokollzeile geht. Nie ins Protokoll dürfen der Riot-Key, Spielernamen, Riot-IDs,
 * PUUIDs und die Champion-Auswahl. Namen lassen sich nicht an ihrer Form erkennen, deshalb gilt Erlaubtes statt
 * Verbotenem: Kommt eine Ausnahme aus Code, der mit solchen Daten arbeitet, fällt ihr Text ganz weg; übrig bleiben
 * Klasse und Stapel. Alle anderen Texte verlieren Zitate, Pfade, Adressen und Kennungen. Fehler der Oberfläche sind
 * nicht vertrauenswürdig und werden nie übernommen, sondern aus erkannten Teilen neu zusammengesetzt ({@link #uiError}).
 *
 * <p>Scheitert der Filter selbst, wird nur ein fester Text geschrieben, nie das Original.
 */
final class LogFilter {

    static final String OMITTED = "(Text ausgelassen)";
    static final String FAILED = "(nicht darstellbar)";

    private static final String KEY_MARK = "<Key>";
    private static final String INDENT = "    ";
    private static final int MAX_INPUT = 8000;
    private static final int MAX_TEXT = 500;
    private static final int MAX_LINE = 300;
    private static final int FIRST_FRAMES = 8;
    private static final int MAX_FRAMES = 20;
    private static final int MAX_CAUSES = 5;
    private static final int MAX_SUPPRESSED = 5;
    /** Mehr Glieder prüft die Suche nicht; eine so große Kette gilt als heikel. */
    private static final int MAX_LINKS = 50;
    private static final int MAX_KEYS = 8;

    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}\\u2028\\u2029]+");
    private static final String QUOTES = "\"'`´„“”‚‘’‹›«»";
    /** Tag einer Riot-ID ({@code Name#EUW}). */
    private static final Pattern TAG = Pattern.compile("#[\\p{L}\\p{N}]{2,5}");

    // ---- Muster der JVM-Texte, die nie Nutzdaten enthalten
    private static final Pattern JVM_NULL = Pattern.compile("Cannot (?:invoke \"[\\w.$<>\\[\\]/]+\\([\\w.$\\[\\], /]*\\)\""
            + "|(?:read|assign) field \"[\\w$]+\""
            + "|(?:load from|store to) (?:byte/boolean|char|short|int|long|float|double|object) array"
            + "|read the array length|enter synchronized block|exit synchronized block|throw exception)"
            + "(?: because (?:the return value of )?\"[\\w.$<>\\[\\](), /+\\-*]+\" is null)?");
    private static final Pattern JVM_INDEX = Pattern.compile("Index -?\\d+ out of bounds for length \\d+");
    private static final Pattern JVM_CAST = Pattern.compile("class [\\w.$\\[;/]+ cannot be cast to class [\\w.$\\[;/]+ "
            + "\\([\\w.$\\[;/]+ (?:is in|and [\\w.$\\[;/]+ are in) [\\w.$/@' ,]*+(?:; [\\w.$\\[;/]+ is in [\\w.$/@' ,]*+)?\\)");
    private static final Pattern JVM_CLASS = Pattern.compile("(?:Could not initialize class )?[\\w$]++(?:[./][\\w$]++)++");

    // ---- Ersetzungen in freien Texten
    private static final Pattern URL = Pattern.compile("(?i)\\b(?!file:)([a-z][a-z0-9+.\\-]{1,20})://"
            + "(?:[^\\s/?#@\\u0001]*+@)?([^\\s/?#\\u0001]*+)[^\\s\\u0001]*+");
    private static final Pattern HEADER_SECRET = Pattern.compile(
            "(?i)\\b(set-cookie|cookie|authorization|x-riot-token)\\b\\s*+[:=].*");
    private static final Pattern NAMED_SECRET = Pattern.compile(
            "(?i)(?<![a-z])(token|api[-_]?key|password|passwort|secret|lt_session_\\d++)\\s*+[=:]\\s*+[^\\s;,&\\u0001]++");
    private static final Pattern AUTH_VALUE = Pattern.compile("\\b(Bearer|Basic)\\s++[A-Za-z0-9+/=_.\\-]{8,}+");
    private static final Pattern RIOT_KEY = Pattern.compile("(?i)RGAPI(?:-|%2D)[a-z0-9\\-%]*+");
    /** Eigene Endpunkte bleiben lesbar, aber nur mit dem ersten Pfadteil. */
    private static final Pattern API = Pattern.compile("(?<![\\w.~\\-])(/api/[a-z0-9\\-]{1,30}+)(/[^\\s\\u0001]*+)?");
    private static final String PATH_REST = "[^:\"<>|?*\\u0001]";
    private static final Pattern WINDOWS_PATH = Pattern.compile("(?<![A-Za-z])[A-Za-z]:[\\\\/]"
            + "(?:(?!(?<![A-Za-z])[A-Za-z]:[\\\\/])" + PATH_REST + ")*+");
    /** Dahinter folgt Text eines fremden Servers; er kann den abgefragten Namen wiederholen. */
    private static final Pattern SERVER_TEXT = Pattern.compile("(HTTP \\d{3} für [^\\s\\u0001]+|Wiki-API-Fehler):\\s.*");
    private static final Pattern UNC_PATH = Pattern.compile("\\\\\\\\(?![\\\\\\s])" + PATH_REST + "++");
    private static final Pattern ROOTED_PATH = Pattern.compile(
            "(?<![^\\s(\\[=,;])~?[/\\\\](?![/\\\\\\s])" + PATH_REST + "++");
    private static final String NAME_CHAR = "\\p{L}\\p{N}_.~$%+\\-…";
    private static final Pattern RELATIVE_PATH = Pattern.compile("(?<![" + NAME_CHAR + "/\\\\\\u0001])[" + NAME_CHAR
            + "]++(?:[/\\\\]++[" + NAME_CHAR + "=,@]++)++[/\\\\]?+");
    private static final String EXTENSIONS = "(?:json|gz|png|jpe?g|webp|txt|html?|lua|tmp|bad|properties|log|zip|part|exe"
            + "|jar|css|js|svg|lock|jsa|dll|ps1|cmd|bat|sig)";
    private static final Pattern EXTENSION = Pattern.compile("(?i)\\." + EXTENSIONS + "(?![\\p{L}\\p{N}_])");
    private static final Pattern BARE_FILE = Pattern.compile("(?i)(?<![\\p{L}\\p{N}_.\\-])[\\p{L}\\p{N}_.\\-]*\\."
            + EXTENSIONS + "(?![\\p{L}\\p{N}_]|\\.[\\p{L}\\p{N}_])");
    private static final Pattern MATCH_ID = Pattern.compile(
            "(?<![A-Za-z0-9])[A-Za-z]{2,4}\\d?_\\d{4,}+(?![A-Za-z0-9])");
    /** Lange Kennungen in Base64url, vor allem PUUIDs. */
    private static final Pattern LONG_ID = Pattern.compile("(?<![A-Za-z0-9_\\-])[A-Za-z0-9_\\-]{30,}+");
    private static final Pattern QUERY = Pattern.compile("\\?(?=[^\\s=\\u0001]*+=)[^\\s\\u0001]*+");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\u0001(\\d+)\\u0001");
    private static final Pattern USER_FOLDER = Pattern.compile("(?i)(?:[a-z]:)?/++(?:users|home)/++[^/]++");

    // ---- Zeilen von System.err
    private static final Pattern STACK_LINE = Pattern.compile("\\s++at [\\p{L}\\p{N}_$@/<>.\\-]++"
            + "\\((?:[\\p{L}\\p{N}_$\\-]++\\.java(?::\\d++)?|Native Method|Unknown Source)\\)\\s*+");
    private static final Pattern MORE_LINE = Pattern.compile("\\s*+\\.\\.\\. \\d++ (?:more|common frames omitted)\\s*+");
    private static final Pattern THROWABLE_LINE = Pattern.compile(
            "\\s*+(Caused by: |Suppressed: |Exception in thread \"[^\"]*+\" )?"
                    + "((?:[\\p{L}_$][\\p{L}\\p{N}_$]*+\\.)++\\p{Lu}[\\p{L}\\p{N}_$]*+)(?::.*|\\s*+)");

    // ---- Fehler der Oberfläche: feste Werte und die Formen, in denen Chromium seine Meldungen schreibt
    private static final Set<String> UI_KINDS = Set.of("render", "error", "promise");
    private static final Set<String> UI_VIEWS = Set.of("draft", "champions", "items", "runes", "abilities", "summoner",
            "patch");
    private static final Set<String> UI_NAMES = Set.of("Error", "TypeError", "ReferenceError", "RangeError",
            "SyntaxError", "URIError", "EvalError", "AggregateError", "InternalError", "DOMException", "AbortError",
            "NetworkError", "NotFoundError", "NotAllowedError", "NotSupportedError", "InvalidStateError",
            "QuotaExceededError", "SecurityError", "DataCloneError", "TimeoutError");
    private static final String UI_UNKNOWN = "unbekannt";
    private static final String UI_HIDDEN = "…";
    private static final String UI_VENDOR = "/vendor/htm-preact.js";
    private static final int MAX_UI_FRAMES = 15;
    private static final Pattern UI_PREFIX = Pattern.compile(
            "(?:Uncaught )?+(?:\\(in promise\\) )?+(?:([A-Za-z]{1,30}+): )?+");
    private static final Set<String> UI_FIXED = Set.of("Assignment to constant variable.",
            "Maximum call stack size exceeded", "Invalid array length", "Failed to fetch");
    private static final Pattern UI_PROPERTY = Pattern.compile(
            "Cannot (read|set) properties of (undefined|null) \\((reading|setting) '([^'\\n]*+)'\\)");
    private static final Pattern UI_KIND_OF = Pattern.compile("([\\p{L}\\p{N}_$]++(?:\\.[\\p{L}\\p{N}_$]++)*+)"
            + " is not (a function|defined|iterable|a constructor)");
    private static final Pattern UI_ACCESS = Pattern.compile("Cannot access '([^'\\n]*+)' before initialization");
    private static final Pattern UI_DESTRUCTURE = Pattern.compile(
            "Cannot destructure property '([^'\\n]*+)' of '([^'\\n]*+)' as it is (undefined|null)\\.");
    private static final Pattern UI_DYNAMIC = Pattern.compile(
            "Failed to fetch dynamically imported module(?::\\s.*+)?+");
    private static final Pattern UI_EXPORT = Pattern.compile(
            "The requested module '([^'\\n]*+)' does not provide an export named '([^'\\n]*+)'");
    private static final Pattern UI_IDENTIFIER = Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*+");
    /** Ort einer Stapelzeile: Host (verworfen), Pfad, Zeile, Spalte. */
    private static final String UI_AT = "(?:https?://[^/\\s()]{1,100}+)?+(/[^\\s():?#]{1,100}+):(\\d{1,7}+):(\\d{1,7}+)";
    private static final Pattern UI_NAMED_FRAME = Pattern.compile(
            "at (async )?(?:([^()]{1,200}?) )?\\(" + UI_AT + "\\)");
    private static final Pattern UI_BARE_FRAME = Pattern.compile("at (async )?" + UI_AT);

    /** Pakete, deren Ausnahmetexte Namen, Kennungen oder die Champion-Auswahl tragen können. */
    private static final List<String> PRIVATE_PACKAGES = List.of(
            "summoner.", "data.riot.", "data.lcu.", "data.lolalytics.", "data.opgg.", "draft.", "stats.");
    private static final List<String> PRIVATE_WEB_CLASSES = List.of("Summoner", "Draft", "Fearless", "Lane", "Pool",
            "ClientSync", "ClientError", "BoardInput", "Match", "LiveGame", "Stats", "RiotApiPort");

    /** Dateinamen ohne Nutzdaten, die im Protokoll stehen bleiben dürfen. */
    private static final List<String> KNOWN_FILES = List.of("settings.properties", "ui-state.json", "draft-archive.json",
            "fearless-series.json", "riftlens.log", "riftlens.1.log", "versions.json", "version.properties", "ids.json",
            "state.json", "history.json", "champion.json", "item.json", "runesReforged.json", "summoner.json",
            "pending.properties", "update.log", "msedge.exe", "chrome.exe", "RiftLens.exe", "java.exe", "javaw.exe");
    private static final Set<String> KNOWN_FOLDERS = Set.of(".leaguetool", "cache", "_global", "riot", "history",
            "participants", "timeline", "match", "lolalytics", "opgg", "wiki", "img", "ddragon", "data", "patch",
            "modern-ui", "browser-profile", "update", "logs", "item-passives", "rune-effects", "jungle-clears");

    private final String userHome;
    private volatile Supplier<Optional<String>> secret = Optional::empty;
    /** Auch frühere Keys bleiben gesperrt: Eine laufende Anfrage kann nach einem Wechsel noch den alten melden. */
    private final Set<String> keys = ConcurrentHashMap.newKeySet();

    LogFilter(String userHome) {
        String home = userHome == null ? "" : userHome.replace('\\', '/');
        this.userHome = home.endsWith("/") ? home.substring(0, home.length() - 1) : home;
    }

    /** Liefert den eingestellten Riot-Key; er wird wörtlich ersetzt, egal wie er aussieht. */
    void secret(Supplier<Optional<String>> supplier) {
        secret = supplier;
    }

    /** Ein freier Text (Meldung, Name eines Loggers) als eine gefilterte Zeile. */
    String text(String raw) {
        try {
            return redact(raw);
        } catch (Throwable e) {
            return FAILED;
        }
    }

    /** Ausnahme samt Ursachen als eingerückter Block: Klasse, ggf. Text, Stapel. */
    String throwable(Throwable error) {
        try {
            return describe(error);
        } catch (Throwable e) {
            return INDENT + FAILED;
        }
    }

    /** Oberste Stapelzeile, Teil des Merkmals einer Wiederholung. */
    String topFrame(Throwable error) {
        try {
            StackTraceElement[] stack = error.getStackTrace();
            return stack.length == 0 ? "" : frame(stack[0]);
        } catch (Throwable e) {
            return "";
        }
    }

    /** Eine gefilterte Zeile von {@code System.err}; {@code frame}: Stapelzeile zur vorigen Zeile. */
    record ErrorLine(String text, boolean frame) {
    }

    /** Ausgabe auf {@code System.err}: ein Aufruf, ggf. mit mehreren Zeilen. */
    List<ErrorLine> errorLines(String chunk) {
        try {
            List<ErrorLine> result = new ArrayList<>();
            boolean inMessage = false;
            for (String line : hideKeys(chunk).split("\\R")) {
                if (line.isBlank()) {
                    continue;
                }
                if (STACK_LINE.matcher(line).matches() || MORE_LINE.matcher(line).matches()) {
                    result.add(new ErrorLine(codeLine(line.strip()), true));
                    continue;
                }
                Matcher head = THROWABLE_LINE.matcher(line);
                if (head.matches()) {
                    String prefix = head.group(1) == null ? "" : head.group(1).startsWith("Exception in")
                            ? "Exception in thread: " : head.group(1);
                    result.add(new ErrorLine(codeLine(prefix + head.group(2)), false));
                    // Was danach ohne Stapelform folgt, gehört zum Ausnahmetext.
                    inMessage = true;
                } else if (!inMessage) {
                    result.add(new ErrorLine(redact(line.strip()), false));
                }
            }
            return result;
        } catch (Throwable e) {
            return List.of(new ErrorLine(FAILED, false));
        }
    }

    // ------------------------------------------------------------------ Oberfläche

    /** Gefilterter Fehler der Oberfläche: erste Zeile und Stapelzeilen. */
    record UiEntry(String head, List<String> frames) {
    }

    /**
     * Ein vom Browser gemeldeter Fehler. Alle Werte sind beliebig; in das Ergebnis kommen nur feste Texte, Wörter und
     * Pfade der mitgelieferten JS-Dateien ({@link UiSources}) und Zeilennummern.
     */
    UiEntry uiError(String kind, String view, String name, String message, String stack) {
        try {
            String head = "Fehler in der Oberfläche (" + oneOf(UI_KINDS, kind, UI_UNKNOWN) + ", "
                    + oneOf(UI_VIEWS, view, UI_UNKNOWN) + "): " + oneOf(UI_NAMES, name, "Fehler") + ": "
                    + uiMessage(message);
            return new UiEntry(codeLine(head), uiFrames(stack));
        } catch (Throwable e) {
            return new UiEntry("Fehler in der Oberfläche: " + FAILED, List.of());
        }
    }

    private static String oneOf(Set<String> allowed, String value, String fallback) {
        return value != null && allowed.contains(value) ? value : fallback;
    }

    /** Nur eine Meldung, die ganz einer bekannten Form entspricht, neu zusammengesetzt. */
    private static String uiMessage(String raw) {
        if (raw == null || raw.length() > MAX_TEXT) {
            return OMITTED;
        }
        String message = raw.strip();
        Matcher prefix = UI_PREFIX.matcher(message);
        if (prefix.lookingAt() && (prefix.group(1) == null || UI_NAMES.contains(prefix.group(1)))) {
            message = message.substring(prefix.end());
        }
        if (UI_FIXED.contains(message)) {
            return message;
        }
        Matcher m = UI_PROPERTY.matcher(message);
        if (m.matches()) {
            return "Cannot " + m.group(1) + " properties of " + m.group(2) + " (" + m.group(3) + " '"
                    + uiWord(m.group(4)) + "')";
        }
        m = UI_KIND_OF.matcher(message);
        if (m.matches()) {
            return uiPath(m.group(1)) + " is not " + m.group(2);
        }
        m = UI_ACCESS.matcher(message);
        if (m.matches()) {
            return "Cannot access '" + uiWord(m.group(1)) + "' before initialization";
        }
        m = UI_DESTRUCTURE.matcher(message);
        if (m.matches()) {
            return "Cannot destructure property '" + uiWord(m.group(1)) + "' of '" + uiPath(m.group(2))
                    + "' as it is " + m.group(3) + ".";
        }
        if (UI_DYNAMIC.matcher(message).matches()) {
            return "Failed to fetch dynamically imported module";
        }
        m = UI_EXPORT.matcher(message);
        if (m.matches()) {
            return "The requested module '" + uiModule(m.group(1)) + "' does not provide an export named '"
                    + uiWord(m.group(2)) + "'";
        }
        return OMITTED;
    }

    /**
     * Bezeichner aus einer Meldung: nur klein beginnend und im Code vorhanden. Sonst könnte er ein Schlüssel zur
     * Laufzeit sein, etwa ein Spielername in {@code obj[name].x}.
     */
    private static String uiWord(String word) {
        if (word.isEmpty()) {
            return UI_HIDDEN;
        }
        char first = word.charAt(0);
        return (Character.isLowerCase(first) || first == '_' || first == '$') && UiSources.shipped().words().contains(word)
                ? word : UI_HIDDEN;
    }

    /** Punktpfad, jeder Teil einzeln geprüft; alles andere verschwindet. */
    private static String uiPath(String path) {
        String[] parts = path.split("\\.", -1);
        for (int i = 0; i < parts.length; i++) {
            if (!UI_IDENTIFIER.matcher(parts[i]).matches()) {
                return UI_HIDDEN;
            }
            parts[i] = uiWord(parts[i]);
        }
        return String.join(".", parts);
    }

    /** Modulpfad einer Import-Meldung: nur eine mitgelieferte Datei. */
    private static String uiModule(String module) {
        String path = module.startsWith("./") ? "/js/" + module.substring(2) : module;
        return uiFile(path) ? module : UI_HIDDEN;
    }

    private static boolean uiFile(String path) {
        return UI_VENDOR.equals(path) || UiSources.shipped().files().contains(path);
    }

    /** Stapel des Browsers, zerlegt; Zeilen anderer Form oder aus fremden Dateien entfallen. */
    private List<String> uiFrames(String stack) {
        List<String> frames = new ArrayList<>();
        if (stack == null) {
            return frames;
        }
        for (String line : wholeWords(stack, MAX_INPUT).split("\\R")) {
            if (frames.size() == MAX_UI_FRAMES) {
                break;
            }
            String frame = uiFrame(line.strip());
            if (frame != null) {
                frames.add(codeLine(frame));
            }
        }
        return frames;
    }

    private static String uiFrame(String line) {
        Matcher named = UI_NAMED_FRAME.matcher(line);
        if (named.matches()) {
            String function = named.group(2);
            String location = uiLocation(named, 3);
            if (location == null) {
                return null;
            }
            String async = named.group(1) == null ? "" : "async ";
            return function != null && UiSources.shipped().defined().contains(function)
                    ? "at " + async + function + " (" + location + ")" : "at " + async + location;
        }
        Matcher bare = UI_BARE_FRAME.matcher(line);
        if (bare.matches()) {
            String location = uiLocation(bare, 2);
            return location == null ? null : "at " + (bare.group(1) == null ? "" : "async ") + location;
        }
        return null;
    }

    /** {@code /js/name.js:Zeile:Spalte} ab der Gruppe {@code first}; {@code null} bei fremder Datei. */
    private static String uiLocation(Matcher m, int first) {
        return uiFile(m.group(first)) ? m.group(first) + ":" + m.group(first + 1) + ":" + m.group(first + 2) : null;
    }

    // ------------------------------------------------------------------ Ausnahmen

    private String describe(Throwable error) {
        boolean sensitive = sensitive(error);
        StringBuilder out = new StringBuilder();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable t = error;
        for (int depth = 0; t != null; depth++, t = t.getCause()) {
            String label = depth == 0 ? "" : "\n" + INDENT + "Ursache: ";
            if (depth == 0) {
                out.append(INDENT);
            }
            if (!seen.add(t)) {
                out.append(label).append("(Kreis in den Ursachen)");
                break;
            }
            if (depth > MAX_CAUSES) {
                out.append(label).append("(weitere ausgelassen)");
                break;
            }
            out.append(label).append(t.getClass().getName());
            String message = messageOf(t, sensitive);
            if (!message.isEmpty()) {
                out.append(": ").append(message);
            }
            appendStack(out, t.getStackTrace());
            Throwable[] suppressed = t.getSuppressed();
            for (int i = 0; i < Math.min(suppressed.length, MAX_SUPPRESSED); i++) {
                out.append('\n').append(INDENT).append("Unterdrückt: ").append(suppressed[i].getClass().getName());
                appendStack(out, suppressed[i].getStackTrace());
            }
        }
        return out.toString();
    }

    private void appendStack(StringBuilder out, StackTraceElement[] stack) {
        int shown = 0;
        for (int i = 0; i < stack.length && shown < MAX_FRAMES; i++) {
            if (i < FIRST_FRAMES || stack[i].getClassName().startsWith("com.leaguetool.")) {
                out.append('\n').append(INDENT).append(INDENT).append(frame(stack[i]));
                shown++;
            }
        }
    }

    private String frame(StackTraceElement e) {
        String file = e.getFileName() == null ? "Unknown Source"
                : e.getFileName() + (e.getLineNumber() >= 0 ? ":" + e.getLineNumber() : "");
        return codeLine("at " + e.getClassName() + "." + e.getMethodName() + "(" + file + ")");
    }

    private String messageOf(Throwable t, boolean sensitive) {
        String message = t.getMessage();
        if (message == null || message.isBlank()) {
            return "";
        }
        if (fromJvm(t, message)) {
            return codeLine(message);
        }
        return sensitive ? OMITTED : redact(message);
    }

    /** Text, den die JVM selbst erzeugt und der nur Namen aus dem Programm enthält; geprüft wird die ganze Form. */
    private static boolean fromJvm(Throwable t, String message) {
        if (message.length() > MAX_TEXT) {
            return false;
        }
        Pattern form = t instanceof NullPointerException ? JVM_NULL
                : t instanceof IndexOutOfBoundsException ? JVM_INDEX
                : t instanceof ClassCastException ? JVM_CAST
                : t instanceof NoClassDefFoundError || t instanceof ClassNotFoundException ? JVM_CLASS
                : null;
        return form != null && form.matcher(message).matches();
    }

    /** Darf irgendein Text dieser Kette Namen, Kennungen oder die Champion-Auswahl enthalten? */
    private static boolean sensitive(Throwable root) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> open = new ArrayList<>(List.of(root));
        while (!open.isEmpty()) {
            Throwable t = open.remove(open.size() - 1);
            if (!seen.add(t)) {
                continue;
            }
            if (seen.size() > MAX_LINKS || sensitiveLink(t)) {
                return true;
            }
            if (t.getCause() != null) {
                open.add(t.getCause());
            }
            Collections.addAll(open, t.getSuppressed());
        }
        return false;
    }

    private static boolean sensitiveLink(Throwable t) {
        for (Class<?> type = t.getClass(); type != null; type = type.getSuperclass()) {
            String name = type.getName();
            if (name.startsWith("com.fasterxml.jackson.") || name.equals("com.leaguetool.web.ApiException")) {
                return true;
            }
        }
        StackTraceElement[] stack = t.getStackTrace();
        if (stack.length == 0) {
            return true;
        }
        for (StackTraceElement e : stack) {
            if (sensitiveClass(e.getClassName())) {
                return true;
            }
        }
        return t.getMessage() != null && TAG.matcher(t.getMessage()).find();
    }

    private static boolean sensitiveClass(String name) {
        if (!name.startsWith("com.leaguetool.")) {
            return name.startsWith("com.fasterxml.jackson.");
        }
        String own = name.substring("com.leaguetool.".length());
        if (PRIVATE_PACKAGES.stream().anyMatch(own::startsWith)) {
            return true;
        }
        return own.startsWith("web.") && PRIVATE_WEB_CLASSES.stream().anyMatch(c -> own.startsWith(c, "web.".length()));
    }

    // ------------------------------------------------------------------ Texte

    /** Zeile aus Programmnamen (Stapel, Klasse): nur Key, Steuerzeichen und Länge. */
    private String codeLine(String raw) {
        return cap(oneLine(hideKeys(raw)), MAX_LINE);
    }

    private String redact(String raw) {
        if (raw == null) {
            return "";
        }
        String s = oneLine(hideKeys(raw));
        if (TAG.matcher(s).find()) {
            return OMITTED;
        }
        s = SERVER_TEXT.matcher(s).replaceFirst("$1");
        // Erst Zitate, dann kürzen: Sonst könnte das schließende Zeichen wegfallen.
        s = wholeWords(stripQuoted(s), MAX_INPUT);
        List<String> done = new ArrayList<>();
        s = replace(s, URL, done, m -> m.group(1) + "://" + m.group(2));
        s = replace(s, HEADER_SECRET, done, m -> m.group(1) + ": <entfernt>");
        s = replace(s, NAMED_SECRET, done, m -> m.group(1) + "=<entfernt>");
        s = replace(s, AUTH_VALUE, done, m -> m.group(1) + " <entfernt>");
        s = replace(s, RIOT_KEY, done, m -> KEY_MARK);
        s = replace(s, API, done, m -> m.group(1) + (m.group(2) == null ? "" : "/…"));
        s = replace(s, WINDOWS_PATH, done, m -> path(m.group()));
        s = replace(s, UNC_PATH, done, m -> path(m.group()));
        s = replace(s, ROOTED_PATH, done, m -> path(m.group()));
        s = replace(s, RELATIVE_PATH, done, m -> isPath(m.group()) ? path(m.group()) : m.group());
        s = replace(s, BARE_FILE, done, m -> fileName(m.group()));
        s = replace(s, MATCH_ID, done, m -> "<Match>");
        s = replace(s, LONG_ID, done, m -> "<Kennung>");
        s = replace(s, QUERY, done, m -> "?…");
        s = PLACEHOLDER.matcher(s).replaceAll(m -> Matcher.quoteReplacement(done.get(Integer.parseInt(m.group(1)))));
        return cap(hideKeys(s), MAX_TEXT);
    }

    /** Ersetzt Treffer durch Platzhalter, damit spätere Muster die Ergebnisse nicht noch einmal anfassen. */
    private static String replace(String s, Pattern pattern, List<String> done, Function<Matcher, String> result) {
        return pattern.matcher(s).replaceAll(m -> {
            done.add(result.apply((Matcher) m));
            return "\u0001" + (done.size() - 1) + "\u0001";
        });
    }

    private String hideKeys(String s) {
        secret.get().map(String::strip).filter(k -> k.length() >= 4).ifPresent(k -> {
            if (keys.size() >= MAX_KEYS && !keys.contains(k)) {
                keys.clear();
            }
            keys.add(k);
        });
        for (String key : keys) {
            s = s.replace(key, KEY_MARK).replace(URLEncoder.encode(key, StandardCharsets.UTF_8), KEY_MARK);
        }
        return s;
    }

    /** Zeilenumbrüche und Steuerzeichen werden zu Leerzeichen: Ein Text kann keine eigene Protokollzeile vortäuschen. */
    private static String oneLine(String s) {
        return CONTROL.matcher(s).replaceAll(" ");
    }

    /**
     * Entfernt alles zwischen erstem und letztem Anführungszeichen. Bei ungerader Anzahl ist offen, was zitiert ist:
     * Dann fällt alles ab dem ersten weg.
     */
    private static String stripQuoted(String s) {
        int first = -1;
        int last = -1;
        int count = 0;
        for (int i = 0; i < s.length(); i++) {
            if (QUOTES.indexOf(s.charAt(i)) >= 0) {
                first = first < 0 ? i : first;
                last = i;
                count++;
            }
        }
        if (count == 0) {
            return s;
        }
        return s.substring(0, first + 1) + "…" + (count % 2 == 0 ? s.substring(last) : "");
    }

    /** Kürzt an einer Wortgrenze, damit keine halbe Kennung übrig bleibt, die kein Muster mehr erkennt. */
    private static String wholeWords(String s, int max) {
        if (s.length() <= max) {
            return s;
        }
        int end = s.lastIndexOf(' ', max);
        return s.substring(0, Math.max(end, 0)) + " …";
    }

    private static String cap(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static boolean isPath(String candidate) {
        String[] parts = candidate.split("[/\\\\]+");
        if (parts.length > 2 || KNOWN_FOLDERS.contains(parts[0].toLowerCase(Locale.ROOT))) {
            return true;
        }
        for (String part : parts) {
            if (EXTENSION.matcher(part).find()) {
                return true;
            }
        }
        return false;
    }

    /** Home als {@code ~}, unbekannte Ordner als {@code …}, unbekannte Dateinamen als {@code <Datei>}. */
    private String path(String raw) {
        String path = raw.stripTrailing();
        if (path.endsWith(" -")) {
            path = path.substring(0, path.length() - 2); // "von -> nach" in FileSystemException
        }
        String trailing = raw.substring(path.length());
        String rest = path.replace('\\', '/');
        String prefix = "";
        Matcher user = USER_FOLDER.matcher(rest);
        if (!userHome.isEmpty() && rest.regionMatches(true, 0, userHome, 0, userHome.length())
                && (rest.length() == userHome.length() || rest.charAt(userHome.length()) == '/')) {
            prefix = "~";
            rest = rest.substring(userHome.length());
        } else if (user.lookingAt()) {
            prefix = "~user";
            rest = rest.substring(user.end());
        } else if (rest.startsWith("~")) {
            prefix = "~";
            rest = rest.substring(1);
        }
        List<String> parts = new ArrayList<>();
        for (String part : rest.split("/")) {
            if (!part.isEmpty() && !(part.length() == 2 && part.charAt(1) == ':')) {
                parts.add(part);
            }
        }
        StringBuilder out = new StringBuilder(prefix);
        boolean unknown = false;
        for (int i = 0; i < parts.size(); i++) {
            String part = parts.get(i);
            boolean folder = KNOWN_FOLDERS.contains(part);
            String shown;
            if (i == parts.size() - 1) {
                shown = folder ? part : fileName(part);
            } else if (folder) {
                shown = part;
            } else if (unknown) {
                continue;
            } else {
                shown = "…";
            }
            unknown = "…".equals(shown);
            if (!out.isEmpty()) {
                out.append('/');
            }
            out.append(shown);
        }
        return out + trailing;
    }

    private static String fileName(String name) {
        for (String known : KNOWN_FILES) {
            if (name.regionMatches(true, 0, known, 0, known.length())) {
                String after = name.substring(known.length());
                if (after.startsWith(".bad")) {
                    return known + ".bad";
                }
                if (after.isEmpty() || " ,)".indexOf(after.charAt(0)) >= 0) {
                    return known;
                }
            }
        }
        Matcher extension = EXTENSION.matcher(name);
        String found = "";
        while (extension.find()) {
            found = extension.group().toLowerCase(Locale.ROOT);
        }
        return "<Datei>" + found;
    }
}
