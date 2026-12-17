// Timeline eines Matches: Verlaufskurven (Wertung, Gold, Erfahrung, CS, Gold-Differenz) als eigenes SVG.
// Ereignisliste und Karte liegen in summoner-events.js.
import { html, useEffect, useRef, useState } from '/vendor/htm-preact.js';
import { useFetch, number } from './core.js';
import { Segmented, Spinner, Switch } from './ui.js';
import {
  ChampionIcon, ChampionTiles, championName, playersOf, teamTitle, sideColor, seriesColor, selfSlot, duration, shortNumber, decimal,
} from './summoner-match-base.js';
import { MatchEvents } from './summoner-events.js';

export const timelineUrl = (id) => `/api/summoner/match/${encodeURIComponent(id)}/timeline`;

/** Hinweis, solange die Timeline lädt oder fehlt (404 keine Timeline, 412 ohne Key). */
export function TimelineStatus({ error }) {
  return error ? html`<p class="muted match-unavailable">${error.message || 'Timeline nicht verfügbar.'}</p>`
    : html`<div class="loading match-unavailable"><${Spinner} small /> <span>Lade Timeline …</span></div>`;
}

const CHARTS = [
  { value: 'score', label: 'Wertung' },
  { value: 'gold', label: 'Gold' },
  { value: 'xp', label: 'Erfahrung' },
  { value: 'cs', label: 'CS' },
  { value: 'diff', label: 'Gold-Differenz' },
  { value: 'events', label: 'Ereignisse' },
];
const AXIS_TITLES = { score: 'Wertung', gold: 'Gold', xp: 'Erfahrung', cs: 'CS' };

export function TimelineTab({ id, match, data, view, setView }) {
  const { data: timeline, error } = useFetch(timelineUrl(id));
  const [selected, setSelected] = useState(() => [selfSlot(match)]);
  if (!timeline) {
    return html`<${TimelineStatus} error=${error} />`;
  }
  const twoTeams = !match.arena && match.teams.length === 2;
  const scored = Object.keys(timeline.scores || {}).length > 0;
  const options = CHARTS.filter((c) => (c.value !== 'score' || scored) && (c.value !== 'diff' || twoTeams));
  const chart = options.some((c) => c.value === view.chart) ? view.chart : scored ? 'score' : 'gold';
  const toggle = (slot) => setSelected(selected.includes(slot) ? selected.filter((s) => s !== slot) : [...selected, slot]);

  return html`<div class="match-timeline">
    <div class="match-subtabs"><${Segmented} label="Verlauf" value=${chart} options=${options} onChange=${(value) => setView({ chart: value })} /></div>
    ${chart === 'events' ? html`<${MatchEvents} match=${match} data=${data} timeline=${timeline} view=${view} setView=${setView} />`
      : chart === 'diff' ? html`<${GoldDiff} match=${match} data=${data} timeline=${timeline} />`
      : html`<${PlayerCurves} kind=${chart} match=${match} data=${data} timeline=${timeline} selected=${selected} onToggle=${toggle}
        average=${view.teamAverage !== false} onAverage=${(teamAverage) => setView({ teamAverage })} />`}
  </div>`;
}

/** Je gewähltem Champion eine Kurve; bei der Wertung dazu gestrichelt der Schnitt seines Teams. */
function PlayerCurves({ kind, match, data, timeline, selected, onToggle, average, onAverage }) {
  const players = playersOf(match);
  const valuesOf = (slot) => (kind === 'score' ? timeline.scores[slot] : timeline.players.find((p) => p.slot === slot)?.[kind]);
  const series = players.filter((p) => selected.includes(p.slot) && valuesOf(p.slot))
    .map((p) => ({ key: p.slot, label: championName(data, p), color: seriesColor(p.slot), values: valuesOf(p.slot), player: p }));
  const averages = kind === 'score' && !match.arena;
  if (averages && average) {
    match.teams.filter((team) => team.players.some((p) => selected.includes(p.slot))).forEach((team) => {
      const rows = team.players.map((p) => timeline.scores[p.slot]).filter(Boolean);
      if (rows.length) {
        series.push({
          key: `team-${team.side}`, label: `Schnitt ${teamTitle(match, team)}`, color: sideColor(team.side), dashed: true,
          values: timeline.times.map((_, i) => rows.reduce((sum, row) => sum + (row[i] ?? 0), 0) / rows.length),
        });
      }
    });
  }
  const format = kind === 'score' ? decimal : (v) => number(Math.round(v));
  // Bei der Wertung steht wie bei op.gg der Endstand unter jedem Champion.
  const finalScore = (p) => {
    const last = timeline.scores[p.slot]?.at(-1);
    return last === undefined ? null : decimal(last);
  };
  return html`<${ChampionTiles} match=${match} data=${data} selected=${selected} onToggle=${onToggle} color=${(p) => seriesColor(p.slot)}
      value=${kind === 'score' ? finalScore : undefined} label="Champions im Diagramm" />
    ${averages ? html`<${Switch} checked=${average} onChange=${onAverage}>Team-Schnitt anzeigen<//>` : null}
    ${series.length === 0 ? html`<p class="muted match-unavailable">${selected.length ? 'Keine Wertung: laut Riot AFK.' : 'Wähle oben einen Champion.'}</p>` : html`<${LineChart} label=${AXIS_TITLES[kind]}
      times=${timeline.times} series=${series} format=${format} axis=${kind === 'score' ? String : shortNumber} data=${data}
      domain=${kind === 'score' ? [0, 10] : null} />`}`;
}

const LANES = [['TOP', 'Top'], ['JUNGLE', 'Jungle'], ['MIDDLE', 'Mid'], ['BOTTOM', 'ADC'], ['UTILITY', 'Support']];

/** Gold beider Teams gegeneinander und je Lane die Differenzen bei Minute 15. */
function GoldDiff({ match, data, timeline }) {
  const [blue, red] = match.teams;
  const bySlot = new Map(timeline.players.map((p) => [p.slot, p]));
  const sum = (team, i) => team.players.reduce((total, p) => total + (bySlot.get(p.slot)?.gold[i] || 0), 0);
  const values = timeline.times.map((_, i) => sum(blue, i) - sum(red, i));
  const signed = (v) => `${v > 0 ? '+' : ''}${number(Math.round(v))}`;
  // Messpunkt bei Minute 15 (Riots Zeiten liegen wenige Sekunden darüber); kürzere Spiele: der letzte Stand.
  const last = timeline.times.length - 1;
  const short = timeline.times[last] < 900;
  const at = short ? last : timeline.times.reduce((found, t, i) => (t <= 930 ? i : found), 0);
  const lanes = LANES.map(([position, label]) => ({
    label, left: blue.players.find((p) => p.position === position), right: red.players.find((p) => p.position === position),
  })).filter((lane) => lane.left && lane.right);
  const diff = (lane, field) => {
    const a = bySlot.get(lane.left.slot)?.[field][at];
    const b = bySlot.get(lane.right.slot)?.[field][at];
    if (a === undefined || b === undefined) {
      return '–';
    }
    return html`<strong style=${{ color: a === b ? 'var(--text-2)' : sideColor(a > b ? 'blue' : 'red') }}>${signed(a - b)}</strong>`;
  };
  return html`<div class="match-legend">
      <span><span class="match-dot" style=${{ background: sideColor('blue') }}></span>Über null: ${teamTitle(match, blue)} führt</span>
      <span><span class="match-dot" style=${{ background: sideColor('red') }}></span>Unter null: ${teamTitle(match, red)} führt</span>
    </div>
    <${LineChart} label="Gold-Differenz" times=${timeline.times} format=${signed} axis=${(v) => `${v > 0 ? '+' : ''}${shortAxis(v)}`} area=${true}
      series=${[{ key: 'diff', label: 'Blau minus Rot', color: 'var(--text)', values }]} data=${data} />
    ${lanes.length ? html`<table class="data match-lanes">
      <thead><tr><th>Lane</th><th>${teamTitle(match, blue)}</th><th>Gold</th><th>XP</th><th>CS</th><th>${teamTitle(match, red)}</th></tr></thead>
      <tbody>${lanes.map((lane) => html`<tr key=${lane.label}>
        <td>${lane.label}</td>
        <td><span class="match-lane-champ"><${ChampionIcon} data=${data} player=${lane.left} size=${22} tip=${null} /><span>${championName(data, lane.left)}</span></span></td>
        <td>${diff(lane, 'gold')}</td><td>${diff(lane, 'xp')}</td><td>${diff(lane, 'cs')}</td>
        <td><span class="match-lane-champ"><${ChampionIcon} data=${data} player=${lane.right} size=${22} tip=${null} /><span>${championName(data, lane.right)}</span></span></td>
      </tr>`)}</tbody>
    </table>
    <p class="muted small">${short ? `Spiel kürzer als 15 Minuten: letzter Stand (${duration(timeline.times[last])}).` : 'Stand bei Minute 15.'}
      ${' '}Plus heißt Vorsprung für das blaue Team.</p>` : null}`;
}

const shortAxis = (v) => (v < 0 ? `-${shortNumber(-v)}` : shortNumber(v));

/** Runde Schrittweite für etwa fünf Linien. */
function niceStep(range) {
  const raw = range / 5;
  const power = 10 ** Math.floor(Math.log10(raw || 1));
  return [1, 2, 2.5, 5, 10].map((f) => f * power).find((step) => step >= raw) || 10 * power;
}

const HEIGHT = 250;
const PAD = { left: 46, right: 12, top: 10, bottom: 22 };
let clipCounter = 0;

/**
 * Liniendiagramm über die Spielzeit. Beim Überfahren (oder mit den Pfeiltasten) stehen die Werte des Messpunkts in
 * einem Kasten neben der Linie und in der Legende darunter, sonst zeigt die Legende das Spielende. `area` füllt die
 * Fläche zur Nulllinie in den Seitenfarben.
 */
function LineChart({ label, times, series, format, axis, domain, area = false, data }) {
  const box = useRef();
  const [width, setWidth] = useState(640);
  const [hover, setHover] = useState(null);
  const [clip] = useState(() => ++clipCounter);
  useEffect(() => {
    const observer = new ResizeObserver(() => box.current && setWidth(Math.max(240, box.current.clientWidth)));
    observer.observe(box.current);
    return () => observer.disconnect();
  }, []);

  const all = series.flatMap((s) => s.values).filter((v) => Number.isFinite(v));
  let low = domain ? domain[0] : Math.min(0, ...all);
  let high = domain ? domain[1] : Math.max(area ? 0 : 1, ...all);
  const step = domain ? 2 : niceStep(high - low || 1);
  if (!domain) {
    low = Math.floor(low / step) * step;
    high = Math.ceil(high / step) * step || step;
  }
  const end = times[times.length - 1] || 1;
  const plotWidth = width - PAD.left - PAD.right;
  const plotHeight = HEIGHT - PAD.top - PAD.bottom;
  const x = (t) => PAD.left + (t / end) * plotWidth;
  const y = (v) => PAD.top + (1 - (v - low) / (high - low || 1)) * plotHeight;
  const path = (values) => values.map((v, i) => `${i ? 'L' : 'M'}${x(times[i]).toFixed(1)} ${y(v).toFixed(1)}`).join(' ');
  const ticks = [];
  for (let v = low; v <= high + step / 100; v += step) {
    ticks.push(v);
  }
  const every = end > 2400 ? 600 : end > 900 ? 300 : 120;
  const minutes = [];
  for (let t = 0; t <= end; t += every) {
    minutes.push(t);
  }
  const index = hover ?? times.length - 1;
  const valueText = (s) => (Number.isFinite(s.values[index]) ? format(s.values[index]) : '–');
  // Höchster Wert oben, wie die Linien im Diagramm.
  const ordered = hover === null ? [] : [...series].sort((a, b) => (b.values[hover] ?? -Infinity) - (a.values[hover] ?? -Infinity));

  const nearest = (e) => {
    const rect = e.currentTarget.getBoundingClientRect();
    const time = ((e.clientX - rect.left - PAD.left) / plotWidth) * end;
    setHover(times.reduce((best, t, i) => (Math.abs(t - time) < Math.abs(times[best] - time) ? i : best), 0));
  };
  const onKeyDown = (e) => {
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
      e.preventDefault();
      setHover(Math.max(0, Math.min(times.length - 1, index + (e.key === 'ArrowLeft' ? -1 : 1))));
    }
  };

  return html`<div class="match-chart" ref=${box}>
    <svg width=${width} height=${HEIGHT} viewBox=${`0 0 ${width} ${HEIGHT}`} tabindex="0" role="img"
      aria-label=${`${label} im Spielverlauf, Pfeiltasten wählen den Zeitpunkt`} onMouseMove=${nearest} onMouseLeave=${() => setHover(null)} onKeyDown=${onKeyDown}>
      ${ticks.map((v) => html`<g key=${v}>
        <line class=${v === 0 && area ? 'zero' : 'grid'} x1=${PAD.left} x2=${width - PAD.right} y1=${y(v)} y2=${y(v)} />
        <text x=${PAD.left - 6} y=${y(v) + 3.5} text-anchor="end">${axis(v)}</text></g>`)}
      ${minutes.map((t) => html`<text key=${t} x=${x(t)} y=${HEIGHT - 6} text-anchor="middle">${t / 60}m</text>`)}
      ${area ? [['blue', PAD.top, y(0) - PAD.top], ['red', y(0), PAD.top + plotHeight - y(0)]].map(([side, top, height]) => html`<g key=${side}>
        <clipPath id=${`match-clip-${clip}-${side}`}><rect x=${PAD.left} y=${top} width=${plotWidth} height=${Math.max(0, height)} /></clipPath>
        <path class="area" clip-path=${`url(#match-clip-${clip}-${side})`} style=${{ fill: sideColor(side) }}
          d=${`${path(series[0].values)} L${x(times[series[0].values.length - 1])} ${y(0)} L${x(times[0])} ${y(0)} Z`} />
      </g>`) : null}
      ${series.map((s) => html`<path key=${s.key} class=${`series${s.dashed ? ' dashed' : ''}`} d=${path(s.values)} style=${{ stroke: s.color }} />`)}
      ${hover !== null ? html`<g><line class="cursor" x1=${x(times[hover])} x2=${x(times[hover])} y1=${PAD.top} y2=${PAD.top + plotHeight} />
        ${series.map((s) => (Number.isFinite(s.values[hover]) ? html`<circle key=${s.key} cx=${x(times[hover])} cy=${y(s.values[hover])} r="3.5" style=${{ fill: s.color }} />` : null))}</g>` : null}
    </svg>
    ${hover === null ? null : html`<div class="match-chart-tip" aria-hidden="true"
      style=${x(times[hover]) > width / 2 ? { right: `${width - x(times[hover]) + 10}px` } : { left: `${x(times[hover]) + 10}px` }}>
      <strong>${duration(times[hover])}</strong>
      ${ordered.map((s) => html`<span key=${s.key}>
        <span class=${`match-swatch${s.dashed ? ' dashed' : ''}`} style=${{ borderTopColor: s.color }}></span>
        ${s.player ? html`<${ChampionIcon} data=${data} player=${s.player} size=${14} tip=${null} />` : null}
        <span>${s.label}</span><strong>${valueText(s)}</strong></span>`)}
    </div>`}
    <div class="match-chart-legend" aria-live="polite">
      <strong>${hover === null ? 'Spielende' : 'Stand'} ${duration(times[index])}</strong>
      ${series.map((s) => html`<span key=${s.key}>
        <span class=${`match-swatch${s.dashed ? ' dashed' : ''}`} style=${{ borderTopColor: s.color }}></span>
        ${s.player ? html`<${ChampionIcon} data=${data} player=${s.player} size=${16} tip=${null} />` : null}
        ${s.label} <strong>${valueText(s)}</strong></span>`)}
    </div>
  </div>`;
}
