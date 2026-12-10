package com.leaguetool.draft;

import com.leaguetool.cache.FileCache;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsPages;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.FakeHttpFetcher;
import com.leaguetool.testutil.Traces;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Hält Abrufe, Fortschrittsmeldungen und Hinweise des Draft-Ladens in ihrer Reihenfolge fest (ohne Netz). */
class DraftDataLoaderTraceTest {

    private static final String TIER = "diamond_plus";

    @TempDir
    Path tmp;

    private final FakeHttpFetcher http = new FakeHttpFetcher();
    private final StringBuilder trace = new StringBuilder();
    private int seen;

    @Test
    void requestsProgressAndWarnings() throws IOException {
        LolalyticsClient client = new LolalyticsClient(http, new FileCache(tmp), Duration.ZERO);
        client.setRefreshExecutor(Runnable::run);
        double[][] champions = {{1, 53, 80_000}, {2, 51, 60_000}, {3, 52, 70_000}, {4, 50, 50_000}, {5, 54, 40_000},
                {6, 49, 45_000}};
        for (Role role : Role.values()) {
            String lane = LolalyticsClient.lane(role);
            String page = LolalyticsPages.laneTierList(lane, 52, champions);
            http.respond("https://lolalytics.com/lol/tierlist/?tier=" + TIER + "&lane=" + lane + "&patch=30", page);
        }
        // Seiten nur für einige Picks, damit auch Fehlschläge und die Pause danach vorkommen.
        for (String[] pick : new String[][] {{"1", "top"}, {"2", "jungle"}, {"6", "top"}}) {
            http.respond("https://lolalytics.com/lol/c" + pick[0] + "/build/?tier=" + TIER + "&lane=" + pick[1] + "&patch=30",
                    LolalyticsPages.build());
            http.respond("https://a1.lolalytics.com/mega/?ep=build-team&v=1&patch=30&c=c" + pick[0] + "&lane=" + pick[1]
                    + "&tier=" + TIER + "&queue=ranked&region=all", LolalyticsPages.team(2, 55, 9000));
        }
        List<Slot> ally = List.of(new Slot(99, Role.TOP), new Slot(2, Role.JUNGLE), new Slot(3, Role.MIDDLE),
                new Slot(4, Role.BOTTOM), new Slot(5, Role.UTILITY));
        List<Slot> full = List.of(new Slot(1, Role.TOP), new Slot(2, Role.JUNGLE), new Slot(3, Role.MIDDLE),
                new Slot(4, Role.BOTTOM), new Slot(5, Role.UTILITY));
        List<Slot> enemy = List.of(new Slot(6, Role.TOP));
        DraftDataLoader loader = new DraftDataLoader();

        run(loader, client, "schnell", ally, enemy, false, true);
        run(loader, client, "vollstaendig", ally, enemy, false, false);
        run(loader, client, "schnell fuer Gegner", full, enemy, true, true);
        run(loader, client, "fuenf mit Seiten", full, enemy, true, false);

        Traces.assertTrace("draft-loader", trace.toString());
    }

    private void run(DraftDataLoader loader, LolalyticsClient client, String name, List<Slot> ally, List<Slot> enemy,
                     boolean forEnemy, boolean quick) throws IOException {
        trace.append("=== ").append(name).append('\n');
        DraftDataLoader.Loaded loaded = loader.load(client,
                new DraftDataLoader.Request(ally, enemy, LolalyticsSegment.global(TIER), LolalyticsPeriod.LAST_30_DAYS, forEnemy, quick),
                key -> "Champ" + key,
                (done, total) -> trace.append("Schritt ").append(done).append('/').append(total).append('\n'),
                () -> false);
        http.requests().subList(seen, http.requests().size()).forEach(url -> trace.append("Abruf ").append(url).append('\n'));
        seen = http.requests().size();
        loaded.warnings().forEach(w -> trace.append("Hinweis ").append(w).append('\n'));
        trace.append("zurueckgestellt ").append(loaded.deferred()).append(", Seiten ").append(loaded.builds().size())
                .append('\n');
    }
}
