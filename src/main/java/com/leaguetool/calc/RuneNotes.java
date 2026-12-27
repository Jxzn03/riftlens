package com.leaguetool.calc;

import com.leaguetool.model.Item;
import com.leaguetool.util.Text;

import java.util.ArrayList;
import java.util.List;

/**
 * Wirkungen von Runen, die kein Champion-Wert, Trefferschaden oder Schild sind (Gold, Sicht, Mana, Abklingzeiten,
 * Schadensminderung). Zahlen aus {@link RuneEffects#params}, also mit Patch-Abgleich.
 */
public final class RuneNotes {

    public record Note(String label, String value, String condition) {
    }

    private RuneNotes() {
    }

    public static List<Note> of(RunePage page, FinalStats f, int level, List<Item> build, boolean usesMana) {
        boolean melee = ChampionBuildCalculator.isMelee(f.attackRange());
        double power = 1 + f.healShieldPower() / 100;
        List<Note> notes = new ArrayList<>();
        for (int id : page.runes()) {
            // Runen ohne Definition haben keine Zahlen (Triumph); ihr Zweig liest p nicht.
            double[] p = RuneEffects.definition(id).isPresent() ? RuneEffects.params(id) : new double[0];
            switch (id) {
                case 8009 -> {
                    notes.add(usesMana
                            ? note("Presence of Mind: Mana je Schaden an Champions",
                            num(RuneEffects.byLevel(p[0], p[1], level) * (melee ? 1 : p[2] / 100)), "alle 8 s")
                            : note("Presence of Mind: Energie je Schaden an Champions", num(p[3]), "alle 8 s"));
                    notes.add(usesMana
                            ? note("Presence of Mind: Mana je Takedown", num(p[4] / 100 * f.maxMana()), "")
                            : note("Presence of Mind: Energie je Takedown", num(p[4]) + " %", ""));
                }
                case 8473 -> notes.add(note("Bone Plating: weniger Schaden je Treffer",
                        num(RuneEffects.byLevel(p[1], p[2], level)), num(p[0]) + " Treffer, alle " + num(p[3]) + " s"));
                case 8446 -> notes.add(note("Demolish: Schaden gegen Türme",
                        num(melee ? p[0] + p[1] / 100 * f.maxHealth() : p[2] + p[3] / 100 * f.maxHealth()),
                        "3. Angriff, alle 30 s"));
                case 8351 -> {
                    double slow = p[0] + p[1] * f.healShieldPower() / 100 + p[2] * f.abilityPower() / 100
                            + p[3] * f.bonusAd() / 100;
                    notes.add(note("Glacial Augment: Verlangsamung der Eisflächen", num(slow) + " %", "nach Immobilisierung"));
                    notes.add(note("Glacial Augment: weniger Gegnerschaden an Verbündeten", num(p[4]) + " %", ""));
                }
                case 8352 -> notes.add(note("Time Warp Tonic: Trankheilung sofort", num(p[0]) + " %", ""));
                case 8135 -> {
                    double total = 0;
                    for (int stack = 0; stack < 5; stack++) {
                        total += Math.min(p[2], p[0] + p[1] * stack);
                    }
                    notes.add(note("Treasure Hunter: Gold bei allen 5 Gegnern", num(total), ""));
                }
                case 8321 -> {
                    double spent = build.stream().filter(i -> i.isCompleted() && !i.isBoots())
                            .mapToDouble(i -> i.gold().total()).sum();
                    notes.add(note("Cash Back: Gold aus den fertigen Items", num(p[0] / 100 * spent),
                            num(p[0]) + " %"));
                }
                case 8140 -> notes.add(note("Grisly Mementos: Trinket-Tempo", num(p[0] * p[1]), "bei " + num(p[0])
                        + " Takedowns"));
                case 8141 -> {
                    notes.add(note("Deep Ward: längere Ward-Dauer", num(RuneEffects.byLevel(p[0], p[1], level)) + " s",
                            "tiefe Wards"));
                    notes.add(note("Deep Ward: längere Trinket-Ward-Dauer",
                            num(RuneEffects.byLevel(p[2], p[3], level)) + " s", "tiefe Wards"));
                }
                case 8137 -> notes.add(note("Sixth Sense: unentdeckte Ward finden",
                        level >= p[0] ? num(p[1]) + " s aufgedeckt" : "nur verfolgt", "alle " + num(p[2]) + " s"));
                case 8360 -> notes.add(note("Unsealed Spellbook: Tausch-Abklingzeit je neuem Zauber",
                        "-" + num(p[0]) + " s", "erster Tausch ab Minute " + num(p[1])));
                case 8306 -> notes.add(note("Hexflash: Abklingzeit", num(p[1]) + " s",
                        num(p[2]) + " s im Champion-Kampf, " + num(p[0]) + " s Kanalisieren"));
                // Teile eingebauter Runen, die kein Wert abbildet.
                case 8345 -> notes.add(note("Biscuit: Heilung je Keks (bei halbem Leben)",
                        num((20 + 0.02 * f.maxHealth()) * 1.5 * power), ""));
                case 8210 -> {
                    if (level >= 11) {
                        notes.add(note("Transcendence: Abklingzeit der Basisfähigkeiten", "-20 %",
                                "Rest, bei Takedown"));
                    }
                }
                case 8224 -> notes.add(note("Axiom Arcanist: Ultimate-Abklingzeit", "-7 %", "Rest, bei Takedown"));
                case 8453 -> notes.add(note("Revitalize: stärkere Heilungen und Schilde", "+10 %", "Ziel unter 40 %"));
                case 8226 -> notes.add(note("Manaflow Band: Manaregeneration", "1 % fehlendes Mana je 5 s",
                        "ab 250 Bonus-Mana"));
                case 8229 -> notes.add(note("Arcane Comet: Schaden auf 750 Entfernung", "bis +100 %", ""));
                case 8992 -> notes.add(note("Deathfire Touch: Brennen nach 3 s", "+75 %", ""));
                case 8369 -> notes.add(note("First Strike: Gold", "10 + " + (melee ? "50" : "35")
                        + " % des Zusatzschadens", "je Auslösung"));
                case 9111 -> notes.add(note("Triumph: Gold je Takedown", "20", ""));
                default -> {
                }
            }
        }
        return notes;
    }

    private static Note note(String label, String value, String condition) {
        return new Note(label, value, condition);
    }

    private static String num(double v) {
        return v == Math.rint(v) ? Text.num(v) : Text.num(v, 1);
    }
}
