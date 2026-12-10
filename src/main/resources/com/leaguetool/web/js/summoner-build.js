// Build eines Spielers im Match: Item-Käufe nach Zeit, Skill-Reihenfolge (beides aus der Timeline) und die Runenseite.
import { html, useState } from '/vendor/htm-preact.js';
import { useFetch, go } from './core.js';
import { Img, Card, ShardGrid } from './ui.js';
import { RuneRow } from './runes.js';
import { ChampionTiles, championName, playerName, playersOf, selfSlot } from './summoner-match-base.js';
import { TimelineStatus, timelineUrl } from './summoner-timeline.js';

const LETTERS = ['Q', 'W', 'E', 'R'];

export function BuildTab({ id, match, data }) {
  const { data: timeline, error } = useFetch(timelineUrl(id));
  const [slot, setSlot] = useState(() => selfSlot(match));
  const player = playersOf(match).find((p) => p.slot === slot);
  const series = timeline?.players.find((p) => p.slot === slot);
  return html`<div class="match-build">
    <div class="match-build-pick">
      <${ChampionTiles} match=${match} data=${data} selected=${[slot]} onToggle=${setSlot} label="Build eines Spielers" compact=${true} />
      <p class="small"><strong>${championName(data, player)}</strong> <span class="muted">· ${playerName(player)}</span></p>
    </div>
    ${timeline ? html`<${Card} title="Items nach Kaufzeit"><${ItemOrder} data=${data} items=${series?.items || []} /><//>
      <${Card} title="Skill-Reihenfolge"><${SkillOrder} key=${slot} data=${data} player=${player} skills=${series?.skills || []} /><//>`
      : html`<${TimelineStatus} error=${error} />`}
    <${Card} title="Runen"><${RunePage} data=${data} page=${player.adv?.runePage} detailed=${Boolean(player.adv)} /><//>
  </div>`;
}

/** Käufe und Verkäufe, je Spielminute zu einer Gruppe zusammengefasst. */
function ItemOrder({ data, items }) {
  const groups = [];
  items.forEach((entry) => {
    const minute = Math.floor(entry.t / 60);
    if (groups[groups.length - 1]?.minute !== minute) {
      groups.push({ minute, items: [] });
    }
    groups[groups.length - 1].items.push(entry);
  });
  if (!groups.length) {
    return html`<p class="muted">Keine Käufe in der Timeline.</p>`;
  }
  return html`<ol class="match-item-order">${groups.map((group, g) => html`<li key=${g}>
    <div class="match-item-group">${group.items.map((entry, i) => {
      const item = data.itemById.get(entry.id);
      const text = `${item ? item.name : `Item ${entry.id}`}${entry.sold ? ' (verkauft)' : ''}`;
      return item ? html`<button key=${i} type="button" class=${`icon-link${entry.sold ? ' sold' : ''}`} aria-label=${text} onClick=${() => go('items', entry.id)}>
          <${Img} src=${item.icon} size=${26} tip=${text} />${entry.sold ? html`<span class="match-sold" aria-hidden="true">✕</span>` : null}</button>`
        : html`<span key=${i} class="muted small">${text}</span>`;
    })}</div>
    <small class="muted">${group.minute} Min.</small>
  </li>`)}</ol>`;
}

/** Prioritätsfolge der Grundfähigkeiten: mehr Punkte zuerst, bei Gleichstand die früher erreichten. */
function priority(skills) {
  return [1, 2, 3].map((skill) => ({ skill, points: skills.filter((s) => s === skill).length, last: skills.lastIndexOf(skill) }))
    .filter((s) => s.points > 0)
    .sort((a, b) => b.points - a.points || a.last - b.last);
}

function SkillOrder({ data, player, skills }) {
  const champion = data.championByKey.get(player.championKey);
  const detail = useFetch(champion ? `/api/champions/${champion.id}/detail` : null);
  const ability = (skill) => detail.data?.abilities?.find((a) => a.slot === LETTERS[skill - 1]);
  if (!skills.length) {
    return html`<p class="muted">Keine Skillpunkte in der Timeline.</p>`;
  }
  const levels = Array.from({ length: Math.max(18, skills.length) }, (_, i) => i);
  return html`<div class="match-skills">
    <div class="match-skill-priority" aria-label=${`Priorität: ${priority(skills).map((s) => LETTERS[s.skill - 1]).join(' vor ')}`}>
      ${priority(skills).map((s, i) => html`${i ? html`<span class="muted" key=${`sep${i}`} aria-hidden="true">›</span>` : null}
        <span key=${s.skill} class="match-skill-icon">
          ${ability(s.skill) ? html`<${Img} src=${ability(s.skill).icon} size=${32} tip=${ability(s.skill).name} />` : null}
          <strong class=${`skill-${s.skill}`}>${LETTERS[s.skill - 1]}</strong></span>`)}
    </div>
    <div class="match-skill-grid" role="table" aria-label="Fähigkeit je Level">
      ${LETTERS.map((letter, row) => html`<div key=${letter} class="match-skill-row" role="row">
        <span class="match-skill-name" role="rowheader">${letter}</span>
        ${levels.map((level) => html`<span key=${level} role="cell" class=${`match-skill-cell${skills[level] === row + 1 ? ` on skill-${row + 1}` : ''}`}>
          ${skills[level] === row + 1 ? level + 1 : ''}</span>`)}
      </div>`)}
    </div>
  </div>`;
}

/** Beide Pfade vollständig mit hervorgehobener Wahl, dazu die Splitter. */
function RunePage({ data, page, detailed }) {
  const primary = page ? data.treeById.get(page.primaryStyle) : null;
  const secondary = page ? data.treeById.get(page.subStyle) : null;
  if (!page || !primary) {
    return html`<p class="muted">${detailed ? 'Keine Runen in diesem Spiel.' : 'Erweiterte Werte nicht verfügbar'}</p>`;
  }
  const chosen = new Set(page.perks || []);
  const tree = (t, rows, offset) => html`<div class="match-rune-tree">
    <h4><${Img} src=${t.icon} size=${20} />${t.name}</h4>
    ${rows.map((row, i) => html`<${RuneRow} key=${i} row=${row} slot=${i + offset} compact=${true} sizes=${[36, 28]}
      selected=${(r) => chosen.has(r.id)} onPick=${(r) => go('runes', r.id)} />`)}
  </div>`;
  return html`<div class="match-runes">
    ${tree(primary, primary.slots, 0)}
    ${secondary ? tree(secondary, secondary.slots.slice(1), 1) : null}
    ${page.shards ? html`<div class="match-rune-tree shards">
      <h4>Splitter</h4>
      <${ShardGrid} data=${data} selected=${page.shards} onPick=${() => go('runes', 'page')} size=${20} />
    </div>` : null}
  </div>`;
}
