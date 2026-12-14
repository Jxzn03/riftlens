// Jungle-Clears als Box der Match-Statistik (neben den Beschwörerzaubern): Stand der Community-Tabelle vom Backend
// (neu nach Patchwechsel oder einer Woche), ohne ihn der mitgelieferte (jungle-data.js).
import { html } from '/vendor/htm-preact.js';
import { useFetch, useAdvancedTips } from './core.js';
import { Skeleton } from './ui.js';
import { JUNGLE_CLEARS, JUNGLE_SEASON, JUNGLE_STAND } from './jungle-data.js';

const SOURCE_URL = 'https://docs.google.com/spreadsheets/d/1jE8bnlnIJnmWv9pnVW9veMKRXJNaaJf5tneQB3xUkbI/edit';

/** So viele Clears zeigt die Box. */
const SHOWN = 3;

const clearTime = (seconds) => `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;

/** Mitgelieferter Eintrag in der Form der Backend-Antwort. */
const bundled = (c) => ({ ...c, path: c.path.join('->'), notes: c.note });

/** Volle Clears zuerst, darin die schnellsten; kurze Clears (3 Camps) danach, veraltete zuletzt. */
const order = (a, b) => (a.section === 'outdated') - (b.section === 'outdated')
  || (b.camps >= 6) - (a.camps >= 6) || a.seconds - b.seconds;

/**
 * Nur, wenn die Rolle Jungle ist: von Hand gewählt, Rollenfilter oder (Auto) die häufigste Lane laut Report. Ohne Report
 * (Lolalytics aus oder nicht erreichbar) entscheidet, ob die Liste den Champion als Meta-Jungler führt.
 */
export function JungleClears({ champion, role, report }) {
  // Nunu heißt je nach Sprache anders („Nunu und Willump“, „Nunu et Willump“).
  const name = champion.name.toLowerCase().replace(/[^a-z]/g, '');
  const shipped = (JUNGLE_CLEARS[champion.id === 'Nunu' ? 'nunuwillump' : name] || []).map(bundled);
  const lane = report.data && ((report.data.counters && report.data.counters.lane) || report.data.lane);
  const isJungle = role ? role === 'JUNGLE'
    : lane ? lane === 'Jungle'
      : Boolean(report.error) && shipped.some((c) => c.section === 'meta');
  const advancedTips = useAdvancedTips();
  const live = useFetch(isJungle ? `/api/jungle-clears/${champion.key}` : null);
  if (!isJungle) {
    return null;
  }
  const clears = live.data ? live.data.clears : live.error ? shipped : null;
  const top = clears && [...clears].sort(order).slice(0, SHOWN);
  const stand = live.data ? `S${live.data.season} · Stand ${live.data.fetched.split('-').reverse().join('.')}`
    : `${JUNGLE_SEASON} · Stand ${JUNGLE_STAND} (mitgeliefert)`;
  return html`<div class="ranking">
    <h4>Jungle-Clears</h4>
    ${!top ? html`<${Skeleton} lines=${3} />` : top.length === 0 ? html`<p class="muted small">Für ${champion.name} steht kein Clear in der Liste.</p>`
      : html`<div class="rank-lines">${top.map((c, i) => html`<div class="rank-line" key=${i}>
        <div class="rank-key small">${c.path.split('->').join(' › ')}</div>
        <div class="rank-stats">
          <span>${clearTime(c.seconds)}</span>
          <small>Patch ${c.patch}${c.section === 'outdated' ? ' (veraltet)' : ''}${c.link
            ? html` · <a href=${c.link} target="_blank" rel="noopener noreferrer" aria-label=${`Video von ${c.player}`}>Video</a>` : null}</small>
        </div>
      </div>`)}</div>`}
    ${advancedTips && top && top.some((c) => c.path.includes('Recall'))
      ? html`<p class="muted small">Clears mit Recall sind im Trainingsmodus derzeit etwa 3 Sekunden schneller als im Spiel (Homeguard-Fehler).</p>` : null}
    <p class="muted small">${clears ? `${stand} · ` : ''}<a href=${SOURCE_URL} target="_blank" rel="noopener noreferrer">Jungle Clear Compilation</a></p>
  </div>`;
}
