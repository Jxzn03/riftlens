// Kern der Oberfläche: Store, API-Zugriff, Routing, Formatierung.
import { useState, useEffect, useLayoutEffect, useRef, useReducer } from '/vendor/htm-preact.js';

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
  dataSource: { period: '30', tier: 'emerald_plus', region: 'all' },
  avgWinRate: null,
  summonerRecent: [],
  summonerFavorites: [], // gemerkte fremde Summoner {riotId, platform}: bleiben in der Schnellwahl, fallen nie heraus
  summonerLast: null, // zuletzt gesuchter Summoner mit Matchanzahl und Auswertungsfenster
  summonerProgress: null,
  summonerLoading: false, // Summoner-Abfrage läuft (Statusleiste zeigt Fortschritt und „Abbrechen“)
  summonerCancelling: false,
  momentsVersion: 0, // steigt, wenn das Backend Timelines für die Rekorde nachgeladen hat (Ereignis `summoner-moments`)
  riotWaitUntil: 0, // Zeitpunkt (ms), bis zu dem Riots Rate-Limit Anfragen aufhält (Ereignis `riot-wait`)
  draftProgress: null,
  build: [],
  buildMode: '', // '' | 'adc' | 'mid' | 'support' | 'jungle', siehe build.js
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
  // draftAssessmentOpen, draftLanesOpen, draftDetailsOpen, draftOverviewOpen, draftFearlessLocksOpen fehlen bewusst: draft.js unterscheidet undefined (Standard) von false.
  toast: null,
  update: null, // Stand der Update-Prüfung (`/api/update`)
  releaseNotes: null, // geöffnete Versionshinweise: { mode: 'new' | 'history', current, releases }
});

/** Rollen mit Beschriftung, in der Reihenfolge Top bis Support. */
export const ROLES = [
  { value: 'TOP', label: 'Top' }, { value: 'JUNGLE', label: 'Jungle' }, { value: 'MIDDLE', label: 'Mid' },
  { value: 'BOTTOM', label: 'ADC' }, { value: 'UTILITY', label: 'Support' },
];
export const roleLabel = (role) => ROLES.find((r) => r.value === role)?.label || role;

/** „Show Advanced Tooltips“ (Standard aus): zusätzliche Hover-Infos nur dann zeigen. */
export const useAdvancedTips = () => useStore((s) => Boolean(s.prefs.advancedTips));

/** Farbklasse einer Winrate (0–1) mit festen Schwellen: ab 52 % gut, unter 48 % schlecht. */
export const winRateTone = (value) => (value >= 0.52 ? 'good' : value < 0.48 ? 'bad' : '');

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
const cacheListeners = new Set(); // siehe useCached
// Zählt das Leeren des Speichers (neue Spieldaten): Antworten auf Anfragen von davor werden nicht mehr gemerkt.
let cacheGeneration = 0;
// Lolalytics-Antworten (Nutzervorgabe) und die Einstellungen werden bei neuen Spieldaten nicht von selbst neu angefragt.
const NO_REFRESH = /^\/api\/(stats\/|settings)/;
const MATCH_URL = '/api/summoner/match/'; // enthält Wertungen, die von nachgeladenen Timelines abhängen
const NO_URL = Symbol('keine URL'); // Startwert für „letzte URL“ in useFetch

export function clearResponseCache() {
  responseCache.clear();
  cacheGeneration += 1;
}

/**
 * Verwirft gemerkte Antworten, deren URL so beginnt. Laufende Anfragen dazu werden nicht mehr gemerkt, neue Nutzer fragen
 * selbst an.
 */
function forgetResponses(prefix) {
  [...responseCache.keys()].filter((url) => url.startsWith(prefix)).forEach((url) => responseCache.delete(url));
  [...inflight].filter(([url]) => url.startsWith(prefix)).forEach(([url, entry]) => {
    entry.outdated = true;
    inflight.delete(url);
  });
}

/** Das Backend hat Timelines nachgeladen: Wertungen und Zeitpunkte neu holen, auch die eines aufgeklappten Matches. */
export function momentsLoaded() {
  forgetResponses(MATCH_URL);
  store.set({ momentsVersion: store.get().momentsVersion + 1 });
}

/** Legt eine Antwort ab; ist der Speicher voll, fällt die am längsten nicht gebrauchte heraus (LRU). */
function remember(url, value) {
  responseCache.delete(url);
  if (responseCache.size >= CACHE_LIMIT) {
    responseCache.delete(responseCache.keys().next().value);
  }
  responseCache.set(url, value);
  cacheListeners.forEach((l) => l(url));
}

/** Antwort aus dem Speicher, als zuletzt gebraucht markiert; {@code undefined}, wenn sie fehlt. */
export function cached(url) {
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
    entry = { controller, generation, users: 0, outdated: false };
    entry.promise = api.get(url, controller.signal).then((data) => {
      done();
      // Eine Antwort von vor dem Leeren (alte Spieldaten) nicht mehr ablegen; Lolalytics-Antworten wie bisher schon.
      if (!entry.outdated && (generation === cacheGeneration || NO_REFRESH.test(url))) {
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

/** Parameter einer URL; fehlende Werte bleiben leer. Die URL ist der Cache-Schlüssel: gleiche Anfrage, gleiche Reihenfolge. */
export const queryString = (parts) => Object.entries(parts).map(([k, v]) => `${k}=${encodeURIComponent(v ?? '')}`).join('&');

/** Sekunden als „3:05“. */
export const minutesSeconds = (seconds) => `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;

/** Lädt {@code url} in den Antwort-Speicher, bevor eine Ansicht sie braucht. Fehler bleiben still, die Ansicht fragt dann selbst. */
export async function preload(url) {
  if (responseCache.has(url)) {
    return;
  }
  const { promise, release } = sharedGet(url);
  try {
    await promise;
  } catch {
    // siehe oben
  } finally {
    release();
  }
}

/** Stand von {@link useFetch} für {@code url} ohne laufende Anfrage: aus dem Speicher oder leer. */
function settledState(url) {
  if (!url) {
    return { url, data: null, error: null, loading: false };
  }
  return responseCache.has(url) ? { url, data: cached(url), error: null, loading: false } : null;
}

/** Antwort zu {@code url}, sobald eine andere Ansicht oder das Vorladen sie geholt hat; fragt selbst nie an. */
export function useCached(url) {
  const [, rerender] = useReducer((n) => n + 1, 0);
  const value = url ? cached(url) : undefined;
  useEffect(() => {
    if (!url) {
      return undefined;
    }
    const listener = (changed) => changed === url && rerender();
    cacheListeners.add(listener);
    if (responseCache.get(url) !== value) {
      rerender(); // kam zwischen Rendern und Anmelden an
    }
    return () => cacheListeners.delete(listener);
  }, [url]);
  return value;
}

/**
 * Lädt {@code url} und verwirft überholte Antworten.
 * keep: zeigt bis zum Eintreffen der neuen Antwort weiter die alten Daten (kein Flackern).
 * Nach neuen Spieldaten (`data.version`, z. B. andere Sprache oder Patch) fragt es dieselbe URL neu an und zeigt bis
 * dahin die bisherige Antwort; Statistik-URLs ({@link NO_REFRESH}) bleiben, wie sie sind.
 */
export function useFetch(url, { keep = false } = {}) {
  const version = useStore((s) => (url && !NO_REFRESH.test(url) ? s.data?.version ?? 0 : 0));
  const moments = useStore((s) => (url?.startsWith(MATCH_URL) ? s.momentsVersion : 0));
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
    // Gleiche URL wie beim letzten Lauf: Nur Spieldaten oder Timelines sind neu, die alte Antwort bleibt bis zur neuen stehen.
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
  }, [url, version, moments]);
  return current;
}

/**
 * Aktuelle Statistik-URL, die sich mit Rolle, Zeitraum, Rang-Bereich und Server ändert. Die URL ist auch der Cache-Schlüssel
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

export function statsUrlOf(path, role, dataSource) {
  const params = new URLSearchParams({ role, period: dataSource.period, laTier: dataSource.tier, laRegion: dataSource.region });
  return `${path}?${params}`;
}

export const CHAMPION_ROLES = 'champion-roles';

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

/** Server von Lolalytics; {@code all} = global. */
export const REGIONS = [
  { value: 'all', label: 'Global' },
  ...['br', 'eune', 'euw', 'jp', 'kr', 'lan', 'las', 'na', 'oce', 'ru', 'tr'].map((value) => ({ value, label: value.toUpperCase() })),
];

/** Kurzbeschreibung des gewählten Datensatzes für Kartenköpfe. */
export function useSourceLabel(fixedPeriod) {
  const source = useStore((s) => s.dataSource);
  const tier = source.tier;
  // Feste Zeiträume für Daten, die es nur so gibt (Team-Werte der Pairings: immer '30').
  const period = fixedPeriod || source.period;
  const tierLabel = (TIERS.find((t) => t.value === tier) || TIERS[9]).label;
  const server = source.region === 'all' ? '' : ` ${source.region.toUpperCase()} ·`;
  return `Lolalytics ·${server} ${tierLabel} · ${period === '30' ? '30 Tage' : 'letzter Patch'}`;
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

/** Wartezeiten (ms) zwischen den Nachfragen von {@link useRenewed}; danach gibt es bis zum nächsten Öffnen Ruhe. */
const RENEW_DELAYS = [3000, 3000, 5000, 10_000, 20_000, 40_000, 60_000];

/**
 * Ersetzt eine veraltete Antwort ({@code outdated}) durch die neue, sobald das Backend sie im Hintergrund erneuert hat.
 * Ohne das bliebe der alte Stand bis zum Programmende im Antwort-Speicher.
 *
 * @param fetched   Stand von {@link useFetch} zu {@code url}
 * @param cachedUrl Anfrage, die nur aus dem frischen Cache des Backends antwortet (löst keinen Abruf aus)
 */
export function useRenewed(fetched, url, cachedUrl) {
  const [renewed, setRenewed] = useState(null);
  const outdated = Boolean(url && fetched.data && fetched.data.outdated) && !(renewed && renewed.url === url);
  useEffect(() => {
    if (!outdated) {
      return undefined;
    }
    const controller = new AbortController();
    let timer = 0;
    const ask = (attempt) => {
      if (attempt >= RENEW_DELAYS.length) {
        return;
      }
      timer = setTimeout(async () => {
        const data = await api.get(cachedUrl, controller.signal).catch(() => null);
        if (controller.signal.aborted) {
          return;
        }
        if (data && data.cached !== false) {
          remember(url, data);
          setRenewed({ url, data });
        } else {
          ask(attempt + 1);
        }
      }, RENEW_DELAYS[attempt]);
    };
    ask(0);
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [outdated, url]);
  return renewed && renewed.url === url ? { ...fetched, data: renewed.data } : fetched;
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

/**
 * Spiel-Patch wie im Wiki und im Client zur Data-Dragon-Version: {@code 16.23.1} → {@code 26.23}. Data Dragon zählt die
 * Hauptversion seit 2025 zehn niedriger (wie {@code WikiPatchNotes.wikiPatchTitle}); unbekannte Formen bleiben stehen.
 */
export function gamePatch(version) {
  const m = /^(\d+)\.(\d+)/.exec(version || '');
  return m ? `${Number(m[1]) + 10}.${m[2].padStart(2, '0')}` : version;
}

/** Höchstzahl gemerkter Summoner-Favoriten (Schnellwahl im Summoner-Tab). */
export const MAX_SUMMONER_FAVORITES = 30;

export function setPref(patch) {
  store.set({ prefs: { ...store.get().prefs, ...patch } });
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
