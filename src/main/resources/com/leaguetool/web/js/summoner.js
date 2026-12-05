// Ansicht "Summoner": Abfrage eines Spielers über die Riot-API mit Rängen, Champions, Spielmodi und Match-Verlauf.
import { html, useCallback, useEffect, useMemo, useRef, useState } from '/vendor/htm-preact.js';
import { store, useStore, useViewState, useFetch, api, go, percent, number, toast, cancelSummonerLoad, useRiotWait, waitText, MAX_SUMMONER_FAVORITES } from './core.js';
import { Icon, Img, Button, Select, Segmented, Card, Spinner, Empty, Tag, SortGrid, ItemIcons, RuneIcons, SpellIcons, MoreToggle, StepToggle } from './ui.js';
import { ChampionsSection, StyleSection, MasterySection } from './summoner-stats.js';
import { LiveSection } from './summoner-live.js';

const TOP_N = 5; // Standardansicht Mitspieler: nur die ersten 5 Einträge
const TOP_CHAMPS = 5; // Standardansicht Champions
const TOP_MASTERY = 7; // Mastery Points: Top 5, dann 20 weitere, dann alle
const MASTERY_STEP = 20;
/**
 * Match-Liste schrittweise: Jede Zeile hat rund zehn Bilder, 1000 Matches auf einmal kosteten eine halbe Sekunde beim
 * Anzeigen und bei jedem Moduswechsel. Statistik, Champions und Mitspieler zählen weiter alle Matches.
 */
const MATCH_PAGE = 50;
/** Nachladen ganz unten in „Letzte Matches“: Zielanzahl je Schritt (20 → 50 → 100). */
const LOAD_MORE_STEPS = [50, 100];
const DEFAULTS = { query: '', platform: '', count: '50', result: null, error: null, loading: false, mode: [], last: '', section: 'overview', back: [] };
/** Zurück-Knopf: so viele zuvor angezeigte Profile werden gemerkt. */
const MAX_BACK = 5;
/** Zählt Abfragen hoch; die Antwort einer überholten (abgebrochenen) Abfrage wird verworfen. */
let searchSeq = 0;
/** Profil eines Ergebnisses für den Zurück-Knopf (Riot-ID und Region oder „Alle meine Konten“). */
// `count`: mit welcher Matchanzahl das Profil geladen wurde (fremde Spieler per Klick: 20), damit „Zurück“ sie wieder nimmt.
const entryOf = (r) => (!r ? null : r.combined ? { combined: true } : { riotId: `${r.gameName}#${r.tagLine}`, platform: r.platform, count: r.requestedCount });
const sameEntry = (a, b) => Boolean(a && b && (a.combined ? b.combined : !b.combined && sameAccount(a, b)));
const backLabel = (entry) => (entry.combined ? 'Alle meine Konten' : entry.riotId);
/** Auswertungsfenster: nur die letzten N gewerteten Spiele; angeboten werden nur Stufen unter der verfügbaren Anzahl. */
const LAST_STEPS = [10, 20, 30, 50, 100, 200, 300, 500];
const SECTIONS = [
  { value: 'overview', label: 'Übersicht' },
  { value: 'champions', label: 'Champions' },
  { value: 'style', label: 'Spielstil' },
  { value: 'mastery', label: 'Mastery Points' },
  { value: 'live', label: 'Live-Spiel' },
];
const COUNTS = [20, 50, 100, 200, 300, 500, 1000].map((n) => ({ value: String(n), label: `${n} Matches` }));
// Virtueller Modus-Filter: alle Spiele mit direktem Lane-Gegner (Summoner's Rift, feste Positionen).
const RIFT = '__rift';
const MAX_RECENT = 8;
// Klick auf einen anderen Spieler (Match-Teilnehmer, Mitspieler) lädt nur so viele Matches, unabhängig von der Auswahl (Nutzerwunsch).
const OTHER_PLAYER_COUNT = '20';
// Wiederherstellen des zuletzt gesuchten Summoners nur einmal je App-Start.
let restoreTried = false;
// Dev-Key: 100 Anfragen in 2 Minuten, also gut 1,2 s je Match, sobald das Kontingent aufgebraucht ist.
const SECONDS_PER_MATCH = 1.2;
const SLOW_COUNT = 200;
const HUGE_COUNT = 1000;

// Rang-Karten: erst Solo/Duo, dann Flex.
const queueOrder = (queue) => (queue === 'Solo/Duo' ? 0 : queue === 'Flex' ? 1 : 2);
const wrClass = (value) => (value >= 0.52 ? 'good' : value < 0.48 ? 'bad' : '');
/** Tabellenzelle mit eingefärbter Winrate; `tip` optional als Hover-Text. */
const wrCell = (wins, games, tip) => html`<strong class=${wrClass(wins / games)} data-tip=${tip}>${percent(wins / games)}</strong>`;
const kda = (kills, deaths, assists) => (deaths === 0 ? 'Perfekt' : ((kills + assists) / deaths).toFixed(2));
// Sortwerte: „Perfekt“ (keine Tode) zählt als höchste KDA; Champion-Namen wie angezeigt.
const kdaValue = (g) => (g.deaths === 0 ? Infinity : (g.kills + g.assists) / g.deaths);
const champName = (data, key, name) => data.championByKey.get(key)?.name || name || `Champion ${key}`;

function duration(seconds) {
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
}

function ago(timestamp) {
  const minutes = Math.max(0, Math.round((Date.now() - timestamp) / 60000));
  if (minutes < 60) {
    return `vor ${minutes} Min.`;
  }
  const hours = Math.round(minutes / 60);
  if (hours < 24) {
    return `vor ${hours} Std.`;
  }
  const days = Math.round(hours / 24);
  return days === 1 ? 'vor 1 Tag' : `vor ${days} Tagen`;
}

function emptyGroup(extra) {
  return { ...extra, games: 0, wins: 0, kills: 0, deaths: 0, assists: 0, cs: 0, seconds: 0 };
}

function add(group, match) {
  group.games += 1;
  group.wins += match.win ? 1 : 0;
  group.kills += match.kills;
  group.deaths += match.deaths;
  group.assists += match.assists;
  group.cs += match.cs;
  group.seconds += match.durationSec;
}

/** Zählt das Match in die Gruppe `key` der Map; eine fehlende Gruppe entsteht mit den Feldern aus `extra`. */
function groupInto(map, key, extra, match) {
  if (!map.has(key)) {
    map.set(key, emptyGroup(extra));
  }
  const group = map.get(key);
  add(group, match);
  return group;
}

/** Meiste Spiele zuerst, bei Gleichstand die höhere Winrate. */
const byGames = (a, b) => b.games - a.games || b.wins / b.games - a.wins / a.games;

/** Summen über die Matches; Remakes zählen nicht mit. */
function aggregate(matches) {
  const total = emptyGroup({});
  const champions = new Map();
  const roles = new Map();
  matches.filter((m) => !m.remake).forEach((m) => {
    add(total, m);
    groupInto(champions, m.championKey, { key: m.championKey, name: m.championName }, m);
    if (m.position) {
      groupInto(roles, m.position, { position: m.position }, m);
    }
  });
  return { total, champions: [...champions.values()].sort(byGames), roles: [...roles.values()].sort(byGames) };
}

function modesOf(matches) {
  const modes = new Map();
  matches.filter((m) => !m.remake).forEach((m) => {
    groupInto(modes, m.mode, { mode: m.mode, positioned: 0 }, m).positioned += m.position ? 1 : 0;
  });
  // rift: Modus mit festen Positionen (Summoner's Rift), sonst Arena, ARAM, URF u. a.
  return [...modes.values()].map((g) => ({ ...g, rift: g.positioned * 2 > g.games })).sort((a, b) => b.games - a.games);
}

/**
 * Häufige Mitspieler in der aktuellen Auswahl (ohne Remakes): Winrate zusammen und die eigene Winrate in den
 * übrigen Spielen zum Vergleich.
 */
function matesOf(mates, matches, minGames) {
  const valid = matches.filter((m) => !m.remake);
  const rows = mates.map((mate) => ({ ...mate, games: 0, wins: 0 }));
  let wins = 0;
  valid.forEach((m) => {
    wins += m.win ? 1 : 0;
    (m.mates || []).forEach((index) => {
      rows[index].games += 1;
      rows[index].wins += m.win ? 1 : 0;
    });
  });
  return rows.filter((r) => r.games >= minGames)
    .map((r) => ({ ...r, otherGames: valid.length - r.games, otherWins: wins - r.wins }))
    .sort(byGames);
}

/**
 * Die neuesten Matches bis einschließlich des n-ten gewerteten Spiels (Remakes zählen nicht mit, bleiben im Zeitraum
 * aber in der Liste). Ohne n alle Matches.
 */
function lastGames(matches, n) {
  if (!n) {
    return matches;
  }
  const newest = [...matches].sort((a, b) => (b.startedAt || 0) - (a.startedAt || 0));
  const result = [];
  let counted = 0;
  for (const m of newest) {
    if (counted >= n) {
      break;
    }
    result.push(m);
    counted += m.remake ? 0 : 1;
  }
  return result;
}

/** Auswahl für das Auswertungsfenster, passend zur Zahl der gewerteten Spiele in der aktuellen Auswahl. */
function lastOptions(available) {
  return [{ value: '', label: `Alle ${available} Spiele` },
    ...LAST_STEPS.filter((n) => n < available).map((n) => ({ value: String(n), label: `Letzte ${n} Spiele` }))];
}

/** Ist das Ergebnis eines der gespeicherten eigenen Konten? */
function isOwnResult(result, accounts) {
  const id = result ? `${result.gameName}#${result.tagLine}`.toLowerCase() : '';
  return Boolean(result && accounts.some((a) => a.platform === result.platform && a.riotId.toLowerCase() === id));
}

/**
 * Der gerade angezeigte Summoner für das Live-Spiel; bei einem eigenen Konto mit dessen Nummer (spart den
 * account-v1-Aufruf).
 */
function currentSummoner(result, accounts) {
  // Die Übersicht aller Konten hat kein einzelnes Konto für das Live-Spiel.
  if (!result || result.combined) {
    return null;
  }
  const riotId = `${result.gameName}#${result.tagLine}`;
  const account = accounts.findIndex((a) => sameAccount(a, { riotId, platform: result.platform }));
  return { riotId, platform: result.platform, account };
}

const sameAccount = (a, b) => a.platform === b.platform && a.riotId.toLowerCase() === b.riotId.toLowerCase();

/**
 * Summoner-Favoriten (Nutzerwunsch 05.12.2026): fremde Spieler, die dauerhaft in der Schnellwahl bleiben. Sie stehen
 * in einer eigenen Liste (`summonerFavorites`, nur lokal in ui-state.json) und belegen keinen der MAX_RECENT Plätze der
 * letzten Suche; ein Favorit fällt deshalb nie heraus. Entfernen nur über den Stern; der Eintrag rückt dann wieder
 * vorn in die letzte Suche. Mit eigenen Konten haben Favoriten nichts zu tun (keine Draft-Bilanz, kein Live-Spiel).
 */
function toggleSummonerFavorite(riotId, platform) {
  const entry = { riotId, platform };
  const { summonerFavorites: favorites, summonerRecent: recent } = store.get();
  const rest = recent.filter((r) => !sameAccount(r, entry));
  if (favorites.some((f) => sameAccount(f, entry))) {
    store.set({ summonerFavorites: favorites.filter((f) => !sameAccount(f, entry)), summonerRecent: [entry, ...rest].slice(0, MAX_RECENT) });
  } else if (favorites.length >= MAX_SUMMONER_FAVORITES) {
    toast(`Höchstens ${MAX_SUMMONER_FAVORITES} Favoriten. Entferne zuerst einen anderen.`);
  } else {
    store.set({ summonerFavorites: [...favorites, entry], summonerRecent: rest });
  }
}

/** Nach einer Abfrage: Favoriten behalten ihren Platz (Schreibweise wie bei Riot), sonst rückt der Name vorn in die letzte Suche. */
function rememberSearch(name, platform) {
  const entry = { riotId: name, platform };
  const { summonerFavorites: favorites, summonerRecent: recent } = store.get();
  const others = recent.filter((r) => !sameAccount(r, entry));
  if (favorites.some((f) => sameAccount(f, entry))) {
    store.set({ summonerFavorites: favorites.map((f) => (sameAccount(f, entry) ? entry : f)), summonerRecent: others });
  } else {
    store.set({ summonerRecent: [entry, ...others].slice(0, MAX_RECENT) });
  }
}

function minutes(seconds) {
  return Math.max(1, Math.ceil(seconds / 60));
}

export function SummonerView() {
  const data = useStore((s) => s.data);
  const dialog = useStore((s) => s.dialog);
  const recent = useStore((s) => s.summonerRecent);
  const favorites = useStore((s) => s.summonerFavorites);
  const [view, setView] = useViewState('summoner', DEFAULTS);
  const [settings, setSettings] = useState(null);

  // Bei jedem Schließen der Optionen neu lesen: Key oder Region können sich geändert haben.
  useEffect(() => {
    if (!dialog) {
      api.get('/api/settings').then(setSettings).catch(() => setSettings(null));
    }
  }, [dialog]);

  // Eigene Konten (nur lokal gespeichert, z. B. Haupt- und Zweitkonto): Schnellzugriff, Live-Spiel, Bilanz im Draft.
  const [accounts, setAccounts] = useState([]);
  useEffect(() => {
    api.get('/api/summoner/own').then((r) => setAccounts(r.accounts || [])).catch(() => setAccounts([]));
  }, []);
  const saveOwn = async (riotId, region, remove = false) => {
    try {
      const r = await api.post('/api/summoner/own', { riotId, platform: region, remove });
      setAccounts(r.accounts || []);
    } catch (error) {
      setView({ error: error.message });
    }
  };

  const platform = view.platform || (settings ? settings.platform : '');
  const lastSearch = useStore((s) => s.summonerLast);
  const advancedTips = useStore((s) => Boolean(s.prefs.advancedTips)); // Hinweise nur bei „Show Advanced Tooltips“

  // Zuletzt gesuchten Summoner mit Matchanzahl und Auswertungsfenster nach einem Neustart einmal wieder abfragen
  // (Riot-API; bereits geladene Matches kommen aus dem Cache).
  useEffect(() => {
    // lastSearch kommt aus ui-state.json, das beim Start nachgeladen werden kann.
    if (restoreTried || !settings || view.result || view.loading || !lastSearch) {
      return;
    }
    restoreTried = true;
    if (lastSearch.combined) {
      // Alle eigenen Konten: Matches kommen aus dem Speicher, das geht auch ohne Key.
      setView({ last: lastSearch.last || '' });
      searchCombined();
    } else if (settings.riotReady) {
      setView({ count: String(lastSearch.setting || lastSearch.count), last: lastSearch.last || '', platform: lastSearch.platform });
      search(lastSearch.riotId, lastSearch.platform, String(lastSearch.count));
    }
  }, [settings, lastSearch]);
  const section = view.section || 'overview';
  // Zurück-Liste (Nutzerwunsch): Sie entsteht nur beim Klick auf einen Spieler aus der Match-History oder „Häufige
  // Mitspieler“ (`nav` = 'player'): dann kommt das bisher angezeigte Profil dazu. Beim Zurückgehen ('back') fällt der
  // letzte Eintrag weg. Eine normale Abfrage (Suche, zuletzt gesuchte, eigene Konten; 'new') beginnt ohne Zurück-Liste.
  // Jedes Profil steht höchstens einmal darin (ein erneut besuchtes rückt ans Ende), das angezeigte nie; höchstens MAX_BACK.
  const nextBack = (result, nav) => {
    if (nav === 'more' || nav === 'refresh') {
      return view.back || [];
    }
    if (nav !== 'player' && nav !== 'back') {
      return [];
    }
    const current = entryOf(result);
    const list = (nav === 'back' ? (view.back || []).slice(0, -1) : view.back || []).filter((e) => !sameEntry(e, current));
    const previous = nav === 'back' ? null : entryOf(view.result);
    if (!previous || sameEntry(previous, current)) {
      return list.slice(-MAX_BACK);
    }
    return [...list.filter((e) => !sameEntry(e, previous)), previous].slice(-MAX_BACK);
  };
  const goBack = () => {
    const target = (view.back || [])[(view.back || []).length - 1];
    if (target?.combined) {
      searchCombined('back');
    } else if (target) {
      search(target.riotId, target.platform, target.count || view.count, 'back');
    }
  };
  const search = async (riotId, region, count = view.count, nav = 'new') => {
    const query = riotId.trim();
    // 'more' (ältere nachladen) und 'refresh' (Cache-Stand neu abfragen) behalten Modus-Filter, Bereich und Zurück-Liste.
    const keep = nav === 'more' || nav === 'refresh';
    if (!query || (view.loading && keep)) {
      return;
    }
    // Neue Abfrage während eine andere lädt oder im Rate-Limit wartet: die alte abbrechen (ihr Ergebnis zählt nicht
    // mehr), damit die neue sofort startet; ein gespeicherter Summoner kommt dann gleich aus dem Cache.
    if (view.loading) {
      await api.post('/api/summoner/cancel').catch(() => {});
    }
    const seq = ++searchSeq;
    setView({ query, platform: region, loading: true, error: null, ...(keep ? {} : { mode: [] }), section: view.section === 'live' ? 'overview' : view.section || 'overview' });
    store.set({ summonerProgress: null, summonerLoading: true, summonerCancelling: false, riotWaitUntil: 0 });
    try {
      const params = new URLSearchParams({ riotId: query, platform: region, count, laTier: store.get().dataSource.tier });
      if (keep) {
        params.set('fresh', '1'); // ausdrücklich bei Riot laden, nicht aus dem Cache, auch wenn das Rate-Limit bremst
      }
      const result = await api.get(`/api/summoner?${params}`);
      if (seq !== searchSeq) {
        return;
      }
      const name = `${result.gameName}#${result.tagLine}`;
      result.requestedCount = count;
      setView({ result, query: name, loading: false, back: nextBack(result, nav) });
      if (result.cancelled) {
        toast(`Laden abgebrochen: ${result.matches.length} Matches angezeigt. Geladenes bleibt gespeichert, der Rest kommt bei der nächsten Abfrage.`);
      }
      rememberSearch(name, region);
      // `setting` = gewählte Anzahl im Menü; `count` kann davon abweichen (Klick auf einen anderen Spieler: 20).
      store.set({ summonerLast: { riotId: name, platform: region, count, setting: view.count, last: store.get().views.summoner?.last || '' } });
    } catch (error) {
      if (seq !== searchSeq) {
        return;
      }
      // Abgebrochen, bevor etwas da war (409): das bisherige Profil bleibt stehen, kein Fehlerkasten.
      if (error.status === 409) {
        setView({ loading: false, query: view.result ? `${view.result.gameName}#${view.result.tagLine}` : query });
        toast('Abfrage abgebrochen.');
      } else {
        setView({ error: error.message, loading: false });
      }
    } finally {
      if (seq === searchSeq) {
        store.set({ summonerLoading: false, summonerCancelling: false });
      }
    }
  };

  // Entfernt nur den Eintrag aus der Schnellwahl; gespeicherte Matches bleiben im Cache.
  const removeRecent = (entry) => {
    store.set({ summonerRecent: store.get().summonerRecent.filter((r) => r.riotId !== entry.riotId || r.platform !== entry.platform) });
  };

  // Alle eigenen Konten zusammen: Matches und Mitspieler aus dem Speicher, Ränge und Meisterschaft per Riot-API
  // (falls eingerichtet). Neue Spiele kommen erst hinzu, wenn ein Konto einzeln abgefragt wird.
  const searchCombined = async (nav = 'new') => {
    if (view.loading) {
      return;
    }
    setView({ loading: true, error: null, mode: [], section: view.section === 'live' ? 'overview' : view.section || 'overview' });
    store.set({ summonerProgress: null });
    try {
      const params = new URLSearchParams({ laTier: store.get().dataSource.tier });
      const result = await api.get(`/api/summoner/combined?${params}`);
      setView({ result, loading: false, back: nextBack(result, nav) });
      store.set({ summonerLast: { combined: true, last: store.get().views.summoner?.last || '' } });
    } catch (error) {
      setView({ error: error.message, loading: false });
    }
  };

  return html`<div class="page">
    <section class="card summoner-search">
      <div class="summoner-form">
        <label class="search">
          <${Icon} name="search" size=${16} />
          <input type="search" value=${view.query} placeholder="Riot-ID, z. B. Name#EUW" spellcheck="false" autofocus
            onInput=${(e) => setView({ query: e.currentTarget.value })}
            onKeyDown=${(e) => e.key === 'Enter' && search(view.query, platform)} />
        </label>
        ${settings ? html`<${Select} label="Region" value=${platform} onChange=${(value) => setView({ platform: value })}
          options=${settings.platforms.map((p) => ({ value: p, label: p.toUpperCase() }))} />` : null}
        <${Select} label="Anzahl Matches" value=${view.count} onChange=${(count) => setView({ count })} options=${COUNTS} />
        <${Button} kind="primary" icon="search" disabled=${view.loading || !view.query.trim() || !platform} onClick=${() => search(view.query, platform)}>Abfragen<//>
      </div>
      ${Number(view.count) >= HUGE_COUNT ? html`<div class="huge-hint">
        <strong><${Icon} name="alert" size=${15} /> 1000 Matches: sehr langer erster Abruf</strong>
        <ul>
          <li>Rund ${minutes(HUGE_COUNT * SECONDS_PER_MATCH)} Minuten mit einem Dev- oder Personal-Key (100 Anfragen in 2 Minuten). Die App muss so lange offen bleiben.</li>
          <li>Ein Abbruch verliert nichts: alle 50 Matches wird gespeichert, ein neuer Versuch lädt nur den Rest.</li>
          <li>Riot hält Matches nur etwa zwei Jahre vor. Bei wenig gespielten Konten kommen weniger als 1000 zurück.</li>
          <li>Speicher: etwa 200–300 KB für diesen Spieler, dazu rund 4 MB für die Teilnehmer aller Matches (zum Aufklappen).</li>
        </ul>
      </div>` : Number(view.count) >= SLOW_COUNT ? html`<p class="muted small slow-hint"><${Icon} name="alert" size=${14} />
        Der erste Abruf von ${view.count} Matches dauert wegen Riots Rate-Limit (100 Anfragen in 2 Minuten) bis zu
        ca. ${minutes(Number(view.count) * SECONDS_PER_MATCH)} Min. Geladene Matches werden gespeichert, danach kommen nur neue Spiele hinzu.</p>` : null}
      ${recent.length || accounts.length || favorites.length ? html`<div class="recent-chips">
        ${accounts.length >= 2 ? html`<button type="button" class=${`chip-link recent own all${view.result?.combined ? ' active' : ''}`}
          disabled=${view.loading} onClick=${() => searchCombined()}><${Icon} name="user" size=${13} /> Alle meine Konten<small>${accounts.length}</small></button>` : null}
        ${accounts.map((a) => html`<button type="button" key=${`own-${a.riotId}-${a.platform}`} class="chip-link recent own" disabled=${view.loading}
          data-tip=${advancedTips ? 'Eigenes Konto abfragen' : null} onClick=${() => search(a.riotId, a.platform)}><${Icon} name="user" size=${13} /> ${a.riotId}</button>`)}
        ${favorites.filter((f) => !accounts.some((a) => sameAccount(a, f))).map((f) => html`<span key=${`fav-${f.riotId}-${f.platform}`} class="recent-entry fav">
          <button type="button" class="chip-link recent fav" disabled=${view.loading}
            onClick=${() => search(f.riotId, f.platform)}>${f.riotId}</button>
          <button type="button" class="recent-star on" aria-label=${`${f.riotId} aus den Favoriten entfernen`} title=${advancedTips ? 'Aus den Favoriten entfernen' : undefined}
            onClick=${() => toggleSummonerFavorite(f.riotId, f.platform)}><${Icon} name="star" size=${12} /></button>
        </span>`)}
        ${recent.filter((r) => !accounts.some((a) => sameAccount(a, r)) && !favorites.some((f) => sameAccount(f, r))).map((r) => html`<span key=${`${r.riotId}-${r.platform}`} class="recent-entry">
          <button type="button" class="chip-link recent" disabled=${view.loading}
            onClick=${() => search(r.riotId, r.platform)}>${r.riotId}</button>
          <button type="button" class="recent-star" aria-label=${`${r.riotId} als Favorit merken`} title=${advancedTips ? 'Als Favorit merken: bleibt in der Liste' : undefined}
            onClick=${() => toggleSummonerFavorite(r.riotId, r.platform)}><${Icon} name="star" size=${12} /></button>
          <button type="button" class="recent-remove" aria-label=${`${r.riotId} aus der Liste entfernen`} title="Aus der Liste entfernen"
            onClick=${() => removeRecent(r)}><${Icon} name="x" size=${11} /></button>
        </span>`)}
      </div>` : null}
    </section>

    ${settings && !settings.riotReady ? html`<section class="card notice">
      <p>Für die Abfrage in den Optionen die Riot-API aktivieren und einen API-Key eintragen. Kostenlose Dev-Keys gibt es unter developer.riotgames.com.</p>
      <${Button} icon="settings" onClick=${() => store.set({ dialog: 'settings' })}>Optionen öffnen<//>
    </section>` : null}
    ${view.loading ? html`<${Progress} />` : null}
    ${view.error ? html`<section class="card notice bad"><${Icon} name="alert" size=${16} /><p>${view.error}</p></section>
    <section class="card key-help">
      <strong>Neuen API-Key erstellen</strong>
      <ol>
        <li>Auf <strong><a href="https://developer.riotgames.com/" target="_blank" rel="noopener noreferrer">developer.riotgames.com</a></strong> mit dem Riot-Konto anmelden.</li>
        <li>Auf <strong>Regenerate API Key</strong> klicken.</li>
        <li><strong>Show</strong> -> <strong>Copy API Key</strong> kopieren und in den Optionen einfügen.</li>
      </ol>
      <small>Dev-Keys laufen nach 24 Stunden ab.</small>
    </section>` : null}
    ${view.result && view.back?.length ? html`<div class="summoner-back">
      <${Button} icon="undo" disabled=${view.loading} onClick=${goBack}
        tip=${view.back.length > 1 ? `Danach noch ${view.back.length - 1} weitere Profile zurück` : null}>Zurück zu ${backLabel(view.back[view.back.length - 1])}<//>
    </div>` : null}
    ${view.result || accounts.length ? html`<nav class="summoner-tabs"><${Segmented} label="Bereich" value=${section} options=${SECTIONS}
      onChange=${(value) => setView({ section: value })} /></nav>` : null}
    ${view.result?.fromCache && section !== 'live' ? html`<p class="summoner-cache-note"><${Icon} name="alert" size=${14} />
      <span>Aus dem Cache (Stand ${view.result.cachedAt ? new Date(view.result.cachedAt).toLocaleString('de-DE', { dateStyle: 'short', timeStyle: 'short' }) : 'unbekannt'}):
        Riots Rate-Limit bremst gerade, deshalb ohne neue Matches. Ränge und Mastery Points sind vom Stand der letzten Abfrage.</span>
      <${Button} icon="refresh" disabled=${view.loading} onClick=${() => search(`${view.result.gameName}#${view.result.tagLine}`, view.result.platform || platform, view.count, 'refresh')}
        tip="Bei Riot neu abfragen; wartet, bis das Rate-Limit wieder frei ist">Neu abfragen<//></p>` : null}
    ${section === 'live' ? html`<${LiveSection} accounts=${accounts} platform=${platform} data=${data} current=${currentSummoner(view.result, accounts)} />`
      : view.result ? html`<${Result} key=${`${view.result.gameName}${view.result.tagLine}`} result=${view.result} data=${data} mode=${view.mode}
        last=${view.last || ''} section=${section} accounts=${accounts} onOwn=${saveOwn}
        onMode=${(mode) => setView({ mode })} onLast=${(last) => { setView({ last }); const s = store.get().summonerLast; if (s) store.set({ summonerLast: { ...s, last } }); }} onSearch=${(riotId, region, count, nav) => search(riotId, region || view.result.platform || platform, count || view.count, nav)}
        loading=${view.loading} onLoadMore=${(count) => search(`${view.result.gameName}#${view.result.tagLine}`, view.result.platform || platform, String(count), 'more')} />`
      : !view.loading && !view.error ? html`<${Empty} title="Summoner abfragen">Gib eine Riot-ID ein, um Ränge, Champions mit Matchups, Spielstil, Meisterschaften und Spielmodi zu sehen. Ein abgefragtes Konto lässt sich als eigenes festlegen; dann zeigt der Draft deine Matchup-Bilanz.<//>` : null}
  </div>`;
}

/**
 * Text zum Fortschritt einer Summoner-Abfrage (Fortschrittskarte und Statusleiste). `riotWait`: Sekunden, die Riots
 * Rate-Limit gerade bremst ({@link useRiotWait}); deckt auch Profil-Aufrufe vor dem Match-Download ab.
 */
export function summonerProgressText(progress, cancelling, riotWait = 0) {
  if (cancelling) {
    return 'Breche ab, speichere geladene Matches …';
  }
  if (progress && progress.total === 0) {
    return `${progress.cached} Matches aus dem Cache, werte aus …`;
  }
  if (rateLimited(progress, cancelling, riotWait)) {
    const wait = waitText(riotWait || progress.waitSeconds);
    return progress && progress.total > 0
      ? `Riot-Rate-Limit erreicht: ${progress.done} von ${progress.total} geladen, weiter in ca. ${wait} …`
      : `Riot-Rate-Limit erreicht: Abfrage startet in ca. ${wait} …`;
  }
  if (progress) {
    return `Lade neue Matches ${progress.done} von ${progress.total}${progress.cached ? ` · ${progress.cached} aus dem Cache` : ''} …`;
  }
  return 'Suche Summoner …';
}

/** Hält Riots Rate-Limit die Abfrage gerade spürbar auf? Dann zeigen Karte und Statusleiste das in Gelb. */
export function rateLimited(progress, cancelling = false, riotWait = 0) {
  if (cancelling || (progress && progress.total > 0 && progress.done >= progress.total)) {
    return false;
  }
  return riotWait > 0 || Boolean(progress && progress.waitSeconds > 0);
}

const RATE_LIMIT_TIP = 'Riot erlaubt mit einem Dev- oder Personal-Key nur 100 Anfragen in 2 Minuten. Das Laden geht danach '
  + 'von selbst weiter; Abbrechen zeigt die schon geladenen Matches.';
export { RATE_LIMIT_TIP };

function Progress() {
  const progress = useStore((s) => s.summonerProgress);
  const loading = useStore((s) => s.summonerLoading);
  const cancelling = useStore((s) => s.summonerCancelling);
  const fraction = progress && progress.total ? (progress.done / progress.total) * 100 : 0;
  const remaining = progress ? progress.total - progress.done : 0;
  const riotWait = useRiotWait();
  const text = summonerProgressText(progress, cancelling, riotWait);
  const limited = rateLimited(progress, cancelling, riotWait);
  return html`<section class=${`card progress-block ${limited ? 'rate-limited' : ''}`}>
    <div class="loading"><${Spinner} small /> <span data-tip=${limited ? RATE_LIMIT_TIP : undefined}>${text}</span>
      ${loading ? html`<${Button} icon="x" disabled=${cancelling} onClick=${cancelSummonerLoad}
        tip="Laden neuer Matches abbrechen: angezeigt werden die bis jetzt geladenen, sie bleiben gespeichert">Abbrechen<//>` : null}</div>
    <div class="progress"><span style=${{ width: `${fraction}%` }}></span></div>
    ${remaining > 50 ? html`<small class="muted">Noch bis zu ca. ${minutes(remaining * SECONDS_PER_MATCH)} Min.: Riot erlaubt mit einem Dev-Key nur 100 Anfragen in 2 Minuten. Bereits geladene Matches bleiben gespeichert.</small>` : null}
  </section>`;
}

function Result({ result, data, mode, last, section, accounts, onOwn, onMode, onLast, onSearch, onLoadMore = null, loading = false }) {
  const isOwn = isOwnResult(result, accounts);
  const favorite = useStore((s) => !result.combined && s.summonerFavorites.some((f) => sameAccount(f, { riotId: `${result.gameName}#${result.tagLine}`, platform: result.platform })));
  const advanced = useStore((s) => Boolean(s.prefs.advancedTips)); // Hinweise nur bei „Show Advanced Tooltips“
  // Die gemerkten Match-Zeilen bekommen eine feste Funktion, die immer den aktuellen `onSearch` ruft: Sonst sähe ein
  // Klick auf einen Teilnehmer den Stand vom Laden des Profils (z. B. Bereich, laufendes Nachladen).
  const searchRef = useRef(onSearch);
  searchRef.current = onSearch;
  const searchLatest = useCallback((...args) => searchRef.current(...args), []);
  const [matesOpen, setMatesOpen] = useState(false);
  const [champsOpen, setChampsOpen] = useState(false);
  const [masteryShown, setMasteryShown] = useState(TOP_MASTERY);
  const modes = useMemo(() => modesOf(result.matches), [result]);
  // Mehrere Modi zusammen (Vereinigung); „Summoner's Rift“ = alle Spiele mit direktem Lane-Gegner. Alt: ein Modus als Text.
  const selected = useMemo(() => (Array.isArray(mode) ? mode : mode ? [mode] : []), [mode]);
  const inMode = useMemo(() => (selected.length === 0 ? result.matches
    : result.matches.filter((m) => selected.includes(m.mode) || (selected.includes(RIFT) && m.opponent))), [result, selected]);
  const riftGames = useMemo(() => result.matches.filter((m) => !m.remake && m.opponent).length, [result]);
  // „Summoner's Rift“ schaltet alle Rift-Modi mit an bzw. aus und behält dabei die eigene Markierung. Wird danach ein
  // einzelner Rift-Modus abgewählt, gilt nicht mehr „ganz Summoner's Rift“: dann fällt auch die Markierung weg.
  const riftModes = modes.filter((m) => m.rift).map((m) => m.mode);
  const toggleMode = (value) => {
    const on = !selected.includes(value);
    if (value === RIFT) {
      onMode(on ? [...new Set([...selected, RIFT, ...riftModes])] : selected.filter((v) => v !== RIFT && !riftModes.includes(v)));
    } else if (on) {
      onMode([...selected, value]);
    } else {
      onMode(selected.filter((v) => v !== value && !(riftModes.includes(value) && v === RIFT)));
    }
  };
  // Gewertete Spiele in der Modus-Auswahl; ein gemerktes Fenster ab dieser Größe wirkt wie „Alle“.
  const available = useMemo(() => inMode.filter((m) => !m.remake).length, [inMode]);
  const lastN = Number(last) > 0 && Number(last) < available ? Number(last) : 0;
  const matches = useMemo(() => lastGames(inMode, lastN), [inMode, lastN]);
  const stats = useMemo(() => aggregate(matches), [matches]);
  const minShared = result.minSharedGames || 3;
  const mates = useMemo(() => matesOf(result.mates || [], matches, minShared), [result, matches]);
  // Angezeigte Matches je Auswahl; ein Wechsel von Modus oder Fenster beginnt wieder mit der ersten Seite.
  const pageKey = `${selected.join(",")}|${lastN}`;
  const [paging, setPaging] = useState({ key: pageKey, shown: MATCH_PAGE });
  const shown = paging.key === pageKey ? paging.shown : MATCH_PAGE;
  // Auch zurück zur vorigen Auswahl nur die erste Seite, sonst stünden nach „Alle“ wieder alle Zeilen da.
  useEffect(() => {
    if (paging.key !== pageKey) {
      setPaging({ key: pageKey, shown: MATCH_PAGE });
    }
  }, [pageKey]);
  // Gemerkt: Tippen im Suchfeld rendert die Seite neu, die Zeilen bleiben dabei unberührt.
  // In der Übersicht aller Konten steht an jedem Match, zu welchem Konto es gehört.
  const matchRows = useMemo(() => matches.slice(0, shown).map((m) => html`<${MatchRow} key=${m.id} match=${m} data=${data}
    account=${result.combined ? result.accounts[m.account]?.riotId : null} onSearch=${searchLatest} />`), [matches, shown, data, result, searchLatest]);
  const hiddenMatches = matches.length - matchRows.length;
  // Nachladen ganz unten (Nutzerwunsch): von 20 auf 50, dann auf 100 Matches; nur bei einzelnen Profilen und solange
  // Riot beim letzten Abruf so viele lieferte, wie angefragt waren (sonst gibt es keine älteren).
  const loadedCount = result.matches.length;
  const requested = Number(result.requestedCount) || 0;
  const moreTarget = onLoadMore && !result.combined && loadedCount >= requested
    ? LOAD_MORE_STEPS.find((step) => step > Math.max(requested, loadedCount)) || null : null;
  const allGames = modes.reduce((sum, m) => sum + m.games, 0);
  const allWins = modes.reduce((sum, m) => sum + m.wins, 0);
  const { total } = stats;
  const remakes = matches.length - total.games;

  return html`<div class="summoner-result">
    ${result.combined ? html`<header class="plain-hero">
      <div class="hero-icon combined-icon"><${Icon} name="user" size=${34} /></div>
      <div class="hero-text">
        <h1>${result.gameName}</h1>
        <p class="hero-sub">${result.accounts.length} Konten · ${number(result.matches.length)} Matches aus dem Speicher</p>
        <div class="tags">${result.accounts.map((a) => html`<button type="button" key=${`${a.riotId}-${a.platform}`} class="chip-link recent own"
          onClick=${() => onSearch(a.riotId, a.platform)}>${a.riotId}<small>${a.platform.toUpperCase()} · ${a.matches}</small></button>`)}</div>
        <small class="muted">Neue Spiele kommen hinzu, wenn du ein Konto einzeln abfragst.${result.riotNote ? ` ${result.riotNote}` : ''}</small>
      </div>
    </header>` : html`<header class="plain-hero">
      <${Img} src=${result.icon} size=${72} cls="hero-icon" />
      <div class="hero-text">
        <h1>${result.gameName}<span class="muted"> #${result.tagLine}</span></h1>
        <p class="hero-sub">Level ${number(result.level)}</p>
        <div class="tags"><${Tag} kind="soft">${result.platform.toUpperCase()}<//>${isOwn ? html`<${Tag}>Mein Konto<//>` : null}</div>
      </div>
      <div class="hero-actions">
        ${isOwn ? null : html`<button type="button" class=${`fav-toggle btn ${favorite ? 'on' : ''}`} aria-pressed=${favorite}
            data-tip=${!advanced ? undefined : favorite ? 'Aus den Favoriten entfernen; der Spieler steht dann wieder in der letzten Suche' : 'Als Favorit merken: bleibt unter der Suche stehen und fällt nicht aus der letzten Suche heraus'}
            onClick=${() => toggleSummonerFavorite(`${result.gameName}#${result.tagLine}`, result.platform)}>
            <${Icon} name="star" size=${16} /><span>${favorite ? 'Favorit' : 'Als Favorit'}</span></button>`}
        ${isOwn ? html`<${Button} icon="x" tip=${advanced ? 'Dieses Konto aus deinen Konten entfernen; seine Spiele zählen dann nicht mehr zur Bilanz im Draft' : undefined}
            onClick=${() => onOwn(`${result.gameName}#${result.tagLine}`, result.platform, true)}>Nicht mehr mein Konto<//>`
          : html`<${Button} icon="user" tip=${!advanced ? undefined : `Zu deinen Konten hinzufügen (nur lokal, z. B. Zweitkonto${accounts.length ? `; bisher ${accounts.length}` : ''}): Schnellzugriff, Live-Spiel und gemeinsame Matchup-Bilanz im Draft`}
            onClick=${() => onOwn(`${result.gameName}#${result.tagLine}`, result.platform)}>Als mein Konto festlegen<//>`}
      </div>
    </header>`}

    ${section === 'overview' ? html`<div class="rank-cards">
      ${result.ranked.length === 0 ? html`<div class="rank-card"><span class="muted">Keine Ranked-Platzierung</span></div>` : null}
      ${[...result.ranked].sort((a, b) => queueOrder(a.queue) - queueOrder(b.queue) || (a.account || '').localeCompare(b.account || ''))
        .map((r) => html`<div class=${`rank-card${r.tier ? ` tinted rank-${r.tier.toLowerCase()}` : ""}`} key=${`${r.queue}-${r.account || ''}`}>
        <small class="muted">Ranked ${r.queue}${r.account ? ` · ${r.account}` : ''}</small>
        <strong>${r.tier} ${r.division}</strong>
        <span>${r.lp} LP</span>
        <span class=${wrClass(r.winRate)}>${percent(r.winRate)} WR</span>
        <small class="muted">${number(r.wins)} S / ${number(r.losses)} N</small>
      </div>`)}
    </div>` : null}

    ${section === 'mastery' ? html`<${MasterySection} mastery=${result.mastery} data=${data} />` : null}
    ${modes.length && section !== 'mastery' ? html`<div class="summoner-filter">
      <div class="mode-chips" role="group" aria-label="Spielmodus (mehrere wählbar)">
        <button type="button" class=${selected.length === 0 ? 'active' : ''} aria-pressed=${selected.length === 0} onClick=${() => onMode([])}>Alle <small>${allGames}</small></button>
        ${riftGames ? html`<button type="button" class=${`rift${selected.includes(RIFT) ? ' active' : ''}`} aria-pressed=${selected.includes(RIFT)}
          data-tip="Alle Spiele auf Summoner's Rift mit direktem Lane-Gegner, egal in welcher Queue" onClick=${() => toggleMode(RIFT)}>Summoner's Rift <small>${riftGames}</small></button>` : null}
        ${[...modes].sort((a, b) => Number(a.rift) - Number(b.rift) || b.games - a.games).map((m) => html`<button type="button" key=${m.mode} class=${selected.includes(m.mode) ? 'active' : ''} aria-pressed=${selected.includes(m.mode)} onClick=${() => toggleMode(m.mode)}>${m.mode} <small>${m.games}</small></button>`)}
      </div>
      ${available > LAST_STEPS[0] ? html`<${Select} label="Auswertung" value=${lastN ? String(lastN) : ''} onChange=${onLast} options=${lastOptions(available)}
        tip="Übersicht, Champions und Spielstil nur aus den neuesten Spielen der Auswahl rechnen; abgerufen bleiben alle Matches" />` : null}
    </div>` : null}

    ${section === 'champions' ? html`<${ChampionsSection} matches=${matches} data=${data} recommendations=${result.recommendations} />` : null}
    ${section === 'style' ? html`<${StyleSection} matches=${matches} data=${data} totalChampions=${data.champions.length} />` : null}
    ${section === 'overview' ? html`<div class="report-head">
      <div class="kpi"><strong>${total.games}</strong><span>${lastN ? `der letzten ${lastN} von ${available} Spielen ausgewertet` : 'Matches ausgewertet'}${remakes > 0 ? ` (${remakes} Remakes ohne Wertung)` : ''}</span></div>
      <div class="kpi"><strong class=${total.games ? wrClass(total.wins / total.games) : ''}>${total.games ? percent(total.wins / total.games) : '–'}</strong><span>${total.wins} S / ${total.games - total.wins} N</span></div>
      <div class="kpi"><strong>${total.games ? kda(total.kills, total.deaths, total.assists) : '–'}</strong><span>Ø KDA</span></div>
      <div class="kpi"><strong>${total.games ? duration(Math.round(total.seconds / total.games)) : '–'}</strong><span>Ø Spieldauer</span></div>
    </div>` : null}

    ${section === 'overview' ? html`<div class="summoner-grid">
      <div class="summoner-main">
      <${Card} title="Meistgespielte Champions">
        ${stats.champions.length === 0 ? html`<p class="muted">Keine Matches in dieser Auswahl.</p>` : html`<${SortGrid} rank
          head=${['Champion', 'Spiele', 'Anteil', 'WR', 'S / N', 'KDA', 'Ø K / D / A', 'CS/Min']}
          items=${stats.champions} limit=${champsOpen ? 0 : TOP_CHAMPS}
          values=${[(c) => champName(data, c.key, c.name), (c) => c.games, (c) => c.games, (c) => c.wins / c.games, (c) => c.wins, (c) => kdaValue(c),
            (c) => c.kills / c.games, (c) => (c.seconds ? c.cs / (c.seconds / 60) : null)]}
          cells=${(c) => [
            html`<${ChampionCell} data=${data} championKey=${c.key} name=${c.name} />`,
            c.games,
            html`<span class="muted">${percent(c.games / total.games, 0)}</span>`,
            wrCell(c.wins, c.games),
            `${c.wins} / ${c.games - c.wins}`,
            kda(c.kills, c.deaths, c.assists),
            `${(c.kills / c.games).toFixed(1)} / ${(c.deaths / c.games).toFixed(1)} / ${(c.assists / c.games).toFixed(1)}`,
            c.seconds ? (c.cs / (c.seconds / 60)).toFixed(1) : '–',
          ]} />`}
        ${stats.champions.length > TOP_CHAMPS ? html`<${MoreToggle} open=${champsOpen} total=${stats.champions.length} top=${TOP_CHAMPS} onToggle=${() => setChampsOpen(!champsOpen)} />` : null}
      <//>
      <${Card} title="Letzte Matches" aside=${html`<span class="muted">${hiddenMatches > 0 ? `${matchRows.length} von ${matches.length}` : matches.length} angezeigt</span>`}>
        <div class="match-list">${matchRows}</div>
        ${hiddenMatches > 0 ? html`<div class="more-row">
          <button type="button" class="more-toggle" onClick=${() => setPaging({ key: pageKey, shown: shown + MATCH_PAGE })}>
            ${Math.min(MATCH_PAGE, hiddenMatches)} weitere anzeigen<span class="more-arrow" aria-hidden="true">▼</span>
          </button>
          ${hiddenMatches > MATCH_PAGE ? html`<button type="button" class="more-toggle" onClick=${() => setPaging({ key: pageKey, shown: matches.length })}>
            Alle ${matches.length} anzeigen</button>` : null}
        </div>` : null}
        ${matches.length === 0 ? html`<p class="muted">Keine Matches in dieser Auswahl.</p>` : null}
        ${moreTarget && hiddenMatches <= 0 ? html`<div class="more-row">
          <button type="button" class="more-toggle" disabled=${loading}
            data-tip=${`Lädt bei Riot ältere Matches nach, bis ${moreTarget} Spiele erreicht sind (Rate-Limit: dauert etwas)`}
            onClick=${() => { setPaging({ key: pageKey, shown: moreTarget }); onLoadMore(moreTarget); }}>
            ${loading ? html`<${Spinner} small /> Lade Matches …` : `Weitere ${moreTarget - loadedCount} Matches laden`}<span class="more-arrow" aria-hidden="true">▼</span>
          </button>
        </div>` : null}
      <//>
      </div>
      <div class="summoner-side">
        <${Card} title="Spielmodi" aside=${lastN ? html`<span class="muted">alle abgerufenen</span>` : null}>
          ${modes.length === 0 ? html`<p class="muted">Keine Matches gefunden.</p>` : html`<${SortGrid} head=${['Modus', 'Spiele', 'WR']} items=${modes}
            values=${[(m) => m.mode, (m) => m.games, (m) => m.wins / m.games]}
            cells=${(m) => [m.mode, m.games, wrCell(m.wins, m.games)]} />`}
        <//>
        ${stats.roles.length ? html`<${Card} title="Rollen"><${SortGrid} head=${['Rolle', 'Spiele', 'WR']} items=${stats.roles}
          values=${[(r) => r.position, (r) => r.games, (r) => r.wins / r.games]}
          cells=${(r) => [r.position, r.games, wrCell(r.wins, r.games)]} /><//>` : null}
        <${Card} title="Mastery Points" aside=${html`<span class="muted">gesamtes Konto</span>`}>
          ${result.mastery.length === 0 ? html`<p class="muted">Keine Daten.</p>` : html`<${SortGrid} head=${['Champion', 'Level', 'Punkte']} items=${result.mastery} limit=${masteryShown}
            values=${[(m) => champName(data, m.championKey), (m) => m.level, (m) => m.points]}
            cells=${(m) => [html`<${ChampionCell} data=${data} championKey=${m.championKey} />`, m.level, number(m.points)]} />`}
          ${result.mastery.length > TOP_MASTERY ? html`<${StepToggle} shown=${Math.min(masteryShown, result.mastery.length)} total=${result.mastery.length} top=${TOP_MASTERY} step=${MASTERY_STEP} onChange=${setMasteryShown} />` : null}
        <//>
        <${Card} title="Häufige Mitspieler">
          ${mates.length === 0 ? html`<p class="muted">Keine Mitspieler mit mindestens ${minShared} gemeinsamen Spielen in dieser Auswahl.</p>` : html`<${SortGrid}
            head=${['Mitspieler', 'Spiele', 'WR', 'S / N']} items=${mates} limit=${matesOpen ? 0 : TOP_N}
            values=${[(m) => (m.name ? `${m.name}#${m.tag}` : null), (m) => m.games, (m) => m.wins / m.games, (m) => m.wins]}
            cells=${(m) => {
              const together = m.wins / m.games;
              const without = m.otherGames ? m.otherWins / m.otherGames : null;
              const diff = without === null ? null : (together - without) * 100;
              return [
                m.name ? html`<button type="button" class="mate-link" onClick=${() => onSearch(`${m.name}#${m.tag}`, null, OTHER_PLAYER_COUNT, 'player')}>${m.name}<span class="muted">#${m.tag}</span></button>`
                  : html`<span class="muted">Unbekannter Spieler</span>`,
                m.games,
                wrCell(m.wins, m.games, without === null ? 'Keine Spiele ohne diesen Mitspieler' : `Ohne diesen Mitspieler: ${percent(without)} WR (${diff > 0 ? '+' : ''}${diff.toLocaleString('de-DE', { minimumFractionDigits: 1, maximumFractionDigits: 1 })} Pp.)`),
                html`<span class="nowrap">${m.wins} / ${m.games - m.wins}</span>`,
              ];
            }} />`}
          ${mates.length > TOP_N ? html`<${MoreToggle} open=${matesOpen} total=${mates.length} top=${TOP_N} onToggle=${() => setMatesOpen(!matesOpen)} />` : null}
          <p class="muted small">Riot meldet keine Premades. Als Mitspieler zählt, wer in dieser Auswahl mehrfach im eigenen Team war; die WR ist die gemeinsame, beim Darüberfahren steht deine Winrate ohne diesen Mitspieler.</p>
        <//>
      </div>
    </div>` : null}

    ${advanced ? html`<p class="muted small">Winrates und meistgespielte Champions beziehen sich auf die abgerufenen Matches bzw. das gewählte Auswertungsfenster. Riot bietet keine Gesamtstatistik je Champion an; über das ganze Konto gibt es nur die Meisterschaft.</p>` : null}
  </div>`;
}

function ChampionCell({ data, championKey, name }) {
  const champion = data.championByKey.get(championKey);
  if (!champion) {
    return html`<span>${name || `Champion ${championKey}`}</span>`;
  }
  return html`<button type="button" class="champion-link" onClick=${() => go('champions', champion.id)}>
    <${Img} src=${champion.icon} size=${28} cls="round" /><span>${champion.name}</span>
  </button>`;
}

/** Eine Zeile der Match-Liste; ein Klick auf die Zeile (außer auf Symbole) oder den Pfeil klappt alle Teilnehmer auf. */
function MatchRow({ match: m, data, account, onSearch }) {
  const [open, setOpen] = useState(false);
  const outcome = m.remake ? 'remake' : m.win ? 'win' : 'loss';
  const champion = data.championByKey.get(m.championKey);
  const toggle = (e) => {
    if (!e.target.closest('button:not(.match-toggle), a')) {
      setOpen(!open);
    }
  };
  return html`<div class=${`match-entry${open ? ' open' : ''}`}>
    <div class=${`match-row ${outcome}`} onClick=${toggle}>
      <div class="match-outcome"><strong>${m.remake ? 'Remake' : m.win ? 'Sieg' : 'Niederlage'}</strong><small>${duration(m.durationSec)}</small></div>
      ${champion ? html`<button type="button" class="icon-link" onClick=${() => go('champions', champion.id)}><${Img} src=${champion.icon} size=${38} cls="round" tip=${champion.name} /></button>` : html`<span>${m.championName}</span>`}
      <${SpellIcons} data=${data} keys=${m.spells} size=${19} />
      <div class="match-info"><strong>${m.mode}</strong><small class="muted">${[m.position, ago(m.endedAt), account].filter(Boolean).join(' · ')}</small></div>
      <div class="match-kda"><strong>${m.kills} / ${m.deaths} / ${m.assists}</strong><small class="muted">${kda(m.kills, m.deaths, m.assists)} KDA · ${m.cs} CS</small></div>
      <span class="match-items"><${ItemIcons} data=${data} ids=${m.items} size=${26} /></span>
      <button type="button" class="match-toggle" aria-expanded=${open} aria-label=${open ? 'Teilnehmer ausblenden' : 'Alle Teilnehmer anzeigen'}
        title=${open ? 'Teilnehmer ausblenden' : 'Alle Teilnehmer anzeigen'}><${Icon} name="chevron" size=${16} /></button>
    </div>
    ${open ? html`<${MatchDetail} id=${m.matchId || m.id} data=${data} onSearch=${onSearch} />` : null}
  </div>`;
}

const OBJECTIVES = [
  ['tower', 'Türme'], ['inhibitor', 'Inhibitoren'], ['horde', 'Grubs'], ['riftHerald', 'Herold'], ['dragon', 'Drachen'],
  ['baron', 'Baron'], ['atakhan', 'Atakhan'],
];
const shortNumber = (value) => (value >= 1000 ? `${(value / 1000).toLocaleString('de-DE', { maximumFractionDigits: 1 })}k` : String(value));

/**
 * Alle Teilnehmer eines Matches wie bei op.gg: beide Teams (Arena: Duos nach Platzierung) mit KDA, Schaden, CS, Gold,
 * Sicht, Runen, Spells und Items. Daten aus dem Cache, fehlt das Match dort, lädt das Backend es einmal nach. Ein Klick
 * auf einen Namen fragt dessen aktuelle Riot-ID ab und öffnet sein Profil.
 */
function MatchDetail({ id, data, onSearch }) {
  const { data: match, error, loading } = useFetch(`/api/summoner/match/${encodeURIComponent(id)}`);
  const [opening, setOpening] = useState(null);
  const [openError, setOpenError] = useState(null);
  const advancedTips = useStore((s) => Boolean(s.prefs.advancedTips)); // Tooltip am Namen nur bei „Show Advanced Tooltips“ (Nutzerwunsch)
  if (loading && !match) {
    return html`<div class="match-detail"><${Spinner} /></div>`;
  }
  if (error || !match) {
    return html`<div class="match-detail"><p class="muted">${error?.message || 'Teilnehmer nicht verfügbar.'}</p></div>`;
  }
  const players = match.teams.flatMap((t) => t.players);
  const maxDamage = Math.max(1, ...players.map((p) => p.damage));
  const minutes = Math.max(1, match.durationSec / 60);
  const openProfile = async (p) => {
    setOpening(p.slot);
    setOpenError(null);
    try {
      const r = await api.get(`/api/summoner/match/${encodeURIComponent(id)}/player/${p.slot}`);
      onSearch(r.riotId, r.platform, OTHER_PLAYER_COUNT, 'player');
    } catch (e) {
      // Abgebrochen (409): kein Fehlertext, der Nutzer hat es selbst beendet.
      if (e.status !== 409) {
        setOpenError(e.message);
      }
    } finally {
      setOpening(null);
    }
  };
  return html`<div class="match-detail">
    ${openError ? html`<p class="bad small">${openError}</p>` : null}
    ${match.teams.map((team, index) => {
      const objectives = OBJECTIVES.filter(([key]) => team.objectives[key] > 0).map(([key, label]) => `${label} ${team.objectives[key]}`);
      const title = match.arena ? `Platz ${team.placement || '–'}` : `${team.side === 'blue' ? 'Blaues' : team.side === 'red' ? 'Rotes' : ''} Team`;
      return html`<div key=${index} class=${`match-team ${team.win ? 'win' : 'loss'}`}>
        <div class="match-team-head">
          <strong>${team.win ? 'Sieg' : 'Niederlage'}</strong><span class="muted">${title}</span>
          <span class="muted">${team.kills} Kills · ${shortNumber(team.gold)} Gold${objectives.length ? ` · ${objectives.join(' · ')}` : ''}</span>
          ${team.bans.length ? html`<span class="match-bans" data-tip="Bans"><${Icon} name="x" size=${12} />${team.bans.map((key) => {
            const c = data.championByKey.get(key);
            return c ? html`<${Img} key=${key} src=${c.icon} size=${20} cls="round" tip=${c.name} />` : null;
          })}</span>` : null}
        </div>
        <table class="data match-players">
          <thead><tr><th>Champion</th><th>Spieler</th><th>KDA</th><th>Schaden</th><th>CS</th><th>Gold</th><th>Sicht</th><th>Items</th></tr></thead>
          <tbody>${team.players.map((p) => {
            const c = data.championByKey.get(p.championKey);
            return html`<tr key=${p.slot} class=${p.self ? 'self' : ''}>
              <td><span class="match-player-champ">
                <span class="match-champ-icon">${c ? html`<${Img} src=${c.icon} size=${32} cls="round" tip=${c.name} />` : p.championName}<small>${p.level}</small></span>
                <span class="match-player-loadout"><${SpellIcons} data=${data} keys=${p.spells} size=${15} /><${RuneIcons} data=${data} ids=${p.runes} size=${15} /></span>
              </span></td>
              <td class="match-player-name">${p.bot ? html`<span class="muted">KI-Spieler</span>`
                : p.self ? html`<strong>${p.name}</strong>`
                : html`<button type="button" class="mate-link" disabled=${opening !== null} onClick=${() => openProfile(p)}
                    data-tip=${advancedTips ? `Profil dieses Spielers abfragen (letzte ${OTHER_PLAYER_COUNT} Matches)` : undefined}>${p.name || 'Unbekannt'}<span class="muted">#${p.tag}</span>${opening === p.slot ? html` <${Spinner} />` : null}</button>`}
                ${p.own && !p.self ? html` <${Tag} kind="soft">Mein Konto<//>` : null}</td>
              <td class="nowrap"><strong>${p.kills} / ${p.deaths} / ${p.assists}</strong>
                <small class="muted">${kda(p.kills, p.deaths, p.assists)}${p.kp !== null ? ` · ${percent(p.kp, 0)} KP` : ''}</small></td>
              <td><span class="match-damage" data-tip=${`${number(p.damage)} Schaden an Champions · ${number(p.taken)} erlitten`}>
                <small>${number(p.damage)}</small><span class="match-damage-bar"><span style=${{ width: `${(p.damage / maxDamage) * 100}%` }}></span></span></span></td>
              <td class="nowrap">${p.cs}<small class="muted">${(p.cs / minutes).toFixed(1)}/Min</small></td>
              <td>${shortNumber(p.gold)}</td>
              <td class="nowrap" data-tip=${`Wards gesetzt ${p.wardsPlaced} · zerstört ${p.wardsKilled} · Control Wards ${p.controlWards}`}>${p.vision}
                <small class="muted">${p.wardsPlaced} / ${p.wardsKilled}</small></td>
              <td><${ItemIcons} data=${data} ids=${p.items} size=${22} /></td>
            </tr>`;
          })}</tbody>
        </table>
      </div>`;
    })}
  </div>`;
}
