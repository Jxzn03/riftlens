package com.leaguetool.summoner;

/** Riot-ID aus Name und Tag. */
public record RiotId(String name, String tag) {

    /** Die Eingabe ist keine Riot-ID; die Meldung ist für die Anzeige gedacht. */
    public static final class Invalid extends IllegalArgumentException {
        private Invalid() {
            super("Bitte die Riot-ID im Format Name#TAG eingeben.");
        }
    }

    /**
     * Nachsichtig zerlegen, für Namen, die Riot liefert: ohne {@code #} (oder mit {@code #} am Anfang) ist alles der
     * Name und der Tag leer.
     */
    public static RiotId split(String riotId) {
        int hash = riotId.lastIndexOf('#');
        return hash > 0 ? new RiotId(riotId.substring(0, hash), riotId.substring(hash + 1)) : new RiotId(riotId, "");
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
