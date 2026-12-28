// Draft-Tab: gemeinsame Konstanten, Formatierung und Brett-Helfer (ohne Zustand, ohne Anfragen).
import { html } from '/vendor/htm-preact.js';
import { store, percent, number, ROLES } from './core.js';
import { Icon } from './ui.js';

/** Meldet dem Archiv, dass sich gespeicherte Drafts geändert haben: Es lädt seine Liste neu. */
export const bumpDraftArchive = () => store.set({ draftArchiveRev: (store.get().draftArchiveRev || 0) + 1 });

/** Position in Top, Jungle, Mid, Bot, Support; unbekannte Rollen ans Ende. */
export const roleOrder = (role) => {
  const i = ROLES.findIndex((r) => r.value === role);
  return i < 0 ? ROLES.length : i;
};
/** Spalte der Analyse-Tabellen: Änderung der Winrate deines Teams in Prozentpunkten, beim Gegner mit umgekehrtem Vorzeichen. */
export const DELTA_TITLE = 'Δ Team-WR';
/** Kurzer Kopf der Δ-Spalte in den schmalen Tabellen „Champions & Synergien“ (Bedeutung im Tooltip der Spalte). */
export const SHORT_DELTA = 'Δ WR';
/** Tooltip zu „Δ Team-WR“ je Tabelle: was gemessen wird, dazu die gemeinsame Lesart. */
const DELTA_BASIS = {
  champion: 'Stärke des Champions auf seiner Rolle gegenüber dem Durchschnitt des Rang-Bereichs.',
  duo: 'Synergie: wie viel besser die beiden zusammen gewinnen, als ihre Einzelstärke erwarten lässt.',
  matchup: 'Wie dein Champion gegen diesen Gegner abschneidet, über die übliche Stärke beider hinaus.',
};
/** Die Frage hinter jedem der drei Bausteine der Siegchance; immer als Tooltip, damit die Namen klar bleiben. */
/**
 * Die drei Bereiche der Bewertung: `field` ist ihr Feld in Analyse und Vorschlägen, `single` die Beschriftung für einen
 * einzelnen Pick, `column` und `detail` ergänzen die Frage im Tooltip der Tabelle bzw. der Winrate-Anzeige.
 */
export const RATING_PARTS = [
  { field: 'championRating', label: 'Champions', single: 'Champion', question: 'Wie gut ist der Pick vom Powerlevel her, ist er blind pickable?',
    column: 'Beitrag der Champion-Stärke.', detail: 'Allgemeine Stärke der Champions auf ihren Rollen' },
  { field: 'duoRating', label: 'Synergien', single: 'Synergien', question: 'Passt er zu den anderen Champions im Team?',
    column: 'Beitrag der Synergien mit dem eigenen Team.', detail: 'Eigene Team-Synergien minus die des Gegners' },
  { field: 'matchupRating', label: 'Matchups', single: 'Matchups', question: 'Wie gut ist der Champion gegen die Gegner?',
    column: 'Beitrag der Matchups gegen den Gegner.', detail: 'Alle Paarungen eigener Champions gegen gegnerische' },
];
/** Vierter Baustein mit „Mastery einrechnen“: gilt nur für deinen eigenen Pick bzw. Vorschläge auf deiner Rolle. */
const MASTERY_PART = { field: 'masteryRating', label: 'Mastery', single: 'Mastery', question: 'Wie geübt bist du auf dem Champion?',
  column: 'Beitrag deiner Mastery Points (alle eigenen Konten).', detail: 'Nur dein eigener Pick, nach deinen Mastery Points' };
/** Bausteine einer Analyse oder Vorschlagsliste; `withMastery`: ob deine Mastery Points darin stecken. */
export const ratingParts = (withMastery) => (withMastery ? [...RATING_PARTS, MASTERY_PART] : RATING_PARTS);
export const deltaTip = (kind) => `${DELTA_BASIS[kind]} Angabe als Änderung der erwarteten Winrate deines Teams in Prozentpunkten: `
  + 'Grün hilft dir, Rot schadet dir. Werte des Gegners zählen mit umgekehrtem Vorzeichen.';
export const TEAM_SIZE = 5;
export const MAX_BANS = 10;
export const TOP_PICKS = 5;
export const MAX_TABLE_ROWS = 40;

export const AUTO_MIN_GAMES = 'auto';
/** Ohne „Spiele“: Die Auswahl steht hinter der Beschriftung „Games“ und muss neben „Draft leeren“ in die Zeile passen. */
export const MIN_GAMES = [0, 1000, 2500, 4300, 10000, 25000].map((n) => ({ value: String(n), label: `ab ${number(n)}` }));
/** Pickrate auf der Rolle in Prozent; „Auto“ ist der Standard des Backends. */
export const MIN_PICK_RATES = [0.25, 0.5, 1, 1.5, 2, 3].map((p) => ({ value: String(p / 100), label: `ab ${p} %` }));
/** Eine Profil-Aussage über ein Team braucht mehr als ein oder zwei Picks. */
export const MIN_PICKS_FOR_PROFILE = 3;
/** Kennzeichnet dieses Fenster, damit das Backend nur seine eigenen überholten Anfragen abbricht. */
export const CLIENT_ID = crypto.randomUUID();

export const DEFAULTS = {
  ally: Array(TEAM_SIZE).fill(null), enemy: Array(TEAM_SIZE).fill(null), bans: [],
  side: 'ally', role: '', minGames: AUTO_MIN_GAMES, minPickRate: AUTO_MIN_GAMES, ignoreChampionWinRates: false, rarePicks: false,
  tab: 'picks', picker: null, avoidPicker: false, favoritePicker: false, favoritesOnly: false,
  // Paare mit wenigen Spielen nach ähnlichen Champions schätzen (Draft-Option, Standard an, wirkt nur bei Emerald+).
  // Ältere gespeicherte Ansichten kennen das Feld nicht: immer mit „!== false“ prüfen.
  similarChampions: true,
  // Eigene Bilanz an jedem Gegner und jeder Rolle statt nur auf der eigenen Rolle (Draft-Option, Standard aus).
  ownAnyRole: false,
  // Deine Mastery Points in Siegchance und Vorschläge einrechnen (Draft-Option, Standard aus).
  mastery: false,
  // Sperren eines aus dem Archiv geladenen Serienspiels ({ seriesId, label, game, locked }); null = keine.
  fearlessContext: null, archiveMode: 'drafts',
  // Aus „Drafts“ geladener Eintrag ({ id, ally, enemy, ownRole }), dessen Rollen sich überschreiben lassen; null = keiner.
  loadedDraft: null,
};

const isSwitch = (value) => typeof value === 'boolean';
const isChoice = (choices) => (value) => value === AUTO_MIN_GAMES || choices.some((c) => c.value === value);
/** Felder der Draft-Ansicht, die einen Neustart überdauern, je mit der Prüfung ihrer Werte. Das Brett gehört nicht dazu. */
const SAVED_OPTIONS = {
  minPickRate: isChoice(MIN_PICK_RATES), minGames: isChoice(MIN_GAMES), ignoreChampionWinRates: isSwitch, similarChampions: isSwitch,
  rarePicks: isSwitch, favoritesOnly: isSwitch, ownAnyRole: isSwitch, mastery: isSwitch,
};

/** Draft-Optionen aus einer Ansicht oder einem gespeicherten Stand; fehlende und ungültige Werte ergeben den Standard. */
export const draftOptionsOf = (source) => Object.fromEntries(Object.entries(SAVED_OPTIONS)
  .map(([key, valid]) => [key, valid(source?.[key]) ? source[key] : DEFAULTS[key]]));

/** Winrate-Anteil eines Rating-Werts in Prozentpunkten. */
export const impact = (rating) => (1 / (1 + 10 ** (-rating / 400)) - 0.5) * 100;
export const signed = (value, decimals = 1) => {
  // Erst runden: Sonst erscheint ein winziger negativer Wert als "−0.0".
  const rounded = Number(value.toFixed(decimals));
  return `${rounded >= 0 ? '+' : '−'}${Math.abs(rounded).toFixed(decimals)}`;
};
export const impactText = (rating) => signed(impact(rating));
/** Wie `impactText`; „–“, wenn der Baustein für diesen Pick nicht gilt (Mastery bei Rollen deiner Mitspieler). */
export const partText = (rating) => (rating === null || rating === undefined ? '–' : impactText(rating));
export const toneOf = (value) => (value >= 0.05 ? 'good' : value <= -0.05 ? 'bad' : '');
export const count = (games) => number(Math.round(games));
/** Kurze Spielzahl für schmale Tabellen („34k“, „1.4M“); die genaue Zahl steht im Tooltip. */
const shortCount = (games) => (games >= 1e6 ? `${(games / 1e6).toFixed(1)}M` : games >= 1e4 ? `${Math.round(games / 1e3)}k`
  : games >= 1e3 ? `${(games / 1e3).toFixed(1)}k` : count(games));
export const GamesCell = ({ games }) => html`<td class="muted" data-tip=${`${count(games)} Spiele`}>${shortCount(games)}</td>`;
/** Beschriftung von „Auto“: bei gängigen Picks die Standard-Pickrate, sonst die absoluten Mindestspiele. */
export const autoLabel = (result, rarePicks) => {
  if (!result || Boolean(result.minPickRate === 0) !== Boolean(rarePicks)) {
    return 'Auto';
  }
  // Kurz gehalten: Die breiteste Option bestimmt die Breite der Auswahl neben „Optionen“.
  return rarePicks ? `Auto ${number(result.minGames)}` : `Auto ${percent(result.defaultMinPickRate, 2)}`;
};

/** So lange muss ein vollständiger Draft unverändert bleiben, bevor er ins Archiv geht (Zeit für Korrekturen). */
export const ARCHIVE_DELAY_MS = 10000;

/** Kennung der Champions je Seite; null, solange nicht alle zehn feststehen. Rollen, Reihenfolge und Bans zählen nicht. */
export function completeDraftKey(view) {
  if (!view) {
    return null;
  }
  const ally = view.ally.filter(Boolean);
  const enemy = view.enemy.filter(Boolean);
  if (ally.length < TEAM_SIZE || enemy.length < TEAM_SIZE) {
    return null;
  }
  const ids = (team) => team.map((s) => s.champion).sort((a, b) => a - b);
  return JSON.stringify([ids(ally), ids(enemy)]);
}

/**
 * Auto-Rollen, die das Brett für Picks ohne feste Rolle zeigt (Champion → Rolle), nur zum Sortieren Top bis Support.
 * Leer, wenn keine Analyse vorliegt oder sie nicht zu genau diesen zehn Champions gehört.
 */
export function shownRolesOf(view, slots) {
  const board = completeDraftKey(view);
  const ids = (team) => (slots?.[team] || []).map((s) => s.champion).sort((a, b) => a - b);
  if (!slots || board === null || JSON.stringify([ids('ally'), ids('enemy')]) !== board) {
    return {};
  }
  const shown = {};
  ['ally', 'enemy'].forEach((team) => slots[team].forEach((s) => {
    const slot = view[team].find((x) => x && x.champion === s.champion);
    if (slot && !slot.role && s.role) {
      shown[s.champion] = s.role;
    }
  }));
  return shown;
}

/**
 * Kachel für einen Modus des Drafts (Fearless-Serie, Client-Abgleich): Titel, Stand in einer Zeile und ein Schalter-Symbol.
 * Beide Modi verändern, woher das Brett kommt bzw. was darauf erlaubt ist; deshalb stehen sie groß und nebeneinander
 * unter den Bans statt als kleine Schalter zwischen den Filtern.
 */
export function ModeTile({ kind, icon, title, status, on, live = false, tip, onClick }) {
  return html`<button type="button" class=${`draft-mode ${kind} ${on ? 'on' : ''} ${live ? 'live' : ''}`} role="switch" aria-checked=${on}
    data-tip=${tip} onClick=${onClick}>
    <span class="draft-mode-icon"><${Icon} name=${icon} size=${18} /></span>
    <span class="draft-mode-text"><strong>${title}</strong><span class="draft-mode-status">${status}</span></span>
    <span class="draft-mode-switch" aria-hidden="true"></span>
  </button>`;
}

export const NO_PICKER_LOCKS = new Map(); // Auswahl ohne Fearless-Sperren (Marvins-Liste)

export const NO_OWN = { role: null, champion: null }; // ohne eigenen Platz: keine Markierung am Brett

/** Plätze eines gespeicherten Drafts fürs Brett; unbekannte Champions fallen weg, `skip` wird zum freien Platz. */
export function boardSlots(team, data, skip = null) {
  return [...team.filter((s) => data.championByKey.has(s.champion))
    .map((s) => (s.champion === skip ? null : { champion: s.champion, role: s.role || null })), ...Array(TEAM_SIZE).fill(null)]
    .slice(0, TEAM_SIZE);
}
