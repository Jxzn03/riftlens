package com.leaguetool.summoner;

import com.leaguetool.config.AppSettings;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Fragen zu den gespeicherten eigenen Konten. Erkannt wird nach PUUID: Die Riot-ID kann sich ändern, sie nicht. */
public final class OwnAccounts {

    private OwnAccounts() {
    }

    public static Set<String> puuids(List<AppSettings.OwnAccount> accounts) {
        return accounts.stream().map(AppSettings.OwnAccount::puuid).collect(Collectors.toUnmodifiableSet());
    }

    /** Ist die PUUID eines der eigenen Konten? */
    public static boolean isOwn(List<AppSettings.OwnAccount> accounts, String puuid) {
        return puuid != null && !puuid.isBlank() && accounts.stream().anyMatch(a -> a.puuid().equals(puuid));
    }
}
