package com.leaguetool.draft;

import com.leaguetool.cache.FileCache;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsPages;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.data.lolalytics.LolalyticsUrls;
import com.leaguetool.draft.DraftEvaluator.Evaluation;
import com.leaguetool.draft.DraftEvaluator.Filter;
import com.leaguetool.draft.DraftEvaluator.Query;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;
import com.leaguetool.testutil.FakeHttpFetcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Anfragen-Verwaltung und Fehler; die Werte der Bewertung prüft {@code DraftEndpointTest} über den Endpunkt. */
class DraftEvaluatorTest {

    private static final String TIER = "diamond_plus";
    private static final DraftEvaluator.Champions CHAMPIONS = new DraftEvaluator.Champions() {
        @Override
        public String name(int key) {
            return "Champ" + key;
        }

        @Override
        public double attackRange(int key) {
            return 175;
        }
    };

    @TempDir
    Path tmp;

    private final FakeHttpFetcher http = new FakeHttpFetcher();
    private final DraftEvaluator evaluator = new DraftEvaluator();
    private LolalyticsClient client;

    @BeforeEach
    void setUp() {
        client = new LolalyticsClient(http, new FileCache(tmp), Duration.ZERO);
        client.setRefreshExecutor(Runnable::run);
        for (Role role : Role.values()) {
            String lane = LolalyticsClient.lane(role);
            http.respond(LolalyticsUrls.tierList(TIER, lane),
                    LolalyticsPages.laneTierList(lane, 52, new double[][] {{1, 53, 80_000}, {2, 51, 60_000}}));
        }
    }

    private static Query query(List<Slot> ally, String window, int requestId) {
        return new Query(ally, List.of(), Set.of(), Set.of(), false, LolalyticsSegment.global(TIER), LolalyticsPeriod.LAST_30_DAYS,
                new Filter(false, false, null, null, true), false, window, requestId);
    }

    /** Während Anfrage 1 lädt, kommt Anfrage 2. */
    private Evaluation evaluateWithNewerRequest(String firstWindow, String secondWindow) throws IOException {
        boolean[] sent = {false};
        return evaluator.evaluate(client, query(List.of(), firstWindow, 1), CHAMPIONS, (done, total) -> {
            if (!sent[0]) {
                sent[0] = true;
                try {
                    evaluator.evaluate(client, query(List.of(), secondWindow, 2), CHAMPIONS, (d, t) -> { });
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        });
    }

    @Test
    void newerRequestOfTheSameWindowSupersedesTheOlderOne() {
        assertThrows(DraftDataLoader.SupersededException.class, () -> evaluateWithNewerRequest("a", "a"));
    }

    @Test
    void otherWindowsAndRequestsWithoutWindowDoNotSupersede() throws IOException {
        assertEquals(5, evaluateWithNewerRequest("a", "b").openRoles().size());
        assertEquals(5, evaluateWithNewerRequest("", "").openRoles().size());
    }

    @Test
    void sameFixedRoleTwiceIsAnInvalidDraft() {
        List<Slot> ally = List.of(new Slot(1, Role.TOP), new Slot(2, Role.TOP));
        assertThrows(DraftEvaluator.InvalidDraftException.class,
                () -> evaluator.evaluate(client, query(ally, "", 0), CHAMPIONS, (done, total) -> { }));
    }
}
