package com.leaguetool.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.leaguetool.data.lolalytics.LolalyticsPages;
import com.leaguetool.data.lolalytics.LolalyticsUrls;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Pool-Analyse über HTTP. */
class PoolEndpointTest extends WebServerTestBase {

    private static final String MID_TIER_LIST = LolalyticsUrls.tierList("emerald_plus", "middle");
    private static final String AHRI_BUILD = LolalyticsUrls.build("ahri", "emerald_plus", "middle");

    @Test
    void poolAnalysisUsesPlayedChampionsAndReportsTheOthers() throws Exception {
        settings.setLolalyticsEnabled(true);
        fake.respond(MID_TIER_LIST, LolalyticsPages.tierList());
        fake.respond(AHRI_BUILD, LolalyticsPages.build());

        // Aatrox (266) und Wukong (62) stehen nicht in der Tierliste der Rolle.
        HttpResponse<String> response = send("POST", "/api/pool",
                "{\"role\":\"MIDDLE\",\"champions\":[103,266,62],\"fixed\":[62],\"topX\":2}");
        assertEquals(200, response.statusCode(), response.body());
        JsonNode pool = json.readTree(response.body());
        assertEquals(103, pool.path("members").path(0).path("champion").asInt());
        assertEquals(1, pool.path("members").size());
        assertEquals("[266]", pool.path("skipped").toString());
        assertEquals(1, pool.path("warnings").size(), "feste Rolle ohne genug Spiele wird gemeldet");

        HttpResponse<String> none = send("POST", "/api/pool", "{\"role\":\"MIDDLE\",\"champions\":[266]}");
        assertEquals("[266]", json.readTree(none.body()).path("skipped").toString());
    }
}
