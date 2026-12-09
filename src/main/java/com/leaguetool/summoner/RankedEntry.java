package com.leaguetool.summoner;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.leaguetool.data.riot.LeagueEntry;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Rang in einer Ranked-Warteschlange, für die Anzeige und das gespeicherte Profil.
 *
 * @param queue   Anzeigename der Warteschlange; {@code null} im Live-Spiel, dort steht sie im Feldnamen
 * @param account Riot-ID des Kontos in der Übersicht aller eigenen Konten, sonst {@code null}
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RankedEntry(@JsonInclude(JsonInclude.Include.NON_NULL) String queue, String tier, String division, int lp, int wins,
                   int losses, double winRate, @JsonInclude(JsonInclude.Include.NON_NULL) String account) {

    /** Alle Ranked-Einträge eines Kontos ({@code RANKED_…}), mit Warteschlange. */
    public static List<RankedEntry> ranked(List<LeagueEntry> entries) {
        return entries.stream().filter(e -> e.queueType() != null && e.queueType().startsWith("RANKED_"))
                .map(e -> of(e, queueLabel(e.queueType()))).toList();
    }

    public static RankedEntry of(LeagueEntry e, String queue) {
        int games = e.wins() + e.losses();
        return new RankedEntry(queue, e.tier() == null ? "" : e.tier().label(),
                e.tier() != null && e.tier().isApex() ? "" : e.rank(), e.leaguePoints(),
                e.wins(), e.losses(), games == 0 ? 0 : (double) e.wins() / games, null);
    }

    public RankedEntry forAccount(String riotId) {
        return new RankedEntry(queue, tier, division, lp, wins, losses, winRate, riotId);
    }

    /**
     * Anzeigename einer Ranked-Warteschlange: Solo/Duo und Flex fest, Team-Warteschlangen (z. B. 5v5 Teamranked) als
     * „Teamranked 5v5“, andere lesbar aus dem Riot-Namen. Liefert league-v4 sie mit, erscheinen sie ohne weiteren Aufruf.
     */
    static String queueLabel(String queueType) {
        Optional<RankedQueue> known = RankedQueue.byRiotName(queueType);
        if (known.isPresent()) {
            return known.get().label();
        }
        if (queueType.contains("TEAM")) {
            return "Teamranked 5v5";
        }
        String name = queueType.replaceFirst("^RANKED_", "").replace('_', ' ').toLowerCase(Locale.ROOT);
        return name.isEmpty() ? queueType : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
