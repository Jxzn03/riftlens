package com.leaguetool.stats.lolalytics;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.data.lolalytics.LolalyticsBuild.Entry;
import com.leaguetool.data.lolalytics.LolalyticsBuild.RunePage;
import com.leaguetool.model.Rune;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/**
 * Was gegen einen bestimmten Gegner besser läuft als die übliche Wahl: Keystone, Skill-Reihenfolge, Startitems.
 *
 * <p>Ein einzelnes Matchup hat je Wahl oft nur einige hundert Spiele. Jede Winrate wird deshalb zu dem Wert gezogen, der
 * ohne Besonderheit des Matchups zu erwarten wäre (Winrate des Matchups plus allgemeiner Vorteil dieser Wahl). Erst wenn
 * danach noch mindestens {@link #MIN_GAIN} übrig bleibt, gilt die Abweichung als Empfehlung, sonst bleibt der Standard.
 */
public final class LaneAdvice {

    /** Gewicht der Erwartung in Spielen. */
    static final double PRIOR_GAMES = 400;
    static final double MIN_GAIN = 0.01;
    private static final int MIN_GAMES = 50;
    private static final double MIN_PICK_RATE = 0.03;

    /**
     * @param <K>       Art des Schlüssels: Rune-ID beim Keystone, sonst der Schlüssel der Quelle
     * @param standard  Schlüssel der üblichen Wahl (meistgespielt über alle Gegner)
     * @param best      empfohlene Wahl; gleich {@code standard}, wenn keine Abweichung belegt ist
     * @param gain      erwarteter Gewinn an Winrate gegenüber dem Standard (0..1), sonst 0
     * @param winRate   gedämpfte Winrate der empfohlenen Wahl in diesem Matchup
     * @param games     Spiele der empfohlenen Wahl in diesem Matchup
     */
    public record Choice<K>(K standard, K best, double gain, double winRate, int games) {
    }

    /**
     * @param page         Runenseite zum empfohlenen Keystone
     * @param assembled    ob {@code page} aus den meistgespielten Einzelrunen zusammengesetzt ist ({@link #assemble})
     * @param standardPage übliche Runenseite gegen alle Gegner (zum üblichen Keystone), leer ohne passende Seite
     */
    public record Advice(Optional<Choice<Integer>> keystone, Optional<RunePage> page, boolean assembled,
                         Optional<RunePage> standardPage, Optional<Choice<String>> skills,
                         Optional<Choice<String>> starters) {
    }

    private LaneAdvice() {
    }

    /**
     * @param general  Seite des Champions gegen alle Gegner
     * @param matchup  Seite nur gegen diesen Gegner
     * @param runeInfo Rune zu einer ID (Baum und Reihe)
     */
    public static Advice of(LolalyticsBuild general, LolalyticsBuild matchup, IntFunction<Optional<Rune>> runeInfo) {
        IntPredicate keystone = id -> runeInfo.apply(id).map(Rune::isKeystone).orElse(false);
        Optional<Choice<Integer>> runes = choose(general, matchup, keystones(general, keystone), keystones(matchup, keystone),
                Integer::valueOf);
        Optional<RunePage> given = runes.flatMap(choice -> page(matchup, choice.best()).or(() -> page(general, choice.best())));
        Optional<RunePage> page = given.or(() -> runes.flatMap(choice -> assemble(general, choice.best(), runeInfo)));
        return new Advice(runes, page, given.isEmpty() && page.isPresent(),
                runes.flatMap(choice -> page(general, choice.standard())),
                choose(general, matchup, general.skills().orders(), matchup.skills().orders(), Function.identity()),
                choose(general, matchup, general.starters(), matchup.starters(), Function.identity()));
    }

    private static List<Entry> keystones(LolalyticsBuild build, IntPredicate keystone) {
        return build.runes().primary().entrySet().stream().filter(e -> keystone.test(e.getKey())).map(Map.Entry::getValue).toList();
    }

    private static Optional<RunePage> page(LolalyticsBuild build, int keystone) {
        return build.runes().pages().stream()
                .filter(p -> !p.primary().isEmpty() && p.primary().get(0) == keystone)
                .min(Comparator.comparing(p -> !p.mostPlayed()));
    }

    /**
     * Seite zu einem Keystone, den keine der beiden gelieferten Seiten hat (Lolalytics nennt nur die meistgespielte und die
     * erfolgreichste): je Reihe seines Baums die meistgespielte Rune, dazu die beiden meistgespielten Reihen des häufigsten
     * anderen Baums. Nach den Zahlen gegen alle Gegner, im einzelnen Matchup sind es zu wenige Spiele. Der Zweitbaum
     * stammt von Spielern aller Keystones und ist deshalb nur eine Näherung.
     */
    private static Optional<RunePage> assemble(LolalyticsBuild general, int keystone, IntFunction<Optional<Rune>> runeInfo) {
        int tree = runeInfo.apply(keystone).map(Rune::treeId).orElse(-1);
        List<Integer> primary = new ArrayList<>(List.of(keystone));
        mostPlayedPerRow(general.runes().primary(), tree, runeInfo).entrySet().stream()
                .sorted(Map.Entry.comparingByKey()).forEach(row -> primary.add(Integer.valueOf(row.getValue().key())));

        Map<Integer, Integer> trees = new HashMap<>();
        general.runes().secondary().forEach((id, entry) -> runeInfo.apply(id).filter(r -> r.treeId() != tree)
                .ifPresent(r -> trees.merge(r.treeId(), entry.games(), Integer::sum)));
        List<Integer> sub = trees.entrySet().stream().max(Map.Entry.comparingByValue())
                .map(best -> mostPlayedPerRow(general.runes().secondary(), best.getKey(), runeInfo).values().stream()
                        .sorted(Comparator.comparingInt(Entry::games).reversed()).limit(2).map(e -> Integer.valueOf(e.key())).toList())
                .orElse(List.of());
        if (primary.size() < 4 || sub.size() < 2) {
            return Optional.empty();
        }
        Entry entry = general.runes().primary().get(keystone);
        List<Integer> shards = general.runes().pages().stream().findFirst().map(RunePage::shards).orElse(List.of());
        return Optional.of(new RunePage(primary, sub, shards, entry.winRate(), entry.games(), false));
    }

    /** Reihe (1–3) → meistgespielte Rune des Baums in dieser Reihe. */
    private static Map<Integer, Entry> mostPlayedPerRow(Map<Integer, Entry> stats, int tree, IntFunction<Optional<Rune>> runeInfo) {
        Map<Integer, Entry> rows = new HashMap<>();
        stats.forEach((id, entry) -> runeInfo.apply(id).filter(r -> r.treeId() == tree && !r.isKeystone() && entry.games() > 0)
                .ifPresent(r -> rows.merge(r.slot(), entry, (a, b) -> a.games() >= b.games() ? a : b)));
        return rows;
    }

    private static <K> Optional<Choice<K>> choose(LolalyticsBuild general, LolalyticsBuild matchup, Collection<Entry> usual,
                                                  Collection<Entry> here, Function<String, K> key) {
        Optional<Entry> standard = usual.stream().max(Comparator.comparingInt(Entry::games));
        if (standard.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Entry> inMatchup = new HashMap<>();
        here.forEach(e -> inMatchup.put(e.key(), e));
        String standardKey = standard.get().key();
        double standardRate = expected(general, matchup, standard.get(), inMatchup.get(standardKey));
        Choice<K> best = new Choice<>(key.apply(standardKey), key.apply(standardKey), 0, standardRate,
                games(inMatchup.get(standardKey)));
        for (Entry option : usual) {
            Entry entry = inMatchup.get(option.key());
            if (entry == null || entry.games() < MIN_GAMES || entry.pickRate() < MIN_PICK_RATE) {
                continue;
            }
            double rate = expected(general, matchup, option, entry);
            if (rate - standardRate >= MIN_GAIN && rate > best.winRate()) {
                best = new Choice<>(best.standard(), key.apply(option.key()), rate - standardRate, rate, entry.games());
            }
        }
        return Optional.of(best);
    }

    /** Winrate im Matchup, mit {@link #PRIOR_GAMES} zur Erwartung ohne Besonderheit gezogen. */
    private static double expected(LolalyticsBuild general, LolalyticsBuild matchup, Entry usual, Entry here) {
        double prior = matchup.winRate() + Shrinkage.shrink(usual.winRate() - general.winRate(), usual.games(), PRIOR_GAMES);
        return here == null ? prior : (here.winRate() * here.games() + prior * PRIOR_GAMES) / (here.games() + PRIOR_GAMES);
    }

    private static int games(Entry entry) {
        return entry == null ? 0 : entry.games();
    }
}
