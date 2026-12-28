// Spieldaten laden und den Oberflächen-Zustand speichern: die Stellen, die Build und Favoriten mit prüfen.
import { markBoots } from './build.js';
import { MAX_SUMMONER_FAVORITES, api, clearResponseCache, gamePatch, store, toast } from './core.js';
import { DEFAULTS as DRAFT_DEFAULTS, draftOptionsOf } from './draft-base.js';
import { sanitizeFavoriteInfo, sanitizeFavorites } from './favorites.js';
import { migrateSim, sanitizeSim } from './sim-setup.js';
import { reportUnexpected } from './errors.js';

// ------------------------------------------------------------------ Spieldaten

let announcedPatchChange = null;
let bootstrapLoad = null; // laufendes Laden von `/api/bootstrap`
let wantedVersion = 0; // höchste per `data-changed` gemeldete Version, die während des Ladens ankam

/**
 * Lädt die Spieldaten. Läuft schon ein Laden (z. B. Start und `data-changed` gleichzeitig), kommt kein zweites hinzu;
 * war die gemeldete Version neuer als die geladene, folgt danach genau ein weiteres.
 *
 * @param minVersion per `data-changed` gemeldete Version; 0 = ohne
 */
export function loadData(minVersion = 0) {
  if (bootstrapLoad) {
    wantedVersion = Math.max(wantedVersion, minVersion);
    return bootstrapLoad;
  }
  wantedVersion = 0;
  bootstrapLoad = loadBootstrap().finally(() => {
    bootstrapLoad = null;
    // Nur nachladen, wenn während des Ladens eine neuere Version gemeldet wurde. Ohne Meldung (0) nie: Sonst liefe nach
    // einem fehlgeschlagenen Laden (keine Daten) eine Endlosschleife von Anfragen an.
    if (wantedVersion > 0 && wantedVersion > (store.get().data?.version ?? 0)) {
      loadData(wantedVersion);
    }
  });
  return bootstrapLoad;
}

async function loadBootstrap() {
  try {
    const data = await api.get('/api/bootstrap');
    const current = store.get().data;
    if (current && data.version < current.version) {
      return; // überholte Antwort: Der Store hat schon neuere Spieldaten
    }
    data.championById = new Map(data.champions.map((c) => [c.id, c]));
    data.championByKey = new Map(data.champions.map((c) => [c.key, c]));
    data.itemById = new Map(data.items.map((i) => [i.id, i]));
    markBoots(data);
    data.treeById = new Map(data.runeTrees.map((t) => [t.id, t]));
    data.runeById = new Map();
    data.runeTrees.forEach((t) => t.slots.flat().forEach((r) => data.runeById.set(r.id, r)));
    data.spellById = new Map(data.spells.map((s) => [s.id, s]));
    data.spellByKey = new Map();
    data.spells.forEach((s) => {
      const existing = data.spellByKey.get(s.key);
      if (!existing || (s.classic && !existing.classic)) {
        data.spellByKey.set(s.key, s);
      }
    });
    data.shardById = new Map(data.shards.map((s) => [s.id, s.name]));
    data.shardIcon = new Map(data.shards.map((s) => [s.id, s.icon]));
    data.runeEffectById = new Map((data.runeEffects || []).map((e) => [e.id, e]));
    clearResponseCache();
    // Erster Start nach einem Patchwechsel: einmal je Programmlauf melden.
    if (data.patchChange && announcedPatchChange !== data.patchChange.at) {
      announcedPatchChange = data.patchChange.at;
      toast(`Neuer Patch ${gamePatch(data.patchChange.to)}${data.patchChange.from ? ` (vorher ${gamePatch(data.patchChange.from)})` : ''}: Item- und Runenwerte abgeglichen, Wiki- und Statistikdaten werden neu geladen.`);
    }
    store.set({
      data,
      bootError: null,
      ...simPatch(data),
      status: `Patch ${gamePatch(data.patch)} geladen: ${data.champions.length} Champions`
        + (data.offline ? ' (offline aus dem Cache)' : ''),
    });
  } catch (error) {
    reportUnexpected(error);
    if (store.get().data) {
      store.set({ status: `Fehler: ${error.message}` });
    } else {
      store.set({ bootError: error.message });
    }
  }
}

// ------------------------------------------------------------------ Zustand speichern

let savedState = null; // gelesener Stand, bis der Simulator daraus übernommen ist

/** Simulator-Zustand zu den Spieldaten: beim ersten Mal aus dem gespeicherten Stand, sonst der laufende, neu geprüft. */
function simPatch(data) {
  const sim = store.get().sim ?? savedState?.sim ?? (savedState && migrateSim(savedState, data));
  return sim ? { sim: sanitizeSim(sim, data) } : {};
}

// `build…` und `runePage` stammen aus der Zeit vor dem Simulator und bleiben für den Rückweg auf eine ältere Version liegen.
const PERSISTED = ['theme', 'filter', 'dataSource', 'build', 'buildMode', 'buildBoots', 'buildChampion', 'buildRole', 'runePage', 'sim', 'split', 'prefs', 'summonerRecent', 'summonerFavorites', 'summonerLast', 'favorites', 'favoriteInfo', 'avoid', 'window', 'draftDetailsOpen', 'draftAssessmentOpen', 'draftLanesOpen', 'draftOverviewOpen', 'draftFearlessLocksOpen'];
let saveTimer = null;
let lastSaved = null;

export async function loadUiState() {
  try {
    const saved = await api.get('/api/ui-state');
    const patch = {};
    PERSISTED.forEach((key) => {
      if (saved && saved[key] !== undefined) {
        // Objekte zusammenführen: In älteren Ständen fehlende Felder behalten so ihren Standardwert.
        patch[key] = key === 'prefs' || key === 'dataSource' ? { ...store.get()[key], ...saved[key] } : saved[key];
      }
    });
    if (patch.favorites !== undefined) {
      patch.favorites = sanitizeFavorites(patch.favorites);
    }
    if (patch.favoriteInfo !== undefined) {
      patch.favoriteInfo = sanitizeFavoriteInfo(patch.favoriteInfo, patch.favorites ?? store.get().favorites);
    }
    if (patch.avoid !== undefined) {
      patch.avoid = sanitizeFavorites(patch.avoid);
    }
    if (patch.summonerFavorites !== undefined) {
      patch.summonerFavorites = (Array.isArray(patch.summonerFavorites) ? patch.summonerFavorites : [])
        .filter((f) => f && typeof f.riotId === 'string' && typeof f.platform === 'string').slice(0, MAX_SUMMONER_FAVORITES);
    }
    // Nur die Draft-Optionen kommen zurück: Das Brett startet leer.
    if (saved?.draftOptions) {
      const { views } = store.get();
      patch.views = { ...views, draft: { ...(views.draft || DRAFT_DEFAULTS), ...draftOptionsOf(saved.draftOptions) } };
    }
    // Der Simulator wird erst mit den Spieldaten geprüft (Champions, Items und Runen müssen bekannt sein).
    savedState = saved || {};
    delete patch.sim;
    const { data } = store.get();
    Object.assign(patch, data ? simPatch(data) : {});
    store.set(patch);
  } catch (error) {
    reportUnexpected(error);
    // Ladefehler (z. B. beschädigte Datei): nichts speichern, sonst würde der Standardzustand die Datei überschreiben
    return;
  }
  lastSaved = snapshot();
  store.subscribe(scheduleSave);
  trackWindow();
}

/** Toleranz in Pixeln: Ein maximiertes Fenster ragt unter Windows ein paar Pixel über den Arbeitsbereich. */
const MAXIMIZED_SLACK = 12;
const WINDOW_CHECK_MS = 2000;

/** Aktuelle Fensterlage; bei maximiertem Fenster bleibt die zuletzt freie Größe für das Wiederherstellen erhalten. */
function windowPlacement(previous) {
  const s = window.screen;
  const maximized = window.outerWidth >= s.availWidth - MAXIMIZED_SLACK && window.outerHeight >= s.availHeight - MAXIMIZED_SLACK;
  if (maximized) {
    return { ...(previous || {}), maximized: true };
  }
  return { maximized: false, x: window.screenX, y: window.screenY, width: window.outerWidth, height: window.outerHeight };
}

/**
 * Merkt sich Größe, Position und Maximierung des App-Fensters in `store.window`; `AppWindow` öffnet es beim
 * nächsten Start wieder so. Verschieben löst kein Ereignis aus, daher zusätzlich eine Prüfung alle 2 s; beim
 * Schließen wird sofort gespeichert, weil der Server danach endet.
 */
function trackWindow() {
  const update = () => {
    const previous = store.get().window;
    const next = windowPlacement(previous);
    if (JSON.stringify(next) !== JSON.stringify(previous)) {
      store.set({ window: next });
    }
  };
  update();
  window.addEventListener('resize', update);
  setInterval(update, WINDOW_CHECK_MS);
  window.addEventListener('pagehide', () => {
    update();
    const current = snapshot();
    if (current !== lastSaved) {
      lastSaved = current;
      fetch('/api/ui-state', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: current, keepalive: true }).catch(() => {});
    }
  });
}

function snapshot() {
  const state = store.get();
  // Ohne Spieldaten ist der Simulator noch nicht geladen: Der gespeicherte Stand darf dann nicht verloren gehen.
  return JSON.stringify({
    ...Object.fromEntries(PERSISTED.map((key) => [key, key === 'sim' ? state.sim ?? savedState?.sim : state[key]])),
    draftOptions: draftOptionsOf(state.views.draft),
  });
}

function scheduleSave() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(() => {
    const current = snapshot();
    if (current !== lastSaved) {
      lastSaved = current;
      api.put('/api/ui-state', JSON.parse(current)).catch(() => {});
    }
  }, 500);
}
