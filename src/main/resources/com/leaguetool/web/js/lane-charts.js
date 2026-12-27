// Lane-Verlauf: Säulendiagramme je Level und nach Spieldauer.
import { html } from '/vendor/htm-preact.js';
import { percent, useAdvancedTips } from './core.js';
import { signed } from './draft-base.js';
import { roundGold } from './lane-math.js';

/**
 * Beschriftete Säulen um eine Nulllinie: oben dein Team, unten der Gegner; eine leere Hälfte entfällt. `bars`: { key,
 * size (−1 bis 1), text, tip, cells, even }; `heads` beschriftet die Zeilen unter den Säulen, `cells` sind ihre Werte. `legend` benennt die
 * Farben (dein Team, Gegner, optional grau für `even` = ausgeglichen), `note` erklärt unter dem Titel die Werte.
 */
export function Bars({ bars, heads, title, legend = null, note = null }) {
  const half = (up) => (bars.some((b) => (b.size >= 0) === up) ? html`<span></span>${bars.map((b) => html`<div key=${b.key}
    class=${`lane-bar ${up ? 'up' : 'down'}`} data-tip=${b.quiet ? undefined : b.tip}>${(b.size >= 0) === up ? html`<em>${b.text}</em>
      <i class=${b.even ? 'even' : up ? 'ally' : 'enemy'} style=${{ height: `${Math.min(1, Math.abs(b.size)) * BAR_PIXELS}px` }}></i>` : null}</div>`)}` : null);
  return html`<figure class="lane-chart">
    <figcaption><h4>${title}</h4>${legend ? html`<span class="lane-legend"><span><i class="ally"></i>${legend[0]}</span><span><i class="enemy"></i>${legend[1]}</span>${legend[2] ? html`<span><i class="even"></i>${legend[2]}</span>` : null}</span>` : null}</figcaption>
    ${note ? html`<p class="lane-chart-note muted small">${note}</p>` : null}
    <div class="lane-bars" role="img" aria-label=${`${title}: ${bars.map((b) => b.tip).join('; ')}`}
      style=${{ gridTemplateColumns: `minmax(56px, auto) repeat(${bars.length}, minmax(0, 1fr))` }}>
      ${half(true)}<span class="lane-zero"></span>${half(false)}
      ${heads.map((head, row) => html`<small class="lane-bar-head">${head}</small>${bars.map((b) => html`<small key=${b.key} class=${row ? '' : 'main'}>${b.cells[row]}</small>`)}`)}
    </div>
  </figure>`;
}

/** Höhe einer vollen Säule. */
const BAR_PIXELS = 36;
/** Volle Säulenhöhe: 65 % Chance, vorne zu liegen. Mehr sagt das Modell für eine Lane selten voraus. */
export const FULL_CHANCE = 0.15;

export function LevelChart({ points }) {
  const advancedTips = useAdvancedTips();
  // Die Prozentzahl gilt immer aus deiner Sicht.
  return html`<${Bars} title="Level-Vergleich" note="Wie oft du mit Gold und XP vorne liegst" legend=${['Du vorne', 'Gegner vorne']} heads=${['Level', 'Minute', 'Ø Gold']}
    bars=${points.map((p) => ({ key: p.level, size: (p.chance - 0.5) / FULL_CHANCE, text: percent(p.chance, 0),
      cells: [p.level, p.minute.toFixed(1), roundGold(p.gold)], quiet: !advancedTips,
      tip: `Level ${p.level} (etwa Minute ${Math.round(p.minute)}): in ${percent(p.chance, 0)} der Spiele vorne, im Schnitt ${roundGold(p.gold)} Gold` }))} />`;
}

/** Volle Säulenhöhe im Diagramm „Spieldauer“ in Prozentpunkten; größere Werte strecken den Maßstab. */
const FULL_LATE = 6;

/** „Spieldauer“: Unterschied der Spieldauer-Winrates beider Champions ab Minute 15, laut Lolalytics. */
export function LateChart({ late, starts, duo = false }) {
  if (!late.length || late.length !== starts.length) {
    return null;
  }
  const full = Math.max(FULL_LATE, ...late.slice(1).map(Math.abs));
  const bars = late.map((value, i) => ({ value, from: starts[i], to: starts[i + 1] })).filter((b) => b.from >= 15)
    .map((b) => ({ key: b.from, cells: [b.to ? `${b.from}–${b.to}` : `ab ${b.from}`], size: b.value / full, text: signed(b.value),
      tip: `Spiele, die ${b.to ? `zwischen Minute ${b.from} und ${b.to}` : `ab Minute ${b.from}`} enden: ${signed(b.value)} Prozentpunkte für ${duo ? 'euch' : 'dich'}` }));
  return html`<${Bars} title="Spieldauer" note=${`Prozentpunkte für ${duo ? 'euch' : 'dich'}, nach der Minute, in der das Spiel endet`} heads=${['Minute']} bars=${bars} />`;
}
