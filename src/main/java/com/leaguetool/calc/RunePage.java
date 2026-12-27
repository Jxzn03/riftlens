package com.leaguetool.calc;

import com.leaguetool.model.Item;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Runenseite des Build-Rechners: gewählte Runen, Shards und Stapel je Rune. */
public record RunePage(List<Integer> runes, List<Integer> shards, Map<Integer, Integer> stacks) {

    private static final int MAX_RUNES = 6;
    private static final int MAX_SHARDS = 3;

    /**
     * Begrenzt auf eine volle Seite (jede Rune einmal, Shards auch doppelt); Stapel zählen nur für gewählte Runen, die von
     * Jack of All Trades und Magical Footwear kommen aus den Items des Builds.
     */
    public static RunePage of(List<Integer> runes, List<Integer> shards, Map<Integer, Integer> stacks, List<Item> build) {
        List<Integer> chosen = runes.stream().distinct().limit(MAX_RUNES).toList();
        Map<Integer, Integer> counted = new HashMap<>(stacks);
        counted.keySet().retainAll(chosen);
        if (chosen.contains(JackStacks.RUNE_ID)) {
            counted.put(JackStacks.RUNE_ID, JackStacks.count(build));
        }
        if (chosen.contains(RuneEffects.FOOTWEAR_ID)) {
            counted.put(RuneEffects.FOOTWEAR_ID, build.stream().anyMatch(Item::isBoots) ? 1 : 0);
        }
        return new RunePage(chosen, shards.stream().limit(MAX_SHARDS).toList(), counted);
    }

    /** Werte der Seite auf diesem Level. */
    public StatBlock at(int level) {
        return RuneEffects.stats(runes, shards, stacks, level);
    }

    /** Anzahl gewählter Runen und Shards. */
    public int size() {
        return runes.size() + shards.size();
    }
}
