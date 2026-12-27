package com.leaguetool.summoner;

import com.leaguetool.model.Role;
import com.leaguetool.stats.ChampionScaling;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Geschätzte Siegchance im Verlauf eines Spiels 5 gegen 5 auf Summoner's Rift, nur für die Anzeige der Timeline (kein
 * Einfluss auf die {@link MatchRating Wertung}). Logistisches Modell aus Gold, Erfahrung, Objectives und der Zeit, die
 * tote Spieler noch fehlen, gemessen an 148.519 Ranked-Spielen (Emerald bis Challenger, EUW, NA, KR, VN), dazu das Gold von Top
 * und Support, der reichste Spieler und das {@link ChampionScaling Scaling} beider Teams: Steht es gleich, hat das Team mit den
 * später stärkeren Champions die besseren Chancen. Die Drachenseele steckt im Wert des vierten
 * Drachen: Ein Zuschlag dafür änderte in der Messung nichts. Ohne die toten Spieler käme ein später Kill
 * viel zu billig weg: Er bringt kaum Gold, öffnet aber den Weg zu Baron, Türmen und Inhibitoren.
 *
 * <p>Alle Werte in Promille aus Sicht des blauen Teams.
 */
final class MatchChances {

    /** Kills mit höchstens so viel Abstand gehören zum selben Kampf. */
    private static final int FIGHT_GAP = 15;
    /** Ein Kampf aus Kills dauert vom ersten bis zum letzten Kill höchstens so lange; längere Ketten werden getrennt. */
    private static final int FIGHT_SPAN = 30;
    /** So lange nach dem letzten Kill zählt der Verlauf noch zum Kampf, höchstens bis zum nächsten. */
    private static final int AFTERMATH = 60;
    /** Ein Turm oder Inhibitor gehört nur zu Kills höchstens so lange davor; ein Kill eine Minute vorher hatte mit dem Fall nichts zu tun. */
    private static final int BUILDING_GAP = 20;
    /** Ein Monster (Drache, Baron, Herald, Grubs) gehört zu Kills höchstens so lange davor oder danach. */
    private static final int MONSTER_GAP = 40;
    /** Kills weiter auseinander (Kartenpunkte) gehören nicht zum selben Kampf. Gemessen an 2.544 Spielen: Bis 3.000 teilen 81 % und mehr der Kill-Paare (höchstens 20 s) einen Beteiligten, bei 4.500 nur noch die Hälfte. */
    private static final int FIGHT_RADIUS = 3000;
    /** Objectives und Kills drumherum: Der Kampf um Baron oder Drachen und die Türme ringsum liegen weiter auseinander als ein Lane-Kampf. */
    private static final int OBJECTIVE_RADIUS = 4000;

    /**
     * Gewichte der Merkmale, jeweils Wert und Zuwachs bis Minute 30 ({@code Z}, ab Minute 45 gleich) und ab Minute 25 ({@code Late}).
     * Gemessen am 24.12.2026 an 148.519 Ranked-Spielen, geprüft an 13.032 ungesehenen (Log-Verlust 0,4679 → 0,4666).
     * Gold von Top und Support zählt weniger als das der übrigen, der reichste Spieler mehr; ein Vorsprung an Gold zählt nach
     * Minute 25 immer weniger, Inhibitoren und Baron dafür mehr.
     * {@code scaling}: Gewicht der Prozentpunkte, die die Picks in den nächsten 25 Minuten noch beitragen.
     * {@code bend}: Mehrere Vorteile zusammen zählen etwas mehr als ihre Summe.
     */
    private record Weights(double gold, double goldZ, double goldLate, double xp, double xpZ, double towers, double towersZ,
                           double inhibitors, double inhibitorsLate, double dragons, double baron, double baronLate, double elder,
                           double missing, double scaling, double scalingZ, double top, double support, double richest, double bend) {
    }

    private static final Weights WITH_ROLES = new Weights(0.36, 0.87, -1.93, 0.33, -0.05, -0.026, 0.087, 0.22, 0.36, 0.25,
            0.11, 0.54, 0.44, 0.42, 0.0215, -0.0101, -0.13, -0.40, 0.22, 0.062);
    /** Ohne vollständige Rollen (dann auch ohne Scaling): dieselbe Messung ohne Rollen-Gold und reichsten Spieler. */
    private static final Weights WITHOUT_ROLES = new Weights(0.33, 0.72, -1.83, 0.29, 0.08, -0.054, 0.089, 0.28, 0.30, 0.23,
            0.11, 0.49, 0.41, 0.44, 0, 0, 0, 0, 0, 0.060);

    private static final int INHIBITOR_DOWN = 300;
    private static final int BARON_ACTIVE = 180;
    private static final int ELDER_ACTIVE = 150;

    /** Vorsprung in 1000 Gold durch einen Kill samt Assists, wenn die Timeline das Kopfgeld nicht kennt. */
    private static final double KILL_GOLD = 0.6;

    /** Grundzeit bis zum Wiederbeleben je Stufe in Sekunden. */
    private static final double[] RESPAWN = {10, 10, 12, 12, 14, 16, 20, 25, 28, 32.5, 35, 37.5, 40, 42.5, 45, 47.5, 50, 52.5};

    /** Objectives mit ihrem Vorsprung in 1000 Gold und Erfahrung, solange der nächste Messpunkt fehlt (gemessen). */
    private enum Objective {
        TOWER(0.43, 0.15), INHIBITOR(0, 0), DRAGON(0.05, 0.2), BARON(0.95, 3.3), ELDER(0.95, 3.2), HERALD(0.1, 0.15), GRUB(0.02, 0);

        private final double gold;
        private final double xp;

        Objective(double gold, double xp) {
            this.gold = gold;
            this.xp = xp;
        }

        static Objective of(MatchTimeline.Event event) {
            if (event.detail() == null || event.team() == null || isKill(event)) {
                return null;
            }
            return switch (event.detail()) {
                case "TOWER_BUILDING" -> TOWER;
                case "INHIBITOR_BUILDING" -> INHIBITOR;
                case "BARON_NASHOR" -> BARON;
                case "ELDER_DRAGON" -> ELDER;
                case "RIFTHERALD" -> HERALD;
                case "HORDE" -> GRUB;
                default -> event.detail().contains("DRAGON") ? DRAGON : null;
            };
        }
    }

    /** Siegchance des blauen Teams in Promille unmittelbar vor und nach einem Ereignis. */
    public record Step(int before, int after) {
    }

    /**
     * Kampf: Kills und Objectives, die nach Zeit (20 s, Objectives eine Minute) und Ort zusammengehören.
     *
     * @param kind   Art, siehe {@link FightKinds}; {@code Objective} ohne Kills
     * @param events Stellen der Kills und Objectives in {@link MatchTimeline.View#events}
     * @param before Siegchance des blauen Teams vor dem ersten Kill
     * @param after  Siegchance am Ende des Kampfes
     */
    public record Fight(String kind, List<Integer> events, int before, int after) {
    }

    /**
     * @param blue   Siegchance des blauen Teams je Messpunkt
     * @param events je Ereignis der Timeline; {@code null}, wenn das Modell es nicht kennt
     * @param aces   Stellen der Kills in {@link MatchTimeline.View#events}, nach denen alle fünf Spieler eines Teams tot sind
     */
    public record View(List<Integer> blue, List<Step> events, List<Fight> fights, List<Integer> aces) {
    }

    private final List<Integer> times;
    private final List<MatchTimeline.Player> players;
    private final List<MatchTimeline.Event> events;
    private final Map<Integer, Role> roles;
    private final Map<Role, Integer> bluePicks;
    private final Map<Role, Integer> redPicks;

    private MatchChances(MatchTimeline.View timeline, Map<Integer, Role> roles, Map<Integer, Integer> champions) {
        this.roles = FightKinds.complete(roles) ? roles : Map.of();
        this.bluePicks = picks(this.roles, champions, true);
        this.redPicks = picks(this.roles, champions, false);
        this.times = timeline.times();
        this.players = timeline.players();
        this.events = timeline.events();
    }

    /** Wie {@link #of(MatchTimeline.View, Map, Map)} ohne Rollen: Kämpfe heißen dann nur Kill, Kampf oder Teamfight, Scaling zählt nicht. */
    static View of(MatchTimeline.View timeline) {
        return of(timeline, Map.of(), Map.of());
    }

    /**
     * Siegchancen eines Spiels, {@code null} ohne Messpunkte oder wenn es nicht genau zehn Spieler sind.
     *
     * @param roles     Rolle je Platz, ohne Eintrag unbekannt; unvollständig heißt: ohne Rollen und ohne Scaling
     * @param champions Champion-Key je Platz
     */
    static View of(MatchTimeline.View timeline, Map<Integer, Role> roles, Map<Integer, Integer> champions) {
        if (timeline.times().isEmpty() || timeline.players().size() != 10) {
            return null;
        }
        MatchChances chances = new MatchChances(timeline, roles, champions);
        List<Integer> blue = timeline.times().stream().map(t -> chances.blue(t, chances.until(t))).toList();
        List<Step> steps = new ArrayList<>();
        for (int i = 0; i < chances.events.size(); i++) {
            MatchTimeline.Event event = chances.events.get(i);
            boolean known = isKill(event) ? event.victim() != null : Objective.of(event) != null;
            // Eine Sekunde früher gemessen: Fällt das Ereignis genau auf einen Messpunkt (z. B. 3:00), steckt sein Gold schon darin
            // und der Kill zeigte ±0; so kommt es als frisch dazu und die Änderung ist sichtbar.
            int at = Math.max(0, event.t() - 1);
            steps.add(known ? new Step(chances.blue(at, i), chances.blue(at, i + 1)) : null);
        }
        return new View(blue, steps, chances.fights(steps), chances.aces());
    }

    private static Map<Role, Integer> picks(Map<Integer, Role> roles, Map<Integer, Integer> champions, boolean blue) {
        Map<Role, Integer> out = new EnumMap<>(Role.class);
        roles.forEach((slot, role) -> {
            if (isBlue(slot) == blue && champions.containsKey(slot)) {
                out.put(role, champions.get(slot));
            }
        });
        return out;
    }

    private static boolean isKill(MatchTimeline.Event event) {
        return event.type() == MatchTimeline.EventType.KILL;
    }

    private static boolean isBlue(int slot) {
        return slot < 5;
    }

    /** Zahl der Ereignisse bis einschließlich {@code seconds}. */
    private int until(int seconds) {
        int count = 0;
        while (count < events.size() && events.get(count).t() <= seconds) {
            count++;
        }
        return count;
    }

    /** Kills, nach denen alle fünf Spieler eines Teams gleichzeitig tot sind (mit der Wiederbelebungszeit des Modells). */
    private List<Integer> aces() {
        double[] back = new double[10];
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            MatchTimeline.Event event = events.get(i);
            if (!isKill(event) || event.victim() == null) {
                continue;
            }
            back[event.victim()] = event.t() + respawn(event.victim(), event.t());
            int from = isBlue(event.victim()) ? 0 : 5;
            boolean allDead = true;
            for (int slot = from; slot < from + 5; slot++) {
                allDead &= back[slot] > event.t();
            }
            if (allDead) {
                out.add(i);
            }
        }
        return out;
    }

    /** Gruppe von Ereignissen, die zusammengehören: Zeit und Ort des letzten Ereignisses entscheiden über das nächste. */
    private static final class Group {
        private final List<Integer> members = new ArrayList<>();
        private int firstT = -1;
        private boolean objective;
        private int lastT;
        private Integer lastX;
        private Integer lastY;

        /** Entfernung zum letzten Ereignis; {@code 0}, wenn einer der Orte fehlt (dann zählt nur die Zeit). */
        double distance(MatchTimeline.Event event) {
            if (lastX == null || lastY == null || event.x() == null || event.y() == null) {
                return 0;
            }
            return Math.hypot(lastX - event.x(), lastY - event.y());
        }

        void add(int index, MatchTimeline.Event event) {
            members.add(index);
            objective |= !isKill(event);
            if (firstT < 0) {
                firstT = event.t();
            }
            lastT = event.t();
            lastX = event.x();
            lastY = event.y();
        }

        int first() {
            return members.get(0);
        }

        int last() {
            return members.get(members.size() - 1);
        }
    }

    /**
     * Kämpfe aus Kills und Objectives. Ein Kill gehört zu dem Kampf, dessen letztes Ereignis höchstens 15 s (und ohne Objective 30 s seit dem ersten Kill) und
     * {@link #FIGHT_RADIUS} Einheiten entfernt liegt, ein Objective (Monster, Turm, Inhibitor), wenn das letzte Ereignis
     * höchstens 40 s (Turm und Inhibitor 20 s) zurückliegt und höchstens {@link #OBJECTIVE_RADIUS} Einheiten entfernt ist; gibt es mehrere
     * passende Kämpfe, gewinnt der nächste. So bleiben ein Gank in der anderen Lane und der Kill davor getrennt, ein Kampf um
     * Baron oder Drache enthält seine Kills davor und danach, und ein Objective ohne Kills steht als eigene Gruppe.
     */
    private List<Fight> fights(List<Step> steps) {
        List<Group> groups = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            MatchTimeline.Event event = events.get(i);
            if (steps.get(i) == null) {
                continue;
            }
            boolean kill = isKill(event);
            Group best = null;
            for (Group group : groups) {
                boolean near = kill ? event.t() - group.lastT <= FIGHT_GAP && (group.objective || event.t() - group.firstT <= FIGHT_SPAN) && group.distance(event) <= FIGHT_RADIUS
                        : event.t() - group.lastT <= (event.type() == MatchTimeline.EventType.BUILDING ? BUILDING_GAP : MONSTER_GAP) && group.distance(event) <= OBJECTIVE_RADIUS;
                if (near && (best == null || group.distance(event) < best.distance(event))) {
                    best = group;
                }
            }
            if (best == null) {
                best = new Group();
                groups.add(best);
            }
            best.add(i, event);
        }
        List<Fight> out = new ArrayList<>();
        for (Group group : groups) {
            int end = Math.min(group.lastT + AFTERMATH, times.get(times.size() - 1));
            int count = until(end);
            int after = blue(end, count);
            // Beginnt der nächste Kampf, bevor dieser zu Ende ist, endet dieser dort (überlappende Kämpfe bleiben ungekürzt).
            int next = groups.stream().mapToInt(Group::first).filter(f -> f > group.last()).min().orElse(-1);
            if (next >= 0 && next < count) {
                count = next;
                after = steps.get(count).before();
            }
            List<MatchTimeline.Event> kills = group.members.stream().map(events::get).filter(MatchChances::isKill).toList();
            String kind = kills.isEmpty() ? "Objective" : FightKinds.of(kills, roles);
            out.add(new Fight(kind, group.members, steps.get(group.first()).before(), after));
        }
        out.sort((x, y) -> Integer.compare(x.events().get(0), y.events().get(0)));
        return out;
    }

    /**
     * Siegchance des blauen Teams zur Zeit {@code seconds} nach den ersten {@code count} Ereignissen. Gold und Erfahrung
     * kommen vom letzten Messpunkt, für die Ereignisse danach werden sie ergänzt.
     */
    private int blue(int seconds, int count) {
        int at = frame(seconds);
        double gold = 0;
        double xp = 0;
        double total = 0;
        // Am Messpunkt, ohne die Ereignisse danach (wie gemessen): Gold von Top und Support, reichster Spieler je Team.
        double top = 0;
        double support = 0;
        double[] richest = new double[2];
        for (MatchTimeline.Player player : players) {
            int sign = isBlue(player.slot()) ? 1 : -1;
            double own = player.gold().get(at) / 1000.0;
            gold += sign * own;
            xp += sign * player.xp().get(at) / 1000.0;
            total += player.gold().get(at);
            Role role = roles.get(player.slot());
            top += role == Role.TOP ? sign * own : 0;
            support += role == Role.UTILITY ? sign * own : 0;
            int team = sign > 0 ? 0 : 1;
            richest[team] = Math.max(richest[team], own);
        }
        int towers = 0;
        int inhibitors = 0;
        int dragons = 0;
        boolean[] baron = new boolean[2];
        boolean[] elder = new boolean[2];
        double[] back = new double[10];
        for (MatchTimeline.Event event : events.subList(0, count)) {
            boolean fresh = event.t() > times.get(at);
            if (isKill(event)) {
                if (event.victim() != null) {
                    int sign = isBlue(event.victim()) ? -1 : 1;
                    if (fresh) {
                        gold += sign * killGold(event);
                        xp += sign * (0.05 + 0.035 * level(event.victim(), at));
                    }
                    back[event.victim()] = event.t() + respawn(event.victim(), event.t());
                }
                continue;
            }
            Objective objective = Objective.of(event);
            if (objective == null) {
                continue;
            }
            int side = event.team() == 100 ? 0 : 1;
            int sign = side == 0 ? 1 : -1;
            int age = seconds - event.t();
            if (fresh) {
                gold += sign * objective.gold;
                xp += sign * objective.xp;
            }
            switch (objective) {
                case TOWER -> towers += sign;
                case INHIBITOR -> inhibitors += age < INHIBITOR_DOWN ? sign : 0;
                case DRAGON -> dragons += sign;
                case BARON -> baron[side] |= age < BARON_ACTIVE;
                case ELDER -> elder[side] |= age < ELDER_ACTIVE;
                case HERALD, GRUB -> {
                    // zählen nur über das Gold
                }
            }
        }
        // Wie viel länger die Roten noch fehlen, in halben Minuten.
        double missing = 0;
        for (int slot = 0; slot < back.length; slot++) {
            missing += (isBlue(slot) ? -1 : 1) * Math.max(0, back[slot] - seconds) / 30;
        }
        double z = Math.min(seconds, 2700) / 1800.0;
        double late = Math.max(0, z - 25 / 30.0);
        // Derselbe Vorsprung zählt früh mehr: Maßstab ist das Gold aller Spieler.
        double wealth = Math.max(1, total / 20_000);
        // Ohne Konstante: Bei Gleichstand entscheidet nur, welche Picks noch mehr beitragen.
        Weights w = roles.isEmpty() ? WITHOUT_ROLES : WITH_ROLES;
        double linear = (w.gold + w.goldZ * z + w.goldLate * late) * gold / wealth + (w.xp + w.xpZ * z) * xp / wealth
                + (w.towers + w.towersZ * z) * towers + (w.inhibitors + w.inhibitorsLate * late) * inhibitors + w.dragons * dragons
                + (w.baron + w.baronLate * late) * lead(baron) + w.elder * lead(elder)
                + w.missing * Math.max(0, z - 0.4) * missing
                + (w.top * top + w.support * support + w.richest * (richest[0] - richest[1])) / wealth
                + (w.scaling + w.scalingZ * z) * ChampionScaling.instance().outlook(bluePicks, redPicks, seconds / 60.0);
        double logit = linear * (1 + w.bend * Math.abs(linear));
        return (int) Math.round(1000 / (1 + Math.exp(-logit)));
    }

    /** Letzter Messpunkt bis {@code seconds}. */
    private int frame(int seconds) {
        int at = 0;
        while (at + 1 < times.size() && times.get(at + 1) <= seconds) {
            at++;
        }
        return at;
    }

    private int level(int slot, int frame) {
        return players.stream().filter(p -> p.slot() == slot).mapToInt(p -> p.level().get(frame)).findFirst().orElse(1);
    }

    /** Gold eines Kills in 1000 samt dem, was dem Toten entgeht; Shutdown-Gold zählt eins zu eins. */
    private static double killGold(MatchTimeline.Event kill) {
        if (kill.bounty() == null) {
            return KILL_GOLD;
        }
        int shutdown = kill.shutdown() == null ? 0 : kill.shutdown();
        return 1.25 * kill.bounty() / 1000 + shutdown / 1000.0 + (kill.assists().isEmpty() ? 0 : 0.15);
    }

    private static int lead(boolean[] active) {
        return (active[0] ? 1 : 0) - (active[1] ? 1 : 0);
    }

    /** Sekunden bis zum Wiederbeleben nach Stufe und Spielzeit (Aufschlag ab Minute 15). */
    private double respawn(int slot, int seconds) {
        int level = level(slot, frame(seconds));
        double minutes = seconds / 60.0;
        double extra = minutes >= 45 ? Math.min(50, 21.75 + Math.ceil(2 * (minutes - 45)) * 1.45)
                : minutes >= 30 ? 12.75 + Math.ceil(2 * (minutes - 30)) * 0.3
                : minutes >= 15 ? Math.ceil(2 * (minutes - 15)) * 0.425 : 0;
        return RESPAWN[Math.max(1, Math.min(RESPAWN.length, level)) - 1] * (1 + extra / 100);
    }
}
