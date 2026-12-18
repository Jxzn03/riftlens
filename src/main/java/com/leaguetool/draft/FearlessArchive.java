package com.leaguetool.draft;

import com.leaguetool.draft.FearlessSeries.Game;
import com.leaguetool.draft.FearlessSeries.Result;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Hält Fearless-Serien und Draft-Archiv zusammen: Jedes Spiel einer Serie steht auch im Archiv, und Änderungen, Löschen
 * und Wiederherstellen gehen auf die andere Seite mit. Was nur eine Seite betrifft, läuft über
 * {@link #series()} bzw. {@link #drafts()}. Einziger Zugang zu beiden Dateien: So bleibt ihr Speicherstand aktuell, und
 * Spiele aus älteren Serien-Dateien stehen vor jedem Zugriff im Archiv.
 */
public final class FearlessArchive {

    /** @param recorded das Spiel wurde neu ins Archiv aufgenommen (kein gleicher Draft war da) */
    public record Added(FearlessSeries series, boolean recorded) {
    }

    /**
     * @param updated   mitgeänderte Archiv-Drafts
     * @param recreated der Draft fehlte im Archiv und wurde aus dem Spiel neu angelegt
     */
    public record Synced(int updated, boolean recreated) {
    }

    /** @param seriesUpdated mitgeänderte Spiele laufender oder beendeter Serien */
    public record RoleUpdate(DraftArchive.Entry entry, int seriesUpdated) {
    }

    private final FearlessStore series;
    private final DraftArchive drafts;

    public FearlessArchive(FearlessStore series, DraftArchive drafts) {
        this.series = series;
        this.drafts = drafts;
    }

    public FearlessStore series() throws IOException {
        backfill();
        return series;
    }

    public DraftArchive drafts() throws IOException {
        backfill();
        return drafts;
    }

    /**
     * Einmal je Datei aus Version 1: Spiele laufender und beendeter Serien, die (früher absichtlich) nicht ins Draft-Archiv
     * kamen, dort anlegen; vorhandene gleiche Drafts (auch im Papierkorb) bleiben, wie sie sind.
     */
    private synchronized void backfill() throws IOException {
        for (Game game : series.takeArchiveBackfill()) {
            recreate(game);
        }
    }

    /** Wie {@link FearlessStore#addGame}; das Spiel kommt auch ins Archiv, außer ein gleicher Draft ist schon da. */
    public Added addGame(Draft board, Result result, String patch, Map<Integer, Role> shownRoles, int limit) throws IOException {
        // Das Frontend schickt die Picks schon in Rollen-Reihenfolge; ganz fest belegte Teams ordnet RoleOrder nach.
        FearlessSeries updated = series().addGame(RoleOrder.sort(board, shownRoles), result, patch, shownRoles, limit);
        return new Added(updated, recreate(updated.games().get(updated.games().size() - 1)));
    }

    /**
     * Trägt einen Draft aus dem Archiv als letztes Spiel nach, siehe {@link FearlessStore#addGameTo}; er steht schon dort.
     *
     * @return {@code null}, wenn es die Serie nicht gibt
     */
    public FearlessSeries addDraft(String id, DraftArchive.Entry entry) throws IOException {
        return series().addGameTo(id, RoleOrder.sort(entry.draft(), entry.shownRoles()), entry.patch(), entry.shownRoles(), entry.savedAt());
    }

    /**
     * Wie {@link FearlessStore#removeGame}; der Draft bleibt im Archiv bzw. wird dort angelegt.
     *
     * @return {@code null}, wenn es die Serie nicht gibt
     */
    public Synced removeGame(String id, int number) throws IOException {
        Game removed = series().removeGame(id, number);
        return removed == null ? null : new Synced(0, recreate(removed));
    }

    /**
     * Wie {@link FearlessStore#replaceGameDraft}; gleiche Archiv-Drafts werden mit ersetzt, ohne einen wird er angelegt.
     *
     * @return {@code null}, wenn es die Serie nicht gibt
     */
    public Synced replaceGameDraft(String id, int number, Draft board, Map<Integer, Role> shownRoles) throws IOException {
        Game before = series().replaceGameDraft(id, number, RoleOrder.sort(board, shownRoles), shownRoles);
        if (before == null) {
            return null;
        }
        Game after = series().series(id).orElseThrow().game(number);
        int updated = drafts().replaceMatching(before.draft(), after.draft(), after.shownRoles());
        return new Synced(updated, recreate(after));
    }

    /**
     * Wie {@link FearlessStore#updateGameRoles}; gleiche Archiv-Drafts bekommen dieselben Rollen.
     *
     * @return {@code null}, wenn es die Serie nicht gibt
     */
    public Synced updateGameRoles(String id, int number, List<Slot> ally, List<Slot> enemy) throws IOException {
        Game game = series().updateGameRoles(id, number, ally, enemy);
        if (game == null) {
            return null;
        }
        int updated = drafts().updateRolesMatching(game.draft(), game.shownRoles());
        return new Synced(updated, recreate(game));
    }

    /**
     * Wie {@link DraftArchive#updateRoles}; gleiche Serienspiele bekommen dieselben Rollen.
     *
     * @return {@code null}, wenn es den Eintrag nicht gibt
     */
    public RoleUpdate updateDraftRoles(String id, List<Slot> ally, List<Slot> enemy, Map<Integer, Role> shownRoles)
            throws IOException {
        DraftArchive.Entry entry = drafts().updateRoles(id, ally, enemy, shownRoles);
        return entry == null ? null : new RoleUpdate(entry, series().updateRolesMatching(entry.draft()));
    }

    /**
     * Wie {@link FearlessStore#delete}; gleiche Archiv-Drafts (dieselben zehn Champions) gehen mit in den Papierkorb.
     *
     * @return Anzahl der verschobenen Drafts oder {@code null}, wenn es die Serie nicht gibt
     */
    public Integer delete(String id, int limit) throws IOException {
        FearlessSeries deleted = series().series(id).orElse(null);
        if (deleted == null || !series().delete(id, limit)) {
            return null;
        }
        return drafts().deleteMatching(gameDrafts(deleted));
    }

    /**
     * Wie {@link FearlessStore#restore}; mit der Serie kommen ihre Spiele zurück, die beim Löschen aus dem Archiv mitgingen.
     *
     * @return Anzahl der zurückgeholten Drafts oder {@code null}, wenn die Serie nicht im Papierkorb liegt
     */
    public Integer restore(String id) throws IOException {
        FearlessSeries restored = series().trash().stream().map(Trash.Item::value)
                .filter(s -> s.id().equals(id)).findFirst().orElse(null);
        if (restored == null || !series().restore(id)) {
            return null;
        }
        return drafts().restoreMatching(gameDrafts(restored));
    }

    /** Legt den Draft des Spiels im Archiv an, falls dort kein gleicher liegt (auch nicht im Papierkorb). */
    private boolean recreate(Game game) throws IOException {
        return game.draft().complete()
                && drafts.reconstruct(game.draft(), game.playedAt(), game.patch(), game.shownRoles()) != null;
    }

    private static List<Draft> gameDrafts(FearlessSeries series) {
        return series.games().stream().map(Game::draft).toList();
    }
}
