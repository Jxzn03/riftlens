package com.leaguetool.calc;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FightTest {

    private static double uses(String label) {
        return Fight.uses(label, 10, 9, 5, List.of());
    }

    @Test
    void hitsRepeatAsTheirLabelSays() {
        assertEquals(9, uses("Wit's End: je Angriff"));
        assertEquals(3, uses("Hail of Blades je Angriff"));
        assertEquals(3, uses("Kraken Slayer: jeder 3. Angriff"));
        assertEquals(10, uses("Sunfire Aegis: Immolate je Sekunde"));
        assertEquals(5, uses("Muramana: je Fähigkeit"));
        assertEquals(5, uses("Spellblade (Sheen), zusätzlich"));
        assertEquals(4, uses("Liandry's Torment: Brennen über 3 s"));
        assertEquals(1, uses("Electrocute"));
    }

    @Test
    void castsRepeatWithTheirCooldown() {
        assertEquals(3, new Fight.Cast("Q", 100, 4).uses(10));
        assertEquals(1, new Fight.Cast("R", 100, 0).uses(10));
    }

    @Test
    void theWeaponSliderPicksApheliosWeapon() {
        assertEquals(0, Aphelios.weapon(0));
        assertEquals(4, Aphelios.weapon(9));
    }

    @Test
    void chakramsBeyondTheTableContinueTheLastStep() {
        List<Double> table = List.of(0.0, 16.0, 30.5, 35.5);
        assertEquals(30.5, Aphelios.chakramBonus(table, 2), 1e-9);
        assertEquals(45.5, Aphelios.chakramBonus(table, 5), 1e-9);
    }

    @Test
    void navoriShortensTheRemainingCooldownPerAttack() {
        assertEquals(10, Fight.shortened(10, 20), 1e-9);
        assertTrue(Fight.shortened(10, 1) < 7);
    }
}
