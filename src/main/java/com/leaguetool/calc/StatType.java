package com.leaguetool.calc;

import com.leaguetool.util.Text;

/**
 * Bonus-Werte, wie sie Items und Runen ({@link RuneEffects}) gewähren. Die Enum-Reihenfolge ist zugleich die
 * Anzeigereihenfolge (siehe {@link StatBlock#entries()}).
 *
 * <p>Bei {@link #percent()} {@code == true} ist der Wert eine Prozentzahl (25 = 25 %), sonst ein
 * flacher Wert. Flache und prozentuale Variante desselben Werts (z. B. Lauftempo) tragen dasselbe
 * Label; unterschieden werden sie über {@link #percent()} bzw. {@link #format(double)}.
 */
public enum StatType {
    HEALTH("Leben", false),
    MANA("Mana", false),
    ATTACK_DAMAGE("Angriffsschaden", false),
    ABILITY_POWER("Fähigkeitsstärke", false),
    /** Adaptive Kraft (wird in {@link ChampionBuildCalculator} zu AD oder AP). */
    ADAPTIVE_FORCE("Adaptive Kraft", false),
    ARMOR("Rüstung", false),
    MAGIC_RESIST("Magieresistenz", false),
    /** Zusätzliches Angriffstempo in Prozent (wird mit der Angriffstempo-Ratio verrechnet). */
    ATTACK_SPEED("Angriffstempo", true),
    CRIT_CHANCE("Kritische Trefferchance", true),
    /** Zusätzlicher kritischer Schaden (z. B. Infinity Edge). */
    CRIT_DAMAGE("Kritischer Schaden", true),
    /** Flaches Lauftempo. */
    MOVE_SPEED("Lauftempo", false),
    /** Prozentuales Lauftempo. */
    MOVE_SPEED_PERCENT("Lauftempo", true),
    ABILITY_HASTE("Fähigkeitstempo", false),
    /** Alte Abklingzeitverringerung; kommt nur noch bei Items anderer Modi vor. */
    COOLDOWN_REDUCTION("Abklingzeitverringerung", true),
    /** Flache Rüstungsdurchdringung (seit V14.1 unabhängig vom Level). */
    LETHALITY("Tödlichkeit", false),
    /** Prozentuale Rüstungsdurchdringung. */
    ARMOR_PENETRATION("Rüstungsdurchdringung", true),
    /** Flache Magiedurchdringung. */
    MAGIC_PENETRATION("Magiedurchdringung", false),
    /** Prozentuale Magiedurchdringung. */
    MAGIC_PENETRATION_PERCENT("Magiedurchdringung", true),
    LIFE_STEAL("Lebensraub", true),
    OMNIVAMP("Omnivampir", true),
    /** Prozent der Basis-Lebensregeneration ("Base Health Regen"). */
    HEALTH_REGEN("Grundlebensregeneration", true),
    /** Flache Lebensregeneration pro 5 Sekunden. */
    HEALTH_REGEN_FLAT("Lebensregeneration pro 5 s", false),
    /** Prozent der Basis-Manaregeneration ("Base Mana Regen"). */
    MANA_REGEN("Grundmanaregeneration", true),
    /** Flache Manaregeneration pro 5 Sekunden. */
    MANA_REGEN_FLAT("Manaregeneration pro 5 s", false),
    HEAL_SHIELD_POWER("Heil- und Schildstärke", true),
    TENACITY("Zähigkeit", true),
    GOLD_PER_10("Gold pro 10 Sekunden", false),
    /** Multiplikator auf die gesamte Fähigkeitsstärke (Rabadon's Deathcap). */
    ABILITY_POWER_AMP("Fähigkeitsstärke (Multiplikator)", true),
    /** Multiplikator auf das Leben aus Items (Warmog's Armor). */
    ITEM_HEALTH_AMP("Leben aus Items (Multiplikator)", true),
    /** Prozent des Bonus-Lebens als Fähigkeitsstärke. */
    AP_PER_BONUS_HEALTH("Fähigkeitsstärke aus Bonus-Leben", true),
    /** Prozent des Bonus-Lebens als Angriffsschaden. */
    AD_PER_BONUS_HEALTH("Angriffsschaden aus Bonus-Leben", true),
    /** Prozent des Bonus-Manas als Fähigkeitsstärke. */
    AP_PER_BONUS_MANA("Fähigkeitsstärke aus Bonus-Mana", true),
    /** Prozent des maximalen Manas als Angriffsschaden. */
    AD_PER_MAX_MANA("Angriffsschaden aus maximalem Mana", true),
    /** Prozent des Bonus-Manas als Leben. */
    HEALTH_PER_BONUS_MANA("Leben aus Bonus-Mana", true),
    /** Prozent des Basis-Angriffsschadens (auf dem aktuellen Level) als Angriffsschaden. */
    AD_PER_BASE_AD("Angriffsschaden aus Basis-AD", true),
    /** Fähigkeitsstärke je 100 % Grundmanaregeneration (anteilig). */
    AP_PER_100_BASE_MANA_REGEN("Fähigkeitsstärke je 100 % Grundmanaregeneration", false),
    /** Heil- und Schildstärke in Prozent je 100 % Grundmanaregeneration (anteilig). */
    HSP_PER_100_BASE_MANA_REGEN("Heil- und Schildstärke je 100 % Grundmanaregeneration", true),
    /** Prozent des Bonus-Manas als Heil- und Schildstärke (1000 Mana bei 0,5 % = 5 %). */
    HSP_PER_BONUS_MANA("Heil- und Schildstärke aus Bonus-Mana", true),
    /** Prozent des Bonus-AD als Fähigkeitstempo bei Nahkämpfern. */
    HASTE_PER_BONUS_AD_MELEE("Fähigkeitstempo aus Bonus-AD (Nahkampf)", true),
    /** Prozent des Bonus-AD als Fähigkeitstempo bei Fernkämpfern. */
    HASTE_PER_BONUS_AD_RANGED("Fähigkeitstempo aus Bonus-AD (Fernkampf)", true),
    /** Prozent des gesamten Lauftempos als adaptive Kraft. */
    ADAPTIVE_PER_MOVE_SPEED("Adaptive Kraft aus Lauftempo", true),
    /** Fähigkeitstempo nur für Grundfähigkeiten (Q, W, E). */
    BASIC_ABILITY_HASTE("Fähigkeitstempo für Grundfähigkeiten", false),
    /** Fähigkeitstempo nur für die Ultimate. */
    ULTIMATE_HASTE("Fähigkeitstempo für die Ultimate", false),
    /** Fähigkeitstempo nur für Fähigkeiten mit Immobilisierung. */
    IMMOBILIZE_ABILITY_HASTE("Fähigkeitstempo für Immobilisierungen", false),
    /** Tempo für Beschwörerzauber (Summoner Spell Haste), z. B. Ionian Boots of Lucidity. */
    SUMMONER_SPELL_HASTE("Beschwörerzauber-Tempo", false),
    /** Leben aus Runen und Shards; anders als {@link #HEALTH} nicht von Warmog's verstärkt. */
    RUNE_HEALTH("Leben aus Runen", false),
    /** Prozent des maximalen Lebens (Overgrowth). */
    MAX_HEALTH_PERCENT("Maximales Leben", true),
    /** Prozent auf Rüstung und Magieresistenz (Conditioning). */
    RESIST_PERCENT("Rüstung und Magieresistenz", true),
    /** Lauftempo-Boni wirken um so viel Prozent stärker (Celerity). */
    MOVE_BONUS_AMP("Wirkung von Lauftempo-Boni", true),
    SLOW_RESIST("Verlangsamungsresistenz", true),
    ATTACK_SPEED_MELEE("Angriffstempo (Nahkampf)", true),
    ATTACK_SPEED_RANGED("Angriffstempo (Fernkampf)", true),
    TARGET_ARMOR_REDUCTION("Rüstungsreduktion beim Ziel", true),
    /** Spirit Visage: Heilung auf den Champion, wirkt auch auf Lebensregeneration und Lebensraub. */
    HEAL_RECEIVED_AMP("Erhaltene Heilung", true),
    /** Prozent auf die gesamte Rüstung (Malphite W, Taric W). */
    ARMOR_PERCENT("Rüstung in Prozent", true),
    // Champion-Passiven (InnatePassives)
    AD_PER_ARMOR("Angriffsschaden aus Rüstung", true),
    AD_PER_MAGIC_RESIST("Angriffsschaden aus Magieresistenz", true),
    AD_PER_BONUS_MOVE_SPEED("Angriffsschaden aus Bonus-Lauftempo", true),
    AD_PER_MAX_HEALTH("Angriffsschaden aus maximalem Leben", true),
    AD_PERCENT("Angriffsschaden in Prozent", true),
    AD_PERCENT_PER_CRIT("Angriffsschaden je Krit-Prozent", true),
    AD_PERCENT_PER_BONUS_AS("Angriffsschaden je Bonus-Angriffstempo", true),
    HEALTH_TO_AD("Bonus-Leben wird Angriffsschaden", true),
    HEALTH_PER_AP("Leben aus Fähigkeitsstärke", true),
    MANA_PERCENT_PER_100_AP("Mana je 100 Fähigkeitsstärke", true),
    AS_PER_100_AP("Angriffstempo je 100 Fähigkeitsstärke", true),
    ATTACK_RANGE("Angriffsreichweite", false),
    BONUS_RESIST_AMP("Bonus-Resistenzen (Multiplikator)", true),
    BONUS_HEALTH_AMP("Bonus-Leben (Multiplikator)", true),
    RESIST_FLAT("Resistenzen nach Multiplikator", false),
    AD_AP_PER_BONUS_AS("Angriffsschaden und Fähigkeitsstärke je Bonus-Angriffstempo", true),
    ATTACK_SPEED_LIMIT("Obergrenze des Angriffstempos", false),
    ARMOR_PEN_PER_CRIT("Rüstungsdurchdringung je Krit-Prozent", true),
    NO_BASE_HEALTH_REGEN("Keine Grund-Lebensregeneration", false),
    HEAL_AMP_PER_BONUS_HEALTH("Erhaltene Heilung je 100 Bonus-Leben", true),
    MOVE_SPEED_PER_BONUS_AS("Lauftempo je 100 % Bonus-Angriffstempo", false),
    /** Ersetzt die Grundreichweite (Elise als Spinne). */
    BASE_ATTACK_RANGE("Grundreichweite", false),
    /** Prozent auf das gesamte Angriffstempo (Bel'Veths wahre Gestalt). */
    TOTAL_ATTACK_SPEED("Gesamtes Angriffstempo", true),
    /** Magischer Zusatzschaden je Angriff. */
    ON_HIT_MAGIC("Magischer Schaden je Angriff", false),
    ON_HIT_MAGIC_PER_AP("Schaden je Angriff aus Fähigkeitsstärke", true),
    ON_HIT_MAGIC_PER_BONUS_MOVE_SPEED("Schaden je Angriff aus Bonus-Lauftempo", true),
    /** Prozent des maximalen Lebens des Ziels je Angriff. */
    ON_HIT_TARGET_HEALTH("Schaden je Angriff aus Leben des Ziels", true),
    /** Heilung in Prozent des Schadens an Champions durch Angriffe. */
    ATTACK_HEAL("Heilung vom Angriffsschaden", true),
    ATTACK_HEAL_PER_CRIT("Heilung je Krit-Prozent", true),
    /** Mehr Schaden am Ziel: alle Quellen, nur magisch, nur Fähigkeiten. */
    DAMAGE_AMP("Verursachter Schaden", true),
    MAGIC_DAMAGE_AMP("Verursachter magischer Schaden", true),
    ABILITY_DAMAGE_AMP("Fähigkeitsschaden", true),
    /** Schaden, Heilung und Schild nur des Ultimates. */
    ULT_AMP("Ultimate-Verstärkung", true),
    /** Yasuo und Yone: doppelte Krit-Chance, über 100 % wird zu Angriffsschaden. */
    CRIT_DOUBLE("Doppelte Krit-Chance", false),
    /** Kayn: Anteil des Schadens, der in den ersten 3 s eines Kampfs magisch dazukommt. */
    SHADOW_AMP("Shadow-Assassin-Zusatzschaden", true),
    ITEM_HASTE("Item-Tempo", false),
    /** Infernal-Drachen: Multiplikator auf den gesamten Angriffsschaden. */
    ATTACK_DAMAGE_AMP("Angriffsschaden (Multiplikator)", true),
    TARGET_MR_REDUCTION("Magieresistenzreduktion beim Ziel", true),
    MOVE_SPEED_PERCENT_MELEE("Lauftempo (Nahkampf)", true),
    MOVE_SPEED_PERCENT_RANGED("Lauftempo (Fernkampf)", true),
    RUNE_HEALTH_MELEE("Leben aus Runen (Nahkampf)", false),
    RUNE_HEALTH_RANGED("Leben aus Runen (Fernkampf)", false),
    /** Aftershock: fester Wert und Anteil der Bonus-Resistenzen, zusammen gedeckelt. */
    SHOCK_RESIST_FLAT("Aftershock-Resistenzen", false),
    SHOCK_RESIST_PERCENT("Aftershock-Anteil der Bonus-Resistenzen", true),
    SHOCK_RESIST_CAP("Aftershock-Obergrenze", false);

    private final String label;
    private final boolean percent;

    StatType(String label, boolean percent) {
        this.label = label;
        this.percent = percent;
    }

    /** Deutsche Bezeichnung für die Oberfläche. */
    public String label() {
        return label;
    }

    /** {@code true}, wenn der Wert in Prozent angegeben ist (25 = 25 %). */
    public boolean percent() {
        return percent;
    }

    /** Nur der Wert mit Einheit, z. B. {@code "45"} oder {@code "4 %"}. */
    public String formatValue(double value) {
        return percent ? Text.num(value) + " %" : Text.num(value);
    }

    /** Wert mit Label, z. B. {@code "45 Lauftempo"} oder {@code "4 % Lauftempo"}. */
    public String format(double value) {
        return formatValue(value) + " " + label;
    }
}
