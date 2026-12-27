package com.leaguetool.calc;

import com.leaguetool.model.Item;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompanionsTest {

    @Test
    void liestKeineSeitenOhneBegleiter() {
        assertEquals(List.<String>of(), Companions.pages("Annie", List.<Item>of()));
        assertEquals(List.of("Zyra"), Companions.pages("Zyra", List.<Item>of()));
    }

    @Test
    void ohneTextGibtEsKeineZeilen() {
        Companions.Result result = Companions.of("Annie", Map.of(), null, new int[4], List.of(), 0, null);
        assertTrue(result.hits().isEmpty() && result.support().isEmpty() && result.notes().isEmpty());
    }
}
