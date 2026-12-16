// Lane-Verlauf: Zusatzquellen je Matchup, die Einschätzung von OP.GG und die ersten Full Clears.
import { html } from '/vendor/htm-preact.js';
import { minutesSeconds, openChampion, queryString, roleLabel, useAdvancedTips, useFetch } from './core.js';
import { ErrorNote, Img, Loading, Tag } from './ui.js';

/** Unter diesem Abstand gelten zwei Clears als gleich schnell. */
const CLEAR_TIE_SECONDS = 5;

/** Muss für Anzeige und Vorladen gleich sein: Die URL ist der Schlüssel im Antwort-Speicher. */
export const guideUrl = (lane) => `/api/lane/guide?${queryString({ role: lane.role, ally: lane.ally, enemy: lane.enemy })}`;

const leadName = (side, lane, data) => data.championByKey.get(side > 0 ? lane.ally : lane.enemy)?.name;

/** Widerspricht OP.GG dem eigenen Modell, ist die Lane erfahrungsgemäß offen. */
export function opggConflict(guide, value, scale, lane, data) {
  const own = Math.abs(value) < scale.even ? 0 : Math.sign(value);
  return own && guide?.lane && guide.lane !== own
    ? { good: false, text: `OP.GG sieht ${leadName(guide.lane, lane, data)} vorne: Quellen uneins, die Lane ist offen.` } : null;
}

/** @param title Überschrift, wenn mehrere Duelle untereinander stehen */
export function OpggNote({ lane, guide, data, title }) {
  const advancedTips = useAdvancedTips();
  if (guide.data?.disabled) {
    return null;
  }
  const lead = (side) => {
    if (!side) {
      return html`<strong>${side === 0 ? 'ausgeglichen' : 'keine Angabe'}</strong>`;
    }
    const champion = data.championByKey.get(side > 0 ? lane.ally : lane.enemy);
    return html`<span class="lane-lead" role="img" aria-label=${`${champion?.name} vorne`} data-tip=${`${champion?.name} vorne`}><${Img} src=${champion?.icon} size=${22} /></span>`;
  };
  // Ohne Überschrift (Nutzerwunsch): Die Quelle steht im Tooltip und in den Einstellungen.
  const tip = `Einschätzung von OP.GG.${advancedTips ? ' Waren sich Modell und OP.GG einig, stimmte der Sieger der Lane in 57 % von 351 geprüften Duellen. '
    + 'Waren sie uneins, war es ein Münzwurf.' : ''}`;
  const { data: note, error, loading } = guide;
  return html`<div class="lane-block">${title ? html`<h4>${title}</h4>` : null}
    ${error ? html`<${ErrorNote} prefix="OP.GG nicht verfügbar" error=${error} />` : loading || !note ? html`<${Loading} text="Lade OP.GG …" />` : html`
      <p class="lane-opgg"><span data-tip=${tip}>Lane:</span> ${lead(note.lane)}
        <span class="muted">·</span><span>Solo-Kills:</span> ${lead(note.soloKill)}</p>
      ${note.tip ? html`<blockquote class="lane-quote" lang="en" data-tip="Tipp von OP.GG">${note.tip}</blockquote>` : null}`}
  </div>`;
}

/** Champion-Icon, das die Match-Statistik auf dieser Rolle öffnet. */
export function ChampionIcon({ champion, role, size }) {
  const advancedTips = useAdvancedTips();
  if (!champion) {
    return null;
  }
  const open = (event) => {
    event.stopPropagation(); // in der Lane-Zeile klappt der Klick sonst auch die Lane auf oder zu
    openChampion(champion, 'stats', role);
  };
  const label = `Match-Statistik von ${champion.name}`;
  return html`<button type="button" class="icon-link" aria-label=${label} data-tip=${advancedTips ? label : undefined} onClick=${open}><${Img} src=${champion.icon} size=${size} /></button>`;
}

/** OP.GG kennt nur einzelne Duelle: im 2 gegen 2 je eines für ADC und Support. */
export function DuoOpgg({ lane, data }) {
  const guide = useFetch(guideUrl(lane));
  const icon = (key) => html`<${ChampionIcon} champion=${data.championByKey.get(key)} role=${lane.role} size=${22} />`;
  return html`<${OpggNote} lane=${lane} guide=${guide} data=${data}
    title=${html`${roleLabel(lane.role)}: ${icon(lane.ally)}<span class="muted">gegen</span>${icon(lane.enemy)}`} />`;
}

function ClearRow({ champion, clear }) {
  return html`<div class="lane-clear"><${Img} src=${champion.icon} size=${26} /><strong>${champion.name}</strong>
    ${clear ? html`<span class="lane-clear-time">${clear.converted ? 'etwa ' : ''}${minutesSeconds(clear.seconds)}</span>
      <span class="muted small">${clear.path ? `${clear.path.replace(/\s*->\s*/g, ' → ')}, ` : ''}Patch ${clear.patch}${clear.old && !clear.converted ? ' (älter)' : ''}</span>
      ${clear.converted ? html`<${Tag} kind="soft">aus Saison ${clear.season} umgerechnet<//>` : null}
      ${clear.link ? html`<a href=${clear.link} target="_blank" rel="noreferrer">Video</a>` : null}`
      : html`<span class="muted">keine Zeit bekannt</span>`}
  </div>`;
}

/** Unterschied der ersten Full Clears als Erkenntnis. */
export function clearInsight(clears) {
  if (!clears?.ally || !clears.enemy) {
    return null;
  }
  const gap = clears.enemy.seconds - clears.ally.seconds;
  return Math.abs(gap) < CLEAR_TIE_SECONDS ? { good: true, text: 'Nach dem Full Clear seid ihr etwa gleich schnell an der Scuttle.' }
    : { good: gap > 0, text: `Nach dem Full Clear ${gap > 0 ? 'bist du' : 'ist der Gegner'} rund ${Math.abs(gap)} s früher an der Scuttle.` };
}

/** Bestzeiten für den ersten Full Clear; sie zählen nicht zur Kampfstärke. */
export function Clears({ lane, clears, data }) {
  const { data: times, error, loading } = clears;
  return html`<div class="lane-block"><h4>Erster Full Clear</h4>
    ${error ? html`<${ErrorNote} prefix="Clear-Zeiten nicht verfügbar" error=${error} />` : loading || !times ? html`<${Loading} text="Lade Clear-Zeiten …" />` : html`
      <${ClearRow} champion=${data.championByKey.get(lane.ally)} clear=${times.ally} />
      <${ClearRow} champion=${data.championByKey.get(lane.enemy)} clear=${times.enemy} />`}
  </div>`;
}
