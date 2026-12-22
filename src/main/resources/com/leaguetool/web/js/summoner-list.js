// Summoner-Übersicht: Champion-Filter und Sortierung der Matches, Wertung je Match-Zeile, Kachel „Ø Wertung“.
import { html, useCallback, useEffect, useMemo, useState } from '/vendor/htm-preact.js';
import { api, useStore, useViewState } from './core.js';
import { Select } from './ui.js';
import { AFK, ratingOf, scoreTier } from './summoner-match.js';
import { decimal, playersOf } from './summoner-match-base.js';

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

/** Platz und Abzeichen können sich auch ändern, wenn nur ein anderer Spieler neu bewertet wurde. AFK hat keinen Rechenweg (steps). */
const sameRating = (a, b) => a.steps?.total === b.steps?.total && a.rank === b.rank && a.badge === b.badge;
/** Kennt nur `a` das Gold der Lanes, ist `b` ein älterer Stand. */
const knowsMore = (a, b) => a.steps?.monsterExpected != null && b.steps?.monsterExpected == null;

/** Höchstens so viele Matches je Anfrage; das Backend lehnt sehr große Listen ab (viele eigene Konten zusammen). */
const RATINGS_PER_REQUEST = 1000;

/**
 * Gespeicherte Wertungen der Spiele des Profils `result`; `of` liefert die eines Matches (fehlt ohne Teilnehmerwerte, in
 * Arena, bei Remakes und Abbrüchen). `add` trägt sie nach, wenn erst das Aufklappen die Teilnehmer oder die Timeline geladen hat.
 */
export function useRatings(matches, result) {
  const [ratings, setRatings] = useState({});
  const version = useStore((s) => s.momentsVersion); // nachgeladene Timelines ändern die Wertung des Junglers
  useEffect(() => {
    let current = true;
    const profile = result.combined ? { combined: true } : { riotId: `${result.gameName}#${result.tagLine}`, platform: result.platform };
    const load = async () => {
      for (let start = 0; current && start < matches.length; start += RATINGS_PER_REQUEST) {
        const part = matches.slice(start, start + RATINGS_PER_REQUEST).map((m) => ({ id: m.matchId || m.id, champion: m.championKey }));
        const response = await api.post('/api/summoner/ratings', { ...profile, matches: part });
        if (current) {
          const afk = Object.fromEntries((response.afk || []).map((key) => [key, AFK]));
          setRatings((previous) => ({ ...previous, ...response.ratings, ...afk }));
        }
      }
    };
    load().catch(() => {}); // ohne Antwort bleiben die Wertungen leer
    return () => { current = false; };
  }, [matches, result, version]);
  const add = useCallback((m, detail) => {
    const player = playersOf(detail).find((p) => p.self && p.championKey === m.championKey);
    const rating = player && ratingOf(detail, player);
    if (rating) {
      setRatings((previous) => {
        const old = previous[ratingKey(m)];
        return old && (sameRating(old, rating) || knowsMore(old, rating)) ? previous : { ...previous, [ratingKey(m)]: rating };
      });
    }
  }, []);
  return useMemo(() => ({ of: (m) => ratings[ratingKey(m)], add }), [ratings, add]);
}

/** Typische Streuung der Wertung desselben Spielers von Spiel zu Spiel, gemessen 16.12.2026 (docs/summoner-wertung.md). */
const GAME_SPREAD = 1.75;

const AVERAGE_TIP = `Mittel der RiftLens-Wertung je Spiel (0 bis 10), 5 = üblich.
±: So weit kann der Schnitt bei so vielen Spielen allein durch Zufall abweichen (95 %).
Spiele ohne gespeicherte Werte, Arena, Remakes, Abbrüche und Spiele, in denen du AFK warst, fehlen.`;

/** Kachel „Ø Wertung“ über die gespeicherten Spiele der Auswahl, ohne Rollenausgleich und mit Zufallsbereich. */
export function RatingKpi({ matches, ratings }) {
  const rated = matches.filter((m) => !m.remake);
  const values = rated.map((m) => ratings.of(m)).filter((r) => r && !r.afk).map((r) => Math.max(0, Math.min(10, r.score - r.shift)));
  const average = values.length ? values.reduce((sum, v) => sum + v, 0) / values.length : null;
  return html`<div class="kpi" title=${AVERAGE_TIP}>
    <strong class=${average === null ? '' : `match-average ${scoreTier(average)}`}>${average === null ? '–' : html`${decimal(average)} <small
      class="muted">±${decimal((1.96 * GAME_SPREAD) / Math.sqrt(values.length))}</small>`}</strong>
    <span>Ø Wertung aus ${values.length} von ${rated.length}</span></div>`;
}
