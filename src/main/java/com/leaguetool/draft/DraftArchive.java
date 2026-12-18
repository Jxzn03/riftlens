package com.leaguetool.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * Archiv der zuletzt vollständigen Drafts, nur lokal in einer Datei im Nutzerordner.
 *
 * <p>Gespeichert werden ausschließlich Champion-Keys, feste Rollen und Bans vom Draft-Brett, dazu Zeitpunkt und Patch.
 * Keine Namen, Riot-IDs oder PUUIDs, nichts verlässt den Rechner (Riot: keine De-Anonymisierung, siehe
 * {@code docs/client-sync.md}).
 *
 * <p>Ein vollständiger Draft wird nur aufgenommen, wenn er sich von jedem gezeigten Eintrag in mindestens
 * {@link #MIN_CHANGES} Champions unterscheidet. So lässt sich ein geladener Draft beliebig mit einzelnen anderen Picks
 * durchspielen, ohne dass jede Variante einen Eintrag anlegt und ältere Drafts aus dem Archiv drängt.
 *
 * <p>Gelöschte Einträge kommen in einen Papierkorb (in derselben Datei) und werden nach {@link Trash#RETENTION}
 * endgültig entfernt; bis dahin lassen sie sich wiederherstellen.
 */
public final class DraftArchive {

    /** Ab so vielen ausgetauschten Champions gilt ein Draft als neu. Zwei echte Spiele teilen praktisch nie 8 von 10. */
    public static final int MIN_CHANGES = 3;
    private static final int FORMAT_VERSION = 1;

    /**
     * @param shownRoles Champion → Rolle, die das Brett beim Speichern automatisch zeigte (keine feste Rolle; nur zum
     *                   Ordnen Top bis Support, siehe {@link RoleOrder}); nur für Champions ohne feste Rolle
     * @param result     Ergebnis aus Sicht von „Dein Team“, von Hand eingetragen; {@code null} = offen
     * @param ownRole    die eigene Rolle in „Dein Team“ beim Speichern (für die eigene Bilanz am Lane-Gegner); {@code null} = unbekannt
     */
    public record Entry(String id, Instant savedAt, String patch, Draft draft, Map<Integer, Role> shownRoles, Result result, Role ownRole) {

        public Entry {
            shownRoles = openShown(draft, shownRoles);
        }

        Entry withDraft(Draft newDraft, Map<Integer, Role> newShownRoles) {
            return new Entry(id, savedAt, patch, newDraft, newShownRoles, result, ownRole);
        }

        Entry withResult(Result newResult) {
            return new Entry(id, savedAt, patch, draft, shownRoles, newResult, ownRole);
        }

        Entry withOwnRole(Role newOwnRole) {
            return new Entry(id, savedAt, patch, draft, shownRoles, result, newOwnRole);
        }
    }

    /** Nur die angezeigten Auto-Rollen von Champions, die im Draft keine feste Rolle haben. */
    static Map<Integer, Role> openShown(Draft draft, Map<Integer, Role> shown) {
        if (shown == null || shown.isEmpty()) {
            return Map.of();
        }
        Map<Integer, Role> open = new HashMap<>();
        Stream.concat(draft.ally().stream(), draft.enemy().stream())
                .filter(slot -> slot.forcedRole() == null && shown.get(slot.champion()) != null)
                .forEach(slot -> open.put(slot.champion(), shown.get(slot.champion())));
        return Map.copyOf(open);
    }

    /**
     * @param entry   der neue Eintrag, sonst der ähnlichste vorhandene
     * @param changes ausgetauschte Champions gegenüber {@code entry} (0 beim neuen Eintrag)
     */
    public record Outcome(boolean saved, Entry entry, int changes) {
    }

    private final JsonFile file;
    private final Clock clock;
    private List<Entry> entries;
    private Trash<Entry> trash;

    public DraftArchive(Path file) {
        this(file, Clock.systemUTC());
    }

    public DraftArchive(Path file, Clock clock) {
        this.file = new JsonFile(file);
        this.clock = clock;
    }

    /** Die neuesten {@code limit} Einträge, der neueste zuerst. */
    public synchronized List<Entry> entries(int limit) throws IOException {
        List<Entry> all = load();
        return List.copyOf(all.subList(0, Math.min(Math.max(1, limit), all.size())));
    }

    /** Der Eintrag mit dieser ID (nicht im Papierkorb) oder leer. */
    public synchronized Optional<Entry> entry(String id) throws IOException {
        return load().stream().filter(e -> e.id().equals(id)).findFirst();
    }

    /**
     * Nimmt einen vollständigen Draft auf, wenn er sich von jedem der gezeigten Einträge in mindestens
     * {@link #MIN_CHANGES} Champions unterscheidet. Ältere Einträge über {@code limit} fallen dabei weg.
     *
     * @param shownRoles angezeigte Auto-Rollen beim Aufnehmen, siehe {@link Entry}
     * @param ownRole    eigene Rolle beim Aufnehmen, siehe {@link Entry}; {@code null} = unbekannt
     * @throws IllegalArgumentException wenn der Draft nicht vollständig ist
     */
    public synchronized Outcome record(Draft draft, String patch, Map<Integer, Role> shownRoles, Role ownRole, int limit)
            throws IOException {
        if (!draft.complete()) {
            throw new IllegalArgumentException("Nur vollständige Drafts werden archiviert.");
        }
        List<Entry> visible = entries(limit);
        Entry closest = null;
        int fewest = Integer.MAX_VALUE;
        for (Entry entry : visible) {
            int changes = entry.draft().changes(draft);
            if (changes < fewest) {
                fewest = changes;
                closest = entry;
            }
        }
        if (closest != null && fewest < MIN_CHANGES) {
            return new Outcome(false, closest, fewest);
        }
        Entry entry = new Entry(UUID.randomUUID().toString(), clock.instant(), patch == null ? "" : patch, draft, shownRoles, null, ownRole);
        List<Entry> updated = new ArrayList<>();
        updated.add(entry);
        updated.addAll(visible);
        write(updated.subList(0, Math.min(Math.max(1, limit), updated.size())), trash);
        return new Outcome(true, entry, 0);
    }

    /**
     * Ändert nur die festen Rollen eines gespeicherten Eintrags (z. B. im Nachhinein korrigiert). Zeitpunkt, Patch und Bans
     * bleiben, die Reihenfolge je Team kommt vom Brett; ein Draft mit anderen Champions geht weiter über {@link #record}.
     *
     * @param shownRoles die jetzt angezeigten Auto-Rollen (ersetzen die gespeicherten), siehe {@link Entry}
     * @return der geänderte Eintrag oder {@code null}, wenn es ihn nicht gibt
     * @throws IllegalArgumentException wenn sich Champions unterscheiden oder eine Rolle doppelt vergeben ist
     */
    public synchronized Entry updateRoles(String id, List<Slot> ally, List<Slot> enemy, Map<Integer, Role> shownRoles) throws IOException {
        return update(id, entry -> entry.withDraft(entry.draft().withRoles(ally, enemy), shownRoles));
    }

    /**
     * Übernimmt die festen Rollen eines geänderten Drafts (z. B. Fearless-Spiel) in alle gleichen Einträge
     * ({@link Draft#changes} = 0), auch mit vertauschten Seiten. Einträge mit schon gleichen Rollen und gleicher Reihenfolge bleiben
     * unberührt (die Reihenfolge vom Brett wird mit übernommen).
     *
     * @param shownRoles angezeigte Auto-Rollen des geänderten Drafts, siehe {@link Entry}
     * @return Anzahl der geänderten Einträge
     */
    public synchronized int updateRolesMatching(Draft changed, Map<Integer, Role> shownRoles) throws IOException {
        List<Entry> all = new ArrayList<>(load());
        int count = 0;
        for (int i = 0; i < all.size(); i++) {
            Entry entry = all.get(i);
            if (entry.draft().changes(changed) != 0) {
                continue;
            }
            Draft aligned = changed.alignedTo(entry.draft());
            Draft updated = entry.draft().withRoles(aligned.ally(), aligned.enemy());
            if (!updated.equals(entry.draft())) {
                all.set(i, entry.withDraft(updated, shownRoles));
                count++;
            }
        }
        if (count > 0) {
            write(all, trash);
        }
        return count;
    }

    /**
     * Ersetzt alle Einträge, die {@code before} gleichen ({@link Draft#changes} = 0, z. B. der Archiv-Draft eines Fearless-Spiels),
     * durch {@code after}; ID, Speicherdatum und Patch bleiben. Der Papierkorb bleibt unberührt.
     *
     * @return Anzahl der ersetzten Einträge
     */
    public synchronized int replaceMatching(Draft before, Draft after, Map<Integer, Role> shownRoles) throws IOException {
        List<Entry> all = new ArrayList<>(load());
        int count = 0;
        for (int i = 0; i < all.size(); i++) {
            Entry entry = all.get(i);
            if (entry.draft().changes(before) == 0 && !(entry.draft().equals(after) && entry.shownRoles().equals(shownRoles))) {
                // Liegt der Eintrag mit vertauschten Seiten vor, gilt sein Ergebnis für das andere Team: mit umdrehen.
                // Die eigene Rolle gehört dann ebenso zum anderen Team: unbekannt.
                boolean sameSides = entry.draft().sameSides(before);
                Result result = sameSides ? entry.result() : flip(entry.result());
                all.set(i, new Entry(entry.id(), entry.savedAt(), entry.patch(), after, shownRoles, result, sameSides ? entry.ownRole() : null));
                count++;
            }
        }
        if (count > 0) {
            write(all, trash);
        }
        return count;
    }

    /**
     * Legt einen Draft (z. B. ein Fearless-Spiel) wieder an, wenn es weder unter den Einträgen noch im Papierkorb einen
     * gleichen gibt ({@link Draft#changes} = 0), etwa nach endgültigem Löschen. Ohne Varianten-Regel und ohne Kürzung auf das
     * Limit; einsortiert nach {@code savedAt} wie beim Wiederherstellen.
     *
     * @param shownRoles angezeigte Auto-Rollen des Drafts, siehe {@link Entry}
     * @return der neue Eintrag oder {@code null}, wenn ein gleicher existiert
     * @throws IllegalArgumentException wenn der Draft nicht vollständig ist
     */
    public synchronized Entry reconstruct(Draft draft, Instant savedAt, String patch, Map<Integer, Role> shownRoles) throws IOException {
        if (!draft.complete()) {
            throw new IllegalArgumentException("Nur vollständige Drafts werden archiviert.");
        }
        List<Entry> all = new ArrayList<>(load());
        boolean exists = all.stream().anyMatch(e -> e.draft().changes(draft) == 0)
                || trash.find(e -> e.draft().changes(draft) == 0).isPresent();
        if (exists) {
            return null;
        }
        Entry entry = new Entry(UUID.randomUUID().toString(), savedAt, patch == null ? "" : patch, draft, shownRoles, null, null);
        all.add(entry);
        all.sort(Comparator.comparing(Entry::savedAt).reversed());
        write(all, trash);
        return entry;
    }

    /**
     * Setzt das Ergebnis eines Eintrags (Sicht „Dein Team“, {@code null} = offen). Sonst bleibt alles gleich.
     *
     * @return der geänderte Eintrag oder {@code null}, wenn es ihn nicht gibt
     */
    public synchronized Entry updateResult(String id, Result result) throws IOException {
        return update(id, entry -> entry.withResult(result));
    }

    /**
     * Setzt die eigene Rolle eines Eintrags von Hand (Rolle in „Dein Team“, {@code null} = unbekannt). Nur die Rolle, kein
     * Champion-Bezug; sonst bleibt alles gleich.
     *
     * @return der geänderte Eintrag oder {@code null}, wenn es ihn nicht gibt
     */
    public synchronized Entry updateOwnRole(String id, Role ownRole) throws IOException {
        return update(id, entry -> entry.withOwnRole(ownRole));
    }

    /** Ändert einen Eintrag und schreibt nur, wenn sich etwas ändert; {@code null}, wenn es ihn nicht gibt. */
    private Entry update(String id, UnaryOperator<Entry> change) throws IOException {
        List<Entry> all = new ArrayList<>(load());
        for (int i = 0; i < all.size(); i++) {
            Entry entry = all.get(i);
            if (entry.id().equals(id)) {
                Entry updated = change.apply(entry);
                if (!updated.equals(entry)) {
                    all.set(i, updated);
                    write(all, trash);
                }
                return updated;
            }
        }
        return null;
    }

    private static Result flip(Result result) {
        return result == null ? null : result == Result.WIN ? Result.LOSS : Result.WIN;
    }

    /**
     * Legt einen Eintrag in den Papierkorb. Dort bleibt er {@link Trash#RETENTION} wiederherstellbar.
     *
     * @return ob es den Eintrag gab
     */
    public synchronized boolean delete(String id) throws IOException {
        List<Entry> all = new ArrayList<>(load());
        Entry removed = all.stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
        if (removed == null) {
            return false;
        }
        all.remove(removed);
        write(all, trash.add(List.of(removed), clock.instant()));
        return true;
    }

    /**
     * Legt alle Einträge in den Papierkorb, die einem der Drafts entsprechen (dieselben zehn Champions, {@link Draft#changes}
     * = 0). Für gelöschte Fearless-Serien, deren Spiele auch im Archiv stehen.
     *
     * @return Anzahl der verschobenen Einträge
     */
    public synchronized int deleteMatching(List<Draft> drafts) throws IOException {
        List<Entry> all = new ArrayList<>(load());
        List<Entry> matching = all.stream().filter(e -> drafts.stream().anyMatch(d -> e.draft().changes(d) == 0)).toList();
        if (matching.isEmpty()) {
            return 0;
        }
        all.removeAll(matching);
        write(all, trash.add(matching, clock.instant()));
        return matching.size();
    }

    /** Holt alle Einträge aus dem Papierkorb zurück, die einem der Drafts entsprechen. @return Anzahl */
    public synchronized int restoreMatching(List<Draft> drafts) throws IOException {
        load();
        Predicate<Entry> isMatch = e -> drafts.stream().anyMatch(d -> e.draft().changes(d) == 0);
        List<Entry> matching = trash.findAll(isMatch);
        if (matching.isEmpty()) {
            return 0;
        }
        restore(matching, trash.without(isMatch));
        return matching.size();
    }

    /** Der Papierkorb, zuletzt gelöschter zuerst; abgelaufene Einträge sind schon entfernt. */
    public synchronized List<Trash.Item<Entry>> trash() throws IOException {
        load();
        return trash.items();
    }

    /**
     * Holt einen Eintrag aus dem Papierkorb zurück, einsortiert nach seinem Speicherzeitpunkt.
     *
     * @return ob er im Papierkorb lag
     */
    public synchronized boolean restore(String id) throws IOException {
        load();
        Entry restored = trash.find(e -> e.id().equals(id)).orElse(null);
        if (restored == null) {
            return false;
        }
        restore(List.of(restored), trash.without(e -> e.id().equals(id)));
        return true;
    }

    private void restore(List<Entry> restored, Trash<Entry> remaining) throws IOException {
        List<Entry> all = new ArrayList<>(entries);
        all.addAll(restored);
        all.sort(Comparator.comparing(Entry::savedAt).reversed());
        write(all, remaining);
    }

    /** Löscht einen Eintrag aus dem Papierkorb endgültig. @return ob er dort lag */
    public synchronized boolean purge(String id) throws IOException {
        load();
        if (trash.find(e -> e.id().equals(id)).isEmpty()) {
            return false;
        }
        write(entries, trash.without(e -> e.id().equals(id)));
        return true;
    }

    /** Leert den Papierkorb. @return Anzahl der endgültig gelöschten Einträge */
    public synchronized int emptyTrash() throws IOException {
        load();
        int count = trash.size();
        if (count > 0) {
            write(entries, Trash.empty());
        }
        return count;
    }

    // ------------------------------------------------------------------ Datei

    /** Lädt einmal aus der Datei und räumt bei jedem Zugriff abgelaufene Einträge aus dem Papierkorb (auch in der Datei). */
    private List<Entry> load() throws IOException {
        if (entries == null) {
            readFile();
        }
        Instant now = clock.instant();
        if (trash.hasExpired(now)) {
            write(entries, trash.withoutExpired(now));
        }
        return entries;
    }

    private void readFile() {
        entries = List.of();
        trash = Trash.empty();
        Optional<JsonNode> read = file.read();
        if (read.isEmpty()) {
            return;
        }
        JsonNode root = read.get();
        List<Entry> loaded = new ArrayList<>();
        for (JsonNode node : root.path("entries")) {
            Entry entry = entry(node);
            if (entry != null) {
                loaded.add(entry);
            }
        }
        entries = List.copyOf(loaded);
        trash = Trash.read(root.path("trash"), DraftArchive::entry);
    }

    private void write(List<Entry> updated, Trash<Entry> updatedTrash) throws IOException {
        ObjectNode root = Json.MAPPER.createObjectNode();
        root.put("version", FORMAT_VERSION);
        ArrayNode list = root.putArray("entries");
        updated.forEach(entry -> writeEntry(list.addObject(), entry));
        updatedTrash.write(root.putArray("trash"), DraftArchive::writeEntry);
        file.write(root);
        entries = List.copyOf(updated);
        trash = updatedTrash;
    }

    private static void writeEntry(ObjectNode node, Entry entry) {
        node.put("id", entry.id());
        node.put("savedAt", entry.savedAt().toString());
        node.put("patch", entry.patch());
        DraftJson.writeDraft(node, entry.draft(), entry.shownRoles());
        if (entry.result() != null) {
            node.put("result", entry.result().name());
        }
        if (entry.ownRole() != null) {
            node.put("ownRole", entry.ownRole().name());
        }
    }

    /** Eine gespeicherte Rolle; unbekannt oder fehlend → {@code null}, der Eintrag bleibt dann trotzdem lesbar. */
    private static Role role(JsonNode node) {
        try {
            return node.isTextual() ? Role.valueOf(node.asText()) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Ein Eintrag aus der Datei; {@code null}, wenn er unvollständig oder beschädigt ist. */
    private static Entry entry(JsonNode node) {
        try {
            Draft draft = DraftJson.readDraft(node);
            String id = node.path("id").asText("");
            if (draft == null || id.isEmpty()) {
                return null;
            }
            JsonNode result = node.path("result");
            JsonNode ownRole = node.path("ownRole");
            return new Entry(id, Instant.parse(node.path("savedAt").asText()), node.path("patch").asText(""), draft, DraftJson.readShownRoles(node),
                    result.isTextual() ? Result.valueOf(result.asText()) : null, role(ownRole));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
