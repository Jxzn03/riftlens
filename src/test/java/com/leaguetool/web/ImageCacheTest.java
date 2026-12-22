package com.leaguetool.web;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Bilder unter {@code /img/}: Pfadprüfung und Merken fehlender Bilder. */
class ImageCacheTest extends WebServerTestBase {

    @Test
    void invalidImagePathsAreRejected() throws Exception {
        assertEquals(404, get("/img/16.22.1/champion/..%2F..%2Fsettings.properties").statusCode());
        assertEquals(404, get("/img/rune/../../settings.png").statusCode());
        assertEquals(404, get("/img/1/unknown/a.png").statusCode());
    }

    @Test
    void missingImageIsNotRefetchedWithinBackoffAndMayBeCachedBriefly() throws Exception {
        String path = "/img/" + PATCH + "/champion/Fehlt.png";
        HttpResponse<String> first = get(path);
        HttpResponse<String> second = get(path);
        assertEquals(404, first.statusCode());
        assertEquals(404, second.statusCode());
        assertEquals(1, fake.requests().stream().filter(u -> u.endsWith("/img/champion/Fehlt.png")).count(),
                "fehlgeschlagener Abruf wird nicht gleich wiederholt");
        assertEquals("private, max-age=600", second.headers().firstValue("Cache-Control").orElse(""));
    }

    @Test
    void missingImageIsRetriedAtOnceInOfflineMode() throws Exception {
        settings.setOffline(true);
        String path = "/img/" + PATCH + "/champion/Fehlt.png";
        assertEquals(404, get(path).statusCode());
        HttpResponse<String> offline = get(path);
        assertEquals("no-store", offline.headers().firstValue("Cache-Control").orElse(""));
        settings.setOffline(false);
        assertEquals(404, get(path).statusCode());
        assertEquals(1, fake.requests().stream().filter(u -> u.endsWith("/img/champion/Fehlt.png")).count(),
                "nach dem Umschalten auf online sofort ein Abruf");
    }
}
