package com.leaguetool.update;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Releases für die Update-Tests: Antwort von GitHub und Paket im Aufbau des echten Release-ZIPs. */
final class TestReleases {

    static final String DIGEST = "b529ae794536e03d1f5110284cebd63d1d781978676bb99eb8f60c8ae2759676";

    private TestReleases() {
    }

    /** Antwort von {@code /releases/latest} in der Form, die GitHub liefert (gekürzt), mit ZIP und Signatur. */
    static String releaseJson(String version, String assetUrl, String digest) {
        return releaseJson(version, assetUrl, digest, officialUrl(version) + ".sig");
    }

    /** Wie oben; {@code signatureUrl == null} lässt die {@code .sig} weg. */
    static String releaseJson(String version, String assetUrl, String digest, String signatureUrl) {
        String sig = signatureUrl == null ? "" : """
                , {"name": "RiftLens-%1$s-win64.zip.sig", "size": 89, "digest": null, "browser_download_url": "%2$s"}"""
                .formatted(version, signatureUrl);
        return """
                {"tag_name": "v%1$s", "name": "RiftLens %1$s - Test",
                 "html_url": "https://github.com/Jxzn03/riftlens/releases/tag/v%1$s", "body": "Änderungen",
                 "assets": [{"name": "RiftLens-%1$s-win64.zip", "size": 1234, "digest": %3$s,
                             "browser_download_url": "%2$s"}%4$s]}
                """.formatted(version, assetUrl, digest == null ? "null" : "\"" + digest + "\"", sig);
    }

    static String officialUrl(String version) {
        return "https://github.com/Jxzn03/riftlens/releases/download/v" + version + "/RiftLens-" + version + "-win64.zip";
    }

    static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(e.getKey()));
                out.write(e.getValue());
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    /** Jar mit {@code version.properties}, wie es Maven baut. */
    static byte[] appJar(String version) throws IOException {
        return zip(Map.of("com/leaguetool/version.properties", ("version=" + version + "\n").getBytes(StandardCharsets.ISO_8859_1)));
    }

    /** Release-ZIP im Aufbau von {@code build_release.ps1}. */
    static byte[] releaseZip(String version) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("RiftLens/RiftLens.exe", new byte[] {'M', 'Z'});
        entries.put("RiftLens/app/league-tool-modern.jar", appJar(version));
        entries.put("RiftLens/runtime/release", "JAVA_VERSION=\"23\"".getBytes(StandardCharsets.UTF_8));
        return zip(entries);
    }

    static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    static GitHubRelease.Asset asset(byte[] data, String sha) {
        String url = GitHubRelease.DOWNLOAD_PREFIX + "v2.1.0/RiftLens-2.1.0-win64.zip";
        return new GitHubRelease.Asset("RiftLens-2.1.0-win64.zip", url, data.length, sha, url + ".sig");
    }
}
