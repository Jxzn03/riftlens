// Kern der Oberfläche: Store, API-Zugriff, Routing, Formatierung.
import { useState, useEffect, useLayoutEffect, useRef, useReducer, useMemo } from '/vendor/htm-preact.js';

// ------------------------------------------------------------------ Store

function createStore(initial) {
  let state = initial;
  const listeners = new Set();
  return {
    get: () => state,
    set(patch) {
      state = { ...state, ...patch };
      listeners.forEach((l) => l());
    },
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
  };
}

/**
 * Leere Runenseite: Primärbaum mit Keystone und drei Reihen, Sekundärbaum mit zwei Runen aus verschiedenen Reihen,
 * drei Shards und Stapel/Schalter je Rune (Werte siehe calc.RuneEffects).
 */
export const EMPTY_RUNE_PAGE = Object.freeze({
  primary: null, keystone: null, rows: [null, null, null], secondary: null, secondaryRunes: [],
  shards: [null, null, null], stacks: {},
});

export const store = createStore({
  data: null,
  bootError: null,
  route: { view: 'champions', id: null },
  theme: 'dark',
  filter: { role: '' },
  dataSource: { period: '30', tier: 'emerald_plus' },
  avgWinRate: null,
  summonerRecent: [],
  summonerFavorites: [], // gemerkte fremde Summoner {riotId, platform}: bleiben in der Schnellwahl, fallen nie heraus
  summonerLast: null, // zuletzt gesuchter Summoner mit Matchanzahl und Auswertungsfenster
  summonerProgress: null,
  summonerLoading: false, // Summoner-Abfrage läuft (Statusleiste zeigt Fortschritt und „Abbrechen“)
  summonerCancelling: false,
  riotWaitUntil: 0, // Zeitpunkt (ms), bis zu dem Riots Rate-Limit Anfragen aufhält (Ereignis `riot-wait`)
  draftProgress: null,
  build: [],
  buildMode: '', // '' | 'adc' | 'mid' | 'support', siehe BUILD_MODES
  buildBoots: null, // Boots-Platz im ADC-Modus
  buildChampion: null, // Champion-Key, auf den der Build angewendet wird (bestimmt die Rolle)
  buildRole: '', // zuletzt angewendete Rolle des Build-Champions (setzt den Modus)
  buildAuto: { known: true, role: '' }, // automatische Rolle des Build-Champions aus dem Cache (BuildRoleSync)
  runePage: EMPTY_RUNE_PAGE,
  split: {},
  prefs: { level: 1, haste: 0, previewLevel: 11, advancedTips: false },
  favorites: [], // Champion-Keys des eigenen Pools, nur lokal gespeichert
  favoriteInfo: {}, // je Favorit (Champion-Key) feste Rollen, „Üben“ und „Off-Meta“, nur lokal gespeichert
  avoid: [], // Marvins-Liste: Champion-Keys, die man besser nicht spielt (Draft-Optionen), nur lokal gespeichert
  views: {},
  busy: 0,
  status: '',
  dialog: null,
  confirm: null, // offene Rückfrage von `confirmDialog` (ui.js)
  palette: false,
  connected: true,
  lcu: null, // Stand des Client-Abgleichs (`/api/lcu`, Ereignis `lcu`)
  window: null, // Fensterlage, gesetzt von trackWindow
  // draftDetailsOpen, draftOverviewOpen, draftFearlessLocksOpen fehlen bewusst: draft.js unterscheidet undefined (Standard) von false.
  toast: null,
  update: null, // Stand der Update-Prüfung (`/api/update`)
  releaseNotes: null, // geöffnete Versionshinweise: { mode: 'new' | 'history', current, releases }
});

/** Abonniert einen Ausschnitt des Stores; rendert nur neu, wenn sich dieser Ausschnitt ändert. */
export function useStore(selector) {
  const [, force] = useReducer((x) => x + 1, 0);
  const selectorRef = useRef(selector);
  selectorRef.current = selector;
  const valueRef = useRef();
  valueRef.current = selector(store.get());
  useLayoutEffect(() => {
    const check = () => {
      const next = selectorRef.current(store.get());
      if (!Object.is(next, valueRef.current)) {
        valueRef.current = next;
        force();
      }
    };
    const unsubscribe = store.subscribe(check);
    // Änderungen zwischen Rendern und Abonnieren nachholen (z. B. sehr schnelle lokale Antworten).
    check();
    return unsubscribe;
  }, []);
  return valueRef.current;
}

/** Zustand einer Ansicht (Suche, Filter, Sortierung), der beim Wechsel der Ansicht erhalten bleibt. */
export function useViewState(name, defaults) {
  const state = useStore((s) => s.views[name]) || defaults;
  const update = (patch) => {
    const views = store.get().views;
    store.set({ views: { ...views, [name]: { ...(views[name] || defaults), ...patch } } });
  };
  return [state, update];
}

// ------------------------------------------------------------------ API

let pending = 0;

function setBusy(delta) {
  pending += delta;
  store.set({ busy: pending });
}

async function request(method, url, body, signal) {
  setBusy(1);
  try {
    const options = { method, signal };
    if (body !== undefined) {
      options.headers = { 'Content-Type': 'application/json' };
      options.body = JSON.stringify(body);
    }
    const response = await fetch(url, options);
    const text = await response.text();
    let json = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch {
      json = null;
    }
    if (!response.ok) {
      const error = new Error((json && json.error) || `HTTP ${response.status}`);
      error.status = response.status;
      throw error;
    }
    return json;
  } finally {
    setBusy(-1);
  }
}

export const api = {
  get: (url, signal) => request('GET', url, undefined, signal),
  post: (url, body = {}, signal) => request('POST', url, body, signal),
  put: (url, body) => request('PUT', url, body),
  del: (url) => request('DELETE', url),
};

// Antworten bleiben im Speicher: Zurückwechseln in eine Ansicht braucht keine Anfrage.
const responseCache = new Map();
const CACHE_LIMIT = 300;
// Zählt das Leeren des Speichers (neue Spieldaten): Antworten auf Anfragen von davor werden nicht mehr gemerkt.
let cacheGeneration = 0;
// Lolalytics-Antworten (Nutzervorgabe) und die Einstellungen werden bei neuen Spieldaten nicht von selbst neu angefragt.
const NO_REFRESH = /^\/api\/(stats\/|settings)/;
const NO_URL = Symbol('keine URL'); // Startwert für „letzte URL“ in useFetch

export function clearResponseCache() {
  responseCache.clear();
  cacheGeneration += 1;
}

/** Legt eine Antwort ab; ist der Speicher voll, fällt die am längsten nicht gebrauchte heraus (LRU). */
function remember(url, value) {
  responseCache.delete(url);
  if (responseCache.size >= CACHE_LIMIT) {
    responseCache.delete(responseCache.keys().next().value);
  }
  responseCache.set(url, value);
}

/** Antwort aus dem Speicher, als zuletzt gebraucht markiert; {@code undefined}, wenn sie fehlt. */
function cached(url) {
  if (!responseCache.has(url)) {
    return undefined;
  }
  const value = responseCache.get(url);
  responseCache.delete(url);
  responseCache.set(url, value);
  return value;
}

/**
 * Laufende GET-Anfragen je URL: Gleichzeitige Nutzer derselben URL (z. B. `/api/stats/meta` in Kopfleiste und
 * Rollenwahl) teilen sich eine Anfrage. Abgebrochen wird sie erst, wenn niemand mehr wartet.
 */
const inflight = new Map();

function sharedGet(url) {
  let entry = inflight.get(url);
  if (!entry || (entry.generation !== cacheGeneration && !NO_REFRESH.test(url))) {
    const controller = new AbortController();
    const generation = cacheGeneration;
    const done = () => {
      if (inflight.get(url) === entry) {
        inflight.delete(url);
      }
    };
    entry = { controller, generation, users: 0 };
    entry.promise = api.get(url, controller.signal).then((data) => {
      done();
      // Eine Antwort von vor dem Leeren (alte Spieldaten) nicht mehr ablegen; Lolalytics-Antworten wie bisher schon.
      if (generation === cacheGeneration || NO_REFRESH.test(url)) {
        remember(url, data);
      }
      return data;
    }, (error) => {
      done();
      throw error;
    });
    inflight.set(url, entry);
  }
  const shared = entry;
  shared.users += 1;
  let released = false;
  return {
    promise: shared.promise,
    release() {
      if (released) {
        return;
      }
      released = true;
      shared.users -= 1;
      if (shared.users === 0) {
        if (inflight.get(url) === shared) {
          inflight.delete(url);
        }
        shared.controller.abort();
      }
    },
  };
}

/** Stand von {@link useFetch} für {@code url} ohne laufende Anfrage: aus dem Speicher oder leer. */
function settledState(url) {
  if (!url) {
    return { url, data: null, error: null, loading: false };
  }
  return responseCache.has(url) ? { url, data: cached(url), error: null, loading: false } : null;
}

/**
 * Lädt {@code url} und verwirft überholte Antworten.
 * keep: zeigt bis zum Eintreffen der neuen Antwort weiter die alten Daten (kein Flackern).
 * Nach neuen Spieldaten (`data.version`, z. B. andere Sprache oder Patch) fragt es dieselbe URL neu an und zeigt bis
 * dahin die bisherige Antwort; Statistik-URLs ({@link NO_REFRESH}) bleiben, wie sie sind.
 */
export function useFetch(url, { keep = false } = {}) {
  const version = useStore((s) => (url && !NO_REFRESH.test(url) ? s.data?.version ?? 0 : 0));
  const [state, setState] = useState(() => settledState(url) || { url, data: null, error: null, loading: true });
  const lastUrl = useRef(NO_URL);
  // Neue URL: Der Stand gilt schon in diesem Rendern (Treffer aus dem Speicher sofort, sonst „lädt“), nicht erst nach
  // dem Effekt. Sonst stünden einen Frame lang die Daten der vorigen URL da.
  let current = state;
  if (state.url !== url) {
    current = settledState(url) || { url, data: keep ? state.data : null, error: null, loading: true };
  } else if (url) {
    cached(url); // angezeigte Antworten gelten als gebraucht und fallen zuletzt aus dem Speicher
  }
  useEffect(() => {
    // Gleiche URL wie beim letzten Lauf: Nur die Spieldaten sind neu, die alte Antwort bleibt bis zur neuen stehen.
    const refresh = lastUrl.current === url;
    lastUrl.current = url;
    const settled = settledState(url);
    if (settled) {
      // Steht schon genau so da (z. B. Treffer beim Montieren): kein zusätzliches Rendern.
      setState((previous) => (previous.url === url && previous.data === settled.data && !previous.loading && !previous.error
        ? previous : settled));
      return undefined;
    }
    let cancelled = false;
    setState((previous) => ({ url, data: keep || refresh ? previous.data : null, error: null, loading: true }));
    const { promise, release } = sharedGet(url);
    promise.then((data) => {
      if (!cancelled) {
        setState({ url, data, error: null, loading: false });
      }
    }, (error) => {
      if (!cancelled) {
        setState({ url, data: null, error, loading: false });
      }
    });
    return () => {
      cancelled = true;
      release();
    };
  }, [url, version]);
  return current;
}

/**
 * Aktuelle Statistik-URL, die sich mit Rolle, Zeitraum und Rang-Bereich ändert. Die URL ist auch der Cache-Schlüssel
 * von {@link useFetch}: Reihenfolge der Parameter nicht ändern.
 *
 * @param role Rolle statt des Rollenfilters (z. B. die Rolle eines Champions); weggelassen = Rollenfilter
 */
export function useStatsUrl(path, role) {
  const filter = useStore((s) => s.filter);
  const dataSource = useStore((s) => s.dataSource);
  if (!path) {
    return null;
  }
  return statsUrlOf(path, role === undefined ? filter.role : role, dataSource);
}

function statsUrlOf(path, role, dataSource) {
  const params = new URLSearchParams({ role, period: dataSource.period, laTier: dataSource.tier });
  return `${path}?${params}`;
}

const CHAMPION_ROLES = 'champion-roles';

/**
 * Rolle eines Champions für Vorschau und Fähigkeiten. Von Hand gewählt (je Champion gespeichert) oder automatisch:
 * dann gilt der Rollenfilter und ohne Filter die häufigste Rolle laut Lolalytics.
 *
 * @returns {{ role: string, chosen: string, setRole: (role: string) => void }} role leer = häufigste Rolle
 */
export function useChampionRole(championKey) {
  const roles = useStore((s) => s.views[CHAMPION_ROLES]) || {};
  const filterRole = useStore((s) => s.filter.role);
  const chosen = roles[championKey] || '';
  const setRole = (role) => {
    const views = store.get().views;
    const next = { ...(views[CHAMPION_ROLES] || {}) };
    if (role) {
      next[championKey] = role;
    } else {
      delete next[championKey];
    }
    store.set({ views: { ...views, [CHAMPION_ROLES]: next } });
  };
  return { role: chosen || filterRole || '', chosen, setRole };
}

/** Wie {@link useStatsUrl}, aber mit der Rolle des Champions statt des Rollenfilters. */
export function useChampionStatsUrl(path, role) {
  return useStatsUrl(path, role || '');
}

/**
 * Farbklasse einer Winrate: um den Durchschnitt des gewählten Rang-Bereichs, ±1 Punkt, weil die Winrates in den
 * großen Datensätzen eng beieinanderliegen.
 */
export function useWinRateClass() {
  const average = useStore((s) => s.avgWinRate);
  return (value) => {
    if (average === null) {
      return '';
    }
    return value >= average + 0.01 ? 'good' : value < average - 0.01 ? 'bad' : '';
  };
}

/** Rang-Bereiche von Lolalytics, von niedrig nach hoch. */
export const TIERS = [
  { value: 'all', label: 'Alle Ränge' },
  { value: 'iron', label: 'Iron' },
  { value: 'bronze', label: 'Bronze' },
  { value: 'silver', label: 'Silver' },
  { value: 'gold', label: 'Gold' },
  { value: 'gold_plus', label: 'Gold+' },
  { value: 'platinum', label: 'Platinum' },
  { value: 'platinum_plus', label: 'Platinum+' },
  { value: 'emerald', label: 'Emerald' },
  { value: 'emerald_plus', label: 'Emerald+' },
  { value: 'diamond', label: 'Diamond' },
  { value: 'diamond_plus', label: 'Diamond+' },
  { value: 'd2_plus', label: 'Diamond 2+' },
  { value: 'master_plus', label: 'Master+' },
  { value: 'grandmaster', label: 'Grandmaster' },
  { value: 'challenger', label: 'Challenger' },
];

/** Kurzbeschreibung des gewählten Datensatzes für Kartenköpfe. */
export function useSourceLabel(fixedPeriod) {
  const source = useStore((s) => s.dataSource);
  const tier = source.tier;
  // Feste Zeiträume für Daten, die es nur so gibt (Team-Werte der Pairings: immer '30').
  const period = fixedPeriod || source.period;
  const tierLabel = (TIERS.find((t) => t.value === tier) || TIERS[9]).label;
  return `Lolalytics · ${tierLabel} · ${period === '30' ? '30 Tage' : 'letzter Patch'}`;
}

/**
 * Verzögert das Laden noch nicht vorhandener Antworten. So löst schnelles Durchklicken der Liste keine Abrufe für
 * jeden Zwischenstand aus (Lolalytics wird höchstens alle 2 Sekunden angefragt). Liefert bis dahin {@code null}.
 *
 * cachedUrl: optional die URL einer Anfrage, die nur aus dem Cache des Backends antwortet (ohne Abruf, sonst
 * `{ cached: false }`). Sie läuft parallel zur unveränderten Wartezeit; trifft sie, gilt ihre Antwort als die von url.
 */
export function useDeferredUrl(url, delay, cachedUrl) {
  const ready = !delay || !url || responseCache.has(url);
  const [value, setValue] = useState(ready ? url : null);
  useEffect(() => {
    if (ready) {
      setValue(url);
      return undefined;
    }
    setValue(null);
    const controller = new AbortController();
    const timer = setTimeout(() => {
      controller.abort();
      setValue(url);
    }, delay);
    if (cachedUrl) {
      api.get(cachedUrl, controller.signal).then((data) => {
        if (!controller.signal.aborted && data && data.cached !== false) {
          clearTimeout(timer);
          remember(url, data);
          setValue(url);
        }
      }).catch(() => {});
    }
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [url, delay]);
  return value;
}

/**
 * {@code true}, sobald die Ansicht {@code delay} ms steht oder die Antwort auf {@code url} schon im Speicher liegt. So
 * löst schnelles Durchklicken der Liste keine Wiki-Abrufe für jeden Zwischenstand aus. Gilt nur für den ersten Abruf
 * nach dem Montieren; spätere URL-Wechsel (z. B. Level) laden sofort.
 */
export function useSettled(url, delay) {
  const [settled, setSettled] = useState(() => !url || responseCache.has(url));
  useEffect(() => {
    if (settled) {
      return undefined;
    }
    const timer = setTimeout(() => setSettled(true), delay);
    return () => clearTimeout(timer);
  }, []);
  return settled;
}

// ------------------------------------------------------------------ Programm-Update

let manualUpdateCheck = false;

/** Update-Stand aus `/api/update` oder dem Ereignis `update`; ältere Stände (kleinere `seq`) werden verworfen. */
export function setUpdate(update) {
  const previous = store.get().update;
  if (!update || (previous && update.seq < previous.seq)) {
    return;
  }
  store.set({ update });
  if (previous?.phase === 'checking' && update.phase === 'idle' && manualUpdateCheck) {
    manualUpdateCheck = false;
    if (update.errorKind === 'check') {
      toast(update.error, 'error');
    } else {
      toast(update.available ? `RiftLens ${update.latest.version} ist verfügbar.` : `RiftLens ${update.current} ist die neueste Version.`);
    }
  } else if (previous?.phase !== 'idle' && update.phase === 'idle' && update.errorKind === 'install' && previous?.error !== update.error) {
    toast(update.error, 'error');
  }
}

// ------------------------------------------------------------------ Versionshinweise

/**
 * Zeigt beim Start einmal die Hinweise der Versionen, die seit dem letzten Start neu sind (nach einem Update). Wird
 * vor den Icons angefragt, sonst wartet die Anfrage hinter ihnen; der Dialog erscheint mit der fertigen Oberfläche.
 */
export function showNewReleaseNotes() {
  return api.get('/api/release-notes').then((notes) => {
    const fresh = notes.releases.filter((r) => notes.unseen.includes(r.version));
    if (fresh.length > 0) {
      store.set({ releaseNotes: { mode: 'new', current: notes.current, releases: fresh } });
    }
  }).catch(() => {});
}

/** Öffnet den Verlauf aller Versionshinweise (aus dem Popup heraus gelten dessen Hinweise als gezeigt). */
export function showReleaseHistory() {
  if (store.get().releaseNotes?.mode === 'new') {
    api.post('/api/release-notes/seen').catch(() => {});
  }
  return api.get('/api/release-notes').then((notes) => {
    store.set({ releaseNotes: { mode: 'history', current: notes.current, releases: notes.releases } });
  }).catch((e) => toast(`Versionshinweise nicht verfügbar: ${e.message}`, 'error'));
}

/** Schließt die Versionshinweise; nach dem Popup gelten sie als gezeigt. */
export function closeReleaseNotes() {
  const open = store.get().releaseNotes;
  store.set({ releaseNotes: null });
  if (open?.mode === 'new') {
    api.post('/api/release-notes/seen').catch(() => {});
  }
}

/** Sucht von Hand nach einem Update; das Ergebnis kommt als Hinweis. */
export function checkUpdate() {
  manualUpdateCheck = true;
  return api.post('/api/update/check').then((update) => {
    setUpdate(update);
    if (update.phase === 'idle' && update.errorKind === 'check') {
      manualUpdateCheck = false;
      toast(update.error, 'error');
    }
  }).catch((e) => {
    manualUpdateCheck = false;
    toast(e.message, 'error');
  });
}

/** Kurztext zum Update-Stand für Statusleiste und Einstellungen. */
export function updateLabel(update) {
  if (!update) {
    return '';
  }
  switch (update.phase) {
    case 'checking': return 'Suche nach Updates …';
    case 'downloading': return `Lade RiftLens ${update.latest?.version} … ${Math.round(update.progress * 100)} %`;
    case 'extracting': return `Prüfe RiftLens ${update.latest?.version} …`;
    case 'restarting': return `Installiere RiftLens ${update.latest?.version}, startet neu …`;
    default:
      if (update.available) {
        return `Update auf ${update.latest.version} verfügbar`;
      }
      return update.latest && update.checkedAt ? `Neueste Version (geprüft ${new Date(update.checkedAt).toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' })})` : '';
  }
}

/** Erster Abruf beim Start (das Ergebnis eines gerade installierten Updates meldet die Statusleiste). */
export async function loadUpdate() {
  try {
    setUpdate(await api.get('/api/update'));
  } catch (e) {
    // ohne Update-Anzeige weiter
  }
}

/** Startet Download und Installation nach Rückfrage; die App startet danach neu. */
export async function installUpdate(confirm) {
  const update = store.get().update;
  if (!update?.latest) {
    return;
  }
  const ok = await confirm({
    title: `Auf RiftLens ${update.latest.version} aktualisieren?`,
    message: `${update.latest.name}. RiftLens lädt das Update von GitHub, prüft Signatur und Inhalt, schließt sich und startet in der neuen Version neu. Startet sie nicht, kommt die bisherige Version zurück. Deine Daten und Einstellungen bleiben erhalten.`,
    confirmLabel: 'Jetzt aktualisieren',
    icon: 'download',
  });
  if (ok) {
    api.post('/api/update/install').then(setUpdate).catch((e) => toast(e.message, 'error'));
  }
}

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
      // Unbekannte IDs (nach einem Patch) fallen weg, ein Jungle-Pet außerhalb des Jungle-Modus auch.
      build: store.get().build.filter((id) => data.itemById.has(id)
        && (store.get().buildMode === 'jungle' || !isJunglePet(data.itemById.get(id)))),
      buildBoots: data.itemById.has(store.get().buildBoots) ? store.get().buildBoots : null,
      runePage: sanitizeRunePage(store.get().runePage, data),
      status: `Patch ${gamePatch(data.patch)} geladen: ${data.champions.length} Champions`
        + (data.offline ? ' (offline aus dem Cache)' : ''),
    });
  } catch (error) {
    if (store.get().data) {
      store.set({ status: `Fehler: ${error.message}` });
    } else {
      store.set({ bootError: error.message });
    }
  }
}

/**
 * Spiel-Patch wie im Wiki und im Client zur Data-Dragon-Version: {@code 16.23.1} → {@code 26.23}. Data Dragon zählt die
 * Hauptversion seit 2025 zehn niedriger (wie {@code WikiPatchNotes.wikiPatchTitle}); unbekannte Formen bleiben stehen.
 */
export function gamePatch(version) {
  const m = /^(\d+)\.(\d+)/.exec(version || '');
  return m ? `${Number(m[1]) + 10}.${m[2].padStart(2, '0')}` : version;
}

export const MAX_BUILD = 6;
/** Höchstzahl gemerkter Summoner-Favoriten (Schnellwahl im Summoner-Tab). */
export const MAX_SUMMONER_FAVORITES = 30;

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
export function buildItems(state) {
  return state.buildMode === 'adc' && state.buildBoots !== null ? [...state.build, state.buildBoots] : state.build;
}

/** Aufgewertete Boots (Stufe 3 auf Summoner's Rift) zu Stufe-2-Boots, sonst {@code null}. */
export function bootsUpgrade(data, id) {
  const item = data.itemById.get(id);
  if (!isBoots(item)) {
    return null;
  }
  const upgrades = item.into.map((i) => data.itemById.get(i)).filter((i) => i && i.rift);
  return upgrades.length === 1 ? upgrades[0].id : null; // einfache Boots bauen in viele Boots, das ist kein Upgrade
}

/** Stufe-2-Boots zu aufgewerteten Boots, sonst {@code null}. */
export function bootsDowngrade(data, id) {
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
export function supportUpgrade(data, id) {
  const index = SUPPORT_STAGES.indexOf(id);
  return index >= 0 && id !== SUPPORT_TOP && data.itemById.has(SUPPORT_TOP) ? SUPPORT_TOP : null;
}

/** Runic Compass oder Bounty of Worlds zurück zu World Atlas, sonst {@code null} (Endstufen bleiben). */
export function supportDowngrade(data, id) {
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

export const BUILD_ROLES = [
  { value: 'TOP', label: 'Top' }, { value: 'JUNGLE', label: 'Jungle' }, { value: 'MIDDLE', label: 'Mid' },
  { value: 'BOTTOM', label: 'ADC' }, { value: 'UTILITY', label: 'Support' },
];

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
export function applyBuildRole(role) {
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
function sanitizeRunePage(page, data) {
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
function shapeRunePage(page) {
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
/** 1 Punkt adaptive Kraft = 0,6 AD oder 1 AP (wie calc.ChampionBuildCalculator); AD wird ganzzahlig angezeigt. */
const ADAPTIVE_TO_AD = 0.6;

/** „5 Stacks (+5 AD | 8 AP)“ aus der Antwort von {@code /api/build}; ohne Bonus nur die Stacks. */
export const jackText = (totals) => (totals ? `${totals.jackStacks} Stacks${totals.jackAdaptive > 0 ? ` (+${Math.round(totals.jackAdaptive * ADAPTIVE_TO_AD)} AD | ${totals.jackAdaptive} AP)` : ''}` : '0 Stacks');

/** Abfrage für Build-Endpunkte: Items plus Runenseite ({@code runes}, {@code shards}, {@code stacks}). */
export function buildQuery(build, page) {
  const runes = runePageRunes(page);
  const shards = page.shards.filter((id) => id !== null);
  const stacks = runes.filter((id) => page.stacks[id] > 0).map((id) => `${id}:${page.stacks[id]}`);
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

/** {@link buildQuery} mit dem aktuellen Build und der Runenseite aus dem Store. */
export function useBuildQuery() {
  const page = useStore((s) => s.runePage);
  return buildQuery(useBuildItems(), page);
}

/** Item-IDs des Builds für Berechnung und Anzeige (beim ADC mit Boots-Platz am Ende). */
export function useBuildItems() {
  const build = useStore((s) => s.build);
  const mode = useStore((s) => s.buildMode);
  const boots = useStore((s) => s.buildBoots);
  return buildItems({ build, buildMode: mode, buildBoots: boots });
}

export function setPref(patch) {
  store.set({ prefs: { ...store.get().prefs, ...patch } });
}

// ------------------------------------------------------------------ Favoriten (eigener Champion-Pool)

/** Obergrenze gegen kaputte gespeicherte Stände; mehr Champions gibt es nicht. */
const MAX_FAVORITES = 400;

/** Favorisierte Champion-Keys als Set; ändert sich nur, wenn sich die Favoriten ändern. */
export function useFavorites() {
  const favorites = useStore((s) => s.favorites);
  return useMemo(() => new Set(favorites), [favorites]);
}

/**
 * Rolle, die der Champions-Tab gerade für den Champion zeigt: von Hand gewählt, sonst Rollenfilter, sonst die häufigste
 * Lane aus der schon geladenen Champions-Liste. Fragt nichts an; leer, wenn die Liste noch nicht da ist.
 */
export function shownRole(championKey) {
  const { views, filter, dataSource } = store.get();
  const chosen = views[CHAMPION_ROLES]?.[championKey] || filter.role;
  if (chosen) {
    return chosen;
  }
  const lane = cached(statsUrlOf('/api/stats/champions', '', dataSource))?.[championKey]?.lane;
  return BUILD_ROLES.find((r) => r.label === lane)?.value || '';
}

/** @param role beim Hinzufügen mitgespeicherte feste Rolle; leer = ohne feste Rolle */
export function toggleFavorite(key, role = '') {
  const { favorites, favoriteInfo } = store.get();
  if (favorites.includes(key)) {
    // Rollen und „Üben“ gehören zum Favoriten und gehen mit ihm.
    const { [key]: removed, ...rest } = favoriteInfo;
    store.set({ favorites: favorites.filter((k) => k !== key), favoriteInfo: rest });
  } else {
    store.set({ favorites: [...favorites, key] });
    if (role) {
      setFavoriteRoles(key, [role]);
    }
  }
}

export function clearFavorites() {
  store.set({ favorites: [], favoriteInfo: {} });
}

/**
 * Rollen, „Üben“ und „Off-Meta“ je Favorit: Champion-Key → `{ roles, practice, offMeta }`. Ohne Rollen gilt der Favorit auf jeder Rolle;
 * mit Rollen zeigt der Draft ihn nur dort als Vorschlag fürs eigene Team.
 */
export function useFavoriteInfo() {
  return useStore((s) => s.favoriteInfo);
}

function updateFavoriteInfo(key, patch) {
  const info = store.get().favoriteInfo;
  const next = { roles: [], practice: false, offMeta: false, ...info[key], ...patch };
  const rest = { ...info };
  delete rest[key];
  store.set({ favoriteInfo: next.roles.length || next.practice || next.offMeta ? { ...rest, [key]: next } : rest });
}

/** Off-Meta: unkonventioneller Pick (z. B. Off-Role), im Draft eigens markiert. */
export function setFavoriteOffMeta(key, offMeta) {
  updateFavoriteInfo(key, { offMeta: Boolean(offMeta) });
}

export function setFavoriteRoles(key, roles) {
  updateFavoriteInfo(key, { roles: FAVORITE_ROLES.filter((r) => roles.includes(r)) });
}

export function setFavoritePractice(key, practice) {
  updateFavoriteInfo(key, { practice: Boolean(practice) });
}

const FAVORITE_ROLES = ['TOP', 'JUNGLE', 'MIDDLE', 'BOTTOM', 'UTILITY'];

function sanitizeFavoriteInfo(value, favorites) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return {};
  }
  const keep = new Set(favorites);
  const result = {};
  Object.entries(value).forEach(([key, info]) => {
    if (!keep.has(Number(key)) || !info || typeof info !== 'object') {
      return;
    }
    const roles = Array.isArray(info.roles) ? FAVORITE_ROLES.filter((r) => info.roles.includes(r)) : [];
    const practice = info.practice === true;
    const offMeta = info.offMeta === true;
    if (roles.length || practice || offMeta) {
      result[key] = { roles, practice, offMeta };
    }
  });
  return result;
}

function sanitizeFavorites(value) {
  return Array.isArray(value) ? [...new Set(value.filter((k) => Number.isInteger(k)))].slice(0, MAX_FAVORITES) : [];
}

// ------------------------------------------------------------------ Marvins-Liste (besser nicht spielen)

/** Champion-Keys der Marvins-Liste als Set; gepflegt in den Draft-Optionen, im Draft rot markiert. */
export function useAvoid() {
  const avoid = useStore((s) => s.avoid);
  return useMemo(() => new Set(avoid), [avoid]);
}

export function toggleAvoid(key) {
  const avoid = store.get().avoid;
  store.set({ avoid: avoid.includes(key) ? avoid.filter((k) => k !== key) : [...avoid, key] });
}

export function clearAvoid() {
  store.set({ avoid: [] });
}

// ------------------------------------------------------------------ Routing

const VIEWS = ['champions', 'items', 'runes', 'abilities', 'summoner', 'draft', 'patch'];
const lastIds = {};

function parseHash() {
  const [, view, id] = location.hash.split('/');
  return { view: VIEWS.includes(view) ? view : 'champions', id: id ? decodeURIComponent(id) : null };
}

function applyRoute() {
  const route = parseHash();
  if (route.id !== null) {
    lastIds[route.view] = route.id;
  } else if (lastIds[route.view] !== undefined) {
    route.id = lastIds[route.view];
  }
  store.set({ route });
}

function hashFor(view, id) {
  return id === null || id === undefined ? `#/${view}` : `#/${view}/${encodeURIComponent(id)}`;
}

/** Wechselt die Ansicht (neuer Verlaufseintrag). */
export function go(view, id) {
  const target = hashFor(view, id);
  if (location.hash === target) {
    applyRoute();
  } else {
    location.hash = target;
  }
}

/** Ändert nur die Auswahl innerhalb der Ansicht (kein Verlaufseintrag, z. B. für Pfeiltasten); `null` hebt sie auf. */
export function select(view, id) {
  if (id === null) {
    delete lastIds[view]; // sonst stellt applyRoute die vorherige Auswahl wieder her
  }
  history.replaceState(null, '', hashFor(view, id));
  applyRoute();
}

/**
 * Springt zu einem Champion im Champions-Tab mit einer bestimmten Detail-Ansicht (`overview|stats|counters`).
 * Mit `role` wird die Rolle des Champions gesetzt (wie die Auswahl im Detail), damit Statistik und Counters passen.
 */
export function openChampion(champion, tab, role) {
  const views = store.get().views;
  const next = { ...views, 'champion-detail': { ...(views['champion-detail'] || {}), tab } };
  if (role) {
    next[CHAMPION_ROLES] = { ...(views[CHAMPION_ROLES] || {}), [champion.key]: role };
  }
  store.set({ views: next });
  go('champions', champion.id);
}

export function startRouter() {
  window.addEventListener('hashchange', applyRoute);
  applyRoute();
}

// ------------------------------------------------------------------ Zustand speichern

const PERSISTED = ['theme', 'filter', 'dataSource', 'build', 'buildMode', 'buildBoots', 'buildChampion', 'buildRole', 'runePage', 'split', 'prefs', 'summonerRecent', 'summonerFavorites', 'summonerLast', 'favorites', 'favoriteInfo', 'avoid', 'window', 'draftDetailsOpen', 'draftOverviewOpen', 'draftFearlessLocksOpen'];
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
    if (Array.isArray(patch.build)) {
      patch.build = patch.build.filter((id) => Number.isInteger(id)).slice(0, MAX_BUILD);
    }
    // Ältere Stände kannten nur den ADC-Schalter (`buildAdc`).
    if (patch.buildMode === undefined && saved && saved.buildAdc === true) {
      patch.buildMode = 'adc';
    }
    if (patch.buildMode !== undefined && !BUILD_MODES.some((m) => m.value === patch.buildMode)) {
      patch.buildMode = '';
    }
    if (patch.buildBoots !== undefined && !Number.isInteger(patch.buildBoots)) {
      patch.buildBoots = null;
    }
    if (patch.buildChampion !== undefined && typeof patch.buildChampion !== 'string') {
      patch.buildChampion = null;
    }
    if (patch.buildRole !== undefined && !BUILD_ROLES.some((r) => r.value === patch.buildRole)) {
      patch.buildRole = '';
    }
    if (patch.runePage !== undefined) {
      const { data } = store.get();
      patch.runePage = data ? sanitizeRunePage(patch.runePage, data) : shapeRunePage(patch.runePage);
    }
    store.set(patch);
  } catch {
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
  return JSON.stringify(Object.fromEntries(PERSISTED.map((key) => [key, state[key]])));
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

// ------------------------------------------------------------------ Hinweise

let statusTimer = null;

/**
 * Kurze Meldung in der Statusleiste (z. B. „Einstellungen gespeichert.“); nach `ms` kehrt der vorherige Stand
 * (z. B. „Patch … geladen“) zurück, sofern die Meldung bis dahin nicht durch eine andere ersetzt wurde.
 */
export function flashStatus(text, ms = 4000) {
  const current = store.get().status;
  // Folgt eine Meldung auf eine noch laufende, gilt weiter der Stand vor der ersten.
  const previous = statusTimer ? flashStatus.previous : current;
  clearTimeout(statusTimer);
  flashStatus.previous = previous;
  store.set({ status: text });
  statusTimer = setTimeout(() => {
    statusTimer = null;
    if (store.get().status === text) {
      store.set({ status: previous });
    }
  }, ms);
}

let toastTimer = null;

export function toast(text, kind = 'info') {
  store.set({ toast: { text, kind } });
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => store.set({ toast: null }), 5000);
}

/**
 * Sekunden, die Riots Rate-Limit Anfragen noch aufhält (0 = frei); zählt jede Sekunde herunter. Quelle ist das
 * Ereignis `riot-wait` des Backends (jede Riot-Anfrage, auch Profil-Aufrufe und Klicks auf Spieler).
 */
export function useRiotWait() {
  const until = useStore((s) => s.riotWaitUntil);
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    if (!until || until <= Date.now()) {
      return undefined;
    }
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [until]);
  return until && until > now ? Math.ceil((until - now) / 1000) : 0;
}

/** Wartezeit kurz: „42 s“ bzw. „1:24 Min.“. */
export function waitText(seconds) {
  return seconds >= 60 ? `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')} Min.` : `${seconds} s`;
}

/**
 * Bricht alle laufenden Riot-Anfragen des Summoner-Tabs ab (Fortschrittskarte und Statusleiste), auch solche, die nur
 * auf das Rate-Limit warten (z. B. Klick auf einen Spieler): Danach wird nichts mehr nachgeladen. Eine laufende Abfrage
 * antwortet mit den bis dahin geladenen Matches; sie bleiben gespeichert, der Rest kommt bei der nächsten Abfrage.
 */
export async function cancelSummonerLoad() {
  const { summonerLoading, summonerCancelling, riotWaitUntil } = store.get();
  if (summonerCancelling || (!summonerLoading && !(riotWaitUntil > Date.now()))) {
    return;
  }
  store.set({ summonerCancelling: summonerLoading, riotWaitUntil: 0 });
  try {
    await api.post('/api/summoner/cancel');
  } catch (error) {
    store.set({ summonerCancelling: false });
    toast(`Abbrechen fehlgeschlagen: ${error.message}`, 'error');
  }
}

// ------------------------------------------------------------------ Formatierung

export function percent(fraction, decimals = 1) {
  return fraction === null || fraction === undefined || Number.isNaN(fraction) ? '–' : `${(fraction * 100).toFixed(decimals)} %`;
}

/** Zahl im deutschen Format (Tausenderpunkt, höchstens drei Nachkommastellen), z. B. 12.345; mit Optionen direkt `toLocaleString`. */
export function number(value) {
  return value.toLocaleString('de-DE');
}

export function normalize(text) {
  return (text || '').trim().toLowerCase();
}

/** Namenssuche der Champion-Listen: Name oder ID enthält die Anfrage (schon mit `normalize` aufbereitet). */
export function matchesChampion(champion, query) {
  return champion.name.toLowerCase().includes(query) || champion.id.toLowerCase().includes(query);
}
const collator = new Intl.Collator('de', { sensitivity: 'base', numeric: true });

/**
 * Sortierung nach einem Klick auf die Spalte `key` (alle sortierbaren Tabellen, Nutzerwunsch): erster Klick
 * `firstDir`, zweiter dreht die Richtung, dritter stellt die Ausgangssortierung `initial` der Tabelle wieder her.
 */
export function nextSort(sort, key, firstDir, initial) {
  if (!sort || sort.key !== key) {
    return { key, dir: firstDir };
  }
  return sort.dir === firstDir ? { key, dir: -firstDir } : { ...initial };
}

/** Die Sortierung, falls ihre Spalte in dieser Ansicht existiert, sonst nach Name. */
export function activeSort(columns, sort) {
  return columns.some((c) => c.key === sort.key && c.value) ? sort : { key: 'name', dir: 1 };
}

/** Sortiert nach {@code column.value}; fehlende Werte stehen immer am Ende. */
export function sortRows(rows, columns, sort) {
  const column = columns.find((c) => c.key === sort.key && c.value);
  if (!column) {
    return rows;
  }
  const direction = sort.dir;
  const decorated = rows.map((row) => [row, column.value(row)]);
  decorated.sort(([, a], [, b]) => {
    const missingA = a === null || a === undefined;
    const missingB = b === null || b === undefined;
    if (missingA || missingB) {
      return missingA === missingB ? 0 : missingA ? 1 : -1;
    }
    const result = typeof a === 'string' ? collator.compare(a, b) : a - b;
    return result * direction;
  });
  return decorated.map(([row]) => row);
}
