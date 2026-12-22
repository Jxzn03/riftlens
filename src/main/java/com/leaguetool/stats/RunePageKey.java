package com.leaguetool.stats;

import java.util.List;

/**
 * Schlüssel einer kompletten Runenseite für die Statistik: vier Primär-Runen (Keystone zuerst), zwei
 * Sekundär-Runen und drei Shards (Offensive, Flex, Defensive), jeweils in der Reihenfolge der Quelle. Es wird nicht
 * sortiert: Seiten, die sich nur in der Reihenfolge unterscheiden, sind verschiedene Schlüssel.
 */
public record RunePageKey(int primaryStyle, int subStyle, List<Integer> primaryPerks, List<Integer> subPerks,
                          List<Integer> shards) {

    public RunePageKey {
        primaryPerks = List.copyOf(primaryPerks);
        subPerks = List.copyOf(subPerks);
        shards = List.copyOf(shards);
    }
}
