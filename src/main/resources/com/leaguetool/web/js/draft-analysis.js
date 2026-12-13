// Draft-Tab: Winrate-Anzeige und Draft-Analyse (Urteil, Matchups, Synergien, Team-Profil).
import { html, useState } from '/vendor/htm-preact.js';
import { percent, roleLabel, sortRows, useAdvancedTips, useStore, useViewState, store } from './core.js';
import { DELTA_TITLE, GamesCell, SHORT_DELTA, count, deltaTip, impact, impactText, ratingParts, roleOrder, signed, toneOf, MIN_PICKS_FOR_PROFILE, TEAM_SIZE } from './draft-base.js';
import { Button, Card, Empty, FavoriteMark, Icon, Img, Segmented, SortColumnTh, Tag } from './ui.js';
import { useFavorites } from './favorites.js';

function verdict(winRate) {
  if (winRate >= 0.58) {
    return { text: 'Deutlich im Vorteil', tone: 'good' };
  }
  if (winRate >= 0.53) {
    return { text: 'Leicht im Vorteil', tone: 'good' };
  }
  if (winRate > 0.47) {
    return { text: 'Ausgeglichen', tone: '' };
  }
  if (winRate > 0.42) {
    return { text: 'Leicht im Nachteil', tone: 'bad' };
  }
  return { text: 'Deutlich im Nachteil', tone: 'bad' };
}

/** Ob deine Mastery Points in dieser Siegchance stecken (nur mit eigenem Pick auf dem Brett). */
const hasMastery = (analysis) => Number.isFinite(analysis.masteryRating);

export function WinPanel({ analysis, picks, loading, completing }) {
  if (!analysis) {
    return html`<div class="draft-win"><p class="muted">${loading ? 'Lade …' : 'Keine Daten'}</p></div>`;
  }
  const allyShare = analysis.winRate * 100;
  const state = verdict(analysis.winRate);
  const shownParts = ratingParts(hasMastery(analysis));
  return html`<div class="draft-win">
    <div class="draft-win-numbers">
      <strong class="draft-win-value">${percent(analysis.winRate)}</strong>
      <span class="draft-win-label"><span class=${state.tone}>${state.text}</span>
        <small class="muted">${completing ? 'Analyse wird vervollständigt …' : picks === 2 * TEAM_SIZE ? 'Vollständiger Draft' : `Vorläufig: ${picks} von ${2 * TEAM_SIZE} Picks`}</small></span>
    </div>
    <div class="draft-win-bar" role="img" aria-label=${`Dein Team ${allyShare.toFixed(1)} Prozent, Gegner ${(100 - allyShare).toFixed(1)} Prozent`}>
      <span class="ally" style=${{ width: `${allyShare}%` }}></span>
      <span class="enemy" style=${{ width: `${100 - allyShare}%` }}></span>
    </div>
    <div class="draft-win-parts" style=${{ gridTemplateColumns: `repeat(${shownParts.length}, 1fr)` }}>
      ${shownParts.map((p) => html`<${Part} key=${p.field} label=${p.label} rating=${analysis[p.field]} question=${p.question} tip=${p.detail} />`)}
    </div>
  </div>`;
}

/** Die Frage steht immer im Tooltip, die genaue Berechnung nur mit „Show Advanced Tooltips“. */
function Part({ label, rating, question, tip }) {
  const advancedTips = useAdvancedTips();
  return html`<div class="draft-part" data-tip=${advancedTips ? `${question} ${tip}.` : question}>
    <span class="muted small">${label}</span><strong class=${toneOf(impact(rating))}>${impactText(rating)}</strong>
  </div>`;
}

/**
 * Kompakte Gesamteinschätzung: Urteil, Winrate und Einfluss je Bereich in einer Leiste, darunter wer ab welcher
 * Minute vorne liegt. Matchups und Synergien stehen in ihren eigenen Karten.
 */
function Assessment({ result, picks }) {
  const { analysis, profiles } = result;
  const state = verdict(analysis.winRate);
  const parts = ratingParts(hasMastery(analysis)).map((p) => ({ ...p, rating: analysis[p.field] }))
    .filter((p) => Math.abs(impact(p.rating)) >= 0.05)
    .sort((a, b) => Math.abs(b.rating) - Math.abs(a.rating));
  const trend = Math.min(profiles.ally.champions, profiles.enemy.champions) >= MIN_PICKS_FOR_PROFILE ? lengthTrend(profiles) : null;
  const leads = trend ? lengthPhases(trend, lengthStarts(profiles, trend.length)).filter((phase) => phase.side !== 'even') : [];
  const value = (rating) => html`<strong class=${`draft-key-value ${toneOf(impact(rating))}`}>${impactText(rating)}</strong>`;
  return html`<${Card} title="Gesamteinschätzung" cls="draft-assessment">
    <div class="draft-key-head">
      <span class=${`draft-key-verdict ${state.tone}`}>${state.text}</span>
      <strong class="draft-key-winrate">${percent(analysis.winRate)}</strong>
      ${picks < 2 * TEAM_SIZE ? html`<span class="muted small">vorläufig, ${picks} von ${2 * TEAM_SIZE} Picks</span>` : null}
      ${parts.length ? html`<span class="draft-key-facts">${parts.map((p) => html`<span key=${p.field} data-tip=${p.question}><span class="muted small">${p.label}</span> ${value(p.rating)}</span>`)}</span>` : null}
    </div>
    ${leads.length ? html`<div class="draft-key-length"><span class="muted small">Spieldauer</span>
      ${leads.map((phase, i) => html`<span key=${i} class=${`draft-key-phase ${phase.side}`}>${minuteRange(phase).replace(/^./, (c) => c.toUpperCase())}: <strong>${phase.side === 'ally' ? 'Dein Team' : 'Gegner'}</strong></span>`)}
    </div>` : null}
  <//>`;
}

function lengthTrend({ ally, enemy }) {
  const size = Math.max(ally.ratingByLength.length, enemy.ratingByLength.length);
  if (size === 0 || ally.champions === 0 || enemy.champions === 0) {
    return null;
  }
  return Array.from({ length: size }, (_, i) => (ally.ratingByLength[i] || 0) - (enemy.ratingByLength[i] || 0));
}

/** Startminute je Spieldauer-Abschnitt vom Backend; `null`, wenn die Einteilung unbekannt ist. */
function lengthStarts({ ally, enemy }, size) {
  const starts = ally.lengthStartMinutes || enemy.lengthStartMinutes;
  return starts && starts.length === size ? starts : null;
}

/** Ab diesem Vorsprung (Winrate-Prozentpunkte) gilt ein Abschnitt nicht mehr als ausgeglichen. */
const LENGTH_LEAD_MIN = 0.2;

/**
 * Fasst aufeinanderfolgende Abschnitte mit demselben vorne liegenden Team zusammen. `from`/`to` sind Game-Minuten
 * (`to` = null: offenes Ende); ohne bekannte Minuten die Abschnittsnummern.
 */
function lengthPhases(values, starts) {
  const phases = [];
  values.forEach((value, i) => {
    const lead = impact(value);
    const side = lead >= LENGTH_LEAD_MIN ? 'ally' : lead <= -LENGTH_LEAD_MIN ? 'enemy' : 'even';
    const from = starts ? starts[i] : i + 1;
    const to = starts ? (i + 1 < starts.length ? starts[i + 1] : null) : i + 1;
    const last = phases[phases.length - 1];
    if (last && last.side === side) {
      last.to = to;
      last.peak = Math.abs(lead) > Math.abs(last.peak) ? lead : last.peak;
    } else {
      phases.push({ side, from, to, peak: lead, minutes: Boolean(starts) });
    }
  });
  return phases;
}

function minuteRange({ from, to, minutes }) {
  if (!minutes) {
    return from === to ? `Abschnitt ${from}` : `Abschnitt ${from}–${to}`;
  }
  if (to == null) {
    return from === 0 ? 'über die ganze Spieldauer' : `ab Minute ${from}`;
  }
  return from === 0 ? `bis Minute ${to}` : `Minute ${from}–${to}`;
}

/** Kurze Achsenbeschriftung eines Abschnitts in Game-Minuten. */
function minuteLabel(starts, i) {
  if (!starts) {
    return String(i + 1);
  }
  if (i === 0) {
    return `<${starts[1] ?? ''}`;
  }
  return i + 1 < starts.length ? `${starts[i]}–${starts[i + 1]}` : `${starts[i]}+`;
}

/**
 * Klappbarer Abschnitt der Analyse mit beschrifteter Trennlinie. Startet nach `defaultOpen`; der Stand liegt in
 * `store[storeKey]` und gilt auch beim Wechsel zwischen Tabs. Steht der Schlüssel in PERSISTED (`core.js`), bleibt er
 * über Neustarts erhalten (so `draftDetailsOpen` und `draftOverviewOpen`).
 */
function Section({ title, storeKey, defaultOpen = false, children }) {
  const open = useStore((s) => s[storeKey] ?? defaultOpen);
  return html`
    <button type="button" class="draft-divider" aria-expanded=${open} onClick=${() => store.set({ [storeKey]: !open })}>
      <${Icon} name="chevron" size=${16} /><span>${title}</span>
    </button>
    ${open ? children : null}`;
}

export function Analysis({ result, data, picks }) {
  const { analysis, profiles } = result;
  if (picks === 0) {
    return html`<${Empty} title="Noch kein Draft">Sobald Champions gewählt sind, erscheint hier die Einschätzung.<//>`;
  }
  const trend = lengthTrend(profiles);
  return html`<div class="draft-analysis">
    <${Assessment} result=${result} picks=${picks} />
    <${Section} title="Matchups & Profil" storeKey="draftOverviewOpen" defaultOpen>
      <div class="draft-analysis-grid">
        <${MatchupCard} rows=${analysis.matchups} data=${data} />
        <${Card} title="Profil der Teams">
          <div class="draft-damage-pies">
            <${DamagePie} label="Dein Team" team="ally" profile=${profiles.ally} />
            <${DamagePie} label="Gegner" team="enemy" profile=${profiles.enemy} />
          </div>
          ${trend ? html`<${LengthChart} values=${trend} starts=${lengthStarts(profiles, trend.length)} />` : null}
        <//>
      </div>
    <//>
    <${Section} title="Champions & Synergien" storeKey="draftDetailsOpen">
      <div class="draft-analysis-grid three">
        <${Card} title="Champions" cls="draft-fill">
          <${ChampionTable} label="Dein Team" rows=${analysis.allyChampions} data=${data} sign=${1} />
          <${ChampionTable} label="Gegner" rows=${analysis.enemyChampions} data=${data} sign=${-1} />
        <//>
        <${PairCard} title="Synergien deines Teams" rows=${analysis.allyDuos} data=${data} />
        <${PairCard} title="Synergien des Gegners" rows=${analysis.enemyDuos} data=${data} enemy />
      </div>
    <//>
  </div>`;
}

/**
 * Champions eines Teams nach Rolle (Top bis Support). „Δ Team-WR“ ist die Stärke gegenüber dem Rang-Durchschnitt aus Sicht deines Teams: bei
 * Gegnern mit umgekehrtem Vorzeichen (`sign` = −1), ein starker Gegner ist also rot. Beide Spalten zusammen ergeben
 * den Wert „Champions“ oben.
 */
function ChampionTable({ label, rows, data, sign }) {
  if (rows.length === 0) {
    return html`<p class="muted small">${label}: keine Werte</p>`;
  }
  // Festes Spaltenlayout (Nutzerwunsch): keine Scrollleiste, keine Umbrüche; lange Namen enden mit „…“.
  return html`<table class="data draft-table draft-fit">
    <colgroup><col /><col style="width: 60px" /><col style="width: 54px" /><col style="width: 48px" /><col style="width: 42px" /></colgroup>
    <thead><tr><th class=${sign > 0 ? 'team-ally' : 'team-enemy'}>${label}</th><th>Rolle</th><th>WR</th><th data-tip=${deltaTip('champion')}>${SHORT_DELTA}</th><th>Spiele</th></tr></thead>
    <tbody>${[...rows].sort((a, b) => roleOrder(a.role) - roleOrder(b.role)).map((row) => {
      const rating = sign * row.rating;
      return html`<tr key=${row.champion}>
        <td><${ChampionCell} data=${data} champion=${row.champion} /></td><td>${roleLabel(row.role)}</td>
        <td>${percent(row.winRate)}</td><td class=${toneOf(impact(rating))}>${impactText(rating)}</td><${GamesCell} games=${row.games} />
      </tr>`;
    })}</tbody>
  </table>`;
}

function ChampionCell({ data, champion, size = 24 }) {
  const c = data.championByKey.get(champion);
  const favorite = useFavorites().has(champion);
  return html`<span class="draft-cell-champion">${c ? html`<${Img} src=${c.icon} size=${size} />` : null}<span class="draft-cell-name">${c?.name || champion}</span>${favorite ? html`<${FavoriteMark} size=${12} />` : null}</span>`;
}

/** Sortierbare Spalten der Matchups; `value` bekommt die Zeile und die Seite des Gegenübers. */
const MATCHUP_COLUMNS = [
  { key: 'role', title: 'Gegenüber', firstDir: 1, value: (row, other) => roleOrder(row[other].role) },
  { key: 'winRate', title: 'WR', value: (row) => row.winRate },
  { key: 'rating', title: DELTA_TITLE, value: (row) => row.rating },
  { key: 'games', title: 'Spiele', value: (row) => row.games },
];

/**
 * Die beiden Tabs der Matchup-Karte. Der Gegner-Tab zeigt dieselben Paarungen aus Sicht des Gegners: Winrate als
 * 1 − WR, Wert mit umgekehrtem Vorzeichen.
 */
const MATCHUP_SIDES = {
  first: { other: 'second', team: 'ally', label: 'Dein Team', delta: DELTA_TITLE, sign: 1 },
  second: { other: 'first', team: 'enemy', label: 'Gegner', delta: 'Δ Gegner-WR', sign: -1 },
};

const matchupTip = (sign) => (sign > 0 ? deltaTip('matchup')
  : 'Wie der Gegner-Champion gegen deinen abschneidet, über die übliche Stärke beider hinaus. Angabe als Änderung der '
    + 'erwarteten Winrate des Gegners in Prozentpunkten: Grün hilft dem Gegner, Rot schadet ihm. Gegenstück zum Tab „Dein Team“.');

const MATCHUP_DEFAULTS = { side: 'first', sort: 'role', dir: 1 };

/**
 * Alle Matchups in zwei Tabs: „Dein Team“ gruppiert nach deinen Champions, „Gegner“ nach den Gegner-Champions aus
 * deren Sicht. Gruppen von Top bis Support, anfangs eingeklappt mit sichtbarem Lane-Matchup; die Spalten sortieren
 * innerhalb der Gruppen. Tab und Sortierung bleiben gespeichert.
 */
function MatchupCard({ rows, data }) {
  const [view, setView] = useViewState('draft-matchups', MATCHUP_DEFAULTS);
  const [expanded, setExpanded] = useState(() => new Set());
  const sideKey = view.side === 'second' ? 'second' : 'first';
  const s = MATCHUP_SIDES[sideKey];
  const column = MATCHUP_COLUMNS.find((c) => c.key === view.sort) || MATCHUP_COLUMNS[0];
  const shown = rows.map((row) => (s.sign > 0 ? row
    : { ...row, rating: -row.rating, winRate: row.winRate === null || row.winRate === undefined ? row.winRate : 1 - row.winRate }));
  const sorted = [...shown].sort((a, b) => {
    const result = (column.value(a, s.other) ?? 0) - (column.value(b, s.other) ?? 0);
    return result * view.dir || roleOrder(a[s.other].role) - roleOrder(b[s.other].role);
  });
  const groups = [...new Map(shown.map((row) => [row[sideKey].champion, row[sideKey]])).values()]
    .sort((a, b) => roleOrder(a.role) - roleOrder(b.role))
    .map((pick) => ({ key: `${sideKey}-${pick.champion}`, pick, rows: sorted.filter((row) => row[sideKey].champion === pick.champion) }));
  const keys = groups.map((g) => g.key);
  const allOpen = keys.length > 0 && keys.every((key) => expanded.has(key));
  const toggle = (key) => setExpanded((previous) => {
    const next = new Set(previous);
    next.has(key) ? next.delete(key) : next.add(key);
    return next;
  });

  const headCell = (c) => {
    const delta = c.key === 'rating';
    return html`<${SortColumnTh} key=${c.key} sort=${{ key: column.key, dir: view.dir }} colKey=${c.key}
      title=${delta ? s.delta : c.title} tip=${delta ? matchupTip(s.sign) : undefined} firstDir=${c.firstDir || -1}
      initial=${{ key: MATCHUP_DEFAULTS.sort, dir: MATCHUP_DEFAULTS.dir }}
      onSort=${({ key, dir }) => setView({ sort: key, dir })} />`;
  };
  const pickCell = (pick) => html`<span class="draft-matchup-pick"><${ChampionCell} data=${data} champion=${pick.champion} />
    <span class="muted small">${roleLabel(pick.role)}</span></span>`;
  const row = (r, groupKey) => {
    const lane = r.first.role === r.second.role;
    return html`<tr key=${`${groupKey}-${r[s.other].champion}`} class=${`draft-group-item ${lane ? 'lane' : ''}`}>
      <td><span class="draft-matchup-vs"><span class="muted small">vs</span>${pickCell(r[s.other])}${lane ? html`<${Tag} kind="soft">Lane<//>` : null}</span></td>
      <td>${percent(r.winRate)}</td><td class=${toneOf(impact(r.rating))}>${impactText(r.rating)}</td><td class="muted">${count(r.games)}</td>
    </tr>`;
  };
  const group = (g) => {
    const open = expanded.has(g.key);
    // Die Summe aller Matchups des Picks nur aufgeklappt, eingeklappt stünde sie neben dem einzelnen Lane-Matchup.
    const total = g.rows.reduce((sum, r) => sum + r.rating, 0);
    // Eingeklappt bleibt das direkte Lane-Matchup sichtbar.
    const visible = open ? g.rows : g.rows.filter((r) => r.first.role === r.second.role);
    return [html`<tr key=${g.key} class=${`draft-group-head ${s.team}`}>
      <td colspan="2">
        <button type="button" class="draft-group-toggle" aria-expanded=${open} onClick=${() => toggle(g.key)}>
          <${Icon} name="chevron" size=${16} />${pickCell(g.pick)}<span class="muted small">${g.rows.length} Matchups</span>
        </button>
      </td>
      ${open ? html`<td class=${toneOf(impact(total))}><strong>${impactText(total)}</strong></td>` : html`<td></td>`}<td></td>
    </tr>`, ...visible.map((r) => row(r, g.key))];
  };

  return html`<${Card} title="Matchups">
    ${rows.length === 0 ? html`<p class="muted small">Noch keine Paarungen.</p>` : html`
      <div class="draft-matchup-tools">
        <${Segmented} label="Matchups von" value=${sideKey} onChange=${(side) => setView({ side })}
          options=${[{ value: 'first', label: 'Dein Team' }, { value: 'second', label: 'Gegner' }]} />
        <${Button} kind="ghost" onClick=${() => setExpanded(allOpen ? new Set() : new Set(keys))}>${allOpen ? 'Alle zuklappen' : 'Alle aufklappen'}<//>
      </div>
      <div class="grid-scroll"><table class=${`data draft-table draft-matchups ${s.team}`}>
        <thead><tr>${MATCHUP_COLUMNS.map(headCell)}</tr></thead>
        <tbody>${groups.flatMap(group)}</tbody>
      </table></div>`}
  <//>`;
}

/** So viele Paarungen je Team zeigt die eingeklappte Karte, die übrigen über „weitere anzeigen“. */
const MAX_DUOS = 8;

/** Sortierbare Spalten der Synergie-Karten; Klick auf den Kopf sortiert, Zahlen zuerst absteigend. */
const PAIR_COLUMNS = [
  { key: 'winRate', title: 'WR', value: (row) => row.winRate },
  { key: 'rating', title: DELTA_TITLE, value: (row) => row.rating },
  { key: 'games', title: 'Spiele', value: (row) => row.games },
];

const PAIR_DEFAULTS = { sort: 'rating', dir: -1 };

const ENEMY_DUO_TIP = 'Synergie: wie viel besser die beiden Gegner-Champions zusammen gewinnen, als ihre Einzelstärke erwarten '
  + 'lässt. Angabe aus Sicht des Gegners als Änderung seiner erwarteten Winrate in Prozentpunkten: Grün = starke Synergie '
  + 'beim Gegner, die dir schadet.';

/**
 * Duos eines Teams mit Winrate und Synergie-Wert, jeweils aus Sicht dieses Teams: beim Gegner „Δ Gegner-WR“, eine
 * starke Synergie ist dort also grün und positiv (wie im Gegner-Tab der Matchups). Sortierbar (Standard: stärkste
 * Synergie zuerst, Stand je Team bis zum Neustart); gezeigt werden nur die ersten {@link MAX_DUOS} der Sortierung, aufsteigend
 * nach Δ also die schwächsten.
 */
function PairCard({ title, rows, data, enemy = false }) {
  const [view, setView] = useViewState(enemy ? 'draft-duos-enemy' : 'draft-duos-ally', PAIR_DEFAULTS);
  const sort = { key: view.sort, dir: view.dir };
  // Nur die Top {@link MAX_DUOS} der Sortierung, ohne Aufklappen (Nutzerwunsch).
  const shown = sortRows(rows, PAIR_COLUMNS, sort).slice(0, MAX_DUOS);
  const name = (key) => data.championByKey.get(key)?.name || `Champion ${key}`;
  // Tooltip der Paarung nur bei „Show Advanced Tooltips“ (Nutzerwunsch).
  const advancedTips = useAdvancedTips();
  const headCell = (c) => {
    const delta = c.key === 'rating';
    return html`<${SortColumnTh} key=${c.key} sort=${sort} colKey=${c.key} title=${delta ? SHORT_DELTA : c.title}
      tip=${delta ? (enemy ? ENEMY_DUO_TIP : deltaTip('duo')) : undefined} initial=${{ key: PAIR_DEFAULTS.sort, dir: PAIR_DEFAULTS.dir }}
      onSort=${({ key, dir }) => setView({ sort: key, dir })} />`;
  };
  // Festes Spaltenlayout ohne Scrollleiste; die Paarung steht untereinander (Namen ungekürzt), die Tabelle füllt die Karte.
  return html`<${Card} title=${title} cls="draft-fill">
    ${rows.length === 0 ? html`<p class="muted small">Noch keine Paarungen.</p>` : html`<table class="data draft-table draft-pairs draft-fit">
      <colgroup><col /><col style="width: 54px" /><col style="width: 62px" /><col style="width: 50px" /></colgroup>
      <thead><tr><th>Paarung</th>${PAIR_COLUMNS.map(headCell)}</tr></thead>
      <tbody>${shown.map((row) => html`<tr key=${`${row.first.champion}-${row.second.champion}`}>
        <td data-tip=${advancedTips ? `${name(row.first.champion)} + ${name(row.second.champion)}` : undefined}><span class="draft-pair"><${ChampionCell} data=${data} champion=${row.first.champion} size=${20} /><span class="muted">+</span><${ChampionCell} data=${data} champion=${row.second.champion} size=${20} /></span></td>
        <td>${percent(row.winRate)}</td><td class=${toneOf(impact(row.rating))}>${impactText(row.rating)}</td><${GamesCell} games=${row.games} />
      </tr>`)}</tbody>
    </table>`}
  <//>`;
}

const DAMAGE_TYPES = [['physical', 'Physisch'], ['magic', 'Magisch'], ['true', 'True']];

/** Schadensaufteilung eines Teams als Ring: Physisch rot, Magisch blau, True grau. */
function DamagePie({ label, team, profile }) {
  const total = DAMAGE_TYPES.reduce((sum, [type]) => sum + (profile[type] || 0), 0);
  const shares = DAMAGE_TYPES.map(([type, name]) => ({ type, name, share: total > 0 ? (profile[type] || 0) / total : 0 }));
  const text = (share) => (total > 0 ? `${Math.round(share * 100)} %` : '–');
  // Umfang 100: Anteile in Prozent sind direkt die Strichlängen. Start oben (Versatz 25), im Uhrzeigersinn.
  let offset = 25;
  return html`<div class="draft-pie">
    <svg viewBox="0 0 42 42" class="draft-pie-chart" role="img"
      aria-label=${`${label}: ${shares.map((s) => `${s.name} ${text(s.share)}`).join(', ')}`}>
      <circle class="draft-pie-track" cx="21" cy="21" r="15.915" />
      ${total > 0 ? shares.filter((s) => s.share > 0).map((s) => {
        const length = s.share * 100;
        const slice = html`<circle key=${s.type} class=${`draft-pie-slice dmg-${s.type}`} cx="21" cy="21" r="15.915"
          stroke-dasharray=${`${length} ${100 - length}`} stroke-dashoffset=${offset}><title>${s.name}: ${text(s.share)}</title></circle>`;
        offset -= length;
        return slice;
      }) : null}
    </svg>
    <div class="draft-pie-legend">
      <strong class=${`team-${team}`}>${label}</strong>
      ${shares.map((s) => html`<span key=${s.type}><i class=${`dmg-${s.type}`}></i><span class="muted small">${s.name}</span> ${text(s.share)}</span>`)}
    </div>
  </div>`;
}

/**
 * Vorsprung je Champion (Winrate-Prozentpunkte) je Spieldauer-Abschnitt in Game-Minuten; Säulen nach oben für dein
 * Team, nach unten für den Gegner. Darunter, ab welcher Minute welches Team vorne liegt.
 */
function LengthChart({ values, starts }) {
  const peak = Math.max(10, ...values.map((v) => Math.abs(v)));
  const phases = lengthPhases(values, starts);
  const sideText = { ally: 'Dein Team vorne', enemy: 'Gegner vorne', even: 'ausgeglichen' };
  const where = (i) => (starts ? `${minuteLabel(starts, i)} Min.` : `Abschnitt ${i + 1} von ${values.length}`);
  return html`<div class="draft-length">
    <div class="draft-length-head">
      <h4>Vorsprung je Champion nach Spielminute</h4>
      <span class="draft-length-legend ally"><i></i>Dein Team ▲</span>
      <span class="draft-length-legend enemy"><i></i>Gegner ▼</span>
    </div>
    <div class="draft-length-plot" role="img" aria-label=${`Vorsprung je Spieldauer in Punkten: ${values.map((v, i) => `${where(i)} ${signed(impact(v))}`).join(', ')}`}>
      ${values.map((value, i) => {
        const height = (Math.abs(value) / peak) * 50;
        const tip = `${where(i)}: ${signed(impact(value))} Punkte ${value >= 0 ? 'für dein Team' : 'für den Gegner'}`;
        return html`<div key=${i} class="draft-length-column" data-tip=${tip}>
          <span class=${value >= 0 ? 'ally' : 'enemy'} style=${{ height: `${height}%` }}></span>
        </div>`;
      })}
    </div>
    <div class="draft-length-ticks muted small">${values.map((_, i) => html`<span key=${i}>${minuteLabel(starts, i)}</span>`)}</div>
    <div class="draft-length-axis muted small"><span>${starts ? 'Spielminute' : 'kurze Spiele'}</span><span>${starts ? '' : 'lange Spiele'}</span></div>
    <ul class="draft-length-phases">
      ${phases.map((phase, i) => html`<li key=${i} class=${phase.side}>
        <span class="draft-length-range">${minuteRange(phase).replace(/^./, (c) => c.toUpperCase())}</span>
        <span>${sideText[phase.side]}${phase.side === 'even' ? '' : html` <span class="muted small">(bis ${signed(Math.abs(phase.peak))} Punkte)</span>`}</span>
      </li>`)}
    </ul>
  </div>`;
}
