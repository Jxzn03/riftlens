package com.leaguetool.summoner;

import com.leaguetool.model.Role;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Art eines Kampfes aus den Rollen der Beteiligten und dem Ort der Kills (nur Anzeige der Timeline). Rollen taugen nur in
 * der Lane-Phase: Gemessen an 4.788 Spielen passen die Laner bis Minute 10 zu 90 bis 98 % zur Lane, ab Minute 15 zu weniger
 * als 35 %. Darum gibt es Solo-Kill, 2v2-Kill, Lane-Kampf und Gank nur in den ersten 14 Minuten; danach zählen nur Kill, Kampf und Teamfight.
 * Ohne vollständige Rollen (je Team Top, Jungle, Mid, Bot, Support) und ohne Ort bleibt es bei diesen drei.
 */
final class FightKinds {

    /** Bis dahin (Sekunden) gelten die Lanes. */
    private static final int LANE_PHASE = 840;
    /** Höchstens so weit (Kartenpunkte) liegt ein Kill von der Mittellinie einer Lane, sonst zählt er zum Jungle. */
    private static final double LANE_WIDTH = 1800;

    /** Gebiet der Karte mit den Rollen, die dort hingehören; {@code JUNGLE} ist alles abseits der Lanes. */
    enum Lane {
        TOP(EnumSet.of(Role.TOP), new int[][]{{1500, 1500}, {1500, 13500}, {13500, 13500}}),
        MID(EnumSet.of(Role.MIDDLE), new int[][]{{2500, 2500}, {12500, 12500}}),
        BOT(EnumSet.of(Role.BOTTOM, Role.UTILITY), new int[][]{{1500, 1500}, {13500, 1500}, {13500, 13500}}),
        JUNGLE(EnumSet.noneOf(Role.class), new int[0][]);

        private final Set<Role> roles;
        /** Mittellinie als Streckenzug. */
        private final int[][] line;

        Lane(Set<Role> roles, int[][] line) {
            this.roles = roles;
            this.line = line;
        }

        /** Abstand eines Ortes zur Mittellinie. */
        private double distance(int x, int y) {
            double best = Double.MAX_VALUE;
            for (int i = 0; i + 1 < line.length; i++) {
                best = Math.min(best, segmentDistance(x, y, line[i], line[i + 1]));
            }
            return best;
        }
    }

    private FightKinds() {
    }

    /** Alle fünf Rollen je Team vorhanden? Sonst sind Rollen unbrauchbar (Riot lässt sie bei AFK und Rollentausch manchmal leer). */
    static boolean complete(Map<Integer, Role> roles) {
        for (int team = 0; team < 2; team++) {
            Set<Role> seen = EnumSet.noneOf(Role.class);
            for (int slot = team * 5; slot < team * 5 + 5; slot++) {
                if (roles.get(slot) != null) {
                    seen.add(roles.get(slot));
                }
            }
            if (seen.size() != Role.values().length) {
                return false;
            }
        }
        return true;
    }

    /** Lane eines Ortes; bei gleichem Abstand zu zwei Lanes gilt die spätere in {@link Lane}. */
    static Lane lane(int x, int y) {
        Lane best = Lane.JUNGLE;
        double bestDistance = LANE_WIDTH;
        for (Lane lane : Lane.values()) {
            double d = lane.distance(x, y);
            if (d <= bestDistance) {
                bestDistance = d;
                best = lane;
            }
        }
        return best;
    }

    private static double segmentDistance(int x, int y, int[] a, int[] b) {
        double dx = b[0] - a[0];
        double dy = b[1] - a[1];
        double t = Math.max(0, Math.min(1, ((x - a[0]) * dx + (y - a[1]) * dy) / (dx * dx + dy * dy)));
        return Math.hypot(x - a[0] - t * dx, y - a[1] - t * dy);
    }

    /** Art der Kills eines Kampfes (mindestens einer): Kill, Solo-Kill (Top, Mid; auch wenn sich zwei Laner gegenseitig töten), 2v2-Kill (Bot), Roam, Gank, Jungle-Kill (auch Jungler gegen Jungler), Lane-Kampf, Jungle-Kampf, Teamfight oder Kampf. Ein einzelner Tod ohne Champion als Killer (Turm, Vasallen, Monster) bleibt ein Kill. */
    static String of(List<MatchTimeline.Event> kills, Map<Integer, Role> roles) {
        Set<Integer> involved = new HashSet<>();
        for (MatchTimeline.Event kill : kills) {
            involved.add(kill.victim());
            involved.add(kill.killer());
            involved.addAll(kill.assists());
        }
        involved.remove(null);
        int count = kills.size();
        boolean teamfight = involved.size() >= 6 || count >= 4;
        Lane lane = commonLane(kills);
        if (count > 1 && teamfight) {
            return "Teamfight";
        }
        boolean noKiller = count == 1 && kills.get(0).killer() == null;
        if (noKiller || roles.isEmpty() || lane == null || kills.get(0).t() >= LANE_PHASE) {
            return count == 1 ? "Kill" : "Kampf";
        }
        boolean jungler = involved.stream().anyMatch(slot -> roles.get(slot) == Role.JUNGLE);
        boolean fits = involved.stream().map(roles::get).filter(role -> role != Role.JUNGLE).allMatch(lane.roles::contains);
        // Nur Jungler beteiligt (Jungler gegen Jungler, ohne Assist von Lanern): kein Gank, sondern ein Jungle-Kill.
        boolean onlyJunglers = involved.stream().allMatch(slot -> roles.get(slot) == Role.JUNGLE);
        if (lane == Lane.JUNGLE || onlyJunglers) {
            return count == 1 ? "Jungle-Kill" : "Jungle-Kampf";
        }
        if (jungler) {
            return "Gank";
        }
        if (count == 1) {
            // Top und Mid: nur die beiden Laner beteiligt = Solo-Kill; Bot: nur Leute der Lane (Bot und Support, kein Assist von außerhalb) = 2v2-Kill.
            return !fits ? "Roam" : lane == Lane.BOT ? "2v2-Kill" : "Solo-Kill";
        }
        // Top und Mid: Töten sich nur die beiden Laner (ohne Assist), bleibt es ein Solo-Kill für beide Seiten, auch wenn es mehrere Kills sind.
        if (involved.size() == 2 && fits && lane != Lane.BOT && sameLane(kills)) {
            return "Solo-Kill";
        }
        return involved.size() <= 4 && fits && sameLane(kills) ? "Lane-Kampf" : "Kampf";
    }

    /** Lane, in der die meisten Kills liegen; {@code null}, wenn kein Kill einen Ort hat. */
    private static Lane commonLane(List<MatchTimeline.Event> kills) {
        Lane best = null;
        int bestCount = 0;
        for (Lane candidate : Lane.values()) {
            int n = (int) kills.stream().map(FightKinds::laneOf).filter(candidate::equals).count();
            if (n > bestCount) {
                best = candidate;
                bestCount = n;
            }
        }
        return best;
    }

    private static boolean sameLane(List<MatchTimeline.Event> kills) {
        return kills.stream().map(FightKinds::laneOf).filter(Objects::nonNull).distinct().count() == 1;
    }

    /** Lane eines Kills oder {@code null} ohne Ort. */
    private static Lane laneOf(MatchTimeline.Event kill) {
        return kill.x() == null || kill.y() == null ? null : lane(kill.x(), kill.y());
    }
}
