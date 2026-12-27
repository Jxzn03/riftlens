package com.leaguetool.calc.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.cache.FileCache;
import com.leaguetool.calc.RuneEffects;
import com.leaguetool.data.GameData;
import com.leaguetool.data.http.Failures;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.data.wiki.WikiRuneShards;
import com.leaguetool.model.Rune;
import com.leaguetool.model.RuneTree;
import com.leaguetool.util.Json;
import com.leaguetool.util.Text;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;

/**
 * Hält die Zahlen der Runen und Shards ({@link RuneEffects}) je Patch aktuell.
 *
 * <p>Läuft nur beim ersten Laden eines neuen Patches; danach gilt der gespeicherte Stand
 * ({@code cache/_global/rune-effects/state.json}). Runen kommen aus den Data-Dragon-Texten des Patches, Shards samt
 * Reihen aus der Wiki-Seite „Rune“. Ist ein Text nicht mehr auswertbar, bleibt der letzte Wert und die Rune steht unter
 * {@code review}. Erkennt der Abgleich weniger als die Hälfte der Runen, gilt das Format als geändert und der letzte
 * Stand bleibt komplett.
 */
public final class RuneEffectUpdater {

    private static final System.Logger LOG = System.getLogger(RuneEffectUpdater.class.getName());

    record Result(Map<Integer, double[]> params, List<List<Integer>> rows, List<String> review, List<String> notes) {
    }

    /** Gespeicherter Stand ({@code state.json}); {@code params} nach Runen-ID sortiert. */
    private record State(String patch, Map<Integer, double[]> params, List<List<Integer>> shardRows,
                         StoredReport report) {
    }

    /** Bericht des letzten Abgleichs, damit spätere Starts am selben Patch ihn zeigen können. */
    private record StoredReport(String checkedAt, List<String> changes, List<String> review, List<String> notes) {
    }

    private static final double MAX_PLAUSIBLE_VALUE = 1000;
    private static final double EPSILON = 1e-9;

    private final PatchSyncStore store;
    private volatile UpdateReport latest = UpdateReport.none(RuneEffects.definitions().size());

    public RuneEffectUpdater(FileCache cache) {
        this.store = new PatchSyncStore(cache, "rune-effects");
    }

    public UpdateReport latest() {
        return latest;
    }

    /**
     * Aktiviert den Stand für {@code data}. Beim ersten Laden eines Patches wird neu abgeglichen, sonst der gespeicherte
     * Stand verwendet. Fehler führen nie zum Abbruch.
     *
     * @param wiki     Wiki-Client oder {@code null}, wenn das Wiki aus ist (Shards behalten dann ihren Stand)
     * @param newPatch {@code true} beim ersten Start nach einem Patchwechsel
     */
    public UpdateReport update(GameData data, WikiClient wiki, boolean newPatch) {
        Optional<JsonNode> state = store.readState();
        Map<Integer, double[]> previous = RuneEffects.defaults();
        // Ein gespeicherter Stand mit anderer Zahlenanzahl stammt von einer älteren Programmversion: Standardwerte.
        state.ifPresent(s -> params(s.path("params")).forEach((id, p) -> {
            if (!previous.containsKey(id) || previous.get(id).length == p.length) {
                previous.put(id, p);
            }
        }));
        List<List<Integer>> previousRows = state.map(s -> rows(s.path("shardRows"))).orElse(RuneEffects.DEFAULT_SHARD_ROWS);
        if (!newPatch && state.isPresent() && state.get().path("patch").asText("").equals(data.patch())) {
            RuneEffects.install(previous, previousRows);
            latest = report(state.get().path("report"), data.patch());
            return latest;
        }
        try {
            List<String> notes = new ArrayList<>();
            Optional<WikiRuneShards.Shards> shards = wikiShards(wiki, notes);
            Result result = recognize(texts(data), shards, previous, previousRows);
            notes.addAll(result.notes());
            RuneEffects.install(result.params(), result.rows());
            List<String> changes = changes(previous, previousRows, result);
            latest = new UpdateReport(data.patch(), LocalDate.now().toString(), result.params().size(), changes,
                    result.review(), notes);
            store.writeState(new State(data.patch(), new TreeMap<>(result.params()), result.rows(),
                    new StoredReport(latest.checkedAt(), changes, latest.review(), notes)));
            store.appendHistory(data.patch(), changes);
        } catch (IOException | RuntimeException e) {
            // Netzfehler fängt der Wiki-Abruf selbst ab: Hier scheitern das Speichern oder das Programm.
            LOG.log(System.Logger.Level.WARNING, "Abgleich der Runenwerte fehlgeschlagen, letzter Stand bleibt aktiv", e);
            RuneEffects.install(previous, previousRows);
            latest = UpdateReport.failed(data.patch(), previous.size(),
                    "Abgleich fehlgeschlagen, letzter Stand bleibt aktiv: " + e.getMessage());
        }
        return latest;
    }

    /** Shards laut Wiki oder leer, wenn das Wiki aus oder nicht erreichbar ist (der Grund steht dann in {@code notes}). */
    private static Optional<WikiRuneShards.Shards> wikiShards(WikiClient wiki, List<String> notes) {
        if (wiki == null) {
            notes.add("Wiki deaktiviert: Shards behalten ihren letzten Stand");
            return Optional.empty();
        }
        try {
            return Optional.of(wiki.runeShards());
        } catch (IOException e) {
            if (!Failures.isExpected(e)) {
                LOG.log(System.Logger.Level.INFO, "Runen-Shards des Wikis nicht verfügbar", e);
            }
            notes.add("Wiki nicht verfügbar, Shards behalten ihren letzten Stand (" + e.getMessage() + ")");
            return Optional.empty();
        }
    }

    /** Klartext der Runen-Beschreibungen des Patches je ID. */
    static Map<Integer, String> texts(GameData data) {
        Map<Integer, String> out = new HashMap<>();
        for (RuneTree tree : data.runeTrees()) {
            tree.runes().forEach((Rune r) -> out.put(r.id(),
                    Text.collapseSpaces(Text.htmlToPlain(r.longDesc())).strip()));
        }
        return out;
    }

    /**
     * Liest die Zahlen aus den Quellen; was nicht lesbar ist, behält den bisherigen Wert.
     *
     * @param shards Shards laut Wiki; leer, wenn das Wiki nicht verfügbar ist
     */
    static Result recognize(Map<Integer, String> texts, Optional<WikiRuneShards.Shards> shards,
                            Map<Integer, double[]> previous, List<List<Integer>> previousRows) {
        Map<Integer, double[]> params = new HashMap<>();
        previous.forEach((id, p) -> params.put(id, p.clone()));
        List<String> review = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int runes = 0;
        int recognized = 0;
        Map<Integer, double[]> found = new HashMap<>();
        for (RuneEffects.Definition d : RuneEffects.definitions()) {
            if (d.shard() || d.source() == null) {
                continue;
            }
            runes++;
            String text = texts.get(d.id());
            if (text == null) {
                notes.add(d.name() + ": nicht mehr im Spiel, letzter Wert bleibt");
                continue;
            }
            double[] values = match(d, text);
            if (values == null) {
                review.add(d.name() + ": Text nicht mehr auswertbar, letzter Wert bleibt aktiv");
            } else {
                found.put(d.id(), values);
                recognized++;
            }
        }
        if (recognized * 2 < runes) {
            notes.add("Data-Dragon-Format offenbar geändert (nur " + recognized + " von " + runes
                    + " Runen erkannt): letzter Stand bleibt");
        } else {
            params.putAll(found);
        }
        List<List<Integer>> rows = previousRows;
        if (shards.isPresent()) {
            rows = shards.get().rows();
            for (RuneEffects.Definition d : RuneEffects.definitions()) {
                if (!d.shard()) {
                    continue;
                }
                Double value = shards.get().values().get(d.id());
                if (value != null && value > 0 && value <= MAX_PLAUSIBLE_VALUE) {
                    params.put(d.id(), new double[] {value});
                } else if (rows.stream().anyMatch(r -> r.contains(d.id()))) {
                    review.add(d.name() + " (Shard): Wert im Wiki nicht lesbar, letzter Wert bleibt aktiv");
                }
            }
        }
        return new Result(params, rows, review, notes);
    }

    /** Zahlen einer Rune aus ihrem Text oder {@code null}, wenn das Muster nicht passt oder ein Wert unplausibel ist. */
    private static double[] match(RuneEffects.Definition d, String text) {
        Matcher m = d.source().matcher(text);
        if (!m.find() || m.groupCount() != d.defaults().length) {
            return null;
        }
        double[] values = new double[m.groupCount()];
        for (int i = 0; i < values.length; i++) {
            values[i] = Double.parseDouble(m.group(i + 1));
            if (values[i] <= 0 || values[i] > MAX_PLAUSIBLE_VALUE) {
                return null;
            }
        }
        return values;
    }

    private static List<String> changes(Map<Integer, double[]> previous, List<List<Integer>> previousRows, Result result) {
        List<String> changes = new ArrayList<>();
        for (RuneEffects.Definition d : RuneEffects.definitions()) {
            double[] before = previous.get(d.id());
            double[] after = result.params().get(d.id());
            if (before != null && after != null && !same(before, after)) {
                changes.add(d.name() + ": " + d.summary().apply(before) + " → " + d.summary().apply(after));
            }
        }
        if (!previousRows.equals(result.rows())) {
            changes.add("Shard-Reihen: " + previousRows + " → " + result.rows());
        }
        return changes;
    }

    private static boolean same(double[] a, double[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > EPSILON) {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- gespeicherter Stand lesen

    /** Werte je Runen-ID; Einträge einer älteren Programmversion (unbekannte ID, andere Anzahl) fallen weg. */
    private static Map<Integer, double[]> params(JsonNode node) {
        Map<Integer, double[]> out = new HashMap<>();
        node.properties().forEach(e -> {
            try {
                int id = Integer.parseInt(e.getKey());
                double[] values = new double[e.getValue().size()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = e.getValue().get(i).asDouble();
                }
                RuneEffects.definition(id).filter(d -> d.defaults().length == values.length)
                        .ifPresent(d -> out.put(id, values));
            } catch (NumberFormatException ignored) {
                // Eintrag einer älteren Programmversion
            }
        });
        return out;
    }

    /** Shard-Reihen; ohne drei Reihen gelten die eingebauten. */
    private static List<List<Integer>> rows(JsonNode node) {
        if (!node.isArray() || node.size() != 3) {
            return RuneEffects.DEFAULT_SHARD_ROWS;
        }
        List<List<Integer>> rows = new ArrayList<>();
        for (JsonNode row : node) {
            List<Integer> ids = new ArrayList<>();
            row.forEach(id -> ids.add(id.asInt()));
            rows.add(ids);
        }
        return rows;
    }

    private static UpdateReport report(JsonNode node, String patch) {
        return new UpdateReport(patch, node.path("checkedAt").asText(""), RuneEffects.definitions().size(),
                Json.strings(node.path("changes")), Json.strings(node.path("review")), Json.strings(node.path("notes")));
    }
}
