package com.leaguetool.data.wiki;

import com.leaguetool.data.GameData;
import com.leaguetool.model.Ability;
import com.leaguetool.model.Champion;
import com.leaguetool.model.ChampionDetail;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Ordnet die in Wiki-Texten erwähnten Fähigkeiten („Champion|Fähigkeit“) den Icons aus Data Dragon zu. Namen werden ohne
 * Satzzeichen und Groß-/Kleinschreibung verglichen.
 */
public final class AbilityIcons {

    /** Höchste Wartezeit auf Fähigkeits-Icons; die Texte erscheinen auch ohne sie. */
    private static final long ICON_WAIT_MS = 3000;
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]");

    /**
     * Champions nach {@link #nameKey} (erste Fundstelle gewinnt) und schon ermittelte Icons je Champion, gültig für genau
     * einen {@link GameData}-Stand.
     */
    private record Memo(GameData data, Map<String, Champion> byName, Map<String, Map<String, String>> icons) {
    }

    /** Lädt die Details eines Champions aus Data Dragon. */
    @FunctionalInterface
    public interface Details {
        ChampionDetail load(String patch, String championId) throws IOException;
    }

    private final Details details;
    private final BiFunction<Ability, String, String> iconUrl;
    private final Executor background;
    private volatile Memo memo;

    /**
     * @param iconUrl    Icon-URL einer Fähigkeit zu einem Patch
     * @param background für die blockierenden Abrufe (nicht der Common-Pool)
     */
    public AbilityIcons(Details details, BiFunction<Ability, String, String> iconUrl, Executor background) {
        this.details = details;
        this.iconUrl = iconUrl;
        this.background = background;
    }

    /**
     * Icon-URL zu „Champion|Fähigkeit“, unbekannt → {@code null}. Die Details der in {@code lines} erwähnten Champions
     * laden parallel, gewartet wird höchstens {@link #ICON_WAIT_MS}: Ist Data Dragon langsam, fehlen nur Icons, statt
     * dass die Seite hängt (bis zu 30 s je Abruf). Abrufe, die später fertig werden, liegen danach im Cache und zeigen
     * beim nächsten Öffnen ihr Icon.
     */
    public Function<String, String> resolver(GameData data, List<WikiPatchNotes.Line> lines) {
        Memo current = memo(data);
        Map<String, Champion> champions = mentioned(current, lines);
        Map<String, Map<String, String>> byChampion = new HashMap<>();
        Map<String, CompletableFuture<ChampionDetail>> loads = new HashMap<>();
        champions.forEach((key, c) -> {
            Map<String, String> known = current.icons().get(key);
            if (known != null) {
                byChampion.put(key, known);
                return;
            }
            loads.put(key, CompletableFuture.supplyAsync(() -> {
                try {
                    return details.load(data.patch(), c.id());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, background));
        });
        await(loads);
        loads.forEach((key, load) -> {
            if (load.isDone() && !load.isCompletedExceptionally()) {
                Map<String, String> icons = icons(load.join(), data.patch());
                current.icons().put(key, icons);
                byChampion.put(key, icons);
            }
        });
        return ref -> {
            int bar = ref.indexOf('|');
            Map<String, String> icons = bar < 0 ? null : byChampion.get(nameKey(ref.substring(0, bar)));
            return icons == null ? null : icons.get(nameKey(ref.substring(bar + 1)));
        };
    }

    private static Map<String, Champion> mentioned(Memo memo, List<WikiPatchNotes.Line> lines) {
        Map<String, Champion> champions = new HashMap<>();
        for (WikiPatchNotes.Line line : lines) {
            for (WikiPatchNotes.Part part : line.parts()) {
                if (part.style() == PartStyle.ABILITY && part.ref() != null && part.ref().indexOf('|') > 0) {
                    String key = nameKey(part.ref().substring(0, part.ref().indexOf('|')));
                    Champion c = memo.byName().get(key);
                    if (c != null) {
                        champions.putIfAbsent(key, c);
                    }
                }
            }
        }
        return champions;
    }

    private static void await(Map<String, CompletableFuture<ChampionDetail>> loads) {
        if (loads.isEmpty()) {
            return;
        }
        try {
            CompletableFuture.allOf(loads.values().toArray(CompletableFuture[]::new)).get(ICON_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // fehlende oder langsame Details: ohne Icon weiter
        }
    }

    private Map<String, String> icons(ChampionDetail detail, String patch) {
        Map<String, String> icons = new HashMap<>();
        for (Ability a : detail.abilities()) {
            String icon = iconUrl.apply(a, patch);
            icons.put(nameKey(a.name()), icon);
            // Formen unter einem Namen (Gnar: "Boomerang Throw / Boulder Toss") auch einzeln
            for (String form : a.name().split("/")) {
                icons.putIfAbsent(nameKey(form), icon);
            }
        }
        return icons;
    }

    private static String nameKey(String name) {
        return NON_ALNUM.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private Memo memo(GameData data) {
        Memo current = memo;
        if (current == null || current.data() != data) {
            Map<String, Champion> byName = new HashMap<>();
            for (Champion c : data.champions()) {
                byName.putIfAbsent(nameKey(c.name()), c);
            }
            current = new Memo(data, byName, new ConcurrentHashMap<>());
            memo = current;
        }
        return current;
    }
}
