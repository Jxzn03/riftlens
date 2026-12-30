package com.leaguetool.summoner;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Auswertung gespeicherter Historien: Match-Zeilen (ohne Übungstool und Remakes) und die häufigen Mitspieler, auf die jede Zeile
 * mit {@code mates} verweist. Die Winrate je Duo rechnet die Anzeige, damit der Modus-Filter mitwirkt. Liest nur.
 */
public record MatchOverview(List<MatchRow> matches, List<MateName> mates) {

    /** Ab so vielen gemeinsamen Spielen gilt ein Teamkollege als häufiger Mitspieler (Duo/Premade). */
    public static final int MIN_SHARED_GAMES = 3;
    private static final int MAX_MATES = 15;
    private static final Comparator<MatchRow> NEWEST_FIRST = Comparator.comparingLong(MatchRow::startedAt).reversed();

    public record MateName(String name, String tag) {
    }

    /** Darf fehlende Namen der gewählten Mitspieler nachtragen, bevor sie gelesen werden. */
    @FunctionalInterface
    interface NameResolver {
        NameResolver NONE = (history, refs) -> { };

        void resolve(SummonerHistory history, List<Integer> refs) throws IOException;
    }

    private record Found(MatchRow row, JsonNode stored) {
        static Found of(String id, JsonNode stored) {
            return new Found(MatchRow.of(id, stored), stored);
        }
    }

    /**
     * Alle Matches der Historie: erst die abgefragten {@code ids} in Riots Reihenfolge (neueste zuerst), dann alle
     * übrigen gespeicherten nach Startzeit absteigend (Nutzerwunsch 05.12.2026): Die Anzahl bestimmt nur, wie weit neu
     * geladen wird; was schon im Cache liegt, wird immer gezeigt.
     */
    static MatchOverview of(SummonerHistory history, List<String> ids, NameResolver names) throws IOException {
        List<Found> found = new ArrayList<>();
        for (String id : ids) {
            history.match(id).map(m -> Found.of(id, m)).filter(f -> isListed(f.row()))
                    .ifPresent(found::add);
        }
        Set<String> listed = new HashSet<>(ids);
        List<Found> older = new ArrayList<>();
        for (JsonNode m : history.matches()) {
            String id = m.path("id").asText("");
            if (!id.isEmpty() && !listed.contains(id)) {
                Found f = Found.of(id, m);
                if (isListed(f.row())) {
                    older.add(f);
                }
            }
        }
        older.sort(Comparator.comparing(Found::row, NEWEST_FIRST));
        found.addAll(older);

        Map<Integer, Integer> games = new HashMap<>();
        for (Found f : found) {
            f.stored().path("mates").forEach(ref -> games.merge(ref.asInt(), 1, Integer::sum));
        }
        List<Integer> selected = frequent(games);
        names.resolve(history, selected);
        Map<Integer, Integer> position = positions(selected);
        List<MatchRow> rows = new ArrayList<>();
        for (Found f : found) {
            List<Integer> refs = new ArrayList<>();
            f.stored().path("mates").forEach(ref -> refs.add(position.get(ref.asInt())));
            refs.removeIf(Objects::isNull);
            rows.add(f.row().withMates(refs));
        }
        return new MatchOverview(rows, selected.stream().map(ref -> name(history.mate(ref))).toList());
    }

    /**
     * Match-Zeilen mehrerer Konten, neueste zuerst. Jede Zeile trägt die Kontonummer (Index in {@code puuids}) und eine
     * eindeutige ID: Ein Spiel zweier eigener Konten zusammen zählt für beide. Mitspieler werden über alle Konten nach
     * PUUID zusammengezählt; eigene Konten zählen nicht als Mitspieler.
     */
    public static MatchOverview combined(List<SummonerHistory> histories, List<String> puuids) {
        List<MatchRow> rows = new ArrayList<>();
        List<List<String>> rowMates = new ArrayList<>();
        Map<String, Integer> games = new HashMap<>();
        Map<String, SummonerHistory.Mate> known = new HashMap<>();
        for (int account = 0; account < histories.size(); account++) {
            SummonerHistory history = histories.get(account);
            for (JsonNode m : history.matches()) {
                MatchRow row = MatchRow.of(m.path("id").asText(""), m);
                if (!isListed(row)) {
                    continue;
                }
                row = row.forAccount(account);
                List<String> mates = new ArrayList<>();
                for (JsonNode ref : m.path("mates")) {
                    SummonerHistory.Mate mate = history.mate(ref.asInt());
                    if (mate == null || mate.puuid().isBlank() || puuids.contains(mate.puuid())) {
                        continue;
                    }
                    mates.add(mate.puuid());
                    known.merge(mate.puuid(), mate, (old, now) -> old.name().isBlank() ? now : old);
                    games.merge(mate.puuid(), 1, Integer::sum);
                }
                rows.add(row);
                rowMates.add(mates);
            }
        }
        List<String> selected = frequent(games);
        Map<String, Integer> position = positions(selected);
        List<MatchRow> linked = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            linked.add(rows.get(i).withMates(rowMates.get(i).stream().map(position::get).filter(Objects::nonNull).toList()));
        }
        linked.sort(NEWEST_FIRST);
        return new MatchOverview(linked, selected.stream().map(puuid -> name(known.get(puuid))).toList());
    }

    /** Erscheint das Match im Summoner-Tab? Übungstool und Remakes nicht (Nutzerwunsch 30.12.2026). */
    private static boolean isListed(MatchRow row) {
        return !MatchRow.isExcluded(row.queueId()) && !row.remake();
    }

    /** Zeilen aller Konten ohne Mitspieler, nur aus dem Cache; für ein nie abgefragtes Konto leer. */
    public static List<MatchRow> rows(FileCache cache, Collection<String> puuids) {
        return puuids.stream().flatMap(puuid -> rows(HistoryStore.shared(cache, puuid)).stream()).toList();
    }

    /** Zeilen eines Kontos ohne Mitspieler, z. B. weitere eigene Konten für Empfehlungen. */
    public static List<MatchRow> rows(SummonerHistory history) {
        return history.matches().stream().map(m -> MatchRow.of("", m)).filter(r -> !MatchRow.isExcluded(r.queueId())).toList();
    }

    /** Die häufigsten Mitspieler ab {@link #MIN_SHARED_GAMES} Spielen, bei Gleichstand nach Schlüssel. */
    private static <K extends Comparable<K>> List<K> frequent(Map<K, Integer> games) {
        return games.entrySet().stream()
                .filter(e -> e.getValue() >= MIN_SHARED_GAMES)
                .sorted(Map.Entry.<K, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(MAX_MATES).map(Map.Entry::getKey).toList();
    }

    private static <K> Map<K, Integer> positions(List<K> selected) {
        Map<K, Integer> position = new HashMap<>();
        selected.forEach(key -> position.put(key, position.size()));
        return position;
    }

    private static MateName name(SummonerHistory.Mate mate) {
        return new MateName(mate.name(), mate.tag());
    }
}
