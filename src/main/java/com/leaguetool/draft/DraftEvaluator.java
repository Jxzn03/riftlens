package com.leaguetool.draft;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsClient;
import com.leaguetool.data.lolalytics.LolalyticsPeriod;
import com.leaguetool.data.lolalytics.LolalyticsSegment;
import com.leaguetool.draft.DraftAnalyzer.ChampionResult;
import com.leaguetool.draft.DraftAnalyzer.PairResult;
import com.leaguetool.draft.DraftAnalyzer.Result;
import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.draft.RolePredictor.Prediction;
import com.leaguetool.draft.RolePredictor.Slot;
import com.leaguetool.model.Role;
import com.leaguetool.stats.ChampionScaling;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * Bewertet ein Draft-Brett vollständig: lädt die Daten ({@link DraftDataLoader}), bestimmt Rollen und Schwellen und liefert
 * Analyse, Team-Profile, Lane-Verlauf und Vorschläge. Eine Instanz für alle Anfragen: Sie merkt sich je Fenster die neueste
 * Anfrage und die zuletzt gescheiterten Abrufe.
 */
public final class DraftEvaluator {

    private static final int MAX_WINDOW_ID_LENGTH = 64;

    /** Was die Bewertung über Champions wissen muss. */
    public interface Champions {

        String name(int key);

        double attackRange(int key);
    }

    /**
     * @param rarePicks        auch seltene Picks vorschlagen: statt Mindest-Pickrate und Rollen-Anteil gelten nur Mindestspiele
     * @param minGames         nur mit {@code rarePicks}; {@code null} = automatisch
     * @param minPickRate      nur ohne {@code rarePicks}; {@code null} = Standard
     * @param similarChampions Paare mit wenigen Spielen nach ähnlichen Champions schätzen ({@link PairTable}); wirkt nur in
     *                         dem Rang-Bereich, aus dem die Tabelle stammt
     */
    public record Filter(boolean ignoreChampionWinRates, boolean rarePicks, Integer minGames, Double minPickRate,
                         boolean similarChampions) {
    }

    /**
     * @param locked    in früheren Spielen der Fearless-Serie gespielte Champions; fehlen in den Vorschlägen wie Bans
     * @param forEnemy  Vorschläge gelten dem Gegner (sonst dem eigenen Team)
     * @param quick     erst nur die Daten für die Vorschläge, siehe {@link DraftDataLoader.Request}
     * @param window    Kennung des Fensters; dessen neuere Anfragen ersetzen ältere, leer = nie ersetzen
     * @param requestId Nummer der Anfrage in diesem Fenster
     */
    public record Query(List<Slot> ally, List<Slot> enemy, Set<Integer> bans, Set<Integer> locked, boolean forEnemy,
                        LolalyticsSegment segment, LolalyticsPeriod period, Filter filter, boolean quick, String window,
                        int requestId) {
    }

    /**
     * @param auto          die Rolle wurde automatisch gewählt
     * @param probabilities Wahrscheinlichkeit der Zuteilung je Rolle
     * @param shares        Anteil der Spiele des Champions je Rolle (30 Tage)
     */
    public record SlotRole(int champion, Role role, boolean auto, Map<Role, Double> probabilities, Map<Role, Double> shares) {
    }

    /** @param other der Mitspieler ({@code duo}) bzw. Gegner, mit dem der Vorschlag das Paar bildet */
    public record Detail(boolean duo, Pick other, PairResult pair) {
    }

    /**
     * Die Summen enthalten nur, was dieser Pick selbst beiträgt.
     *
     * @param champion der eigene Wert des Picks oder {@code null}
     * @param delta    Änderung der Winrate gegenüber dem Draft ohne diesen Pick
     */
    public record Suggestion(Pick pick, double winRate, double delta, ChampionResult champion, double duoRating,
                             double matchupRating, double pickRate, double laneShare, List<Detail> details) {
    }

    /**
     * @param complete     {@code false}: schnelle Antwort, in Analyse und Profilen fehlen noch Daten
     * @param minGames     verwendete Mindestspiele
     * @param minPickRate  verwendete Mindest-Pickrate (0 = aus)
     * @param minLaneShare verwendeter Mindestanteil auf der Rolle (0 = aus)
     * @param scaling      Vorteil des eigenen Teams je Spielminute ({@link ChampionScaling#edge}), leer ohne Picks auf beiden Seiten
     */
    public record Evaluation(String patch, boolean complete, int minGames, double minPickRate, double minLaneShare,
                             List<SlotRole> ally, List<SlotRole> enemy, Result analysis, TeamProfile allyProfile,
                             TeamProfile enemyProfile, LaneReport lanes, List<Double> scaling, List<Role> openRoles, List<Suggestion> suggestions,
                             List<String> warnings) {
    }

    /** Das Brett lässt sich so nicht bewerten (z. B. zwei Champions fest auf derselben Rolle). */
    public static final class InvalidDraftException extends RuntimeException {

        InvalidDraftException(IllegalArgumentException cause) {
            super(cause.getMessage(), cause);
        }
    }

    private final DraftDataLoader loader = new DraftDataLoader();
    /** Fenster → seine neueste Anfrage. */
    private final Map<String, Integer> latestRequests = new ConcurrentHashMap<>();

    /**
     * @param progress erledigte und gesamte Schritte des Ladens
     * @throws InvalidDraftException                 wenn sich das Brett nicht bewerten lässt
     * @throws DraftDataLoader.SupersededException wenn eine neuere Anfrage desselben Fensters diese ersetzt hat
     */
    public Evaluation evaluate(LolalyticsClient client, Query query, Champions champions, BiConsumer<Integer, Integer> progress)
            throws IOException {
        DraftDataLoader.Loaded loaded = load(client, query, champions, progress);
        DraftDataset dataset = loaded.dataset();
        DraftAnalyzer.Config config = config(query.filter(), loaded.analysedPicks());
        Map<Role, Integer> ally = loaded.allyRoles().team();
        Map<Role, Integer> enemy = loaded.enemyRoles().team();
        Map<Role, Integer> suggesting = query.forEnemy() ? enemy : ally;
        Map<Role, Integer> opposing = query.forEnemy() ? ally : enemy;
        Set<Integer> excluded = new HashSet<>(query.bans());
        excluded.addAll(query.locked());

        DraftAnalyzer analyzer = new DraftAnalyzer(dataset, config, pairTable(query));
        List<Suggestion> suggestions = analyzer.suggestions(suggesting, opposing, excluded).stream()
                .map(s -> suggestion(s, dataset)).toList();
        return new Evaluation(loaded.patch(), loaded.deferred() == 0, config.minGames(), config.minPickRate(), config.minLaneShare(),
                slotRoles(query.ally(), loaded.allyRoles(), dataset), slotRoles(query.enemy(), loaded.enemyRoles(), dataset),
                analyzer.analyze(ally, enemy), profile(ally, loaded.builds()), profile(enemy, loaded.builds()),
                LaneReport.of(ally, enemy, dataset, loaded.builds(), champions::name, champions::attackRange),
                ally.isEmpty() || enemy.isEmpty() ? List.of() : ChampionScaling.instance().edge(ally, enemy),
                Arrays.stream(Role.values()).filter(role -> !suggesting.containsKey(role)).toList(),
                suggestions, warnings(loaded.warnings(), query, champions));
    }

    /** Vorwissen aus ähnlichen Champions oder {@code null}: abgeschaltet oder anderer Rang-Bereich als {@link PairTable#TIER}. */
    private static PairTable pairTable(Query query) {
        return query.filter().similarChampions() && PairTable.TIER.equals(query.segment().tier())
                ? PairTable.instance() : null;
    }

    private DraftDataLoader.Loaded load(LolalyticsClient client, Query query, Champions champions,
                                        BiConsumer<Integer, Integer> progress) throws IOException {
        BooleanSupplier superseded = registerRequest(query.window(), query.requestId());
        try {
            return loader.load(client, new DraftDataLoader.Request(query.ally(), query.enemy(), query.segment(), query.period(),
                    query.forEnemy(), query.quick()), champions::name, progress, superseded);
        } catch (IllegalArgumentException e) {
            throw new InvalidDraftException(e);
        }
    }

    /** Merkt sich die neueste Anfrage eines Fensters; ältere desselben Fensters gelten danach als überholt. */
    private BooleanSupplier registerRequest(String window, int requestId) {
        if (window.isEmpty() || window.length() > MAX_WINDOW_ID_LENGTH) {
            return () -> false;
        }
        latestRequests.put(window, requestId);
        return () -> latestRequests.get(window) != requestId;
    }

    /**
     * Standard sind gängige Picks mit Mindest-Pickrate; {@code rarePicks} schaltet auf das alte Verhalten mit absoluten
     * Mindestspielen zurück. Die automatischen Mindestspiele bleiben als Untergrenze für kleine Rang-Bereiche.
     */
    private static DraftAnalyzer.Config config(Filter filter, long analysedPicks) {
        boolean rare = filter.rarePicks();
        int minGames = rare && filter.minGames() != null ? filter.minGames() : DraftAnalyzer.defaultMinGames(analysedPicks);
        double commonPickRate = filter.minPickRate() != null ? filter.minPickRate() : DraftAnalyzer.COMMON_MIN_PICK_RATE;
        return new DraftAnalyzer.Config(filter.ignoreChampionWinRates(), minGames, rare ? 0 : commonPickRate,
                rare ? 0 : DraftAnalyzer.COMMON_MIN_LANE_SHARE);
    }

    private static List<SlotRole> slotRoles(List<Slot> slots, Prediction prediction, DraftDataset dataset) {
        return slots.stream().map(slot -> {
            int champion = slot.champion();
            Map<Role, Double> shares = new EnumMap<>(Role.class);
            for (Role role : Role.values()) {
                shares.put(role, dataset.laneShare(new Pick(champion, role)));
            }
            return new SlotRole(champion, prediction.roles().get(champion), slot.forcedRole() == null,
                    prediction.probabilities().getOrDefault(champion, Map.of()), shares);
        }).toList();
    }

    private static TeamProfile profile(Map<Role, Integer> team, Map<Pick, LolalyticsBuild> builds) {
        List<LolalyticsBuild> loaded = new ArrayList<>();
        List<TeamProfile.Member> members = new ArrayList<>();
        team.forEach((role, champion) -> {
            LolalyticsBuild build = builds.get(new Pick(champion, role));
            if (build != null) {
                loaded.add(build);
                members.add(new TeamProfile.Member(champion, build.damage()));
            }
        });
        return TeamProfile.of(loaded, TeamProfile.PRIOR_GAMES).withMembers(members);
    }

    private static Suggestion suggestion(DraftAnalyzer.Suggestion suggestion, DraftDataset dataset) {
        Result result = suggestion.result();
        Pick pick = suggestion.pick();
        List<Detail> details = new ArrayList<>();
        double duoRating = 0;
        for (PairResult duo : result.duos()) {
            if (duo.first().equals(pick) || duo.second().equals(pick)) {
                duoRating += duo.rating();
                details.add(new Detail(true, duo.first().equals(pick) ? duo.second() : duo.first(), duo));
            }
        }
        double matchupRating = 0;
        for (PairResult matchup : result.matchups()) {
            if (matchup.first().equals(pick)) {
                matchupRating += matchup.rating();
                details.add(new Detail(false, matchup.second(), matchup));
            }
        }
        ChampionResult own = result.champions().stream().filter(c -> c.pick().equals(pick)).findFirst().orElse(null);
        return new Suggestion(pick, result.winRate(), suggestion.delta(), own, duoRating, matchupRating, dataset.pickRate(pick),
                dataset.laneShare(pick), details);
    }

    /** Hinweise des Ladens plus ein Hinweis je Pick, der in der Fearless-Serie schon gespielt wurde. */
    private static List<String> warnings(List<String> loading, Query query, Champions champions) {
        List<String> warnings = new ArrayList<>(loading);
        for (List<Slot> team : List.of(query.ally(), query.enemy())) {
            for (Slot slot : team) {
                if (query.locked().contains(slot.champion())) {
                    warnings.add(champions.name(slot.champion())
                            + " wurde in dieser Fearless-Serie schon gespielt und ist eigentlich gesperrt.");
                }
            }
        }
        return warnings;
    }
}
