// Liniendiagramm des Simulators: eine Achse, bis zu zwei Linien (Ich/Gegner), Ablesen mit der Maus.
import { html, useRef, useState } from '/vendor/htm-preact.js';

const WIDTH = 640;
const HEIGHT = 160;
const PAD = { left: 46, right: 14, top: 12, bottom: 26 };

/** Runde Schrittweite für etwa vier Rasterlinien. */
function niceStep(max) {
  const raw = max / 4;
  const power = 10 ** Math.floor(Math.log10(raw));
  return [1, 2, 2.5, 5, 10].map((f) => f * power).find((s) => s >= raw);
}

/** Runde Abstände der x-Achse, sodass höchstens {@code MAX_MARKS} Punkte beschriftet sind. */
const INTERVALS = [0.5, 1, 2, 2.5, 5, 10, 15, 20, 30, 60];
const MAX_MARKS = 5;

function intervalMarks(from, to) {
  const by = INTERVALS.find((s) => Math.floor((to - from) / s + 1e-9) < MAX_MARKS) || (to - from) / (MAX_MARKS - 1);
  return Array.from({ length: Math.floor((to - from) / by + 1e-9) + 1 }, (_, i) => from + i * by);
}

/** Letzter Punkt bis `x` (Stufen) bzw. der nächstgelegene. */
function valueAt(points, x, step) {
  return step ? points.reduce((found, p) => (p[0] <= x + 1e-9 ? p : found), points[0])
    : points.reduce((near, p) => (Math.abs(p[0] - x) < Math.abs(near[0] - x) ? p : near), points[0]);
}

/**
 * @param lines `{ key, label, cls: 'ally' | 'enemy', points: [x, y][] }`
 * @param max   Ende der y-Achse; ohne Angabe der größte Wert
 * @param step  Treppe statt Verbindungslinien (Leben springt je Treffer)
 * @param ticks x-Werte der Beschriftung; ohne Angabe runde Intervalle mit Rasterlinien
 */
export function LineChart({ label, lines, max, step = false, xText, yText, ticks }) {
  const [hover, setHover] = useState(null);
  const svg = useRef();
  const xs = lines.flatMap((l) => l.points.map((p) => p[0]));
  const from = Math.min(...xs);
  const to = Math.max(...xs, from + 0.1);
  const top = Math.max(1, max ?? Math.max(...lines.flatMap((l) => l.points.map((p) => p[1]))));
  const x = (v) => PAD.left + ((v - from) / (to - from)) * (WIDTH - PAD.left - PAD.right);
  const y = (v) => HEIGHT - PAD.bottom - (v / top) * (HEIGHT - PAD.top - PAD.bottom);
  const grid = [];
  for (let v = 0, by = niceStep(top); v <= top + 1e-9; v += by) {
    grid.push(v);
  }
  const path = (points) => points.map(([px, py], i) => (i === 0 ? `M${x(px)} ${y(py)}` : step ? `H${x(px)}V${y(py)}` : `L${x(px)} ${y(py)}`)).join('');
  const onMove = (e) => {
    const box = svg.current.getBoundingClientRect();
    const at = from + ((((e.clientX - box.left) / box.width) * WIDTH - PAD.left) / (WIDTH - PAD.left - PAD.right)) * (to - from);
    const clamped = Math.max(from, Math.min(to, at));
    setHover(step ? clamped : valueAt(lines[0].points, clamped, false)[0]);
  };
  const marks = ticks ? ticks.filter((t) => t >= from && t <= to) : intervalMarks(from, to);
  // Nur am Rand des Diagramms rückt die Beschriftung nach innen.
  const anchor = (v) => (v - from < 1e-9 ? 'start' : to - v < 1e-9 ? 'end' : 'middle');
  return html`<figure class="sim-chart">
    <figcaption>${lines.map((l) => html`<span key=${l.key}><i class=${l.cls}></i>${l.label}${hover === null ? null
      : html` <strong>${yText(valueAt(l.points, hover, step)[1])}</strong>`}</span>`)}<span class="muted">${hover === null ? '' : xText(hover)}</span></figcaption>
    <svg ref=${svg} viewBox=${`0 0 ${WIDTH} ${HEIGHT}`} role="img" aria-label=${label} onPointerMove=${onMove} onPointerLeave=${() => setHover(null)}>
      ${grid.map((v) => html`<g key=${v}><line class="grid" x1=${PAD.left} x2=${WIDTH - PAD.right} y1=${y(v)} y2=${y(v)} />
        <text x=${PAD.left - 7} y=${y(v) + 4} text-anchor="end">${yText(v)}</text></g>`)}
      ${marks.map((v) => html`<g key=${v}>${ticks || v === from ? null : html`<line class="grid" x1=${x(v)} x2=${x(v)} y1=${PAD.top} y2=${HEIGHT - PAD.bottom} />`}
        <text x=${x(v)} y=${HEIGHT - 7} text-anchor=${anchor(v)}>${xText(v)}</text></g>`)}
      ${lines.map((l) => html`<path key=${l.key} class=${`line ${l.cls}`} d=${path(l.points)} />`)}
      ${hover === null ? null : html`<line class="cursor" x1=${x(hover)} x2=${x(hover)} y1=${PAD.top} y2=${HEIGHT - PAD.bottom} />
        ${lines.map((l) => html`<circle key=${l.key} class=${l.cls} r="4.5" cx=${x(hover)} cy=${y(valueAt(l.points, hover, step)[1])} />`)}`}
    </svg>
  </figure>`;
}
