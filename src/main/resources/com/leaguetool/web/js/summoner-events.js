// Ereignisse der Timeline: Liste (Kills, Monster, Gebäude) mit Filtern und die Karte (Data Dragon) mit Markern.
import { html, useRef, useState } from '/vendor/htm-preact.js';
import { useAdvancedTips } from './core.js';
import { ChampionIcon, ChampionTiles, championName, playerName, playersOf, sideColor, duration, percent, signedPercent } from './summoner-match-base.js';

// Lane eines Ortes wie im Backend (`FightKinds.lane`): Abstand zur Mittellinie der Lane höchstens 1800, sonst Jungle.
const LANE_LINES = {
  Top: [[1500, 1500], [1500, 13500], [13500, 13500]],
  Bot: [[1500, 1500], [13500, 1500], [13500, 13500]],
  Mid: [[2500, 2500], [12500, 12500]],
};
const segmentDistance = (x, y, [ax, ay], [bx, by]) => {
  const dx = bx - ax;
  const dy = by - ay;
  const t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy)));
  return Math.hypot(x - ax - t * dx, y - ay - t * dy);
};
const laneOf = (e) => {
  if (e.x == null || e.y == null) {
    return null;
  }
  let best = 'Jungle';
  let bestDistance = 1800;
  Object.entries(LANE_LINES).forEach(([lane, line]) => line.slice(0, -1).forEach((point, i) => {
    const d = segmentDistance(e.x, e.y, point, line[i + 1]);
    if (d <= bestDistance) {
      bestDistance = d;
      best = lane;
    }
  }));
  return best;
};
const LANE_LABELS = { Top: 'Top-Lane', Mid: 'Mid-Lane', Bot: 'Bot-Lane', Jungle: 'Jungle-Bereich' };

const TYPES = [['kill', 'Kills'], ['monster', 'Monster'], ['building', 'Gebäude']];
const DETAILS = {
  FIRE_DRAGON: 'Infernal Drake', WATER_DRAGON: 'Ocean Drake', AIR_DRAGON: 'Cloud Drake', EARTH_DRAGON: 'Mountain Drake',
  HEXTECH_DRAGON: 'Hextech Drake', CHEMTECH_DRAGON: 'Chemtech Drake', ELDER_DRAGON: 'Elder Dragon', DRAGON: 'Dragon',
  BARON_NASHOR: 'Baron Nashor', RIFTHERALD: 'Herald', HORDE: 'Void-Grubs', ATAKHAN: 'Atakhan',
  TOWER_BUILDING: 'Turm', INHIBITOR_BUILDING: 'Inhibitor',
};
// Türme der Summoner's Rift nach Ort (Riot nennt in der Timeline nur „Turm“; Orte aus 66 gespeicherten Spielen bestätigt):
// T1 außen, T2 innen, T3 vor dem Inhibitor, Nexus-Turret vor dem Nexus. Anderswo (ARAM, Arena) bleibt es bei „Turm“.
const TOWERS = [
  ['T1-Turm', [[981, 10441], [5846, 6396], [10504, 1029], [4318, 13875], [8955, 8510], [13866, 4505]]],
  ['T2-Turm', [[1512, 6699], [5048, 4812], [6919, 1483], [7943, 13411], [9767, 10113], [13327, 8226]]],
  ['T3-Turm', [[1169, 4287], [3651, 3696], [4281, 1253], [10481, 13650], [11134, 11207], [13624, 10572]]],
  ['Nexus-Turret', [[1748, 2270], [2177, 1807], [12611, 13084], [13052, 12612]]],
];
const towerName = (event) => {
  if (event.x == null || event.y == null) {
    return 'Turm';
  }
  const found = TOWERS.find(([, spots]) => spots.some(([x, y]) => Math.hypot(x - event.x, y - event.y) < 400));
  return found ? found[0] : 'Turm';
};
const eventName = (event) => (event.detail === 'TOWER_BUILDING' ? towerName(event) : DETAILS[event.detail] || (event.type === 'monster' ? 'Monster' : 'Gebäude'));

/** Ereignis als reiner Text, z. B. „Ashe tötet Jinx“. */
export function eventText(match, data, event) {
  const name = (slot) => {
    const p = playersOf(match).find((player) => player.slot === slot);
    return p ? championName(data, p) : null;
  };
  const killer = name(event.killer);
  if (event.type === 'kill') {
    return killer ? `${killer} tötet ${name(event.victim)}` : `${name(event.victim)} stirbt ohne Champion`;
  }
  return `${event.team === 100 ? 'Blau' : 'Rot'}: ${eventName(event)}`;
}

/** Kill ohne Assist durch einen Champion; der Tod durch Turm, Vasallen oder Monster hat keinen Killer. */
const isSolo = (e) => e.killer !== null && e.killer !== undefined && !e.assists?.length;

/** Was ein Kampf gebracht hat: Kills beider Teams, Objectives und die Siegchance des Teams, das gewonnen hat (Art: siehe `FightKinds`). */
function FightRow({ timeline, fight }) {
  const parts = fight.events.map((index) => timeline.events[index]);
  const kills = (team) => parts.filter((e) => e.type === 'kill' && e.team === team).length;
  const killCount = kills(100) + kills(200);
  const counts = new Map();
  parts.filter((e) => e.type !== 'kill').forEach((e) => {
    const key = `${e.team === 100 ? 'Blau' : 'Rot'}: ${eventName(e)}`;
    counts.set(key, (counts.get(key) || 0) + 1);
  });
  // Titel: Art des Kampfes (Backend, `FightKinds`), mit Objective „Teamfight um Baron Nashor“; ein einzelner Turm neben einem Kill zählt nicht als Ziel.
  const objectives = [...new Set(parts.filter((e) => e.type !== 'kill' && (e.detail !== 'TOWER_BUILDING' || killCount > 1)).map(eventName))];
  // Ein einfacher Kill heißt Solo-Kill, wenn ein Champion ihn ohne Assist geholt hat.
  const kindName = parts.length === 1 && fight.kind === 'Kill' && isSolo(parts[0]) ? 'Solo-Kill' : fight.kind;
  const single = ['Kill', 'Solo-Kill', '2v2-Kill', 'Jungle-Kill', 'Gank', 'Roam'].includes(fight.kind);
  const title = parts.length === 1 && parts[0].firstBlood ? `First Blood · ${kindName}` : fight.kind === 'Objective' ? [...new Set(parts.map(eventName))].join(', ') : single && objectives.length ? objectives.join(', ') : objectives.length ? `${kindName} um ${objectives.join(', ')}` : kindName;
  // Die Kopfzeile zählt nur die Sprünge der Ereignisse des Kampfes; die Minute danach steht im Tooltip.
  const gain = fight.events.reduce((sum, index) => {
    const step = timeline.chances?.events?.[index];
    return step ? sum + step.after - step.before : sum;
  }, 0);
  const team = gain >= 0 ? 100 : 200;
  const side = (value) => (team === 100 ? value : 1000 - value);
  return html`<li class="match-fight">
    <strong>${title}</strong>
    ${killCount > 1 ? html`<span>Kills <span style=${{ color: sideColor(100) }}>${kills(100)}</span> : <span style=${{ color: sideColor(200) }}>${kills(200)}</span></span>` : null}
    ${[...counts].map(([label, count]) => html`<span key=${label} class="muted">${label}${count > 1 ? ` ×${count}` : ''}</span>`)}
    <span class="match-chance" data-tip=${`Summe der Ereignisse im Kampf. Siegchance ${team === 100 ? 'Blau' : 'Rot'} vor dem Kampf ${percent(side(fight.before))}, eine Minute nach dem Kampf ${percent(side(fight.after))}`}
      style=${{ color: sideColor(team) }}>${team === 100 ? 'Blau' : 'Rot'} ${signedPercent(Math.abs(gain))}</span>
  </li>`;
}

export function MatchEvents({ match, data, timeline, view, setView }) {
  const [champions, setChampions] = useState([]);
  const [subs, setSubs] = useState([]);
  const advancedTips = useAdvancedTips(); // Hinweis „Champion anklicken …“ nur bei „Show Advanced Tooltips“ (Nutzerwunsch)
  const [marked, setMarked] = useState([]);
  const list = useRef();
  const types = view.eventTypes;
  const bySlot = new Map(playersOf(match).map((p) => [p.slot, p]));
  const involved = (e) => [e.killer, e.victim, ...(e.assists || [])];
  const fights = timeline.chances?.fights || [];
  const fightOf = new Map();
  fights.forEach((fight, number) => fight.events.forEach((index) => fightOf.set(index, number)));
  // Unterkategorien (nur bei genau einer gewählten Hauptkategorie): Art des Kills, Monster bzw. Turm/Inhibitor.
  const killKind = (e) => {
    const fight = fights[fightOf.get(e.index)];
    if (!fight) {
      return 'Kill';
    }
    return fight.events.length === 1 && fight.kind === 'Kill' && isSolo(e) ? 'Solo-Kill' : fight.kind;
  };
  // Monster nach Art: alle Drachen zusammen („Dragon“), dazu Elder Dragon, Baron, Herald, Void-Grubs, Atakhan.
  const monsterKey = (e) => (e.detail === 'ELDER_DRAGON' ? 'Elder Dragon' : e.detail?.includes('DRAGON') ? 'Dragon' : eventName(e));
  const subKeys = (e) => (e.type === 'kill' ? [killKind(e), ...(e.firstBlood ? ['First Blood'] : []), ...(laneOf(e) ? [LANE_LABELS[laneOf(e)]] : [])] : e.type === 'monster' ? [monsterKey(e)] : [eventName(e)]);
  const single = types.length === 1 ? types[0] : null;
  const subOptions = [];
  if (single) {
    const all = timeline.events.map((event, index) => ({ ...event, index })).filter((e) => e.type === single);
    if (single === 'kill' && all.some((e) => e.firstBlood)) {
      subOptions.push('First Blood');
    }
    all.forEach((e) => subKeys(e).forEach((key) => !subOptions.includes(key) && subOptions.push(key)));
    if (single === 'kill') {
      // First Blood, dann die Lanes, dann die Arten (in der Reihenfolge ihres Auftretens).
      const head = ['First Blood', ...Object.values(LANE_LABELS)];
      const rank = (key) => (head.includes(key) ? head.indexOf(key) : head.length);
      subOptions.sort((a, b) => rank(a) - rank(b));
    }
    if (single === 'building') {
      const order = ['T1-Turm', 'T2-Turm', 'T3-Turm', 'Nexus-Turret', 'Turm', 'Inhibitor'];
      subOptions.sort((a, b) => order.indexOf(a) - order.indexOf(b));
    }
  }
  const activeSubs = single ? subs.filter((key) => subOptions.includes(key)) : [];
  const events = timeline.events.map((event, index) => ({ ...event, index }))
    .filter((e) => types.includes(e.type) && (champions.length === 0 || involved(e).some((slot) => champions.includes(slot)))
      && (activeSubs.length === 0 || subKeys(e).some((key) => activeSubs.includes(key))));
  // Ereignisse eines Kampfes stehen untereinander (Summenzeile davor); was zeitlich dazwischen passierte, steht danach als eigene Gruppe
  // und wird im Kampf mit einem Hinweis markiert. Ereignisse ohne Kampf sind eine Gruppe für sich.
  const keyOf = (e) => (fightOf.has(e.index) ? fightOf.get(e.index) : `e${e.index}`);
  const groups = new Map();
  events.forEach((e) => groups.set(keyOf(e), [...(groups.get(keyOf(e)) || []), e]));
  /** Hinweis auf Ereignisse anderer Gruppen, die zwischen zwei Ereignissen eines Kampfes lagen. */
  const interlude = (before, after, key) => {
    const between = events.filter((x) => x.index > before.index && x.index < after.index && keyOf(x) !== key);
    if (between.length === 0) {
      return null;
    }
    const label = (x) => {
      const fight = fights[fightOf.get(x.index)];
      const solo = fight ? fight.events.length === 1 : true;
      const kind = x.type === 'kill' ? (fight && fight.kind !== 'Kill' && fight.kind !== 'Objective' ? fight.kind : 'Kill') : eventName(x);
      return `${duration(x.t)} ${solo ? (x.type === 'kill' ? (kind === 'Kill' ? (isSolo(x) ? 'Solo-Kill' : 'Kill') : kind) : kind) : 'anderer Kampf'}`;
    };
    return html`<li key=${`between-${before.index}`} class="match-interlude muted">↳ Dazwischen: ${between.map(label).join(' · ')} (siehe unten)</li>`;
  };
  const chance = (e) => {
    const step = timeline.chances?.events[e.index];
    if (!step || !e.team) {
      return null;
    }
    const side = (value) => (e.team === 200 ? 1000 - value : value);
    return html`<strong class="match-chance" style=${{ color: color(e.team) }} data-tip=${`Siegchance ${sideName(e.team)}: ${percent(side(step.before))} → ${percent(side(step.after))}${e.shutdown ? ` · ${e.shutdown} Gold Shutdown` : ''}`}>
      ${signedPercent(side(step.after) - side(step.before))}</strong>`;
  };
  // In der Arena sagt die Timeline nichts über Teams; dort bleiben Farben und Karte weg.
  const color = (team) => (match.arena ? 'var(--text-3)' : sideColor(team));
  const sideName = (team) => (match.arena ? '' : team === 100 ? 'Blau' : team === 200 ? 'Rot' : '');
  const toggleType = (type) => setSubs([]) || setView({ eventTypes: types.includes(type) ? types.filter((t) => t !== type) : [...types, type] });
  const toggleChampion = (slot) => setChampions(champions.includes(slot) ? champions.filter((s) => s !== slot) : [...champions, slot]);
  // Klick auf einen Marker holt den Eintrag in der Liste in den sichtbaren Bereich (ohne die Seite zu scrollen).
  const toggleMark = (index) => setMarked((list) => (list.includes(index) ? list.filter((i) => i !== index) : [...list, index]));
  const markFromMap = (index) => {
    toggleMark(index);
    if (marked.includes(index)) {
      return;
    }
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
  // Beteiligte (Assists) jedes Ereignisses.
  const helpers = (e) => (e.assists || []).filter((slot) => bySlot.has(slot));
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
      : html`${who(e.killer)}<span class="muted">${verb}</span><strong>${eventName(e)}</strong>`;
  };

  return html`<div class="match-events">
    <div class="match-event-filter">
      <div class="mode-chips" role="group" aria-label="Ereignisarten">${TYPES.map(([type, label]) => html`<button type="button" key=${type}
        class=${types.includes(type) ? 'active' : ''} aria-pressed=${types.includes(type)} onClick=${() => toggleType(type)}>${label}</button>`)}</div>
      ${champions.length ? html`<small class="muted">Nur Ereignisse mit den gewählten Champions</small>`
        : advancedTips ? html`<small class="muted">Champion anklicken, um zu filtern</small>` : null}
    </div>
    ${subOptions.length > 1 ? html`<div class="mode-chips sub" role="group" aria-label="Unterkategorien">${subOptions.map((key) => html`<button type="button" key=${key}
      class=${activeSubs.includes(key) ? 'active' : ''} aria-pressed=${activeSubs.includes(key)}
      onClick=${() => setSubs(activeSubs.includes(key) ? activeSubs.filter((k) => k !== key) : [...activeSubs, key])}>${key}</button>`)}</div>` : null}
    <${ChampionTiles} match=${match} data=${data} selected=${champions} onToggle=${toggleChampion} label="Ereignisse nach Champion filtern" />
    <div class=${`match-event-body${match.arena ? ' no-map' : ''}`}>
      <ol class="match-event-list" ref=${list}>
        ${events.length === 0 ? html`<li class="muted">Keine Ereignisse in dieser Auswahl.</li>` : null}
        ${[...groups].map(([key, members]) => [
          fightOf.has(members[0].index) ? html`<${FightRow} key=${`fight-${key}`} timeline=${timeline} fight=${fights[key]} />` : null,
          ...members.map((e, at) => [at > 0 ? interlude(members[at - 1], e, key) : null, html`<li key=${e.index} data-event=${e.index}>
          <div class=${`match-event${marked.includes(e.index) ? ' marked' : ''}`} style=${{ borderLeftColor: color(e.team) }}>
            <button type="button" class="match-event-time" aria-pressed=${marked.includes(e.index)} aria-label=${`Ereignis bei ${duration(e.t)} auf der Karte zeigen`}
              onClick=${() => toggleMark(e.index)}>${duration(e.t)}</button>
            <div class="match-event-text" onClick=${() => toggleMark(e.index)}>
              ${e.firstBlood ? html`<strong class="gold">First Blood</strong>` : null}
              ${sentence(e)}
              ${assist(helpers(e))}
            </div>
            ${chance(e)}
          </div>
        </li>`])])}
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
  const advancedTips = useAdvancedTips(); // Hinweis zur Farbe nur bei „Show Advanced Tooltips“ (Nutzerwunsch)
  const max = aram ? 12850 : 15000;
  const placed = events.filter((e) => e.x !== null && e.x !== undefined && e.y !== null && e.y !== undefined);
  // Die gewählten Marker zuletzt, damit sie oben liegen.
  const ordered = [...placed].sort((a, b) => Number(marked.includes(a.index)) - Number(marked.includes(b.index)));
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
        const on = marked.includes(e.index);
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
    <figcaption class="muted small">● Kill · ◆ Monster · ■ Gebäude${advancedTips ? ' · Farbe: Team mit dem Erfolg' : ''}</figcaption>
  </figure>`;
}
