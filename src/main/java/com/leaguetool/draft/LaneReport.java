package com.leaguetool.draft;

import com.leaguetool.data.lolalytics.LolalyticsBuild;
import com.leaguetool.draft.DraftDataset.Pick;
import com.leaguetool.model.Role;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.IntToDoubleFunction;

/**
 * Alle Aussagen zum Lane-Verlauf eines Drafts: je Lane Verlauf, Spielweise und Hinweise, dazu die Botlane als 2 gegen 2.
 *
 * @param duels   Rollen, auf denen beide Teams einen Champion haben, von Top bis Support
 * @param botlane nur, wenn alle vier Champions der Botlane feststehen
 */
public record LaneReport(List<Duel> duels, Optional<Duo> botlane) {

    /**
     * Ein direktes Duell.
     *
     * @param openPlan vorsichtigere Spielweise, falls OP.GG dem Verlauf widerspricht (die Einschätzung kommt erst später)
     */
    public record Duel(LaneModel.Lane lane, LanePlan plan, LanePlan openPlan, List<LaneTips.Tip> tips) {
    }

    /** Die Botlane als 2 gegen 2. */
    public record Duo(LaneModel.Curve curve, LanePlan plan) {
    }

    /**
     * @param name  Name zum Champion-Key
     * @param range Auto-Attack-Reichweite zum Champion-Key
     */
    public static LaneReport of(Map<Role, Integer> allies, Map<Role, Integer> enemies, DraftDataset data,
                                Map<Pick, LolalyticsBuild> builds, IntFunction<String> name, IntToDoubleFunction range) {
        LaneModel model = LaneModel.instance();
        List<Duel> duels = new ArrayList<>();
        for (Role role : Role.values()) {
            if (allies.containsKey(role) && enemies.containsKey(role)) {
                int ally = allies.get(role);
                int enemy = enemies.get(role);
                LaneModel.Lane lane = model.lane(role, allies, enemies, data, builds);
                duels.add(new Duel(lane, LanePlan.of(lane, name.apply(enemy)), LanePlan.ofOpen(lane, name.apply(enemy)),
                        LaneTips.of(lane, name.apply(enemy), range.applyAsDouble(ally), range.applyAsDouble(enemy))));
            }
        }
        if (!allies.keySet().containsAll(LaneModel.BOTLANE) || !enemies.keySet().containsAll(LaneModel.BOTLANE)) {
            return new LaneReport(List.copyOf(duels), Optional.empty());
        }
        LaneModel.Curve curve = model.botlane(allies, enemies, data, builds);
        return new LaneReport(List.copyOf(duels), Optional.of(new Duo(curve, LanePlan.ofDuo(curve))));
    }
}
