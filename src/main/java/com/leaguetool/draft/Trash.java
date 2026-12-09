package com.leaguetool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Papierkorb von Draft-Archiv und Fearless-Serien, zuletzt Gelöschtes zuerst. Unveränderlich: Jede Änderung liefert
 * einen neuen Stand, den der Speicher zusammen mit seinen übrigen Daten schreibt.
 */
public final class Trash<T> {

    /** So lange bleibt Gelöschtes wiederherstellbar. */
    public static final Duration RETENTION = Duration.ofDays(7);

    /** Etwas Gelöschtes; nach {@link #RETENTION} wird es endgültig entfernt. */
    public record Item<T>(T value, Instant deletedAt) {

        public Instant expiresAt() {
            return deletedAt.plus(RETENTION);
        }
    }

    private final List<Item<T>> items;

    private Trash(List<Item<T>> items) {
        this.items = List.copyOf(items);
    }

    static <T> Trash<T> empty() {
        return new Trash<>(List.of());
    }

    List<Item<T>> items() {
        return items;
    }

    int size() {
        return items.size();
    }

    Optional<T> find(Predicate<T> match) {
        return items.stream().map(Item::value).filter(match).findFirst();
    }

    List<T> findAll(Predicate<T> match) {
        return items.stream().map(Item::value).filter(match).toList();
    }

    /** Mit den neu gelöschten Werten vorn, in ihrer Reihenfolge. */
    Trash<T> add(List<T> values, Instant deletedAt) {
        List<Item<T>> updated = new ArrayList<>();
        values.forEach(value -> updated.add(new Item<>(value, deletedAt)));
        updated.addAll(items);
        return new Trash<>(updated);
    }

    Trash<T> without(Predicate<T> match) {
        return new Trash<>(items.stream().filter(item -> !match.test(item.value())).toList());
    }

    boolean hasExpired(Instant now) {
        return items.stream().anyMatch(item -> !item.expiresAt().isAfter(now));
    }

    Trash<T> withoutExpired(Instant now) {
        return new Trash<>(items.stream().filter(item -> item.expiresAt().isAfter(now)).toList());
    }

    /**
     * @param reader liest den Wert eines Eintrags; {@code null} heißt beschädigt oder ungültig, der Eintrag fällt weg
     */
    static <T> Trash<T> read(JsonNode list, Function<JsonNode, T> reader) {
        List<Item<T>> loaded = new ArrayList<>();
        for (JsonNode node : list) {
            T value = reader.apply(node);
            if (value != null && node.path("deletedAt").isTextual()) {
                try {
                    loaded.add(new Item<>(value, Instant.parse(node.path("deletedAt").asText())));
                } catch (RuntimeException e) {
                    // beschädigter Zeitpunkt: Eintrag überspringen
                }
            }
        }
        return new Trash<>(loaded);
    }

    void write(ArrayNode list, BiConsumer<ObjectNode, T> writer) {
        for (Item<T> item : items) {
            ObjectNode node = list.addObject();
            writer.accept(node, item.value());
            node.put("deletedAt", item.deletedAt().toString());
        }
    }
}
