package com.leaguetool.data.lolalytics;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Tierlisten nur aus dem Cache, auch veraltet ({@link LolalyticsClient.Read#CACHED_ANY}): nie ein Abruf, nie eine
 * Erneuerung. Welche Stellen das dürfen, steht in {@code docs/statistik.md}.
 */
public final class CachedTierLists {

    private CachedTierLists() {
    }

    /**
     * Das erste Ergebnis von {@code extract}, erst aus der Liste des Zeitraums {@code preferred}, dann aus der des anderen.
     *
     * @param extract liefert {@code null}, wenn die Liste nicht reicht; dann zählt der andere Zeitraum
     */
    public static <T> Optional<T> first(LolalyticsClient client, LolalyticsSegment segment, LolalyticsLane lane,
                                        LolalyticsPeriod preferred, Function<LolalyticsFullTierList, T> extract)
            throws IOException {
        LolalyticsPeriod other = preferred == LolalyticsPeriod.LAST_30_DAYS
                ? LolalyticsPeriod.CURRENT_PATCH : LolalyticsPeriod.LAST_30_DAYS;
        for (LolalyticsPeriod period : List.of(preferred, other)) {
            LolalyticsFullTierList list = client.fullTierList(segment, lane, period, LolalyticsClient.Read.CACHED_ANY);
            T result = list == null ? null : extract.apply(list);
            if (result != null) {
                return Optional.of(result);
            }
        }
        return Optional.empty();
    }
}
