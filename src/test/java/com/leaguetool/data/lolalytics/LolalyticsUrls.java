package com.leaguetool.data.lolalytics;

/** Adressen, die {@link LolalyticsClient} für den 30-Tage-Zeitraum abruft, zum Hinterlegen von Testseiten. */
public final class LolalyticsUrls {

    private LolalyticsUrls() {
    }

    /** @param lane Lane laut Lolalytics ({@code middle}) oder {@code all} */
    public static String tierList(String tier, String lane) {
        return "https://lolalytics.com/lol/tierlist/?tier=" + tier + "&lane=" + lane + "&patch=30";
    }

    /** @param slug Champion in der Adresse, z. B. {@code ahri} */
    public static String build(String slug, String tier, String lane) {
        return "https://lolalytics.com/lol/" + slug + "/build/?tier=" + tier + "&lane=" + lane + "&patch=30";
    }

    /** Synergien eines Champions ({@code ep=build-team}). */
    public static String team(String slug, String tier, String lane) {
        return "https://a1.lolalytics.com/mega/?ep=build-team&v=1&patch=30&c=" + slug + "&lane=" + lane + "&tier=" + tier
                + "&queue=ranked&region=all";
    }
}
