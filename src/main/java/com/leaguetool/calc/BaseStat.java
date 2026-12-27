package com.leaguetool.calc;

import com.leaguetool.data.wiki.WikiChampionData;
import com.leaguetool.model.BaseStats;

import java.util.function.ToDoubleFunction;

/** Ein Grundwert eines Champions auf Level 1 mit seinem Zuwachs je Level. */
public record BaseStat(double base, double perLevel) {

    /**
     * Die Wiki-Werte vor Data Dragon. Ohne Wiki-Daten ({@code w == null}) oder wenn der Wert dort fehlt (0 bei
     * vorhandenem Data-Dragon-Wert), gelten Grundwert und Zuwachs aus Data Dragon.
     */
    public static BaseStat of(double ddBase, double ddPerLevel, WikiChampionData w,
                              ToDoubleFunction<WikiChampionData> wikiBase,
                              ToDoubleFunction<WikiChampionData> wikiPerLevel) {
        boolean useWiki = w != null && !(wikiBase.applyAsDouble(w) == 0 && ddBase != 0);
        return useWiki
                ? new BaseStat(wikiBase.applyAsDouble(w), wikiPerLevel.applyAsDouble(w))
                : new BaseStat(ddBase, ddPerLevel);
    }

    /**
     * Alle Grundwerte, mit denen gerechnet wird: je Wert wie {@link #of}. Die kritische Trefferchance kennt nur Data
     * Dragon. So stimmen die Werte mit Build mit der Tabelle der Grundwerte überein (Data Dragon 16.24.1 nennt z. B.
     * für jeden Champion 0 Angriffsschaden je Level).
     */
    public static BaseStats merged(BaseStats dd, WikiChampionData w) {
        BaseStat hp = of(dd.hp(), dd.hpPerLevel(), w, WikiChampionData::hpBase, WikiChampionData::hpLvl);
        BaseStat mp = of(dd.mp(), dd.mpPerLevel(), w, WikiChampionData::mpBase, WikiChampionData::mpLvl);
        BaseStat ms = of(dd.moveSpeed(), 0, w, WikiChampionData::ms, d -> 0);
        BaseStat armor = of(dd.armor(), dd.armorPerLevel(), w, WikiChampionData::armBase, WikiChampionData::armLvl);
        BaseStat mr = of(dd.spellBlock(), dd.spellBlockPerLevel(), w, WikiChampionData::mrBase, WikiChampionData::mrLvl);
        BaseStat range = of(dd.attackRange(), 0, w, WikiChampionData::range, d -> 0);
        BaseStat hp5 = of(dd.hpRegen(), dd.hpRegenPerLevel(), w, WikiChampionData::hp5Base, WikiChampionData::hp5Lvl);
        BaseStat mp5 = of(dd.mpRegen(), dd.mpRegenPerLevel(), w, WikiChampionData::mp5Base, WikiChampionData::mp5Lvl);
        BaseStat ad = of(dd.attackDamage(), dd.attackDamagePerLevel(), w, WikiChampionData::damBase,
                WikiChampionData::damLvl);
        BaseStat as = of(dd.attackSpeed(), dd.attackSpeedPerLevel(), w, WikiChampionData::asBase, WikiChampionData::asLvl);
        return new BaseStats(hp.base(), hp.perLevel(), mp.base(), mp.perLevel(), ms.base(),
                armor.base(), armor.perLevel(), mr.base(), mr.perLevel(), range.base(),
                hp5.base(), hp5.perLevel(), mp5.base(), mp5.perLevel(), dd.crit(), dd.critPerLevel(),
                ad.base(), ad.perLevel(), as.base(), as.perLevel());
    }
}
