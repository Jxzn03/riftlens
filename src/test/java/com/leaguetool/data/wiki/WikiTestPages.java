package com.leaguetool.data.wiki;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.testutil.Fixtures;
import com.leaguetool.testutil.Json;

import java.io.IOException;
import java.io.UncheckedIOException;

/** Liest Seiteninhalte aus den Wiki-API-Fixtures und baut Wiki-API-Antworten. */
public final class WikiTestPages {

    static final String AHRI = "wiki/abilities-Ahri.json";
    static final String AATROX = "wiki/abilities-Aatrox.json";

    private WikiTestPages() {
    }

    /** Wiki-API-Antwort ({@code action=query}) mit einer einzelnen Seite; {@code content} ist ihr Text (z. B. Lua). */
    public static String queryResponse(String title, String content) {
        var root = Json.MAPPER.createObjectNode();
        var page = root.putObject("query").putArray("pages").addObject();
        page.put("title", title);
        page.putArray("revisions").addObject().putObject("slots").putObject("main").put("content", content);
        return Json.write(root);
    }

    /** Inhalt der Seite {@code title} (z. B. "Template:Data Ahri/Charm") aus einer API-Antwort. */
    static String page(String fixture, String title) {
        for (JsonNode p : read(fixture).path("query").path("pages")) {
            if (p.path("title").asText().equals(title)) {
                return p.path("revisions").path(0).path("slots").path("main").path("content").asText();
            }
        }
        throw new IllegalArgumentException("Seite nicht in " + fixture + ": " + title);
    }

    /** Lua-Inhalt von {@code Module:ChampionData/data} aus der Fixture. */
    static String championLua() {
        return page("wiki/championdata.json", "Module:ChampionData/data");
    }

    private static JsonNode read(String fixture) {
        try {
            return Json.MAPPER.readTree(Fixtures.read(fixture));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
