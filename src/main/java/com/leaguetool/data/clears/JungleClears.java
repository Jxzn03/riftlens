package com.leaguetool.data.clears;

import com.leaguetool.cache.FileCache;
import com.leaguetool.data.http.HttpFetcher;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Jungle-Clears aus der öffentlichen Community-Tabelle „Jungle Clear Compilation“: je Champion die Bestzeit für den
 * ersten Full Clear (6 Camps) und alle Einträge der laufenden Saison.
 *
 * <p>Es sind Bestzeiten geübter Spieler. Fehlt ein Champion in der laufenden Saison, gilt seine Zeit aus einer älteren
 * Tabelle, verschoben um den mittleren Abstand beider Saisons (Median über die gemeinsamen Champions): Die Camps starten
 * je Saison anders, die Reihenfolge der Champions bleibt aber weitgehend gleich (Korrelation 0,87).
 */
public final class JungleClears {

    private static final String SHEET = "https://docs.google.com/spreadsheets/d/1jE8bnlnIJnmWv9pnVW9veMKRXJNaaJf5tneQB3xUkbI";
    static final String TABS_URL = SHEET + "/htmlview";
    static final String CSV_URL = SHEET + "/export?format=csv&gid=";
    private static final String CACHE_KEY = "jungle-clears/v2.json";
    /** Die Tabelle wächst laufend, nicht nur zum Patch. */
    static final Duration MAX_AGE = Duration.ofDays(7);
    private static final Duration FAILURE_PAUSE = Duration.ofMinutes(30);
    private static final int FULL_CLEAR_CAMPS = 6;
    private static final int MAX_SEASONS = 3;
    /** Unter so vielen gemeinsamen Champions ist der Saison-Versatz nicht verlässlich. */
    private static final int MIN_SHARED = 20;
    private static final Pattern TAB = Pattern.compile("name:\\s*\"Jungle clear S(\\d+)[^\"]*\".{0,300}?gid:\\s*\"(\\d+)\"",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern PATCH = Pattern.compile("(\\d+)\\.(\\d+)");
    private static final int MAX_PATCHES_OLD = 3;
    private static final Pattern TIME = Pattern.compile("(\\d{1,2}):(\\d{2}).*");

    /**
     * @param seconds   Spielzeit am Ende des Clears; bei älteren Saisons schon umgerechnet
     * @param season    Saison des Eintrags
     * @param converted aus einer älteren Saison umgerechnet
     */
    public record Clear(String champion, int seconds, String patch, String path, String link, String notes, int season,
                        boolean converted) {
    }

    /** Ein Eintrag der laufenden Saison; {@code section}: meta, off, non oder outdated. */
    public record Entry(String section, String patch, int camps, int smites, int seconds, String path, String link,
                        String player, String notes) {
    }

    /**
     * @param clears  schnellster Full Clear; Schlüssel ist {@link #nameKey}
     * @param entries alle Einträge der laufenden Saison, gleicher Schlüssel
     * @param fetched Tag des Abrufs (ISO)
     */
    public record Table(int season, Map<String, Clear> clears, Map<String, List<Entry>> entries, String fetched) {
    }

    private record Tab(int season, String gid) {
    }

    private final HttpFetcher http;
    private final FileCache cache;
    private final Supplier<Instant> notBefore;
    private volatile long pausedUntilNanos = System.nanoTime();

    public JungleClears(HttpFetcher http, FileCache cache, Supplier<Instant> notBefore) {
        this.http = Objects.requireNonNull(http, "http");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.notBefore = Objects.requireNonNull(notBefore, "notBefore");
    }

    /** Stand aus dem Cache, nach einem Patchwechsel oder einer Woche neu geladen; ohne Netz gilt der letzte Stand. */
    public synchronized Table table() throws IOException {
        String json = cache.getFreshOrStale(FileCache.GLOBAL, CACHE_KEY, MAX_AGE, notBefore.get(),
                () -> Json.MAPPER.writeValueAsString(fetch())).content();
        return Json.MAPPER.readValue(json, Table.class);
    }

    private Table fetch() throws IOException {
        if (pausedUntilNanos - System.nanoTime() > 0) {
            throw new IOException("Clear-Zeiten: Pause nach einem fehlgeschlagenen Abruf");
        }
        try {
            List<Tab> tabs = tabs(http.getText(TABS_URL));
            List<List<Clear>> seasons = new ArrayList<>();
            Map<String, List<Entry>> entries = Map.of();
            for (Tab tab : tabs) {
                String csv = http.getText(CSV_URL + tab.gid());
                seasons.add(parse(csv, tab.season()));
                if (tab == tabs.get(0)) {
                    entries = entries(csv);
                }
            }
            Table merged = merge(seasons);
            Table table = new Table(merged.season(), merged.clears(), entries, LocalDate.now().toString());
            // Auch das Blatt der laufenden Saison muss Einträge haben, sonst gälte eine leere Liste eine Woche lang.
            if (table.clears().isEmpty() || table.entries().isEmpty()) {
                throw new IOException("Clear-Zeiten: keine lesbaren Einträge (Tabelle geändert?)");
            }
            return table;
        } catch (IOException | RuntimeException e) {
            pausedUntilNanos = System.nanoTime() + FAILURE_PAUSE.toNanos();
            throw e;
        }
    }

    /** Tabellenblätter der neuesten Saisons, neueste zuerst; eine neue Saison wird so ohne Programm-Update gefunden. */
    private static List<Tab> tabs(String html) throws IOException {
        List<Tab> tabs = new ArrayList<>();
        Matcher m = TAB.matcher(html);
        while (m.find()) {
            tabs.add(new Tab(Integer.parseInt(m.group(1)), m.group(2)));
        }
        if (tabs.isEmpty()) {
            throw new IOException("Clear-Zeiten: Tabellenblätter nicht gefunden (Tabelle geändert?)");
        }
        return tabs.stream().sorted(Comparator.comparingInt(Tab::season).reversed()).limit(MAX_SEASONS).toList();
    }

    /** Schnellster Full Clear je Champion. */
    static List<Clear> parse(String csv, int season) {
        Map<String, Clear> best = new TreeMap<>();
        for (List<String> row : Csv.parse(csv)) {
            if (row.size() < 6 || !row.get(2).strip().equals(String.valueOf(FULL_CLEAR_CAMPS))) {
                continue;
            }
            Matcher time = TIME.matcher(row.get(4).strip());
            String champion = row.get(0).strip();
            if (champion.isEmpty() || !time.matches()) {
                continue;
            }
            int seconds = Integer.parseInt(time.group(1)) * 60 + Integer.parseInt(time.group(2));
            Clear clear = new Clear(champion, seconds, row.get(1).strip(), row.get(5).strip(), link(cell(row, 6)),
                    cell(row, 8), season, false);
            best.merge(nameKey(champion), clear, (a, b) -> b.seconds() < a.seconds() ? b : a);
        }
        return List.copyOf(best.values());
    }

    /** Alle Einträge eines Blatts je Champion, in Tabellenreihenfolge; Anhang und Zeilen ohne Zeit fallen weg. */
    static Map<String, List<Entry>> entries(String csv) {
        Map<String, List<Entry>> all = new TreeMap<>();
        String section = null;
        for (List<String> row : Csv.parse(csv)) {
            String champion = cell(row, 0);
            if (champion.endsWith(":")) {
                section = section(champion);
                continue;
            }
            Matcher time = TIME.matcher(cell(row, 4));
            if (section == null || champion.isEmpty() || !time.matches()) {
                continue;
            }
            int seconds = Integer.parseInt(time.group(1)) * 60 + Integer.parseInt(time.group(2));
            all.computeIfAbsent(nameKey(champion), k -> new ArrayList<>()).add(new Entry(section, cell(row, 1),
                    number(cell(row, 2)), number(cell(row, 3)), seconds, cell(row, 5), link(cell(row, 6)), cell(row, 7),
                    cell(row, 8)));
        }
        return all;
    }

    /** {@code null} für Abschnitte ohne Clears (Hilfen, Anhang). */
    private static String section(String heading) {
        return switch (heading.toLowerCase(Locale.ROOT)) {
            case "meta junglers:" -> "meta";
            case "off-meta junglers:" -> "off";
            case "non-meta junglers:" -> "non";
            case "outdated clears:" -> "outdated";
            default -> null;
        };
    }

    private static int number(String cell) {
        return cell.matches("\\d{1,2}") ? Integer.parseInt(cell) : 0;
    }

    /** @param seasons neueste zuerst */
    static Table merge(List<List<Clear>> seasons) {
        Map<String, Clear> out = new TreeMap<>();
        if (seasons.isEmpty()) {
            return new Table(0, out, Map.of(), "");
        }
        Map<String, Clear> current = byName(seasons.get(0));
        out.putAll(current);
        for (List<Clear> older : seasons.subList(1, seasons.size())) {
            List<Integer> shifts = older.stream().filter(c -> current.containsKey(nameKey(c.champion())))
                    .map(c -> current.get(nameKey(c.champion())).seconds() - c.seconds()).sorted().toList();
            // Zum Saisonstart ist die neue Tabelle fast leer: Dann bleibt die alte Zeit stehen und ist als alt markiert.
            int shift = shifts.size() < MIN_SHARED ? 0 : shifts.get(shifts.size() / 2);
            for (Clear c : older) {
                out.putIfAbsent(nameKey(c.champion()), new Clear(c.champion(), c.seconds() + shift, c.patch(), c.path(),
                        c.link(), c.notes(), c.season(), true));
            }
        }
        return new Table(seasons.get(0).isEmpty() ? 0 : seasons.get(0).get(0).season(), out, Map.of(), "");
    }

    private static Map<String, Clear> byName(List<Clear> clears) {
        Map<String, Clear> map = new TreeMap<>();
        clears.forEach(c -> map.put(nameKey(c.champion()), c));
        return map;
    }

    /** Vergleichsname ohne Sonderzeichen; die Tabelle kürzt „Nunu &amp; Willump“ ab. */
    public static String nameKey(String champion) {
        String key = champion.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return key.startsWith("nunu") ? "nunu" : key;
    }

    /** Mehr als drei Patches alt (oder aus einer früheren Saison): Die Zeit kann überholt sein. */
    public static boolean outdated(Clear clear, String currentPatch) {
        Matcher then = PATCH.matcher(clear.patch());
        Matcher now = PATCH.matcher(currentPatch);
        if (clear.converted() || !then.find() || !now.find()) {
            return clear.converted();
        }
        return Integer.parseInt(now.group(2)) - Integer.parseInt(then.group(2)) > MAX_PATCHES_OLD;
    }

    private static String cell(List<String> row, int index) {
        return index < row.size() ? row.get(index).strip() : "";
    }

    /** Nur echte Weblinks, der Wert landet als Verweis in der Oberfläche. */
    private static String link(String value) {
        return value.startsWith("https://") ? value : "";
    }
}
