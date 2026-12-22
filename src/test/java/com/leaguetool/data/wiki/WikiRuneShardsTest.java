package com.leaguetool.data.wiki;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WikiRuneShardsTest {

    @Test
    void readsValuesAndRows() throws IOException {
        WikiRuneShards.Shards shards = WikiRuneShards.parse(WikiTestPages.RUNE_SHARDS);
        assertEquals(List.of(List.of(5008, 5005, 5007), List.of(5008, 5010, 5001), List.of(5011, 5013, 5001)), shards.rows());
        assertEquals(9.0, shards.values().get(5008));
        assertEquals(10.0, shards.values().get(5005));
        assertEquals(8.0, shards.values().get(5007));
        assertEquals(2.5, shards.values().get(5010));
        assertEquals(10.0, shards.values().get(5001), "Leben je Level");
        assertEquals(65.0, shards.values().get(5011));
        assertEquals(15.0, shards.values().get(5013));
    }

    @Test
    void changedTablesAreRejected() {
        assertThrows(IOException.class, () -> WikiRuneShards.parse("== Rune =="));
        assertThrows(IOException.class, () -> WikiRuneShards.parse(WikiTestPages.RUNE_SHARDS.replace("Rune shard Health.png", "Rune shard Mystery.png")));
    }
}
