package com.leaguetool.web;

import com.leaguetool.data.GameData;
import com.leaguetool.data.wiki.AbilityIcons;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.data.wiki.WikiPatchNotes;
import com.leaguetool.model.Champion;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Patch-Notes und Patch-Historie laut Wiki, jeweils mit den Fähigkeits-Icons aus Data Dragon. */
final class PatchNotesEndpoint {

    private final WebContext ctx;
    private final AbilityIcons icons;

    PatchNotesEndpoint(WebContext ctx) {
        this.ctx = ctx;
        this.icons = new AbilityIcons(
                (patch, championId) -> ctx.gameDataService().championDetail(patch, championId), Dto::abilityIcon,
                ctx.background());
    }

    /** Wie viele Patches vor dem aktuellen die Patch-Seite zur Auswahl anbietet. */
    private static final int PREVIOUS_PATCHES = 10;

    /**
     * Summoner's-Rift-Änderungen laut Wiki: der aktuelle Patch oder mit {@code ?patch=V26.22} einer der
     * {@link #PREVIOUS_PATCHES} davor (nur auf Anfrage geladen). {@code patches} listet die Auswahl.
     */
    Object notes(Map<String, String> params) throws IOException {
        Optional<WikiClient> wiki = ctx.wiki();
        if (wiki.isEmpty()) {
            return Json.obj("disabled", true);
        }
        GameData data = ctx.awaitData();
        String current = WikiPatchNotes.wikiPatchTitle(data.patch());
        List<String> patches;
        try {
            patches = WikiPatchNotes.recentPatchTitles(ctx.gameDataService().versions(), data.patch(), PREVIOUS_PATCHES);
        } catch (IOException e) {
            patches = List.of(current); // ohne Versionsliste nur der aktuelle Patch
        }
        String title = params.getOrDefault("patch", current);
        if (!patches.contains(title)) {
            throw new ApiException(400, "Patch nicht in der Auswahl: " + title);
        }
        WikiClient.Loaded<List<WikiPatchNotes.Section>> loaded = wiki.get().patchNotes(title, title.equals(current));
        List<WikiPatchNotes.Section> sections = loaded.value();
        List<WikiPatchNotes.Line> lines = sections.stream().flatMap(s -> s.groups().stream())
                .flatMap(g -> g.lines().stream()).toList();
        return Dto.patchNotes(title, data.patch(), sections, loaded.stale(), icons.resolver(data, lines), current, patches);
    }

    /** Patch-Historie eines Champions laut Wiki (nur Summoner's Rift, ohne Skins). */
    Object history(Champion champion) throws IOException {
        Optional<WikiClient> wiki = ctx.wiki();
        if (wiki.isEmpty()) {
            return Json.obj("disabled", true);
        }
        GameData data = ctx.awaitData();
        WikiClient.Loaded<List<WikiPatchNotes.Entry>> loaded = wiki.get().championPatchHistory(champion.id());
        List<WikiPatchNotes.Entry> entries = loaded.value();
        List<WikiPatchNotes.Line> lines = entries.stream().flatMap(e -> e.lines().stream()).toList();
        return Dto.patchHistory(entries, WikiPatchNotes.wikiPatchTitle(data.patch()), loaded.stale(),
                icons.resolver(data, lines));
    }
}
