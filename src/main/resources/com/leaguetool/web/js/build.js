// Build-Rechner: Items, Rollen-Modus, Runenseite und die Abfragen dazu.
import { useState, useEffect } from '/vendor/htm-preact.js';
import { DRAKES } from './ui.js';
import { EMPTY_RUNE_PAGE, store, toast, useFetch, useStore, ROLES, api, useChampionRole, useStatsUrl, DEFAULT_TARGET } from './core.js';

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

/**
 * Modus des Build-Rechners, höchstens einer aktiv (`store.buildMode`):
 * - `adc`: Boots auf einem festen 7. Platz (`buildBoots`), daneben 6 normale Items.
 * - `mid`: Boots aufgewertet (Stufe 3), beim Ausschalten wieder Stufe 2.
 * - `support`: Support-Item aufgewertet (World Atlas/Runic Compass → Bounty of Worlds), beim Ausschalten zurück
 *   zu World Atlas; eine gewählte Endstufe (z. B. Bloodsong) bleibt.
 * - `jungle`: Nur hier darf ein Jungle-Pet in den Build (eins). Es kommt nie von selbst hinein, weil es sich im
 *   Spielverlauf auflöst und den Platz freigibt; beim Ausschalten wird es entfernt.
 */
export const BUILD_MODES = [
  { value: 'jungle', label: 'Jungle' }, { value: 'mid', label: 'Mid' }, { value: 'adc', label: 'ADC' },
  { value: 'support', label: 'Support' },
];

/** Jungle-Pet (Scorchclaw Pup, Gustwalker Hatchling, Mosstomper Seedling): Rift-Item nur mit der Kategorie „Jungle“. */
export function isJunglePet(item) {
  return Boolean(item && item.rift && item.tags.length === 1 && item.tags[0] === 'Jungle');
}

/** Alle Items des Builds für die Berechnung: die normalen Plätze, beim ADC dazu der Boots-Platz. */
function buildItems(state) {
  return state.buildMode === 'adc' && state.buildBoots !== null ? [...state.build, state.buildBoots] : state.build;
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

/** Item-ID passend zum Modus: Boots als Mid aufgewertet, sonst Stufe 2; Support-Item als Support aufgewertet. */
function itemForMode(data, mode, id) {
  const boots = (mode === 'mid' ? bootsUpgrade(data, id) : bootsDowngrade(data, id)) ?? id;
  return (mode === 'support' ? supportUpgrade(data, boots) : supportDowngrade(data, boots)) ?? boots;
}

/** Modus nach dem Hinzufügen: ein Support-Item schaltet Support ein (aufgewertete Boots gibt es nur mit Mid). */
function modeAfterAdding(state, item) {
  return isSupportItem(item) ? 'support' : state.buildMode;
}

/** Aufgewertete Boots (Stufe 3) nur im Modus Mid, egal ob von der Rolle oder von Hand eingeschaltet. */
export const upgradedBootsLocked = (state, item) => Boolean(state.data && item)
  && state.buildMode !== 'mid' && bootsDowngrade(state.data, item.id) !== null;

/** Mit Build-Champion nur als Support Support-Items (unbekannte Rolle zählt nicht als Support); ohne Champion frei. */
export const supportLocked = (state) => Boolean(state.buildChampion) && state.buildRole !== 'UTILITY';

/** Ob das Item noch in den Build passt (beim ADC kommen Boots auf ihren eigenen Platz). */
export function canAddToBuild(state, item) {
  // Boots, Support-Item und Jungle-Pet je höchstens einmal (auch über den Boots-Platz des ADC hinweg).
  const has = (test) => buildItems(state).some((id) => test(state.data.itemById.get(id)));
  // Trinkets und Verbrauchsgegenstände nie; fertige Items je höchstens einmal (Komponenten dürfen doppelt sein).
  if (!item || item.tags.includes('Trinket') || item.tags.includes('Consumable')
    || (item.completed && has((other) => other && other.id === item.id))) {
    return false;
  }
  if ((isBoots(item) && has(isBoots)) || (isSupportItem(item) && has(isSupportItem))) {
    return false;
  }
  if ((isSupportItem(item) && supportLocked(state)) || upgradedBootsLocked(state, item)) {
    return false;
  }
  if (isJunglePet(item)) {
    return state.buildMode === 'jungle' && state.build.length < MAX_BUILD && !has(isJunglePet);
  }
  const mode = modeAfterAdding(state, item);
  if (mode === 'adc' && isBoots(item)) {
    return state.buildBoots === null;
  }
  // Verlässt das Hinzufügen den ADC-Modus, wandern die Boots vom 7. Platz auf einen normalen Platz.
  const carried = state.buildMode === 'adc' && mode !== 'adc' && state.buildBoots !== null ? 1 : 0;
  return state.build.length + carried < MAX_BUILD;
}

/**
 * Setzt den Modus ({@code ''} = keiner) und gleicht die Items an: Boots und Support-Item in die passende Stufe,
 * beim ADC die ersten Boots auf den 7. Platz. Ohne ADC kommen Boots vom 7. Platz auf einen freien normalen Platz,
 * sonst fallen sie weg (Hinweis).
 */
export function setBuildMode(mode) {
  const state = store.get();
  const { data } = state;
  if (!data) {
    store.set({ buildMode: mode });
    return;
  }
  let build = state.build.map((id) => itemForMode(data, mode, id))
    .filter((id) => mode === 'jungle' || !isJunglePet(data.itemById.get(id))); // Pet nur im Jungle-Modus
  let boots = state.buildBoots === null ? null : itemForMode(data, mode, state.buildBoots);
  let dropped = null;
  if (mode === 'adc' && boots === null) {
    const index = build.findIndex((id) => isBoots(data.itemById.get(id)));
    if (index >= 0) {
      boots = build[index];
      build = build.filter((_, i) => i !== index);
    }
  } else if (mode !== 'adc' && boots !== null) {
    if (build.length < MAX_BUILD) {
      build = [...build, boots];
    } else {
      dropped = boots;
    }
    boots = null;
  }
  store.set({ buildMode: mode, build, buildBoots: boots });
  if (dropped !== null) {
    toast(`${data.itemById.get(dropped).name} entfernt: Ohne ADC ist kein Platz für ein 7. Item.`);
  }
}

const ROLE_MODES = { TOP: '', JUNGLE: 'jungle', MIDDLE: 'mid', BOTTOM: 'adc', UTILITY: 'support' };

/** Modus des Build-Rechners zu einer Rolle (Top und unbekannt: keiner). */
export const modeForRole = (role) => ROLE_MODES[role] || '';

/** Rolle zu einem Modus; ohne Modus leer (Top oder keine Rolle). */
export const roleForMode = (mode) => (mode ? Object.keys(ROLE_MODES).find((role) => ROLE_MODES[role] === mode) || '' : '');

/**
 * Wendet die Rolle des Build-Champions an, nur wenn sie sich geändert hat (so bleibt ein von Hand umgelegter
 * Schalter stehen): ADC, Mid, Support und Jungle schalten ihren Modus ein, Top alle aus. Leer = Rolle unbekannt:
 * mit Champion alle aus, ohne Champion bleibt der Modus. Ist der Champion danach kein Support, fliegen Support-Items aus dem Build.
 */
function applyBuildRole(role) {
  const state = store.get();
  if (!state.data) {
    return;
  }
  // Unbekannte Rolle mit Champion wird bei jedem Champion- oder Rollenwechsel angewendet (Schalter aus).
  if (role !== state.buildRole || (!role && state.buildChampion)) {
    store.set({ buildRole: role });
    // Mit Champion, aber unbekannter Rolle gehen alle Schalter aus; ohne Champion bleibt der Modus.
    const mode = role ? ROLE_MODES[role] : state.buildChampion ? '' : state.buildMode;
    if (mode !== state.buildMode) {
      setBuildMode(mode);
    }
  }
  const current = store.get();
  if (supportLocked(current)) {
    const removed = current.build.filter((id) => isSupportItem(current.data.itemById.get(id)));
    if (removed.length) {
      store.set({ build: current.build.filter((id) => !removed.includes(id)) });
      toast(`${removed.map((id) => current.data.itemById.get(id).name).join(', ')} entfernt: Support-Items nur in der Rolle Support.`);
    }
  }
}

export function addToBuild(rawId) {
  const state = store.get();
  const raw = state.data && state.data.itemById.get(rawId);
  if (!raw || !canAddToBuild(state, raw)) {
    return;
  }
  const mode = modeAfterAdding(state, raw);
  if (mode !== state.buildMode) {
    setBuildMode(mode);
  }
  const current = store.get();
  const id = itemForMode(current.data, mode, rawId);
  if (mode === 'adc' && isBoots(current.data.itemById.get(id))) {
    store.set({ buildBoots: id });
  } else {
    store.set({ build: [...current.build, id] });
  }
}

/** Entfernt das Item an Position {@code index} der normalen Plätze oder mit {@code 'boots'} den Boots-Platz. */
export function removeFromBuild(index) {
  if (index === 'boots') {
    store.set({ buildBoots: null });
  } else {
    store.set({ build: store.get().build.filter((_, i) => i !== index) });
  }
}

/** Verschiebt das Item an Position {@code from} auf Position {@code to} (hinter das Ende = ans Ende). */
export function moveInBuild(from, to) {
  const build = [...store.get().build];
  if (from < 0 || from >= build.length) {
    return;
  }
  const [id] = build.splice(from, 1);
  build.splice(Math.max(0, Math.min(to, build.length)), 0, id);
  store.set({ build });
}

// ------------------------------------------------------------------ Runenseite des Build-Rechners
// Leere Seite: EMPTY_RUNE_PAGE (oben beim Store).

export function setRunePage(patch) {
  store.set({ runePage: { ...store.get().runePage, ...patch } });
}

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

/** Nur die Form prüfen (vor dem Laden der Spieldaten); die Inhalte prüft {@link sanitizeRunePage}. */
export function shapeRunePage(page) {
  if (!page || typeof page !== 'object') {
    return EMPTY_RUNE_PAGE;
  }
  const ids = (list, length) => Array.from({ length }, (_, i) => (Array.isArray(list) && Number.isInteger(list[i]) ? list[i] : null));
  return {
    primary: Number.isInteger(page.primary) ? page.primary : null,
    keystone: Number.isInteger(page.keystone) ? page.keystone : null,
    rows: ids(page.rows, 3),
    secondary: Number.isInteger(page.secondary) ? page.secondary : null,
    secondaryRunes: ids(page.secondaryRunes, 2).filter((id) => id !== null),
    shards: ids(page.shards, 3),
    stacks: page.stacks && typeof page.stacks === 'object' ? page.stacks : {},
  };
}

/**
 * Übernimmt eine Runenseite aus der Statistik ({@code primary}: Keystone und Reihen, {@code sub}: zwei Runen,
 * {@code shardIds}) in den Build-Rechner. Eingestellte Stapel bleiben erhalten. Mit {@code champion} wird er zum
 * Build-Champion; seine Rolle folgt daraus wie in der Statistik (Hand-Rolle, Rollenfilter, häufigste Rolle).
 */
export function importRunePage(lines, champion) {
  if (champion) {
    store.set({ buildChampion: String(champion.key) });
  }
  const { data, runePage } = store.get();
  const rune = (id) => data.runeById.get(id);
  const primaryRunes = (lines.primary || []).map(rune).filter(Boolean);
  const keystone = primaryRunes.find((r) => r.slot === 0);
  const primary = keystone ? keystone.treeId : primaryRunes.length ? primaryRunes[0].treeId : null;
  const rows = [1, 2, 3].map((slot) => (primaryRunes.find((r) => r.treeId === primary && r.slot === slot) || { id: null }).id);
  const secondaryRunes = (lines.sub || []).map(rune).filter((r) => r && r.treeId !== primary && r.slot > 0).map((r) => r.id).slice(0, 2);
  const secondary = secondaryRunes.length ? rune(secondaryRunes[0]).treeId : null;
  store.set({
    runePage: sanitizeRunePage({
      primary, keystone: keystone ? keystone.id : null, rows, secondary, secondaryRunes,
      shards: lines.shardIds || [], stacks: runePage.stacks,
    }, data),
  });
  toast(champion ? `Runenseite und ${champion.name} in den Build-Rechner übernommen` : 'Runenseite in den Build-Rechner übernommen');
}

/** Rune, deren Stapel das Backend aus den Items zählt (calc.JackStacks). */
export const JACK_RUNE = 8316;
/** Rune, die nur mit Stiefeln im Build wirkt. */
export const FOOTWEAR_RUNE = 8304;
/** „5 Stacks (+5 AD | 8 AP)“ aus der Antwort von {@code /api/build}, AD ganzzahlig; ohne Bonus nur die Stacks. */
export const jackText = (totals) => (totals ? `${totals.jackStacks} Stacks${totals.jackAdaptive > 0 ? ` (+${Math.round(totals.jackAdaptiveAd)} AD | ${totals.jackAdaptive} AP)` : ''}` : '0 Stacks');

/** Abfrage für Build-Endpunkte: Items plus Runenseite ({@code runes}, {@code shards}, {@code stacks}). */
export function buildQuery(build, page) {
  const runes = runePageRunes(page);
  const shards = page.shards.filter((id) => id !== null);
  // Stapel gelten für Runen und für stapelnde Items (Dark Seal, Mejai's) im Build.
  // Weitere Regler eines Items liegen bei Item-ID + 1 000 000 je Regler.
  const active = new Set([...runes, ...build].map(Number));
  const stacks = Object.keys(page.stacks).map(Number).filter((key) => active.has(key % 1000000) && page.stacks[key] > 0)
    .map((key) => `${key}:${page.stacks[key]}`);
  const parts = [`items=${build.join(',')}`];
  if (runes.length) {
    parts.push(`runes=${runes.join(',')}`);
  }
  // Shards nur vollständig: die Reihenfolge entscheidet über die Reihe.
  if (shards.length === 3) {
    parts.push(`shards=${shards.join(',')}`);
  }
  if (stacks.length) {
    parts.push(`stacks=${stacks.join(',')}`);
  }
  return parts.join('&');
}

/** Beschwörerzauber, Drachen und Baron aus `prefs.buffs`; nur was eingeschaltet ist. */
function buffQuery(buffs) {
  const drakes = buffs.drakes || {};
  const parts = [];
  if (buffs.spells && buffs.spells.length) parts.push(`spells=${buffs.spells.join(',')}`);
  if (DRAKES.some((d) => drakes[d])) parts.push(`drakes=${DRAKES.map((d) => drakes[d] || 0).join(',')}`);
  if (buffs.baron) parts.push(`baron=${buffs.baronMinute || 25}`);
  if (buffs.elder) parts.push(`elder=${buffs.elderMinute || 35}`);
  return parts.map((p) => `&${p}`).join('');
}

/** {@link buildQuery} mit dem aktuellen Build und der Runenseite aus dem Store. */
export function useBuildQuery() {
  const page = useStore((s) => s.runePage);
  const saved = useStore((s) => s.prefs.target);
  const target = { ...DEFAULT_TARGET, ...saved };
  const query = buildQuery(useBuildItems(), page);
  const fight = useStore((s) => s.prefs.fightSeconds) || 0;
  const buffs = buffQuery(useStore((s) => s.prefs.buffs) || {});
  const withTarget = (target.on
    ? `${query}&target=${target.bonusHp},${target.armor},${target.mr},${target.maxHp},${target.hpPct}` : query) + buffs;
  return fight ? `${withTarget}&fight=${fight}` : withTarget;
}

/** Summen des Backends zu den Items eines Builds; `null`, solange nichts da ist. */
export function useBuildTotals(items) {
  return useFetch(items.length ? `/api/build?items=${items.join(',')}` : null, { keep: true }).data;
}

/** Item-IDs des Builds für Berechnung und Anzeige (beim ADC mit Boots-Platz am Ende). */
export function useBuildItems() {
  const build = useStore((s) => s.build);
  const mode = useStore((s) => s.buildMode);
  const boots = useStore((s) => s.buildBoots);
  return buildItems({ build, buildMode: mode, buildBoots: boots });
}

// Beschriftung der Lolalytics-Lane (`counters.lane` im Report) → Rollenwert.
const LANE_ROLES = Object.fromEntries(ROLES.map((r) => [r.label, r.value]));

/** Champion, auf den der Build angewendet wird ({@code store.buildChampion}), oder {@code null}. */
export function useBuildChampion(data) {
  const championKey = useStore((s) => s.buildChampion);
  return championKey && data ? data.champions.find((c) => String(c.key) === championKey) || null : null;
}

/**
 * Hält den Modus des Build-Rechners zur Rolle des Build-Champions passend, in jeder Ansicht (liegt im App-Rahmen),
 * damit eine geänderte Rolle im Champions-Tab sofort wirkt. Rolle: von Hand gewählt (geteilt mit dem
 * Champions-Tab), sonst Rollenfilter, sonst die häufigste Rolle aus dem Lolalytics-Cache. Der Cache wird nur
 * gelesen (`cachedOnly=1`, frischer Report, sonst Lane aus veralteter Tierliste): Hier geht nie ein Abruf an
 * Lolalytics (Nutzervorgabe).
 * Die automatische Rolle steht für die Anzeige in {@code store.buildAuto}.
 */
export function BuildRoleSync() {
  const data = useStore((s) => s.data);
  const champion = useBuildChampion(data);
  const roleState = useChampionRole(champion ? champion.key : null);

  const statsUrl = useStatsUrl(champion && !roleState.role ? `/api/stats/report/${champion.key}` : null, '');
  const reportUrl = statsUrl && `${statsUrl}&cachedOnly=1`;
  const [auto, setAuto] = useState({ url: null, role: '' });
  useEffect(() => {
    if (!reportUrl) {
      return undefined;
    }
    let stale = false;
    const done = (role) => !stale && setAuto({ url: reportUrl, role });
    // Ohne frischen Report ({cached: false}) gilt die häufigste Lane aus einer gecachten, auch veralteten Tierliste
    // (`lane`, ohne Abruf); ohne beides oder mit abgeschaltetem Lolalytics bleibt die Rolle unbekannt.
    api.get(reportUrl).then((report) => done(LANE_ROLES[report && ((report.counters && report.counters.lane) || report.lane)] || ''), () => done(''));
    return () => { stale = true; };
  }, [reportUrl]);
  const autoKnown = !reportUrl || auto.url === reportUrl;
  const autoRole = reportUrl && autoKnown ? auto.role : '';
  const role = roleState.role || autoRole;

  useEffect(() => {
    store.set({ buildAuto: { known: autoKnown, role: autoRole } });
  }, [autoKnown, autoRole]);
  // Erst anwenden, wenn die Rolle zum aktuellen Champion feststeht (sonst kippt der Schalter kurz um).
  useEffect(() => {
    if (autoKnown) {
      applyBuildRole(champion ? role : '');
    }
  }, [champion ? champion.key : null, role, autoKnown]);
  return null;
}
