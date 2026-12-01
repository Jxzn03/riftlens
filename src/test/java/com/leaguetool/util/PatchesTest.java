package com.leaguetool.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PatchesTest {

    @ParameterizedTest
    @CsvSource({"16.22.1,16.22", "16.22.712.5432,16.22"})
    void shortensPatches(String patch, String expected) {
        assertEquals(expected, Patches.shortPatch(patch));
    }

    @Test
    void recognizesRegularVersions() {
        assertTrue(Patches.isRegularVersion("16.22.1"));
        assertFalse(Patches.isRegularVersion("lolpatch_7.20"));
    }

    @Test
    void sortsNewestFirst() {
        assertEquals(List.of("16.22.1", "16.3.1", "15.24.1"),
                List.of("16.3.1", "15.24.1", "16.22.1").stream().sorted(Patches.NEWEST_FIRST).toList());
    }
}
