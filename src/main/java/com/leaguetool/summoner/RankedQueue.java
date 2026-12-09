package com.leaguetool.summoner;

import java.util.Arrays;
import java.util.Optional;

/** Die Ranked-Warteschlangen mit eigener Anzeige: Queue-Nummer (match-v5), Name (league-v4) und Anzeigename. */
public enum RankedQueue {

    SOLO(420, "RANKED_SOLO_5x5", "Solo/Duo"),
    FLEX(440, "RANKED_FLEX_SR", "Flex");

    private final int id;
    private final String riotName;
    private final String label;

    RankedQueue(int id, String riotName, String label) {
        this.id = id;
        this.riotName = riotName;
        this.label = label;
    }

    public int id() {
        return id;
    }

    public String label() {
        return label;
    }

    public static Optional<RankedQueue> byRiotName(String riotName) {
        return Arrays.stream(values()).filter(q -> q.riotName.equals(riotName)).findFirst();
    }

    /** Warteschlange, deren Spiele zu einem Live-Spiel zählen: Flex bei Flex, sonst Solo/Duo. */
    public static RankedQueue forLiveGame(int queueId) {
        return queueId == FLEX.id ? FLEX : SOLO;
    }
}
