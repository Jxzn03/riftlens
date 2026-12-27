package com.leaguetool.calc;

import java.util.Set;

/**
 * Welche Ränge Q, W, E, R auf einem Level möglich sind: höchstens ein Skillpunkt je Level, eine normale Fähigkeit hat
 * Rang n erst ab Level 2n−1, R gibt es auf 6, 11 und 16. Dieselben Regeln wie `clampRanks` in der Oberfläche.
 */
public final class SkillRanks {

    /** R ab Level 1 geschenkt, weitere Ränge kosten auf 6, 11 und 16 einen Punkt. */
    private static final Set<String> FREE_FIRST_ULT = Set.of("Elise", "Karma", "Nidalee");

    private SkillRanks() {
    }

    /** Die gewünschten Ränge, auf das Mögliche gekürzt; Punkte gehen zuerst an R, dann Q, W, E. */
    public static int[] limit(String champion, int level, int[] wanted) {
        boolean jayce = champion.equals("Jayce");
        boolean udyr = champion.equals("Udyr");
        int basicCap = Math.min(jayce || udyr ? 6 : 5, (level + 1) / 2);
        int ultCap = level >= 16 ? 3 : level >= 11 ? 2 : level >= 6 ? 1 : 0;
        int[] ranks = new int[4];
        int points = level;
        if (jayce) {
            ranks[3] = 1;
        } else if (udyr) {
            ranks[3] = clamp(wanted[3], 0, basicCap);
            points -= ranks[3];
        } else if (FREE_FIRST_ULT.contains(champion)) {
            ranks[3] = clamp(wanted[3], 1, 1 + ultCap);
            points -= ranks[3] - 1;
        } else {
            ranks[3] = clamp(wanted[3], 0, ultCap);
            points -= ranks[3];
        }
        for (int i = 0; i < 3; i++) {
            ranks[i] = Math.min(clamp(wanted[i], 0, basicCap), points);
            points -= ranks[i];
        }
        return ranks;
    }

    /** Ränge aus einer Reihenfolge, die nur vergebene Punkte zählt: geschenktes R kommt dazu. */
    public static int[] fromPoints(String champion, int level, int[] counted) {
        int[] wanted = counted.clone();
        if (FREE_FIRST_ULT.contains(champion)) {
            wanted[3]++;
        }
        return limit(champion, level, wanted);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
