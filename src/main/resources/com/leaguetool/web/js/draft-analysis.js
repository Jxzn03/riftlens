// Draft-Tab: Winrate-Anzeige und Draft-Analyse (Urteil, Lane-Verlauf, Matchups, Synergien, Team-Profil).
import { html, useState } from '/vendor/htm-preact.js';
import { percent, roleLabel, sortRows, useAdvancedTips, useStore, useViewState, store, useCached } from './core.js';
import { DELTA_TITLE, GamesCell, SHORT_DELTA, count, deltaTip, impact, impactText, ratingParts, roleOrder, signed, toneOf, MIN_PICKS_FOR_PROFILE, TEAM_SIZE } from './draft-base.js';
import { Button, Card, DeltaBar, Empty, Icon, Img, Segmented, SortColumnTh, Tag } from './ui.js';
import { LaneView, openLane } from './draft-lanes.js';
import { laneExtremes } from './lane-math.js';
import { guideUrl, opggConflict } from './lane-sources.js';
import { TeamScaling, scalingSummary } from './scaling.js';
import { Bars } from './lane-charts.js';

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

/** Ab diesem Einfluss (Prozentpunkte) entscheidet ein Matchup oder eine Synergie den Draft mit. */
const KEY_IMPACT = 1;
const LANE_TIP = 'Wer bis Minute 14 mit Gold und XP vorne liegt. Das sagt noch nicht, wer das Spiel gewinnt.';
const MATCHUP_TIP = 'Einfluss dieser Paarung auf den Sieg im ganzen Spiel, über die übliche Stärke beider Champions hinaus. Verglichen werden alle Paarungen, nicht nur die Lanes.';
const SYNERGY_TIP = 'Wie viel besser oder schlechter die beiden zusammen gewinnen, als ihre Einzelstärke erwarten lässt. Grün hilft deinem Team, Rot schadet ihm.';

const SCALING_TIP = 'Wessen Picks bei ausgeglichenem Spielstand wann stärker sind, nur nach der Stärke der Champions je Level. Die Spieldauer darüber zählt dagegen, wie oft die Champions Spiele dieser Länge gewinnen.';
const SIDES = { ally: 'Dein Team', enemy: 'Gegner', even: 'Ausgeglichen' };

/** Klappt den Abschnitt der Analyse auf und rollt zu den Einzelwerten. */
function jumpTo(section, selector) {
  store.set({ [section]: true });
  // Erst nach dem nächsten Zeichnen steht das Ziel im Dokument.
  setTimeout(() => document.querySelector(selector)?.scrollIntoView({ behavior: 'smooth', block: 'start' }), 60);
}

/** Name einer Zeile der Gesamteinschätzung; mit Ziel ein Sprung dorthin. */
const FactLabel = ({ label, jump, tip }) => html`<span class="muted small" data-tip=${tip}>${jump
  ? html`<button type="button" class="draft-key-link" onClick=${jump}>${label}</button>` : label}</span>`;

/** Ende der gemeinsamen Minutenachse; alles Spätere gehört zum letzten Abschnitt. */
const AXIS_END = 50;
const AXIS_TICKS = [0, 10, 20, 30, 40];

/** Zeile mit Zeitstrahl: wer wann vorne liegt, im Raster der übrigen Zeilen. Ohne Minuten zählen die Abschnitte. */
function PhaseTrack({ label, phases, tip, jump }) {
  const minutes = phases[0].minutes;
  const start = (p) => (minutes ? p.from : p.from - 1);
  const end = minutes ? AXIS_END : phases[phases.length - 1].to;
  return html`<div class="draft-key-fact"><${FactLabel} label=${label} jump=${jump} tip=${tip} />
    <span class="draft-track">${phases.map((p, i) => {
      const text = `${minuteRange(p).replace(/^./, (c) => c.toUpperCase())}: ${SIDES[p.side]}`;
      return html`<span key=${i} class=${`draft-track-part ${p.side}`} style=${{ flexGrow: (p.to ?? end) - start(p) }} data-tip=${text} aria-label=${text}><span>${SIDES[p.side]}</span></span>`;
    })}</span></div>`;
}

/** Minuten unter den Zeitstrahlen. */
const TrackAxis = () => html`<div class="draft-key-fact"><span></span><span class="draft-track-axis muted small">${AXIS_TICKS.map((minute) => html`
  <span key=${minute} style=${{ left: `${(minute / AXIS_END) * 100}%` }}>${minute ? minute : 'Minute 0'}</span>`)}</span></div>`;

/** Eine Zeile der Gesamteinschätzung. */
function KeyFact({ fact, tip }) {
  return html`<div class="draft-key-fact" data-tip=${tip}><${FactLabel} label=${fact.label} jump=${fact.jump} />
    <span class="draft-key-line">${fact.text}<span class="draft-key-colon">:</span><strong class=${fact.tone}>${fact.value}</strong></span></div>`;
}

/** Stärkste oder schwächste Lane. Widerspricht OP.GG, steht sie wie in ihrer Lane-Zeile als offen da. */
function LaneFact({ fact, scale, data, advancedTips }) {
  const { entry } = fact;
  const lane = entry.lanes.length === 1 ? entry.lanes[0] : null; // Das 2 gegen 2 der Botlane hat keine Einschätzung.
  const guide = useCached(lane ? guideUrl(lane) : null);
  const conflict = lane ? opggConflict(guide, entry.value, scale, lane, data) : null;
  const shown = conflict ? { ...fact, value: `Offen, ${fact.value}`, tone: '' } : fact;
  return html`<${KeyFact} fact=${shown} tip=${conflict?.text ?? (advancedTips ? fact.tip : undefined)} />`;
}

/**
 * Was den Draft entscheidet: stärkste und schwächste Lane, hilfreichstes und schädlichstes Matchup, auffälligste Synergie und
 * wer wann vorne liegt (nach Spieldauer und nach Scaling). Urteil, Winrate und Bausteine stehen immer oben zwischen den Teams und hier nicht noch einmal.
 */
function Assessment({ result, data }) {
  const advancedTips = useAdvancedTips();
  const { analysis, profiles } = result;
  const { best, worst } = laneExtremes(result.lanes);
  const matchups = [...analysis.matchups].sort((a, b) => b.rating - a.rating);
  const good = matchups[0];
  const poor = matchups[matchups.length - 1];
  const duo = [...analysis.allyDuos.map((d) => ({ ...d, sign: 1 })), ...analysis.enemyDuos.map((d) => ({ ...d, sign: -1 }))]
    .sort((a, b) => Math.abs(b.rating) - Math.abs(a.rating))[0];
  const enough = Math.min(profiles.ally.champions, profiles.enemy.champions) >= MIN_PICKS_FOR_PROFILE;
  const trend = enough ? lengthTrend(profiles) : null;
  const scaling = enough ? scalingSummary(result.scaling) : null;
  const leads = trend ? lengthPhases(trend, lengthStarts(profiles, trend.length)) : [];

  const champions = (list) => list.map((c, i) => html`${i ? html`<span class="muted">+</span>` : null}<${ChampionCell} key=${c} data=${data} champion=${c} size=${20} />`);
  const lane = (label, entry) => entry && { label, entry, tip: LANE_TIP, jump: () => jumpTo('draftLanesOpen', openLane(entry.lanes)), value: `vorne in ${percent(entry.chance, 0)}`, tone: entry.value > 0 ? 'good' : 'bad',
    text: html`${champions(entry.lanes.map((l) => l.ally))}<span class="muted">gegen</span>${champions(entry.lanes.map((l) => l.enemy))}` };
  const rated = (label, tip, rating, text) => ({ label, tip, value: `${impactText(rating)} Punkte`, tone: toneOf(impact(rating)), text });
  const matchup = (label, row) => row && { ...rated(label, MATCHUP_TIP, row.rating,
    html`${champions([row.first.champion])}<span class="muted">gegen</span>${champions([row.second.champion])}`),
    jump: () => jumpTo('draftOverviewOpen', '.jump-matchups') };
  const synergy = (row) => row && { ...rated(row.sign > 0 ? 'Auffällige Synergie (dein Team)' : 'Auffällige Synergie (Gegner)', SYNERGY_TIP,
    row.sign * row.rating, champions([row.first.champion, row.second.champion])),
    jump: () => jumpTo('draftDetailsOpen', row.sign > 0 ? '.jump-duos-ally' : '.jump-duos-enemy') };
  const facts = [
    lane('Stärkste Lane (bis Minute 14)', best),
    lane('Schwächste Lane (bis Minute 14)', worst),
    matchup('Hilft am meisten zum Sieg', good && impact(good.rating) >= KEY_IMPACT ? good : null),
    matchup('Schadet am meisten', poor && impact(poor.rating) <= -KEY_IMPACT ? poor : null),
    synergy(duo && Math.abs(impact(duo.rating)) >= KEY_IMPACT ? duo : null),
  ].filter(Boolean);
  return html`<${Card} cls="draft-assessment">
    ${facts.length || leads.length || scaling ? html`<div class="draft-key-facts">
      ${facts.map((f) => (f.entry
        ? html`<${LaneFact} key=${f.label} fact=${f} scale=${result.lanes.scale} data=${data} advancedTips=${advancedTips} />`
        : html`<${KeyFact} key=${f.label} fact=${f} tip=${advancedTips ? f.tip : undefined} />`))}
      ${leads.length ? html`<${PhaseTrack} label="Spieldauer" phases=${leads} jump=${() => jumpTo('draftOverviewOpen', '.jump-length')} />` : null}
      ${scaling ? html`<${PhaseTrack} label="Scaling" jump=${() => jumpTo('draftOverviewOpen', '.jump-scaling')} phases=${scaling.phases} tip=${advancedTips ? SCALING_TIP : undefined} />` : null}
      ${(leads[0] || scaling?.phases[0])?.minutes ? html`<${TrackAxis} />` : null}
    </div>` : html`<p class="muted small">Bisher sticht nichts heraus.</p>`}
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
    } else {
      phases.push({ side, from, to, minutes: Boolean(starts) });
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
 * über Neustarts erhalten (so alle Abschnitte der Analyse).
 */
function Section({ title, storeKey, defaultOpen = false, children }) {
  const open = useStore((s) => s[storeKey] ?? defaultOpen);
  return html`
    <button type="button" class="draft-divider" aria-expanded=${open} onClick=${() => store.set({ [storeKey]: !open })}>
      <${Icon} name="chevron" size=${16} /><span>${title}</span>
    </button>
    ${open ? children : null}`;
}

/**
 * @param ownRole eigene Rolle; ihre Lane steht im Lane-Verlauf oben
 * @param ready   ob die Analyse fertig geladen ist
 */
export function Analysis({ result, data, picks, ownRole, ready }) {
  const { analysis, profiles } = result;
  if (picks === 0) {
    return html`<${Empty} title="Noch kein Draft">Sobald Champions gewählt sind, erscheint hier die Einschätzung.<//>`;
  }
  const trend = lengthTrend(profiles);
  return html`<div class="draft-analysis">
    <${Section} title="Gesamteinschätzung" storeKey="draftAssessmentOpen" defaultOpen>
      <div class="draft-summary">
        <${Assessment} result=${result} data=${data} />
        <${Card} title="Schadensprofil">
          <div class="draft-damage-pies">
            <${DamagePie} label="Dein Team" team="ally" profile=${profiles.ally} data=${data} />
            <${DamagePie} label="Gegner" team="enemy" profile=${profiles.enemy} data=${data} />
          </div>
        <//>
      </div>
    <//>
    <${Section} title="Lane-Verlauf" storeKey="draftLanesOpen" defaultOpen>
      <${LaneView} result=${result} data=${data} ownRole=${ownRole} ready=${ready} />
    <//>
    <${Section} title="Matchups & Profil" storeKey="draftOverviewOpen" defaultOpen>
      <div class="draft-analysis-grid">
        <${MatchupCard} rows=${analysis.matchups} data=${data} />
        <${Card} title="Profil der Teams">
          ${trend || result.scaling.length ? null : html`<p class="muted small">Die Verläufe erscheinen, sobald auf beiden Seiten Champions stehen.</p>`}
          <div class="jump-length">${trend ? html`<${LengthChart} values=${trend} starts=${lengthStarts(profiles, trend.length)}
            shared=${result.scaling.length > (lengthStarts(profiles, trend.length)?.at(-1) ?? Infinity)} />` : null}</div>
          <div class="jump-scaling"><${TeamScaling} edge=${result.scaling} starts=${trend ? lengthStarts(profiles, trend.length) : null}
            shared=${Boolean(trend) && result.scaling.length > (lengthStarts(profiles, trend.length)?.at(-1) ?? Infinity)} /></div>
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
  return html`<span class="draft-cell-champion">${c ? html`<${Img} src=${c.icon} size=${size} />` : null}<span class="draft-cell-name">${c?.name || champion}</span></span>`;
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
 * deren Sicht. Eingeklappt steht je Champion nur die Summe seiner Matchups (das Lane-Matchup zeigt der
 * Lane-Verlauf). Gruppen von Top bis Support, nach „Δ“ sortiert auch nach ihrer Summe; sonst sortieren die Spalten
 * innerhalb. Tab und Sortierung bleiben gespeichert.
 */
/** Mindestens so viele Punkte braucht der volle Ausschlag, damit kleine Werte nicht groß aussehen. */
const FULL_MATCHUP_DELTA = 3;

function MatchupCard({ rows, data }) {
  const advancedTips = useAdvancedTips();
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
    .map((pick) => {
      const own = sorted.filter((row) => row[sideKey].champion === pick.champion);
      return { key: `${sideKey}-${pick.champion}`, pick, rows: own, total: own.reduce((sum, r) => sum + r.rating, 0) };
    });
  if (column.key === 'rating') {
    groups.sort((a, b) => (a.total - b.total) * view.dir);
  }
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
  // Ein Maßstab für alle Zeilen, auch zugeklappte, damit sich beim Aufklappen nichts verschiebt.
  const full = Math.max(FULL_MATCHUP_DELTA, ...groups.map((g) => Math.abs(impact(g.total))), ...shown.map((r) => Math.abs(impact(r.rating))));
  const delta = (rating) => html`<span class="delta-cell"><${DeltaBar} value=${impact(rating)} full=${full} tone=${toneOf(impact(rating))} /><span>${impactText(rating)}</span></span>`;
  const row = (r, groupKey) => {
    const lane = r.first.role === r.second.role;
    return html`<tr key=${`${groupKey}-${r[s.other].champion}`} class=${`draft-group-item ${lane ? 'lane' : ''}`}>
      <td><span class="draft-matchup-vs"><span class="muted small">vs</span>${pickCell(r[s.other])}${lane ? html`<${Tag} kind="soft">Lane<//>` : null}</span></td>
      <td>${percent(r.winRate)}</td><td class=${toneOf(impact(r.rating))}>${delta(r.rating)}</td><td class="muted">${count(r.games)}</td>
    </tr>`;
  };
  const group = (g) => {
    const open = expanded.has(g.key);
    return [html`<tr key=${g.key} class=${`draft-group-head ${s.team}`}>
      <td colspan="2">
        <button type="button" class="draft-group-toggle" aria-expanded=${open} onClick=${() => toggle(g.key)}>
          <${Icon} name="chevron" size=${16} />${pickCell(g.pick)}<span class="muted small">${g.rows.length} Matchups</span>
        </button>
      </td>
      <td class=${toneOf(impact(g.total))} data-tip=${advancedTips ? 'Summe aller Matchups dieses Champions: wie gut der Pick insgesamt ins andere Team passt' : undefined}><strong>${delta(g.total)}</strong></td><td></td>
    </tr>`, ...(open ? g.rows.map((r) => row(r, g.key)) : [])];
  };

  return html`<${Card} title="Matchups" cls="jump-matchups">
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
  return html`<${Card} title=${title} cls=${`draft-fill jump-duos-${enemy ? 'enemy' : 'ally'}`}>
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
function DamagePie({ label, team, profile, data }) {
  const advancedTips = useAdvancedTips();
  // Wer wie viel einer Schadensart beisteuert, größter Anteil zuerst.
  const tipFor = (type, name) => {
    const sum = (profile.members || []).reduce((total, m) => total + (m[type] || 0), 0);
    if (!advancedTips || !sum) {
      return undefined;
    }
    const rows = [...profile.members].sort((a, b) => b[type] - a[type])
      .map((m) => `${data.championByKey.get(m.champion)?.name ?? `#${m.champion}`} ${Math.round((m[type] / sum) * 100)} %`);
    return `${name} (${label})\n${rows.join('\n')}`;
  };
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
          stroke-dasharray=${`${length} ${100 - length}`} stroke-dashoffset=${offset} data-tip=${tipFor(s.type, s.name)} />`;
        offset -= length;
        return slice;
      }) : null}
    </svg>
    <div class="draft-pie-legend">
      <strong class=${`team-${team}`}>${label}</strong>
      ${shares.map((s) => html`<span key=${s.type} data-tip=${tipFor(s.type, s.name)}><i class=${`dmg-${s.type}`}></i><span class="muted small">${s.name}</span> ${text(s.share)}</span>`)}
    </div>
  </div>`;
}

/** Volle Säulenhöhe in Winrate-Punkten; größere Werte strecken den Maßstab. */
const FULL_LENGTH_LEAD = 2;

/**
 * Vorsprung je Champion (Winrate-Prozentpunkte) je Spieldauer-Abschnitt in Game-Minuten; Säulen nach oben für dein
 * Team, nach unten für den Gegner, grau unter der Schwelle des Zeitstrahls in der Gesamteinschätzung.
 */
function LengthChart({ values, starts, shared }) {
  const leads = values.map(impact);
  const full = Math.max(FULL_LENGTH_LEAD, ...leads.map(Math.abs));
  // Mit dem Scaling darunter steht die Minutenzeile nur dort.
  return html`<${Bars} title="Spieldauer" legend=${['Dein Team', 'Gegner', 'Ausgeglichen']}
    heads=${shared ? [] : [starts ? 'Minute' : 'Abschnitt']} note="Winrate-Punkte Vorsprung je Champion, nach der Minute, in der das Spiel endet"
    bars=${leads.map((lead, i) => {
      const even = Math.abs(lead) < LENGTH_LEAD_MIN;
      const label = minuteLabel(starts, i);
      return { key: i, size: Number(lead.toFixed(1)) / full, even, text: signed(lead), cells: [label],
        tip: `${starts ? 'Minute' : 'Abschnitt'} ${label}: ${even ? `ausgeglichen (${signed(lead)})` : `${lead > 0 ? 'dein Team' : 'der Gegner'} vorne (${Math.abs(lead).toFixed(1)} Punkte)`}` };
    })} />`;
}
