package com.leaguetool.calc.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Stand und Änderungsverlauf eines Patch-Abgleichs in {@code cache/_global/<ordner>/}: {@code state.json} (der zuletzt
 * gültige Stand) und {@code history.json} (Änderungen je Patch, die letzten {@value #MAX_HISTORY} Einträge).
 */
final class PatchSyncStore {

    private static final System.Logger LOG = System.getLogger(PatchSyncStore.class.getName());

    private static final int MAX_HISTORY = 30;

    private final FileCache cache;
    private final String stateKey;
    private final String historyKey;

    /** @param folder Ordner im globalen Cache, z. B. {@code item-passives} */
    PatchSyncStore(FileCache cache, String folder) {
        this.cache = cache;
        this.stateKey = folder + "/state.json";
        this.historyKey = folder + "/history.json";
    }

    /** Gespeicherter Stand; leer, wenn er fehlt oder unlesbar ist (dann gilt der eingebaute Stand). */
    Optional<JsonNode> readState() {
        try {
            return cache.readText(FileCache.GLOBAL, stateKey).map(Json::parseOrThrow);
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING,
                    "Gespeicherter Stand des Patch-Abgleichs unlesbar, es gilt der eingebaute", e);
            return Optional.empty();
        }
    }

    /** Speichert den Stand (ein Record, über Jackson). */
    void writeState(Object state) throws IOException {
        cache.writeText(FileCache.GLOBAL, stateKey, Json.pretty(Json.MAPPER.valueToTree(state)));
    }

    /**
     * Hängt neue Änderungen eines Patches an den Verlauf; fehlt er oder ist er beschädigt, beginnt ein neuer.
     *
     * @return alle Änderungen, die der Verlauf für diesen Patch kennt (auch aus früheren Abgleichen)
     */
    List<String> appendHistory(String patch, List<String> changes) throws IOException {
        ArrayNode history = readHistory();
        if (!changes.isEmpty()) {
            ObjectNode entry = history.addObject().put("patch", patch).put("date", LocalDate.now().toString());
            changes.forEach(entry.putArray("changes")::add);
            while (history.size() > MAX_HISTORY) {
                history.remove(0);
            }
            cache.writeText(FileCache.GLOBAL, historyKey, Json.pretty(history));
        }
        List<String> ofPatch = new ArrayList<>();
        for (JsonNode entry : history) {
            if (patch.equals(entry.path("patch").asText())) {
                entry.path("changes").forEach(c -> ofPatch.add(c.asText()));
            }
        }
        return ofPatch;
    }

    private ArrayNode readHistory() {
        try {
            JsonNode node = cache.readText(FileCache.GLOBAL, historyKey).map(Json::parseOrThrow).orElse(null);
            return node instanceof ArrayNode array ? array : Json.MAPPER.createArrayNode();
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Verlauf des Patch-Abgleichs unlesbar, er beginnt neu", e);
            return Json.MAPPER.createArrayNode();
        }
    }
}
