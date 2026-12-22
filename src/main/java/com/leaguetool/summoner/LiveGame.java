package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.data.riot.LeagueEntry;
import com.leaguetool.data.riot.Platform;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Laufendes Spiel (spectator-v5) mit Name und Rang aller Spieler. Nur auf Nutzeraktion. Die PUUIDs bleiben in
 * {@link Session}; die Antwort für die Oberfläche ({@link View}) kennt nur Platznummern.
 *
 * <p>Riot erreicht das Modul nur über {@link Riot}; die Abrufe je Spieler laufen nacheinander.
 */
public final class LiveGame {

    /** Was das Live-Spiel von Riot braucht; im Betrieb über den Riot-Client, im Test eine Attrappe. */
    public interface Riot {

        /** spectator-v5: das laufende Spiel oder leer. */
        Optional<JsonNode> activeGame(String puuid) throws IOException;

        /** league-v4: Ranglisten-Einträge eines Spielers. */
        List<LeagueEntry> leagueEntries(String puuid) throws IOException;

        /** Bilanz der letzten Ranked-Spiele mit einem Champion ({@link ChampionStats#recent}). */
        ChampionStats recentStats(String puuid, int champion, int queue) throws IOException;
    }

    /** Eigene Spiele mit dem Champion aus der gespeicherten Historie. */
    public record OwnStats(int games, int wins, String source, String queue) {
    }

    /** @param champion nur bei eigenen Konten, sonst fehlt das Feld */
    public record Player(int slot, boolean bot, String name, String tag, int championKey, List<Integer> spells,
                         RankedEntry solo, RankedEntry flex, boolean self,
                         @JsonInclude(JsonInclude.Include.NON_NULL) OwnStats champion) {
    }

    /** @param side {@code blue} oder {@code red} */
    public record Team(String side, List<Player> players, List<Integer> bans) {
    }

    public record View(boolean inGame, String riotId, String platform, int queueId, String mode, long startedAt,
                       long length, List<Team> teams, int championMatches) {
    }

    /** Das abgefragte Spiel für spätere Fragen zu einem Platz; PUUIDs von Bots sind leer. */
    public record Session(Platform platform, long gameId, int queueId, List<String> puuids, List<Integer> champions) {
    }

    public record Snapshot(View view, Session session) {
    }

    /** Winrate eines Spielers mit seinem Champion (Antwort auf Knopfdruck). */
    public record ChampionRecord(int slot, int games, int wins, int recent, int recentWins, String source, String queue) {
    }

    private LiveGame() {
    }

    /**
     * @param puuid    Spieler, dessen Spiel gesucht wird
     * @param riotId   seine Riot-ID für die Anzeige
     * @param isOwn    ob eine PUUID zu einem eigenen Konto gehört
     * @return leer, wenn er gerade nicht spielt
     */
    public static Optional<Snapshot> load(Riot riot, FileCache cache, Platform platform, String puuid, String riotId,
                                          Predicate<String> isOwn) throws IOException {
        Optional<JsonNode> active = riot.activeGame(puuid);
        if (active.isEmpty()) {
            return Optional.empty();
        }
        JsonNode game = active.get();
        int queueId = game.path("gameQueueConfigId").asInt();
        List<String> puuids = new ArrayList<>();
        List<Integer> champions = new ArrayList<>();
        Map<Integer, List<Player>> players = new HashMap<>();
        for (JsonNode p : game.path("participants")) {
            String playerPuuid = p.path("puuid").asText("");
            boolean bot = p.path("bot").asBoolean(false) || playerPuuid.isBlank();
            int slot = puuids.size();
            int champion = p.path("championId").asInt();
            puuids.add(bot ? "" : playerPuuid);
            champions.add(champion);
            RiotId name = RiotId.split(p.path("riotId").asText(""));
            Map<RankedQueue, RankedEntry> ranked = new EnumMap<>(RankedQueue.class);
            if (!bot) {
                for (LeagueEntry e : riot.leagueEntries(playerPuuid)) {
                    RankedQueue.byRiotName(e.queueType()).ifPresent(q -> ranked.put(q, RankedEntry.of(e, null)));
                }
            }
            // Eigenes Konto: Champion-Winrate gratis aus der gespeicherten Historie.
            OwnStats own = !bot && isOwn.test(playerPuuid) ? ownStats(cache, playerPuuid, champion, queueId) : null;
            players.computeIfAbsent(p.path("teamId").asInt(), t -> new ArrayList<>()).add(new Player(slot, bot,
                    name.name(), name.tag(), champion,
                    List.of(p.path("spell1Id").asInt(), p.path("spell2Id").asInt()),
                    ranked.get(RankedQueue.SOLO), ranked.get(RankedQueue.FLEX), playerPuuid.equals(puuid), own));
        }
        Map<Integer, List<Integer>> bans = new HashMap<>();
        for (JsonNode b : game.path("bannedChampions")) {
            if (b.path("championId").asInt() > 0) {
                bans.computeIfAbsent(b.path("teamId").asInt(), t -> new ArrayList<>()).add(b.path("championId").asInt());
            }
        }
        List<Team> teams = new ArrayList<>();
        for (int teamId : List.of(100, 200)) {
            if (players.containsKey(teamId)) {
                teams.add(new Team(teamId == 100 ? "blue" : "red", players.get(teamId), bans.getOrDefault(teamId, List.of())));
            }
        }
        View view = new View(true, riotId, platform.id(), queueId,
                MatchRow.modeLabel(queueId, game.path("gameMode").asText("")), game.path("gameStartTime").asLong(),
                game.path("gameLength").asLong(), teams, ChampionStats.RECENT_MATCHES);
        Session session = new Session(platform, game.path("gameId").asLong(), queueId, List.copyOf(puuids),
                List.copyOf(champions));
        return Optional.of(new Snapshot(view, session));
    }

    /**
     * Die letzten Ranked-Spiele des Spielers auf Platz {@code slot} mit seinem Champion.
     *
     * @param slot ein Platz der Sitzung mit einem Menschen (keine leere PUUID)
     */
    public static ChampionRecord championRecord(Riot riot, Session session, int slot) throws IOException {
        RankedQueue queue = RankedQueue.forLiveGame(session.queueId());
        ChampionStats stats = riot.recentStats(session.puuids().get(slot), session.champions().get(slot), queue.id());
        return new ChampionRecord(slot, stats.games(), stats.wins(), stats.recent(), stats.recentWins(), "recent",
                queue.label());
    }

    /** Eigene Spiele mit dem Champion in der Queue des Live-Spiels (Ranked: Solo/Duo bzw. Flex), aus dem Cache. */
    private static OwnStats ownStats(FileCache cache, String puuid, int champion, int queueId) {
        RankedQueue queue = RankedQueue.forLiveGame(queueId);
        ChampionStats stats = ChampionStats.stored(HistoryStore.shared(cache, puuid), champion, queue.id());
        return new OwnStats(stats.games(), stats.wins(), "history", queue.label());
    }
}
