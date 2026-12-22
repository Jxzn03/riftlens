package com.leaguetool.data.wiki;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/**
 * Darstellung eines Teils einer Patch-Notes-Zeile wie im Wiki, im JSON kleingeschrieben: {@code LABEL} (z. B.
 * „New Effect:“), Bezüge ({@code ABILITY}, {@code CHAMPION}, {@code ITEM}, {@code RUNE}, {@code SPELL}) und Wertfarben.
 */
public enum PartStyle {
    LABEL, ABILITY, CHAMPION, ITEM, RUNE, SPELL,
    AP, AD, HEALTH, MANA, ARMOR, MR, AS, MS, CRIT, HASTE, SCALE;

    @JsonValue
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
