// Draft-Tab: eigene Bilanz gegen den Lane-Gegner (nur eigene Konten aus dem Cache).
import { html, useEffect, useState } from '/vendor/htm-preact.js';
import { percent, useAdvancedTips, winRateTone, api } from './core.js';

/**
 * Eigene Matchup-Bilanz aus den gespeicherten Matches des eigenen Kontos (Summoner-Tab). Nur lesen, kein Riot-Abruf
 * und keine Daten anderer Spieler: Gezeigt werden allein deine Ergebnisse gegen die Champions auf dem Brett.
 */
export function useOwnMatchups() {
  const [own, setOwn] = useState(null);
  useEffect(() => {
    api.get('/api/summoner/own').then(setOwn).catch(() => setOwn(null));
  }, []);
  return own;
}

const OWN_SOURCE = "Gezählt werden Spiele auf Summoner's Rift gegen den direkten Lane-Gegner, ohne Remakes; "
  + 'neue Spiele kommen mit der nächsten Abfrage im Summoner-Tab dazu.';

function record(games, wins) {
  return games ? `${wins}S ${games - wins}N` : '–';
}

const ownTone = (games, wins) => winRateTone(games ? wins / games : 0.5);

/** Zuletzt aus dem Client-Abgleich bekannter eigener Champion (auf Modulebene, übersteht auch einen Tab-Wechsel). */
let rememberedLocalChampion = null;

/**
 * Eigener Champion auf dem Brett laut Client-Abgleich. Nach dem Ende der Champion-Auswahl (Spielstart) fehlt der
 * eigene Platz in den Hinweisen; dann gilt der zuletzt bekannte, solange er noch im eigenen Team steht. So bleibt die
 * eigene Bilanz am Lane-Gegner auch nach allen Picks stehen.
 */
export function localChampionOf(ally, hints) {
  const localIndex = hints.findIndex((h) => h && h.local);
  if (localIndex >= 0) {
    rememberedLocalChampion = ally[localIndex]?.champion || null;
    return rememberedLocalChampion;
  }
  return rememberedLocalChampion && ally.some((s) => s && s.champion === rememberedLocalChampion) ? rememberedLocalChampion : null;
}

/** Feste oder von der Analyse (`slots`) gezeigte Rolle eines Platzes, sonst null. */
function slotRole(slots, team, slot) {
  return slot && (slot.role || (slots?.[team] || []).find((s) => s.champion === slot.champion)?.role) || null;
}

/**
 * Eigene Rolle in „Dein Team“, oder null: aus dem Client-Abgleich (Platz des eigenen Champions), sonst aus dem geladenen
 * Archiv-Draft (dort beim Speichern gemerkt), sonst aus der unter „Beste Picks“ gewählten Rolle fürs eigene Team.
 */
export function ownRoleOf(view, slots, localChampion) {
  const mySlot = localChampion ? view.ally.find((s) => s && s.champion === localChampion) || null : null;
  // Von Hand gesetzt („Das bin ich“ im geladenen Draft) geht vor dem Client-Abgleich, der noch einen früheren Pick kennen kann.
  return view.loadedDraft?.ownRole || slotRole(slots, 'ally', mySlot) || (view.side === 'ally' && view.role) || null;
}

/**
 * Kontext für die eigene Bilanz am Brett und an den Vorschlägen, oder null ohne eigenes Konto (Rolle: `ownRoleOf`).
 * Mit `anyRole` (Draft-Option „Bilanz unabhängig der Rolle“, Standard aus) bleibt die Bilanz nicht auf die eigene Rolle
 * beschränkt: Sie steht an jedem Gegner und an Vorschlägen jeder Rolle und zählt auch Spiele, in denen der Gegner auf einer anderen Position stand (`matchups.any`); der eigene Champion bleibt der der echten Rolle.
 */
export function ownLaneOf(own, view, result, localChampion, anyRole = false) {
  if (!own || !own.accounts || own.accounts.length === 0 || !own.matchups) {
    return null;
  }
  const role = ownRoleOf(view, result?.slots, localChampion);
  const enemyByRole = new Map();
  view.enemy.forEach((slot) => {
    const r = slotRole(result?.slots, 'enemy', slot);
    if (r) {
      enemyByRole.set(r, slot.champion);
    }
  });
  // Eigener Champion: aus dem Client-Abgleich, sonst der Pick aus „Dein Team“ auf der eigenen Rolle (z. B. geladener Draft).
  const manual = Boolean(view.loadedDraft?.ownRole);
  const mySlot = role && (manual || !localChampion) ? view.ally.find((s) => s && slotRole(result?.slots, 'ally', s) === role) : null;
  const champion = manual ? mySlot?.champion || null : localChampion || mySlot?.champion || null;
  return { role: anyRole ? null : role, champion, enemyByRole, vs: anyRole ? own.matchups.any || own.matchups.vs : own.matchups.vs, accounts: own.accounts.map((a) => a.riotId).join(', ') };
}

/**
 * Eigene Bilanz mit `champion` gegen den Gegner auf `role`, oder null ohne Gegner dort. Ist die eigene Rolle bekannt,
 * zählt nur sie.
 */
export function ownLaneMatch(ownLane, champion, role) {
  if (!ownLane || (ownLane.role && role !== ownLane.role)) {
    return null;
  }
  const enemy = ownLane.enemyByRole.get(role);
  if (!enemy) {
    return null;
  }
  const vs = ownLane.vs[enemy];
  return { enemy, mine: vs ? vs.champions.find((c) => c.key === champion) || null : null };
}

/** Kurze Bilanz eines Vorschlags gegen seinen Lane-Gegner („Du 4:1“); `empty` steht ohne eigene Spiele. */
export function OwnPickRecord({ match, champion, data, empty = null }) {
  if (!match) {
    return empty;
  }
  const name = (key) => data.championByKey.get(key)?.name || `Champion ${key}`;
  const { mine, enemy } = match;
  if (!mine) {
    return empty && html`<span class="muted" data-tip=${`Noch keine eigenen Spiele mit ${name(champion)} gegen ${name(enemy)}`}>${empty}</span>`;
  }
  const kda = mine.deaths ? ((mine.kills + mine.assists) / mine.deaths).toFixed(2) : 'Perfekt';
  return html`<span class="own-record" data-tip=${`Deine Bilanz mit ${name(champion)} gegen ${name(enemy)}: ${record(mine.games, mine.wins)} (${percent(mine.wins / mine.games, 0)}), KDA ${kda}. ${OWN_SOURCE}`}>
    Du <b class=${ownTone(mine.games, mine.wins)}>${mine.wins}:${mine.games - mine.wins}</b></span>`;
}

/** Gesamtbilanz gegen den eigenen Lane-Gegner am Platz des Gegners, im Tooltip alle eigenen Champions dagegen. */
export function OwnLaneRecord({ ownLane, champion, data }) {
  const advancedTips = useAdvancedTips();
  const name = (key) => data.championByKey.get(key)?.name || `Champion ${key}`;
  const vs = ownLane.vs[champion];
  // In Klammern deine Bilanz mit deinem eigenen Champion genau gegen diesen Gegner, „(0:0)“ ohne Spiele.
  const mine = ownLane.champion ? vs?.champions.find((c) => c.key === ownLane.champion) || { games: 0, wins: 0 } : null;
  const mineText = mine ? html` (<b class=${ownTone(mine.games, mine.wins)}>${mine.wins}:${mine.games - mine.wins}</b>)` : null;
  if (!vs || !vs.games) {
    // Ganz ohne Spiele gegen den Gegner nur der Strich, ohne Klammer (Nutzerwunsch).
    return html`<span class="own-record muted" data-tip=${advancedTips ? `Noch keine eigenen Spiele gegen ${name(champion)} als Lane-Gegner (Konten: ${ownLane.accounts})` : undefined}>Deine Bilanz –</span>`;
  }
  // Tooltip immer (auch ohne „Show Advanced Tooltips“): alle eigenen Champions gegen diesen Gegner mit ihren Werten.
  // Kompakt (Nutzerwunsch): nur „Champion: Siege:Niederlagen“, ohne Winrate und KDA, alphabetisch nach Namen.
  const list = vs.champions.map((c) => ({ label: name(c.key), c }))
    .sort((a, b) => a.label.localeCompare(b.label, 'de'))
    .map(({ label, c }) => `${label}: ${c.wins}:${c.games - c.wins}`).join('\n');
  const tip = `Deine Champions gegen ${name(champion)}:\n${list}`
    + (advancedTips ? `\n\nGesamt ${record(vs.games, vs.wins)} (${percent(vs.wins / vs.games, 0)}). Konten: ${ownLane.accounts}. ${OWN_SOURCE}` : '');
  return html`<span class="own-record" data-tip=${tip}>
    Deine Bilanz <b class=${ownTone(vs.games, vs.wins)}>${vs.wins}:${vs.games - vs.wins}</b>${mineText}</span>`;
}
