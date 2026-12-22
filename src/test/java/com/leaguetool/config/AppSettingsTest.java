package com.leaguetool.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppSettingsTest {

    @TempDir
    Path home;

    @Test
    void emptyHomeGivesTheDefaults() throws Exception {
        AppSettings s = AppSettings.load(home);

        assertFalse(s.existedOnLoad());
        assertEquals("en_US", s.locale());
        assertFalse(s.offline());
        assertTrue(s.wikiEnabled());
        assertTrue(s.lolalyticsEnabled());
        assertFalse(s.lcuSyncEnabled());
        assertTrue(s.updateCheckEnabled());
        assertFalse(s.updatePrereleaseEnabled());
        assertEquals("", s.releaseNotesSeen());
        assertEquals(AppSettings.DRAFT_ARCHIVE.fallback(), s.draftArchiveLimit());
        assertEquals(AppSettings.FEARLESS_SERIES.fallback(), s.fearlessSeriesLimit());
        assertEquals("", s.lcuFolder());
        assertFalse(s.riotEnabled());
        assertEquals("euw1", s.platform());
        assertEquals("", s.storedRiotApiKey());
        assertEquals(List.of(), s.ownAccounts());
        assertEquals(home.resolve("settings.properties"), s.file());
        assertEquals(home.resolve("cache"), s.cacheDir());
        assertEquals(home, s.home());
        assertFalse(Files.exists(s.file()), "Laden schreibt nichts");
    }

    @Test
    void allFieldsSurviveSaveAndLoad() throws Exception {
        AppSettings s = AppSettings.load(home);
        s.setLocale("de_DE");
        s.setOffline(true);
        s.setWikiEnabled(false);
        s.setLolalyticsEnabled(false);
        s.setLcuSyncEnabled(true);
        s.setUpdateCheckEnabled(false);
        s.setUpdatePrereleaseEnabled(true);
        s.setReleaseNotesSeen("2.4.3");
        s.setDraftArchiveLimit(250);
        s.setFearlessSeriesLimit(25);
        s.setLcuFolder("  C:\\Spiele\\League of Legends  ");
        s.setRiotEnabled(true);
        s.setPlatform("na1");
        s.setStoredRiotApiKey("  RGAPI-test  ");
        s.setOwnAccounts(List.of(new AppSettings.OwnAccount("Haupt#EUW", "euw1", "p1"),
                new AppSettings.OwnAccount("Zweit#NA", "na1", "p2")));
        s.save();

        AppSettings r = AppSettings.load(home);
        assertTrue(r.existedOnLoad());
        assertEquals("de_DE", r.locale());
        assertTrue(r.offline());
        assertFalse(r.wikiEnabled());
        assertFalse(r.lolalyticsEnabled());
        assertTrue(r.lcuSyncEnabled());
        assertFalse(r.updateCheckEnabled());
        assertTrue(r.updatePrereleaseEnabled());
        assertEquals("2.4.3", r.releaseNotesSeen());
        assertEquals(250, r.draftArchiveLimit());
        assertEquals(25, r.fearlessSeriesLimit());
        assertEquals("C:\\Spiele\\League of Legends", r.lcuFolder(), "Backslashes überstehen die Properties-Datei");
        assertTrue(r.riotEnabled());
        assertEquals("na1", r.platform());
        assertEquals("RGAPI-test", r.storedRiotApiKey());
        assertEquals(List.of(new AppSettings.OwnAccount("Haupt#EUW", "euw1", "p1"),
                new AppSettings.OwnAccount("Zweit#NA", "na1", "p2")), r.ownAccounts());
    }

    @Test
    void savedFileHasExactlyTheDocumentedKeys() throws Exception {
        AppSettings s = AppSettings.load(home);
        s.setLocale("en_US");
        s.setOffline(false);
        s.setWikiEnabled(true);
        s.setLolalyticsEnabled(true);
        s.setLcuSyncEnabled(false);
        s.setUpdateCheckEnabled(true);
        s.setUpdatePrereleaseEnabled(false);
        s.setReleaseNotesSeen("x");
        s.setDraftArchiveLimit(100);
        s.setFearlessSeriesLimit(50);
        s.setLcuFolder("");
        s.setRiotEnabled(false);
        s.setPlatform("euw1");
        s.setStoredRiotApiKey("k");
        s.setOwnAccounts(List.of(new AppSettings.OwnAccount("A#B", "euw1", "p")));
        s.save();

        Properties p = readFile();
        assertEquals(new TreeSet<>(List.of("ddragon.locale", "offline", "wiki.enabled", "lolalytics.enabled", "lcu.sync",
                "update.check", "update.prerelease", "notes.seen", "draft.archive.limit", "fearless.series.limit",
                "lcu.folder", "riot.enabled", "riot.platform", "riot.apiKey",
                "riot.own.1.riotId", "riot.own.1.platform", "riot.own.1.puuid")),
                new TreeSet<>(p.stringPropertyNames()));
        assertEquals("false", p.getProperty("offline"));
        assertEquals("true", p.getProperty("wiki.enabled"));
        assertEquals("100", p.getProperty("draft.archive.limit"));
        assertEquals("50", p.getProperty("fearless.series.limit"));
        assertEquals("euw1", p.getProperty("riot.platform"));
    }

    @Test
    void unknownPropertiesAreKeptWhenSavingAgain() throws Exception {
        Files.writeString(home.resolve("settings.properties"), "zukunft.schalter=ja\nddragon.locale=fr_FR\n");
        AppSettings s = AppSettings.load(home);
        assertEquals("fr_FR", s.locale());
        s.setOffline(true);
        s.save();

        Properties p = readFile();
        assertEquals("ja", p.getProperty("zukunft.schalter"));
        assertEquals("fr_FR", p.getProperty("ddragon.locale"));
        assertEquals("true", p.getProperty("offline"));
    }

    @Test
    void invalidArchiveLimitsFallBackToTheDefaults() throws Exception {
        Files.writeString(home.resolve("settings.properties"),
                "draft.archive.limit=abc\nfearless.series.limit=7\n");
        AppSettings s = AppSettings.load(home);
        assertEquals(AppSettings.DRAFT_ARCHIVE.fallback(), s.draftArchiveLimit());
        assertEquals(AppSettings.FEARLESS_SERIES.fallback(), s.fearlessSeriesLimit());

        s.setDraftArchiveLimit(42);
        s.setFearlessSeriesLimit(-1);
        assertEquals(AppSettings.DRAFT_ARCHIVE.fallback(), s.draftArchiveLimit());
        assertEquals(AppSettings.FEARLESS_SERIES.fallback(), s.fearlessSeriesLimit());
        s.save();
        assertEquals("100", readFile().getProperty("draft.archive.limit"));
        assertEquals("50", readFile().getProperty("fearless.series.limit"));
        assertEquals(1000, AppSettings.DRAFT_ARCHIVE.of(1000));
        assertEquals(100, AppSettings.FEARLESS_SERIES.of(100));
    }

    @Test
    void storedRiotApiKeyIsTrimmedAndBlankRemovesIt() throws Exception {
        AppSettings s = AppSettings.load(home);
        s.setStoredRiotApiKey("  RGAPI-abc \n");
        assertEquals("RGAPI-abc", s.storedRiotApiKey());
        assertEquals("RGAPI-abc", s.riotApiKey().orElseThrow(), "gespeicherter Schlüssel hat Vorrang");

        s.setStoredRiotApiKey("   ");
        assertEquals("", s.storedRiotApiKey());
        s.save();
        assertFalse(readFile().containsKey("riot.apiKey"));

        s.setStoredRiotApiKey("k");
        s.setStoredRiotApiKey(null);
        assertEquals("", s.storedRiotApiKey());
    }

    @Test
    void brokenFileDoesNotStopTheStartAndIsKeptAside() throws Exception {
        Path file = home.resolve("settings.properties");
        // Unvollständige Unicode-Escape-Folge: Properties.load wirft IllegalArgumentException
        String broken = "ddragon.locale=de_DE\nriot.apiKey=\\u12G4\n";
        Files.writeString(file, broken);

        AppSettings s = AppSettings.load(home);

        assertEquals("en_US", s.locale(), "nichts aus der kaputten Datei wird übernommen");
        assertEquals("", s.storedRiotApiKey());
        assertTrue(s.existedOnLoad(), "es war eine bestehende Installation");
        assertFalse(Files.exists(file));
        assertEquals(broken, Files.readString(home.resolve("settings.properties.bad")));

        s.setOffline(true);
        s.save();
        assertTrue(AppSettings.load(home).offline());
        assertEquals(broken, Files.readString(home.resolve("settings.properties.bad")), "Sicherung bleibt unberührt");
    }

    private Properties readFile() throws IOException {
        Properties p = new Properties();
        p.load(new StringReader(Files.readString(home.resolve("settings.properties"), StandardCharsets.ISO_8859_1)));
        return p;
    }

    @Test
    void singleEntryFromTheFirstVersionBecomesTheFirstAccount() throws Exception {
        Files.writeString(home.resolve("settings.properties"),
                "riot.own.riotId=Alt#EUW\nriot.own.platform=euw1\nriot.own.puuid=p-alt\n");
        AppSettings settings = AppSettings.load(home);
        assertEquals(List.of(new AppSettings.OwnAccount("Alt#EUW", "euw1", "p-alt")), settings.ownAccounts());

        settings.setOwnAccounts(List.of(settings.ownAccounts().getFirst(), new AppSettings.OwnAccount("Zweit#EUW", "euw1", "p2")));
        settings.save();

        AppSettings read = AppSettings.load(home);
        assertEquals(2, read.ownAccounts().size());
        assertEquals("Zweit#EUW", read.ownAccounts().get(1).riotId());
        assertFalse(Files.readString(home.resolve("settings.properties")).contains("riot.own.riotId="),
                "alter Einzeleintrag wird beim Speichern umgeschrieben");
    }
}
