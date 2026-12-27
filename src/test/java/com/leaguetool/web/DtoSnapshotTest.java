package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.calc.TestBuilds;
import com.leaguetool.calc.FinalStats;
import com.leaguetool.calc.StatBlock;
import com.leaguetool.calc.StatType;
import com.leaguetool.data.GameData;
import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsPairs;
import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.calc.WikiAbilityMath;
import com.leaguetool.data.wiki.WikiChampionData;
import com.leaguetool.data.wiki.WikiLeveling;
import com.leaguetool.data.wiki.WikiRatio;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.BaseStats;
import com.leaguetool.model.Champion;
import com.leaguetool.model.ChampionInfo;
import com.leaguetool.model.Item;
import com.leaguetool.model.ItemGold;
import com.leaguetool.model.Rune;
import com.leaguetool.model.RuneTree;
import com.leaguetool.testutil.Json;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Hält komplette JSON-Antworten fest, damit Umbauten an ihrer Erzeugung nichts unbemerkt verschieben. Bei gewollter
 * Änderung den Stand aus {@code target/snapshots/} nach {@code src/test/resources/snapshots/} übernehmen.
 */
class DtoSnapshotTest {

    private static final BaseStats STATS = new BaseStats(590, 104, 418, 25, 330, 21, 4.2, 30, 1.3, 550, 2.5, 0.6, 8, 0.8,
            0, 0, 53, 3, 0.668, 2.2);

    @Test
    void lolalyticsReport() throws IOException {
        assertSnapshot("lolalytics-report", StatsDto.lolalyticsReport(build(), data(), "middle", false));
    }

    @Test
    void wikiAbilitiesHasteAndStaticCooldowns() throws IOException {
        List<WikiAbility> abilities = List.of(
                ability(AbilitySlot.Q, "Stuns the target.", false, new WikiLeveling("Schaden", List.of(40.0, 65.0, 90.0),
                        List.of(new WikiRatio(List.of(50.0), "AP"), new WikiRatio(List.of(10.0, 20.0), "bonus AD")), "")),
                ability(AbilitySlot.W, "", true, new WikiLeveling("Unbekannt", List.of(10.0),
                        List.of(new WikiRatio(List.of(5.0), "of target's soul")), "")),
                ability(AbilitySlot.E, "", false, new WikiLeveling("Nur Text", List.of(), List.of(), "siehe Beschreibung")));
        FinalStats stats = TestBuilds.compute(STATS, 11, bonus());
        assertSnapshot("wiki-abilities", com.leaguetool.util.Json.obj("abilities", BuildDto.wikiAbilities(abilities, stats),
                "haste", WikiAbilityMath.hasteBySlot(abilities, stats), "staticCooldowns", WikiAbilityMath.staticCooldownSlots(abilities)));
    }

    @Test
    void baseAndFinalRows() throws IOException {
        Champion champion = new Champion("Ahri", 103, "Ahri", "", "", List.of(), "Mana", new ChampionInfo(3, 4, 8, 5), STATS,
                "Ahri.png");
        WikiChampionData wiki = new WikiChampionData("Ahri", "Ahri", 103, "", "Mana", "Ranged", "Magic", List.of("Middle"),
                List.of(), 590, 104, 0, 25, 21, 4.2, 30, 1.3, 2.5, 0.6, 8, 0.8, 53, 2.5, 0.668, 2.5, 0.625, 550, 335,
                OptionalDouble.of(0.2), OptionalDouble.of(1.0), OptionalDouble.empty(), Map.of());
        assertSnapshot("build-rows", com.leaguetool.util.Json.obj("base", BuildDto.baseRows(champion, wiki),
                "dataDragonOnly", BuildDto.baseRows(champion),
                "finals", BuildDto.finalRows(TestBuilds.compute(STATS, 18, bonus())),
                "wikiExtra", BuildDto.wikiExtraRows(wiki), "wikiInfo", BuildDto.wikiInfo(wiki)));
    }

    private static StatBlock bonus() {
        StatBlock block = StatBlock.EMPTY;
        for (StatType type : StatType.values()) {
            // Die Umrechnungen der Champion-Passiven prüft TargetTest; hier würden sie sich gegenseitig verdecken.
            if (type.ordinal() > StatType.ARMOR_PERCENT.ordinal()) {
                continue;
            }
            block = block.with(type, 20);
        }
        return block;
    }

    private static WikiAbility ability(AbilitySlot slot, String description, boolean staticCooldown, WikiLeveling leveling) {
        return new WikiAbility("Ahri", slot, "Fähigkeit " + slot, description, List.of(leveling), "7", List.of(7.0),
                "55", "Mana", "900", "0.25", "Magic", "", "", "", "", staticCooldown);
    }

    private static void assertSnapshot(String name, Object value) throws IOException {
        String actual = Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        Path out = Path.of("target", "snapshots", name + ".json");
        Files.createDirectories(out.getParent());
        Files.writeString(out, actual);
        try (InputStream in = DtoSnapshotTest.class.getResourceAsStream("/snapshots/" + name + ".json")) {
            JsonNode expected = in == null ? null : Json.MAPPER.readTree(in);
            // Zahlen mit Toleranz: Summen über Maps ohne feste Reihenfolge runden je Programmlauf anders.
            assertTrue(expected != null && expected.equals(DtoSnapshotTest::compare, Json.tree(actual)),
                    "Abweichung von snapshots/" + name + ".json, neu: " + out);
        }
    }

    private static int compare(JsonNode a, JsonNode b) {
        if (a.isNumber() && b.isNumber()) {
            return Math.abs(a.doubleValue() - b.doubleValue()) <= 1e-9 ? 0 : 1;
        }
        return a.equals(b) ? 0 : 1;
    }

    private static Item item(int id, int depth, String... tags) {
        return new Item(id, "Item " + id, "", "", new ItemGold(0, 3000, 2100, true), List.of(tags), Map.of(), List.of(),
                List.of(), Set.of(11), true, depth, "", false, id + ".png", 0);
    }

    private static Rune rune(int id, int tree, int slot) {
        return new Rune(id, "r" + id, "Rune " + id, "", "", "r.png", tree, slot);
    }

    private static GameData data() {
        List<Item> items = new ArrayList<>(List.of(item(3020, 2, "Boots"), item(1001, 1, "Boots")));
        for (int id : new int[] {1056, 2003, 3118, 4645, 3089, 3157, 3135, 3041, 6655, 3165, 3102}) {
            items.add(item(id, 3));
        }
        RuneTree domination = new RuneTree(8100, "d", "Domination", "d.png", List.of(
                List.of(rune(8112, 8100, 0), rune(8128, 8100, 0)), List.of(rune(8139, 8100, 1), rune(8143, 8100, 1)),
                List.of(rune(8140, 8100, 2)), List.of(rune(8105, 8100, 3))));
        RuneTree sorcery = new RuneTree(8200, "s", "Sorcery", "s.png", List.of(List.of(rune(8214, 8200, 0)),
                List.of(rune(8226, 8200, 1)), List.of(rune(8210, 8200, 2), rune(8234, 8200, 2))));
        return new GameData("16.22.1", false, List.of(), items, List.of(domination, sorcery), List.of());
    }

    private static LolalyticsBuild.Entry entry(String key, double winRate, int games) {
        return new LolalyticsBuild.Entry(key, winRate, games / 100_000.0, games);
    }

    private static LolalyticsBuild.Entry timed(String key, double winRate, int games, int minute) {
        return new LolalyticsBuild.Entry(key, winRate, games / 100_000.0, games, minute);
    }

    private static Map<Integer, LolalyticsBuild.Entry> byId(LolalyticsBuild.Entry... entries) {
        Map<Integer, LolalyticsBuild.Entry> map = new LinkedHashMap<>();
        for (LolalyticsBuild.Entry e : entries) {
            map.put(Integer.valueOf(e.key()), e);
        }
        return map;
    }

    /**
     * Deckt die Sonderfälle ab: unbekannte Schlüssel, nicht fertige Boots, Snowballing-Item in Core-Build und Itemplatz,
     * abgeleitetes zweites Item, empfohlene Runenseite, Counters mit Blind-Pick und alle Skill-Listen.
     */
    private static LolalyticsBuild build() {
        Map<Integer, LolalyticsPairs.Stat> matchups = new LinkedHashMap<>();
        for (int i = 1; i <= 10; i++) {
            matchups.put(i, new LolalyticsPairs.Stat(0.45 + i * 0.01, 1_000 + i * 100, (i - 5) * 0.01, (i - 5) * 0.008));
        }
        List<LolalyticsBuild.RunePage> pages = List.of(
                new LolalyticsBuild.RunePage(List.of(8112, 8139, 8140, 8105), List.of(8226, 8210), List.of(5005, 5008, 5001),
                        0.52, 60_000, true),
                new LolalyticsBuild.RunePage(List.of(8128, 8143, 8140, 8105), List.of(8226, 8234), List.of(5008, 5008, 5001),
                        0.54, 8_000, false));
        return new LolalyticsBuild(100_000, 0.515, 0.09, 0.03,
                List.of(entry("1056_2003_2003", 0.53, 90_000), entry("", 0.48, 2_000), entry("1056_2003", 0.55, 400)),
                List.of(entry("3118_3020_4645", 0.536, 20_000), entry("3041_3020_3118", 0.66, 9_000),
                        entry("6655_3020_4645", 0.55, 7_000), entry("3118_4645_3089", 0.52, 5_000),
                        entry("3102_3020_3089", 0.5, 300)),
                List.of(entry("3020", 0.539, 57_000), entry("1001", 0.4, 3_000), entry("x", 0.5, 3_000)),
                new LolalyticsBuild.Runes(
                        byId(entry("8112", 0.53, 86_000), entry("8128", 0.54, 9_000), entry("8139", 0.50, 50_000),
                                entry("8143", 0.56, 30_000), entry("8140", 0.52, 70_000), entry("8105", 0.52, 70_000)),
                        byId(entry("8226", 0.52, 40_000), entry("8210", 0.49, 30_000), entry("8234", 0.57, 20_000)),
                        Map.of(LolalyticsBuild.ShardRow.OFFENSE, byId(entry("5005", 0.50, 41_000), entry("5008", 0.55, 34_000)),
                                LolalyticsBuild.ShardRow.FLEX, byId(entry("5008", 0.53, 60_000)),
                                LolalyticsBuild.ShardRow.DEFENSE, byId(entry("5001", 0.52, 22_000))),
                        pages),
                new LolalyticsBuild.Skills(List.of(entry("QWE", 0.534, 80_000), entry("EQW", 0.51, 9_000)),
                        List.of(entry("213114", 0.531, 66_000)), List.of(entry("213114131343322", 0.559, 61_000))),
                List.of(entry("4_14", 0.535, 70_000), entry("4_12", 0.5, 500)),
                new LolalyticsPairs(Map.of("middle", matchups)),
                new LolalyticsBuild.Damage(1, 2, 3), List.of(),
                List.of(new LolalyticsBuild.ItemSlot(1, List.of(timed("3118", 0.539, 60_000, 11),
                                timed("3041", 0.60, 10_000, 12), timed("6655", 0.521, 30_000, 11),
                                timed("3165", 0.5, 200, 13))),
                        new LolalyticsBuild.ItemSlot(3, List.of(timed("3157", 0.566, 20_000, 27))),
                        new LolalyticsBuild.ItemSlot(4, List.of(timed("3089", 0.60, 7_000, 31), timed("3041", 0.7, 2_000, 30))),
                        new LolalyticsBuild.ItemSlot(5, List.of(timed("3089", 0.62, 900, 34)))));
    }
}
