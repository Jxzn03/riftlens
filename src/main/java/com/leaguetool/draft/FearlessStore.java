package com.leaguetool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.leaguetool.draft.DraftArchive.Draft;
import com.leaguetool.draft.FearlessSeries.Format;
import com.leaguetool.draft.FearlessSeries.Game;
import com.leaguetool.draft.FearlessSeries.Result;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;
import com.leaguetool.util.JsonFile;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Laufende und beendete Fearless-Serien, nur lokal in einer Datei im Nutzerordner ({@code version}, {@code active},
 * {@code finished}, {@code trash}, neueste zuerst; {@code trashedGames} stammt aus früheren Versionen und wird beim Lesen
 * verworfen). Es läuft höchstens eine Serie.
 *
 * <p>Wie das Draft-Archiv: nur Champion-Keys, feste Rollen und Bans vom Brett, dazu die freie Bezeichnung. Keine
 * Namen, Riot-IDs oder PUUIDs, nichts verlässt den Rechner. Gelöschte Serien liegen wie gelöschte Archiv-Drafts
 * 7 Tage im Papierkorb ({@code trash}), danach werden sie beim nächsten Zugriff endgültig entfernt.
 */
public final class FearlessStore {

    /**
     * 2: Abgeschlossene Spiele stehen auch im Draft-Archiv. Dateien bis Version 1 werden einmal nachgetragen
     * ({@link #takeArchiveBackfill()}).
     */
    private static final int FORMAT_VERSION = 2;
    private static final int KEEP_ALL = Integer.MAX_VALUE;

    private final JsonFile file;
    private final Clock clock;
    private FearlessSeries active;
    private List<FearlessSeries> finished;
    private Trash<FearlessSeries> trash;
    /** Datei aus Version 1: Spiele fehlen im Draft-Archiv, einmal nachtragen. */
    private boolean archiveBackfill;

    public FearlessStore(Path file) {
        this(file, Clock.systemUTC());
    }

    public FearlessStore(Path file, Clock clock) {
        this.file = new JsonFile(file);
        this.clock = clock;
    }

    public synchronized Optional<FearlessSeries> active() throws IOException {
        load();
        return Optional.ofNullable(active);
    }

    /** Die neuesten {@code limit} beendeten Serien. */
    public synchronized List<FearlessSeries> finished(int limit) throws IOException {
        load();
        return List.copyOf(finished.subList(0, Math.min(Math.max(1, limit), finished.size())));
    }

    /**
     * Startet eine neue Serie mit gewählter Spielzahl.
     *
     * @param maxGames nur bei {@code OPEN}: 1 bis {@link FearlessSeries#MAX_GAMES}, sonst (z. B. 0) der Standard
     * @throws IllegalStateException    wenn schon eine läuft
     * @throws IllegalArgumentException bei zu langer Bezeichnung
     */
    public synchronized FearlessSeries start(Format format, int maxGames, String label, int limit) throws IOException {
        load();
        if (active != null) {
            throw new IllegalStateException("Es läuft bereits eine Fearless-Serie.");
        }
        FearlessSeries series = new FearlessSeries(UUID.randomUUID().toString(), FearlessSeries.cleanLabel(label), format,
                maxGames, clock.instant(), null, List.of());
        put(series, limit);
        return series;
    }

    /**
     * Schließt ein Spiel der laufenden Serie ab. Ist die Serie danach nach Format entschieden, endet sie.
     *
     * @param shownRoles angezeigte Auto-Rollen beim Abschließen (nur zum Ordnen, siehe {@link FearlessSeries.Game})
     * @return die Serie mit dem neuen Spiel (beendet, falls entschieden)
     * @throws IllegalStateException    wenn keine Serie läuft
     * @throws IllegalArgumentException bei unvollständigem Draft oder gesperrten Champions
     */
    public synchronized FearlessSeries addGame(Draft draft, Result result, String patch, Map<Integer, Role> shownRoles, int limit)
            throws IOException {
        load();
        if (active == null) {
            throw new IllegalStateException("Es läuft keine Fearless-Serie.");
        }
        Instant now = clock.instant();
        FearlessSeries updated = active.withGame(draft, result, patch, now, shownRoles);
        if (updated.decided()) {
            updated = updated.endedAt(now);
        }
        put(updated, limit);
        return updated;
    }

    /**
     * Nimmt das letzte Spiel zurück. Läuft keine Serie, wird die zuletzt beendete wieder geöffnet (z. B. nach einem
     * falsch eingetragenen entscheidenden Ergebnis).
     *
     * @return das zurückgenommene Spiel
     * @throws IllegalStateException wenn es kein Spiel zum Zurücknehmen gibt
     */
    public synchronized Game undoLastGame(int limit) throws IOException {
        load();
        if (active == null && finished.isEmpty()) {
            throw new IllegalStateException("Es gibt kein Game zum Zurücknehmen.");
        }
        FearlessSeries target = active != null ? active : finished.get(0);
        if (target.games().isEmpty()) {
            throw new IllegalStateException("Die Serie hat noch kein Game.");
        }
        Game last = target.games().get(target.games().size() - 1);
        put(target.withoutLastGame(), limit);
        return last;
    }

    /** Beendet die laufende Serie; ohne gespieltes Spiel wird sie verworfen. @return ob eine Serie lief */
    public synchronized boolean end(int limit) throws IOException {
        load();
        if (active == null) {
            return false;
        }
        if (active.games().isEmpty()) {
            write(null, finished, limit);
        } else {
            put(active.endedAt(clock.instant()), limit);
        }
        return true;
    }

    /**
     * Ändert eine laufende oder beendete Serie in einem Schritt: Bezeichnung und Reihenfolge über {@code change},
     * dazu wahlweise die Spielzahl einer offenen Serie. Alles wird erst berechnet und dann einmal geschrieben; eine
     * ungültige Angabe ändert nichts. Die Spielzahl hat dieselben Folgen wie eine Ergebnis-Änderung: Hat eine laufende
     * Serie damit alle Spiele, endet sie; eine beendete, die voll war, läuft mit mehr Platz wieder (nicht, wenn schon
     * eine andere läuft). Eine von Hand vorzeitig beendete bleibt beendet.
     *
     * @param maxGames neue Spielzahl oder {@code null} (unverändert)
     * @return die Änderung oder {@code null}, wenn es die Serie nicht gibt
     * @throws IllegalArgumentException siehe {@link FearlessSeries#withLabel}, {@link FearlessSeries#withOrder} und
     *                                  {@link FearlessSeries#withMaxGames}
     */
    public synchronized ResultChange edit(String id, Integer maxGames, UnaryOperator<FearlessSeries> change) throws IOException {
        load();
        FearlessSeries series = find(id);
        if (series == null) {
            return null;
        }
        FearlessSeries updated = change.apply(series);
        if (maxGames != null) {
            return applyDecision(series, updated.withMaxGames(maxGames));
        }
        put(updated);
        return new ResultChange(updated, false, false);
    }

    /**
     * Ersetzt den Draft eines Spiels einer laufenden oder beendeten Serie (Champions, Rollen, Bans), z. B. nach einem
     * falsch eingetragenen Pick; Ergebnis und Zeitpunkt bleiben, ob die Serie läuft auch.
     *
     * @return das Spiel vor der Änderung oder {@code null}, wenn es die Serie nicht gibt
     * @throws IllegalArgumentException siehe {@link FearlessSeries#withGameDraft}
     */
    public synchronized Game replaceGameDraft(String id, int number, Draft draft, Map<Integer, Role> shownRoles) throws IOException {
        load();
        FearlessSeries series = find(id);
        if (series == null) {
            return null;
        }
        put(series.withGameDraft(number, draft, shownRoles));
        return series.game(number);
    }

    /**
     * Überschreibt die festen Rollen eines Spiels einer laufenden oder beendeten Serie.
     *
     * @return das geänderte Spiel oder {@code null}, wenn es die Serie nicht gibt
     * @throws IllegalArgumentException wenn es das Spiel nicht gibt oder sich Champions unterscheiden
     */
    public synchronized Game updateGameRoles(String id, int number, List<Slot> ally, List<Slot> enemy) throws IOException {
        load();
        FearlessSeries series = find(id);
        if (series == null) {
            return null;
        }
        FearlessSeries updated = series.withGameRoles(number, ally, enemy);
        put(updated);
        return updated.game(number);
    }

    /**
     * Ergebnis einer Ergebnis-Änderung.
     *
     * @param reopened die beendete Serie war danach nicht mehr entschieden und läuft wieder
     * @param blocked  sie hätte wieder geöffnet werden sollen, aber eine andere Serie läuft schon
     */
    public record ResultChange(FearlessSeries series, boolean reopened, boolean blocked) {
    }

    /**
     * Ändert das Ergebnis eines Spiels. War eine beendete Serie entschieden und ist es danach nicht mehr (z. B. 2:0 → 1:1
     * im Best-of-3), läuft sie wieder, damit weitere Spiele folgen können; das geht nur, wenn keine andere Serie läuft.
     * Wird eine laufende Serie dadurch entschieden, endet sie wie beim Abschließen eines Spiels.
     *
     * @return die Änderung oder {@code null}, wenn es die Serie nicht gibt
     * @throws IllegalArgumentException wenn es das Spiel nicht gibt
     */
    public synchronized ResultChange updateGameResult(String id, int number, Result result) throws IOException {
        load();
        FearlessSeries series = find(id);
        if (series == null) {
            return null;
        }
        return applyDecision(series, series.withGameResult(number, result));
    }

    /**
     * Speichert eine geänderte Serie und richtet danach, ob sie entschieden ist: Eine laufende endet, wenn sie entschieden
     * ist; eine beendete, die entschieden war und es nicht mehr ist, läuft wieder (nicht, wenn schon eine andere läuft).
     * Von Hand beendete, nicht entschiedene Serien bleiben beendet.
     */
    private ResultChange applyDecision(FearlessSeries series, FearlessSeries updated) throws IOException {
        if (series.active()) {
            if (updated.decided()) {
                updated = updated.endedAt(clock.instant());
            }
            put(updated);
            return new ResultChange(updated, false, false);
        }
        boolean undecided = series.decided() && !updated.decided();
        boolean reopen = undecided && active == null;
        if (reopen) {
            updated = updated.endedAt(null);
        }
        put(updated);
        return new ResultChange(updated, reopen, undecided && !reopen);
    }

    /**
     * Übernimmt die festen Rollen eines geänderten Archiv-Drafts in alle gleichen Spiele laufender oder beendeter Serien
     * (dieselben zehn Champions, auch mit vertauschten Seiten). Spiele mit schon gleichen Rollen und gleicher Reihenfolge
     * bleiben unberührt (die Reihenfolge vom Brett wird mit übernommen).
     *
     * @return Anzahl der geänderten Spiele
     */
    public synchronized int updateRolesMatching(Draft changed) throws IOException {
        load();
        int[] count = {0};
        UnaryOperator<FearlessSeries> sync = series -> {
            FearlessSeries result = series;
            for (Game game : series.games()) {
                if (DraftArchive.changes(game.draft(), changed) != 0) {
                    continue;
                }
                Draft aligned = DraftArchive.aligned(game.draft(), changed);
                FearlessSeries updated = result.withGameRoles(game.number(), aligned.ally(), aligned.enemy());
                if (!updated.game(game.number()).draft().equals(game.draft())) {
                    result = updated;
                    count[0]++;
                }
            }
            return result;
        };
        FearlessSeries newActive = active == null ? null : sync.apply(active);
        List<FearlessSeries> newFinished = finished.stream().map(sync).toList();
        if (count[0] > 0) {
            write(newActive, newFinished, KEEP_ALL);
        }
        return count[0];
    }

    /**
     * Legt eine Serie in den Papierkorb; dort bleibt sie {@link Trash#RETENTION} wiederherstellbar. Die laufende
     * Serie endet dabei (z. B. versehentlich gestartet); hat sie noch kein Spiel, wird sie ohne Papierkorb verworfen.
     *
     * @return ob es sie gab
     */
    public synchronized boolean delete(String id, int limit) throws IOException {
        load();
        FearlessSeries series = find(id);
        if (series == null) {
            return false;
        }
        Trash<FearlessSeries> updatedTrash = trash;
        // Eine versehentlich gestartete Serie ohne Spiel wird verworfen.
        if (!series.active() || !series.games().isEmpty()) {
            Instant now = clock.instant();
            updatedTrash = trash.add(List.of(series.active() ? series.endedAt(now) : series), now);
        }
        write(series.active() ? null : active, without(finished, id), updatedTrash, limit);
        return true;
    }

    /** Der Papierkorb, zuletzt gelöschte zuerst; abgelaufene Serien sind schon entfernt. */
    public synchronized List<Trash.Item<FearlessSeries>> trash() throws IOException {
        load();
        return trash.items();
    }

    /**
     * Löst Spiel {@code number} aus einer laufenden oder beendeten Serie, ohne Papierkorb (z. B. falsch zugeordnet; der
     * Draft bleibt im Archiv). Die übrigen Spiele werden neu durchnummeriert, die Sperren je Spiel folgen daraus. Das
     * einzige Spiel einer beendeten Serie lässt sich so nicht entfernen (dann die Serie löschen).
     *
     * @return das entfernte Spiel oder {@code null}, wenn es die Serie nicht gibt
     * @throws IllegalArgumentException wenn es das Spiel nicht gibt
     * @throws IllegalStateException    beim einzigen Spiel einer beendeten Serie
     */
    public synchronized Game removeGame(String seriesId, int number) throws IOException {
        load();
        FearlessSeries series = find(seriesId);
        if (series == null) {
            return null;
        }
        FearlessSeries updated = series.withoutGame(number);
        if (!series.active() && updated.games().isEmpty()) {
            throw new IllegalStateException("Das ist das einzige Game der Serie; lösche stattdessen die Serie.");
        }
        put(updated);
        return series.game(number);
    }

    /**
     * Trägt ein Spiel ohne Ergebnis am Ende einer laufenden oder beendeten Serie nach (z. B. einen Archiv-Draft nach
     * versehentlichem Entfernen), solange sie nicht alle Spiele ihres Formats hat. Ist eine laufende Serie danach voll,
     * endet sie. Eine beendete bleibt beendet.
     *
     * @param playedAt Zeitpunkt des Spiels, z. B. das Speicherdatum des Drafts
     * @return die Serie mit dem Spiel oder {@code null}, wenn es sie nicht gibt
     * @throws IllegalStateException    wenn die Serie voll ist
     * @throws IllegalArgumentException bei unvollständigem Draft oder gesperrten Champions
     */
    public synchronized FearlessSeries addGameTo(String seriesId, Draft draft, String patch, Map<Integer, Role> shownRoles,
            Instant playedAt) throws IOException {
        load();
        FearlessSeries series = find(seriesId);
        if (series == null) {
            return null;
        }
        FearlessSeries updated = series.withAddedGame(draft, patch, playedAt, shownRoles);
        if (updated.active() && updated.decided()) {
            updated = updated.endedAt(clock.instant());
        }
        put(updated);
        return updated;
    }

    /** Die laufende oder beendete Serie mit dieser ID (nicht im Papierkorb). */
    public synchronized Optional<FearlessSeries> series(String id) throws IOException {
        load();
        return Optional.ofNullable(find(id));
    }

    /** Die laufende oder beendete Serie mit dieser ID, sonst {@code null}. */
    private FearlessSeries find(String id) {
        if (active != null && active.id().equals(id)) {
            return active;
        }
        return finished.stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
    }

    /**
     * Speichert {@code series} dort, wo sie nach {@link FearlessSeries#active()} hingehört: Eine laufende wird die laufende
     * Serie, eine neu beendete kommt vorn unter die beendeten, eine schon beendete behält ihren Platz.
     *
     * @param limit höchste Zahl beendeter Serien
     */
    private void put(FearlessSeries series, int limit) throws IOException {
        String id = series.id();
        FearlessSeries newActive = active != null && active.id().equals(id) ? null : active;
        List<FearlessSeries> newFinished = new ArrayList<>(finished);
        if (series.active()) {
            newActive = series;
            newFinished.removeIf(s -> s.id().equals(id));
        } else if (finished.stream().anyMatch(s -> s.id().equals(id))) {
            newFinished.replaceAll(s -> s.id().equals(id) ? series : s);
        } else {
            newFinished.add(0, series);
        }
        write(newActive, newFinished, limit);
    }

    /** Wie {@link #put(FearlessSeries, int)} ohne Kürzung der beendeten Serien. */
    private void put(FearlessSeries series) throws IOException {
        put(series, KEEP_ALL);
    }

    private static List<FearlessSeries> without(List<FearlessSeries> list, String id) {
        return list.stream().filter(s -> !s.id().equals(id)).toList();
    }

    /**
     * Holt eine Serie aus dem Papierkorb zurück, einsortiert nach ihrem Ende. Ohne Kürzung auf {@code limit}: Erst das
     * nächste Schreiben mit Grenze fasst die Liste wieder an, wie bei einem neuen Archiv-Eintrag.
     *
     * @return ob sie im Papierkorb lag
     */
    public synchronized boolean restore(String id) throws IOException {
        load();
        FearlessSeries restored = trash.find(s -> s.id().equals(id)).orElse(null);
        if (restored == null) {
            return false;
        }
        List<FearlessSeries> updated = new ArrayList<>(finished);
        updated.add(restored);
        updated.sort(Comparator.comparing(FearlessSeries::endedAt, Comparator.<Instant>reverseOrder()));
        write(active, updated, trash.without(s -> s.id().equals(id)), KEEP_ALL);
        return true;
    }

    /**
     * Löscht eine Serie aus dem Papierkorb endgültig.
     *
     * @return ob sie dort lag
     */
    public synchronized boolean purge(String id) throws IOException {
        load();
        if (trash.find(s -> s.id().equals(id)).isEmpty()) {
            return false;
        }
        write(active, finished, trash.without(s -> s.id().equals(id)), KEEP_ALL);
        return true;
    }

    /** Leert den Papierkorb. @return Anzahl der endgültig gelöschten Serien */
    public synchronized int emptyTrash() throws IOException {
        load();
        int count = trash.size();
        if (count > 0) {
            write(active, finished, Trash.empty(), KEEP_ALL);
        }
        return count;
    }

    /**
     * Einmaliges Nachtragen ins Draft-Archiv: Bis Version 1 kamen abgeschlossene Spiele nicht ins Archiv. Liefert beim
     * ersten Aufruf nach dem Lesen einer solchen Datei alle Spiele laufender und beendeter Serien (nicht im Papierkorb)
     * und schreibt die Datei als aktuelle Version, danach eine leere Liste.
     */
    public synchronized List<Game> takeArchiveBackfill() throws IOException {
        load();
        if (!archiveBackfill) {
            return List.of();
        }
        archiveBackfill = false;
        List<Game> games = new ArrayList<>();
        if (active != null) {
            games.addAll(active.games());
        }
        finished.forEach(series -> games.addAll(series.games()));
        write(active, finished, KEEP_ALL);
        return games;
    }

    // ------------------------------------------------------------------ Datei

    /** Lädt einmal aus der Datei und räumt bei jedem Zugriff abgelaufene Serien aus dem Papierkorb (auch in der Datei). */
    private void load() throws IOException {
        if (finished == null) {
            readFile();
        }
        Instant now = clock.instant();
        if (trash.hasExpired(now)) {
            write(active, finished, trash.withoutExpired(now), KEEP_ALL);
        }
    }

    /** Liest die Datei. Einzeln gelöschte Spiele früherer Versionen ({@code trashedGames}) werden verworfen. */
    private void readFile() {
        finished = List.of();
        trash = Trash.empty();
        Optional<JsonNode> read = file.read();
        if (read.isEmpty()) {
            return;
        }
        JsonNode root = read.get();
        archiveBackfill = root.path("version").asInt(1) < 2;
        FearlessSeries running = series(root.path("active"));
        active = running != null && running.active() ? running : null;
        List<FearlessSeries> loaded = new ArrayList<>();
        for (JsonNode node : root.path("finished")) {
            FearlessSeries series = series(node);
            if (series != null && !series.active() && !series.games().isEmpty()) {
                loaded.add(series);
            }
        }
        finished = List.copyOf(loaded);
        trash = Trash.read(root.path("trash"), FearlessStore::endedSeries);
    }

    /** Eine beendete Serie aus der Datei, sonst {@code null}. */
    private static FearlessSeries endedSeries(JsonNode node) {
        FearlessSeries series = series(node);
        return series != null && !series.active() ? series : null;
    }

    private void write(FearlessSeries newActive, List<FearlessSeries> newFinished, int limit) throws IOException {
        write(newActive, newFinished, trash, limit);
    }

    private void write(FearlessSeries newActive, List<FearlessSeries> newFinished, Trash<FearlessSeries> newTrash, int limit)
            throws IOException {
        List<FearlessSeries> kept = List.copyOf(newFinished.subList(0, Math.min(Math.max(1, limit), newFinished.size())));
        ObjectNode root = Json.MAPPER.createObjectNode();
        root.put("version", FORMAT_VERSION);
        if (newActive == null) {
            root.putNull("active");
        } else {
            writeSeries(root.putObject("active"), newActive);
        }
        ArrayNode list = root.putArray("finished");
        kept.forEach(series -> writeSeries(list.addObject(), series));
        newTrash.write(root.putArray("trash"), FearlessStore::writeSeries);
        file.write(root);
        active = newActive;
        finished = kept;
        trash = newTrash;
    }

    private static void writeSeries(ObjectNode node, FearlessSeries series) {
        node.put("id", series.id());
        node.put("label", series.label());
        node.put("format", series.format().name());
        node.put("maxGames", series.maxGames());
        node.put("startedAt", series.startedAt().toString());
        node.put("endedAt", series.endedAt() == null ? null : series.endedAt().toString());
        ArrayNode games = node.putArray("games");
        for (Game game : series.games()) {
            writeGame(games.addObject(), game);
        }
    }

    private static void writeGame(ObjectNode g, Game game) {
        g.put("number", game.number());
        g.put("playedAt", game.playedAt().toString());
        g.put("patch", game.patch());
        g.put("result", game.result() == null ? null : game.result().name());
        DraftJson.writeDraft(g, game.draft(), game.shownRoles());
    }

    /** Eine Serie aus der Datei; {@code null}, wenn sie fehlt oder beschädigt ist. */
    private static FearlessSeries series(JsonNode node) {
        if (!node.isObject()) {
            return null;
        }
        try {
            String id = node.path("id").asText("");
            if (id.isEmpty()) {
                return null;
            }
            JsonNode ended = node.path("endedAt");
            List<Game> games = new ArrayList<>();
            for (JsonNode g : node.path("games")) {
                Game game = game(g, games.size() + 1);
                if (game == null || games.size() >= FearlessSeries.MAX_GAMES) {
                    return null;
                }
                games.add(game);
            }
            // Ohne "maxGames" (ältere Dateien) gilt der Standard des Formats.
            return new FearlessSeries(id, storedLabel(node.path("label")), Format.valueOf(node.path("format").asText()),
                    node.path("maxGames").asInt(0), Instant.parse(node.path("startedAt").asText()),
                    ended.isTextual() ? Instant.parse(ended.asText()) : null, games);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Gespeicherte Bezeichnung, auf die Höchstlänge gekürzt; {@code null}, wenn keine. Gezählt wird wie in
     * {@link FearlessSeries#cleanLabel} nach Codepoints: Emoji zählen einfach und werden nie halbiert.
     */
    private static String storedLabel(JsonNode node) {
        String label = node.isTextual() ? node.asText() : null;
        if (label != null && label.codePointCount(0, label.length()) > FearlessSeries.MAX_LABEL_LENGTH) {
            label = label.substring(0, label.offsetByCodePoints(0, FearlessSeries.MAX_LABEL_LENGTH));
        }
        return FearlessSeries.cleanLabel(label);
    }

    /**
     * Ein Spiel aus der Datei mit Nummer {@code number}; {@code null} bei unvollständigem Draft.
     *
     * @throws RuntimeException bei beschädigten Feldern
     */
    private static Game game(JsonNode g, int number) {
        Draft draft = DraftJson.readDraft(g);
        if (draft == null) {
            return null;
        }
        JsonNode result = g.path("result");
        return new Game(number, Instant.parse(g.path("playedAt").asText()), g.path("patch").asText(""),
                draft, result.isTextual() ? Result.valueOf(result.asText()) : null, DraftJson.readShownRoles(g));
    }
}
