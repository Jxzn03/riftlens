package com.leaguetool.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Abgelehnte Anfragen an {@code POST /api/draft}; Antworten prüft {@link DraftEndpointTest}. */
class DraftRejectionTest extends WebServerTestBase {

    @Test
    void draftNeedsLolalytics() throws Exception {
        assertEquals(412, send("POST", "/api/draft", "{}").statusCode());
    }

    @Test
    void invalidDraftsAreRejectedBeforeAnyRequest() throws Exception {
        settings.setLolalyticsEnabled(true);
        int before = fake.requests().size();
        assertEquals(400, send("POST", "/api/draft", "{\"ally\":[{\"champion\":999999}]}").statusCode());
        assertEquals(400, send("POST", "/api/draft", "{\"ally\":[{\"champion\":103}],\"enemy\":[{\"champion\":103}]}").statusCode());
        assertEquals(400, send("POST", "/api/draft", "{\"ally\":[{\"champion\":103,\"role\":\"FOO\"}]}").statusCode());
        assertEquals(before, fake.requests().size());
    }

    @Test
    void draftRejectsUnknownFearlessLocksBeforeAnyRequest() throws Exception {
        settings.setLolalyticsEnabled(true);
        int before = fake.requests().size();
        assertEquals(400, send("POST", "/api/draft", "{\"locked\":[999999]}").statusCode());
        assertEquals(before, fake.requests().size());
    }
}
