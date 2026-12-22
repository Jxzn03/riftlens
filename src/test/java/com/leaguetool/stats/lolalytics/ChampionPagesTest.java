package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsLane;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList;
import com.leaguetool.data.lolalytics.LolalyticsFullTierList.Row;
import com.leaguetool.model.Role;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChampionPagesTest {

    private static Row row(String lane) {
        return new Row(1, "S", lane, 0.9, 0.5, 0.05, 0.02, 3, 1234);
    }

    private final ChampionPages pages = new ChampionPages(new LolalyticsFullTierList("16.22", 100, 0.5,
            Map.of(1, row("middle"), 2, row("all")), Map.of(1, "ahri", 2, "zed", 3, "ohne-zeile")));

    @Test
    void ohneRolleGiltDieHauptlaneDerListe() {
        ChampionPages.Page page = pages.of(1, null).orElseThrow();
        assertEquals("ahri", page.slug());
        assertEquals(LolalyticsLane.MIDDLE, page.lane());
        assertEquals(1234, page.games());
    }

    @Test
    void gewaehlteRolleGehtVor() {
        assertEquals(LolalyticsLane.of(Role.values()[0]), pages.of(1, Role.values()[0]).orElseThrow().lane());
    }

    @Test
    void keineGueltigeHauptlaneErgibtKeineLane() {
        ChampionPages.Page page = pages.of(2, null).orElseThrow();
        assertEquals(LolalyticsLane.MAIN, page.lane());
        assertEquals("all", page.opponentLane());
    }

    @Test
    void championOhneZeileHatNullSpieleUndLeereGegnerLane() {
        ChampionPages.Page page = pages.of(3, null).orElseThrow();
        assertEquals(LolalyticsLane.MAIN, page.lane());
        assertEquals("", page.opponentLane());
        assertEquals(0, page.games());
    }

    @Test
    void unbekannterChampionErgibtLeer() {
        assertTrue(pages.of(99, null).isEmpty());
    }
}
