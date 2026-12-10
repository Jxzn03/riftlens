package com.leaguetool.data.lolalytics;

import java.util.List;
import java.util.Objects;

/**
 * Ausschnitt der Statistik: Rang-Bereich und Server. Global ist der Standard und ergibt dieselben URLs und
 * Cache-Schlüssel wie vor der Serverwahl.
 *
 * @param tier   Rang-Bereich in der Schreibweise von Lolalytics
 * @param region {@link #GLOBAL} oder eines der Kürzel aus {@link #REGIONS}
 */
public record LolalyticsSegment(String tier, String region) {

    public static final String GLOBAL = "all";
    /** Wählbare Server in der Schreibweise von Lolalytics (URL-Parameter {@code region}). */
    public static final List<String> REGIONS = List.of("br", "eune", "euw", "jp", "kr", "lan", "las", "na", "oce", "ru", "tr");

    /** Unbekannte oder fehlende Server ergeben {@link #GLOBAL}. */
    public LolalyticsSegment {
        Objects.requireNonNull(tier, "tier");
        region = region != null && REGIONS.contains(region) ? region : GLOBAL;
    }

    public static LolalyticsSegment global(String tier) {
        return new LolalyticsSegment(tier, GLOBAL);
    }

    public boolean isGlobal() {
        return GLOBAL.equals(region);
    }
}
