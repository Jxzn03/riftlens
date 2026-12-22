package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiChampionData;

import java.util.function.ToDoubleFunction;

/** Ein Grundwert eines Champions auf Level 1 mit seinem Zuwachs je Level. */
public record BaseStat(double base, double perLevel) {

    /**
     * Die Wiki-Werte vor Data Dragon. Ohne Wiki-Daten ({@code w == null}) oder wenn der Wert dort fehlt (0 bei
     * vorhandenem Data-Dragon-Wert), gelten Grundwert und Zuwachs aus Data Dragon.
     */
    public static BaseStat of(double ddBase, double ddPerLevel, WikiChampionData w,
                              ToDoubleFunction<WikiChampionData> wikiBase,
                              ToDoubleFunction<WikiChampionData> wikiPerLevel) {
        boolean useWiki = w != null && !(wikiBase.applyAsDouble(w) == 0 && ddBase != 0);
        return useWiki
                ? new BaseStat(wikiBase.applyAsDouble(w), wikiPerLevel.applyAsDouble(w))
                : new BaseStat(ddBase, ddPerLevel);
    }
}
