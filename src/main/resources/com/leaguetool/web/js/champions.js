// Ansicht "Champions": sortierbare Liste und Detail mit Werten, Wiki-Vergleich, Build und Match-Statistik.
import { html, useMemo, useEffect, useState, useCallback } from '/vendor/htm-preact.js';
import {
  store, useStore, useViewState, useFetch, useStatsUrl, useSourceLabel, useDeferredUrl, useRenewed, useWinRateClass, select, go, normalize, matchesChampion, number,
  sortRows, activeSort, percent, setPref, useChampionRole, 
  gamePatch,
  useAdvancedTips, openChampion, ROLES,
} from './core.js';
import {
  Icon, Img, Card, Button, SearchInput, Segmented, Slider, Tag, Meter, DataGrid, RateCell, DeltaBar, VirtualTable, MasterDetail, HelpTip,
  Empty, Loading, Skeleton, ErrorNote, ItemIcons, RuneIcons, ShardIcons, SpellIcons, FavoriteToggle,
  SortButton, TargetControl, BuffControl, PassiveControl, usePassiveQuery, Switch,
} from './ui.js';
import { ChampionPatchChanges } from './patch.js';
import { PoolPanel } from './pool.js';
import { useBuildQuery, useBuildItems, useBuildTotals, runePageRunes, importRunePage, setRunePage } from './build.js';
import { useFavorites } from './favorites.js';
import { JungleClears } from './jungle-clears.js';
import { ChampionScalingBox } from './scaling.js';

const DEFAULTS = { q: '', sort: { key: 'name', dir: 1 }, favoritesOnly: false, pool: false };
const DETAIL_DEFAULTS = { tab: 'overview' };
const DETAIL_TABS = [
  { value: 'overview', label: 'Übersicht' },
  { value: 'stats', label: 'Match-Statistik', tip: 'Build, Runen, Skills und Spells laut Lolalytics' },
  { value: 'counters', label: 'Counters', tip: 'Beste und schlechteste Picks gegen diesen Champion und Advanced Stats (Delta-Werte), aus Sicht des Gegners' },
  { value: 'pairings', label: 'Pairing', tip: 'Beste und schlechteste Mitspieler je Rolle (Duo-WR mit Synergie) und Advanced Stats; lädt die Team-Werte von Lolalytics erst beim Öffnen' },];
/** Nachkommastellen der Winrates auf der Champions-Seite. */
const WR_DECIMALS = 2;

/** Konfidenzintervall der Winrate, z. B. „(KI 49.10–52.30 %)“. */
const ciText = (stats, decimals) => `(KI ${(stats.lower * 100).toFixed(decimals)}–${percent(stats.upper, decimals)})`;
const winRateText = (stats, decimals = 1) => `${percent(stats.winRate, decimals)} ${ciText(stats, decimals)}`;
const summary = (line, decimals = 1) =>
  `${winRateText(line, decimals)} WR · ${percent(line.pickRate)} PR · ${number(line.games)} Spiele`;
/** Wartezeit, bevor eine Champion-Seite bei Lolalytics angefragt wird (Durchklicken der Liste). */
const REPORT_DELAY = 350;

/** Mit Rollenfilter fallen Champions weg, deren angezeigte Pickrate (in %) höchstens so hoch ist. */
const MAX_HIDDEN_ROLE_PICK_RATE = 0.2;

const stat = (row, field) => (row.stats && row.stats.games > 0 ? row.stats[field] : null);

/** Vergleicht den gerundeten Anzeigewert: 0,24 % steht als 0.2 in der Tabelle und fällt deshalb auch weg. */
const playedEnoughOnRole = (row) => {
  const pickRate = stat(row, 'pickRate');
  return pickRate !== null && Number((pickRate * 100).toFixed(1)) > MAX_HIDDEN_ROLE_PICK_RATE;
};

const NAME_COLUMN = {
  key: 'name', title: 'Champion', width: '230px', value: (r) => r.c.name,
  render: (r) => html`<div class="cell-hero"><${FavoriteToggle} championKey=${r.c.key} name=${r.c.name} size=${15} />
    <${Img} src=${r.c.icon} size=${34} cls="round" /><div><strong>${r.c.name}</strong><small>${r.c.title}</small></div></div>`,
};

const banRate = (r) => (r.stats ? r.stats.banRate : null);
const gamesCell = (r) => (stat(r, 'games') === null ? html`<span class="muted">–</span>` : number(stat(r, 'games')));

/** Ab so vielen Prozentpunkten Abstand zum Durchschnitt ist der Balken neben der Winrate voll. */
const FULL_WR_DELTA = 3;

function WinRateDelta({ value }) {
  const average = useStore((s) => s.avgWinRate);
  const winRateClass = useWinRateClass();
  return html`<span class="delta-cell">${value === null || average === null ? null
    : html`<${DeltaBar} value=${(value - average) * 100} full=${FULL_WR_DELTA} tone=${winRateClass(value)} />`}<${RateCell} value=${value} decimals=${WR_DECIMALS} /></span>`;
}

function rateColumns(tips) {
  return [
    { key: 'wr', title: 'Winrate', width: '138px', align: 'right', firstDir: -1, tip: tips.wr, value: (r) => stat(r, 'winRate'), render: (r) => html`<${WinRateDelta} value=${stat(r, 'winRate')} />` },
    { key: 'pr', title: 'Pickrate', width: '84px', align: 'right', firstDir: -1, tip: tips.pr, value: (r) => stat(r, 'pickRate'), render: (r) => html`<${RateCell} value=${stat(r, 'pickRate')} neutral />` },
    { key: 'br', title: 'Banrate', width: '84px', align: 'right', firstDir: -1, tip: tips.br, value: banRate, render: (r) => html`<${RateCell} value=${banRate(r)} neutral />` },
    { key: 'games', title: 'Spiele', width: '84px', align: 'right', firstDir: -1, tip: tips.games, value: (r) => stat(r, 'games'), render: gamesCell },
  ];
}

const LOLALYTICS_RATES = rateColumns({
  wr: 'Winrate laut Lolalytics. Grün/Rot: mindestens 1 Punkt über bzw. mehr als 1 Punkt unter dem Durchschnitt des Rang-Bereichs.',
  pr: 'Pickrate laut Lolalytics',
  br: 'Banrate laut Lolalytics',
  games: 'Spiele laut Lolalytics',
});

const PBI_COLUMN = {
  key: 'pbi', title: 'PBI', width: '56px', align: 'right', firstDir: -1,
  tip: 'Pick Ban Influence laut Lolalytics: (Winrate − Durchschnitt des Rang-Bereichs) × 100 × Pickrate / (100 − Banrate). Hoch = starker Pick und guter Ban.',
  value: (r) => (typeof r.stats?.pbi === 'number' ? r.stats.pbi : null),
  render: (r) => (typeof r.stats?.pbi === 'number' ? r.stats.pbi : html`<span class="muted">–</span>`),
};

const STRENGTH_COLUMN = {
  key: 'strength', title: 'Stärke', width: '68px', align: 'right', firstDir: -1,
  tip: 'Eigener Indikator je Rolle: (Winrate − Durchschnitt der Rolle) × P / (P + 1) mit P = Pickrate / (1 − Banrate). Selten gespielte Picks zählen weniger. – = unter 15 % der Spiele des Champions auf dieser Rolle.',
  // Beim Wechsel des Filters liegen kurz noch Zeilen ohne dieses Feld vor.
  value: (r) => (typeof r.stats?.strength === 'number' ? r.stats.strength : null),
  render: (r) => (typeof r.stats?.strength === 'number'
    ? `${r.stats.strength >= 0 ? '+' : ''}${r.stats.strength.toFixed(2)}` : html`<span class="muted">–</span>`),
};

const LOLALYTICS_COLUMNS = [
  NAME_COLUMN,
  { key: 'lane', title: 'Lane', width: '74px', tip: 'Lane, auf die sich die Werte beziehen (ohne Rollenfilter die Hauptlane)', value: (r) => (r.stats ? r.stats.lane : null), render: (r) => html`<span class="muted">${r.stats ? r.stats.lane : '–'}</span>` },
  {
    key: 'tier', title: 'Tier', width: '56px', align: 'center', tip: 'Tier laut Lolalytics (– = zu selten auf dieser Lane)',
    value: (r) => (r.stats ? r.stats.tierRank : null),
    render: (r) => (r.stats && r.stats.tier ? html`<span class=${`tier tier-${r.stats.tier[0]}`}>${r.stats.tier}</span>` : html`<span class="muted">–</span>`),
  },
  // Reihenfolge wie bei Lolalytics: WR, PR, BR, PBI, Spiele
  ...LOLALYTICS_RATES.slice(0, 3), PBI_COLUMN, LOLALYTICS_RATES[3],
];

/** Spaltenköpfe, deren Tooltip nur mit „Show Advanced Tooltips“ erscheint. */
const PLAIN_HEAD_COLUMNS = new Set(['lane', 'tier', 'wr', 'pr', 'br', 'games']);

/** Bei gefilterter Rolle zusätzlich die Stärke direkt hinter dem Tier. */
const LOLALYTICS_ROLE_COLUMNS = [...LOLALYTICS_COLUMNS.slice(0, 3), STRENGTH_COLUMN, ...LOLALYTICS_COLUMNS.slice(3)];

export function ChampionsView({ id }) {
  const data = useStore((s) => s.data);
  const [view, setView] = useViewState('champions', DEFAULTS);
  // Eigener Zustand: Der Tab bleibt beim Durchklicken der Champions erhalten.
  const [detailView, setDetailView] = useViewState('champion-detail', DETAIL_DEFAULTS);
  const role = useStore((s) => s.filter.role);
  const advancedTips = useAdvancedTips();
  const average = useStore((s) => s.avgWinRate);
  const columns = useMemo(() => {
    const base = role ? LOLALYTICS_ROLE_COLUMNS : LOLALYTICS_COLUMNS;
    // Der Kopf nennt den Durchschnitt, um den die Balken ausschlagen.
    const all = average === null ? base : base.map((c) => (c.key === 'wr' ? { ...c, title: `Winrate · Ø ${percent(average)}` } : c));
    return advancedTips ? all : all.map((c) => (PLAIN_HEAD_COLUMNS.has(c.key) ? { ...c, tip: undefined } : c));
  }, [role, advancedTips, average]);
  const sort = activeSort(columns, view.sort);
  const statsUrl = useStatsUrl('/api/stats/champions');
  const statsFetch = useFetch(statsUrl, { keep: true });
  const stats = statsFetch.data;

  const rows = useMemo(() => data.champions.map((c) => ({ c, stats: stats ? stats[c.key] : null })), [data, stats]);

  // Ohne geladene Statistik (Laden, Fehler) bleibt die Liste vollständig.
  const hideRarePicks = Boolean(role && stats);
  const favorites = useFavorites();
  // Ohne Favoriten wäre der Filter eine leere Liste ohne erkennbaren Grund.
  const favoritesOnly = Boolean(view.favoritesOnly) && favorites.size > 0;

  const visible = useMemo(() => {
    const q = normalize(view.q);
    const filtered = rows.filter((r) => (!hideRarePicks || playedEnoughOnRole(r))
      && (!favoritesOnly || favorites.has(r.c.key))
      && (!q || matchesChampion(r.c, q)));
    return sortRows(filtered, columns, sort);
  }, [rows, view.q, sort.key, sort.dir, columns, hideRarePicks, favoritesOnly, favorites]);

  // Sprung aus einer anderen Ansicht: Filter nur zurücksetzen, wenn der Champion sonst ausgeblendet wäre.
  useEffect(() => {
    if (id && data.championById.has(id) && !visible.some((r) => r.c.id === id)) {
      setView({ q: '', favoritesOnly: false });
    }
  }, [id]);

  const champion = id ? data.championById.get(id) : null;
  // setDetailView liest den Store frisch, darum genügt die erste Funktion.
  const onTab = useCallback((tab) => setDetailView({ tab }), []);
  // Gleiches Element wie beim letzten Rendern: Preact überspringt das Detail beim Tippen in die Suche oder bei
  // Filteränderungen. Eigene Store-Abos rendern es weiter selbst neu.
  const detail = useMemo(() => (champion
    ? html`<${ChampionDetail} key=${champion.id} champion=${champion} tab=${detailView.tab} onTab=${onTab} />`
    : html`<${Empty} title="Champion auswählen">Wähle links einen Champion für Werte, Build und Statistik.<//>`),
  [champion, detailView.tab]);

  const master = html`<div class="pane">
    <div class="toolbar">
      <${SearchInput} value=${view.q} onInput=${(q) => setView({ q })} placeholder="Champion suchen …" />
      <button type="button" class=${`btn fav-filter ${favoritesOnly ? 'active' : ''}`} aria-pressed=${favoritesOnly} disabled=${favorites.size === 0}
        data-tip=${favorites.size === 0 ? 'Noch keine Favoriten: Stern vor einem Champion anklicken' : 'Nur deinen Champion-Pool zeigen'}
        onClick=${() => setView({ favoritesOnly: !favoritesOnly })}>
        <${Icon} name="star" size=${16} /><span>Favoriten${favorites.size ? ` (${favorites.size})` : ''}</span>
      </button>
      <button type="button" class=${`btn fav-filter ${view.pool ? 'active' : ''}`} aria-pressed=${Boolean(view.pool)} disabled=${favorites.size === 0}
        data-tip=${favorites.size === 0 ? 'Pool-Analyse braucht Favoriten' : 'Pool-Analyse: Wie gut decken deine Favoriten die Lane-Gegner ab?'}
        onClick=${() => setView({ pool: !view.pool })}>
        <${Icon} name="search" size=${16} /><span>Pool</span>
      </button>
    </div>
    <div class="count-line">
      <span>${visible.length} von ${data.champions.length} Champions</span>
      ${statsFetch.loading ? html`<${Loading} text="Lolalytics wird geladen …" />` : null}
      ${statsFetch.error ? html`<span class="bad" data-tip=${statsFetch.error.message}>Statistik nicht verfügbar: ${statsFetch.error.message}</span>` : null}
    </div>
    <${VirtualTable} rows=${visible} columns=${columns} rowKey=${(r) => r.c.id} selected=${id}
      onSelect=${(r) => select('champions', r.c.id)} onDeselect=${() => select('champions', null)}
      sort=${sort} onSort=${(next) => setView({ sort: next })} initialSort=${DEFAULTS.sort}
      empty="Keine Champions gefunden" />
  </div>`;

  // Die Pool-Analyse braucht Platz für Tabellen und Heatmap und ersetzt darum Liste und Detail.
  if (view.pool && favorites.size) {
    return html`<div class="pool-page"><${PoolPanel} onClose=${() => setView({ pool: false })} /></div>`;
  }
  return html`<${MasterDetail} name="champions" detailKey=${`${id}:${detailView.tab}`} initial=${0.6} master=${master}
    detail=${detail} />`;
}

function ChampionDetail({ champion, tab, onTab }) {
  const data = useStore((s) => s.data);
  // Liegt über den Tabs, damit der Wechsel sofort und ohne neue Anfrage geht.
  const roleState = useChampionRole(champion.key);
  const report = useChampionReport(champion, roleState.role);
  const level = useStore((s) => s.prefs.level);
  const advancedTips = useAdvancedTips();
  const build = useBuildItems();
  const buildQuery = useBuildQuery();
  const passiveQuery = usePassiveQuery(champion.id);
  const details = useFetch(`/api/champions/${champion.id}/detail`);
  const skillPath = (report.data && report.data.skillPath) || [];
  const skillQuery = useSkillQuery(champion.id, skillPath);
  const levels = useFetch(`/api/champions/${champion.id}/levels?${buildQuery}${passiveQuery}${skillQuery}`, { keep: true });
  const i = champion.info;

  const overview = () => html`
    <header class="hero">
      <img class="hero-art" src=${champion.splash} alt="" decoding="async" onError=${(e) => e.currentTarget.remove()} />
      <div class="hero-content">
        <${Img} src=${champion.icon} size=${84} cls="hero-icon" />
        <div class="hero-text">
          <h1>${champion.name}</h1>
          <p class="hero-sub">${champion.title}</p>
          ${champion.resource ? html`<div class="tags"><${Tag} kind="soft">${champion.resource}<//></div>` : null}
        </div>
      </div>
    </header>

    <div class="meters">
      <${Meter} label="Angriff" value=${i.attack} />
      <${Meter} label="Verteidigung" value=${i.defense} />
      <${Meter} label="Magie" value=${i.magic} />
    </div>
    <p class="lore">${champion.blurb}</p>

    <${Card} title="Fähigkeiten" aside=${html`<${Button} icon="arrow" kind="ghost" onClick=${() => go('abilities', champion.id)}>Im Detail<//>`}>
      ${details.loading ? html`<${Skeleton} lines=${4} />` : null}
      ${details.error ? html`<${ErrorNote} prefix="Fähigkeiten nicht verfügbar" error=${details.error} />` : null}
      ${details.data ? html`<div class="ability-list">${details.data.abilities.map((a) => html`
        <div class="ability-row" key=${a.slot} data-tip=${advancedTips ? a.description : undefined}>
          <${Img} src=${a.icon} size=${38} />
          <div><strong><span class="slot">${a.slotLabel}</span> ${a.name}</strong><small>${a.cooldownSummary}</small></div>
        </div>`)}</div>` : null}
    <//>

    <div class="overview-split">
      <${ChampionPatchChanges} champion=${champion} />
      <div class="overview-side">
        <${ChampionScalingBox} champion=${champion} role=${roleState.role} report=${report} />
        <${JungleClears} champion=${champion} role=${roleState.role} report=${report} />
      </div>
    </div>

    <${Card} title="Basiswerte" aside=${html`<span class="muted">${levels.data && levels.data.wiki ? 'LoL-Wiki, sonst Data Dragon' : 'Data Dragon'}</span>`}>
      <div class="level-row">
        <span class="level-pill">Level <strong>${level}</strong></span>
        <${Slider} label="Level" value=${level} min=${1} max=${18} onInput=${(value) => setPref({ level: value })} />
      </div>
      ${levels.data
        ? html`<${StatTable} head=${['Wert', 'Basis', 'pro Level', `Level ${level}`]} rows=${levels.data.base}
            cells=${(r) => [r.label,
              r.dd ? html`<span class="wiki-diff" data-tip=${`Data Dragon: ${r.dd}`}>${r.base}</span>` : r.base,
              r.perLevel, html`<strong>${r.values[level - 1]}</strong>`]} />
          ${levels.data.wikiInfo ? html`<p class="muted small">${levels.data.wikiInfo}</p>` : null}
          ${levels.data.base.some((r) => r.dd) ? html`<p class="muted small">Unterstrichene Werte weichen von Data Dragon ab (Wiki gilt); der Tooltip nennt den Data-Dragon-Wert.</p>` : null}`
        : levels.error ? html`<${ErrorNote} prefix="Werte nicht verfügbar" error=${levels.error} />` : html`<${Skeleton} lines=${5} />`}
    <//>

    <${BuildValues} champion=${champion} skillPath=${skillPath} levels=${levels.data} level=${level} build=${build} data=${data} />`;

  return html`<div class="detail">
    <div class="detail-tabs">
      <${Segmented} label="Ansicht" value=${tab} onChange=${onTab}
        options=${advancedTips ? DETAIL_TABS : DETAIL_TABS.map(({ tip, ...tab }) => tab)} />
      <${ChampionRoleSelect} champion=${champion} roleState=${roleState} report=${report} />
    </div>
    ${tab === 'counters' ? html`<${CountersTab} champion=${champion} report=${report} data=${data} />`
      : tab === 'pairings' ? html`<${PairingsTab} champion=${champion} role=${roleState.role} data=${data} />`
      : tab === 'stats' ? html`<${StatsTab} champion=${champion} role=${roleState.role} report=${report} data=${data} />` : overview()}
  </div>`;
}

/** Stats-Tabelle mit den Kernwerten; der Pfeil darunter zeigt auch die Zusatzwerte (`extra` vom Server). */
function StatTable({ head, rows, cells }) {
  const [all, setAll] = useState(false);
  const core = rows.filter((r) => !r.extra);
  const shown = all || core.length === rows.length ? rows : core;
  return html`<${DataGrid} head=${head} rows=${shown.map(cells)} />
    ${core.length < rows.length ? html`<button type="button" class="stat-more" aria-expanded=${all} onClick=${() => setAll(!all)}>
      ${all ? 'Weniger Werte' : `Alle Werte (${rows.length - core.length} weitere)`}<${Icon} name="chevron" size=${14} /></button>` : null}`;
}

/** Reihenfolge der Blöcke unter den Champion-Werten; die Namen setzt der Server je Zeile. */
const VALUE_BLOCKS = ['Kampf', 'Schaden je Treffer', 'Heilung und Schilde', 'Weitere Effekte'];

function ValueBlocks({ rows }) {
  const cells = (r) => [r.label, html`<strong>${r.total}</strong>`, r.bonus];
  return html`<div class="value-block"><${StatTable} head=${['Wert', 'Gesamt', 'davon Bonus']} rows=${rows.filter((r) => !r.block)} cells=${cells} /></div>
    ${VALUE_BLOCKS.map((name) => {
      const part = rows.filter((r) => r.block === name);
      return part.length ? html`<div class="value-block" key=${name}><h4>${name}</h4>
        <${StatTable} head=${['Effekt', 'Wert', 'Hinweis']} rows=${part} cells=${cells} /></div>` : null;
    })}`;
}

const SKILLS = ['Q', 'W', 'E', 'R'];
/** R ab Level 1 geschenkt, weitere Ränge kosten auf 6, 11 und 16 einen Punkt. */
const FREE_FIRST_ULT = ['Elise', 'Karma', 'Nidalee'];

/** Höchster Rang je Fähigkeit auf diesem Level. */
function rankLimits(championId, level) {
  const six = championId === 'Jayce' || championId === 'Udyr';
  const basic = Math.min(six ? 6 : 5, Math.ceil(level / 2));
  const ult = level >= 16 ? 3 : level >= 11 ? 2 : level >= 6 ? 1 : 0;
  const free = FREE_FIRST_ULT.includes(championId) ? 1 : 0;
  const R = championId === 'Jayce' ? 1 : championId === 'Udyr' ? basic : ult + free;
  return { Q: basic, W: basic, E: basic, R };
}

/** Skillpunkte, die ein R-Rang kostet. */
const ultCost = (championId, rank) => (championId === 'Jayce' ? 0 : rank - (FREE_FIRST_ULT.includes(championId) ? 1 : 0));

/** Gewünschte Ränge auf das Mögliche gekürzt, Punkte zuerst an R, dann Q, W, E; wie `SkillRanks.limit` im Server. */
function clampRanks(championId, level, wanted) {
  const max = rankLimits(championId, level);
  const min = championId === 'Jayce' || FREE_FIRST_ULT.includes(championId) ? 1 : 0;
  const ranks = { R: championId === 'Jayce' ? 1 : Math.max(min, Math.min(max.R, wanted.R || 0)) };
  let points = level - ultCost(championId, ranks.R);
  for (const slot of ['Q', 'W', 'E']) {
    ranks[slot] = Math.max(0, Math.min(wanted[slot] || 0, max[slot], points));
    points -= ranks[slot];
  }
  return { ...ranks, spent: level - points };
}

/** Ränge für die Kampf-Rechnung: von Hand (je Champion gemerkt) oder die Reihenfolge laut Statistik. */
function useSkillQuery(championId, skillPath) {
  const fight = useStore((s) => s.prefs.fightSeconds) || 0;
  const own = useStore((s) => (s.prefs.skillRanks || {})[championId]);
  if (!fight) return '';
  if (own && own.on) return `&ranks=${SKILLS.map((slot) => own[slot] || 0).join(',')}`;
  return skillPath.length ? `&skills=${skillPath.join('')}` : '';
}

function SkillControl({ championId, skillPath, level }) {
  const fight = useStore((s) => s.prefs.fightSeconds) || 0;
  const all = useStore((s) => s.prefs.skillRanks) || {};
  if (!fight) return null;
  // Aphelios steckt keine Punkte in Fähigkeiten, sein R kommt mit dem Level.
  if (championId === 'Aphelios') return null;
  const own = all[championId] || {};
  const set = (patch) => setPref({ skillRanks: { ...all, [championId]: { ...own, ...patch } } });
  const path = skillPath.slice(0, level);
  const counted = Object.fromEntries(SKILLS.map((slot) => [slot, path.filter((s) => s === slot).length]));
  const fromPath = clampRanks(championId, level,
    { ...counted, R: counted.R + (FREE_FIRST_ULT.includes(championId) ? 1 : 0) });
  const shown = clampRanks(championId, level, own);
  const max = rankLimits(championId, level);
  // Ein Regler geht nur so weit, wie noch Punkte frei sind; die anderen bleiben stehen.
  const change = (slot, value) => {
    const free = level - shown.spent + (slot === 'R' ? ultCost(championId, shown.R) : shown[slot]);
    const extra = slot === 'R' ? shown.R - ultCost(championId, shown.R) : 0;
    set({ ...shown, spent: undefined, [slot]: Math.min(value, free + extra) });
  };
  return html`<div class="rune-effect">
    <${Switch} checked=${Boolean(own.on)} onChange=${(on) => set(on && own.Q === undefined ? { on, ...fromPath, spent: undefined } : { on })}>Ränge selbst wählen<//>
    ${own.on
      ? html`${SKILLS.filter((slot) => !(slot === 'R' && championId === 'Jayce')).map((slot) => html`<div class="rune-effect-control" key=${slot}>
          <span class="control-label">Rang ${slot}: <strong>${shown[slot]}</strong> / ${max[slot]}</span>
          <${Slider} label=${`Rang ${slot}`} value=${shown[slot]} min=${0} max=${Math.max(1, max[slot])} step=${1}
            onInput=${(v) => change(slot, v)} />
        </div>`)}<p class="muted small">Skillpunkte: ${shown.spent} von ${level}</p>`
      : html`<p class="muted small">${path.length
        ? `Skillung laut Statistik bis Level ${level}: ${SKILLS.map((slot) => `${slot} ${fromPath[slot]}`).join(', ')}`
        : 'Keine Statistik geladen: Q vor W vor E, R auf 6, 11 und 16.'}</p>`}
  </div>`;
}

function BuildValues({ champion, skillPath, levels, level, build, data }) {
  const runePage = useStore((s) => s.runePage);
  const totals = useBuildTotals(build);
  if (!levels) {
    return null;
  }
  const itemStacks = (totals && build.length && totals.itemStacks) || [];
  const runes = runePageRunes(runePage);
  const runeText = levels.runeCount ? `Runenseite mit ${runes.length} Runen${runePage.shards.every((s) => s !== null) ? ' und Shards' : ''}` : 'ohne Runen';
  return html`<${Card} title="Werte mit Build" aside=${html`<${Button} kind="ghost" onClick=${() => go('items')}>Items bearbeiten<//>
      <${Button} kind="ghost" onClick=${() => go('runes', 'page')}>Runen bearbeiten<//>`}>
    ${build.length === 0 && !levels.runeCount
      ? html`<p class="muted">Kein Build – in der Ansicht Items Gegenstände zum Build-Rechner hinzufügen und unter Runen eine Runenseite wählen.</p>`
      : html`<div class="build-strip"><${ItemIcons} data=${data} ids=${build} size=${32} /><${RuneIcons} data=${data} ids=${runes} size=${28} /><${ShardIcons} data=${data} ids=${runePage.shards} />
          <span class="muted">${levels.itemCount} Items (${number(levels.gold)} Gold), ${runeText}, Level ${level}. Bedingte Effekte und Stapel zählen so, wie die Regler darunter stehen.</span></div>
        ${itemStacks.map((s) => {
          const count = Math.min(s.max, Number(runePage.stacks[s.key]) || 0);
          return html`<div class="rune-effect" key=${s.key}>
            <${ItemIcons} data=${data} ids=${[s.itemId]} size=${32} />
            <div class="rune-effect-text"><strong>${s.name}</strong></div>
            <div class="rune-effect-control">
              <span class="control-label">${s.label}: <strong>${count}</strong> / ${s.max}</span>
              <${Slider} label=${`${s.name}: ${s.label}`} value=${count} min=${0} max=${s.max}
                onInput=${(v) => setRunePage({ stacks: { ...store.get().runePage.stacks, [s.key]: v } })} />
            </div>
          </div>`;
        })}
        <${PassiveControl} championId=${champion.id} passives=${levels.passives} />
        <${TargetControl} />
        <${SkillControl} championId=${champion.id} skillPath=${skillPath} level=${level} />
        <${BuffControl} />
        <${ValueBlocks} rows=${levels.finals[level - 1]} />
        ${data.itemPassives ? html`<${PassiveStatus} info=${data.itemPassives} />` : null}`}
  <//>`;
}

/** Stand der automatisch je Patch geprüften Item-Effekte; Details stehen im Tooltip. */
function PassiveStatus({ info }) {
  const advancedTips = useAdvancedTips();
  const tip = [...info.changes, ...info.review.map((r) => `Nicht auswertbar: ${r}`), ...info.notes].join('\n');
  return html`<p class="muted small" data-tip=${advancedTips && tip ? tip : undefined}>
    Item-Effekte für Patch ${info.patch ? gamePatch(info.patch) : '–'} geprüft: ${info.count} aktiv${info.changes.length ? ` · ${info.changes.length} automatisch aktualisiert` : ''}${info.review.length ? ` · ${info.review.length} nicht auswertbar` : ''}${(info.unconfirmed || []).length ? ` · Wiki-Zahlen nicht bestätigt: ${info.unconfirmed.join(', ')}` : ''}
  </p>`;
}

/** So viele Einträge zeigt eine Rangliste mit {@code withMostPlayed}, der meistgespielte eingeschlossen. */
const MOST_PLAYED_ROWS = 4;
/** Unter dieser Winrate wird eine Zeile ausgegraut, schwächer als Auffüller unter der Mindest-Stichprobe. */
const LOW_WIN_RATE = 0.485;
/** Ab dieser Pickrate (Anteil an den Spielen des Champions) wird eine Zeile mit niedriger Winrate nur leicht ausgegraut. */
const LOW_WIN_RATE_POPULAR = 0.15;

/** Hinweis zu Snowballing-Items (nur bei „Show Advanced Tooltips“). */
const SNOWBALL_TIP = 'Snowballing-Item: wird meist nur mit Vorsprung gekauft, die Winrate ist dadurch überhöht. Steht darum hinter den übrigen Einträgen.';

/** Max-Reihenfolgen unter dieser Pickrate werden leicht ausgegraut ({@code rare}). */
const RARE_SKILL_ORDER = 0.05;

/**
 * CSS-Klasse für Auffüller ({@code below-min}) und Zeilen mit sehr niedriger Winrate ({@code low-wr}, bei hoher Pickrate
 * {@code popular}); {@code shift} wie in {@link Ranking}.
 */
function dimClass(line, shift = 0) {
  if (line.snowball) {
    return 'snowball';
  }
  if (line.belowMin) {
    return 'below-min';
  }
  if (line.winRate - shift < LOW_WIN_RATE) {
    return line.pickRate >= LOW_WIN_RATE_POPULAR ? 'low-wr popular' : 'low-wr';
  }
  return '';
}

/**
 * Rangliste: beste nach Bayes-Untergrenze, sonst häufigste.
 *
 * @param withMostPlayed zeigt immer vier verschiedene Einträge in der Reihenfolge der Rangliste, kompakt im selben Platz;
 *                       der meistgespielte ist immer dabei und markiert: an seinem Rang, wenn er unter den ersten vier
 *                       steht, sonst statt des vierten (Backend liefert dafür vier); die Zeilen verteilen sich auf die Höhe des Nachbarn (bündig mit „Items nach dem
 *                       Core-Build (Itemplatz 3–5)“)
 * @param columns      zwei Spalten mit je halb so vielen Zeilen (z. B. Boots, Startitems: sechs Einträge in der Höhe
 *                       von dreien); die Spielzahl steht dann ohne „Spiele“, der Kartenkopf nennt die Einheit
 * @param shift        so viel liegen die Winrates der Box im Schnitt über der des Champions (nur Spiele mit fertigen
 *                       Items); wird für Farbe und Ausgrauen abgezogen, die Zahl bleibt der gemessene Wert
 * @param average      Vergleichswert bei aktivem Filter: Die Zeilen nennen den Abstand dazu statt der Pickrate
 * @param onPick       macht Zeilen, für die {@code pickable(line)} gilt, anklickbar; {@code picked} ist der gewählte Schlüssel
 * @param aside        Inhalt rechts neben der Überschrift
 * Zeilen mit {@code belowMin} (Auffüller unter der Mindest-Stichprobe) sind deutlich ausgegraut, ohne Winrate-Farbe;
 * Zeilen unter {@link LOW_WIN_RATE} schwächer, bei hoher Pickrate nur leicht.
 */
function Ranking({ title, tip, ranking, render, children, withMostPlayed = false, columns = false, rareBelow = 0,
  shift = 0, average = null, onPick = null, picked = null, pickable = () => true, filtered = false, aside = null }) {
  const winRateClass = useWinRateClass();
  const advancedTips = useAdvancedTips();
  const hasLines = ranking && ranking.lines.length > 0;
  const mostPlayed = withMostPlayed && ranking ? ranking.mostPlayed : null;
  const sameKey = (a, b) => JSON.stringify(a) === JSON.stringify(b);
  // Vier verschiedene Builds, Meistgespielt an seinem Rang; steht er nicht unter den ersten vier, ersetzt er den vierten.
  const top = !ranking ? [] : mostPlayed ? ranking.lines.slice(0, MOST_PLAYED_ROWS) : ranking.lines;
  const mostPlayedListed = Boolean(mostPlayed) && top.some((line) => sameKey(line.key, mostPlayed.key));
  const lines = mostPlayed && !mostPlayedListed ? [...top.slice(0, MOST_PLAYED_ROWS - 1), mostPlayed] : top;
  const numbers = (line) => {
    const games = line.snowball && columns ? 'Snowballing' : `${number(line.games)}${columns ? '' : ' Spiele'}`;
    if (average !== null && line.snowball) {
      return games;   // überhöht, der Abstand wäre irreführend
    }
    // Eine einzige Zeile ist selbst der Durchschnitt, der Abstand wäre immer 0.
    if (average === null || ranking.lines.length < 2) {
      return `${percent(line.pickRate)} PR · ${games}`;
    }
    const delta = line.winRate - average;
    const cls = line.belowMin || line.snowball ? '' : delta >= 0.01 ? 'good' : delta <= -0.01 ? 'bad' : '';
    return html`<b class=${cls}>${delta > 0 ? '+' : ''}${(delta * 100).toFixed(1)}</b> · ${games}`;
  };
  const row = (line, key, label) => {
    const canPick = Boolean(onPick) && pickable(line);
    const isPicked = canPick && sameKey(line.key, picked);
    const cls = `rank-line ${label ? 'most-played' : ''} ${isPicked ? 'picked' : dimClass(line, shift) || (line.pickRate < rareBelow ? 'rare' : '')} ${canPick ? 'pickable' : ''}`;
    const content = html`<div class="rank-key">${render(line.key, canPick)}${label ? html`<${Tag} kind="soft">${label}<//>` : null}${line.snowball && !columns ? html`<span data-tip=${advancedTips ? SNOWBALL_TIP : undefined}><${Tag} kind="soft">Snowballing<//></span>` : null}</div>
    <div class="rank-stats" data-tip=${advancedTips ? summary(line, WR_DECIMALS) : undefined}>
      <span class=${line.belowMin || line.snowball ? '' : winRateClass(line.winRate - shift)}>${percent(line.winRate, WR_DECIMALS)}</span>
      <small>${numbers(line)}</small>
    </div>`;
    return canPick
      ? html`<button type="button" class=${cls} key=${key} aria-pressed=${isPicked} onClick=${() => onPick(line.key)}>${content}</button>`
      : html`<div class=${cls} key=${key}>${content}</div>`;
  };
  return html`<div class=${`ranking ${withMostPlayed ? 'compact' : ''} ${columns ? 'columns' : ''} ${filtered ? 'filtered' : ''}`}>
    <div class="ranking-head"><h4 data-tip=${advancedTips && tip ? tip : undefined}>${title}</h4>${aside}</div>
    ${!hasLines ? html`<p class="muted small">keine Daten</p>` : html`
      ${ranking.best ? null : html`<p class="muted small">häufigste (zu wenige Spiele für ein Bayes-Ranking)</p>`}
      <div class="rank-lines">${lines.map((line, i) => row(line, i, mostPlayed && sameKey(line.key, mostPlayed.key) ? 'Meistgespielt' : null))}</div>`}
    ${children}
  </div>`;
}

/** Schalter "Show Advanced Tooltips" aus den Einstellungen (Standard aus). */

/** Hinweis zur Skillung: welche Level gemessen und welche aus der besten Max-Reihenfolge abgeleitet sind. */
const SKILL_SLOTS = ['Q', 'W', 'E', 'R'];

function skillPathTip(measured, levels) {
  if (measured >= levels) {
    return `Level 1–${levels}: beste komplette Skillung laut Lolalytics.`;
  }
  const source = measured >= 15 ? 'beste komplette Skillung' : 'beste Startreihenfolge';
  return `Level 1–${measured}: ${source} laut Lolalytics. Level ${measured + 1}–${levels} sind daraus und aus der besten Max-Reihenfolge abgeleitet, Lolalytics liefert sie nicht einzeln.`;
}

/**
 * Skillung je Level; {@code measured} Level stammen von Lolalytics (15 mit kompletter Skillung, sonst 6), der Rest ist
 * abgeleitet und nur umrandet. Eine Zeile je Fähigkeit, die Zahl im Feld ist das Level.
 */
function SkillPathGrid({ champion, path, measured }) {
  const advancedTips = useAdvancedTips();
  const detail = useFetch(`/api/champions/${champion.id}/detail`);
  const icon = (slot) => detail.data?.abilities?.find((a) => a.slot === slot)?.icon;
  return html`<div class="skill-path">
    <p class="muted small" data-tip=${advancedTips ? skillPathTip(measured || 6, path.length) : undefined}>Beste Skillung Level 1–${path.length}</p>
    <div class="skill-path-rows" role="table" aria-label="Fähigkeit je Level">
      ${SKILL_SLOTS.map((slot, row) => html`<div key=${slot} class="skill-path-row" role="row">
        <span class="skill-path-name" role="rowheader">${icon(slot) ? html`<${Img} src=${icon(slot)} size=${16} />` : null}${slot}</span>
        ${path.map((taken, i) => html`<span key=${i} role="cell" class=${`match-skill-cell${taken === slot ? ` on skill-${row + 1}${i >= (measured || 6) ? ' derived' : ''}` : ''}`}>
          ${taken === slot ? i + 1 : ''}</span>`)}
      </div>`)}
    </div>
  </div>`;
}

function SkillOrder({ order, separator }) {
  return html`<span class="skills">${order.map((slot, i) => html`<span key=${i} class="skills-part">${i > 0 ? html`<span class="skills-sep">${separator}</span>` : null}<kbd>${slot}</kbd></span>`)}</span>`;
}

/** Report des Champions auf seiner Rolle; eine neue Rolle lädt erst dann ihre Daten. */
function useChampionReport(champion, role) {
  const url = useStatsUrl(`/api/stats/report/${champion.key}`, role || '');
  // Liegt die Seite frisch im Cache des Backends, erscheint sie sofort; sonst bleibt es bei Wartezeit und Abruf.
  const cachedUrl = url && `${url}&cachedOnly=1`;
  const deferred = useDeferredUrl(url, REPORT_DELAY, cachedUrl);
  return { ...useRenewed(useFetch(deferred), deferred, cachedUrl), pending: !deferred };
}

/**
 * Rollenwahl eines Champions für alle Reiter. „Auto“ nennt die gerade verwendete Rolle: den Rollenfilter oder die
 * häufigste Rolle laut Lolalytics (aus dem geladenen Report).
 */
function ChampionRoleSelect({ champion, roleState, report }) {
  const meta = useFetch(useStatsUrl('/api/stats/meta'), { keep: true });
  const advancedTips = useAdvancedTips();
  const roles = meta.data ? meta.data.roles : [];
  const { chosen, role, setRole } = roleState;
  const filterLabel = roles.find((r) => r.value === role)?.label;
  const autoLane = !chosen && report.data && report.data.counters ? report.data.counters.lane : null;
  const autoLabel = chosen ? 'Auto' : `Auto${autoLane ? ` (${autoLane})` : filterLabel ? ` (${filterLabel})` : ''}`;
  return html`<div class="champion-role" data-tip=${advancedTips ? `Rolle von ${champion.name} für Match-Statistik, Counters, Pairing und Fähigkeiten. Auto: Rollenfilter, sonst die häufigste Rolle. Eine andere Rolle lädt ihre Daten erst bei Auswahl.` : undefined}>
    <${Segmented} label=${`Rolle von ${champion.name}`} value=${chosen} onChange=${setRole}
      options=${[{ value: '', label: autoLabel }, ...roles]} />
  </div>`;
}

/** Anzeige für Laden, Fehler und fehlende Spiele; {@code null}, wenn der Report vorliegt. */
function reportPlaceholder(report) {
  if (report.loading || report.pending) {
    return html`<${Skeleton} lines=${6} />`;
  }
  if (report.error) {
    return html`<${ErrorNote} prefix="Statistik nicht verfügbar" error=${report.error} />`;
  }
  if (report.data && report.data.games === 0) {
    return html`<p class="muted">Lolalytics hat für diesen Champion auf dieser Lane keine Spiele.</p>`;
  }
  return null;
}

const CORE_TIP = 'Builds mit denselben zwei Items in derselben Reihenfolge zählen zusammen, egal welche Boots wann gekauft wurden (die Boots-Wahl hängt vom Gegner ab, siehe Box Boots). Builds mit drei Items ohne Boots zählen zu ihren ersten beiden Items. Die Winrates gelten nur für Spiele mit drei fertigen Items und liegen deshalb im Schnitt über der des Champions; Farben rechnen diesen Abstand heraus. Gezeigt werden die häufigsten Boots dieses Pfads, Winrate und Spiele gelten für alle Boots. Zuerst steht der beste Pfad je erstem Item, damit verschiedene Starts sichtbar sind; der beste Pfad bleibt oben.';

const COMBO_TIP = 'Nur Builds mit dem gewählten ersten Item. Die farbige Zahl ist der Abstand in Prozentpunkten zum Durchschnitt aller Builds mit diesem ersten Item, so fällt weg, dass fertige Builds generell öfter gewinnen. Ausgegraut: unter 2 % der Spiele mit diesem ersten Item oder unter 100 Spielen.';

const COMBO_SECOND_TIP = `${COMBO_TIP} Für diese Grenze sind die Spiele auf Itemplatz 2 hochgerechnet, weil den Builds bei seltenen Items mehr Spiele fehlen (ab 300 gemessenen Spielen). Angezeigt werden die gemessenen Spiele.`;

const RUNE_PAGE_TIP = 'Lolalytics liefert je Runenseite nur Winrate und Spiele des Keystones. Geschätzt: mittlere Abweichung der sechs Runen und drei Shards von der Winrate des Champions (Log-Odds), Spiele = kleinste Spielzahl der Runen und Shards (Obergrenze). Winrate und Spiele je Rune stehen im Tooltip des Icons. Empfehlung: die meistgespielte Seite, in der je Reihe eine Rune oder ein Shard nur ersetzt wird, wenn eine andere Wahl derselben Reihe in der Rangliste vorn liegt; Keystone und Bäume bleiben. Gezeigt wird die geschätzte Winrate, in Klammern der Unterschied zur meistgespielten Seite in Prozentpunkten.';

/** „52,00 % WR · 89.355 Spiele“ für den Icon-Tooltip. */
const statText = (s) => `${percent(s.winRate, WR_DECIMALS)} WR · ${number(s.games)} Spiele`;

/** Runen-ID → Tooltip-Zusatz. */
function runeDetails(page) {
  const details = {};
  for (const s of page.runeStats || []) {
    details[s.id] = statText(s);
  }
  return details;
}

/**
 * Runenseite mit Icons, Shards und Übernahme. Hervorgehoben (Empfehlung): {@code marked} ausgetauschte Runen-IDs,
 * {@code markedShards} Stellen ausgetauschter Shards (nach Stelle, weil derselbe Shard in zwei Reihen stehen kann).
 */
function RunePageView({ page, data, champion, marked = null, markedShards = null }) {
  const details = runeDetails(page);
  // Shards stehen in Reihenfolge am Ende; fehlt einer, ist die Zuordnung zur Stelle unsicher.
  const shardStats = (page.runeStats || []).filter((s) => data.shardById.has(s.id));
  const shardDetails = shardStats.length === page.shardIds.length ? shardStats.map(statText) : null;
  return html`<span class="rune-page"><${RuneIcons} data=${data} ids=${page.primary} size=${26} details=${details} marked=${marked} /><${RuneIcons} data=${data} ids=${page.sub} size=${26} details=${details} marked=${marked} /><${ShardIcons} data=${data} ids=${page.shardIds} details=${shardDetails} marked=${markedShards} />
    <button type="button" class="chip-link import" onClick=${() => importRunePage(page, champion)}>In Build-Rechner</button></span>`;
}

/** Name einer Rune oder eines Shards für Hinweise. */
function runeName(data, id) {
  const rune = data.runeById.get(id);
  return rune ? rune.name : data.shardById.get(id) ?? `Shard ${id}`;
}

/**
 * Dritte Zeile der Box „Runenseite“: Variante der meistgespielten Seite, immer unten und nicht mitsortiert. Zeigt die
 * geschätzte Winrate und in Klammern den Unterschied zur meistgespielten Seite in Prozentpunkten (Nutzerwunsch).
 */
function RecommendedRunePage({ page, data, champion }) {
  const advancedTips = useAdvancedTips();
  const winRateClass = useWinRateClass();
  const marked = new Set(page.replaced.filter((s) => s.shardSlot === null).map((s) => s.id));
  const markedShards = new Set(page.replaced.filter((s) => s.shardSlot !== null).map((s) => s.shardSlot));
  const wr = (value) => (value === null || value === undefined ? '?' : percent(value, WR_DECIMALS));
  // Hinweis nur bei „Show Advanced Tooltips“ (Nutzerwunsch).
  const tip = !advancedTips ? undefined : `Gegenüber Meistgespielt ersetzt: ${page.replaced.map((s) => `${runeName(data, s.replaces)} (${wr(s.replacedWinRate)}) → ${runeName(data, s.id)} (${wr(s.winRate)})`).join(', ')}`;
  // Unterschied in Prozentpunkten, im Format der übrigen Winrates (z. B. „+1.42 %“).
  const points = page.delta * 100;
  const delta = `${points > 0 ? '+' : ''}${points.toFixed(WR_DECIMALS)} %`;
  return html`<div class="rank-lines"><div class="rank-line recommended">
    <div class="rank-key"><${RunePageView} page=${page} data=${data} champion=${champion} marked=${marked} markedShards=${markedShards} /></div>
    <div class="rank-stats" data-tip=${tip}>
      <span class=${winRateClass(page.winRate)}>${percent(page.winRate, WR_DECIMALS)} (${delta})</span>
      <small>ggü. Meistgespielt</small>
    </div>
  </div></div>`;
}

function earlyItemTip(slot, ranking) {
  const source = ranking.derived
    ? 'abgeleitet aus den Core-Builds (nur Spiele mit drei fertigen Items)'
    : `laut Lolalytics-Itemplatz ${slot}, Boots zählen nicht mit`;
  return `${slot === 1 ? 'Erstes' : 'Zweites'} fertiges Item, ${source}. Gleiche Rangliste wie die übrigen Boxen: Bayes-Untergrenze ab der Mindest-Stichprobe, ausgegraut die häufigsten darunter. Die Winrate gilt für alle Spiele mit diesem Item auf dem Platz, unabhängig vom übrigen Build.`;
}

/** Hinweis, solange die Itemplatz-Liste fehlt (älterer Cache-Eintrag); nur bei „Show Advanced Tooltips“ (Nutzerwunsch). */
function derivedNote(ranking, advancedTips) {
  return advancedTips && ranking.derived && ranking.lines.length > 0 ? html`<p class="muted small">aus den Core-Builds abgeleitet</p>` : null;
}

const LATE_ITEMS_TIP = 'Häufigste Items auf den Itemplätzen 3 bis 5 laut Lolalytics, Boots zählen nicht mit. Spiele und Winrate sind über alle drei Plätze zusammengerechnet, die Winrate nach Spielen gewichtet. Die Liste gilt über alle Spiele, nicht für einen bestimmten Core-Build; nur das erste Item des obersten Core-Builds bzw. das gewählte erste Item fehlt. Zweite Items können hier ebenfalls stehen, gezählt werden dann nur ihre Käufe auf Platz 3 bis 5. Winrates späterer Itemplätze sind überhöht, weil vor allem gut laufende Spiele so weit kommen.';

function lateItemTip(line) {
  const slots = line.slots.map((s) => `Itemplatz ${s.slot}: ${number(s.games)}`).join(' · ');
  return `${percent(line.winRate, WR_DECIMALS)} WR · ${number(line.games)} Spiele (${slots})`;
}

const RARE_ITEMS_TIP = 'Seltenere Items, deren Winrate klar über dem Durchschnitt aller Items auf denselben Itemplätzen liegt: ab 300 Spielen und auch nach Abzug der statistischen Unsicherheit mindestens 1 Prozentpunkt. Die grüne Zahl ist dieser Abstand, stärkste zuerst nach der vorsichtigen Schätzung. Das ist ein Hinweis, keine feste Empfehlung: Manche Items werden vor allem in passenden oder schon gut laufenden Spielen gekauft.';

/**
 * Bis zu vier seltene, aber starke späte Items als schmale Reihe unter den acht häufigsten, ohne solche entfällt sie.
 * Bewusst klein: Die Höhe der Box bestimmt die Zeilenhöhe des Core-Builds daneben (Nutzerwunsch: kompakt und bündig).
 */
function RareLateItems({ lines, data }) {
  const advancedTips = useAdvancedTips();
  return html`<h5 class="rare-items-head" data-tip=${advancedTips ? RARE_ITEMS_TIP : undefined}>Selten, aber stark</h5>
    <div class="rare-items">${lines.map((line) => html`<div class="rare-item" key=${line.item}>
      <${ItemIcons} data=${data} ids=${[line.item]} size=${22} />
      <div class="late-item-stats" data-tip=${advancedTips ? lateItemTip(line) : undefined}>
        <span>${percent(line.pickRate, 1)}</span>
        <small><b class="good">+${(line.lift * 100).toFixed(1)}</b><i> WR</i></small>
      </div>
    </div>`)}</div>`;
}

/** Eigener Eintrag: Lolalytics kennt nur Builds mit 3 Items, danach gibt es Listen je Itemplatz. */
// Immer zwei Textzeilen je Item: „Snowballing“ steht statt der (überhöhten) Winrate, sonst würde die Box höher als bei anderen.
function LateItems({ lines, rare, data, minute, filtered }) {
  const advancedTips = useAdvancedTips();
  const hasRare = Boolean(rare && rare.length);
  const item = (line) => html`<div class=${`late-item ${line.snowball ? 'snowball' : ''}`} key=${line.item}>
    <${ItemIcons} data=${data} ids=${[line.item]} size=${28} />
    <div class="late-item-stats" data-tip=${advancedTips ? lateItemTip(line) : undefined}>
      <span>${percent(line.pickRate, 1)}</span>
      ${line.snowball ? html`<small data-tip=${advancedTips ? SNOWBALL_TIP : undefined}>Snowballing</small>` : html`<small>${percent(line.winRate, 1)} WR</small>`}
    </div>
  </div>`;
  return html`<div class="ranking">
    <h4 data-tip=${advancedTips ? LATE_ITEMS_TIP : undefined}>Items nach dem Core-Build (${filtered ? 'Platz 3–5, alle Spiele' : `Itemplatz 3–5${minute ? `, ⌀ Min. ${minute}` : ''}`})</h4>
    ${lines.length === 0 ? html`<p class="muted small">keine Daten</p>` : html`
      <div class=${`late-items ${hasRare ? 'tight' : ''}`}>${lines.map(item)}</div>`}
    ${hasRare ? html`<${RareLateItems} lines=${rare} data=${data} />` : null}
  </div>`;
}

function MatchReport({ champion, role, report, data }) {
  const sourceLabel = useSourceLabel();
  const advancedTips = useAdvancedTips();
  const winRateClass = useWinRateClass();
  // Gewähltes erstes Item; gilt nur für den Champion und die Rolle, bei denen es gewählt wurde.
  const owner = `${champion.key}|${role || ''}`;
  const [pick, setPick] = useState(null);
  let body = reportPlaceholder(report);
  if (!body && report.data) {
    const r = report.data;
    const items = (ids) => html`<${ItemIcons} data=${data} ids=${ids} />`;
    // Icons fast so groß wie bei „Items nach dem Core-Build“; die vier Zeilen verteilen sich auf dessen Höhe.
    const coreItems = (ids) => html`<${ItemIcons} data=${data} ids=${ids} size=${28} />`;
    // Zwei Spalten: etwas kleiner, damit Startitem und Trank nebeneinander passen.
    const starterItems = (ids) => html`<${ItemIcons} data=${data} ids=${ids} size=${24} />`;
    // Ein Klick auf ein erstes Item filtert Core-Build, zweites Item und Boots; alle übrigen Boxen bleiben.
    const first = pick && pick.owner === owner && r.combos && r.combos[pick.item] ? pick.item : null;
    const combo = first === null ? null : r.combos[first];
    const firstName = first === null ? '' : data.itemById.get(first)?.name ?? `Item ${first}`;
    const togglePick = ([item]) => setPick(item === first ? null : { owner, item });
    const shiftOf = (average) => (average === null || average === undefined ? 0 : average - r.winRate);
    const comboProps = combo ? { tip: COMBO_TIP, average: combo.average, shift: shiftOf(combo.average), filtered: true } : null;
    // In der anklickbaren Zeile ohne eigenen Link: Der Klick wählt das Item, statt in den Items-Tab zu springen.
    const firstItem = (ids, canPick) => {
      const item = canPick ? data.itemById.get(ids[0]) : null;
      return item ? html`<span class="icon-row"><${Img} src=${item.icon} size=${30} alt=${item.name} tip=${`${item.name} · passende Builds zeigen`} /></span>` : items(ids);
    };
    const clearPick = combo ? html`<button type="button" class="filter-clear" aria-label=${`Filter ${firstName} aufheben`} onClick=${() => setPick(null)}><${Icon} name="x" size=${12} /> Filter</button>` : null;
    body = html`
      <div class="report-head">
        <div class="kpi"><strong>${number(r.games)}</strong><span>Spiele</span></div>
        <div class="kpi"><strong class=${winRateClass(r.winRate)}>${percent(r.winRate, WR_DECIMALS)}</strong><span>${ciText(r, WR_DECIMALS)}</span></div>
        <div class="kpi"><strong>${percent(r.pickRate)}</strong><span>Pickrate</span></div>
        <div class="kpi"><strong>${percent(r.banRate)}</strong><span>Banrate</span></div>
      </div>
      <div class="rankings">
        ${combo
          ? html`<${Ranking} key="core" title=${`Core-Build mit ${firstName}`} ranking=${combo.builds} render=${coreItems} withMostPlayed ...${comboProps} />`
          : html`<${Ranking} key="core" title="Core-Build" tip=${CORE_TIP} ranking=${r.coreBuilds} render=${coreItems} withMostPlayed shift=${shiftOf(r.coreBuilds.average)} />`}
        <${LateItems} lines=${combo ? combo.lateItems : r.lateItems} rare=${combo ? combo.rareLateItems : r.rareLateItems} data=${data} minute=${r.lateItemsMinute} filtered=${Boolean(combo)} />
        ${r.firstItems ? html`<${Ranking} title="Erstes Item" tip=${earlyItemTip(1, r.firstItems)} ranking=${r.firstItems} render=${firstItem} columns shift=${shiftOf(r.firstItems.average)}
          onPick=${togglePick} picked=${first === null ? null : [first]} pickable=${(line) => Boolean(r.combos && r.combos[line.key[0]])} aside=${clearPick}>${derivedNote(r.firstItems, advancedTips)}<//>` : null}
        ${combo ? html`<${Ranking} key="second" title=${`Zweites Item nach ${firstName}`} ranking=${combo.second} render=${items} columns ...${comboProps} tip=${COMBO_SECOND_TIP} />`
          : r.secondItems ? html`<${Ranking} key="second" title="Zweites Item" tip=${earlyItemTip(2, r.secondItems)} ranking=${r.secondItems} render=${items} columns shift=${shiftOf(r.secondItems.average)}>${derivedNote(r.secondItems, advancedTips)}<//>` : null}
        ${combo
          ? html`<${Ranking} key="boots" title=${`Boots mit ${firstName}`} ranking=${combo.boots} render=${items} columns ...${comboProps} />`
          : html`<${Ranking} key="boots" title="Boots" ranking=${r.boots} render=${items} columns />`}
        <${Ranking} title="Startitems" ranking=${r.starters} render=${starterItems} columns />
        <${Ranking} title="Runenseite" tip=${RUNE_PAGE_TIP} ranking=${r.runePages} render=${(page) => html`<${RunePageView} page=${page} data=${data} champion=${champion} />`}>
          ${r.runePages && r.runePages.recommended && r.runePages.lines.length > 0 ? html`<${RecommendedRunePage} page=${r.runePages.recommended} data=${data} champion=${champion} />` : null}
        <//>
        <${Ranking} title="Skill-Reihenfolge (Max)" ranking=${r.skillOrders} rareBelow=${RARE_SKILL_ORDER} render=${(order) => html`<${SkillOrder} order=${order} separator="›" />`}>
          ${r.skillPath.length > 0 ? html`<${SkillPathGrid} champion=${champion} path=${r.skillPath} measured=${r.skillPathMeasured} />` : null}
        <//>
        <${Ranking} title="Beschwörerzauber" ranking=${r.spellCombos} render=${(keys) => html`<${SpellIcons} data=${data} keys=${keys} />`} />
      </div>`;
  }
  // Mindest-Stichprobe der Ranglisten (Bayes-Grenze) steht ohne Erklärung neben dem Zeitraum.
  const minGames = report.data && report.data.minGames;
  return html`<${Card} title="Match-Statistik" aside=${html`${minGames ? html`<span class="muted">≥ ${number(minGames)} Spiele</span>` : null}<span class="muted">${sourceLabel}</span>`}>${body}<//>`;
}

function StatsTab({ champion, role, report, data }) {
  return html`${NAME_COLUMN.render({ c: champion })}<${MatchReport} champion=${champion} role=${role} report=${report} data=${data} />`;
}

function CountersTab({ champion, report, data }) {
  const sourceLabel = useSourceLabel();
  const placeholder = reportPlaceholder(report);
  return html`${NAME_COLUMN.render({ c: champion })}
    ${placeholder || !report.data
      ? html`<${Card} title="Counters">${placeholder}<//>`
      : html`<${Counters} champion=${champion} counters=${report.data.counters} data=${data} source=${sourceLabel} />`}`;
}

// Counters aus Sicht des Gegners: Er hat den Champion gepickt, die Zeilen sind die Picks dagegen.
const field = (name) => (line) => line[name];
const deltaColumns = (data) => [
  { key: 'name', title: 'Pick', firstDir: 1, value: (line) => data.championByKey.get(line.champion)?.name ?? null },
  { key: 'winRate', title: 'WR', value: field('winRate') },
  { key: 'pick', title: 'Pick-WR', value: field('pick') },
  { key: 'delta1', title: 'Delta 1', value: field('delta1') },
  { key: 'delta2', title: 'Delta 2', value: field('delta2') },
  { key: 'rating', title: 'Bewertung', value: field('rating') },
  { key: 'games', title: 'Spiele', value: field('games') },
];
const COUNTERS_DEFAULTS = { deltaSort: 'rating', deltaDir: -1 };

const deltaHelpRows = (name, damping) => [
  ['WR', `Winrate des Picks gegen ${name}: 2 × Durchschnitts-WR − Matchup-WR von ${name}`, `Mit diesem Pick gewinnt man gegen ${name} so oft (Lolalytics-Daten aus Sicht von ${name}, gespiegelt).`],
  ['Delta 1', `WR des Picks minus (100 − Durchschnitts-Winrate von ${name})`, `Der Pick schlägt ${name} öfter als ein durchschnittlicher Champion.`],
  ['Delta 2', 'WR des Picks minus normalisierter Erwartungswert der Paarung', `Er gewinnt öfter gegen ${name}, als die allgemeine Stärke beider Champions erwarten lässt. Bester Hinweis auf einen echten Counter.`],
  ['Bewertung', `Delta 2 × Spiele / (Spiele + ${damping})`, 'Eigene Kennzahl, kein Lolalytics-Wert: geschätzter echter Counter-Effekt, zwischen Picks vergleichbar. Delta 1 fließt nicht ein, weil es sich je Champion nur um einen festen Wert von Delta 2 unterscheidet.'],
  ['Pick-WR', `2 × Durchschnitts-WR − (Matchup-WR − Delta 2 × ${damping} / (Spiele + ${damping}))`, `Geschätzte Winrate des Picks gegen ${name}: Erwartung aus der Stärke beider Champions plus Bewertung. Bewertung zeigt, wer ${name} gezielt kontert; Pick-WR, mit wem man gegen ${name} am häufigsten gewinnt. Danach sortieren „Beste/Schlechteste Picks dagegen“.`],
];

function DeltaHelp({ name, damping }) {
  return html`<${HelpTip} label="Erklärung der Delta-Werte">
    <${DataGrid} head=${['Wert', 'Bedeutung', 'Aussage bei positivem Wert']} rows=${deltaHelpRows(name, damping)} />
    <p class="muted small">Sicht des Gegners: ${name} ist gepickt, die Zeilen sind die Picks dagegen. Deltas sind Prozentpunkte, keine Winrate. Die Dämpfung hängt von der Lane ab (Top 1400, Mid 2000, sonst 2800 Spiele), weil echte Matchup-Effekte dort verschieden stark streuen. Die Delta-Definitionen stammen aus Website-Tooltips und Community-Beiträgen, nicht aus einer offiziellen Doku.</p>
  <//>`;
}

function signedPoints(value) {
  if (value === null || value === undefined) {
    return html`<span class="muted">–</span>`;
  }
  return html`<span class=${value > 0 ? 'good' : value < 0 ? 'bad' : ''}>${value > 0 ? '+' : ''}${(value * 100).toFixed(2)}</span>`;
}

/** Sprung zur Match-Statistik eines Champions auf der Lane, für die die Zeile gilt ({@code lane}: Beschriftung). */
const openStats = (champion, lane) => openChampion(champion, 'stats', ROLES.find((r) => r.label === lane)?.value);
const openStatsLabel = (champion) => `Match-Statistik von ${champion.name} öffnen`;

function CounterChampion({ data, championKey, lane }) {
  const champion = data.championByKey.get(championKey);
  return champion
    ? html`<button type="button" class="champion-link cell-hero" aria-label=${openStatsLabel(champion)} onClick=${() => openStats(champion, lane)}>
        <${Img} src=${champion.icon} size=${30} cls="round" /><strong>${champion.name}</strong></button>`
    : html`<span class="muted">#${championKey}</span>`;
}

/** Wert der Listen „Beste/Schlechteste Picks“: Pick-WR (Sortierung im Backend), ohne Deltas die Winrate. */
const listValue = (line) => (line.pick == null ? line.winRate : line.pick);

function counterLineTip(line) {
  return line.pick == null
    ? `${percent(line.winRate, WR_DECIMALS)} WR · ${number(line.games)} Spiele (ohne Deltas nach Winrate sortiert)`
    : `Pick-WR ${percent(line.pick, WR_DECIMALS)} · WR ${percent(line.winRate, WR_DECIMALS)} · Bewertung ${line.rating > 0 ? '+' : ''}${(line.rating * 100).toFixed(2)} · ${number(line.games)} Spiele`;
}

function CounterList({ title, tip, lines, data, lane }) {
  const winRateClass = useWinRateClass();
  const advancedTips = useAdvancedTips();
  return html`<div class="ranking">
    <h4 data-tip=${advancedTips ? tip : undefined}>${title}</h4>
    ${lines.length === 0 ? html`<p class="muted small">keine Daten</p>` : lines.map((line) => html`<div class="rank-line" key=${line.champion}>
      <div class="rank-key"><${CounterChampion} data=${data} championKey=${line.champion} lane=${lane} /></div>
      <div class="rank-stats" data-tip=${advancedTips ? counterLineTip(line) : undefined}>
        <span class=${winRateClass(listValue(line))}>${percent(listValue(line), WR_DECIMALS)}</span>
        <small>${number(line.games)} Spiele</small>
      </div>
    </div>`)}
  </div>`;
}

/** Kopfzelle einer per Klick sortierbaren Delta-Tabelle; {@code onSort} speichert die neue Sortierung, der dritte Klick {@code initial}. */
const sortHeadCell = (sort, onSort, initial) => (column) => html`<${SortButton} sort=${sort} colKey=${column.key}
  title=${column.title} tip=${column.tip} firstDir=${column.firstDir || -1} initial=${initial} onSort=${onSort} />`;

function DeltaRanking({ name, lines, data, damping, lane }) {
  const [view, setView] = useViewState('champion-counters', COUNTERS_DEFAULTS);
  const winRateClass = useWinRateClass();
  const hasDeltas = lines.some((line) => line.rating !== null);
  const columns = deltaColumns(data);
  const sort = { key: view.deltaSort, dir: view.deltaDir };
  const sorted = sortRows(lines, columns, sort);
  const headCell = sortHeadCell(sort, ({ key, dir }) => setView({ deltaSort: key, deltaDir: dir }),
    { key: COUNTERS_DEFAULTS.deltaSort, dir: COUNTERS_DEFAULTS.deltaDir });
  let body;
  if (lines.length === 0) {
    body = html`<p class="muted small">keine Daten</p>`;
  } else if (!hasDeltas) {
    body = html`<p class="muted small">Lolalytics liefert für diese Matchups keine Delta-Werte.</p>`;
  } else {
    body = html`<${DataGrid}
      head=${columns.map(headCell)}
      rows=${sorted.map((line) => [
        html`<${CounterChampion} data=${data} championKey=${line.champion} lane=${lane} />`,
        html`<span class=${winRateClass(line.winRate)}>${percent(line.winRate, WR_DECIMALS)}</span>`,
        line.pick === null ? html`<span class="muted">–</span>` : html`<strong class=${winRateClass(line.pick)}>${percent(line.pick, WR_DECIMALS)}</strong>`,
        signedPoints(line.delta1), signedPoints(line.delta2), html`<strong>${signedPoints(line.rating)}</strong>`,
        number(line.games),
      ])} />`;
  }
  return html`<div class="ranking counter-delta">
    <div class="counter-delta-head">
      <h4>Advanced Stats <${DeltaHelp} name=${name} damping=${damping} /></h4>
    </div>
    ${body}
  </div>`;
}

/**
 * Sicht des Gegners: Er hat den Champion gepickt, gesucht sind die besten Picks dagegen. Beste/Schlechteste Picks zeigen
 * nur die (gespiegelte) Winrate laut Daten, die eigene Bewertung steht ausschließlich im Eintrag Advanced Stats.
 */
function Counters({ champion, counters, data, source }) {
  return html`<${Card} title=${`Counters gegen ${champion.name}`} aside=${html`<span class="muted">${source} · Picks ${counters.lane} · ab ${number(counters.minGames)} Spielen</span>`}>
    <div class="rankings">
      <${CounterList} title="Beste Picks dagegen" tip=${`Höchste Pick-WR gegen ${champion.name}: Erwartung aus der Stärke beider Champions plus Bewertung (gedämpfter Matchup-Effekt). Trifft die besten Picks auf neuen Spielen besser als die rohe Winrate.`} lines=${counters.best} data=${data} lane=${counters.lane} />
      <${CounterList} title="Schlechteste Picks dagegen" tip=${`Niedrigste Pick-WR gegen ${champion.name}, gleiche Rechnung wie bei den besten Picks.`} lines=${counters.worst} data=${data} lane=${counters.lane} />
      <${DeltaRanking} name=${champion.name} lines=${counters.delta} data=${data} damping=${counters.damping ?? 1400} lane=${counters.lane} />
    </div>
  <//>`;
}

// Pairings: Mitspieler des Champions je Rolle, alle Werte aus Sicht des Champions (Backend `LolalyticsPairings`).
const PAIRINGS_DEFAULTS = { mateLane: '', sort: 'synergy', dir: -1, listMode: 'synergy' };
/** Sichtweise der beiden Listen: Synergie (Passung ohne Stärke des Mitspielers, Standard) oder Duo-WR (Gewinnchance). */
const PAIRING_MODES = [
  { value: 'synergy', label: 'Synergie', tip: 'Sortiert nach gedämpfter Synergie (Delta 2), unabhängig von der Stärke des Mitspielers' },
  { value: 'duo', label: 'Gewinnchance', tip: 'Sortiert nach Duo-WR: Erwartung aus der Stärke beider Champions plus gedämpfte Synergie' },
];
const pairingColumns = (data) => [
  { key: 'name', title: 'Mitspieler', firstDir: 1, value: (line) => data.championByKey.get(line.champion)?.name ?? null },
  { key: 'winRate', title: 'WR', value: field('winRate') },
  { key: 'duo', title: 'Duo-WR', value: field('duo') },
  { key: 'delta1', title: 'Delta 1', value: field('delta1') },
  { key: 'delta2', title: 'Delta 2', value: field('delta2') },
  { key: 'synergy', title: 'Synergie', value: field('synergy') },
  { key: 'games', title: 'Spiele', value: field('games') },
];

const pairingHelpRows = (name, damping) => [
  ['WR', `Winrate von ${name} zusammen mit diesem Mitspieler (gilt für beide)`, 'Die Paarung gewinnt öfter als der Durchschnitt.'],
  ['Delta 1', `WR der Paarung minus Mittel der Winrates von ${name} und Mitspieler`, 'Die Paarung gewinnt öfter als beide Champions im Mittel.'],
  ['Delta 2', 'WR der Paarung minus Erwartung (WR beider Champions minus Durchschnitts-WR der Lane)', 'Die beiden gewinnen öfter zusammen, als ihre allgemeine Stärke erwarten lässt: echte Synergie.'],
  ['Synergie', `Delta 2 × Spiele / (Spiele + ${number(damping)})`, 'Eigene Kennzahl, kein Lolalytics-Wert: geschätzter echter Synergie-Effekt, zwischen Mitspielern vergleichbar. Danach sortiert die Sichtweise „Synergie“.'],
  ['Duo-WR', `WR − Delta 2 × ${number(damping)} / (Spiele + ${number(damping)})`, 'Geschätzte Winrate der Paarung: Erwartung aus der Stärke beider Champions plus Synergie. Danach sortiert die Sichtweise „Gewinnchance“.'],
];

function PairingHelp({ name, damping }) {
  return html`<${HelpTip} label="Erklärung der Pairing-Werte">
    <${DataGrid} head=${['Wert', 'Bedeutung', 'Aussage bei positivem Wert']} rows=${pairingHelpRows(name, damping)} />
    <p class="muted small">Deltas sind Prozentpunkte, keine Winrate. Die Dämpfung hängt vom Rollenpaar ab: Botlane mit Support 4000 Spiele, sonst 15000, weil sich nur deren Synergien auf neuen Spielen deutlich halten; bei den übrigen Rollen entscheidet vor allem die Stärke des Mitspielers. Team-Werte gibt es nur für 30 Tage. Beide Delta-Definitionen sind an den Tierlisten desselben Rang-Bereichs nachgerechnet (Abweichung unter 0,1 Punkten), eine offizielle Doku gibt es nicht.</p>
  <//>`;
}

function pairingLineTip(line) {
  return line.duo == null
    ? `${percent(line.winRate, WR_DECIMALS)} WR · ${number(line.games)} Spiele (ohne Deltas nach Winrate sortiert)`
    : `Duo-WR ${percent(line.duo, WR_DECIMALS)} · WR ${percent(line.winRate, WR_DECIMALS)} · Synergie ${line.synergy > 0 ? '+' : ''}${(line.synergy * 100).toFixed(2)} · ${number(line.games)} Spiele`;
}

const pairingValue = (line) => (line.duo == null ? line.winRate : line.duo);

/** {@code synergy}: Hauptwert ist die gedämpfte Synergie in Prozentpunkten statt der Duo-WR. */
function PairingList({ title, tip, lines, data, lane, synergy = false }) {
  const winRateClass = useWinRateClass();
  const advancedTips = useAdvancedTips();
  return html`<div class="ranking">
    <h4 data-tip=${advancedTips ? tip : undefined}>${title}</h4>
    ${lines.length === 0 ? html`<p class="muted small">keine Daten</p>` : lines.map((line) => html`<div class="rank-line" key=${line.champion}>
      <div class="rank-key"><${CounterChampion} data=${data} championKey=${line.champion} lane=${lane} /></div>
      <div class="rank-stats" data-tip=${advancedTips ? pairingLineTip(line) : undefined}>
        ${synergy ? signedPoints(line.synergy)
          : html`<span class=${winRateClass(pairingValue(line))}>${percent(pairingValue(line), WR_DECIMALS)}</span>`}
        <small>${number(line.games)} Spiele</small>
      </div>
    </div>`)}
  </div>`;
}

function PairingTable({ name, lines, data, damping, lane, view, setView }) {
  const winRateClass = useWinRateClass();
  const columns = pairingColumns(data);
  const sort = { key: view.sort, dir: view.dir };
  const headCell = sortHeadCell(sort, ({ key, dir }) => setView({ sort: key, dir }), { key: PAIRINGS_DEFAULTS.sort, dir: PAIRINGS_DEFAULTS.dir });
  let body;
  if (lines.length === 0) {
    body = html`<p class="muted small">keine Daten</p>`;
  } else if (!lines.some((line) => line.synergy !== null)) {
    body = html`<p class="muted small">Lolalytics liefert für diese Paarungen keine Delta-Werte.</p>`;
  } else {
    body = html`<${DataGrid}
      head=${columns.map(headCell)}
      rows=${sortRows(lines, columns, sort).map((line) => [
        html`<${CounterChampion} data=${data} championKey=${line.champion} lane=${lane} />`,
        html`<span class=${winRateClass(line.winRate)}>${percent(line.winRate, WR_DECIMALS)}</span>`,
        line.duo === null ? html`<span class="muted">–</span>` : html`<strong class=${winRateClass(line.duo)}>${percent(line.duo, WR_DECIMALS)}</strong>`,
        signedPoints(line.delta1), signedPoints(line.delta2), html`<strong>${signedPoints(line.synergy)}</strong>`,
        number(line.games),
      ])} />`;
  }
  return html`<div class="ranking counter-delta">
    <div class="counter-delta-head"><h4>Advanced Stats <${PairingHelp} name=${name} damping=${damping} /></h4></div>
    ${body}
  </div>`;
}

/**
 * Pairings des Champions: Die Team-Werte kommen aus einer eigenen Lolalytics-Anfrage, darum lädt der Reiter erst, wenn er
 * offen ist, und wie der Report erst nach kurzer Wartezeit (Durchklicken der Liste).
 */
function PairingsTab({ champion, role, data }) {
  const sourceLabel = useSourceLabel('30');
  const [view, setView] = useViewState('champion-pairings', PAIRINGS_DEFAULTS);
  const advancedTips = useAdvancedTips();
  const url = useStatsUrl(`/api/stats/pairings/${champion.key}`, role || '');
  const pairings = useFetch(useDeferredUrl(url, REPORT_DELAY));
  const p = pairings.data;
  let content;
  if (!p) {
    content = html`<${Card} title="Pairing">${pairings.error
      ? html`<${ErrorNote} prefix="Pairing nicht verfügbar" error=${pairings.error} />` : html`<${Skeleton} lines=${6} />`}<//>`;
  } else {
    const mate = p.lanes.find((l) => l.lane === view.mateLane) || p.lanes.find((l) => l.lane === p.defaultLane) || p.lanes[0];
    const synergy = view.listMode === 'synergy';
    const name = champion.name;
    content = html`<${Card} title=${`Pairing von ${name}`}
      aside=${html`<span class="muted">${sourceLabel} · ${name} ${p.lane} · ab ${number(p.minGames)} Spielen</span>`}>
      <div class="pairing-controls">
        <${Segmented} label="Rolle des Mitspielers" value=${mate.lane} onChange=${(lane) => setView({ mateLane: lane })}
          options=${p.lanes.map((l) => ({ value: l.lane, label: l.label }))} />
        <${Segmented} label="Sichtweise" value=${synergy ? 'synergy' : 'duo'} onChange=${(listMode) => setView({ listMode })}
          options=${PAIRING_MODES} />
      </div>
      ${advancedTips ? html`<p class="muted small pairing-hint">${synergy
        ? `Wer ergänzt ${name} besser, als seine allgemeine Stärke erwarten lässt? Wert: Prozentpunkte über bzw. unter der Erwartung. Außerhalb von Botlane und Support nur ein Fingerzeig.`
        : `Mit wem gewinnt ${name} am häufigsten? Wert: geschätzte Winrate zusammen, die Stärke des Mitspielers zählt mit.`}</p>` : null}
      <div class="rankings">
        <${PairingList} synergy=${synergy} title=${synergy ? 'Passt am besten' : 'Gewinnt am häufigsten'}
          lines=${(synergy ? mate.synergyBest : mate.best) ?? []} data=${data} lane=${mate.label} />
        <${PairingList} synergy=${synergy} title=${synergy ? 'Passt am schlechtesten' : 'Gewinnt am seltensten'}
          lines=${(synergy ? mate.synergyWorst : mate.worst) ?? []} data=${data} lane=${mate.label} />
        <${PairingTable} name=${name} lines=${mate.all} data=${data} damping=${mate.damping} lane=${mate.label} view=${view} setView=${setView} />
      </div>
    <//>`;
  }
  return html`${NAME_COLUMN.render({ c: champion })}${content}`;
}
