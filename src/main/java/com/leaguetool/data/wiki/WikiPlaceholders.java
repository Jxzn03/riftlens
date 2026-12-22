package com.leaguetool.data.wiki;

/**
 * Platzhalter der Wiki-Parser für Stellen, die das Auflösen des Markups überstehen müssen. Zeichen aus dem privaten
 * Unicode-Bereich: kein Leerraum, kein Markup, von {@code trim()} und {@code strip()} unberührt (Steuerzeichen würde
 * {@code trim()} am Zeilenrand entfernen). Jede Verwendung hat ihren eigenen Bereich.
 */
final class WikiPlaceholders {

    /** {@link WikiLevelingParser}: ausgewertete {@code {{ap|…}}}. */
    static final char RANKS_START = '\uE000';
    static final char RANKS_END = '\uE001';
    /** {@link WikiLevelingParser}: Werte je Champion-Level ({@code {{pp|…}}}); zählen nie als Rangwerte. */
    static final char LEVELS_START = '\uE002';
    static final char LEVELS_END = '\uE003';
    /** {@link WikiPatchNotes}: formatierte Stelle, {@code START Stil SEP Bezug SEP Text END}. */
    static final char PART_START = '\uE010';
    static final char PART_SEP = '\uE011';
    static final char PART_END = '\uE012';

    private WikiPlaceholders() {
    }
}
