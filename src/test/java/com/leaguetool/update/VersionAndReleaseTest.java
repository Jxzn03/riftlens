package com.leaguetool.update;

import com.leaguetool.util.Json;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static com.leaguetool.update.TestReleases.DIGEST;
import static com.leaguetool.update.TestReleases.asset;
import static com.leaguetool.update.TestReleases.officialUrl;
import static com.leaguetool.update.TestReleases.releaseJson;
import static com.leaguetool.update.TestReleases.sha256;
import static com.leaguetool.update.TestReleases.zip;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionAndReleaseTest {

    private static GitHubRelease parse(String json) throws IOException {
        return GitHubRelease.parse(Json.MAPPER.readTree(json));
    }

    @Test
    void parsesAndComparesVersions() {
        assertEquals(new Version(2, 0, 1), Version.parse("v2.0.1").orElseThrow());
        assertEquals(new Version(10, 2, 0), Version.parse(" 10.2.0 ").orElseThrow());
        assertTrue(Version.parse("2.0.0-SNAPSHOT").isEmpty());
        assertTrue(Version.parse("").isEmpty());
        assertTrue(Version.parse(null).isEmpty());
        assertTrue(new Version(2, 1, 0).isNewerThan(new Version(2, 0, 9)));
        assertTrue(new Version(2, 0, 10).isNewerThan(new Version(2, 0, 9)), "numerisch, nicht als Text vergleichen");
        assertFalse(new Version(2, 0, 1).isNewerThan(new Version(2, 0, 1)));
        assertEquals("2.0.1", new Version(2, 0, 1).toString());
    }

    @Test
    void readsLatestReleaseWithChecksumAndSignature() throws IOException {
        GitHubRelease r = parse(releaseJson("2.1.0", officialUrl("2.1.0"), "sha256:" + DIGEST));
        assertEquals(new Version(2, 1, 0), r.version());
        assertEquals("RiftLens 2.1.0 - Test", r.name());
        assertEquals("https://github.com/Jxzn03/riftlens/releases/tag/v2.1.0", r.pageUrl());
        assertNotNull(r.asset());
        assertEquals(DIGEST, r.asset().sha256());
        assertEquals(1234, r.asset().size());
        assertEquals(officialUrl("2.1.0"), r.asset().url());
        assertEquals(officialUrl("2.1.0") + ".sig", r.asset().signatureUrl());
    }

    @Test
    void ignoresAssetsFromElsewhere() throws IOException {
        assertNull(parse(releaseJson("2.1.0", "https://example.com/RiftLens-2.1.0-win64.zip", "sha256:" + DIGEST)).asset());
        // Paket einer anderen Version im Release: nicht verwenden
        assertNull(parse(releaseJson("2.1.0", officialUrl("2.0.0"), "sha256:" + DIGEST)).asset());
    }

    @Test
    void checksumIsOptionalSignatureDecides() throws IOException {
        GitHubRelease noDigest = parse(releaseJson("2.1.0", officialUrl("2.1.0"), null));
        assertNotNull(noDigest.asset(), "ohne GitHub-Digest zählt allein die Signatur");
        assertNull(noDigest.asset().sha256());
        assertNull(parse(releaseJson("2.1.0", officialUrl("2.1.0"), "md5:abc")).asset().sha256());
    }

    @Test
    void signatureOnlyFromTheOfficialReleaseFolder() throws IOException {
        assertNull(parse(releaseJson("2.1.0", officialUrl("2.1.0"), "sha256:" + DIGEST, null)).asset().signatureUrl());
        assertNull(parse(releaseJson("2.1.0", officialUrl("2.1.0"), "sha256:" + DIGEST,
                "https://example.com/RiftLens-2.1.0-win64.zip.sig")).asset().signatureUrl());
        assertNull(parse(releaseJson("2.1.0", officialUrl("2.1.0"), "sha256:" + DIGEST, officialUrl("2.0.0") + ".sig"))
                .asset().signatureUrl(), "Signatur eines anderen Tags");
        String huge = releaseJson("2.1.0", officialUrl("2.1.0"), "sha256:" + DIGEST).replace("\"size\": 89", "\"size\": 5000");
        assertNull(parse(huge).asset().signatureUrl(), "Signaturdatei zu groß");
    }

    @Test
    void newestFromListIncludesPrereleasesButNoDrafts() throws IOException {
        String list = "[" + releaseJson("2.0.1", officialUrl("2.0.1"), null)
                + ", " + releaseJson("2.1.0", officialUrl("2.1.0"), null).replaceFirst("\\{", "{\"prerelease\": true, ")
                + ", " + releaseJson("9.0.0", officialUrl("9.0.0"), null).replaceFirst("\\{", "{\"draft\": true, ")
                + ", {\"tag_name\": \"nightly\"}]";
        GitHubRelease newest = GitHubRelease.parseNewest(Json.MAPPER.readTree(list));
        assertEquals(new Version(2, 1, 0), newest.version());
        assertNotNull(newest.asset().signatureUrl());
        assertThrows(IOException.class, () -> GitHubRelease.parseNewest(Json.MAPPER.readTree("[]")));
    }

    @Test
    void rejectsTagsWithoutVersion() {
        assertThrows(IOException.class, () -> GitHubRelease.parse(Json.MAPPER.readTree("{\"tag_name\": \"nightly\"}")));
    }

    @Test
    void foreignPageUrlFallsBackToReleaseList() throws IOException {
        String json = releaseJson("2.1.0", officialUrl("2.1.0"), "sha256:" + DIGEST)
                .replace("https://github.com/Jxzn03/riftlens/releases/tag/v2.1.0", "https://example.com/x");
        assertEquals(GitHubRelease.RELEASES_PAGE, parse(json).pageUrl());
    }
}
