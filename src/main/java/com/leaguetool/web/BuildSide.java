package com.leaguetool.web;

import com.leaguetool.calc.AdaptiveType;
import com.leaguetool.calc.Aphelios;
import com.leaguetool.calc.AttackHits;
import com.leaguetool.calc.AttackStyle;
import com.leaguetool.calc.BaseStat;
import com.leaguetool.calc.BuildCalculator;
import com.leaguetool.calc.ChampionBuildCalculator;
import com.leaguetool.calc.ChampionHits;
import com.leaguetool.calc.ChampionPassives;
import com.leaguetool.calc.ChampionSupport;
import com.leaguetool.calc.Companions;
import com.leaguetool.calc.Fight;
import com.leaguetool.calc.FinalStats;
import com.leaguetool.calc.InnatePassives;
import com.leaguetool.calc.ItemEffects;
import com.leaguetool.calc.ItemNotes;
import com.leaguetool.calc.ItemStacks;
import com.leaguetool.calc.Kayn;
import com.leaguetool.calc.Objectives;
import com.leaguetool.calc.RuneNotes;
import com.leaguetool.calc.RunePage;
import com.leaguetool.calc.RuneProcs;
import com.leaguetool.calc.StatBlock;
import com.leaguetool.calc.StatCalculator;
import com.leaguetool.calc.SummonerEffects;
import com.leaguetool.calc.SupportEffects;
import com.leaguetool.calc.Target;
import com.leaguetool.data.wiki.WikiAbility;
import com.leaguetool.data.wiki.WikiChampionData;
import com.leaguetool.model.AbilitySlot;
import com.leaguetool.model.BaseStats;
import com.leaguetool.model.Champion;
import com.leaguetool.model.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Ein Setup: Champion mit Items, Runen und Reglerständen. Ergibt auf jedem Level und gegen jedes Ziel dieselben Werte,
 * für „Werte je Level“ und für beide Seiten des Simulators.
 */
final class BuildSide {

    /** Regler für Gnar und Smolder. */
    static final String MEGA = "MEGA";
    static final String DRAGON_STACKS = "DP";

    /** Was der Nutzer eingestellt hat. */
    record Setup(List<Item> items, List<Integer> runes, List<Integer> shards, Map<Integer, Integer> stacks,
                 Map<String, Integer> passives, int championStacks, List<String> spells, Objectives objectives,
                 StatBlock extra) {
    }

    /** Daten des Champions aus Data Dragon und Wiki; {@code wiki} und {@code mega} können {@code null} sein. */
    record Source(Champion champion, List<WikiAbility> abilities, WikiChampionData wiki, WikiChampionData mega,
                  Map<String, String> pages) {
    }

    /**
     * Alles auf einem Level gegen ein Ziel.
     *
     * @param hits  Treffer für die Kampf-Rechnung
     * @param casts Fähigkeiten mit Schaden am Ziel
     */
    record State(FinalStats stats, AttackStyle style, List<RuneProcs.Proc> procs, List<AttackHits.Hit> championRows,
                 List<SupportEffects.Support> support, List<AttackHits.Hit> hits, List<Fight.Cast> casts,
                 ChampionSupport.Result own, Companions.Result companions, List<String> unreadHits, RunePage runes,
                 Target target) {
    }

    final Setup setup;
    final Champion champion;
    final List<WikiAbility> abilities;
    final BaseStats base;
    final AdaptiveType adaptiveType;
    private final boolean mega;
    private final double asRatio;
    private final Map<String, String> pages;
    private final List<Double> passiveLevels;

    BuildSide(Source source, Setup setup, AdaptiveType adaptiveType, double asRatio) {
        this.setup = setup;
        this.champion = source.champion();
        this.abilities = source.abilities();
        this.mega = isMega(champion, setup.passives());
        this.base = BaseStat.merged(champion.stats(), mega ? source.mega() : source.wiki());
        this.adaptiveType = adaptiveType;
        this.asRatio = asRatio;
        this.pages = source.pages();
        this.passiveLevels = abilities.stream().filter(a -> a.slot() == AbilitySlot.P)
                .flatMap(a -> a.levelTables().stream()).findFirst().orElse(List.of());
    }

    static boolean isMega(Champion champion, Map<String, Integer> passives) {
        return champion.id().equals("Gnar") && passives.getOrDefault(MEGA, 0) > 0;
    }

    boolean usesMana() {
        return ChampionBuildCalculator.usesMana(base);
    }

    /** Stapel, die Fähigkeiten verstärken; manche Champions führen sie bei den Passiven. */
    int championStacks() {
        return InnatePassives.hasStacks(champion.id())
                ? setup.passives().getOrDefault(InnatePassives.STACKS, 0) : setup.championStacks();
    }

    /** Runenseite mit diesen Stapeln. */
    RunePage runes(Map<Integer, Integer> stacks) {
        return RunePage.of(setup.runes(), setup.shards(), stacks, setup.items());
    }

    /** Champion ohne Items, Runen und Regler: nur die Grundwerte dieses Levels. */
    FinalStats baseStats(int level) {
        return ChampionBuildCalculator.compute(base, level, StatBlock.EMPTY, asRatio, adaptiveType, usesMana());
    }

    FinalStats stats(int level) {
        return stats(level, setup.stacks());
    }

    /** @param stacks Stapel je Runen- oder Item-ID, im Kampf höher als eingestellt */
    FinalStats stats(int level, Map<Integer, Integer> stacks) {
        int scaling = StatCalculator.clampLevel(level); // Effekte enden bei 18
        List<Item> build = setup.items();
        Map<String, Integer> passives = setup.passives();
        StatBlock bonus = BuildCalculator.totals(build).stats().plus(ItemStacks.stats(build, stacks))
                .plus(setup.objectives().stats())
                .plus(ChampionPassives.stats(champion.id(), abilities, passives.getOrDefault("R", 0)))
                .plus(runes(stacks).at(scaling))
                .plus(InnatePassives.of(champion.id(), abilities, passives, scaling).stats())
                .plus(ItemEffects.stats(build, stacks, scaling, base.attackRange()))
                .plus(setup.extra());
        return ChampionBuildCalculator.compute(base, level, bonus, asRatio, adaptiveType, usesMana());
    }

    /**
     * @param ranks Ränge Q, W, E, R
     * @param fight {@code true} rechnet auch Treffer und Fähigkeiten für den Kampf
     */
    State at(int level, Map<Integer, Integer> stacks, int[] ranks, Target target, boolean fight) {
        List<Item> build = setup.items();
        Map<String, Integer> passives = setup.passives();
        FinalStats f = stats(level, stacks);
        int scaling = f.level();
        RunePage runes = runes(stacks);
        boolean aphelios = champion.id().equals("Aphelios");
        int weapon = aphelios ? Aphelios.weapon(passives.getOrDefault(Aphelios.KEY, 1)) : 0;
        ChampionHits.Result championHits = ChampionHits.of(champion.id(), abilities, f, target);
        List<RuneProcs.Proc> procs = RuneProcs.of(runes, f, scaling);
        AttackStyle style = AttackStyle.of(champion.id(), abilities, f, target);
        if (aphelios) {
            style = Aphelios.style(weapon, passives.getOrDefault(Aphelios.CHAKRAMS, 0), abilities, f, target, style);
        }
        List<AttackHits.Hit> championRows = new ArrayList<>(style.rows());
        List<SupportEffects.Support> support = new ArrayList<>(SupportEffects.of(build, runes, f));
        if (aphelios) {
            support.addAll(Aphelios.healing(weapon, abilities, f, build, style, target));
        }
        // Rhaast ändert Q und R; ohne Kampf-Rechnung zählen nur die Zeilen.
        boolean rhaast = champion.id().equals("Kayn") && passives.getOrDefault(Kayn.KEY, 0) == Kayn.RHAAST;
        if (rhaast) {
            Kayn.Result rows = Kayn.rhaast(abilities, f, build, target, List.of());
            championRows.addAll(rows.rows());
            support.addAll(rows.healing());
        }
        ChampionSupport.Result own = ChampionSupport.of(champion.id(), abilities, f, target);
        support.addAll(own.support());
        Companions.Result companions = Companions.of(champion.id(), pages, f, ranks, passiveLevels,
                passives.getOrDefault(DRAGON_STACKS, 0), target);
        support.addAll(companions.support());
        support.addAll(SummonerEffects.support(setup.spells(), f));
        support.addAll(setup.objectives().support(f));
        List<AttackHits.Hit> extraHits = new ArrayList<>(SummonerEffects.hits(setup.spells(), scaling));
        extraHits.addAll(setup.objectives().hits(f, adaptiveType));
        championRows.addAll(extraHits);
        championRows.addAll(championHits.hits());
        championRows.addAll(companions.hits());

        List<AttackHits.Hit> hits = new ArrayList<>();
        List<Fight.Cast> casts = List.of();
        if (fight) {
            hits.addAll(AttackHits.of(build, f, procs, adaptiveType, target));
            hits.addAll(championHits.hits());
            hits.addAll(extraHits);
            if (aphelios) {
                casts = Aphelios.casts(weapon, abilities, f, target, build, ranks[3]);
            } else {
                casts = withBonus(BuildDto.casts(formAbilities(), f,
                        new BuildDto.Against(target, build, scaling, championStacks()), ranks), companions.bonus(), f, target);
            }
            if (rhaast) {
                casts = Kayn.rhaast(abilities, f, build, target, casts).casts();
            }
        }
        return new State(f, style, procs, championRows, support, hits, casts, own, companions, championHits.unread(),
                runes, target);
    }

    /** Zeilen „Werte mit Build“ zu einem Stand; {@code seconds} &gt; 0 hängt die Kampf-Zeilen an. */
    List<Map<String, Object>> rows(State s, double seconds) {
        List<Item> build = setup.items();
        List<Map<String, Object>> rows = new ArrayList<>(BuildDto.finalRows(s.stats(), champion.resource(), usesMana()));
        rows.addAll(effectRows(s));
        if (seconds > 0) {
            rows.addAll(BuildDto.fightRows(Fight.of(seconds, s.stats(), build, s.hits(), s.casts(), s.style(), s.target()),
                    s.target() != null));
        }
        return rows;
    }

    /** Schaden je Treffer, Heilung und Schilde und weitere Effekte. */
    List<Map<String, Object>> effectRows(State s) {
        List<Item> build = setup.items();
        FinalStats f = s.stats();
        List<Map<String, Object>> rows = new ArrayList<>(BuildDto.hitRows(s.procs(), f, adaptiveType,
                new BuildDto.Against(s.target(), build, 1, 0), s.championRows(), s.support()));
        RuneNotes.of(s.runes(), f, f.level(), build, usesMana()).forEach(note -> rows.add(BuildDto.noteRow(note)));
        setup.objectives().notes().forEach(note -> rows.add(BuildDto.noteRow(note)));
        ItemNotes.of(build, f).forEach(note -> rows.add(BuildDto.noteRow(note)));
        s.own().notes().forEach(note -> rows.add(BuildDto.noteRow(note)));
        s.companions().notes().forEach(note -> rows.add(BuildDto.noteRow(note)));
        return rows;
    }

    /** Gnar kann nur die Fähigkeiten seiner aktuellen Form wirken. */
    List<WikiAbility> formAbilities() {
        if (!champion.id().equals("Gnar")) {
            return abilities;
        }
        List<String> names = mega ? List.of("Boulder Toss", "Wallop", "Crunch", "GNAR!")
                : List.of("Boomerang Throw", "Hyper", "Hop");
        return abilities.stream().filter(a -> names.contains(a.name())).toList();
    }

    private List<Fight.Cast> withBonus(List<Fight.Cast> casts, List<Companions.Bonus> bonus, FinalStats f, Target target) {
        return casts.stream().map(cast -> {
            double extra = bonus.stream().filter(b -> b.ability().equals(cast.name()))
                    .mapToDouble(b -> target == null ? b.raw() : target.dealt(b.raw(), b.type(), f, setup.items())).sum();
            return extra == 0 ? cast
                    : new Fight.Cast(cast.name(), cast.damage() + extra, cast.cooldown(), cast.basic());
        }).toList();
    }
}
