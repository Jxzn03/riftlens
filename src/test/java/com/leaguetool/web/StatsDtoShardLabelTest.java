package com.leaguetool.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class StatsDtoShardLabelTest {

    @Test
    void matchStatsUseShortShardNames() {
        assertEquals("Adaptive", StatsDto.shardLabel(5008));
        assertEquals("HP-Scaling", StatsDto.shardLabel(5001));
        assertEquals("Tenacity", StatsDto.shardLabel(5013));
        assertEquals("HP-Flat", StatsDto.shardLabel(5011));
    }

    @Test
    void otherShardsKeepTheirNames() {
        assertEquals("Attack Speed", StatsDto.shardLabel(5005));
        assertEquals("Shard 9999", StatsDto.shardLabel(9999));
    }
}
