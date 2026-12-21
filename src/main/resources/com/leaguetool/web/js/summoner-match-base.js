// Gemeinsames für das aufgeklappte Match im Summoner-Tab: Formatierung, Namen und die Champion-Kacheln.
import { html } from '/vendor/htm-preact.js';
import { number } from './core.js';
import { Img } from './ui.js';

export const kda = (kills, deaths, assists) => (deaths === 0 ? 'Perfekt' : ((kills + assists) / deaths).toFixed(2));
export const shortNumber = (value) => (value >= 1000 ? `${(value / 1000).toLocaleString('de-DE', { maximumFractionDigits: 1 })}k` : String(value));

export function duration(seconds) {
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
}

export const decimal = (value, digits = 1) => value.toLocaleString('de-DE', { minimumFractionDigits: digits, maximumFractionDigits: digits });

/** Fehlende Werte (auch erweiterte, die Riot nicht liefert) als „–“. */
export const known = (value, format = number) => (value === null || value === undefined ? '–' : format(value));

export const championName = (data, p) => data.championByKey.get(p.championKey)?.name || p.championName || `Champion ${p.championKey}`;
export const playerName = (p) => (p.bot ? 'KI-Spieler' : p.name || 'Unbekannt');

/** Alle Spieler eines Matches in der Reihenfolge der Teams. */
export const playersOf = (match) => match.teams.flatMap((team) => team.players);

export function teamTitle(match, team) {
  if (match.arena) {
    return `Platz ${team.placement || '–'}`;
  }
  return team.side === 'blue' ? 'Blaues Team' : team.side === 'red' ? 'Rotes Team' : 'Team';
}

/** CSS-Farbe einer Seite; die Timeline nennt Teams als 100 (blau) und 200 (rot). */
export const sideColor = (side) => (side === 'blue' || side === 100 ? 'var(--side-blue)'
  : side === 'red' || side === 200 ? 'var(--side-red)' : 'var(--text-3)');

/** Siegchance (Promille) als ganze Prozent; ganz sicher ist vor dem Ende nichts. */
export const percent = (permille) => `${Math.max(1, Math.min(99, Math.round(permille / 10)))} %`;

/** Gewinn an Siegchance (Promille) mit Vorzeichen, z. B. „+3,8 %“. */
export const signedPercent = (permille, digits = 1) => `${permille > 0 ? '+' : permille < 0 ? '−' : '±'}${decimal(Math.abs(permille) / 10, digits)} %`;

/** Linienfarbe eines Spielers in den Verlaufskurven. */
export const seriesColor = (slot) => `var(--series-${((slot % 10) + 10) % 10})`;

export function ChampionIcon({ data, player, size = 20, tip }) {
  const champion = data.championByKey.get(player.championKey);
  return champion
    ? html`<${Img} src=${champion.icon} size=${size} cls="round" alt=${champion.name} tip=${tip === undefined ? champion.name : tip} />`
    : html`<span class="muted small">${player.championName}</span>`;
}

/**
 * Champions beider Teams als Kacheln zum An- und Abwählen. `color(p)` färbt den Rahmen einer gewählten Kachel (bei den
 * Kurven die Linienfarbe), `selected` ist die Liste der gewählten Plätze. `compact`: kleine Symbole in einer Zeile,
 * die Teams statt mit Überschrift mit einem Strich in der Seitenfarbe. `teamAction(team)` setzt etwas neben die Teamüberschrift (z. B. einen Schalter). `value(p)` schreibt eine Zahl unter das Symbol.
 */
export function ChampionTiles({ match, data, selected, onToggle, color, label, compact = false, value, teamAction = null }) {
  const teamColor = (team) => (match.arena ? 'var(--text-3)' : sideColor(team.side));
  return html`<div class=${`match-tiles${compact ? ' compact' : ''}`} role="group" aria-label=${label}>
    ${match.teams.map((team, index) => html`<div key=${index} class="match-tile-team" role="group" aria-label=${teamTitle(match, team)}
      style=${compact ? { borderColor: teamColor(team) } : undefined}>
      ${compact ? null : html`<div class="match-tile-head"><small class="muted"><span class="match-dot" style=${{ background: teamColor(team) }}></span>${teamTitle(match, team)}</small>
        ${teamAction ? teamAction(team) : null}</div>`}
      <div class="match-tile-row">${team.players.map((p) => {
        const on = selected.includes(p.slot);
        const shown = value ? value(p) : null;
        const text = `${championName(data, p)} · ${playerName(p)}`;
        return html`<button type="button" key=${p.slot} class=${`match-tile${on ? ' on' : ''}${shown ? ' valued' : ''}`} aria-pressed=${on}
          aria-label=${shown ? `${text} · ${shown}` : text}
          data-tip=${text} style=${{ '--tile': color ? color(p) : 'var(--accent)' }} onClick=${() => onToggle(p.slot)}>
          <${ChampionIcon} data=${data} player=${p} size=${compact ? 22 : 30} tip=${null} />
          ${shown ? html`<strong>${shown}</strong>` : null}
        </button>`;
      })}</div>
    </div>`)}
  </div>`;
}

/** Der angezeigte Summoner, sonst der erste Spieler. */
export const selfSlot = (match) => (playersOf(match).find((p) => p.self) || playersOf(match)[0])?.slot;
