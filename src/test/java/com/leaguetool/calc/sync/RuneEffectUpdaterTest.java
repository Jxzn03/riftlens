package com.leaguetool.calc.sync;

import com.leaguetool.cache.FileCache;
import com.leaguetool.calc.RuneEffects;
import com.leaguetool.calc.StatType;
import com.leaguetool.data.GameData;
import com.leaguetool.data.wiki.WikiRuneShards;
import com.leaguetool.data.wiki.WikiTestPages;
import com.leaguetool.model.Rune;
import com.leaguetool.model.RuneTree;
import com.leaguetool.util.Text;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuneEffectUpdaterTest {

    /** Data-Dragon-Texte von Patch 16.22 (longDesc, gekürzt auf die ausgewerteten Sätze). */
    static final Map<Integer, String> TEXTS_16_22 = Map.ofEntries(
            Map.entry(9104, "Gain 3% attack speed plus an additional 1.5% for every Legend stack (max 10 stacks).<br><br>Earn progress toward Legend stacks for every champion takedown."),
            Map.entry(9105, "Gain 1.5 basic ability haste for every Legend stack (max 10 stacks)."),
            Map.entry(9103, "Gain 0.45% Life Steal for every Legend stack (max 15 stacks). At maximum Legend stacks, gain 85 max health."),
            Map.entry(8106, "Your ultimate gains 6 Ability Haste, plus an additional 5 Ability Haste per Bounty Hunter stack."),
            Map.entry(8226, "Hitting an enemy champion with an ability permanently increases your maximum mana by 25, up to 250 mana."),
            Map.entry(8210, "Gain bonuses upon reaching the following levels:<br><b>Level 5</b>: +5 Ability Haste<br><b>Level 8</b>: +5 Ability Haste<br>Level 11: On Champion takedown, reduce the remaining cooldown of basic abilities by 20%."),
            Map.entry(8234, "All movement bonuses are 7% more effective on you and gain 1% Move Speed."),
            Map.entry(8233, "While above 70% health, gain an adaptive bonus of up to 18 Attack Damage or 30 Ability Power (based on level).<br><br>Grants 1.8 Attack Damage or 3 Ability Power at level 1."),
            Map.entry(8232, "Gain 10 Move Speed and 13 - 30 Adaptive Force (based on level) when in the river."),
            Map.entry(8236, "Every 10 min gain AP or AD, adaptive.<br><br>10 min: + 8 AP or 5 AD<br>20 min: + 24 AP or 14 AD"),
            Map.entry(8429, "After 12 min gain +8 Armor and +8 Magic Resist and increase your Armor and Magic Resist by 3%."),
            Map.entry(8451, "Absorb life essence from monsters or enemy minions that die near you, permanently gaining 3 maximum health for every 8.<br><br>When you've absorbed 120 monsters or enemy minions, gain an additional 3.5% maximum health."),
            Map.entry(8242, "Gain 10 Armor and Magic Resist when crowd controlled and for 2 seconds after."),
            Map.entry(8009, "Damaging an enemy champion restores 6-50 (80% for ranged) mana or 6 energy.<br><br>Takedowns restore 15% of your maximum mana or energy. <br><br>Cooldown for damage restoration: 8s"),
            Map.entry(8473, "After taking damage from an enemy champion, the next 3 spells or attacks you receive from them deal 30-60 (based on level) less damage.<br><br>Duration: 1.5s<br>Cooldown: 55s"),
            Map.entry(8446, "Your third attack against towers deals [85 (+28% max Health) Melee || 50 (+20% max Health) Ranged] bonus physical damage.<br><br>Cooldown: 30s"),
            Map.entry(8351, "Immobilizing an enemy champion will cause 3 glacial rays to emanate from them towards you and other nearby champions, creating frozen zones for 3 (+ the immobilizing effect's duration) seconds that slow enemies for 20% (+90% per 100% Heal and Shield Power) (+6% per 100 Ability Power) (+7% per 100 bonus Attack Damage) and reduce their damage by 15% against your allies (not including yourself). <br><br>Cooldown: 25s"),
            Map.entry(8352, "Consuming a potion grants 40% of its health restoration immediately."),
            Map.entry(8135, "Gain an additional <gold>50 gold</gold> the next time you collect a <i>Bounty Hunter</i> stack. Increase the gold gained by <gold>20 gold</gold> for each <i>Bounty Hunter</i> stack, up to <gold>130 gold</gold>.<br><br><i>Bounty Hunter</i> stacks are earned the first time you get a takedown on each enemy champion."),
            Map.entry(8321, "Get 7.5% Gold back when you purchase Legendary Items."),
            Map.entry(8140, "Collect 1 memento on champion <lol-uikit-tooltipped-keyword key='LinkTooltip_Description_Takedown'>takedowns</lol-uikit-tooltipped-keyword>, up to 18 total.<br><br>Gain 6 Trinket Haste for each collected. In game modes where vision Trinkets do not exist, instead gain 3 Summoner Spell Haste."),
            Map.entry(8141, "Your wards in the enemy jungle are <keywordMajor>Deep</keywordMajor>. <keywordMajor>Deep</keywordMajor> wards gain +1 extra Health and +[30 - 45]s increased duration (+[45 - 150]s for Trinket stealth wards).<br><br>Level 9: Wards in the river are also <keywordMajor>Deep</keywordMajor>."),
            Map.entry(8137, "Automatically sense a nearby untracked and unseen ward, tracking it for the team. <br><br>Level 11: Also reveal the ward for 10s.<br><br>This effect has a 250 second Cooldown."),
            Map.entry(8360, "Swap one of your equipped Summoner Spells to a new, single use Summoner Spell. Each unique Summoner Spell you swap to permanently decreases your swap cooldown by 25s (initial swap cooldown is @f3@ seconds). <br><br>Your first swap becomes available at 6 mins. <br><rules><br>Summoner Spells can only be swapped while out of combat. <br>After using a swapped Summoner Spell you must swap 3 more times before the first can be selected again.<br>Smite damage increases after two Summoner Spell swaps. </rules>"),
            Map.entry(8306, "While Flash is on cooldown it is replaced by <i>Hexflash</i>.<br><br><i>Hexflash</i>: Channel for 2s to blink to a new location.<br><br>Cooldown: 20s. Goes on a 10s cooldown when you enter champion combat."),
            Map.entry(8347, "+18 Summoner Spell Haste<br>+10 Item Haste"),
            Map.entry(8010, "Basic attacks or spells that deal damage to an enemy champion grant 2 stacks of Conqueror for 5s, gaining 1.8-4 Adaptive Force per stack. Stacks up to 12 times.<br>When fully stacked, heal for 8% of the damage you deal to champions (5% for ranged champions)."),
            Map.entry(8008, "Attacking an enemy champion grants you [6% Melee || 4% Ranged] Attack Speed for 6 seconds, up to 6. At max stacks, deal [9 - 30 Melee || 6 - 24 Ranged] bonus adaptive damage On-Attack."),
            Map.entry(8345, "Biscuit Delivery: Gain a Total Biscuit of Everlasting Will every 2 mins, until 6 min.<br>Consuming or selling a Biscuit permanently increases your max health by 30."),
            Map.entry(8304, "You get free Slightly Magical Footwear at 12 min. Slightly Magical Footwear grants you an additional 10 Move Speed."),
            Map.entry(8453, "Gain 5% Heal and Shield Power.<br>Heals and shields you cast or receive are 10% stronger."),
            Map.entry(9923, "Gain 90% (60% for ranged champions) Attack Speed and <trueDamage>bonus true damage</trueDamage> when you attack an enemy champion for up to 3 attacks.<br><br>No more than 3s can elapse between attacks or this effect will end.<br><br>Cooldown: 10s.<br>On-Hit Damage: 2 - 20 (+0.12 bonus AD, +0.1 AP) damage.<br><br><rules>Attack resets increase the attack limit by 1.<br>Allows you to temporarily exceed the Attack Speed limit.</rules>"),
            Map.entry(8105, "Gain 8 Move Speed out of combat per Bounty Hunter stack. Bounty Hunter stacks are earned the first time you get a takedown on each enemy champion."),
            Map.entry(8410, "Gain 7.5% Move Speed towards nearby enemy champions that are movement impaired. This bonus is increased to 15% Move Speed for any enemy champion that you impair. Activation Range for CC from allies: 1000"),
            Map.entry(8437, "Every 4s in combat, your next basic attack on a champion will:• Deal bonus magic damage equal to 3.5% of your max health• Heal you for 1.3% of your max health• Permanently increase your health by 5 Ranged Champions: Damage, healing, and permanent health gained are 40% effective."),
            Map.entry(8439, "After immobilizing an enemy champion, increase your Armor and Magic Resist by 45 + 75% of your Bonus Resists for 2.5s. Then explode, dealing magic damage to nearby enemies.<br><br>Damage: 25 - 120 (+8% of your bonus health)<br>Cooldown: 20s<br><br>Resistance bonus from Aftershock capped at: 80-150 (based on level)<br>"),
            Map.entry(8021, "Attacking and moving builds Energy stacks. At 100 stacks, your next attack is Energized Energized attacks heal you for 15 - 160 (+0.1 Bonus AD, +0.05 AP) and grant 20% Move Speed for 1s. For Ranged Champions, Healing is 60% effective and Move Speed is 75% effective. All healing is 15% effective against Minions."),
            Map.entry(8230, "Dealing 25% of a champion's maximum health within 3s grants 48% Move Speed and 50% Slow Resistance for 4s. Move Speed is 75% effective for ranged champions. Cooldown: 20s - 10s"),
            Map.entry(8275, "After casting a Summoner Spell, gain a Move Speed increase that lasts for 2s and allows you to pass through units. Increase: 15% - 45% Move Speed based on the Summoner Spell's cooldown. (Higher cooldown Summoner Spells grant more Move Speed)."),
            Map.entry(8005, "Hitting an enemy champion with 3 consecutive basic attacks deals 40 - 160 bonus adaptive damage (based on level) and amplifies your damage dealt by 8% until you leave combat with champions."),
            Map.entry(8369, "Attacks or abilities against an enemy champion within 0.25s of entering champion combat grant 10 gold and First Strike for 3 seconds, causing you to deal 7% extra damage against champions, and granting 50% (35% for ranged champions) of bonus damage dealt as gold. Cooldown: 25 - 15s"),
            Map.entry(8014, "Deal 8% more damage to champions who have less than 40% health."),
            Map.entry(8017, "Deal 8% more damage to champions who have more than 60% health."),
            Map.entry(8299, "Deal 5% - 11% increased damage to champions while you are below 60% health. Max damage gained at 30% health."),
            Map.entry(8112, "Hitting a champion with 3 <b>separate</b> attacks or abilities within 3s deals bonus <lol-uikit-tooltipped-keyword key='LinkTooltip_Description_AdaptiveDmg'><font color='#48C4B7'>adaptive damage</font></lol-uikit-tooltipped-keyword>.<br><br>Damage: 70 - 240 (+0.1 bonus AD, +0.05 AP) damage.<br>Cooldown: 20s<br><br><i>'We called them the Thunderlords, for to speak of their lightning was to invite disaster.'</i>"),
            Map.entry(8128, "Damaging a Champion below 50% health deals <lol-uikit-tooltipped-keyword key='LinkTooltip_Description_AdaptiveDmg'>adaptive damage</lol-uikit-tooltipped-keyword> and harvests their soul, permanently increasing Dark Harvest's damage by 11.<br><br>Dark Harvest damage: 30 (+11 damage per soul) (+0.1 bonus AD) (+0.05 AP)<br>Cooldown: 35s (resets to 1.0s on takedown)"),
            Map.entry(8126, "Damaging champions with <b>impaired movement or actions</b> deals 10 - 45 bonus true damage (based on level).<br><br>Cooldown: 4s<br><rules>Activates on damage occurring after the impairment.</rules>"),
            Map.entry(8143, "Damaging basic attacks and abilities deal a bonus <trueDamage>20 - 80 True Damage</trueDamage> based on level to enemy champions after using a dash, leap, blink, teleport, or when leaving stealth for 4s.<br><br>Cooldown: 10s"),
            Map.entry(8139, "Heal when you damage an enemy champion. Healing: 16-40 (+0.1 bonus AD, +0.05 AP) health (based on level) Cooldown: 20s"),
            Map.entry(8229, "Damaging a champion with an ability hurls a comet at their location, dealing increased damage based on distance.<br><br><lol-uikit-tooltipped-keyword key='LinkTooltip_Description_AdaptiveDmg'><font color='#48C4B7'>Adaptive Damage</font></lol-uikit-tooltipped-keyword>: 15 - 100 based on level (<scaleAP>+0.05 AP</scaleAP> and <scaleAD>+0.1 bonus AD</scaleAD>)<br>Cooldown: 20 - 8s<br><rules><br>Damage amplification scales up to 100% at 750 range.<br></rules>"),
            Map.entry(8214, "Damaging enemy champions with basic attacks or abilities sends Aery to them, dealing 10 - 50 based on level (+0.05 AP) (+0.1 bonus AD). Empowering or protecting allies with abilities sends Aery to them, shielding them for 20 - 100 based on level (+0.05 AP) (+0.1 bonus AD). Aery cannot be sent out again until she returns to you."),
            Map.entry(8237, "Your next damaging ability hit sets champions on fire dealing 20 - 40 bonus magic damage based on level after 1s.<br><br>Cooldown: 10s"),
            Map.entry(8992, "Damaging a champion with an ability burns them for 3 - 12 based on level (+2.5% AP) (+7% bonus AD) magic damage per second. After burning for 3 seconds, the damage of the burn increases by 75% while they remain on fire. Duration: Single Target: 4s Area of Effect: 2s Damage over Time: 1s"),
            Map.entry(8224, "Your Ultimate has 12% increased damage, healing, and shielding. (AoE damage is reduced to a 8% increase) Scoring a takedown on an enemy champion reduces your Ultimate's current cooldown by 7%."),
            Map.entry(8465, "Guard allies within 350 units of you, and allies you target with spells for 2.5s. While Guarding, if you or the ally take more than a small amount of damage over the duration of the Guard, both of you gain a shield for 1.5s. Cooldown: 75 - 40 seconds Shield: 40 - 150 + 20% of your ability power + 6% of your bonus health Proc Threshold: 50 - 165 postmitigation damage"),
            Map.entry(8401, "Whenever you gain a new shield, your next basic attack against a champion deals 5 - 30 (+2.5% Bonus Health) (+15.0% New Shield Amount) bonus adaptive damage. You have up to 2s after the shield expires to use this effect."),
            Map.entry(8316, "For each different stat gained from items, gain one Jack stack. Each stack grants you 1 Ability Haste.<br><br>Gain 8 or 20 bonus Adaptive Force at 5 and 10 stacks, respectively."));

    @TempDir
    Path dir;

    @BeforeEach
    @AfterEach
    void resetRunes() {
        RuneEffects.install(RuneEffects.defaults(), RuneEffects.DEFAULT_SHARD_ROWS);
    }

    private static Map<Integer, String> plain(Map<Integer, String> html) {
        Map<Integer, String> out = new HashMap<>();
        html.forEach((id, text) -> out.put(id, Text.htmlToPlain(text).replaceAll("\\s+", " ").strip()));
        return out;
    }

    private static GameData data(String patch, Map<Integer, String> texts) {
        List<Rune> runes = new ArrayList<>();
        texts.forEach((id, text) -> runes.add(new Rune(id, "R" + id, "Rune " + id, "", text, "", 8000, 1)));
        RuneTree tree = new RuneTree(8000, "Precision", "Precision", "", List.of(List.of(), runes));
        return new GameData(patch, false, List.of(), List.of(), List.of(tree), List.of());
    }

    @Test
    void textsOfPatch1622GiveTheShippedValues() throws Exception {
        RuneEffectUpdater.Result result = RuneEffectUpdater.recognize(plain(TEXTS_16_22),
                Optional.of(WikiRuneShards.parse(WikiTestPages.RUNE_SHARDS)),
                RuneEffects.defaults(), RuneEffects.DEFAULT_SHARD_ROWS);
        assertTrue(result.review().isEmpty(), result.review().toString());
        RuneEffects.defaults().forEach((id, p) -> assertArrayEquals(p, result.params().get(id), 1e-9, "Rune " + id));
        assertEquals(RuneEffects.DEFAULT_SHARD_ROWS, result.rows());
    }

    @Test
    void newNumbersAreTakenOverUnreadableTextsKeepTheirValue() {
        Map<Integer, String> texts = new HashMap<>(plain(TEXTS_16_22));
        texts.put(9105, "Gain 2 basic ability haste for every Legend stack (max 12 stacks).");
        texts.put(8347, "Ganz neuer Text ohne Zahlen");
        RuneEffectUpdater.Result result = RuneEffectUpdater.recognize(texts, Optional.empty(), RuneEffects.defaults(),
                RuneEffects.DEFAULT_SHARD_ROWS);
        assertArrayEquals(new double[] {2, 12}, result.params().get(9105), 1e-9);
        assertArrayEquals(new double[] {18, 10}, result.params().get(8347), 1e-9, "letzter Wert bleibt");
        assertTrue(result.review().stream().anyMatch(r -> r.startsWith("Cosmic Insight")));
    }

    @Test
    void aBrokenFormatKeepsTheWholePreviousState() {
        Map<Integer, String> texts = new HashMap<>();
        TEXTS_16_22.keySet().forEach(id -> texts.put(id, "?"));
        texts.put(9105, "Gain 2 basic ability haste for every Legend stack (max 12 stacks).");
        RuneEffectUpdater.Result result = RuneEffectUpdater.recognize(texts, Optional.empty(), RuneEffects.defaults(),
                RuneEffects.DEFAULT_SHARD_ROWS);
        assertArrayEquals(new double[] {1.5, 10}, result.params().get(9105), 1e-9);
        assertTrue(result.notes().stream().anyMatch(n -> n.contains("Format")));
    }

    @Test
    void runsOnlyOnTheFirstStartOfAPatchAndThenUsesTheSavedState() {
        FileCache cache = new FileCache(dir);
        Map<Integer, String> changed = new HashMap<>(TEXTS_16_22);
        changed.put(9105, "Gain 2 basic ability haste for every Legend stack (max 10 stacks).");

        UpdateReport first = new RuneEffectUpdater(cache).update(data("16.23.1", changed), null, true);
        assertEquals(List.of("Legend: Haste: +1.5 Fähigkeitstempo für Grundfähigkeiten je Stack → +2 Fähigkeitstempo für Grundfähigkeiten je Stack"),
                first.changes());
        assertEquals(20, RuneEffects.stats(List.of(9105), List.of(), Map.of(9105, 10), 11).get(StatType.BASIC_ABILITY_HASTE), 1e-9);

        // Zweiter Start, gleicher Patch: Texte werden nicht erneut ausgewertet, der gespeicherte Stand gilt.
        resetRunes();
        UpdateReport again = new RuneEffectUpdater(cache).update(data("16.23.1", TEXTS_16_22), null, false);
        assertEquals(first.changes(), again.changes());
        assertEquals(20, RuneEffects.stats(List.of(9105), List.of(), Map.of(9105, 10), 11).get(StatType.BASIC_ABILITY_HASTE), 1e-9);
    }

    @Test
    void aBrokenHistoryFileDoesNotFailTheUpdate() throws Exception {
        FileCache cache = new FileCache(dir);
        cache.writeText(FileCache.GLOBAL, "rune-effects/history.json", "{ kaputt");
        Map<Integer, String> changed = new HashMap<>(TEXTS_16_22);
        changed.put(9105, "Gain 2 basic ability haste for every Legend stack (max 10 stacks).");

        UpdateReport report = new RuneEffectUpdater(cache).update(data("16.23.1", changed), null, true);

        assertEquals(1, report.changes().size());
        assertEquals(20, RuneEffects.stats(List.of(9105), List.of(), Map.of(9105, 10), 11).get(StatType.BASIC_ABILITY_HASTE), 1e-9);
        assertTrue(cache.readText(FileCache.GLOBAL, "rune-effects/history.json").orElseThrow().contains("16.23.1"));
    }
}
