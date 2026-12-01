package com.leaguetool.data;

import com.leaguetool.data.http.Interrupts;
import com.leaguetool.data.ddragon.DDragonClient;
import com.leaguetool.model.Champion;
import com.leaguetool.model.ChampionDetail;
import com.leaguetool.model.Item;
import com.leaguetool.model.RuneTree;
import com.leaguetool.model.SummonerSpell;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Lädt und hält die statischen Spieldaten des aktuellen Patches. Fällt ohne Netz auf den neuesten
 * vollständig gecachten Patch zurück.
 */
public final class GameDataService {

    private final DDragonClient ddragon;
    /**
     * Schlüssel: {@code patch|championId}, damit späte Antworten nie unter einem anderen Patch landen. Der Eintrag ist
     * ein Future, damit gleichzeitige Anfragen je Champion nur einmal laden.
     */
    private final Map<String, CompletableFuture<ChampionDetail>> detailCache = new ConcurrentHashMap<>();

    public GameDataService(DDragonClient ddragon) {
        this.ddragon = ddragon;
    }

    /** Lädt den aktuellen Patch (oder offline den neuesten gecachten). */
    public GameData loadLatest() throws IOException {
        return loadLatest(false);
    }

    /** @param checkNow Versionsliste sofort neu abfragen (erster Ladevorgang nach dem Programmstart) */
    public GameData loadLatest(boolean checkNow) throws IOException {
        String patch = ddragon.latestPatch(checkNow);
        try {
            return load(patch);
        } catch (IOException e) {
            for (String cached : cachedFallbacks(patch)) {
                try {
                    return load(cached, true);
                } catch (IOException ignored) {
                    // nächsten Patch versuchen
                }
            }
            throw e;
        }
    }

    private GameData load(String patch) throws IOException {
        return load(patch, ddragon.isOffline());
    }

    private GameData load(String patch, boolean offline) throws IOException {
        // Die vier Dateien sind unabhängig → parallel laden (wichtig beim ersten Start ohne Cache).
        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<List<Champion>> champions = exec.submit(() -> ddragon.champions(patch));
            Future<List<Item>> items = exec.submit(() -> ddragon.items(patch));
            Future<List<RuneTree>> runes = exec.submit(() -> ddragon.runeTrees(patch));
            Future<List<SummonerSpell>> spells = exec.submit(() -> ddragon.summonerSpells(patch));
            try {
                return new GameData(patch, offline,
                        await(champions), await(items), await(runes), await(spells));
            } catch (IOException | RuntimeException e) {
                // Bei einem Fehler nicht auf die übrigen Downloads warten (close() würde sonst darauf warten);
                // der Rückfall auf einen gecachten Patch kann sofort beginnen.
                champions.cancel(true);
                items.cancel(true);
                runes.cancel(true);
                spells.cancel(true);
                throw e;
            }
        }
    }

    private static <T> T await(Future<T> future) throws IOException {
        try {
            return future.get();
        } catch (InterruptedException e) {
            throw Interrupts.toIo(e, "Laden abgebrochen");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new IOException(cause);
        }
    }

    /** Data-Dragon-Versionen, neueste zuerst (gecacht wie beim Laden, ohne zusätzlichen Abruf in der Frist). */
    public List<String> versions() throws IOException {
        return ddragon.versions(false);
    }

    /**
     * Champion-Details für einen bestimmten Patch; im Speicher zwischengespeichert, je Champion nur einmal geladen
     * (gleichzeitige Anfragen warten auf dasselbe Ergebnis). Einträge anderer Patches werden verworfen.
     */
    public ChampionDetail championDetail(String patch, String championId) throws IOException {
        String prefix = patch + "|";
        detailCache.keySet().removeIf(k -> !k.startsWith(prefix));
        String key = prefix + championId;
        CompletableFuture<ChampionDetail> mine = new CompletableFuture<>();
        CompletableFuture<ChampionDetail> existing = detailCache.putIfAbsent(key, mine);
        if (existing != null) {
            return awaitDetail(existing);
        }
        try {
            ChampionDetail detail = ddragon.championDetail(patch, championId);
            mine.complete(detail);
            return detail;
        } catch (Throwable e) {
            detailCache.remove(key, mine); // Fehlschläge nicht merken
            mine.completeExceptionally(e);
            throw e;
        }
    }

    private static ChampionDetail awaitDetail(CompletableFuture<ChampionDetail> future) throws IOException {
        try {
            return future.get();
        } catch (InterruptedException e) {
            throw Interrupts.toIo(e, "Laden abgebrochen");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) {
                throw new IOException(io.getMessage(), io);
            }
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new IOException(cause);
        }
    }

    /** Andere Patches mit vollständigem Cache, neueste zuerst. */
    private List<String> cachedFallbacks(String failedPatch) throws IOException {
        List<String> result = new ArrayList<>(ddragon.cachedPatchesWithData());
        result.remove(failedPatch);
        return result;
    }
}
