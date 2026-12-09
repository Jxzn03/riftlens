package com.leaguetool.web;

import com.leaguetool.data.GameData;
import com.leaguetool.data.wiki.WikiClient;
import com.leaguetool.data.wiki.WikiPatchNotes;
import com.leaguetool.model.Ability;
import com.leaguetool.model.Champion;
import com.leaguetool.model.ChampionDetail;
import com.leaguetool.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Patch-Notes und Patch-Historie laut Wiki, jeweils mit den Fähigkeits-Icons aus Data Dragon. */
final class PatchNotesEndpoint {

    private final WebContext ctx;

    PatchNotesEndpoint(WebContext ctx) {
        this.ctx = ctx;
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
        Map<String, Object> result = Dto.patchNotes(title, data.patch(), sections, loaded.stale(), abilityIcons(data, lines));
        result.put("current", current);
        result.put("patches", patches);
        return result;
    }

    /** Höchste Wartezeit auf Fähigkeits-Icons; die Patch-Notes erscheinen auch ohne sie. */
    private static final long ICON_WAIT_MS = 3000;

    /**
     * Icon-URL zu „Champion|Fähigkeit“ aus den Data-Dragon-Details; Namen ohne Satzzeichen und Groß-/Kleinschreibung
     * verglichen, unbekannt → {@code null}. Die Details der erwähnten Champions laden parallel, gewartet wird höchstens
     * {@link #ICON_WAIT_MS}: Ist Data Dragon langsam, fehlen nur Icons, statt dass die Seite hängt (bis zu 30 s je
     * Abruf). Abrufe, die später fertig werden, liegen danach im Cache und zeigen beim nächsten Öffnen ihr Icon.
     */
    private Function<String, String> abilityIcons(GameData data, List<WikiPatchNotes.Line> lines) {
        IconMemo memo = iconMemo(data);
        Map<String, Champion> champions = new HashMap<>();
        for (WikiPatchNotes.Line line : lines) {
            for (WikiPatchNotes.Part part : line.parts()) {
                if ("ability".equals(part.style()) && part.ref() != null && part.ref().indexOf('|') > 0) {
                    String key = nameKey(part.ref().substring(0, part.ref().indexOf('|')));
                    Champion c = memo.byName().get(key);
                    if (c != null) {
                        champions.putIfAbsent(key, c);
                    }
                }
            }
        }
        Map<String, Map<String, String>> byChampion = new HashMap<>();
        Map<String, CompletableFuture<ChampionDetail>> loads = new HashMap<>();
        champions.forEach((key, c) -> {
            Map<String, String> known = memo.icons().get(key);
            if (known != null) {
                byChampion.put(key, known);
                return;
            }
            // Blockierender Abruf: auf den Hintergrund-Threads, nicht im Common-Pool.
            loads.put(key, CompletableFuture.supplyAsync(() -> {
                try {
                    return ctx.gameDataService().championDetail(data.patch(), c.id());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, ctx.background()));
        });
        if (!loads.isEmpty()) {
            try {
                CompletableFuture.allOf(loads.values().toArray(CompletableFuture[]::new)).get(ICON_WAIT_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException e) {
                // fehlende oder langsame Details: ohne Icon weiter
            }
        }
        loads.forEach((key, load) -> {
            if (load.isDone() && !load.isCompletedExceptionally()) {
                Map<String, String> icons = new HashMap<>();
                for (Ability a : load.join().abilities()) {
                    String icon = Dto.abilityIcon(a, data.patch());
                    icons.put(nameKey(a.name()), icon);
                    // Formen unter einem Namen (Gnar: "Boomerang Throw / Boulder Toss") auch einzeln
                    for (String form : a.name().split("/")) {
                        icons.putIfAbsent(nameKey(form), icon);
                    }
                }
                memo.icons().put(key, icons);
                byChampion.put(key, icons);
            }
        });
        return ref -> {
            int bar = ref.indexOf('|');
            Map<String, String> icons = bar < 0 ? null : byChampion.get(nameKey(ref.substring(0, bar)));
            return icons == null ? null : icons.get(nameKey(ref.substring(bar + 1)));
        };
    }

    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]");

    private static String nameKey(String name) {
        return NON_ALNUM.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    /**
     * Champions nach {@link #nameKey} (erste Fundstelle gewinnt) und schon ermittelte Fähigkeits-Icons je Champion,
     * gültig für genau einen {@link GameData}-Stand.
     */
    private record IconMemo(GameData data, Map<String, Champion> byName, Map<String, Map<String, String>> icons) {
    }

    private volatile IconMemo iconMemo;

    private IconMemo iconMemo(GameData data) {
        IconMemo memo = iconMemo;
        if (memo == null || memo.data() != data) {
            Map<String, Champion> byName = new HashMap<>();
            for (Champion c : data.champions()) {
                byName.putIfAbsent(nameKey(c.name()), c);
            }
            memo = new IconMemo(data, byName, new ConcurrentHashMap<>());
            iconMemo = memo;
        }
        return memo;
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
                abilityIcons(data, lines));
    }
}
