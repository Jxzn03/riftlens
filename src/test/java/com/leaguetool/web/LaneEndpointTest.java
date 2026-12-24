package com.leaguetool.web;

import com.leaguetool.data.lolalytics.LolalyticsPages;
import com.leaguetool.data.lolalytics.LolalyticsUrls;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Hinweise zur Lane gegen einen bestimmten Gegner. */
class LaneEndpointTest extends WebServerTestBase {

    private static final String MID_TIER_LIST = LolalyticsUrls.tierList("emerald_plus", "middle");
    private static final String AHRI_BUILD = LolalyticsUrls.build("ahri", "emerald_plus", "middle");

    @Test
    void laneAdviceComparesTheMatchupWithAllOpponents() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(MID_TIER_LIST, LolalyticsPages.tierList());
        fake.respond(AHRI_BUILD, LolalyticsPages.build());
        fake.respond("https://lolalytics.com/lol/ahri/vs/jinx/build/?tier=emerald_plus&lane=middle&vslane=middle&patch=30",
                LolalyticsPages.matchup(222));
        HttpResponse<String> advice = get("/api/stats/lane-advice?role=MIDDLE&ally=103&enemy=222");
        assertEquals(200, advice.statusCode(), advice.body());
        assertTrue(json.readTree(advice.body()).has("keystone"), advice.body());
        HttpResponse<String> inDraft = get("/api/stats/lane-advice?role=MIDDLE&ally=103&enemy=222&allies=103,64&enemies=222,16");
        assertEquals(200, inDraft.statusCode(), inDraft.body());
        assertTrue(json.readTree(inDraft.body()).path("items").has("team"), inDraft.body());
        assertEquals(400, get("/api/stats/lane-advice?role=MIDDLE&ally=103&enemy=222&enemies=abc").statusCode());
        assertEquals(400, get("/api/stats/lane-advice?ally=103&enemy=222").statusCode());
        assertEquals(400, get("/api/stats/lane-advice?role=MIDDLE&ally=103").statusCode());
        assertEquals(404, get("/api/stats/lane-advice?role=MIDDLE&ally=103&enemy=9999").statusCode());
    }

    @Test
    void laneGuideCanBeSwitchedOffAndChecksItsInput() throws Exception {
        settings.setOpggEnabled(false);
        HttpResponse<String> off = get("/api/lane/guide?role=MIDDLE&ally=103&enemy=266");
        assertEquals(200, off.statusCode(), off.body());
        assertTrue(json.readTree(off.body()).path("disabled").asBoolean());
        assertEquals(400, get("/api/lane/guide?role=COACH&ally=103&enemy=266").statusCode());
        assertEquals(400, get("/api/lane/guide?role=MIDDLE&ally=103&enemy=0").statusCode());
        assertEquals(400, get("/api/lane/guide?role=MIDDLE&ally=103").statusCode());
        assertEquals(404, get("/api/lane/foo?role=MIDDLE&ally=103&enemy=266").statusCode());
    }
}
