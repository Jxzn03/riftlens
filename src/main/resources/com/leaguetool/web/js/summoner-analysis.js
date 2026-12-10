// Team-Analyse eines Matches: je Kennzahl ein Ring mit den Teamsummen und links/rechts ein Balken je Spieler.
import { html } from '/vendor/htm-preact.js';
import { number, useAdvancedTips } from './core.js';
import { ChampionIcon, championName, playerName, teamTitle, sideColor, playersOf } from './summoner-match-base.js';

const METRICS = [
  ['Champion-Kills', (p) => p.kills],
  ['Gold', (p) => p.gold],
  ['Schaden', (p) => p.damage],
  ['Wards gesetzt', (p) => p.wardsPlaced],
  ['Erlittener Schaden', (p) => p.taken],
  ['CS', (p) => p.cs],
];
const RADIUS = 40;
const CIRCUMFERENCE = 2 * Math.PI * RADIUS;

export function TeamAnalysis({ match, data }) {
  const [left, right] = match.teams;
  if (!right) {
    return html`<p class="muted match-unavailable">Kein Vergleich möglich.</p>`;
  }
  const players = playersOf(match);
  return html`<div class="match-analysis">
    <div class="match-legend">${[left, right].map((team, i) => html`<span key=${i}>
      <span class="match-dot" style=${{ background: sideColor(team.side) }}></span>${teamTitle(match, team)} (${team.win ? 'Sieg' : 'Niederlage'})</span>`)}</div>
    <div class="match-rings">
      ${METRICS.map(([title, value]) => {
        const max = Math.max(1, ...players.map(value));
        const sums = [left, right].map((team) => team.players.reduce((sum, p) => sum + value(p), 0));
        return html`<section key=${title} class="match-ring">
          <h4>${title}</h4>
          <div class="match-ring-body">
            <${Bars} data=${data} team=${left} value=${value} max=${max} />
            <${Ring} title=${title} sums=${sums} sides=${[left.side, right.side]} />
            <${Bars} data=${data} team=${right} value=${value} max=${max} />
          </div>
        </section>`;
      })}
    </div>
  </div>`;
}

function Bars({ data, team, value, max }) {
  const advancedTips = useAdvancedTips(); // Tooltip am Balken nur bei „Show Advanced Tooltips“ (Nutzerwunsch)
  return html`<div class="match-bars">${team.players.map((p) => html`<div key=${p.slot} class=${`match-bar${p.self ? ' self' : ''}`}
    data-tip=${advancedTips ? `${championName(data, p)} · ${playerName(p)}: ${number(value(p))}` : undefined}>
    <${ChampionIcon} data=${data} player=${p} size=${18} tip=${null} />
    <span class="match-bar-track">
      <span class="match-bar-fill" style=${{ width: `${(value(p) / max) * 100}%`, background: sideColor(team.side) }}></span>
      <span class="match-bar-value">${number(value(p))}</span>
    </span>
  </div>`)}</div>`;
}

/** Ring mit den Anteilen beider Teams, in der Mitte die Summen (links bzw. oben das erste Team). */
function Ring({ title, sums, sides }) {
  const total = sums[0] + sums[1];
  const share = total ? (sums[0] / total) * CIRCUMFERENCE : CIRCUMFERENCE / 2;
  return html`<svg class="match-donut" viewBox="0 0 100 100" role="img" aria-label=${`${title}: ${number(sums[0])} zu ${number(sums[1])}`}>
    <circle cx="50" cy="50" r=${RADIUS} fill="none" stroke-width="11" style=${{ stroke: total ? sideColor(sides[1]) : 'var(--surface-3)' }} />
    ${total ? html`<circle cx="50" cy="50" r=${RADIUS} fill="none" stroke-width="11" transform="rotate(-90 50 50)"
      stroke-dasharray=${`${share} ${CIRCUMFERENCE - share}`} style=${{ stroke: sideColor(sides[0]) }} />` : null}
    <text x="50" y="45" text-anchor="middle" style=${{ fill: sideColor(sides[0]) }}>${number(sums[0])}</text>
    <line x1="35" x2="65" y1="50" y2="50" style=${{ stroke: 'var(--line-2)' }} />
    <text x="50" y="65" text-anchor="middle" style=${{ fill: sideColor(sides[1]) }}>${number(sums[1])}</text>
  </svg>`;
}
