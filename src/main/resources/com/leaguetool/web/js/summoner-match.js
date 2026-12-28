// Aufgeklapptes Match im Summoner-Tab: Reiter, Teilnehmer-Tabellen je Team und der Klick auf einen Spielernamen.
// Team-Analyse, Timeline und Build liegen in eigenen Dateien.
import { html, useEffect, useState } from '/vendor/htm-preact.js';
import { useFetch, useViewState, useAdvancedTips, api, store, number, percent } from './core.js';
import { Icon, Img, Segmented, Spinner, Tag, ItemIcons, RuneIcons, SpellIcons } from './ui.js';
import { kda, shortNumber, duration, decimal, known, playersOf, teamTitle, ChampionIcon } from './summoner-match-base.js';
import { TeamAnalysis } from './summoner-analysis.js';
import { ChanceTab, CurveTab, LaneCompare, TimelineTab, timelineUrl } from './summoner-timeline.js';
import { BuildTab } from './summoner-build.js';

// Klick auf einen anderen Spieler (Match-Teilnehmer, Mitspieler) lädt nur so viele Matches, unabhängig von der Auswahl (Nutzerwunsch).
export const OTHER_PLAYER_COUNT = '20';

/** Gewählter Reiter und Unterauswahl; gelten für jedes Match (wie die übrigen Ansichts-Wahlen in `views`). */
const MATCH_VIEW = { chart: 'score', analysisTab: 'analysis', curveTab: 'lanes', laneMinute: 15, curves: null, chance: null, mark: null, focusSlots: null, eventTypes: ['kill', 'monster', 'building'] };

/**
 * Klick auf eine Wertung: Der Reiter „Wertung“ zeigt die Kurve, mit `slot` zuerst dessen Champion (`null` = der eigene).
 * Danach muss der Aufrufer noch den Reiter „Wertung“ (`score`) öffnen.
 */
export function showRatingTimeline(slot = null) {
  const views = store.get().views;
  store.set({ views: { ...views, 'summoner-match': { ...MATCH_VIEW, ...views['summoner-match'], chart: 'score', focus: slot } } });
}

const TABS = [
  { value: 'overview', label: 'Übersicht' },
  { value: 'build', label: 'Build' },
  { value: 'analysis', label: 'Team-Analyse' },
  { value: 'damage', label: 'DMG' },
  { value: 'defense', label: 'DEF & SUPP' },
  { value: 'lane', label: 'CS' },
  { value: 'vision', label: 'Vision' },
  { value: 'casts', label: 'Casts & Pings' },
  { value: 'lanes', label: 'LANE' },
  { value: 'gold', label: 'GOLD' },
  { value: 'xp', label: 'XP' },
  { value: 'cs', label: 'CS' },
  { value: 'score', label: 'Wertung' },
  { value: 'chance', label: 'Siegchance' },
  { value: 'timeline', label: 'Timeline' },
];
/**
 * Hauptreiter mit Unterreitern (Leiste darunter wie in der Timeline); der erste vorhandene Unterreiter steht im Hauptreiter.
 * `key` merkt in der Ansicht den zuletzt offenen Unterreiter.
 */
const GROUPS = [
  { key: 'analysisTab', label: 'Team-Analyse', sub: 'Analyse', members: ['analysis', 'damage', 'defense', 'lane', 'vision', 'casts'] },
  { key: 'curveTab', label: 'Verlauf', sub: 'Verlauf', members: ['lanes', 'gold', 'xp', 'cs'] },
];
/** Reiter mit einer Verlaufskurve (Timeline vom Backend). */
const CURVES = new Set(['score', 'gold', 'xp', 'cs']);
/** Reiter, die nur mit den erweiterten Werten etwas zeigen. */
const NEEDS_ADV = new Set(['damage', 'defense', 'lane', 'vision', 'casts']);

const OBJECTIVES = [
  ['tower', 'Türme'], ['inhibitor', 'Inhibitoren'], ['horde', 'Grubs'], ['riftHerald', 'Herald'], ['dragon', 'Drachen'],
  ['baron', 'Baron'], ['atakhan', 'Atakhan'],
];

const RATING_PARTS = [
  ['kda', 'KDA/Tode'],
  ['participation', 'Beteiligung'],
  ['damage', 'Schaden'],
  ['economy', 'Gold'],
  ['vision', 'Vision'],
  ['objectives', 'Objectives/Türme'],
  ['frontline', 'Tank/Heilung/CC'],
];

const RATING_ROLES = [['TOP', 'Top'], ['JUNGLE', 'Jungle'], ['MIDDLE', 'Mid'], ['BOTTOM', 'ADC'], ['UTILITY', 'Support']];

/** Mid, ADC und Support: Tank/Heilung/CC kommt zu den 100 % dazu und zählt nur über 5. */
const isBonus = (weights, key) => key === 'frontline' && Object.values(weights).reduce((sum, w) => sum + w, 0) > 100;
const weightText = (weights, key) => (weights[key] ? `${weights[key]} %${isBonus(weights, key) ? ' Bonus' : ''}` : '–');

/**
 * Überschrift „Wertung“ mit der Tabelle der Faktoren. Gewichte und Üblich kommen aus den Wertungen des Matches; ohne
 * Positionen (ARAM, URF) gibt es nur eine Spalte für alle.
 */
function RatingHelp({ match }) {
  const players = playersOf(match);
  const roles = RATING_ROLES.map(([position, name]) => {
    const player = players.find((p) => p.position === position && match.ratings[p.slot]);
    return player ? [name, match.ratings[player.slot]] : null;
  }).filter(Boolean);
  const first = Object.values(match.ratings)[0];
  const sameWeights = roles.every(([, r]) => RATING_PARTS.every(([key]) => r.weights[key] === first.weights[key]));
  const columns = roles.length === 0 || sameWeights ? [['Alle', first]] : roles;
  return html`<span class="rating-help" tabindex="0" data-tip="So entsteht die Wertung">Wertung<div class="tip-content" hidden><div class="tip-wide">
    <table class="rating-weights"><thead><tr><th>Teilwert</th>${columns.map(([name]) => html`<th key=${name}>${name}</th>`)}</tr></thead>
      <tbody>${RATING_PARTS.filter(([key]) => columns.some(([, r]) => r.weights[key] > 0)).map(([key, name]) => html`<tr key=${key}>
        <td>${name}</td>${columns.map(([role, r]) => html`<td key=${role}>${weightText(r.weights, key)}</td>`)}</tr>`)}
        <tr><td>Üblich bei dieser Dauer</td>${columns.map(([role, r]) => html`<td key=${role}>${decimal(r.typical, 2)}</td>`)}</tr></tbody></table>
  </div></div></span>`;
}

const PINGS = {
  allIn: 'All-in', assistMe: 'Hilfe', basic: 'Ping', command: 'Befehl', danger: 'Gefahr', enemyMissing: 'Gegner fehlt',
  enemyVision: 'Gegnerische Vision', getBack: 'Zurück', hold: 'Warten', needVision: 'Brauche Vision', onMyWay: 'Bin unterwegs',
  push: 'Pushen', retreat: 'Rückzug', visionCleared: 'Vision entfernt',
};

const MULTIKILLS = { 2: 'Double', 3: 'Triple', 4: 'Quadra', 5: 'Penta' };

/**
 * Alle Teilnehmer eines Matches wie bei op.gg: beide Teams (Arena: Duos nach Platzierung) in Reitern. Daten aus dem
 * Cache, fehlt das Match dort, lädt das Backend es einmal nach. Ein Klick auf einen Namen fragt dessen aktuelle Riot-ID
 * ab und öffnet sein Profil. Die Timeline wird erst mit ihrem Reiter (oder „Build“) geladen. `onLoaded` bekommt das Match.
 */
export function MatchDetail({ id, data, onSearch, tab: chosenTab, onTab, onLoaded = null }) {
  const { data: match, error, loading } = useFetch(`/api/summoner/match/${encodeURIComponent(id)}`);
  const [opening, setOpening] = useState(null);
  const [openError, setOpenError] = useState(null);
  const [view, setView] = useViewState('summoner-match', MATCH_VIEW);
  const advanced = Boolean(match && playersOf(match).some((p) => p.adv));
  // Die CS-Differenzen im Reiter CS stehen nur in der Timeline; ohne erweiterte Werte gibt es den Reiter nicht zu sehen.
  const laneTimeline = useFetch(chosenTab === 'lane' && advanced ? timelineUrl(id) : null);
  const advancedTips = useAdvancedTips(); // Tooltip am Namen nur bei „Show Advanced Tooltips“ (Nutzerwunsch)
  useEffect(() => {
    if (match && onLoaded) {
      onLoaded(match);
    }
  }, [match]);
  if (loading && !match) {
    return html`<div class="match-detail"><${Spinner} /></div>`;
  }
  if (error || !match) {
    return html`<div class="match-detail"><p class="muted">${error?.message || 'Teilnehmer nicht verfügbar.'}</p></div>`;
  }
  const openProfile = async (p) => {
    setOpening(p.slot);
    setOpenError(null);
    try {
      const r = await api.get(`/api/summoner/match/${encodeURIComponent(id)}/player/${p.slot}`);
      onSearch(r.riotId, r.platform, OTHER_PLAYER_COUNT, 'player');
    } catch (e) {
      // Abgebrochen (409): kein Fehlertext, der Nutzer hat es selbst beendet.
      if (e.status !== 409) {
        setOpenError(e.message);
      }
    } finally {
      setOpening(null);
    }
  };
  // Team-Analyse vergleicht genau zwei Seiten; in der Arena fehlt der Reiter.
  const tabs = match.arena || match.teams.length > 2 ? TABS.filter((t) => t.value !== 'analysis' && t.value !== 'lanes') : TABS;
  const tab = tabs.some((t) => t.value === chosenTab) ? chosenTab : 'overview';
  // Oben stehen die Hauptreiter, darunter die Unterreiter der Gruppe; wer eine Gruppe verlässt und zurückkehrt, landet wieder im zuletzt offenen Unterreiter.
  const groups = GROUPS.map((g) => {
    const subs = tabs.filter((t) => g.members.includes(t.value)).map((t) => (t.value === 'analysis' ? { ...t, label: 'Überblick' } : t));
    return { ...g, subs, head: subs[0]?.value };
  }).filter((g) => g.subs.length > 0);
  const groupOf = (value) => groups.find((g) => g.members.includes(value));
  const current = groupOf(tab);
  const mainTabs = tabs.filter((t) => !groupOf(t.value) || groupOf(t.value).head === t.value)
    .map((t) => (groupOf(t.value) ? { value: t.value, label: t.value === 'analysis' || groupOf(t.value).key !== 'analysisTab' ? groupOf(t.value).label : 'Werte' } : t));
  const mainValue = current ? current.head : tab;
  const openMain = (value) => {
    const g = groups.find((group) => group.head === value);
    onTab(g && g.subs.some((t) => t.value === view[g.key]) ? view[g.key] : value);
  };
  const pickSub = (value) => {
    setView({ [current.key]: value, mark: null });
    onTab(value);
  };

  let content;
  if (tab === 'analysis') {
    content = html`<${TeamAnalysis} match=${match} data=${data} />`;
  } else if (CURVES.has(tab)) {
    // `key`: Jede Kurve hat ihre eigene Auswahl und eigene Punkte, sonst übernähme sie die der vorigen.
    content = html`<${CurveTab} key=${tab} id=${id} match=${match} data=${data} view=${view} setView=${setView} kind=${tab} />`;
  } else if (tab === 'lanes') {
    content = html`<${LaneCompare} id=${id} match=${match} data=${data} view=${view} setView=${setView}
      onJump=${(kind, slots, seconds) => { setView({ curveTab: kind, mark: seconds, focusSlots: slots }); onTab(kind); }} />`;
  } else if (tab === 'chance') {
    content = html`<${ChanceTab} id=${id} match=${match} data=${data} view=${view} setView=${setView} />`;
  } else if (tab === 'timeline') {
    content = html`<${TimelineTab} id=${id} match=${match} data=${data} view=${view} setView=${setView} />`;
  } else if (tab === 'build') {
    content = html`<${BuildTab} id=${id} match=${match} data=${data} />`;
  } else if (NEEDS_ADV.has(tab) && !advanced) {
    content = html`<p class="muted match-unavailable">Erweiterte Werte nicht verfügbar</p>`;
  } else {
    let columns = columnsFor(tab, match, data, advancedTips, laneTimeline, onTab);
    // Außer in der Übersicht stehen die Werte mittig unter ihren Überschriften; Balkenspalten bleiben links (Nutzerwunsch).
    if (tab !== 'overview') {
      columns = columns.map((c) => (c.bar ? c : { ...c, cls: `${c.cls || ''} mc-center` }));
    }
    content = match.teams.map((team, index) => html`<${TeamTable} key=${`${tab}-${index}`} match=${match} team=${team} data=${data}
      columns=${columns} wide=${tab === 'lane'} opening=${opening} openProfile=${openProfile} advancedTips=${advancedTips} />`);
  }

  return html`<div class="match-detail">
    <div class="match-tabs"><${Segmented} label="Match-Ansicht" value=${mainValue} options=${mainTabs} onChange=${openMain} /></div>
    ${current ? html`<div class="match-subtabs"><${Segmented} label=${current.sub} value=${tab} options=${current.subs} onChange=${pickSub} /></div>` : null}
    ${openError ? html`<p class="bad small">${openError}</p>` : null}
    ${content}
    ${tab === 'lane' && laneTimeline.error ? html`<p class="muted small">CS-Differenzen: ${laneTimeline.error.message || 'Timeline nicht verfügbar.'}</p>` : null}
  </div>`;
}

/** Mindestbreite im Reiter CS: lange Spiele haben mehr Differenz-Spalten, dann scrollt die Ansicht notfalls. */
const wideWidth = (columns) => 130 + columns.reduce((sum, c) => sum + (c.cls?.includes('mc-diff') ? 34 : 44), 0);

/** Teamkopf und Tabelle eines Teams; Champion und Name stehen in jedem Reiter in denselben, gleich breiten Spalten. */
function TeamTable({ match, team, data, columns, wide, opening, openProfile, advancedTips }) {
  const objectives = OBJECTIVES.filter(([key]) => team.objectives[key] > 0).map(([key, label]) => `${label} ${team.objectives[key]}`);
  return html`<div class=${`match-team ${team.win ? 'win' : 'loss'}`}>
    <div class="match-team-head">
      <strong>${team.win ? 'Sieg' : 'Niederlage'}</strong><span class="muted">${teamTitle(match, team)}</span>
      <span class="muted">${team.kills} Kills · ${shortNumber(team.gold)} Gold${objectives.length ? ` · ${objectives.join(' · ')}` : ''}</span>
      ${team.bans.length ? html`<span class="match-bans" data-tip="Bans"><${Icon} name="x" size=${12} />${team.bans.map((key) => {
        const c = data.championByKey.get(key);
        return c ? html`<${Img} key=${key} src=${c.icon} size=${20} cls="round" tip=${c.name} />` : null;
      })}</span>` : null}
    </div>
    <table class=${`data match-players${wide ? ' wide' : ''}`}
      style=${wide ? { minWidth: `${Math.max(700, wideWidth(columns))}px` } : undefined}>
      <thead><tr><th class="mc-champ">Champion</th><th class="mc-name">Spieler</th>
        ${columns.map((c) => html`<th key=${c.key} class=${c.cls || ''} data-tip=${c.tip}>${c.label}</th>`)}</tr></thead>
      <tbody>${team.players.map((p) => html`<tr key=${p.slot} class=${p.self ? 'self' : ''}>
        <td class="mc-champ"><span class="match-player-champ">
          <span class="match-champ-icon"><${ChampionIcon} data=${data} player=${p} size=${32} /><small>${p.level}</small></span>
          <span class="match-player-loadout"><${SpellIcons} data=${data} keys=${p.spells} size=${15} /><${RuneIcons} data=${data} ids=${p.runes} size=${15} /></span>
        </span></td>
        <td class="match-player-name">${p.bot ? html`<span class="muted">KI-Spieler</span>`
          : p.self ? html`<strong title=${p.name}>${p.name}</strong>`
          : html`<button type="button" class="mate-link" disabled=${opening !== null} onClick=${() => openProfile(p)} aria-label=${`${p.name || 'Unbekannt'}#${p.tag}`}
              data-tip=${advancedTips ? `Profil dieses Spielers abfragen (letzte ${OTHER_PLAYER_COUNT} Matches)` : undefined}>${p.name || 'Unbekannt'}<span class="muted">#${p.tag}</span>${opening === p.slot ? html` <${Spinner} small />` : null}</button>`}
          ${p.own && !p.self ? html`<${Tag} kind="soft">Mein Konto<//>` : null}</td>
        ${columns.map((c) => html`<td key=${c.key} class=${c.cls || ''}>${c.cell(p)}</td>`)}
      </tr>`)}</tbody>
    </table>
  </div>`;
}

/** Zahl mit Balken relativ zum höchsten Wert des Matches. */
function BarValue({ value, max, tip, tone = '' }) {
  return html`<span class="match-damage" data-tip=${tip}>
    <small class=${tone}>${known(value)}</small><span class="match-damage-bar"><span style=${{ width: `${((value || 0) / max) * 100}%` }}></span></span></span>`;
}

const DAMAGE_TYPES = [['damagePhysical', 'physisch', 'var(--dmg-physical)'], ['damageMagic', 'magisch', 'var(--dmg-magic)'],
  ['damageTrue', 'absolut', 'var(--dmg-true)']];

function DamageSplit({ adv }) {
  const values = DAMAGE_TYPES.map(([key]) => adv?.[key]);
  const sum = values.reduce((total, v) => total + (v || 0), 0);
  if (!sum) {
    return '–';
  }
  const text = DAMAGE_TYPES.map(([, label], i) => `${label} ${known(values[i])}`).join(' · ');
  return html`<span class="match-split" data-tip=${text} role="img" aria-label=${text}>
    ${DAMAGE_TYPES.map(([key, , color], i) => html`<span key=${key} style=${{ width: `${((values[i] || 0) / sum) * 100}%`, background: color }}></span>`)}
  </span>`;
}

/** Farbstufe einer Wertung. */
export const scoreTier = (score) => (score < 2.5 ? 'low' : score < 5 ? 'weak' : score < 7.5 ? 'solid' : 'top');

/** Anstelle einer Wertung: Der Spieler war laut Riot AFK. */
export const AFK = { afk: true };

/** Wertung eines Spielers im Match, {@link AFK} oder nichts (Match nicht bewertbar). */
export const ratingOf = (match, player) => match.ratings?.[player.slot]
  || (player.afk && Object.keys(match.ratings || {}).length > 0 ? AFK : undefined);

const CHECK_NAMES = {
  KDA: 'KDA: (K+A) / (Tode + 1)', DEATHS: 'Tode', KILLS_ASSISTS: 'Kills + Assists', BALANCE: 'Kill-Bilanz', ASSISTS: 'Assists',
  PARTICIPATION: 'Beteiligung in %', DAMAGE: 'Schaden an Champions', GOLD: 'Gold', VISION: 'Vision Score',
  OBJECTIVE_DAMAGE: 'Schaden an Objectives', TURRETS: 'Turm-Beteiligungen', MONSTERS: 'Team-Anteil Monster in %', TANK: 'Erlitten + verhindert',
  HEAL: 'Heilung + Schilde', CONTROL: 'CC-Zeit (s)',
};
/** Ganze Zahlen ohne Nachkommastellen, kleine Verhältnisse mit zwei; Beteiligung und Team-Anteil in Prozent. */
const checkValue = (check, value) => (check.metric === 'PARTICIPATION' || check.metric === 'MONSTERS' ? number(Math.round(value * 100))
  : value >= 100 ? number(Math.round(value)) : decimal(value, Number.isInteger(value) ? 0 : 2).replace('-', '−'));
const signedDecimal = (value) => `${value > 0 ? '+' : value < 0 ? '−' : ''}${decimal(Math.abs(value), 2)}`;
/** Grün für Gewinn, rot für Verlust; was auf 0,00 gerundet wird, bleibt neutral. */
const gainTone = (value) => (value >= 0.005 ? 'gain' : value <= -0.005 ? 'loss' : '');

/** Rechenweg einer Wertung. In der Match-Zeile fehlen die Kennzahlen, sie kommen erst mit dem aufgeklappten Match. */
function RatingSteps({ rating }) {
  const { score, parts, weights, typical, scale, steps } = rating;
  const note = (key) => {
    if (key === 'kda' && steps.deathCost) {
      return `Kill-Bilanz: (3 × Kills + 1,5 × Assists − ${decimal(steps.deathCost, Number.isInteger(steps.deathCost) ? 0 : 1)} × Tode) ÷ √(Kills je Spieler + 1). Ihr Abstand ist (Wert − Erwartet) ÷ Streuung`;
    }
    if (key === 'participation' && steps.certainty < 1) {
      return `Abstand zur 5 × ${decimal(steps.certainty, 2)} (wenige Team-Kills)`;
    }
    if (key === 'damage' && parts.damage === 5 && steps.checks.some((c) => c.part === 'damage' && c.deviation < -0.02)) {
      return 'beim Support mindestens 5';
    }
    if (key === 'objectives' && steps.checks.some((c) => c.metric === 'MONSTERS')) {
      return 'Team-Anteil: Drachen und Herold zählen je 1, Grubs je ⅓. Sein Abstand ist (Wert − Erwartet) ÷ Streuung';
    }
    return key === 'frontline' && steps.frontOffset ? `(Mittel − ${decimal(steps.frontOffset, 2)}) ÷ ${decimal(steps.frontSpread, 2)}` : null;
  };
  return html`<table class="rating-steps">
    <thead><tr><th>Teilwert und Kennzahlen</th><th>Wert</th><th>Schnitt</th><th>Erwartet</th><th>Streuung</th><th>Abstand</th><th>Anteil</th><th>Punkte</th></tr></thead>
    <tbody>
      <tr class="rating-part"><td colspan="7">Ausgangswert</td><td>${decimal(steps.base, 2)}</td></tr>
      ${RATING_PARTS.filter(([key]) => weights[key] > 0).map(([key, name]) => html`<tr key=${key} class="rating-part">
        <td>${name}</td><td>${known(parts[key], decimal)}</td><td colspan="4"></td><td>${weightText(weights, key)}</td><td class=${gainTone(steps.points[key])}>${signedDecimal(steps.points[key])}</td></tr>
        ${steps.checks.filter((c) => c.part === key).map((c) => html`<tr key=${c.metric} class="rating-check">
          <td>${CHECK_NAMES[c.metric]}${c.cut ? ' (gekürzt: viele Tode)' : ''}</td><td>${checkValue(c, c.value)}</td><td>${checkValue(c, c.average)}</td><td>${checkValue(c, c.expected)}</td><td>${decimal(c.spread, 2)}</td>
          <td class=${gainTone(c.deviation)}>${signedDecimal(c.deviation)}</td><td>${c.share ? `${Math.round(c.share * 100)} %` : 'zählt nicht'}</td><td></td></tr>`)}
        ${steps.checks.length && note(key) ? html`<tr class="rating-check"><td colspan="8">${note(key)}</td></tr>` : null}`)}
      <tr class="rating-part"><td colspan="7">Übliche Summe bei Rolle und Spieldauer: ${decimal(typical, 2)} statt 5</td><td class=${gainTone(steps.length)}>${signedDecimal(steps.length)}</td></tr>
      ${steps.high ? html`<tr class="rating-part"><td colspan="7">Sehr gute Wertung: über 7 zählt jeder Punkt 1,3-fach, über 9,5 nur 0,44-fach</td><td class=${gainTone(steps.high)}>${signedDecimal(steps.high)}</td></tr>` : null}
      <tr class="rating-part"><td colspan="7">Wertung${steps.total < 0 || steps.total > 10 ? ', begrenzt auf 0 bis 10' : ''}</td><td>${decimal(steps.total, 2)} → ${decimal(score)}</td></tr>
    </tbody></table>
    <p>Abstand = ln((Wert + ¼ Schnitt) / (Erwartet + ¼ Schnitt)) ÷ Streuung, bei Toden umgekehrt. Teilwert = 5 + 2 × Abstand (nach Anteil gemittelt).<br />Punkte = (Teilwert − 5) × Gewicht × ${decimal(scale, 2)}. Kleine Abweichungen kommen vom Runden.</p>
    ${steps.checks.length ? null : html`<p>Die einzelnen Kennzahlen stehen im aufgeklappten Match.</p>`}`;
}

/** Wertung eines Spielers: Zahl in Farbstufe, darunter Platz oder MVP/ACE, am Tooltip der Rechenweg (nicht bei `quiet`). Mit `onOpen` öffnet ein Klick die Wertungskurve. */
export function Rating({ rating, quiet = false, onOpen = null }) {
  if (!rating) {
    return '–';
  }
  if (rating.afk) {
    return html`<span class="match-badge afk" data-tip="Laut Riot AFK: keine Wertung">AFK</span>`;
  }
  const { score, rank, badge } = rating;
  const label = `Wertung ${decimal(score)}, ${badge || `Platz ${rank}`}`;
  const open = onOpen && {
    role: 'button', tabindex: 0,
    onClick: (e) => { e.stopPropagation(); onOpen(); },
    onKeyDown: (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); e.stopPropagation(); onOpen(); } },
  };
  return html`<span class=${`match-rating ${scoreTier(score)}${open ? ' clickable' : ''}`} data-tip=${quiet ? undefined : label} aria-label=${label} ...${open}>
    <strong>${decimal(score)}</strong>
    ${badge ? html`<small class=${`match-badge ${badge.toLowerCase()}`}>${badge}</small>` : html`<small class="muted">${rank}.</small>`}
    ${quiet ? null : html`<div class="tip-content" hidden><div class="tip-wide"><${RatingSteps} rating=${rating} /></div></div>`}
  </span>`;
}

function Pings({ pings }) {
  if (!pings) {
    return '–';
  }
  const entries = Object.entries(pings).sort((a, b) => b[1] - a[1]);
  const total = entries.reduce((sum, [, count]) => sum + count, 0);
  const tip = entries.length ? entries.map(([key, count]) => `${PINGS[key] || key}: ${count}`).join('\n') : 'Keine Pings';
  return html`<span data-tip=${tip}>${number(total)}</span>`;
}

/**
 * Farbe eines Werts im Vergleich von `players` (ein Team): nur der beste ist grün und der schlechteste rot, bei
 * `lowIsBetter` (z. B. Zeit tot) zählt der kleinste als bester. Teilen sich mehr als zwei Spieler den Wert, bleibt er
 * neutral, ebenso wenn alle gleich sind.
 */
function rankTone(players, value, lowIsBetter = false) {
  const values = players.map(value).filter((v) => v !== null && v !== undefined).map(Number);
  const low = Math.min(...values);
  const high = Math.max(...values);
  return (p) => {
    const own = value(p);
    if (own === null || own === undefined || low === high || values.filter((v) => v === Number(own)).length > 2) {
      return '';
    }
    if (Number(own) === (lowIsBetter ? low : high)) {
      return 'good match-top';
    }
    return Number(own) === (lowIsBetter ? high : low) ? 'bad match-top' : '';
  };
}

/**
 * CS-Vorsprung auf den Lane-Gegner (gleiche Position im anderen Team) nach `seconds`; `null` ohne Gegner oder wenn das
 * Spiel kürzer war.
 */
function csDiff(match, timeline, player, seconds) {
  const opponent = player.position && !match.arena
    ? match.teams.find((team) => !team.players.some((p) => p.slot === player.slot))?.players.find((p) => p.position === player.position)
    : null;
  // Riots Messpunkte liegen wenige Sekunden nach der vollen Minute.
  const at = timeline ? timeline.times.findIndex((t) => t >= seconds && t < seconds + 30) : -1;
  const cs = (p) => timeline.players.find((series) => series.slot === p.slot)?.cs[at];
  if (!opponent || at < 0 || cs(player) === undefined || cs(opponent) === undefined) {
    return null;
  }
  return cs(player) - cs(opponent);
}

/** Spalten eines Reiters hinter Champion und Name. `minor` blendet eine Spalte im schmalen Fenster aus. */
function columnsFor(tab, match, data, advancedTips, laneTimeline, onTab) {
  const players = playersOf(match);
  const minutes = Math.max(1, match.durationSec / 60);
  const maxOf = (value) => Math.max(1, ...players.map((p) => value(p) || 0));
  const column = (key, label, cell, extra = {}) => ({ key, label, cell, ...extra });
  const toned = (tone, content) => html`<span class=${tone}>${content}</span>`;
  // Verglichen wird je Team; in der Arena (Duos) alle, sonst wäre dort fast jeder Wert der beste oder schlechteste.
  const ranked = (value, lowIsBetter) => {
    const groups = match.arena ? [players] : match.teams.map((team) => team.players);
    const tones = new Map(groups.flatMap((group) => {
      const tone = rankTone(group, value, lowIsBetter);
      return group.map((p) => [p.slot, tone]);
    }));
    return (p) => tones.get(p.slot)(p);
  };
  // `tone(p)` färbt den Wert; ohne Angabe nach Rang (höher = besser), `null` lässt ihn neutral.
  const advanced = (key, label, field, format, tip, tone = ranked((p) => p.adv?.[field])) => column(key, label,
    (p) => toned(tone ? tone(p) : '', known(p.adv?.[field], format)), { tip });

  if (tab === 'damage') {
    const maxDamage = maxOf((p) => p.damage);
    const damageTone = ranked((p) => p.damage);
    return [
      column('damage', 'Schaden', (p) => html`<${BarValue} value=${p.damage} max=${maxDamage} tone=${damageTone(p)} />`, { bar: true, tip: 'Schaden an Champions' }),
      advanced('share', 'Anteil', 'damageShare', (v) => percent(v, 0), 'Anteil am Teamschaden'),
      column('perMinute', 'je Min.', (p) => toned(damageTone(p), number(Math.round(p.damage / minutes)))),
      column('split', 'Art', (p) => html`<${DamageSplit} adv=${p.adv} />`, { tip: 'Aufteilung: physisch (rot), magisch (blau), absolut (grau)' }),
      advanced('objectives', 'Objectives', 'damageObjectives', number, 'Schaden an Objectives'),
      advanced('turrets', 'Türme', 'damageTurrets', number, 'Schaden an Türmen'),
    ];
  }
  if (tab === 'defense') {
    const maxTaken = maxOf((p) => p.taken);
    return [
      column('taken', 'Erlitten', (p) => html`<${BarValue} value=${p.taken} max=${maxTaken} />`, { bar: true, tip: 'Erlittener Schaden' }),
      advanced('heal', 'Heilung', 'healTeam', number, 'Heilung auf Mitspieler'),
      advanced('shield', 'Schilde', 'shieldTeam', number, 'Schilde auf Mitspieler'),
      advanced('cc', 'CC-Zeit', 'ccTime', (v) => `${number(v)} s`, 'Zeit, in der Gegner kontrolliert waren'),
      advanced('dead', 'Zeit tot', 'deadTime', duration, undefined, ranked((p) => p.adv?.deadTime, true)),
    ];
  }
  if (tab === 'lane') {
    const sub = (value, text) => html`${value}<small class="muted">${text}</small>`;
    // Support farmt nicht: im CS-Reiter wird er nie markiert.
    const farm = (value) => {
      const tone = ranked(value);
      return (p) => (p.position === 'UTILITY' ? '' : tone(p));
    };
    // Beim Vorsprung ist der beste nur grün, wenn er wirklich vorne lag, der schlechteste nur rot, wenn er zurücklag.
    const lead = (value) => {
      const tone = farm(value);
      return (p) => ((tone(p).startsWith('good') ? value(p) > 0 : value(p) < 0) ? tone(p) : '');
    };
    const signed = (v) => `${v > 0 ? '+' : ''}${Math.round(v)}`;
    const diffAt = (minute) => {
      const value = (p) => csDiff(match, laneTimeline?.data, p, minute * 60);
      const tone = lead(value);
      return column(`diff${minute}`, `Δ${minute}`, (p) => toned(tone(p),
        !laneTimeline?.data && !laneTimeline?.error ? '…' : known(value(p), signed)),
      { cls: 'mc-diff', tip: `CS-Differenz zum Lane-Gegner nach ${minute} Minuten` });
    };
    const csTone = farm((p) => p.cs);
    // Differenzen alle 5 Minuten: bis 20 immer, danach so weit, wie das Spiel dauerte.
    const diffMinutes = Array.from({ length: Math.max(4, Math.floor(match.durationSec / 300)) }, (_, i) => (i + 1) * 5);
    return [
      column('cs', 'CS', (p) => sub(toned(csTone(p), p.cs), `${(p.cs / minutes).toFixed(1)}/Min`)),
      advanced('csAt10', 'CS@10', 'csAt10', number, 'CS nach 10 Minuten', farm((p) => p.adv?.csAt10)),
      advanced('csLead', 'Vorspr.', 'maxCsAdvantage', signed, 'Größter CS-Vorsprung auf den Lane-Gegner', lead((p) => p.adv?.maxCsAdvantage)),
      ...diffMinutes.map(diffAt),
      advanced('plates', 'Plates', 'plates', number, 'Turmplatten', null),
      advanced('solo', 'Solo', 'soloKills', number, 'Solo-Kills', null),
      // Ein einzelner Kill ist kein Mehrfachkill.
      advanced('multi', 'Multi', 'largestMultiKill', (v) => (v < 2 ? '–' : MULTIKILLS[v] || String(v)), 'Größter Mehrfachkill', null),
      advanced('firstBlood', 'First Blood', 'firstBlood', (v) => (v ? 'Ja' : '–'), 'First Blood (Erstes Blut) erzielt',
        (p) => (p.adv?.firstBlood ? 'good match-top' : '')),
    ];
  }
  if (tab === 'vision') {
    return [
      column('score', 'Vision Score', (p) => p.vision),
      advanced('perMinute', 'je Min.', 'visionPerMinute', (v) => decimal(v, 2), 'Vision Score je Minute', null),
      column('placed', 'Gesetzt', (p) => p.wardsPlaced, { tip: 'Wards gesetzt' }),
      column('killed', 'Zerstört', (p) => p.wardsKilled, { tip: 'Wards zerstört' }),
      column('control', 'Control', (p) => p.controlWards, { tip: 'Control Wards' }),
    ];
  }
  if (tab === 'casts') {
    const ability = (key, i) => column(key, key, (p) => known(p.adv?.casts?.[i]), { tip: `Einsätze von ${key}` });
    const spell = (i) => column(`spell${i}`, `Zauber ${i + 1}`, (p) => {
      const info = data.spellByKey.get(p.spells[i]);
      return html`<span class="match-cast">${info ? html`<${Img} src=${info.icon} size=${18} tip=${info.name} alt=${info.name} />` : null}${known(p.adv?.casts?.[4 + i])}</span>`;
    });
    return [ability('Q', 0), ability('W', 1), ability('E', 2), ability('R', 3), spell(0), spell(1),
      column('pings', 'Pings', (p) => html`<${Pings} pings=${p.adv?.pings} />`)];
  }

  // Übersicht
  const maxDamage = maxOf((p) => p.damage);
  const rated = Object.keys(match.ratings || {}).length > 0;
  return [
    ...(rated ? [column('rating', html`<${RatingHelp} match=${match} />`, (p) => html`<${Rating} rating=${ratingOf(match, p)}
      onOpen=${() => { showRatingTimeline(p.slot); onTab('score'); }} />`, { cls: 'mc-rating' })] : []),
    column('kda', 'KDA', (p) => html`<strong>${p.kills} / ${p.deaths} / ${p.assists}</strong>
      <small class="muted">${kda(p.kills, p.deaths, p.assists)}${p.kp !== null ? ` · ${percent(p.kp, 0)} KP` : ''}</small>`, { cls: 'mc-kda' }),
    column('damage', 'Schaden', (p) => html`<${BarValue} value=${p.damage} max=${maxDamage}
      tip=${advancedTips ? `${number(p.damage)} Schaden an Champions · ${number(p.taken)} erlitten` : undefined} />`, { cls: 'mc-dmg' }),
    column('cs', 'CS', (p) => html`${p.cs}<small class="muted">${(p.cs / minutes).toFixed(1)}/Min</small>`, { cls: 'mc-cs' }),
    column('gold', 'Gold', (p) => html`${shortNumber(p.gold)}<small class="muted">${Math.round(p.gold / minutes)}/Min</small>`, { cls: 'mc-gold minor' }),
    column('vision', 'Vision', (p) => html`<span data-tip=${`Wards gesetzt ${p.wardsPlaced} · zerstört ${p.wardsKilled} · Control Wards ${p.controlWards}`}>${p.vision}
      <small class="muted">${p.wardsPlaced} / ${p.wardsKilled}</small></span>`, { cls: 'mc-vision minor' }),
    column('items', 'Items', (p) => html`<${ItemIcons} data=${data} ids=${p.items} size=${22} />`, { cls: 'mc-items', tip: undefined }),
  ];
}
