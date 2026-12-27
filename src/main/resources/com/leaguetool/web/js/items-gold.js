// Items-Tab: Goldwert der Item-Stats und immer aktiven Passiven (reine Rechnung auf den Spieldaten).
import { isSupportItem } from './build.js';

/**
 * Gold je Stat-Einheit, abgeleitet aus den Komponenten (Rift-Items, die in etwas weiterbauen) wie im Wiki: erst Items
 * mit nur einem Stat (z. B. Long Sword → AD), dann aufsteigend nach Preis Items, bei denen genau ein Stat noch fehlt
 * (Preis minus bekannte Stats). Folgt so jedem Patch ohne eigenen Abruf. Stat-Schlüssel → { gold, source }.
 */
const goldTables = new WeakMap();

function statGoldTable(data) {
  if (goldTables.has(data)) {
    return goldTables.get(data);
  }
  const table = {};
  const components = data.items
    .filter((i) => i.rift && i.into.length && i.stats.length && i.gold.total > 0 && !i.tags.includes('Consumable')
      && !isSupportItem(i))
    .sort((a, b) => a.gold.total - b.gold.total || a.stats.length - b.stats.length);
  // 1. Basis-Items mit genau einem Stat (Long Sword, Ruby Crystal, Glowing Mote …), je Stat das billigste Item
  //    (Long Sword vor B. F. Sword, wie im Wiki); components ist nach Preis sortiert, das erste gewinnt.
  components.filter((i) => !i.from.length && i.stats.length === 1 && i.stats[0].amount > 0).forEach((item) => {
    const s = item.stats[0];
    const gold = item.gold.total / s.amount;
    if (!table[s.key]) {
      table[s.key] = { gold, source: item.name };
    }
  });
  // 2. Restliche Stats per Abzug, nur aus gebauten Items: Basis-Items mit mehreren Stats (Dark Seal) tragen
  //    Passiven im Preis und würden die Werte verzerren.
  const built = components.filter((i) => i.from.length);
  let changed = true;
  while (changed) {
    changed = false;
    for (const item of built) {
      const open = item.stats.filter((s) => !table[s.key]);
      if (open.length !== 1 || !(open[0].amount > 0)) {
        continue;
      }
      const known = item.stats.reduce((sum, s) => sum + (table[s.key] ? table[s.key].gold * s.amount : 0), 0);
      const rest = item.gold.total - known;
      if (rest > 0) {
        table[open[0].key] = { gold: rest / open[0].amount, source: item.name };
        changed = true;
        break; // nach jedem Fund wieder beim billigsten Item beginnen
      }
    }
  }
  // Prozentuales Lauftempo mittelt das Wiki über alle epischen Items, die es geben (statt eines Referenz-Items).
  const percentSpeed = built.flatMap((item) => {
    const speed = item.stats.find((s) => s.key === 'MOVE_SPEED_PERCENT');
    const others = item.stats.filter((s) => s !== speed);
    if (!speed || !(speed.amount > 0) || others.some((s) => !table[s.key])) {
      return [];
    }
    return [{ gold: (item.gold.total - others.reduce((sum, s) => sum + table[s.key].gold * s.amount, 0)) / speed.amount, name: item.name }];
  });
  if (percentSpeed.length) {
    table.MOVE_SPEED_PERCENT = {
      gold: percentSpeed.reduce((sum, v) => sum + v.gold, 0) / percentSpeed.length,
      source: percentSpeed.map((v) => v.name).join(', '),
    };
  }
  goldTables.set(data, table);
  return table;
}

/** Goldwert von {@code amount} Einheiten eines Stats; {@code null} ohne Goldpreis. */
export function statGold(data, key, amount) {
  const ref = statGoldTable(data)[key];
  return ref ? ref.gold * amount : null;
}

/**
 * Immer aktive Passiven als zusätzliche Stats, unter der Annahme, dass man nur dieses Item besitzt (wie das Wiki bei
 * Rabadon's: 130 AP × 30 % = +39 AP). Bezugsgröße sind die Stats des Items selbst. `from` = Stat des Items, aus dem
 * sich der Bonus ergibt (null = flacher Wert), `to` = Stat, der dazukommt. Passiven, die vom Champion abhängen
 * (Basis-AD, Lauftempo) oder keinen Goldpreis haben (Haste nur für einzelne Fähigkeiten), fehlen hier.
 */
const PASSIVE_STATS = {
  ABILITY_POWER_AMP: { from: 'ABILITY_POWER', to: 'ABILITY_POWER' },
  ITEM_HEALTH_AMP: { from: 'HEALTH', to: 'HEALTH' },
  AP_PER_BONUS_HEALTH: { from: 'HEALTH', to: 'ABILITY_POWER' },
  AD_PER_BONUS_HEALTH: { from: 'HEALTH', to: 'ATTACK_DAMAGE' },
  AP_PER_BONUS_MANA: { from: 'MANA', to: 'ABILITY_POWER' },
  AD_PER_MAX_MANA: { from: 'MANA', to: 'ATTACK_DAMAGE' }, // nur das Mana des Items, ohne Champion-Grundmana
  HEALTH_PER_BONUS_MANA: { from: 'MANA', to: 'HEALTH' },
  HSP_PER_BONUS_MANA: { from: 'MANA', to: 'HEAL_SHIELD_POWER' },
  AP_PER_100_BASE_MANA_REGEN: { from: 'MANA_REGEN', to: 'ABILITY_POWER', per: 100 },
  HSP_PER_100_BASE_MANA_REGEN: { from: 'MANA_REGEN', to: 'HEAL_SHIELD_POWER', per: 100 },
  ABILITY_HASTE: { from: null, to: 'ABILITY_HASTE' },
  HASTE_PER_BONUS_AD_MELEE: { from: 'ATTACK_DAMAGE', to: 'ABILITY_HASTE' }, // Nahkampf-Wert
};

/** Bonus-Stats der Passiven: [{ name, key, amount, gold }]; gold = null, wenn der Stat keinen Goldpreis hat. */
function passiveStatsOf(item, table) {
  const own = (key) => (item.stats.find((s) => s.key === key) || {}).amount || 0;
  return (item.passives || []).flatMap((p) => {
    const rule = PASSIVE_STATS[p.type];
    if (!rule) {
      return [];
    }
    const amount = rule.from === null ? p.value : rule.per ? own(rule.from) / rule.per * p.value : own(rule.from) * p.value / 100;
    if (!(amount > 0)) {
      return [];
    }
    const ref = table[rule.to];
    return [{ name: p.name, key: rule.to, amount, gold: ref ? ref.gold * amount : null }];
  });
}

/**
 * Goldwert eines Items: je Stat der Wert, dazu Summe und Effizienz (nur bewertbare Stats), außerdem dieselben Werte
 * inklusive der bewertbaren Passiven (`passiveTotal`, `passiveEfficiency`; null ohne solche Passiven).
 */
export function goldValueOf(data, item) {
  const table = statGoldTable(data);
  const rows = item.stats.map((s) => ({ stat: s, ref: table[s.key], gold: table[s.key] ? table[s.key].gold * s.amount : null }));
  const total = rows.reduce((sum, r) => sum + (r.gold || 0), 0);
  const passives = passiveStatsOf(item, table);
  const passiveGold = passives.reduce((sum, p) => sum + (p.gold || 0), 0);
  const ratio = (value) => (item.gold.total > 0 && value > 0 ? value / item.gold.total : null);
  return {
    rows, total, efficiency: ratio(total), passives,
    passiveTotal: passiveGold > 0 ? total + passiveGold : null,
    passiveEfficiency: passiveGold > 0 ? ratio(total + passiveGold) : null,
  };
}
