// Scaling: Stärke je Level (Champions-Tab, Lane-Verlauf) und je Spielminute (Profil der Teams). Werte: `ChampionScaling`.
import { html, useEffect, useRef, useState } from '/vendor/htm-preact.js';
import { roleLabel, useAdvancedTips, useFetch } from './core.js';
import { Card, Skeleton, Tag } from './ui.js';
import { signed } from './draft-base.js';
import { Bars } from './lane-charts.js';

const PEAKS = { EARLY: 'Stark im Early Game', MIDDLE: 'Stark im Midgame', LATE: 'Stark im Lategame', EVEN: 'Gleichmäßig' };
const UNIT_TIP = 'Punkte Siegchance je Minute bei ausgeglichenem Spielstand, verglichen mit dem Durchschnitt der Rolle (0)';

const HEIGHT = 150;
const PAD = { left: 34, right: 10, top: 8, bottom: 20 };
/** Beschriftete Level: alle drei, dazu der Anfang und das Ende (Top geht bis 20, die anderen Rollen bis 18). */
const LEVEL_MARKS = [1, 3, 6, 9, 12, 15, 18, 20];
/** Mindestens so hoch reicht die Achse, damit kleine Unterschiede nicht groß aussehen. */
const MIN_RANGE = 1;

/** Höhen der Namen am Linienende; liegen zwei zu dicht, rücken sie auseinander. */
function endLabels(ys) {
  const [a, b] = ys;
  const gap = 13;
  if (b === undefined || Math.abs(a - b) >= gap) {
    return ys;
  }
  const middle = (a + b) / 2;
  return a <= b ? [middle - gap / 2, middle + gap / 2] : [middle + gap / 2, middle - gap / 2];
}

/**
 * Werte je Level um die Nulllinie (Durchschnitt der Rolle). `lines`: { key, label, color, values }; eine einzelne erscheint
 * als Säulen (grün über, rot unter dem Durchschnitt), mehrere als Linien mit dem Namen am Ende.
 */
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
  const bars = lines.length === 1;
  // Rechts neben den Linien steht Platz für die Namen.
  const right = bars ? PAD.right : Math.min(100, 12 + Math.max(...lines.map((l) => l.label.length)) * 6.5);
  const plot = { width: width - PAD.left - right, height: HEIGHT - PAD.top - PAD.bottom };
  // Säulen brauchen je Level ein eigenes Feld, Linien reichen von Rand zu Rand.
  const step = plot.width / (bars ? count : count - 1);
  const x = (i) => PAD.left + (bars ? i + 0.5 : i) * step;
  const y = (v) => PAD.top + (1 - (v + range) / (2 * range)) * plot.height;
  const path = (values) => values.map((v, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)} ${y(v).toFixed(1)}`).join(' ');
  return html`<div class="scaling-chart" ref=${box}>
    <svg width=${width} height=${HEIGHT} viewBox=${`0 0 ${width} ${HEIGHT}`} role="img"
      aria-label=${`${label}: ${lines.map((l) => `${l.label} ${marks.map((m) => `Level ${m} ${signed(l.values[m - 1])}`).join(', ')}`).join('; ')}`}>
      ${[range, 0, -range].map((v) => html`<g key=${v}><line class=${v ? 'grid' : 'zero'} x1=${PAD.left} x2=${width - right} y1=${y(v)} y2=${y(v)} />
        <text x=${PAD.left - 6} y=${y(v) + 4} text-anchor="end">${v > 0 ? '+' : v < 0 ? '−' : ''}${Math.abs(v)}</text></g>`)}
      ${marks.map((m) => html`<text key=${m} x=${x(m - 1)} y=${HEIGHT - 4} text-anchor="middle">${m}</text>`)}
      ${bars
        ? lines[0].values.map((v, i) => html`<rect key=${i} class=${`col ${v < 0 ? 'bad' : 'good'}`} x=${x(i) - step * 0.4} width=${step * 0.8}
            y=${Math.min(y(v), y(0))} height=${Math.abs(y(v) - y(0))} />`)
        : lines.map((l) => html`<path key=${l.key} class="line" style=${{ stroke: l.color }} d=${path(l.values)} />`)}
      ${bars ? null : endLabels(lines.map((l) => y(l.values[count - 1]))).map((at, i) => html`<text key=${lines[i].key} class="end" style=${{ fill: lines[i].color }}
        x=${x(count - 1) + 6} y=${at + 4}>${lines[i].label}</text>`)}
      ${lines[0].values.map((_, i) => html`<rect key=${i} class="hit" x=${x(i) - step / 2} y=${PAD.top} width=${step} height=${plot.height}
        data-tip=${`Level ${i + 1}: ${lines.map((l) => (lines.length > 1 ? `${l.label} ${signed(l.values[i], 2)}` : signed(l.values[i], 2))).join(' · ')}`} />`)}
    </svg>
  </div>`;
}

const own = (curve) => (curve?.own ? html`<p class="muted small">Aus wenigen Spielen geschätzt, weniger genau.</p>` : null);

/** Karte der Übersicht. Ohne gewählte Rolle gilt die Lane des Reports, sonst die meistgespielte mit Kurve. */
export function ChampionScalingBox({ champion, role, report }) {
  const advancedTips = useAdvancedTips();
  const { data, error } = useFetch(`/api/champions/${encodeURIComponent(champion.id)}/scaling`);
  if (error) {
    return null;
  }
  const lane = report.data?.counters?.lane ?? report.data?.lane;
  const curves = data?.curves ?? [];
  const curve = role ? curves.find((c) => c.role === role) : curves.find((c) => roleLabel(c.role) === lane) ?? curves[0];
  const title = html`<span data-tip=${advancedTips ? UNIT_TIP : undefined}>Scaling je Level${curve && !role ? ` (${roleLabel(curve.role)})` : ''}</span>`;
  return html`<${Card} title=${title} aside=${curve ? html`<${Tag} kind="soft">${PEAKS[curve.peak]}<//>` : null} cls="scaling-box">
    ${!data ? html`<${Skeleton} lines=${4} />` : !curve ? html`<p class="muted small">Auf dieser Rolle zu selten gespielt.</p>` : html`
      <${LevelLines} label=${`Scaling von ${champion.name}`} lines=${[{ key: 'champion', label: champion.name, values: curve.values }]} />
      ${advancedTips ? html`<p class="muted small">Punkte Siegchance je Minute, 0 = Durchschnitt der Rolle</p>` : null}${own(curve)}`}
  <//>`;
}

/** Beide Champions einer Lane im Vergleich; `null`, wenn eine Kurve fehlt. */
export function LaneScaling({ lane, data }) {
  const advancedTips = useAdvancedTips();
  const { ally, enemy } = lane.scaling;
  if (!ally || !enemy) {
    return null;
  }
  const name = (key) => data.championByKey.get(key)?.name ?? `#${key}`;
  const lines = [{ key: 'ally', label: name(lane.ally), color: 'var(--team-ally)', values: ally.values, peak: ally.peak },
    { key: 'enemy', label: name(lane.enemy), color: 'var(--team-enemy)', values: enemy.values, peak: enemy.peak }];
  return html`<figure class="lane-chart">
    <figcaption><h4 data-tip=${UNIT_TIP}>Scaling</h4></figcaption>
    ${advancedTips ? html`<p class="lane-chart-note muted small">${lines.map((l) => `${l.label}: ${PEAKS[l.peak]}`).join(' · ')}</p>` : null}
    <${LevelLines} label="Scaling je Level" lines=${lines} />
    ${own(ally.own ? ally : enemy)}
  </figure>`;
}

/** Ab so vielen Punkten je Minute zählt ein Vorteil; darunter gewann das stärkere Team nicht messbar öfter. */
const CLEAR_EDGE = 0.3;
/** Kürzere Abschnitte gehen im längeren Nachbarn auf, sonst zerfällt der Verlauf an jedem Wechsel. */
const MIN_PHASE_MINUTES = 5;
const average = (list) => list.reduce((a, b) => a + b, 0) / list.length;
const sideOf = (value) => (value >= CLEAR_EDGE ? 'ally' : value <= -CLEAR_EDGE ? 'enemy' : 'even');

/** Gleiche Nachbarn zusammenfassen. */
const joined = (phases) => phases.reduce((out, p) => {
  const before = out[out.length - 1];
  return before?.side === p.side ? [...out.slice(0, -1), { ...before, to: p.to }] : [...out, p];
}, []);

/**
 * Kurzfassung für die Gesamteinschätzung: `phases` sagt, wer wann stärker ist, in Game-Minuten (`to` = null: offenes Ende).
 * `edge` wie bei `TeamScaling`; `null` ohne Werte.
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
  return { phases: phases.map((p, i) => ({ ...p, to: i === phases.length - 1 ? null : p.to, minutes: true })) };
}

const BLOCK_MINUTES = 5;
/** Volle Säulenhöhe in Punkten je Minute; größere Werte strecken den Maßstab. */
const FULL_EDGE = 2;

/**
 * Vorteil der Picks je Spielabschnitt: Summe aller Rollen, dein Team minus Gegner. `edge`: ein Wert je Spielminute ab 0.
 * `starts`: Startminuten der Abschnitte wie im Spieldauer-Diagramm darüber (ohne: alle 5 Minuten). Unter der Schwelle des
 * Zeitstrahls ist eine Säule grau, damit beide Anzeigen dasselbe sagen.
 */
export function TeamScaling({ edge, starts = null, shared = false }) {
  if (!edge.length) {
    return null;
  }
  const froms = (starts || Array.from({ length: Math.ceil((edge.length - 1) / BLOCK_MINUTES) }, (_, i) => i * BLOCK_MINUTES))
    .filter((from) => from < edge.length);
  const blocks = froms.map((from, i) => ({ from, to: froms[i + 1] ?? null, value: average(edge.slice(from, froms[i + 1])) }));
  const full = Math.max(FULL_EDGE, ...blocks.map((b) => Math.abs(b.value)));
  const span = ({ from, to }) => (to === null ? `${from}+` : from === 0 ? `<${to}` : `${from}–${to}`);
  return html`<${Bars} title="Scaling" legend=${shared ? null : ['Dein Team', 'Gegner', 'Ausgeglichen']} heads=${['Minute']}
    note="Punkte Siegchance je Minute bei ausgeglichenem Spielstand, alle Rollen zusammen"
    bars=${blocks.map((block) => {
      const side = sideOf(block.value);
      const text = signed(block.value);
      return { key: block.from, size: Number(block.value.toFixed(1)) / full, even: side === 'even', text, cells: [span(block)],
        tip: `Minute ${span(block)}: ${side === 'even' ? `ausgeglichen (${text})` : `${side === 'ally' ? 'dein Team' : 'der Gegner'} gewinnt je Minute ${Math.abs(block.value).toFixed(1)} Punkte Siegchance`}` };
    })} />`;
}
