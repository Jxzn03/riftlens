package com.leaguetool.summoner;

/** Riot-ID aus Name und Tag. */
public record RiotId(String name, String tag) {

    /** Die Eingabe ist keine Riot-ID; die Meldung ist für die Anzeige gedacht. */
    public static final class Invalid extends IllegalArgumentException {
        private Invalid() {
            super("Bitte die Riot-ID im Format Name#TAG eingeben.");
        }
    }

    /** {@code Name#TAG} in Name und Tag zerlegen. */
    public static RiotId parse(String raw) {
        String value = raw == null ? "" : raw.trim();
        int hash = value.lastIndexOf('#');
        if (hash <= 0 || hash == value.length() - 1) {
            throw new Invalid();
        }
        return new RiotId(value.substring(0, hash).trim(), value.substring(hash + 1).trim());
    }
}
