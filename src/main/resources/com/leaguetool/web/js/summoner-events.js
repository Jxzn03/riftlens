// Ereignisse der Timeline: Liste (Kills, Monster, Gebäude) mit Filtern und die Karte (Data Dragon) mit Markern.
import { html, useRef, useState } from '/vendor/htm-preact.js';
import { ChampionIcon, ChampionTiles, championName, playerName, playersOf, sideColor, duration } from './summoner-match-base.js';

const TYPES = [['kill', 'Kills'], ['monster', 'Monster'], ['building', 'Gebäude']];
const DETAILS = {
  FIRE_DRAGON: 'Infernal-Drache', WATER_DRAGON: 'Ozean-Drache', AIR_DRAGON: 'Wolken-Drache', EARTH_DRAGON: 'Berg-Drache',
  HEXTECH_DRAGON: 'Hextech-Drache', CHEMTECH_DRAGON: 'Chemtech-Drache', ELDER_DRAGON: 'Ältester Drache', DRAGON: 'Drache',
  BARON_NASHOR: 'Baron Nashor', RIFTHERALD: 'Herold', HORDE: 'Void-Grubs', ATAKHAN: 'Atakhan',
  TOWER_BUILDING: 'Turm', INHIBITOR_BUILDING: 'Inhibitor',
};
const eventName = (event) => DETAILS[event.detail] || (event.type === 'monster' ? 'Monster' : 'Gebäude');

export function MatchEvents({ match, data, timeline, view, setView }) {
  const [champions, setChampions] = useState([]);
  const [marked, setMarked] = useState(null);
  const list = useRef();
  const types = view.eventTypes;
  const bySlot = new Map(playersOf(match).map((p) => [p.slot, p]));
  const involved = (e) => [e.killer, e.victim, ...(e.assists || [])];
  const events = timeline.events.map((event, index) => ({ ...event, index }))
    .filter((e) => types.includes(e.type) && (champions.length === 0 || involved(e).some((slot) => champions.includes(slot))));
  // In der Arena sagt die Timeline nichts über Teams; dort bleiben Farben und Karte weg.
  const color = (team) => (match.arena ? 'var(--text-3)' : sideColor(team));
  const sideName = (team) => (match.arena ? '' : team === 100 ? 'Blau' : team === 200 ? 'Rot' : '');
  const toggleType = (type) => setView({ eventTypes: types.includes(type) ? types.filter((t) => t !== type) : [...types, type] });
  const toggleChampion = (slot) => setChampions(champions.includes(slot) ? champions.filter((s) => s !== slot) : [...champions, slot]);
  // Klick auf einen Marker holt den Eintrag in der Liste in den sichtbaren Bereich (ohne die Seite zu scrollen).
  const markFromMap = (index) => {
    setMarked(index);
    const row = list.current?.querySelector(`[data-event="${index}"]`);
    if (row) {
      list.current.scrollTop = row.offsetTop - list.current.clientHeight / 2 + row.offsetHeight / 2;
    }
  };

  const who = (slot) => {
    const p = bySlot.get(slot);
    return p ? html`<span class="match-who"><${ChampionIcon} data=${data} player=${p} size=${20} />
      <span data-tip=${`${championName(data, p)} · ${playerName(p)}`}>${p.name || championName(data, p)}</span></span>` : null;
  };
  // Gewählte Champions, die nur beteiligt waren: Sonst sähe die Zeile nach der Tat eines anderen aus.
  const helpers = (e) => champions.filter((slot) => (e.assists || []).includes(slot) && bySlot.has(slot));
  const assist = (slots) => (slots.length ? html`<span class="match-assist">Assist
    ${slots.map((slot) => html`<${ChampionIcon} key=${slot} data=${data} player=${bySlot.get(slot)} size=${18} />`)}</span>` : null);
  const sentence = (e) => {
    if (e.type === 'kill') {
      return e.killer === null || e.killer === undefined
        ? html`${who(e.victim)}<span class="muted">wurde ohne Champion getötet</span>`
        : html`${who(e.killer)}<span class="muted">tötet</span>${who(e.victim)}`;
    }
    const verb = e.type === 'monster' ? 'erlegt' : 'zerstört';
    return e.killer === null || e.killer === undefined
      ? html`<strong>${eventName(e)}</strong><span class="muted">${verb}</span>`
      : html`${who(e.killer)}<span class="muted">${verb}</span><strong>${eventName(e)}</strong>
        ${e.type === 'monster' ? html`<small class="muted">(letzter Treffer)</small>` : null}`;
  };

  return html`<div class="match-events">
    <div class="match-event-filter">
      <div class="mode-chips" role="group" aria-label="Ereignisarten">${TYPES.map(([type, label]) => html`<button type="button" key=${type}
        class=${types.includes(type) ? 'active' : ''} aria-pressed=${types.includes(type)} onClick=${() => toggleType(type)}>${label}</button>`)}</div>
      <small class="muted">${champions.length ? 'Nur Ereignisse mit den gewählten Champions' : 'Champion anklicken, um zu filtern'}</small>
    </div>
    <${ChampionTiles} match=${match} data=${data} selected=${champions} onToggle=${toggleChampion} label="Ereignisse nach Champion filtern" />
    <div class=${`match-event-body${match.arena ? ' no-map' : ''}`}>
      <ol class="match-event-list" ref=${list}>
        ${events.length === 0 ? html`<li class="muted">Keine Ereignisse in dieser Auswahl.</li>` : null}
        ${events.map((e) => html`<li key=${e.index} data-event=${e.index}>
          <div class=${`match-event${marked === e.index ? ' marked' : ''}`} style=${{ borderLeftColor: color(e.team) }}>
            <button type="button" class="match-event-time" aria-pressed=${marked === e.index} aria-label=${`Ereignis bei ${duration(e.t)} auf der Karte zeigen`}
              onClick=${() => setMarked(marked === e.index ? null : e.index)}>${duration(e.t)}</button>
            <div class="match-event-text" onClick=${() => setMarked(marked === e.index ? null : e.index)}>
              ${e.firstBlood ? html`<strong class="gold">Erstes Blut</strong>` : null}
              ${sentence(e)}
              ${assist(helpers(e))}
              ${sideName(e.team) ? html`<small class="muted">${sideName(e.team)}</small>` : null}
            </div>
          </div>
        </li>`)}
      </ol>
      ${match.arena ? null : html`<${EventMap} aram=${/ARAM/i.test(match.mode)} patch=${data.patch} events=${events} marked=${marked} onMark=${markFromMap} />`}
    </div>
  </div>`;
}

/**
 * Karte: Summoner's Rift (Koordinaten bis etwa 15000) bzw. ARAM (bis 12850), y nach oben. Unter dem Kartenbild liegt
 * ein Schema, das stehen bleibt, wenn das Bild nicht geladen werden kann.
 */
function EventMap({ aram, patch, events, marked, onMark }) {
  const max = aram ? 12850 : 15000;
  const placed = events.filter((e) => e.x !== null && e.x !== undefined && e.y !== null && e.y !== undefined);
  // Der gewählte Marker zuletzt, damit er oben liegt.
  const ordered = [...placed].sort((a, b) => Number(a.index === marked) - Number(b.index === marked));
  return html`<figure class="match-map">
    <svg viewBox="0 0 100 100" role="img" aria-label=${`Karte ${aram ? 'ARAM' : "Summoner's Rift"} mit ${placed.length} Ereignissen`}>
      <rect class="ground" x="0" y="0" width="100" height="100" rx="4" />
      ${aram ? html`<path class="lane wide" d="M8 92 L92 8" />` : html`<g>
        <path class="river" d="M14 14 L86 86" />
        <path class="lane" d="M10 88 L10 14 Q10 10 14 10 L88 10" />
        <path class="lane" d="M12 90 L86 90 Q90 90 90 86 L90 12" />
        <path class="lane" d="M12 88 L88 12" />
      </g>`}
      <path class="base" style=${{ fill: 'var(--side-blue)' }} d="M0 100 L0 74 A26 26 0 0 1 26 100 Z" />
      <path class="base" style=${{ fill: 'var(--side-red)' }} d="M100 0 L100 26 A26 26 0 0 1 74 0 Z" />
      ${patch ? html`<image href=${`/img/${patch}/map/${aram ? 'map12' : 'map11'}.png`} x="0" y="0" width="100" height="100" />` : null}
      ${ordered.map((e) => {
        const cx = Math.max(2, Math.min(98, (e.x / max) * 100));
        const cy = Math.max(2, Math.min(98, 100 - (e.y / max) * 100));
        const on = e.index === marked;
        const r = on ? 3.4 : 1.9;
        const style = { fill: sideColor(e.team) };
        const props = { class: `marker${on ? ' on' : ''}`, style, onClick: () => onMark(e.index) };
        const title = `${duration(e.t)} ${e.type === 'kill' ? 'Kill' : eventName(e)}`;
        // Die Form unterscheidet die Art: Kreis Kill, Raute Monster, Quadrat Gebäude.
        return e.type === 'monster' ? html`<path key=${e.index} ...${props} data-tip=${title} d=${`M${cx} ${cy - r * 1.35} l${r * 1.35} ${r * 1.35} l${-r * 1.35} ${r * 1.35} l${-r * 1.35} ${-r * 1.35} Z`} />`
          : e.type === 'building' ? html`<rect key=${e.index} ...${props} data-tip=${title} x=${cx - r} y=${cy - r} width=${r * 2} height=${r * 2} />`
          : html`<circle key=${e.index} ...${props} data-tip=${title} cx=${cx} cy=${cy} r=${r} />`;
      })}
    </svg>
    <figcaption class="muted small">● Kill · ◆ Monster · ■ Gebäude · Farbe: Team mit dem Erfolg</figcaption>
  </figure>`;
}
