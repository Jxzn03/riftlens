package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiValues;
import com.leaguetool.model.Item;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * Zeitlicher Ablauf eines Kampfs: Das Leben sinkt, Stapel bauen sich auf, Heilung und Schilde wirken. Eine Schätzung:
 * alles trifft, ohne Laufwege, Kontrolleffekte und Ausweichen. Drei Arten: eine feste Abfolge ({@link Mode#COMBO}), eine
 * feste Dauer gegen ein Ziel, das sich nicht wehrt ({@link Mode#TIME}), und beide gegeneinander ({@link Mode#DUEL}).
 */
public final class BattleSim {

    public enum Mode { COMBO, TIME, DUEL }

    /** Autoangriff in einer Abfolge; sonst Q, W, E oder R. */
    public static final String ATTACK = "A";

    /**
     * Fähigkeit auf ihrem Rang.
     *
     * @param damage   Schaden am Ziel; 0 = ohne Schaden (zählt nur in der Abfolge)
     * @param cooldown Abklingzeit mit Haste; 0 = nur einmal
     * @param castTime Sekunden, in denen nichts anderes geht
     * @param mana     Manakosten; 0 = keine oder andere Ressource
     */
    public record Skill(String slot, String name, double damage, Target.Damage type, double cooldown, double castTime,
                        double mana) {
    }

    /** Werte eines Kämpfers bei einem Stand der Stapel und einem Leben des Ziels. */
    public record Snapshot(FinalStats stats, AttackStyle style, List<AttackHits.Hit> hits, List<Skill> skills,
                           double conquerorHeal, Target target) {
    }

    /** Rechnet einen Kämpfer neu, sobald sich Stapel oder Leben des Ziels geändert haben. */
    @FunctionalInterface
    public interface Fighter {
        Snapshot at(Map<Integer, Integer> stacks, int targetPercent);
    }

    /** Schild oder Heilung, die einmal bei wenig Leben auslöst. */
    public record Rescue(String label, double value, boolean shield, boolean magicOnly) {
    }

    /**
     * Was ein Kämpfer aushält und dem Gegner nimmt.
     *
     * @param startPercent    Leben zu Beginn in Prozent
     * @param regenPer5       Lebensregeneration in 5 s
     * @param enemySlow       weniger Angriffstempo des Gegners in Prozent (Frozen Heart)
     * @param critReduction   weniger Krit-Schaden in Prozent (Randuin's)
     * @param plating         Bone Plating: weniger Schaden je Treffer, {@code platingHits} Treffer lang
     * @param wounds          weniger Heilung des Gegners in Prozent (Grievous Wounds)
     */
    public record Body(double maxHealth, double startPercent, double regenPer5, double maxMana, double manaRegenPer5,
                       double enemySlow, double critReduction, double plating, int platingHits, double wounds,
                       List<Rescue> lifelines, List<Rescue> spells) {

        public static Body dummy(double maxHealth, double startPercent) {
            return new Body(maxHealth, startPercent, 0, 0, 0, 0, 0, 0, 0, 0, List.of(), List.of());
        }
    }

    /**
     * @param fighter {@code null} = Dummy, der nur einsteckt
     * @param fixed   selbst eingestellte Runen und Items nach Leben: ihr Stand bleibt im Kampf, wie er ist
     */
    public record Side(Fighter fighter, Body body, List<Item> build, List<Integer> runes, Map<Integer, Integer> stacks,
                       Set<Integer> fixed) {

        public Side(Fighter fighter, Body body, List<Item> build, List<Integer> runes, Map<Integer, Integer> stacks) {
            this(fighter, body, build, runes, stacks, Set.of());
        }
    }

    /** @param seconds Dauer, beim Duell die Obergrenze */
    public record Plan(Mode mode, double seconds, List<String> combo, boolean enemyFirst) {
    }

    /** @param damage Schaden der Aktion samt ausgelöster Effekte; {@code side} 0 = ich, 1 = Gegner */
    public record Event(double time, int side, String action, double damage, double targetHealth) {
    }

    public record Point(double time, double mine, double enemy) {
    }

    /** @param killTime Zeitpunkt, zu dem der Gegner tot ist; {@code null} = überlebt */
    public record Outcome(double damage, Map<String, Double> sources, double healed, double shielded, double healthLeft,
                          Double killTime, int attacks, int casts, double manaUsed, Double manaOut,
                          Map<Integer, Integer> stacks) {
    }

    public record Result(double duration, Outcome mine, Outcome enemy, List<Event> events, List<Point> points) {
    }

    /** Zauberzeit, wenn das Wiki keine Zahl nennt. */
    public static final double DEFAULT_CAST = 0.25;
    /** Vorsprung dessen, der das Duell beginnt. */
    static final double FIRST_STRIKE = 0.5;
    /** Lifeline und Beschwörerzauber lösen unter diesem Anteil des Lebens aus. */
    private static final double LOW_HEALTH = 0.3;
    private static final double MAX_SECONDS = 60;
    private static final int MAX_EVENTS = 400;
    private static final double SPELLBLADE_COOLDOWN = 1.5;
    private static final double EPS = 1e-9;

    private static final int NAVORI = 6675;
    private static final int CLEAVER = 3071;
    private static final int COUP_DE_GRACE = 8014;
    private static final int CUT_DOWN = 8017;
    private static final int LAST_STAND = 8299;
    private static final int BLOODMAIL = 2501;

    /** Stapel, die im Kampf von selbst wachsen: je Angriff (Nah-/Fernkampf) und je Fähigkeit mit Schaden. */
    private record Ramp(int key, int melee, int ranged, int skill, boolean physical) {
    }

    private static final List<Ramp> RAMPS = List.of(
            new Ramp(RuneProcs.CONQUEROR, 2, 1, 2, false),
            new Ramp(RuneProcs.LETHAL_TEMPO, 1, 1, 0, false),
            new Ramp(CLEAVER, 1, 1, 1, true),
            new Ramp(3124, 1, 1, 0, false), // Guinsoo's Rageblade
            new Ramp(3161, 0, 0, 1, false)); // Spear of Shojin

    private final Plan plan;
    private final Actor[] actors;
    private final List<Event> events = new ArrayList<>();
    private final List<Point> points = new ArrayList<>();
    /** Beide kämpfen; nur dann endet der Ablauf mit dem ersten Tod. */
    private final boolean duel;
    private double now;

    private BattleSim(Side mine, Side enemy, Plan plan) {
        this.plan = plan;
        this.duel = plan.mode() == Mode.DUEL && enemy.fighter() != null;
        this.actors = new Actor[] {new Actor(0, mine), new Actor(1, enemy)};
    }

    public static Result run(Side mine, Side enemy, Plan plan) {
        return new BattleSim(mine, enemy, plan).run();
    }

    /**
     * Stand der Runen und Items, die am Leben hängen: Coup de Grace und Cut Down am Leben des Ziels, Last Stand und
     * Overlord's Bloodmail am eigenen fehlenden Leben (in Stufen von 5 %).
     */
    public static Map<Integer, Integer> healthStacks(double ownPercent, double targetPercent) {
        int missing = (int) Math.round((100 - ownPercent) / 5) * 5;
        return Map.of(COUP_DE_GRACE, targetPercent < 40 ? 1 : 0, CUT_DOWN, targetPercent > 60 ? 1 : 0, LAST_STAND, missing,
                BLOODMAIL, missing);
    }

    private Result run() {
        Actor me = actors[0];
        Actor enemy = actors[1];
        if (duel) {
            (plan.enemyFirst() ? me : enemy).freeAt = FIRST_STRIKE;
        }
        double limit = Math.max(1, Math.min(MAX_SECONDS, plan.seconds()));
        point();
        if (plan.mode() == Mode.COMBO) {
            for (String step : plan.combo()) {
                if (over()) {
                    break;
                }
                Skill skill = step.equals(ATTACK) ? null : me.skill(step);
                if (!step.equals(ATTACK) && skill == null) {
                    continue; // noch nicht gelernt
                }
                double at = Math.max(me.freeAt, skill == null ? me.nextAttack : me.ready.getOrDefault(step, 0.0));
                if (at > MAX_SECONDS) {
                    break;
                }
                advance(at);
                if (over()) {
                    break;
                }
                if (skill == null) {
                    attack(me);
                } else {
                    cast(me, skill);
                }
            }
        } else {
            while (true) {
                double mine = me.nextAction();
                double theirs = duel ? enemy.nextAction() : Double.POSITIVE_INFINITY;
                // Gleichzeitig: wer das Duell beginnt, trifft zuerst.
                boolean mineFirst = Math.abs(mine - theirs) < EPS ? !plan.enemyFirst() : mine < theirs;
                double at = Math.min(mine, theirs);
                if (at > limit + EPS) {
                    break;
                }
                advance(at);
                if (over()) {
                    break;
                }
                (mineFirst ? me : enemy).act();
                if (over()) {
                    break;
                }
            }
            if (!over()) {
                advance(limit);
            }
        }
        point();
        return new Result(now, me.outcome(enemy), enemy.outcome(me), List.copyOf(events), List.copyOf(points));
    }

    private boolean over() {
        return actors[0].health <= 0 || actors[1].health <= 0;
    }

    /** Lässt die Zeit bis {@code time} laufen: Regeneration und Schaden je Sekunde. */
    private void advance(double time) {
        while (now < time - EPS) {
            double tick = Math.min(actors[0].nextTick, actors[1].nextTick);
            double next = Math.min(time, tick);
            for (Actor a : actors) {
                a.regenerate(next - now);
            }
            now = next;
            for (Actor a : actors) {
                if (a.nextTick <= now + EPS) {
                    a.nextTick = now + 1;
                    a.perSecond();
                }
            }
            if (over()) {
                return;
            }
        }
    }

    private void point() {
        Point p = new Point(now, Math.max(0, actors[0].health), Math.max(0, actors[1].health));
        if (points.isEmpty() || !points.get(points.size() - 1).equals(p)) {
            points.add(p);
        }
    }

    private void log(Actor actor, String action, double before) {
        if (events.size() < MAX_EVENTS) {
            events.add(new Event(now, actor.index, action, actor.damage - before, Math.max(0, actor.foe().health)));
        }
        point();
    }

    private void attack(Actor a) {
        double before = a.damage;
        Snapshot s = a.snapshot();
        FinalStats f = s.stats();
        a.attacks++;
        double factor = s.style().critFactor();
        double reduction = a.foe().side.body().critReduction();
        if (reduction > 0 && factor > 1) {
            double chance = Math.min(1, f.critChance() / 100);
            factor -= (factor - 1 + chance) * reduction / 100;
        }
        double raw = s.style().physical() * factor;
        double dealt = a.dealt(s, raw, Target.Damage.PHYSICAL);
        a.hit("Angriffe", dealt, Target.Damage.PHYSICAL, true);
        if (s.style().magic() > 0) {
            a.hit("Angriffe", a.dealt(s, s.style().magic(), Target.Damage.MAGIC), Target.Damage.MAGIC, true);
        }
        a.effects(s, true);
        a.ramp(true, true, ChampionBuildCalculator.isMelee(f.attackRange()));
        double speed = Math.max(0.2, f.attackSpeed() * (1 - a.foe().side.body().enemySlow() / 100));
        a.nextAttack = now + 1 / speed;
        if (a.side.build().stream().anyMatch(i -> i.id() == NAVORI)) {
            for (String slot : List.of("Q", "W", "E")) {
                a.ready.computeIfPresent(slot, (k, at) -> at > now ? now + (at - now) * 0.85 : at);
            }
        }
        log(a, "Angriff", before);
    }

    private void cast(Actor a, Skill skill) {
        double before = a.damage;
        a.casts++;
        a.spend(skill.mana());
        a.spellblade = true;
        if (skill.damage() > 0) {
            a.hit(skill.slot() + " – " + skill.name(), skill.damage(), skill.type(), false);
            a.effects(a.snapshot(), false);
            a.ramp(false, skill.type() == Target.Damage.PHYSICAL, false);
        }
        a.ready.put(skill.slot(), skill.cooldown() > 0 ? now + skill.cooldown()
                : plan.mode() == Mode.COMBO ? now : Double.POSITIVE_INFINITY);
        a.freeAt = now + skill.castTime();
        a.nextAttack = Math.max(a.nextAttack, a.freeAt);
        log(a, skill.slot(), before);
    }

    private final class Actor {
        final int index;
        final Side side;
        final Map<Integer, Integer> stacks;
        final Map<String, Snapshot> known = new HashMap<>();
        final Map<String, Double> ready = new HashMap<>();
        final Map<String, Double> effectReady = new HashMap<>();
        final Map<String, Double> sources = new LinkedHashMap<>();
        final List<Rescue> lifelines;
        final List<Rescue> spells;
        double health;
        double shield;
        double nextAttack;
        double freeAt;
        double nextTick = 1;
        double spellbladeReady;
        boolean spellblade;
        double firstDamage = -1;
        int platingLeft;
        boolean platingUsed;
        int burst;
        int attacks;
        int casts;
        double damage;
        double healed;
        double shielded;
        double manaUsed;
        Double manaOut;
        Double diedAt;

        Actor(int index, Side side) {
            this.index = index;
            this.side = side;
            this.stacks = new HashMap<>(side.stacks());
            this.health = side.body().maxHealth() * side.body().startPercent() / 100;
            this.lifelines = new ArrayList<>(side.body().lifelines());
            this.spells = new ArrayList<>(side.body().spells());
        }

        Actor foe() {
            return actors[1 - index];
        }

        /** Werte jetzt; das Leben des Ziels in Stufen von 5 %, damit sich Stände wiederholen. */
        Snapshot snapshot() {
            double share = Math.max(0, foe().health) / foe().side.body().maxHealth() * 100;
            int percent = Math.max(5, Math.min(100, (int) Math.ceil(share / 5 - EPS) * 5));
            Map<Integer, Integer> current = new HashMap<>(stacks);
            healthStacks(Math.max(0, health) / side.body().maxHealth() * 100, share).forEach((key, value) -> {
                if (owns(key) && !side.fixed().contains(key)) {
                    current.put(key, value);
                }
            });
            return known.computeIfAbsent(percent + "|" + current, k -> side.fighter().at(current, percent));
        }

        Skill skill(String slot) {
            return snapshot().skills().stream().filter(s -> s.slot().equals(slot)).findFirst().orElse(null);
        }

        double nextAction() {
            double next = nextAttack;
            for (Skill s : snapshot().skills()) {
                if (s.damage() > 0) {
                    next = Math.min(next, ready.getOrDefault(s.slot(), 0.0));
                }
            }
            return Math.max(next, Math.max(freeAt, now));
        }

        /** Bereite Fähigkeit mit dem höchsten Schaden, sonst ein Angriff. */
        void act() {
            Skill best = snapshot().skills().stream()
                    .filter(s -> s.damage() > 0 && ready.getOrDefault(s.slot(), 0.0) <= now + EPS)
                    .max(Comparator.comparingDouble(Skill::damage)).orElse(null);
            if (best != null) {
                cast(this, best);
            } else {
                attack(this);
            }
        }

        double dealt(Snapshot s, double raw, Target.Damage type) {
            return s.target().dealt(raw, type, s.stats(), side.build());
        }

        void spend(double mana) {
            manaUsed += mana;
            double pool = side.body().maxMana() + side.body().manaRegenPer5() * now / 5;
            if (manaOut == null && mana > 0 && manaUsed > pool + EPS) {
                manaOut = now;
            }
        }

        /** Treffer aus Items, Runen und Passiven, die ein Angriff oder eine Fähigkeit auslöst. */
        void effects(Snapshot s, boolean attack) {
            for (AttackHits.Hit hit : s.hits()) {
                String label = hit.label();
                if (Fight.inAutos(label) || label.contains("je Sekunde") || label.contains("Nebenziele")) {
                    continue;
                }
                double times = triggers(hit, s, attack);
                if (times > 0) {
                    hit(source(label), times * dealt(s, hit.raw(), hit.type()), hit.type(), attack);
                }
            }
        }

        private double triggers(AttackHits.Hit hit, Snapshot s, boolean attack) {
            String label = hit.label();
            Matcher nth = Fight.NTH.matcher(label);
            if (nth.find()) {
                return attack && attacks % Integer.parseInt(nth.group(1)) == 0 ? 1 : 0;
            }
            if (label.startsWith("Hail of Blades")) {
                if (attack && burst == 0 && charge(label, hit.cooldown())) {
                    burst = 3;
                }
                return attack && burst > 0 && burst-- > 0 ? 1 : 0;
            }
            if (label.startsWith("Spellblade")) {
                if (!attack || !spellblade || now < spellbladeReady - EPS) {
                    return 0;
                }
                spellblade = false;
                spellbladeReady = now + SPELLBLADE_COOLDOWN;
                return 1;
            }
            if (label.contains("je Angriff")) {
                return attack ? 1 : 0;
            }
            if (label.contains("je Fähigkeit")) {
                return attack ? 0 : 1;
            }
            double cooldown = hit.cooldown();
            Matcher over = Fight.OVER.matcher(label);
            if (cooldown <= 0 && over.find()) {
                cooldown = Integer.parseInt(over.group(1));
            }
            int colon = label.indexOf(": ");
            if (cooldown <= 0 && colon > 0 && !side.build().isEmpty()) {
                cooldown = WikiValues.itemCooldown(label.substring(0, colon))
                        / (1 + s.stats().bonus().get(StatType.ITEM_HASTE) / 100);
            }
            return charge(label, cooldown) ? 1 : 0;
        }

        /** Löst aus, wenn die Abklingzeit um ist; ohne Abklingzeit nur einmal. */
        private boolean charge(String label, double cooldown) {
            if (now < effectReady.getOrDefault(label, 0.0) - EPS) {
                return false;
            }
            effectReady.put(label, cooldown > 0 ? now + cooldown : Double.POSITIVE_INFINITY);
            return true;
        }

        /** Schaden je Sekunde, sobald der Kampf läuft. */
        void perSecond() {
            if (side.fighter() == null || firstDamage < 0 || health <= 0) {
                return;
            }
            double before = damage;
            Snapshot s = snapshot();
            for (AttackHits.Hit hit : s.hits()) {
                if (hit.label().contains("je Sekunde")) {
                    hit(source(hit.label()), dealt(s, hit.raw(), hit.type()), hit.type(), false);
                }
            }
            if (damage > before) {
                log(this, "Schaden je Sekunde", before);
            }
        }

        void hit(String source, double amount, Target.Damage type, boolean attack) {
            if (amount <= 0) {
                return;
            }
            if (firstDamage < 0) {
                firstDamage = now;
            }
            Snapshot s = snapshot();
            double shadow = s.stats().bonus().get(StatType.SHADOW_AMP);
            double dealt = foe().take(amount, type);
            damage += dealt;
            sources.merge(source, dealt, Double::sum);
            StatBlock b = s.stats().bonus();
            double percent = b.get(StatType.OMNIVAMP) + s.conquerorHeal()
                    + (attack ? b.get(StatType.LIFE_STEAL) + b.get(StatType.ATTACK_HEAL) : 0);
            heal(dealt * percent / 100 * (1 + b.get(StatType.HEAL_RECEIVED_AMP) / 100));
            // Kayn: in den ersten 3 s kommt ein Anteil des Schadens magisch dazu.
            if (shadow > 0 && now - firstDamage < 3 && !source.equals("Shadow Assassin")) {
                hit("Shadow Assassin", dealt(s, dealt * shadow / 100, Target.Damage.MAGIC), Target.Damage.MAGIC, false);
            }
        }

        /** Nimmt Schaden, nach Bone Plating und Schilden; liefert den Schaden vor Schilden. */
        double take(double amount, Target.Damage type) {
            Body body = side.body();
            if (!platingUsed && body.platingHits() > 0) {
                platingUsed = true;
                platingLeft = body.platingHits();
            } else if (platingLeft > 0) {
                platingLeft--;
                amount = Math.max(0, amount - body.plating());
            }
            if (health - Math.max(0, amount - shield) < body.maxHealth() * LOW_HEALTH && health > 0) {
                rescue(lifelines, type);
                rescue(spells, type);
            }
            double absorbed = Math.min(shield, amount);
            shield -= absorbed;
            health -= amount - absorbed;
            if (health <= 0 && diedAt == null) {
                diedAt = now;
            }
            return amount;
        }

        /** Löst höchstens eine passende Rettung aus; von mehreren Lifelines wirkt nur eine. */
        private void rescue(List<Rescue> from, Target.Damage type) {
            for (Rescue r : from) {
                if (r.magicOnly() && type != Target.Damage.MAGIC) {
                    continue;
                }
                if (r.shield()) {
                    shield += r.value();
                    shielded += r.value();
                } else {
                    heal(r.value());
                }
                if (from == lifelines) {
                    from.clear();
                } else {
                    from.remove(r);
                }
                return;
            }
        }

        void heal(double amount) {
            if (health <= 0 || amount <= 0) {
                return;
            }
            double cut = foe().firstDamage >= 0 ? foe().side.body().wounds() : 0;
            double gained = Math.min(side.body().maxHealth() - health, amount * (1 - cut / 100));
            health += gained;
            healed += gained;
        }

        void regenerate(double seconds) {
            heal(side.body().regenPer5() * seconds / 5);
        }

        void ramp(boolean attack, boolean physical, boolean melee) {
            for (Ramp r : RAMPS) {
                int gain = attack ? melee ? r.melee() : r.ranged() : r.skill();
                if (owns(r.key()) && gain > 0 && (physical || !r.physical())) {
                    stacks.merge(r.key(), gain, (a, b) -> Math.min(a + b, limit(r.key())));
                }
            }
        }

        private boolean owns(int key) {
            return side.runes().contains(key) || side.build().stream().anyMatch(i -> i.id() == key);
        }

        private int limit(int key) {
            return key == RuneProcs.CONQUEROR || key == RuneProcs.LETHAL_TEMPO ? (int) RuneEffects.params(key)[2]
                    : key == CLEAVER ? (int) WikiValues.get(WikiValues.Value.CLEAVER_STACKS) : 4;
        }

        Outcome outcome(Actor foe) {
            Map<Integer, Integer> grown = new HashMap<>(stacks);
            grown.keySet().removeIf(k -> RAMPS.stream().noneMatch(r -> r.key() == k));
            return new Outcome(damage, sources, healed, shielded, Math.max(0, health), foe.diedAt, attacks, casts,
                    manaUsed, manaOut, grown);
        }
    }

    /** Name der Quelle ohne den Zusatz zur Auslösung („Wit's End: je Angriff“ → „Wit's End“). */
    private static String source(String label) {
        int colon = label.indexOf(": ");
        String name = colon > 0 && !label.startsWith("Passive") ? label.substring(0, colon) : label;
        return name.replace(", zusätzlich", "").replaceFirst(" je Angriff$| je Sekunde$", "");
    }
}
