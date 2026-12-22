package com.leaguetool.data.clears;

import com.leaguetool.cache.FileCache;
import com.leaguetool.data.clears.JungleClears.Clear;
import com.leaguetool.data.http.HttpResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JungleClearsTest {

    private static final String HEAD = "Champion,Patch,Camps,Smite(s),Time,Path,Link,Player,Notes\nMeta Junglers:,,,,,,,,\n";

    private static String row(String champion, int camps, String time) {
        return champion + ",26.05," + camps + ",1," + time + ",Blue->Gromp,https://example.org/v,Wer,\"AD, AD\"\n";
    }

    @Test
    void keepsTheFastestFullClearPerChampion() {
        List<Clear> clears = JungleClears.parse(HEAD + row("Amumu", 6, "02:53") + row("Amumu", 6, "02:36")
                + row("Darius", 3, "01:42") + "Nunu,26.01,6,1,kaputt,,,,\n", 16);
        assertEquals(1, clears.size());
        assertEquals(156, clears.get(0).seconds());
        assertEquals("AD, AD", clears.get(0).notes());
    }

    @Test
    void convertsMissingChampionsWithTheSeasonShift() {
        List<Clear> now = new ArrayList<>();
        List<Clear> before = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            now.addAll(JungleClears.parse(row("Champ" + i, 6, "02:40"), 16));
            before.addAll(JungleClears.parse(row("Champ" + i, 6, "03:10"), 15));
        }
        before.addAll(JungleClears.parse(row("Ashe", 6, "03:20"), 15));
        Clear ashe = JungleClears.merge(List.of(now, before)).clears().get("ashe");
        assertEquals(170, ashe.seconds());
        assertTrue(ashe.converted());
        assertFalse(JungleClears.merge(List.of(now, before)).clears().get("champ1").converted());
    }

    @Test
    void findsTheSeasonTabsAndCachesTheResult(@TempDir Path dir) throws IOException {
        List<String> urls = new ArrayList<>();
        String tabs = "items.push({name: \"Jungle clear S15\\/2025\", pageUrl: \"x\", gid: \"0\"});"
                + "items.push({name: \"Jungle clear S16\\/2026\", pageUrl: \"x\", gid: \"77\"});"
                + "items.push({name: \"Classic\", pageUrl: \"x\", gid: \"5\"});";
        String csv = HEAD + IntStream.range(0, 3).mapToObj(i -> row("Champ" + i, 6, "02:40")).collect(Collectors.joining());
        JungleClears clears = new JungleClears((url, headers) -> {
            urls.add(url);
            return HttpResult.ok(url.equals(JungleClears.TABS_URL) ? tabs : csv);
        }, new FileCache(dir), () -> Instant.EPOCH);
        assertEquals(16, clears.table().season());
        assertEquals(List.of(JungleClears.TABS_URL, JungleClears.CSV_URL + "77", JungleClears.CSV_URL + "0"), urls);
        assertEquals(3, clears.table().clears().size());
        assertEquals(3, urls.size());
    }

    @Test
    void keepsAllEntriesBySectionWithoutTheAppendix() {
        String csv = HEAD + row("Amumu", 6, "02:53") + row("Amumu", 3, "01:42") + "Off-Meta Junglers:,,,,,,,,\n"
                + row("Nunu & Willump", 6, "03:00") + "Appendix:,,,,,,,,\n" + row("Long Sword", 6, "02:00");
        var entries = JungleClears.entries(csv);
        assertEquals(List.of("amumu", "nunu"), List.copyOf(entries.keySet()));
        assertEquals(List.of(173, 102), entries.get("amumu").stream().map(JungleClears.Entry::seconds).toList());
        assertEquals(ClearSection.OFF, entries.get("nunu").get(0).section());
        assertEquals("Wer", entries.get("nunu").get(0).player());
    }

    @Test
    void reloadsAfterAPatchChange(@TempDir Path dir) throws IOException {
        List<String> urls = new ArrayList<>();
        String tabs = "items.push({name: \"Jungle clear S16\\/2026\", pageUrl: \"x\", gid: \"77\"});";
        Instant[] changed = {Instant.EPOCH};
        JungleClears clears = new JungleClears((url, headers) -> {
            urls.add(url);
            return HttpResult.ok(url.equals(JungleClears.TABS_URL) ? tabs : HEAD + row("Amumu", 6, "02:40"));
        }, new FileCache(dir), () -> changed[0]);
        clears.table();
        clears.table();
        assertEquals(2, urls.size());
        changed[0] = Instant.now().plusSeconds(60);
        assertEquals(1, clears.table().entries().get("amumu").size());
        assertEquals(4, urls.size());
    }

    @Test
    void reportsAChangedTable(@TempDir Path dir) {
        JungleClears clears = new JungleClears((url, headers) -> HttpResult.ok("<html></html>"), new FileCache(dir), () -> Instant.EPOCH);
        assertThrows(IOException.class, clears::table);
    }

    @Test
    void rejectsACurrentSeasonWithoutEntries(@TempDir Path dir) {
        String tabs = "items.push({name: \"Jungle clear S17\\/2027\", pageUrl: \"x\", gid: \"88\"});"
                + "items.push({name: \"Jungle clear S16\\/2026\", pageUrl: \"x\", gid: \"77\"});";
        JungleClears clears = new JungleClears((url, headers) -> HttpResult.ok(url.equals(JungleClears.TABS_URL) ? tabs
                : url.endsWith("88") ? HEAD : HEAD + row("Amumu", 6, "02:40")), new FileCache(dir), () -> Instant.EPOCH);
        assertThrows(IOException.class, clears::table);
    }

    @Test
    void namesMatchAcrossSpellings() {
        assertEquals(JungleClears.nameKey("Nunu"), JungleClears.nameKey("Nunu & Willump"));
        assertEquals("belveth", JungleClears.nameKey("Bel'Veth"));
    }

    @Test
    void timesOlderThanThreePatchesAreOutdated() {
        // Die Tabelle zählt nach Jahr (26.x), Data Dragon nach Saison (16.x); verglichen wird die Patch-Nummer.
        assertFalse(JungleClears.outdated(clear("26.21", false), "16.24.1"));
        assertTrue(JungleClears.outdated(clear("26.20b", false), "16.24.1"));
        assertTrue(JungleClears.outdated(clear("25.24", true), "16.24.1"));
        assertFalse(JungleClears.outdated(clear("unbekannt", false), "16.24.1"));
    }

    private static JungleClears.Clear clear(String patch, boolean converted) {
        return new JungleClears.Clear("Amumu", 160, patch, "", "", "", 16, converted);
    }
}
