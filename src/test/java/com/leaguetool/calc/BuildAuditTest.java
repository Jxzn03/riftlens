package com.leaguetool.calc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.leaguetool.data.ddragon.DDragonParser;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.BaseStats;
import com.leaguetool.model.Item;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 50 ganze Builds (alle Rollen, Level 1/6/11/16/18, mit und ohne Runen) gegen Sollwerte, die ohne Blick in diesen Code
 * allein aus League-Wiki und Data Dragon gerechnet wurden (Patch 16.24.1, {@code build-audit/builds.json}). Grundwerte
 * und Items sind fest, der Test braucht kein Netz.
 *
 * <p>Nicht geprüft, weil nur das Spiel es klären kann oder eine bewusste Grenze vorliegt: Lebensregeneration mit
 * Spirit Visage, Lebens- und Manaregeneration mit World Atlas (Data Dragon nennt keine Werte), Lauftempo mit
 * Celerity (Builds 2 und 46), das Angriffstempo von Jhin
 * (Champion-Passive), die Umrechnung von Overgrowth-Leben (AD bzw. AP, Builds 25, 30, 32) und die Ressource von
 * Mordekaiser und Bel'Veth.
 */
class BuildAuditTest {

    private static final double TOLERANCE = 0.001;

    @BeforeEach
    void installShippedValues() {
        ItemPassives.install(ItemPassives.baseline());
        RuneEffects.install(RuneEffects.defaults(), RuneEffects.DEFAULT_SHARD_ROWS);
    }

    @Test
    void buildsMatchTheExpectedValues() throws IOException {
        Map<Integer, Item> items = new DDragonParser().parseItems(resource("item.json")).stream()
                .collect(Collectors.toMap(Item::id, i -> i));
        List<String> differences = new ArrayList<>();
        int checked = 0;
        for (JsonNode build : new ObjectMapper().readTree(resource("builds.json"))) {
            List<Item> chosen = new ArrayList<>();
            build.path("items").forEach(id -> chosen.add(items.get(id.asInt())));
            checked += check(build, chosen, "ohneRunen", RunePage.of(List.of(), List.of(), Map.of(), chosen), differences);
            checked += check(build, chosen, "mitRunen", runePage(build, chosen), differences);
        }
        assertEquals(List.of(), differences);
        assertTrue(checked > 1500, "geprüfte Werte: " + checked);
    }

    private static int check(JsonNode build, List<Item> items, String variant, RunePage runes, List<String> differences) {
        double[] v = new double[20];
        for (int i = 0; i < v.length; i++) {
            v[i] = build.path("base").get(i).asDouble();
        }
        BaseStats base = new BaseStats(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12],
                v[13], v[14], v[15], v[16], v[17], v[18], v[19]);
        int level = build.path("level").asInt();
        BuildTotals totals = BuildCalculator.totals(items);
        FinalStats f = ChampionBuildCalculator.compute(base, level, totals.stats().plus(runes.at(level)),
                build.path("asRatio").asDouble(), AdaptiveType.valueOf(build.path("adaptive").asText()),
                ChampionBuildCalculator.usesMana(base));
        List<String> immobilizes = new ArrayList<>();
        build.path("immobilizes").forEach(slot -> immobilizes.add(slot.asText()));

        int checked = 0;
        for (Map.Entry<String, JsonNode> expected : build.path(variant).properties()) {
            String key = expected.getKey();
            double actual = switch (key) {
                case "hp" -> f.maxHealth();
                case "hp5" -> f.healthRegen();
                case "mana" -> f.maxMana();
                case "mp5" -> f.manaRegen();
                case "ad" -> f.totalAd();
                case "ap" -> f.abilityPower();
                case "armor" -> f.armor();
                case "mr" -> f.magicResist();
                case "attackSpeed" -> f.attackSpeed();
                case "ms" -> f.moveSpeed();
                case "abilityHaste" -> f.abilityHaste();
                case "crit" -> f.critChance();
                case "healShield" -> f.healShieldPower();
                case "tenacity" -> f.bonus().get(StatType.TENACITY);
                case "slowResist" -> f.bonus().get(StatType.SLOW_RESIST);
                case "gold" -> totals.totalGold();
                case "summonerHaste" -> f.summonerSpellHaste();
                case "ehpPhys" -> f.effectiveHealthPhysical();
                case "ehpMag" -> f.effectiveHealthMagic();
                case "hasteQ", "hasteW", "hasteE", "hasteR" -> {
                    String slot = key.substring(5);
                    yield f.abilityHaste(AbilitySlot.valueOf(slot), immobilizes.contains(slot));
                }
                default -> throw new IllegalStateException(key);
            };
            checked++;
            if (Math.abs(actual - expected.getValue().asDouble()) > TOLERANCE) {
                differences.add("Build " + build.path("id").asInt() + " " + build.path("champion").asText() + " "
                        + variant + " " + key + ": " + actual + " statt " + expected.getValue().asDouble());
            }
        }
        return checked;
    }

    private static RunePage runePage(JsonNode build, List<Item> items) {
        List<Integer> runes = new ArrayList<>();
        build.path("runes").forEach(id -> runes.add(id.asInt()));
        List<Integer> shards = new ArrayList<>();
        build.path("shards").forEach(id -> shards.add(id.asInt()));
        Map<Integer, Integer> stacks = new HashMap<>();
        build.path("stacks").properties()
                .forEach(e -> stacks.put(Integer.parseInt(e.getKey()), e.getValue().asInt()));
        return RunePage.of(runes, shards, stacks, items);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = BuildAuditTest.class.getResourceAsStream("/build-audit/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
