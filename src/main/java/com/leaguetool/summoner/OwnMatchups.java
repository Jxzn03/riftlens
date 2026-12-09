package com.leaguetool.summoner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Eigene Matchup-Bilanz für den Draft: aus der gespeicherten Match-Historie des eigenen Kontos, ohne Riot-Abruf.
 * Gezählt werden Spiele auf Summoner's Rift mit festen Positionen (Normal, Ranked, Swiftplay, Clash) mit bekanntem
 * Lane-Gegner, ohne Remakes. Enthält nur Champions und Ergebnisse des eigenen Kontos, keine Daten anderer Spieler.
 */
public final class OwnMatchups {

    /** Wie {@link SummonerRecommendations}: Queues mit festen Positionen. */
    static final Set<Integer> RIFT_QUEUES = Set.of(400, 420, 430, 440, 480, 490, 700, 710); // 710: 5v5 Teamranked (Summoner's Rift)

    /** Spiele und Siege. */
    public record Tally(int games, int wins) {
    }

    /** Bilanz eines eigenen Champions gegen einen Gegner, mit K/D/A. */
    public record Line(int key, int games, int wins, int kills, int deaths, int assists) {
    }

    /** Bilanz gegen einen Lane-Gegner; {@code champions} nach Spielen absteigend. */
    public record Versus(int games, int wins, List<Line> champions) {
    }

    /**
     * @param games  gezählte Spiele mit Lane-Gegner
     * @param newest Startzeit des neuesten gezählten Spiels
     * @param vs     Gegner-Key → Bilanz
     * @param any    Gegner-Key → Bilanz gegen diesen Champion auf jeder Position des Gegnerteams (enthält die Lane-Spiele;
     *               bei Einträgen ohne gespeichertes Gegnerteam zählt nur der Lane-Gegner)
     * @param own    eigener Champion → Bilanz auf allen Positionen, auch ohne Lane-Gegner
     */
    public record Result(int games, long newest, Map<Integer, Versus> vs, Map<Integer, Versus> any,
                         Map<Integer, Tally> own) {
    }

    private OwnMatchups() {
    }

    public static Result of(List<MatchRow> matches) {
        Map<Integer, Counter> vs = new TreeMap<>();
        Map<Integer, Counter> any = new TreeMap<>();
        Map<Integer, Counter> own = new TreeMap<>();
        int games = 0;
        long newest = 0;
        for (MatchRow m : matches) {
            // Ohne Details (älteres Schema) fehlen Positionen und Lane-Gegner: das Match zählt erst nach dem Neuladen.
            if (m.details() == null || !RIFT_QUEUES.contains(m.queueId()) || m.remake()) {
                continue;
            }
            own.computeIfAbsent(m.championKey(), k -> new Counter()).add(m);
            newest = Math.max(newest, m.startedAt());
            MatchRow.Opponent opponent = m.details().opponent();
            Set<Integer> enemies = new java.util.LinkedHashSet<>();
            if (m.details().enemies() != null) {
                enemies.addAll(m.details().enemies());
            }
            if (opponent != null && opponent.key() > 0) {
                enemies.add(opponent.key());
            }
            for (int enemy : enemies) {
                if (enemy > 0) {
                    Counter group = any.computeIfAbsent(enemy, k -> new Counter());
                    group.add(m);
                    group.champions.computeIfAbsent(m.championKey(), k -> new Counter()).add(m);
                }
            }
            if (opponent == null || opponent.key() <= 0) {
                continue;
            }
            games++;
            Counter group = vs.computeIfAbsent(opponent.key(), k -> new Counter());
            group.add(m);
            group.champions.computeIfAbsent(m.championKey(), k -> new Counter()).add(m);
        }
        Map<Integer, Versus> outVs = versus(vs);
        Map<Integer, Versus> outAny = versus(any);
        Map<Integer, Tally> outOwn = new TreeMap<>();
        own.forEach((key, c) -> outOwn.put(key, new Tally(c.games, c.wins)));
        return new Result(games, newest, outVs, outAny, outOwn);
    }

    private static Map<Integer, Versus> versus(Map<Integer, Counter> groups) {
        Map<Integer, Versus> out = new TreeMap<>();
        groups.forEach((key, group) -> {
            List<Line> champions = new ArrayList<>();
            group.champions.forEach((champion, c) -> champions.add(
                    new Line(champion, c.games, c.wins, c.kills, c.deaths, c.assists)));
            champions.sort(Comparator.comparingInt(Line::games).reversed());
            out.put(key, new Versus(group.games, group.wins, champions));
        });
        return out;
    }

    /** Zähler beim Durchlauf; je Gegner dazu die eigenen Champions. */
    private static final class Counter {
        int games;
        int wins;
        int kills;
        int deaths;
        int assists;
        final Map<Integer, Counter> champions = new TreeMap<>();

        void add(MatchRow m) {
            games++;
            wins += m.win() ? 1 : 0;
            kills += m.kills();
            deaths += m.deaths();
            assists += m.assists();
        }
    }
}
