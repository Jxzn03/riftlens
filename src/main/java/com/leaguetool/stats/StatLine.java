package com.leaguetool.stats;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Eine Statistik-Zeile: Spiele und Siege zu einem Schlüssel (Champion, Item, Build, Rune …).
 *
 * @param key      Schlüssel, z. B. Item-ID oder Liste von Item-IDs
 * @param games    Anzahl Spiele (Teilnehmer) mit diesem Schlüssel
 * @param wins     davon gewonnen
 * @param pickRate Anteil an der jeweiligen Bezugsgröße (0..1), z. B. an den Spielen des Champions
 * @param <K>      Typ des Schlüssels; muss {@code equals}/{@code hashCode} sinnvoll implementieren
 */
public record StatLine<K>(K key, int games, int wins, double pickRate) implements WinStats {

    public StatLine {
        if (games < 0 || wins < 0 || wins > games) {
            throw new IllegalArgumentException("Ungültige Werte: " + wins + " Siege bei " + games + " Spielen");
        }
    }

    /** Zeile aus Winrate und Spielen, wenn die Quelle keine Siege liefert; die Siege werden zurückgerechnet ({@link #wins}). */
    public static <K> StatLine<K> ofWinRate(K key, double winRate, int games, double pickRate) {
        return new StatLine<>(key, games, wins(games, winRate), pickRate);
    }

    /** Gerundete Siege zu einer Winrate, höchstens {@code games}. */
    public static int wins(int games, double winRate) {
        return (int) Math.min(games, Math.round(games * winRate));
    }

    /** Sortierung nach Spielen absteigend, bei Gleichstand nach Siegen absteigend. */
    public static <K> Comparator<StatLine<K>> byGames() {
        return Comparator.<StatLine<K>>comparingInt(StatLine::games).reversed()
                .thenComparing(Comparator.<StatLine<K>>comparingInt(StatLine::wins).reversed());
    }

    /**
     * Alle Zeilen, häufigste zuerst. Die Sortierung ist stabil: bei vollständigem Gleichstand bleibt die
     * Eingabe-Reihenfolge erhalten.
     */
    public static <K> List<StatLine<K>> mostFrequent(Collection<StatLine<K>> lines) {
        return lines.stream().sorted(byGames()).toList();
    }
}
