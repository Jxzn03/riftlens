package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * In welchen gespeicherten Matches kommt ein Spieler vor? Findet auch Spiele, die über einen anderen Spieler in den Cache
 * kamen (z. B. Duo-Partner) und deshalb in keiner eigenen Historie stehen. Nur im Speicher und nie größer als der
 * Ordner; gemerkt sind Hashwerte, ein Treffer muss also am Match selbst bestätigt werden. Die Teilnehmer eines Matches ändern
 * sich nie, jede Datei wird deshalb nur einmal gelesen.
 */
public final class ParticipantIndex {

    private static final String SUFFIX = ".json.gz";
    private static final Map<FileCacheKey, int[]> KNOWN = new ConcurrentHashMap<>();

    /** Der Ablageort gehört dazu: Tests und Testinstanzen nutzen eigene Ordner. */
    private record FileCacheKey(String folder, String id) {
    }

    private ParticipantIndex() {
    }

    /** IDs der gespeicherten Matches, in denen der Spieler wahrscheinlich vorkommt (Hash-Treffer). */
    public static List<String> matches(FileCache cache, String puuid) throws IOException {
        String folder = cache.pathFor(FileCache.GLOBAL, MatchParticipants.DIR).toString();
        List<String> ids = cache.list(FileCache.GLOBAL, MatchParticipants.DIR).stream()
                .map(name -> name.substring(name.replace('\\', '/').lastIndexOf('/') + 1))
                .filter(name -> name.endsWith(SUFFIX)).map(name -> name.substring(0, name.length() - SUFFIX.length()))
                .filter(MatchParticipants::isMatchId).toList();
        var present = ids.stream().map(id -> new FileCacheKey(folder, id)).collect(Collectors.toSet());
        KNOWN.keySet().removeIf(key -> key.folder().equals(folder) && !present.contains(key));
        int wanted = puuid.hashCode();
        return ids.parallelStream().filter(id -> {
            int[] players = KNOWN.computeIfAbsent(new FileCacheKey(folder, id), key -> read(cache, id));
            if (players == null) {
                return false;
            }
            for (int player : players) {
                if (player == wanted) {
                    return true;
                }
            }
            return false;
        }).toList();
    }

    /** {@code null}, wenn die Datei gerade nicht lesbar ist: dann versucht es die nächste Anfrage wieder. */
    private static int[] read(FileCache cache, String id) {
        return MatchParticipants.read(cache, id).map(stored -> StreamSupport.stream(stored.path("players").spliterator(), false)
                .map((JsonNode p) -> p.path("puuid").asText("")).mapToInt(String::hashCode).toArray()).orElse(null);
    }
}
