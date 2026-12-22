package com.leaguetool.draft;

import com.leaguetool.draft.RolePredictor.Slot;

import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;

/** Drafts für die Archiv- und Fearless-Tests, ohne feste Rollen. */
final class TestDrafts {

    private TestDrafts() {
    }

    /** Champions {@code base+1 … base+10}, die ersten fünf für dein Team; Bans {@code ban…}. */
    static Draft draft(int base, Integer... bans) {
        return new Draft(slots(base + 1), slots(base + 6), List.of(bans));
    }

    /** {@code draft} mit Champion {@code to} statt {@code from}. */
    static Draft replaced(Draft draft, int from, int to) {
        UnaryOperator<List<Slot>> swap = team -> team.stream()
                .map(s -> s.champion() == from ? new Slot(to, s.forcedRole()) : s).toList();
        return new Draft(swap.apply(draft.ally()), swap.apply(draft.enemy()), draft.bans());
    }

    private static List<Slot> slots(int first) {
        return IntStream.range(first, first + 5).mapToObj(champion -> new Slot(champion, null)).toList();
    }
}
