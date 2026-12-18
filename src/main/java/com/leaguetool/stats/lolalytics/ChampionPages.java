package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.model.Role;

import java.util.Optional;

/**
 * Löst einen Champion-Key anhand einer Tierliste in Lolalytics-Begriffe auf (Pfadname, Lane, Listenzeile). Reine
 * Auswertung ohne Abruf; welche Liste vorliegt und wie sie gelesen wurde, entscheidet der Aufrufer.
 */
public final class ChampionPages {

    /**
     * @param slug Pfadname auf Lolalytics
     * @param lane gewählte Rolle als Lane, sonst Hauptlane laut Liste; {@code null}, wenn keine bekannt ist
     * @param row  Zeile der Liste, {@code null} wenn der Champion dort keine hat
     */
    public record Page(int key, String slug, String lane, LolalyticsFullTierList.Row row) {

        /** Lane für die Gegner-Sicht: die aufgelöste, sonst die der Zeile, sonst leer. */
        public String opponentLane() {
            return lane != null ? lane : row == null ? "" : row.lane();
        }

        public int games() {
            return row == null ? 0 : row.games();
        }
    }

    private final LolalyticsFullTierList list;

    public ChampionPages(LolalyticsFullTierList list) {
        this.list = list;
    }

    /**
     * Ohne Rolle die Hauptlane der Liste: Die Seite ohne Lane enthält dieselben Daten, wäre aber ein eigener
     * Cache-Eintrag und ein zweiter Abruf neben Draft und Rollenwahl.
     *
     * @return leer, wenn Lolalytics den Champion nicht kennt (kein Pfadname)
     */
    public Optional<Page> of(int key, Role role) {
        String slug = list.slugs().get(key);
        if (slug == null) {
            return Optional.empty();
        }
        LolalyticsFullTierList.Row row = list.rows().get(key);
        String lane = role != null ? LolalyticsClient.lane(role)
                : row != null && LolalyticsClient.isLane(row.lane()) ? row.lane() : null;
        return Optional.of(new Page(key, slug, lane, row));
    }
}
