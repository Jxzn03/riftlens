// Summoner-Übersicht: Champion-Filter und Sortierung der Matches, Wertung je Match-Zeile, Kachel „Ø Wertung“.
import { html, useCallback, useEffect, useMemo, useState } from '/vendor/htm-preact.js';
import { api, useViewState } from './core.js';
import { Select } from './ui.js';
import { scoreTier } from './summoner-match.js';
import { playersOf } from './summoner-match-base.js';

const kdaValue = (m) => (m.kills + m.assists) / Math.max(1, m.deaths);
const SORTS = [
  { value: 'new', label: 'Neueste zuerst', compare: null },
  { value: 'old', label: 'Älteste zuerst', compare: (a, b) => (a.startedAt || 0) - (b.startedAt || 0) },
  { value: 'kda', label: 'Beste KDA', compare: (a, b) => kdaValue(b) - kdaValue(a) },
  { value: 'damage', label: 'Höchster Schaden', compare: (a, b) => (b.damage || 0) - (a.damage || 0) },
  { value: 'taken', label: 'Meist getankt', compare: (a, b) => (b.damageTaken || 0) - (a.damageTaken || 0) },
];

/** Zustand der Liste; den Champion setzt ein anderes Profil zurück. */
export const LIST_DEFAULTS = { champion: '', sort: 'new' };

/**
 * Champion-Filter (Kacheln und Liste „Letzte Matches“) und Sortierung (nur Liste); Tabellen und Karten bleiben unberührt.
 * `filtered`: die Spiele des gewählten Champions, `listed`: dieselben in der gewählten Reihenfolge.
 */
export function useListView(matches, data) {
  const [view, setView] = useViewState('summoner-list', LIST_DEFAULTS);
  const champions = useMemo(() => {
    const games = new Map();
    matches.forEach((m) => games.set(m.championKey, (games.get(m.championKey) || 0) + 1));
    const name = (key) => data.championByKey.get(key)?.name || `Champion ${key}`;
    return [...games].map(([key, count]) => ({ value: String(key), name: name(key), label: `${name(key)} (${count})` }))
      .sort((a, b) => a.name.localeCompare(b.name));
  }, [matches, data]);
  // Fehlt der gemerkte Champion in dieser Auswahl (anderes Profil oder Modus), gilt „Alle“.
  const champion = champions.some((c) => c.value === view.champion) ? view.champion : '';
  const filtered = useMemo(() => (champion ? matches.filter((m) => String(m.championKey) === champion) : matches), [matches, champion]);
  const listed = useMemo(() => {
    const compare = SORTS.find((s) => s.value === view.sort)?.compare;
    return compare ? [...filtered].sort(compare) : filtered;
  }, [filtered, view.sort]);
  const championSelect = html`<${Select} label="Champion" value=${champion} onChange=${(value) => setView({ champion: value })}
    options=${[{ value: '', label: 'Alle Champions' }, ...champions]} />`;
  const sortSelect = html`<${Select} label="Sortierung" value=${view.sort} onChange=${(sort) => setView({ sort })} options=${SORTS} />`;
  const championName = champions.find((c) => c.value === champion)?.name || '';
  return { filtered, listed, championSelect, championName, sortSelect, key: `${champion}|${view.sort}` };
}

const ratingKey = (m) => `${m.matchId || m.id}:${m.championKey}`;

/** Höchstens so viele Matches je Anfrage; das Backend lehnt sehr große Listen ab (viele eigene Konten zusammen). */
const RATINGS_PER_REQUEST = 1000;

/**
 * Gespeicherte Wertungen der Spiele des Profils `result`; `of` liefert die eines Matches (fehlt ohne Teilnehmerwerte, in
 * Arena und bei Remakes). `add` trägt sie nach, wenn erst das Aufklappen die Teilnehmer geladen hat.
 */
export function useRatings(matches, result) {
  const [ratings, setRatings] = useState({});
  useEffect(() => {
    let current = true;
    const profile = result.combined ? { combined: true } : { riotId: `${result.gameName}#${result.tagLine}`, platform: result.platform };
    const load = async () => {
      for (let start = 0; current && start < matches.length; start += RATINGS_PER_REQUEST) {
        const part = matches.slice(start, start + RATINGS_PER_REQUEST).map((m) => ({ id: m.matchId || m.id, champion: m.championKey }));
        const response = await api.post('/api/summoner/ratings', { ...profile, matches: part });
        if (current) {
          setRatings((previous) => ({ ...previous, ...response.ratings }));
        }
      }
    };
    load().catch(() => {}); // ohne Antwort bleiben die Wertungen leer
    return () => { current = false; };
  }, [matches, result]);
  const add = useCallback((m, detail) => {
    const player = playersOf(detail).find((p) => p.self && p.championKey === m.championKey);
    const rating = player && detail.ratings?.[player.slot];
    if (rating) {
      setRatings((previous) => (previous[ratingKey(m)] ? previous : { ...previous, [ratingKey(m)]: rating }));
    }
  }, []);
  return useMemo(() => ({ of: (m) => ratings[ratingKey(m)], add }), [ratings, add]);
}

/** Kachel „Ø Wertung“ über die gespeicherten Spiele der Auswahl. */
export function RatingKpi({ matches, ratings }) {
  const rated = matches.filter((m) => !m.remake);
  const values = rated.map((m) => ratings.of(m)?.score).filter((v) => v !== undefined);
  const average = values.length ? values.reduce((sum, v) => sum + v, 0) / values.length : null;
  return html`<div class="kpi" title="Mittel der RiftLens-Wertung je Spiel (0 bis 10). Spiele ohne gespeicherte Werte, Arena und Remakes fehlen.">
    <strong class=${average === null ? '' : `match-average ${scoreTier(average)}`}>${average === null ? '–' : average.toFixed(1).replace('.', ',')}</strong>
    <span>Ø Wertung aus ${values.length} von ${rated.length}</span></div>`;
}
