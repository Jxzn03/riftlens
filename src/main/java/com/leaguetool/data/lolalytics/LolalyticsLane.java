package com.leaguetool.data.lolalytics;

import com.leaguetool.model.Role;

/** Lane eines Abrufs bei Lolalytics: eine der fünf Lanes, alle Lanes oder die Hauptlane des Champions. */
public enum LolalyticsLane {
    TOP("top"),
    JUNGLE("jungle"),
    MIDDLE("middle"),
    BOTTOM("bottom"),
    SUPPORT("support"),
    /** Tierliste mit allen Champions, je Champion die Hauptlane. */
    ALL("all"),
    /** Champion-Seite ohne Lane ({@link LolalyticsClient#build}); überall sonst wie {@link #ALL}. */
    MAIN("all");

    private final String param;

    LolalyticsLane(String param) {
        this.param = param;
    }

    public static LolalyticsLane of(Role role) {
        return switch (role) {
            case TOP -> TOP;
            case JUNGLE -> JUNGLE;
            case MIDDLE -> MIDDLE;
            case BOTTOM -> BOTTOM;
            case UTILITY -> SUPPORT;
        };
    }

    /**
     * Beschriftung einer Lane, wie Lolalytics sie nennt, oder {@code null}, wenn sie keiner Rolle entspricht.
     */
    public static String label(String param) {
        for (Role role : Role.values()) {
            if (of(role).param.equals(param)) {
                return role.label();
            }
        }
        return null;
    }

    /** {@link #label} oder, für Lanes ohne Rolle, der Name selbst. */
    public static String labelOrSelf(String param) {
        String label = label(param);
        return label != null ? label : param;
    }

    /** Name in den URLs und in den Daten von Lolalytics. */
    public String param() {
        return param;
    }

    /** Name im Cache-Schlüssel. */
    String keyPart() {
        return this == MAIN ? "main" : param;
    }
}
