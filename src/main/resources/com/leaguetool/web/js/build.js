// Regeln eines Builds: Item-Plätze je Rolle und Runenseite. Alles rechnet auf einem Setup (siehe sim-setup.js) und
// liefert ein neues, statt etwas im Store zu ändern.
import { EMPTY_RUNE_PAGE } from './core.js';

export const MAX_BUILD = 6;

/**
 * Kennzeichnet Boots ({@code item.boots}): Kategorie „Boots“ oder aus Boots gebaut. Data Dragon lässt die Kategorie
 * bei manchen aufgewerteten Boots weg (z. B. Gunmetal Greaves).
 */
export function markBoots(data) {
  const tagged = (id) => {
    const item = data.itemById.get(id);
    return Boolean(item && item.tags.includes('Boots'));
  };
  data.items.forEach((item) => {
    item.boots = item.tags.includes('Boots') || item.from.some(tagged);
  });
  // Zweite Stufe: aus Boots gebaut, deren Kategorie fehlt (aufgewertete Boots aus ungetaggten Boots).
  data.items.forEach((item) => {
    item.boots = item.boots || item.from.some((id) => (data.itemById.get(id) || {}).boots);
  });
}

export const isBoots = (item) => Boolean(item && (item.boots ?? item.tags.includes('Boots')));

/** Jungle-Pet (Scorchclaw Pup, Gustwalker Hatchling, Mosstomper Seedling): Rift-Item nur mit der Kategorie „Jungle“. */
export function isJunglePet(item) {
  return Boolean(item && item.rift && item.tags.length === 1 && item.tags[0] === 'Jungle');
}

/** Aufgewertete Boots (Stufe 3 auf Summoner's Rift) zu Stufe-2-Boots, sonst {@code null}. */
function bootsUpgrade(data, id) {
  const item = data.itemById.get(id);
  if (!isBoots(item)) {
    return null;
  }
  const upgrades = item.into.map((i) => data.itemById.get(i)).filter((i) => i && i.rift);
  return upgrades.length === 1 ? upgrades[0].id : null; // einfache Boots bauen in viele Boots, das ist kein Upgrade
}

/** Stufe-2-Boots zu aufgewerteten Boots, sonst {@code null}. */
function bootsDowngrade(data, id) {
  const item = data.itemById.get(id);
  if (!item || item.into.length) {
    return null;
  }
  const base = item.from.find((i) => bootsUpgrade(data, i) === id);
  return base === undefined ? null : base;
}

// Stufen des Support-Items. Data Dragon verknüpft sie nicht (sie werten sich im Spiel über Gold auf), darum feste
// IDs; die Endstufen erkennt man daran, dass sie aus Bounty of Worlds gebaut werden.
const SUPPORT_STAGES = [3865, 3866, 3867]; // World Atlas, Runic Compass, Bounty of Worlds
const SUPPORT_TOP = SUPPORT_STAGES[SUPPORT_STAGES.length - 1];

/** Support-Item: eine der Stufen oder eine Endstufe aus Bounty of Worlds. */
export function isSupportItem(item) {
  return Boolean(item && (SUPPORT_STAGES.includes(item.id) || item.from.includes(SUPPORT_TOP)));
}

/** World Atlas oder Runic Compass zu Bounty of Worlds, sonst {@code null}. */
function supportUpgrade(data, id) {
  const index = SUPPORT_STAGES.indexOf(id);
  return index >= 0 && id !== SUPPORT_TOP && data.itemById.has(SUPPORT_TOP) ? SUPPORT_TOP : null;
}

/** Runic Compass oder Bounty of Worlds zurück zu World Atlas, sonst {@code null} (Endstufen bleiben). */
function supportDowngrade(data, id) {
  const index = SUPPORT_STAGES.indexOf(id);
  return index > 0 && data.itemById.has(SUPPORT_STAGES[0]) ? SUPPORT_STAGES[0] : null;
}

/** Item-ID passend zur Rolle: Boots als Mid aufgewertet, sonst Stufe 2; Support-Item als Support aufgewertet. */
function itemForRole(data, role, id) {
  const boots = (role === 'MIDDLE' ? bootsUpgrade(data, id) : bootsDowngrade(data, id)) ?? id;
  return (role === 'UTILITY' ? supportUpgrade(data, boots) : supportDowngrade(data, boots)) ?? boots;
}

/**
 * Was die Rolle am Build ändert:
 * - ADC: Boots auf einem festen 7. Platz (`boots`), daneben 6 normale Items.
 * - Mid: Boots aufgewertet (Stufe 3), sonst Stufe 2.
 * - Support: World Atlas/Runic Compass werden zu Bounty of Worlds, sonst zurück zu World Atlas; eine Endstufe bleibt.
 * - Jungle: Nur hier darf ein Jungle-Pet in den Build (eins, nie von selbst).
 */
const hasBootsSlot = (role) => role === 'BOTTOM';

/** Alle Items für die Berechnung: die normalen Plätze, beim ADC dazu der Boots-Platz. */
export const setupItems = (setup) => (hasBootsSlot(setup.role) && setup.boots !== null ? [...setup.build, setup.boots] : setup.build);

/** Rolle nach dem Hinzufügen: Ohne Rolle schaltet ein Support-Item Support ein. */
const roleAfterAdding = (setup, item) => (!setup.role && isSupportItem(item) ? 'UTILITY' : setup.role);

/** Warum das Item gerade nicht in den Build passt; leer = es passt. */
export function addProblem(data, setup, item) {
  const has = (test) => setupItems(setup).some((id) => test(data.itemById.get(id)));
  if (!item || item.tags.includes('Trinket') || item.tags.includes('Consumable')) {
    return 'Nicht für den Build';
  }
  // Fertige Items, Boots, Support-Item und Jungle-Pet je höchstens einmal; Komponenten dürfen doppelt sein.
  if ((item.completed && has((other) => other && other.id === item.id)) || (isJunglePet(item) && has(isJunglePet))) {
    return 'Schon im Build';
  }
  if (isBoots(item) && has(isBoots)) {
    return 'Schon Boots im Build';
  }
  if (isSupportItem(item) && has(isSupportItem)) {
    return 'Schon ein Support-Item im Build';
  }
  if (isSupportItem(item) && setup.role && setup.role !== 'UTILITY') {
    return 'Nur als Support';
  }
  if (setup.role !== 'MIDDLE' && bootsDowngrade(data, item.id) !== null) {
    return 'Nur mit der Rolle Mid';
  }
  if (isJunglePet(item) && setup.role !== 'JUNGLE') {
    return 'Nur mit der Rolle Jungle';
  }
  if (hasBootsSlot(setup.role) && isBoots(item)) {
    return '';
  }
  return setup.build.length < MAX_BUILD ? '' : 'Kein Platz frei';
}

/** Außer beim ADC (eigener Platz) stehen Boots immer auf dem ersten Platz. */
export const bootsFirst = (data, role, build) => (hasBootsSlot(role) ? build
  : [...build].sort((a, b) => Number(isBoots(data.itemById.get(b))) - Number(isBoots(data.itemById.get(a)))));

/** Setup mit dem Item in der Stufe, die zur Rolle passt; unverändert, wenn es nicht passt. */
export function withItem(data, setup, id) {
  const item = data.itemById.get(id);
  if (addProblem(data, setup, item)) {
    return setup;
  }
  const role = roleAfterAdding(setup, item);
  const stage = itemForRole(data, role, id);
  return hasBootsSlot(role) && isBoots(item) ? { ...setup, role, boots: stage } : { ...setup, role, build: bootsFirst(data, role, [...setup.build, stage]) };
}

/** Entfernt den Platz {@code index} oder mit {@code 'boots'} den Boots-Platz. */
export const withoutItem = (setup, index) => (index === 'boots' ? { ...setup, boots: null }
  : { ...setup, build: setup.build.filter((_, i) => i !== index) });

/** Höchstes Level der Rolle: Toplaner erreichen 20, alle anderen 18. */
export const maxLevel = (role) => (role === 'TOP' ? 20 : 18);

/** Wechselt die Rolle und gleicht die Items an; `dropped` sind Item-IDs, für die es danach keinen Platz mehr gibt. */
export function withRole(data, setup, role) {
  const dropped = [];
  let build = setup.build.filter((id) => {
    const item = data.itemById.get(id);
    const fits = (role === 'JUNGLE' || !isJunglePet(item)) && (!role || role === 'UTILITY' || !isSupportItem(item));
    if (!fits) {
      dropped.push(id);
    }
    return fits;
  }).map((id) => itemForRole(data, role, id));
  let boots = setup.boots === null ? null : itemForRole(data, role, setup.boots);
  if (hasBootsSlot(role) && boots === null) {
    const index = build.findIndex((id) => isBoots(data.itemById.get(id)));
    if (index >= 0) {
      boots = build[index];
      build = build.filter((_, i) => i !== index);
    }
  } else if (!hasBootsSlot(role) && boots !== null) {
    if (build.length < MAX_BUILD) {
      build = [...build, boots];
    } else {
      dropped.push(boots);
    }
    boots = null;
  }
  return { setup: { ...setup, role, build: bootsFirst(data, role, build), boots, level: Math.min(setup.level, maxLevel(role)) }, dropped };
}

// ------------------------------------------------------------------ Runenseite

/** Alle gewählten Runen-IDs (ohne Shards). */
export function runePageRunes(page) {
  return [page.keystone, ...page.rows, ...page.secondaryRunes].filter((id) => id !== null && id !== undefined);
}

/** Entfernt nach einem Patch unbekannte Runen und unpassende Shards; ältere oder kaputte Stände werden geleert. */
export function sanitizeRunePage(page, data) {
  if (!page || typeof page !== 'object') {
    return EMPTY_RUNE_PAGE;
  }
  const treeOk = (id) => data.treeById.has(id);
  const runeIn = (id, tree, slot) => {
    const rune = data.runeById.get(id);
    return Boolean(rune) && rune.treeId === tree && (slot === undefined || rune.slot === slot);
  };
  const primary = treeOk(page.primary) ? page.primary : null;
  const secondary = treeOk(page.secondary) && page.secondary !== primary ? page.secondary : null;
  const rows = [0, 1, 2].map((i) => (Array.isArray(page.rows) && runeIn(page.rows[i], primary, i + 1) ? page.rows[i] : null));
  const secondaryRunes = (Array.isArray(page.secondaryRunes) ? page.secondaryRunes : [])
    .filter((id) => runeIn(id, secondary) && data.runeById.get(id).slot > 0).slice(0, 2);
  const rowsData = data.shardRows || [];
  const shards = [0, 1, 2].map((i) => (Array.isArray(page.shards) && (rowsData[i] || []).includes(page.shards[i]) ? page.shards[i] : null));
  const stacks = page.stacks && typeof page.stacks === 'object' ? page.stacks : {};
  return {
    primary, keystone: runeIn(page.keystone, primary, 0) ? page.keystone : null, rows, secondary, secondaryRunes,
    shards, stacks,
  };
}

/** Runenseite aus der Statistik ({@code primary}: Keystone und Reihen, {@code sub}: zwei Runen, {@code shardIds}). */
export function runePageOf(lines, data, stacks = {}) {
  const rune = (id) => data.runeById.get(id);
  const primaryRunes = (lines.primary || []).map(rune).filter(Boolean);
  const keystone = primaryRunes.find((r) => r.slot === 0);
  const primary = keystone ? keystone.treeId : primaryRunes.length ? primaryRunes[0].treeId : null;
  const rows = [1, 2, 3].map((slot) => (primaryRunes.find((r) => r.treeId === primary && r.slot === slot) || { id: null }).id);
  const secondaryRunes = (lines.sub || []).map(rune).filter((r) => r && r.treeId !== primary && r.slot > 0).map((r) => r.id).slice(0, 2);
  const secondary = secondaryRunes.length ? rune(secondaryRunes[0]).treeId : null;
  return sanitizeRunePage({
    primary, keystone: keystone ? keystone.id : null, rows, secondary, secondaryRunes, shards: lines.shardIds || [], stacks,
  }, data);
}

/** Rune, deren Stapel das Backend aus den Items zählt (calc.JackStacks). */
export const JACK_RUNE = 8316;
/** Rune, die nur mit Stiefeln im Build wirkt. */
export const FOOTWEAR_RUNE = 8304;
/** Richten sich ohne eigenen Wert selbst nach dem Leben: Coup de Grace, Cut Down, Last Stand, Overlord's Bloodmail. */
export const AUTOMATIC = new Set([8014, 8017, 8299, 2501]);

/** „5 Stacks (+5 AD | 8 AP)“ aus den Summen des Servers, AD ganzzahlig; ohne Bonus nur die Stacks. */
export const jackText = (totals) => (totals ? `${totals.jackStacks} Stacks${totals.jackAdaptive > 0
  ? ` (+${Math.round(totals.jackAdaptiveAd)} AD | ${totals.jackAdaptive} AP)` : ''}` : '0 Stacks');
