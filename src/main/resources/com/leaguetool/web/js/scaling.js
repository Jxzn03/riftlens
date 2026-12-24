// Scaling: Stärke je Level (Champions-Tab, Lane-Verlauf) und je Spielminute (Profil der Teams). Werte: `ChampionScaling`.
import { html, useEffect, useRef, useState } from '/vendor/htm-preact.js';
import { roleLabel, useAdvancedTips, useFetch } from './core.js';
import { Skeleton, Tag } from './ui.js';
import { signed } from './draft-base.js';
import { Bars } from './lane-charts.js';

const PEAKS = { EARLY: 'Stark im Early Game', MIDDLE: 'Stark im Midgame', LATE: 'Stark im Lategame', EVEN: 'Gleichmäßig' };
const UNIT_TIP = 'Punkte Siegchance je Minute bei ausgeglichenem Spielstand, verglichen mit dem Durchschnitt der Rolle (0)';

const HEIGHT = 150;
const PAD = { left: 34, right: 10, top: 8, bottom: 20 };
/** Beschriftete Level: die Ränge der Ultimate und die Enden (Top geht bis 20, die anderen Rollen bis 18). */
const LEVEL_MARKS = [1, 6, 11, 16, 18, 20];
/** Mindestens so hoch reicht die Achse, damit kleine Unterschiede nicht groß aussehen. */
const MIN_RANGE = 1;

/** Linien je Level um die Nulllinie (Durchschnitt der Rolle). `lines`: { key, label, color, values }; eine einzelne wird gefüllt. */
function LevelLines({ label, lines }) {
  const box = useRef();
  const [width, setWidth] = useState(320);
  useEffect(() => {
    const observer = new ResizeObserver(() => box.current && setWidth(Math.max(200, box.current.clientWidth)));
    observer.observe(box.current);
    return () => observer.disconnect();
  }, []);
  const count = lines[0].values.length;
  const marks = LEVEL_MARKS.filter((m) => m <= count);
  const range = Math.max(MIN_RANGE, Math.ceil(Math.max(...lines.flatMap((l) => l.values.map(Math.abs))) * 2) / 2);
  const plot = { width: width - PAD.left - PAD.right, height: HEIGHT - PAD.top - PAD.bottom };
  const x = (i) => PAD.left + (i / (count - 1)) * plot.width;
  const y = (v) => PAD.top + (1 - (v + range) / (2 * range)) * plot.height;
  const path = (values) => values.map((v, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)} ${y(v).toFixed(1)}`).join(' ');
  const step = plot.width / (count - 1);
  return html`<div class="scaling-chart" ref=${box}>
    <svg width=${width} height=${HEIGHT} viewBox=${`0 0 ${width} ${HEIGHT}`} role="img"
      aria-label=${`${label}: ${lines.map((l) => `${l.label} ${marks.map((m) => `Level ${m} ${signed(l.values[m - 1])}`).join(', ')}`).join('; ')}`}>
      ${[range, 0, -range].map((v) => html`<g key=${v}><line class=${v ? 'grid' : 'zero'} x1=${PAD.left} x2=${width - PAD.right} y1=${y(v)} y2=${y(v)} />
        <text x=${PAD.left - 6} y=${y(v) + 4} text-anchor="end">${v > 0 ? '+' : v < 0 ? '−' : ''}${Math.abs(v)}</text></g>`)}
      ${marks.map((m) => html`<text key=${m} x=${x(m - 1)} y=${HEIGHT - 4} text-anchor="middle">${m}</text>`)}
      ${lines.length === 1 ? html`<path class="area" style=${{ fill: lines[0].color }} d=${`${path(lines[0].values)} L${x(count - 1)} ${y(0)} L${x(0)} ${y(0)} Z`} />` : null}
      ${lines.map((l) => html`<path key=${l.key} class="line" style=${{ stroke: l.color }} d=${path(l.values)} />`)}
      ${lines[0].values.map((_, i) => html`<rect key=${i} class="hit" x=${x(i) - step / 2} y=${PAD.top} width=${step} height=${plot.height}
        data-tip=${`Level ${i + 1}: ${lines.map((l) => (lines.length > 1 ? `${l.label} ${signed(l.values[i], 2)}` : signed(l.values[i], 2))).join(' · ')}`} />`)}
    </svg>
  </div>`;
}

const own = (curve) => (curve?.own ? html`<p class="muted small">Aus wenigen Spielen geschätzt, weniger genau.</p>` : null);

/** Box der Match-Statistik. Ohne gewählte Rolle gilt die Lane des Reports, sonst die meistgespielte mit Kurve. */
export function ChampionScalingBox({ champion, role, report }) {
  const advancedTips = useAdvancedTips();
  const { data, error } = useFetch(`/api/champions/${encodeURIComponent(champion.id)}/scaling`);
  if (error) {
    return null;
  }
  const lane = report.data?.counters?.lane ?? report.data?.lane;
  const curves = data?.curves ?? [];
  const curve = role ? curves.find((c) => c.role === role) : curves.find((c) => roleLabel(c.role) === lane) ?? curves[0];
  return html`<div class="ranking scaling-box">
    <div class="ranking-head"><h4 data-tip=${advancedTips ? UNIT_TIP : undefined}>Scaling je Level${curve && !role ? ` (${roleLabel(curve.role)})` : ''}</h4>
      ${curve ? html`<${Tag} kind="soft">${PEAKS[curve.peak]}<//>` : null}</div>
    ${!data ? html`<${Skeleton} lines=${4} />` : !curve ? html`<p class="muted small">Auf dieser Rolle zu selten gespielt.</p>` : html`
      <${LevelLines} label=${`Scaling von ${champion.name}`} lines=${[{ key: 'champion', label: champion.name, color: 'var(--accent)', values: curve.values }]} />
      <p class="muted small">Punkte Siegchance je Minute, 0 = Durchschnitt der Rolle</p>${own(curve)}`}
  </div>`;
}

/** Beide Champions einer Lane im Vergleich; `null`, wenn eine Kurve fehlt. */
export function LaneScaling({ lane, data }) {
  const { ally, enemy } = lane.scaling;
  if (!ally || !enemy) {
    return null;
  }
  const name = (key) => data.championByKey.get(key)?.name ?? `#${key}`;
  const lines = [{ key: 'ally', label: name(lane.ally), color: 'var(--team-ally)', values: ally.values, peak: ally.peak },
    { key: 'enemy', label: name(lane.enemy), color: 'var(--team-enemy)', values: enemy.values, peak: enemy.peak }];
  return html`<figure class="lane-chart">
    <figcaption><h4 data-tip=${UNIT_TIP}>Scaling je Level im ganzen Spiel</h4></figcaption>
    <${LevelLines} label="Scaling je Level" lines=${lines} />
    <div class="scaling-legend">${lines.map((l) => html`<span key=${l.key}><i style=${{ background: l.color }}></i>${l.label}: ${PEAKS[l.peak]}</span>`)}</div>
    ${own(ally.own ? ally : enemy)}
  </figure>`;
}

/** Ab so vielen Punkten je Minute zählt ein Vorteil; darunter gewann das stärkere Team nicht messbar öfter. */
const CLEAR_EDGE = 0.3;
/** Kürzere Abschnitte gehen im längeren Nachbarn auf, sonst zerfällt der Verlauf an jedem Wechsel. */
const MIN_PHASE_MINUTES = 5;
const sideOf = (value) => (value >= CLEAR_EDGE ? 'ally' : value <= -CLEAR_EDGE ? 'enemy' : 'even');
const average = (list) => list.reduce((a, b) => a + b, 0) / list.length;

/** Gleiche Nachbarn zusammenfassen. */
const joined = (phases) => phases.reduce((out, p) => {
  const before = out[out.length - 1];
  return before?.side === p.side ? [...out.slice(0, -1), { ...before, to: p.to }] : [...out, p];
}, []);

/**
 * Kurzfassung für die Gesamteinschätzung. `better`: wessen Vorteil von Minute 5–15 bis zum späten Spiel (ab 30) wächst;
 * `phases`: wer wann stärker ist, in Game-Minuten (`to` = null: offenes Ende). `edge` wie bei `TeamScaling`; `null` ohne Werte.
 */
export function scalingSummary(edge) {
  if (!edge.length) {
    return null;
  }
  const length = (p) => p.to - p.from;
  let phases = joined(edge.map((value, minute) => ({ side: sideOf(value), from: minute, to: minute + 1 })));
  while (phases.length > 1) {
    const at = phases.reduce((best, p, i) => (length(p) < length(phases[best]) ? i : best), 0);
    if (length(phases[at]) >= MIN_PHASE_MINUTES) {
      break;
    }
    const before = phases[at - 1];
    const after = phases[at + 1];
    const side = !after || (before && length(before) >= length(after)) ? before.side : after.side;
    phases = joined(phases.map((p, i) => (i === at ? { ...p, side } : p)));
  }
  return { better: sideOf(average(edge.slice(30)) - average(edge.slice(5, 15))),
    phases: phases.map((p, i) => ({ ...p, to: i === phases.length - 1 ? null : p.to, minutes: true })) };
}

const BLOCK_MINUTES = 5;
/** Volle Säulenhöhe in Punkten je Minute; größere Werte strecken den Maßstab. */
const FULL_EDGE = 2;

/** Vorteil der Picks je Spielabschnitt: Summe aller Rollen, dein Team minus Gegner. `edge`: ein Wert je Spielminute ab 0. */
export function TeamScaling({ edge }) {
  if (!edge.length) {
    return null;
  }
  const blocks = [];
  for (let from = 0; from + BLOCK_MINUTES < edge.length; from += BLOCK_MINUTES) {
    const part = edge.slice(from, from + BLOCK_MINUTES);
    blocks.push({ from, value: part.reduce((a, b) => a + b, 0) / part.length });
  }
  const full = Math.max(FULL_EDGE, ...blocks.map((b) => Math.abs(b.value)));
  return html`<${Bars} title="Scaling der Teams (Punkte Siegchance je Minute)" legend=${['Dein Team', 'Gegner']} heads=${['Minute']}
    bars=${blocks.map(({ from, value }) => ({ key: from, size: value / full, text: signed(value), cells: [`${from}–${from + BLOCK_MINUTES}`],
      tip: `Minute ${from} bis ${from + BLOCK_MINUTES}, ausgeglichener Stand: ${Math.abs(value) < 0.05 ? 'kein Vorteil' : `${value > 0 ? 'dein Team' : 'der Gegner'} gewinnt je Minute ${Math.abs(value).toFixed(1)} Punkte Siegchance`}` }))} />`;
}
