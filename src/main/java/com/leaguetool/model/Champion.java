package com.leaguetool.model;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Champion-Übersicht aus {@code champion.json}.
 *
 * @param id        Data-Dragon-ID (z. B. {@code MonkeyKing}), stabil über Sprachen
 * @param key       numerische Champion-ID (wie in Match-Daten, z. B. 62)
 * @param resource  Ressource ({@code partype}, z. B. "Mana")
 * @param imageFile Bilddatei, z. B. {@code Ahri.png}
 */
public record Champion(
        String id,
        int key,
        String name,
        String title,
        String blurb,
        List<String> tags,
        String resource,
        ChampionInfo info,
        BaseStats stats,
        String imageFile) {

    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9_]+");
    /** Champions, deren englischer Name sich nicht aus der ID ergibt. */
    private static final Map<String, String> ENGLISH = Map.of("KogMaw", "Kog'Maw", "MonkeyKing", "Wukong",
            "Nunu", "Nunu & Willump", "RekSai", "Rek'Sai", "Renata", "Renata Glasc");

    public Champion {
        tags = List.copyOf(tags);
    }

    /** Englischer Name für fremde Quellen, unabhängig von der eingestellten Sprache; Apostrophe können fehlen. */
    public String englishName() {
        return ENGLISH.getOrDefault(id, id.replaceAll("(?<=[a-z])(?=[A-Z])", " "));
    }

    /**
     * Prüft eine Data-Dragon-ID, bevor sie in eine URL oder einen Cache-Pfad wandert.
     *
     * @throws IllegalArgumentException wenn die ID fehlt oder andere Zeichen als Buchstaben, Ziffern und {@code _} hat
     */
    public static String requireValidId(String id) {
        if (id == null || !VALID_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Ungültige Champion-ID: " + id);
        }
        return id;
    }
}
