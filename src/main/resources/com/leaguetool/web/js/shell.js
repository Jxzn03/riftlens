// App-Rahmen: Navigation, Filterleiste, Schnellsuche, Dialoge, Statuszeile.
import { html, useState, useEffect, useMemo, useRef } from '/vendor/htm-preact.js';
import { store, useStore, useFetch, useStatsUrl, api, go, normalize, percent, toast, setPref, TIERS, REGIONS, gamePatch,
  clearResponseCache, cancelSummonerLoad, flashStatus, useRiotWait, waitText,
  useAdvancedTips,
} from './core.js';
import { Icon, Img, Button, Select, Segmented, Switch, Spinner, Loading, ErrorNote, ConfirmHost, confirmDialog, Modal, ErrorBoundary } from './ui.js';
import { ChampionsView } from './champions.js';
import { ItemsView } from './items.js';
import { RuneReference } from './runes.js';
import { AbilityReference } from './abilities.js';
import { SimulatorView } from './simulator.js';
import { sendToSimulator } from './sim-setup.js';
import { SummonerView, summonerProgressText, rateLimited, RATE_LIMIT_TIP } from './summoner.js';
import { DraftView } from './draft.js';
import { PatchNotesView } from './patch.js';
import { clearFavorites } from './favorites.js';
import { loadData } from './startup.js';
import { checkUpdate, installUpdate, updateLabel, showReleaseHistory, closeReleaseNotes } from './update.js';

const NAV = [
  { view: 'draft', label: 'Draft', icon: 'target' },
  { view: 'champions', label: 'Champions', icon: 'swords' },
  { view: 'items', label: 'Items', icon: 'box' },
  { view: 'simulator', label: 'Simulator', icon: 'sliders' },
  { view: 'summoner', label: 'Summoner', icon: 'user' },
];

/** Nur diese Ansichten zeigen Lolalytics-Statistiken und brauchen die Filter der Kopfleiste. */
const STAT_VIEWS = ['champions', 'draft'];
/** Der Draft wählt Rollen pro Champion, der Rollenfilter der Kopfleiste gilt dort nicht. */
const ROLE_FILTER_VIEWS = ['champions'];

const VIEW_COMPONENTS = {
  champions: ChampionsView, items: ItemsView, simulator: SimulatorView, summoner: SummonerView, draft: DraftView,
  patch: PatchNotesView, // Unterseite ohne Eintrag in der Navigation, geöffnet über den Patch in der Kopfleiste
};

export function App() {
  const data = useStore((s) => s.data);
  const bootError = useStore((s) => s.bootError);
  const route = useStore((s) => s.route);
  const theme = useStore((s) => s.theme);
  const dialog = useStore((s) => s.dialog);
  const palette = useStore((s) => s.palette);
  // Nur für die Fehlergrenzen: Mit dem Schließen verschwindet auch ein gemerkter Fehler.
  const notes = useStore((s) => Boolean(s.releaseNotes));
  const confirm = useStore((s) => Boolean(s.confirm));
  const reference = useStore((s) => s.reference);

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
  }, [theme]);
  // Gleiches Element wie beim letzten Rendern: Schnellsuche, Dialoge oder Theme rendern die Ansicht nicht mit. Die
  // Ansichten hängen nur an `id` und eigenen Store-Abos (auch `data`).
  const View = VIEW_COMPONENTS[route.view];
  const view = useMemo(() => html`<${View} key=${route.view} id=${route.id} />`, [View, route.view, route.id]);

  if (bootError && !data) {
    return html`<div class="boot boot-error">
      <${Icon} name="alert" size=${36} />
      <h2>Spieldaten konnten nicht geladen werden</h2>
      <p>${bootError}</p>
      <${Button} kind="primary" icon="refresh" onClick=${() => retryBoot()}>Erneut versuchen<//>
    </div>`;
  }
  if (!data) {
    return html`<div class="boot"><div class="boot-mark"></div><p>Lade Spieldaten …</p></div>`;
  }
  return html`<div class="app">
    <${Rail} active=${route.view} />
    <div class="main">
      <${ErrorBoundary} fallback=${topBarFailed}><${TopBar} data=${data} view=${route.view} /><//>
      <main class="content"><${ErrorBoundary} resetKey=${`${route.view}/${route.id}`}>${view}<//></main>
      <${ErrorBoundary} fallback=${statusBarFailed}><${StatusBar} /><//>
    </div>
    ${palette ? html`<${ErrorBoundary} key="palette" fallback=${dialogFailed('Schnellsuche', () => store.set({ palette: false }))}><${Palette} data=${data} /><//>` : null}
    ${dialog === 'settings' ? html`<${ErrorBoundary} key="settings" fallback=${dialogFailed('Optionen', closeDialog)}><${SettingsDialog} /><//>` : null}
    ${notes ? html`<${ErrorBoundary} key="notes" fallback=${dialogFailed('Versionshinweise', closeReleaseNotes)}><${ReleaseNotesDialog} /><//>` : null}
    <${ErrorBoundary} key="toast" fallback=${nothing}><${Toast} /><//>
    ${confirm ? html`<${ErrorBoundary} key="confirm" fallback=${dialogFailed('Rückfrage', cancelConfirm)}><${ConfirmHost} /><//>` : null}
    ${reference ? html`<${ErrorBoundary} key="reference" fallback=${dialogFailed('Details', closeReference)}><${ReferenceDialog} data=${data} reference=${reference} /><//>` : null}
  </div>`;
}

/** Die App in der letzten Fehlergrenze: fängt, was der Rahmen selbst oder die Navigation wirft. */
export function Root() {
  return html`<${ErrorBoundary} title="RiftLens konnte nicht angezeigt werden" text="Der Fehler steht im Protokoll."><${App} /><//>`;
}

// ------------------------------------------------------------------ Ersatz für ausgefallene Nebenbereiche

const nothing = () => null;

const areaNote = (text, retry) => html`<span class="note bad" role="alert"><${Icon} name="alert" size=${15} />${text}
  <${Button} kind="ghost" icon="refresh" onClick=${retry}>Erneut versuchen<//></span>`;

const topBarFailed = (retry) => html`<header class="topbar">${areaNote('Die Kopfleiste konnte nicht angezeigt werden.', retry)}</header>`;

const statusBarFailed = (retry) => html`<footer class="statusbar" role="alert">
  <span class="bad">Die Statusleiste konnte nicht angezeigt werden.</span>
  <button type="button" class="status-cancel" onClick=${retry}>Erneut versuchen</button>
</footer>`;

// Mit `Modal`, damit er sich wie jeder Dialog schließen lässt (Kreuz, Escape, Klick daneben).
const dialogFailed = (title, close) => (retry) => html`<${Modal} title=${title} onClose=${close}>
  ${areaNote('Dieser Dialog konnte nicht angezeigt werden.', retry)}
<//>`;

const closeReference = () => store.set({ reference: null });

/** Fenster zum Nachschlagen: Fähigkeiten eines Champions (`abilities`) oder Runen (`runes`), aus jeder Ansicht. */
function ReferenceDialog({ data, reference: { view, id } }) {
  const champion = view === 'abilities' ? data.championById.get(id) : null;
  if (view === 'abilities' && !champion) {
    return null;
  }
  const send = (side) => {
    closeReference();
    sendToSimulator(side, { champion });
  };
  const footer = champion ? html`<${Button} onClick=${() => send('enemy')}>Als Gegner in den Simulator<//>
    <${Button} kind="primary" onClick=${() => send('me')}>In den Simulator<//>` : null;
  return html`<${Modal} key=${`${view}/${id}`} title=${champion ? `Fähigkeiten: ${champion.name}` : 'Runen'} cls="wide" onClose=${closeReference} footer=${footer}>
    ${champion ? html`<${AbilityReference} championId=${champion.id} />` : html`<${RuneReference} data=${data} id=${id} />`}
  <//>`;
}

function cancelConfirm() {
  const request = store.get().confirm;
  store.set({ confirm: null });
  request?.resolve(false);
}

function retryBoot() {
  store.set({ bootError: null });
  api.post('/api/reload').finally(loadData);
}

function Rail({ active }) {
  return html`<nav class="rail" aria-label="Hauptnavigation">
    <div class="rail-logo"><svg viewBox="0 0 32 32" width="30" height="30" aria-hidden="true"><path d="M16 3 28 10v12l-12 7-12-7V10z" fill="none" stroke="currentColor" stroke-width="2"/><path d="M12 10v12h9" fill="none" stroke="var(--accent-2)" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/></svg></div>
    <div class="rail-group">
      ${NAV.map((n) => html`<button type="button" key=${n.view} class=${`rail-btn ${active === n.view ? 'active' : ''}`} aria-current=${active === n.view ? 'page' : undefined} onClick=${() => go(n.view)}>
        <${Icon} name=${n.icon} size=${20} /><span>${n.label}</span>
      </button>`)}
    </div>
    <div class="rail-group rail-bottom">
      <button type="button" class="rail-btn" onClick=${() => store.set({ dialog: 'settings' })}><${Icon} name="settings" size=${19} /><span>Optionen</span></button>
    </div>
  </nav>`;
}

const PERIODS = [
  { value: '30', label: '30 Tage', tip: 'Die letzten 30 Tage (größte Stichprobe, mehrere Patches)' },
  { value: 'patch', label: 'Letzter Patch', tip: 'Nur der aktuelle Patch' },
];

function TopBar({ data, view }) {
  const filter = useStore((s) => s.filter);
  const dataSource = useStore((s) => s.dataSource);
  const theme = useStore((s) => s.theme);
  const advancedTips = useAdvancedTips();
  const metaUrl = useStatsUrl('/api/stats/meta');
  const meta = useFetch(metaUrl, { keep: true });
  const setFilter = (patch) => store.set({ filter: { ...store.get().filter, ...patch } });
  const setSource = (patch) => store.set({ dataSource: { ...store.get().dataSource, ...patch } });

  // Basis der Winrate-Färbung: Durchschnitt des aktuell gewählten Lolalytics-Datensatzes.
  useEffect(() => {
    store.set({ avgWinRate: meta.data && meta.data.avgWinRate !== undefined ? meta.data.avgWinRate : null });
  }, [meta.data]);

  let count = '';
  if (meta.error) {
    count = meta.error.message;
  } else if (meta.data) {
    count = `${(meta.data.analysed / 1e6).toLocaleString('de-DE', { maximumFractionDigits: 1 })} Mio. Picks · Ø ${percent(meta.data.avgWinRate)} WR`;
  }

  return html`<header class="topbar">
    <button type="button" class="palette-trigger" onClick=${() => store.set({ palette: true })}>
      <${Icon} name="search" size=${16} /><span>Alles durchsuchen …</span><kbd>Strg K</kbd>
    </button>
    ${STAT_VIEWS.includes(view) ? html`<div class="filters">
      <${Segmented} label="Zeitraum" value=${dataSource.period} options=${advancedTips ? PERIODS : PERIODS.map(({ tip, ...option }) => option)} onChange=${(period) => setSource({ period })} />
      <${Select} label="Server" value=${dataSource.region} options=${REGIONS} onChange=${(region) => setSource({ region })} />
      <${Select} label="Rang-Bereich" value=${dataSource.tier} options=${TIERS} onChange=${(tier) => setSource({ tier })} />
      ${ROLE_FILTER_VIEWS.includes(view) ? html`<${Select} label="Rolle" value=${filter.role} onChange=${(role) => setFilter({ role })}
        options=${[{ value: '', label: 'Alle Rollen' }, ...(meta.data ? meta.data.roles : [])]} />` : null}
      <span class="match-count" data-tip=${advancedTips ? 'Analysierte Champion-Picks und durchschnittliche Winrate laut Lolalytics' : undefined}>${count}</span>
    </div>` : null}
    <div class="topbar-end">
      <button type="button" class=${`patch-chip ${data.offline ? 'offline' : ''} ${view === 'patch' ? 'active' : ''}`} onClick=${() => go('patch')}
        data-tip=${advancedTips ? `${data.offline ? 'Offline aus dem Cache' : 'Aktueller Patch'} (Data Dragon ${data.patch}). Klick zeigt die Patch-Notes.` : undefined}>
        <i></i>Patch ${gamePatch(data.patch)}
      </button>
      <${Button} icon="refresh" kind="icon" title="Neu laden" tip="Spieldaten neu laden"
        onClick=${() => { store.set({ status: 'Lade Spieldaten …' }); api.post('/api/reload').catch((e) => toast(e.message, 'error')); }} />
      <${Button} icon=${theme === 'dark' ? 'sun' : 'moon'} kind="icon" title=${theme === 'dark' ? 'Helles Design' : 'Dunkles Design'}
        tip=${theme === 'dark' ? 'Helles Design' : 'Dunkles Design'} onClick=${() => store.set({ theme: theme === 'dark' ? 'light' : 'dark' })} />
    </div>
  </header>`;
}

function StatusBar() {
  const status = useStore((s) => s.status);
  const busy = useStore((s) => s.busy);
  const connected = useStore((s) => s.connected);
  const appVersion = useStore((s) => s.data?.appVersion);
  return html`<footer class="statusbar">
    <span class="status-busy">${busy > 0 ? html`<${Spinner} small />` : null}</span>
    <span class="status-text">${status}</span>
    <${SummonerStatus} />
    ${connected ? null : html`<span class="bad">Verbindung zum Programm getrennt</span>`}
    ${appVersion ? html`<${UpdateStatus} version=${appVersion} />` : null}
  </footer>`;
}

const RIOT_WAIT_TIP = 'Riot erlaubt mit einem Dev- oder Personal-Key nur 100 Anfragen in 2 Minuten. Die wartende Abfrage läuft danach von selbst weiter.';

/**
 * Laufende Summoner-Abfrage in der Statusleiste (auch aus anderen Tabs sichtbar), mit „Abbrechen“. Ohne laufende
 * Abfrage, aber mit spürbarem Warten auf Riots Rate-Limit (z. B. Klick auf einen Spieler, Live-Spiel) steht dort der
 * gelbe Countdown allein.
 */
function SummonerStatus() {
  const loading = useStore((s) => s.summonerLoading);
  const progress = useStore((s) => s.summonerProgress);
  const cancelling = useStore((s) => s.summonerCancelling);
  const riotWait = useRiotWait();
  if (!loading) {
    return riotWait > 0 ? html`<span class="status-summoner rate-limited" data-tip=${RIOT_WAIT_TIP}>
      <${Icon} name="alert" size=${13} />Riot-Rate-Limit erreicht: nächste Abfrage in ca. ${waitText(riotWait)}
      <button type="button" class="status-cancel" onClick=${cancelSummonerLoad}
        data-tip="Wartende Riot-Anfragen abbrechen: danach wird nichts nachgeladen">
        <${Icon} name="x" size=${12} />Abbrechen</button></span>` : null;
  }
  // Rate-Limit: gelb hervorgehoben, damit klar ist, woran das Warten liegt.
  const limited = rateLimited(progress, cancelling, riotWait);
  return html`<span class=${`status-summoner ${limited ? 'rate-limited' : ''}`} data-tip=${limited ? RATE_LIMIT_TIP : undefined}>
    ${limited ? html`<${Icon} name="alert" size=${13} />` : html`<${Spinner} small />`}Summoner: ${summonerProgressText(progress, cancelling, riotWait)}
    <button type="button" class="status-cancel" disabled=${cancelling} onClick=${cancelSummonerLoad}
      data-tip="Laden neuer Matches abbrechen: angezeigt werden die bis jetzt geladenen, sie bleiben gespeichert">
      <${Icon} name="x" size=${12} />Abbrechen</button>
  </span>`;
}

let announcedUpdateResult = false;

/**
 * Version unten rechts (Klick sucht nach Updates), daneben der Stand der Update-Prüfung. Ein gefundenes Update
 * startet per Klick; lässt es sich nicht automatisch installieren, führt der Klick zur Release-Seite.
 */
function UpdateStatus({ version }) {
  const update = useStore((s) => s.update);
  useEffect(() => {
    if (update?.lastResult && !announcedUpdateResult) {
      announcedUpdateResult = true;
      toast(update.lastResult.text, update.lastResult.ok ? 'info' : 'error');
    }
  }, [update?.lastResult]);

  const phase = update?.phase || 'idle';
  const busy = phase !== 'idle';
  let extra = null;
  if (busy) {
    extra = html`<span class="status-update working">${phase === 'checking' ? html`<${Spinner} small />` : null}${updateLabel(update)}</span>`;
  } else if (update?.available && update.canInstall) {
    extra = html`<button type="button" class="status-update available" onClick=${() => installUpdate(confirmDialog)}
      data-tip=${update.errorKind === 'install' ? `${update.error}. Klick versucht es erneut.` : `${update.latest.name}. Klick lädt und installiert das Update, RiftLens startet danach neu.`}>
      <${Icon} name="download" size=${13} />Update auf ${update.latest.version}
    </button>`;
  } else if (update?.available) {
    extra = html`<a class="status-update available" href=${update.latest.url} target="_blank" rel="noopener" data-tip=${update.installHint}>
      <${Icon} name="download" size=${13} />${update.latest.version} auf GitHub
    </a>`;
  } else if (update?.latest && !update.error) {
    extra = html`<button type="button" class="status-update latest" onClick=${showReleaseHistory}
      data-tip=${`${updateLabel(update)}. Klick zeigt die Versionshinweise.`}><${Icon} name="ok" size=${12} />aktuell</button>`;
  }
  return html`<span class="status-version-group">
    <button type="button" class="status-version" disabled=${busy} onClick=${checkUpdate}
      data-tip=${update?.errorKind === 'check' ? `${update.error}. Klick sucht erneut.` : 'Nach Updates suchen'}>RiftLens ${version}</button>
    ${extra}
  </span>`;
}

/** Protokollordner für die Fehlersuche; das Programm verschickt nichts davon. */
function LogSetting({ folder }) {
  const open = () => api.post('/api/logs/open').catch((e) => toast(e.message, 'error'));
  return html`<div class="setting-row">
    <span>Protokoll für die Fehlersuche <span class="muted small">· wird nie automatisch verschickt</span></span>
    <${Button} icon="folder" disabled=${!folder} onClick=${open}>Protokollordner öffnen<//>
  </div>`;
}

/** Update-Bereich der Einstellungen: Suche von Hand und Stand; der Schalter für die Suche beim Start liegt im Formular. */
function UpdateSetting() {
  const update = useStore((s) => s.update);
  const busy = Boolean(update) && update.phase !== 'idle';
  const label = updateLabel(update);
  return html`<div class="setting-row">
    <span>
      Installiert: <strong>RiftLens ${update?.current || '–'}</strong>
      ${label ? html` <span class=${`small ${update.available ? 'good' : 'muted'}`}>· ${label}</span>` : null}
      ${!busy && update?.error ? html` <span class="small bad">· ${update.error}</span>` : null}
      ${!busy && update?.available && update.installHint ? html`<br /><span class="small muted">${update.installHint}</span>` : null}
    </span>
    <span class="setting-actions">
      ${!busy && update?.available && update.canInstall ? html`<${Button} kind="primary" icon="download" onClick=${() => installUpdate(confirmDialog)}>Aktualisieren<//>` : null}
      ${!busy && update?.available && !update.canInstall ? html`<a class="btn" href=${update.latest.url} target="_blank" rel="noopener"><${Icon} name="download" size=${16} /><span>Auf GitHub öffnen</span></a>` : null}
      <${Button} icon="refresh" disabled=${busy} onClick=${checkUpdate}>Jetzt nach Updates suchen<//>
      <${Button} icon="list" onClick=${showReleaseHistory}>Versionshinweise<//>
    </span>
  </div>`;
}

const NOTE_KINDS = { new: 'Neu', improved: 'Verbessert', fixed: 'Behoben' };

/** „Bereich: Text“ → Bereich fett; ohne kurzen Bereich vorn bleibt der Text, wie er ist. */
function NoteItem({ text }) {
  const colon = text.indexOf(': ');
  return colon > 0 && colon <= 24
    ? html`<li><strong>${text.slice(0, colon)}:</strong> ${text.slice(colon + 2)}</li>`
    : html`<li>${text}</li>`;
}

/**
 * Versionshinweise der App: nach einem Update als Popup mit den neuen Versionen (beim Schließen gelten sie als gezeigt),
 * über „aktuell“ in der Statusleiste oder die Einstellungen als Verlauf aller Versionen.
 */
function ReleaseNotesDialog() {
  const notes = useStore((s) => s.releaseNotes);
  if (!notes) {
    return null;
  }
  const fresh = notes.mode === 'new';
  const title = fresh ? `Neu in RiftLens ${notes.current}` : 'Versionshinweise';
  const footer = html`${fresh ? html`<${Button} kind="ghost" icon="list" onClick=${showReleaseHistory}>Alle Versionen<//>` : null}
    <${Button} kind="primary" onClick=${closeReleaseNotes}>${fresh ? 'Los geht’s' : 'Schließen'}<//>`;
  return html`<${Modal} key=${notes.mode} title=${title} onClose=${closeReleaseNotes} footer=${footer} cls="release-notes">
    ${notes.releases.length === 0 ? html`<p class="muted">Keine Versionshinweise vorhanden.</p>` : null}
    ${notes.releases.map((r) => html`<section key=${r.version} class="release">
      <header class="release-head">
        <h3>RiftLens ${r.version}</h3>
        ${r.version === notes.current ? html`<span class="release-installed">installiert</span>` : null}
        <span class="release-title">${r.title}</span>
        <time class="muted small">${new Date(r.date).toLocaleDateString('de-DE', { day: 'numeric', month: 'short', year: 'numeric' })}</time>
      </header>
      ${r.sections.map((s) => html`<div key=${s.kind} class=${`release-section ${s.kind}`}>
        <span class="release-kind">${NOTE_KINDS[s.kind] || s.kind}</span>
        <ul>${s.items.map((t, i) => html`<${NoteItem} key=${i} text=${t} />`)}</ul>
      </div>`)}
    </section>`)}
  <//>`;
}

function Toast() {
  const toastState = useStore((s) => s.toast);
  return toastState ? html`<div class=${`toast ${toastState.kind}`} role="status">${toastState.text}</div>` : null;
}

// ------------------------------------------------------------------ Schnellsuche

const championResult = (c) => ({ kind: 'Champion', name: c.name, sub: c.title, icon: c.icon, view: 'champions', id: c.id });

function Palette({ data }) {
  const [q, setQ] = useState('');
  const [index, setIndex] = useState(0);
  const input = useRef();
  const close = () => store.set({ palette: false });

  useEffect(() => input.current.focus(), []);

  const results = useMemo(() => {
    const query = normalize(q);
    if (!query) {
      return data.champions.slice(0, 8).map(championResult);
    }
    const hit = (name) => name.toLowerCase().includes(query);
    const score = (name) => (name.toLowerCase().startsWith(query) ? 0 : 1);
    const all = [
      ...data.champions.filter((c) => hit(c.name)).map(championResult),
      ...data.items.filter((i) => i.rift && hit(i.name)).map((i) => ({ kind: 'Item', name: i.name, sub: `${i.gold.total} Gold`, icon: i.icon, view: 'items', id: i.id })),
      ...data.runeTrees.flatMap((t) => t.slots.flat()).filter((r) => hit(r.name)).map((r) => ({ kind: 'Rune', name: r.name, sub: data.treeById.get(r.treeId).name, icon: r.icon, view: 'runes', id: r.id })),
    ];
    return all.sort((a, b) => score(a.name) - score(b.name)).slice(0, 12);
  }, [q, data]);

  const choose = (result) => {
    close();
    go(result.view, result.id);
  };
  const onKeyDown = (e) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setIndex((i) => Math.min(results.length - 1, i + 1));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setIndex((i) => Math.max(0, i - 1));
    } else if (e.key === 'Enter' && results[index]) {
      choose(results[index]);
    } else if (e.key === 'Escape') {
      close();
    }
  };

  return html`<div class="overlay palette-overlay" onMouseDown=${(e) => e.target === e.currentTarget && close()}>
    <div class="palette" role="dialog" aria-label="Schnellsuche" onKeyDown=${onKeyDown}>
      <label class="palette-input"><${Icon} name="search" size=${18} />
        <input ref=${input} value=${q} spellcheck="false" placeholder="Champion, Item oder Rune …" onInput=${(e) => { setQ(e.currentTarget.value); setIndex(0); }} />
      </label>
      <div class="palette-results">
        ${results.map((r, i) => html`<button type="button" key=${`${r.view}-${r.id}`} class=${`palette-row ${i === index ? 'active' : ''}`}
          onMouseEnter=${() => setIndex(i)} onClick=${() => choose(r)}>
          <${Img} src=${r.icon} size=${30} /><span class="palette-name">${r.name}</span><small>${r.sub}</small><em>${r.kind}</em>
        </button>`)}
        ${results.length === 0 ? html`<p class="palette-empty">Keine Treffer</p>` : null}
      </div>
    </div>
  </div>`;
}

// ------------------------------------------------------------------ Dialoge

const closeDialog = () => store.set({ dialog: null });

/** Abschnitt der Einstellungen: Name links, Inhalt rechts, Trennlinie zum vorigen. */
const SettingGroup = ({ title, children }) => html`<section class="setting-group"><h3>${title}</h3><div>${children}</div></section>`;

/** Favoriten wirken sofort, ohne „Speichern“: Sie gehören zum lokalen Oberflächen-Zustand, nicht zu den Einstellungen. */
function FavoritesSetting() {
  const count = useStore((s) => s.favorites.length);
  const clear = async () => {
    if (await confirmDialog({ title: `Alle ${count} Favoriten entfernen?`, message: 'Der Champion-Pool ist danach leer.', confirmLabel: 'Entfernen', danger: true })) {
      clearFavorites();
      toast('Alle Favoriten entfernt');
    }
  };
  return html`<div class="setting-row">
    <span>Favoriten (Champion-Pool): <strong>${count}</strong> <span class="muted small">· nur lokal auf diesem Gerät gespeichert</span></span>
    <${Button} icon="trash" disabled=${count === 0} onClick=${clear}>Alle Favoriten entfernen<//>
  </div>`;
}

function SettingsDialog() {
  const loaded = useFetch('/api/settings?fresh=' + useRef(Date.now()).current);
  const [form, setForm] = useState(null);
  const [key, setKey] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState(null);
  const advancedTips = useAdvancedTips();

  useEffect(() => {
    if (loaded.data && !form) {
      setForm(loaded.data);
    }
  }, [loaded.data]);

  const set = (patch) => setForm({ ...form, ...patch });
  const save = async () => {
    setSaving(true);
    setError(null);
    try {
      const body = {
        locale: form.locale, offline: form.offline, wikiEnabled: form.wikiEnabled,
        lolalyticsEnabled: form.lolalyticsEnabled, opggEnabled: form.opggEnabled,
        riotEnabled: form.riotEnabled, platform: form.platform, lcuFolder: form.lcuFolder || '',
        draftArchiveLimit: Number(form.draftArchiveLimit), fearlessSeriesLimit: Number(form.fearlessSeriesLimit),
        updateCheck: form.updateCheck, updatePrerelease: form.updatePrerelease,
      };
      if (key.trim() !== '' || form.clearKey) {
        body.riotApiKey = key.trim();
      }
      await api.post('/api/settings', body);
      // Neu geladen wird nur bei Sprache, Offline-Modus oder Wiki (wie im Backend); sonst nur gemerkte Antworten verwerfen.
      const before = loaded.data;
      const reloads = form.locale !== before.locale || form.offline !== before.offline || form.wikiEnabled !== before.wikiEnabled;
      if (!reloads) {
        clearResponseCache();
      }
      // Ohne Neuladen nur kurz anzeigen, danach wieder der vorherige Stand (Patch); beim Neuladen ersetzt ihn loadData.
      if (reloads) {
        store.set({ dialog: null, status: 'Einstellungen gespeichert. Lade Spieldaten …' });
      } else {
        store.set({ dialog: null });
        flashStatus('Einstellungen gespeichert.');
      }
    } catch (e) {
      setError(e);
    } finally {
      setSaving(false);
    }
  };

  const footer = html`<${Button} onClick=${closeDialog}>Abbrechen<//><${Button} kind="primary" disabled=${!form || saving} onClick=${save}>${saving ? 'Speichert …' : 'Speichern'}<//>`;
  return html`<${Modal} title="Einstellungen" cls="settings" onClose=${closeDialog} footer=${footer}>
    ${loaded.error ? html`<${ErrorNote} prefix="Einstellungen nicht verfügbar" error=${loaded.error} />` : null}
    ${error ? html`<${ErrorNote} prefix="Speichern fehlgeschlagen" error=${error} />` : null}
    ${!form && !loaded.error ? html`<${Loading} />` : null}
    ${form ? html`<div class="setting-groups">
      <${SettingGroup} title="Daten">
      <label class="field inline"><span>Data-Dragon-Sprache</span>
        <${Select} label="Sprache" value=${form.locale} onChange=${(locale) => set({ locale })} options=${form.locales.map((l) => ({ value: l, label: l }))} /></label>
      <${Switch} checked=${form.offline} onChange=${(offline) => set({ offline })}>Offline-Modus (nur Cache verwenden)<//>
      <${Switch} checked=${form.wikiEnabled} onChange=${(wikiEnabled) => set({ wikiEnabled })}>Zusatzdaten aus dem LoL-Wiki laden<//>
      <${Switch} checked=${form.lolalyticsEnabled} onChange=${(lolalyticsEnabled) => set({ lolalyticsEnabled })}>Lolalytics-Statistiken erlauben (öffentliche Seiten, gecacht)<//>
      <${Switch} checked=${form.opggEnabled} onChange=${(opggEnabled) => set({ opggEnabled })}>Lane-Einschätzung von OP.GG laden (Draft-Analyse, „Lane-Verlauf“)<//>
      <//>
      <${SettingGroup} title="Oberfläche">
      <${Switch} checked=${advancedTips} onChange=${(on) => setPref({ advancedTips: on })}>Show Advanced Tooltips (zusätzliche Hover-Infos in der Champions-Statistik)<//>
      <${FavoritesSetting} />
      <label class="field inline"><span data-tip=${advancedTips ? 'Vollständige Drafts werden nur lokal gespeichert (draft-archive.json im Nutzerordner). Beim Verkleinern werden ältere ausgeblendet und mit dem nächsten neuen Draft gelöscht.' : undefined}>Draft-Archiv</span>
        <${Select} label="Draft-Archiv" value=${String(form.draftArchiveLimit)} onChange=${(limit) => set({ draftArchiveLimit: Number(limit) })}
          options=${form.draftArchiveLimits.map((n) => ({ value: String(n), label: `Letzte ${n} Drafts behalten${n === form.draftArchiveDefault ? ' (Standard)' : ''}` }))} /></label>
      <label class="field inline"><span data-tip=${advancedTips ? 'Gilt für beendete Serien (fearless-series.json); die laufende zählt nicht mit. Ihre Games bleiben zusätzlich als Drafts im Draft-Archiv. Beim Verkleinern werden ältere ausgeblendet und mit der nächsten Änderung an den Serien gelöscht.' : undefined}>Fearless-Serien</span>
        <${Select} label="Fearless-Serien" value=${String(form.fearlessSeriesLimit)} onChange=${(limit) => set({ fearlessSeriesLimit: Number(limit) })}
          options=${form.fearlessSeriesLimits.map((n) => ({ value: String(n), label: `Letzte ${n} beendete Serien behalten${n === form.fearlessSeriesDefault ? ' (Standard)' : ''}` }))} /></label>
      <//>
      <${SettingGroup} title="Updates">
      <${Switch} checked=${form.updateCheck} onChange=${(updateCheck) => set({ updateCheck })}>Beim Start nach Updates suchen (GitHub-Releases)<//>
      <${Switch} checked=${form.updatePrerelease} onChange=${(updatePrerelease) => set({ updatePrerelease })}
        tip="Testversionen sind noch nicht für die allgemeine Nutzung gedacht. Ausschalten stuft eine installierte Testversion nicht zurück, das nächste stabile Release wird dann normal angeboten.">Auch Testversionen (Pre-Releases) installieren<//>
      <${UpdateSetting} />
      <${LogSetting} folder=${form.logFolder} />
      <//>
      <${SettingGroup} title="Riot-API">
      <${Switch} checked=${form.riotEnabled} onChange=${(riotEnabled) => set({ riotEnabled })}>Riot-API verwenden (Summoner-Abfrage, Verifizierung)<//>
      <label class="field"><span>Riot-API-Key</span>
        <input class="input" type="password" autocomplete="off" value=${key} onInput=${(e) => setKey(e.currentTarget.value)}
          placeholder=${form.hasStoredKey ? 'Gespeichert – leer lassen, um ihn zu behalten' : `leer = Umgebungsvariable ${form.envKeyName}`} /></label>
      ${form.hasStoredKey ? html`<${Switch} checked=${Boolean(form.clearKey)} onChange=${(clearKey) => set({ clearKey })}>Gespeicherten Key entfernen<//>` : null}
      <label class="field inline"><span>Plattform</span>
        <${Select} label="Plattform" value=${form.platform} onChange=${(platform) => set({ platform })} options=${form.platforms.map((p) => ({ value: p, label: p.toUpperCase() }))} /></label>
      <p class="muted small">Der Key wird nur lokal in ${form.file} gespeichert. Dev-Keys laufen nach 24 Stunden ab.</p>
      <${RiotCheck} ready=${form.riotReady} />
      <//>
      <${SettingGroup} title="League-Client">
      <label class="field"><span>League-Ordner für den Client-Abgleich (optional)</span>
        <input class="input" type="text" spellcheck="false" value=${form.lcuFolder || ''}
          onInput=${(e) => set({ lcuFolder: e.currentTarget.value })}
          placeholder=${form.lcuDetected ? `leer = automatisch (${form.lcuDetected})` : 'leer = automatisch, z. B. D:\\Spiele\\Riot Games\\League of Legends'} /></label>
      <p class="muted small">${form.lcuDetected
        ? `Automatisch gefunden: ${form.lcuDetected}. Nur ausfüllen, wenn League woanders liegt.`
        : 'Automatisch kein League gefunden. Ordner mit LeagueClient.exe eintragen; auch der Riot-Games-Ordner oder die Datei selbst gehen.'}</p>
      <//>
    </div>` : null}
    <p class="legal-note">RiftLens isn't endorsed by Riot Games and doesn't reflect the views or opinions of Riot Games or anyone
      officially involved in producing or managing Riot Games properties. Riot Games, and all associated properties are
      trademarks or registered trademarks of Riot Games, Inc.</p>
    <p class="legal-note">Daten: Riot Games (Data Dragon, Riot-API), Lolalytics und das${' '}
      <a href="https://wiki.leagueoflegends.com/" target="_blank" rel="noopener">League of Legends Wiki</a>${' '}
      (Wiki-Inhalte unter <a href="https://creativecommons.org/licenses/by-sa/3.0/" target="_blank" rel="noopener">CC BY-SA 3.0</a>).
      Lane-Verlauf: Einschätzung von OP.GG. Jungle-Clears aus der${' '}
      <a href="https://docs.google.com/spreadsheets/d/1jE8bnlnIJnmWv9pnVW9veMKRXJNaaJf5tneQB3xUkbI/edit" target="_blank" rel="noopener">Jungle Clear Compilation</a>.
      Scaling-Kurven von <a href="https://machineloling.com/2026/12/04/the-math-behind-scaling-2026-edition/" target="_blank" rel="noopener">Machine LoLing</a>,
      ergänzt um eigene Auswertungen; von dort stammen auch die Ideen für Blind-Pick und Pool-Analyse.
      RiftLens steht in keiner Verbindung zu diesen Anbietern.</p>
  <//>`;
}

function RiotCheck({ ready }) {
  const [state, setState] = useState({});
  const run = () => {
    setState({ loading: true });
    api.post('/api/verify').then((report) => setState({ report })).catch((error) => setState({ error }));
  };
  return html`<div class="riot-check">
    <div class="riot-check-head">
      <${Button} icon="check" disabled=${!ready || state.loading} onClick=${run}
        tip="Prüft API-Key und vergleicht einen aktuellen Match mit den Data-Dragon-Daten">Riot prüfen<//>
      <span class="muted small">${ready ? 'Prüft die zuletzt gespeicherten Einstellungen.' : 'Zum Prüfen Riot-API aktivieren, Key eintragen und speichern.'}</span>
    </div>
    ${state.loading ? html`<${Loading} text="Riot-Verifizierung läuft …" />` : null}
    ${state.error ? html`<${ErrorNote} prefix="Prüfung fehlgeschlagen" error=${state.error} />` : null}
    ${state.report ? html`
      <p class=${state.report.allOk ? 'good' : 'bad'}><strong>${state.report.allOk ? 'Alle Prüfungen bestanden' : 'Abweichungen gefunden'}</strong></p>
      <ul class="checks">${state.report.checks.map((c, i) => html`<li key=${i} class=${c.ok ? 'good' : 'bad'}>
        <${Icon} name=${c.ok ? 'ok' : 'x'} size=${15} /><span><strong>${c.name}</strong>${c.detail ? html`<small>${c.detail}</small>` : null}</span>
      </li>`)}</ul>` : null}
  </div>`;
}
