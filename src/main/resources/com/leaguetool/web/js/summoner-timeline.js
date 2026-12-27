// Verläufe eines Matches (Wertung, Gold, Erfahrung, CS, Gold-Verlauf, Siegchance) als eigenes SVG; Timeline = nur die Ereignisse.
// Ereignisliste und Karte liegen in summoner-events.js.
import { html, useEffect, useRef, useState } from '/vendor/htm-preact.js';
import { useFetch, useAdvancedTips, number } from './core.js';
import { DeltaBar, Segmented, Spinner, Switch } from './ui.js';
import {
  ChampionIcon, ChampionTiles, championName, playersOf, teamTitle, sideColor, seriesColor, selfSlot, duration, shortNumber, decimal, percent,
} from './summoner-match-base.js';
import { MatchEvents, eventText } from './summoner-events.js';

export const timelineUrl = (id) => `/api/summoner/match/${encodeURIComponent(id)}/timeline`;

/** Hinweis, solange die Timeline lädt oder fehlt (404 keine Timeline, 412 ohne Key). */
export function TimelineStatus({ error }) {
  return error ? html`<p class="muted match-unavailable">${error.message || 'Timeline nicht verfügbar.'}</p>`
    : html`<div class="loading match-unavailable"><${Spinner} small /> <span>Lade Timeline …</span></div>`;
}

const AXIS_TITLES = { score: 'Wertung', gold: 'Gold', xp: 'Erfahrung', cs: 'CS' };

/** Reiter „Timeline“: nur noch die Ereignisse (Liste und Karte). Die Verläufe stehen in `CurveTab`. */
export function TimelineTab({ id, match, data, view, setView }) {
  const { data: timeline, error } = useFetch(timelineUrl(id));
  if (!timeline) {
    return html`<${TimelineStatus} error=${error} />`;
  }
  return html`<div class="match-timeline"><${MatchEvents} match=${match} data=${data} timeline=${timeline} view=${view} setView=${setView} /></div>`;
}

/** Der Champion und sein direkter Lane-Gegner (gleiche Position im anderen Team); ohne Position oder in der Arena nur er selbst. */
function withOpponent(match, slot) {
  const player = playersOf(match).find((p) => p.slot === slot);
  const opponent = player?.position && !match.arena
    ? match.teams.find((team) => !team.players.some((p) => p.slot === slot))?.players.find((p) => p.position === player.position)
    : null;
  return opponent ? [slot, opponent.slot] : [slot];
}

/**
 * Verlaufskurve als eigener Reiter: `kind` ist `score` (Wertung), `gold`, `xp` oder `cs`.
 * Ein Klick auf eine Wertung nennt in `view.focus` den Champion, dessen Kurve zuerst erscheint; einmal verbraucht.
 */
export function CurveTab({ id, match, data, view, setView, kind }) {
  const { data: timeline, error } = useFetch(timelineUrl(id));
  // GOLD, XP und CS merken Auswahl und Punkte je Spiel, solange man in anderen Reitern war; die Wertung beginnt immer neu.
  const saved = kind !== 'score' && view.curves?.id === id && !view.focusSlots?.length ? view.curves[kind] : null;
  const [picks, setPicks] = useState(() => saved?.picks || []);
  const [selected, setSelected] = useState(() => {
    // Ein Klick im LANE-Reiter nennt beide Lane-Gegner in `view.focusSlots`.
    if (view.focusSlots?.length) {
      return view.focusSlots;
    }
    if (saved) {
      return saved.selected;
    }
    const slot = view.focus ?? selfSlot(match);
    // Wertung: nur der Champion (mit seinem Team-Schnitt), sonst auch der Lane-Gegner.
    return kind === 'score' ? [slot] : withOpponent(match, slot);
  });
  useEffect(() => {
    if (view.focus !== null && view.focus !== undefined || view.focusSlots) {
      setView({ focus: null, focusSlots: null });
    }
    // Die Markierung der Minute gilt nur, solange dieser Reiter offen ist.
    return () => setView({ mark: null });
  }, []);
  useEffect(() => {
    if (kind !== 'score') {
      setView({ curves: { ...(view.curves?.id === id ? view.curves : { id }), [kind]: { selected, picks } } });
    }
  }, [selected, picks]);
  if (!timeline) {
    return html`<${TimelineStatus} error=${error} />`;
  }
  if (kind === 'score' && Object.keys(timeline.scores || {}).length === 0) {
    return html`<p class="muted match-unavailable">Wertung für dieses Spiel nicht verfügbar.</p>`;
  }
  const toggle = (slot) => setSelected(selected.includes(slot) ? selected.filter((s) => s !== slot) : [...selected, slot]);
  return html`<div class="match-timeline">${html`<${PlayerCurves} kind=${kind} match=${match} data=${data} timeline=${timeline} selected=${selected} onToggle=${toggle}
      mark=${view.mark ?? null} picks=${picks} setPicks=${setPicks} />`}</div>`;
}

/** Höchstzahl eigener Punkte je Kurve; weitere Klicks werden ignoriert, bis einer gelöscht ist. */
const MAX_PICKS = 5;

/** Unter der Kurve: Werte an den eigenen Punkten und die Differenz je Intervall zwischen benachbarten Punkten. */
function IntervalSummary({ data, series, times, picks, format, onClear, hint, perMinute, after }) {
  if (picks.length === 0) {
    return hint ? html`<p class="muted small">Ins Diagramm klicken setzt einen Punkt; mit mehreren Punkten erscheint die Differenz je Intervall.</p>` : null;
  }
  const at = (s, t) => s.values[after ? times.lastIndexOf(t) : times.indexOf(t)];
  const name = (i) => String.fromCharCode(65 + (i % 26));
  const signed = (v, s) => (s.diffFormat ? s.diffFormat(v) : `${v > 0 ? '+' : ''}${(s.format || format)(v)}`);
  const tone = (v, s) => (v === 0 ? 'var(--text-2)' : s.tone ? s.tone(v) : v > 0 ? 'var(--good)' : 'var(--bad)');
  const gaps = picks.slice(1).map((t, i) => [picks[i], t, i]);
  return html`<div class="pick-summary">
    <div class="pick-head"><strong>${picks.length === 1 ? `Punkt A bei ${duration(picks[0])}` : `${picks.length} Punkte, ${gaps.length} ${gaps.length === 1 ? 'Intervall' : 'Intervalle'}`}</strong>
      <button type="button" onClick=${onClear}>Punkte entfernen</button></div>
    <table class="data match-lanes pick-table">
      <thead><tr><th>Champion</th>${picks.map((t, i) => html`<th key=${t}>${name(i)} ${duration(t)}</th>`)}
        ${gaps.map(([from, to, i]) => html`<th key=${`g${i}`}>${name(i)}→${name(i + 1)} <small>${Math.round(((to - from) / 60) * 10) / 10} min</small></th>`)}</tr></thead>
      <tbody>${series.map((s) => html`<tr key=${s.key}>
        <td><span class="match-lane-champ"><span style=${{ color: s.color }}>${s.label}</span></span></td>
        ${picks.map((t) => html`<td key=${t}>${at(s, t) === undefined ? '–' : (s.format || format)(at(s, t))}</td>`)}
        ${gaps.map(([from, to, i]) => {
          const diff = at(s, to) === undefined || at(s, from) === undefined ? null : at(s, to) - at(s, from);
          return html`<td key=${`g${i}`}>${diff === null ? '–' : html`<strong style=${{ color: tone(diff, s) }}>${signed(diff, s)}</strong>${perMinute ? html` <small class="muted">${signed(diff / ((to - from) / 60), s)}/min</small>` : null}`}</td>`;
        })}
      </tr>`)}</tbody>
    </table>
  </div>`;
}

/** Eigener Reiter „Siegchance“ des Matches: geschätzte Siegchance über die Spielzeit (Timeline vom Backend). */
export function ChanceTab({ id, match, data, view, setView }) {
  const { data: timeline, error } = useFetch(timelineUrl(id));
  // Die Siegchance beginnt mit dem eigenen Champion; der Schalter „Ganzes Team“ nimmt das eigene Team dazu.
  // Auswahl, Glättung und Punkte bleiben je Spiel erhalten, solange man in anderen Reitern war.
  const saved = view.chance?.id === id ? view.chance : null;
  const [selected, setSelected] = useState(() => saved?.selected || [selfSlot(match)]);
  const [smooth, setSmooth] = useState(() => saved?.smooth || false);
  const [picks, setPicks] = useState(() => saved?.picks || []);
  useEffect(() => {
    setView({ chance: { id, selected, smooth, picks } });
  }, [selected, smooth, picks]);
  if (!timeline) {
    return html`<${TimelineStatus} error=${error} />`;
  }
  if (!timeline.chances) {
    return html`<p class="muted match-unavailable">Siegchance für dieses Spiel nicht verfügbar.</p>`;
  }
  // Geglättet ersetzt die Auswahl: Champions und Teams erscheinen abgeschaltet; ein Klick darauf schaltet die geglättete Kurve ab und beginnt neu.
  const pick = (next) => {
    setSelected(next(smooth ? [] : selected));
    setSmooth(false);
  };
  const toggle = (slot) => pick((now) => (now.includes(slot) ? now.filter((s) => s !== slot) : [...now, slot]));
  // Je Team ein Schalter „Ganzes Team“ neben der Überschrift; im eigenen Team bleibt beim Ausschalten der eigene Champion.
  const me = selfSlot(match);
  const shown = smooth ? [] : selected;
  const teamAction = match.arena || match.teams.length !== 2 ? null : (team) => {
    const slots = team.players.map((p) => p.slot);
    return html`<${Switch} checked=${slots.every((slot) => shown.includes(slot))}
      onChange=${(on) => pick((now) => (on ? [...new Set([...now, ...slots])] : now.filter((slot) => !slots.includes(slot) || slot === me)))}>Ganzes Team<//>`;
  };
  return html`<div class="match-timeline"><${ChanceCurve} match=${match} data=${data} timeline=${timeline} selected=${shown} onToggle=${toggle}
    teamAction=${teamAction} smooth=${smooth} onSmooth=${setSmooth} picks=${picks} setPicks=${setPicks} /></div>`;
}

/** Slots des eigenen Teams (Arena: der eigene Duo-Partner), sonst nur der eigene Champion. */
const ownTeam = (match) => (match.teams.find((team) => team.players.some((p) => p.self))?.players.map((p) => p.slot) || [selfSlot(match)]);

/** Je gewähltem Champion eine Kurve; bei der Wertung dazu gestrichelt der Schnitt je Team (Schalter). */
function PlayerCurves({ kind, match, data, timeline, selected, onToggle, mark, picks, setPicks }) {
  // Eigene Punkte (Sekunden an Messpunkten) für den Intervall-Vergleich; höchstens MAX_PICKS, ein Klick auf einen Punkt löscht ihn.
  const advancedTips = useAdvancedTips();
  const onPick = (t) => setPicks((now) => (now.includes(t) ? now.filter((p) => p !== t) : now.length >= MAX_PICKS ? now : [...now, t].sort((a, b) => a - b)));
  // Der Team-Schnitt lässt sich je Team schalten (Schalter neben der Teamüberschrift); am Anfang nur der des eigenen Teams.
  const [shown, setShown] = useState(() => match.teams.filter((team) => team.players.some((p) => p.self)).map((team) => team.side));
  const players = playersOf(match);
  const valuesOf = (slot) => (kind === 'score' ? timeline.scores[slot] : timeline.players.find((p) => p.slot === slot)?.[kind]);
  const series = players.filter((p) => selected.includes(p.slot) && valuesOf(p.slot))
    .map((p) => ({ key: p.slot, label: championName(data, p), color: seriesColor(p.slot), values: valuesOf(p.slot), player: p }));
  const averages = kind === 'score' && !match.arena;
  if (averages) {
    match.teams.filter((team) => shown.includes(team.side)).forEach((team) => {
      const rows = team.players.map((p) => timeline.scores[p.slot]).filter(Boolean);
      if (rows.length) {
        series.push({
          key: `team-${team.side}`, label: `Schnitt ${teamTitle(match, team)}`, color: sideColor(team.side), dashed: true,
          values: timeline.times.map((_, i) => rows.reduce((sum, row) => sum + (row[i] ?? 0), 0) / rows.length),
        });
      }
    });
  }
  const format = kind === 'score' ? decimal : (v) => number(Math.round(v));
  // Bei der Wertung steht wie bei op.gg der Endstand unter jedem Champion.
  const finalScore = (p) => {
    const last = timeline.scores[p.slot]?.at(-1);
    return last === undefined ? null : decimal(last);
  };
  return html`<${ChampionTiles} match=${match} data=${data} selected=${selected} onToggle=${onToggle} color=${(p) => seriesColor(p.slot)}
      value=${kind === 'score' ? finalScore : undefined} label="Champions im Diagramm"
      teamAction=${averages ? (team) => html`<${Switch} checked=${shown.includes(team.side)}
        onChange=${(on) => setShown(on ? [...shown, team.side] : shown.filter((side) => side !== team.side))}>Team-Schnitt<//>` : null} />
    ${series.length === 0 ? html`<p class="muted match-unavailable">${selected.length ? 'Keine Wertung: laut Riot AFK.' : 'Wähle oben einen Champion.'}</p>` : html`<${LineChart} label=${AXIS_TITLES[kind]}
      times=${timeline.times} series=${series} format=${format} axis=${kind === 'score' ? String : shortNumber} data=${data}
      domain=${kind === 'score' ? [0, 10] : null} mark=${mark} fiveMinutes=${kind !== 'score'} picks=${picks} onPick=${onPick} />
      <${IntervalSummary} data=${data} series=${series} times=${timeline.times} picks=${picks} format=${format} onClear=${() => setPicks([])} hint=${advancedTips} perMinute=${kind !== 'score'} />`}`;
}

const LANES = [['TOP', 'Top'], ['JUNGLE', 'Jungle'], ['MIDDLE', 'Mid'], ['BOTTOM', 'ADC'], ['UTILITY', 'Support']];

/** Gold-Differenz (Blau minus Rot) je Messpunkt. */
function goldDiff(match, timeline) {
  const [blue, red] = match.teams;
  const bySlot = new Map(timeline.players.map((p) => [p.slot, p]));
  const sum = (team, i) => team.players.reduce((total, p) => total + (bySlot.get(p.slot)?.gold[i] || 0), 0);
  return timeline.times.map((_, i) => sum(blue, i) - sum(red, i));
}

const signedGold = (v) => `${v > 0 ? '+' : ''}${number(Math.round(v))}`;

/** Mindestens so viel Vorsprung füllt den Balken, damit kleine Abstände am Anfang nicht groß aussehen. */
const FULL_LANE_LEAD = { gold: 1000, xp: 1000, cs: 20 };

/** Unterreiter „Lane-Vergleich“ der Team-Analyse: Gold-, XP- und CS-Differenz je Lane, wählbar in 5-Minuten-Schritten. */
export function LaneCompare({ id, match, data, view, setView, onJump }) {
  const { data: timeline, error } = useFetch(timelineUrl(id));
  // Der gewählte Zeitpunkt bleibt in der Ansicht, auch nach einem Sprung in eine Kurve und zurück.
  const advancedTips = useAdvancedTips(); // Tooltip an den Werten nur bei „Show Advanced Tooltips“ (Nutzerwunsch)
  const chosen = view.laneMinute ?? 15;
  const setChosen = (value) => setView({ laneMinute: value });
  if (!timeline) {
    return html`<${TimelineStatus} error=${error} />`;
  }
  const [blue, red] = match.teams;
  // Dein Team steht links, Vorzeichen und Balken gelten aus seiner Sicht.
  const [own, other] = red.players.some((p) => p.self) ? [red, blue] : [blue, red];
  const bySlot = new Map(timeline.players.map((p) => [p.slot, p]));
  // Messpunkt bei Minute m (Riots Zeiten liegen wenige Sekunden darüber): wählbar in 5-Minuten-Schritten und „Ende“; am Anfang Minute 15,
  // in kürzeren Spielen der letzte Schritt.
  const last = timeline.times.length - 1;
  const steps = [];
  for (let m = 5; m * 60 <= timeline.times[last]; m += 5) {
    steps.push(m);
  }
  const minute = chosen === 'end' || steps.length === 0 ? 'end' : steps.includes(chosen) ? chosen : steps[steps.length - 1];
  const at = minute === 'end' ? last : timeline.times.reduce((found, t, i) => (t <= minute * 60 + 30 ? i : found), 0);
  const lanes = LANES.map(([position, label]) => ({
    label, left: own.players.find((p) => p.position === position), right: other.players.find((p) => p.position === position),
  })).filter((lane) => lane.left && lane.right);
  if (lanes.length === 0) {
    return html`<p class="muted match-unavailable">Keine Lane-Gegner in diesem Spiel.</p>`;
  }
  const lead = (lane, field) => {
    const a = bySlot.get(lane.left.slot)?.[field][at];
    const b = bySlot.get(lane.right.slot)?.[field][at];
    return a === undefined || b === undefined ? null : a - b;
  };
  // Je Spalte ein Maßstab: der größte Abstand zu diesem Zeitpunkt füllt den Balken.
  const full = Object.fromEntries(Object.entries(FULL_LANE_LEAD)
    .map(([field, floor]) => [field, Math.max(floor, ...lanes.map((lane) => Math.abs(lead(lane, field) ?? 0)))]));
  const diff = (lane, field) => {
    const d = lead(lane, field);
    if (d === null) {
      return '–';
    }
    const color = d === 0 ? 'var(--text-2)' : sideColor(d > 0 ? own.side : other.side);
    // Klick springt in die Kurve (GOLD, XP oder CS) mit beiden Lane-Gegnern und der Minute als Markierung.
    return html`<button type="button" class="lane-jump" data-tip=${advancedTips ? `Zur Kurve springen (${field.toUpperCase()})` : undefined} onClick=${() => onJump(field, [lane.left.slot, lane.right.slot], timeline.times[at])}>
      <strong style=${{ color }}>${signedGold(d)}</strong><${DeltaBar} value=${-d} full=${full[field]} color=${color} /></button>`;
  };
  return html`<div class="match-subtabs"><${Segmented} label="Zeitpunkt des Lane-Vergleichs" value=${minute}
      options=${[...steps.map((m) => ({ value: m, label: `${m} min` })), { value: 'end', label: `${Math.round(timeline.times[last] / 60)} min (Ende)` }]} onChange=${setChosen} /></div>
    <table class="data match-lanes">
      <thead><tr><th>Lane</th><th>${teamTitle(match, own)}</th><th>Gold</th><th>XP</th><th>CS</th><th>${teamTitle(match, other)}</th></tr></thead>
      <tbody>${lanes.map((lane) => html`<tr key=${lane.label}>
        <td>${lane.label}</td>
        <td><span class="match-lane-champ"><${ChampionIcon} data=${data} player=${lane.left} size=${22} tip=${null} /><span>${championName(data, lane.left)}</span></span></td>
        <td>${diff(lane, 'gold')}</td><td>${diff(lane, 'xp')}</td><td>${diff(lane, 'cs')}</td>
        <td><span class="match-lane-champ"><${ChampionIcon} data=${data} player=${lane.right} size=${22} tip=${null} /><span>${championName(data, lane.right)}</span></span></td>
      </tr>`)}</tbody>
    </table>
    <p class="muted small">Aus Sicht deines Teams: Plus und ein Balken nach links heißen, dein Team liegt vorn.</p>`;
}

const FLAG_INK = { D: 'var(--flag-dragon)', B: 'var(--flag-baron)', I: 'var(--flag-inhibitor)', A: 'var(--flag-ace)' };

/** Geschätzte Siegchance (Backend, `MatchChances`) mit den Kills und Toden der gewählten Champions. */
function ChanceCurve({ match, data, timeline, selected, onToggle, teamAction, smooth, onSmooth, picks, setPicks }) {
  const [showGold, setShowGold] = useState(true);
  const advancedTips = useAdvancedTips();
  // Jedes Ereignis hat zwei Punkte (davor, danach): Die Kurve springt dort. Werte als Abstand zu 50 %.
  const points = timeline.times.map((t, i) => ({ t, value: timeline.chances.blue[i], order: timeline.events.length }));
  timeline.events.forEach((event, i) => {
    const step = timeline.chances.events[i];
    if (step) {
      points.push({ t: event.t, value: step.before, order: i }, { t: event.t, value: step.after, order: i, event, step });
    }
  });
  points.sort((a, b) => a.t - b.t || a.order - b.order);
  const markers = points.flatMap((point, index) => (point.event?.type !== 'kill' ? [] : selected
    .filter((slot) => slot === point.event.killer || slot === point.event.victim)
    .map((slot) => ({ index, color: slot === point.event.victim ? 'var(--bad)' : 'var(--good)', death: slot === point.event.victim }))));
  // Wichtige Ereignisse als Marker: Drache, Baron, Inhibitor und ACE: Umrandung in der Farbe des Teams mit dem Erfolg, Buchstabe je Art des Ereignisses.
  const flags = [];
  timeline.events.forEach((event, i) => {
    const letter = event.type === 'monster' ? (event.detail === 'BARON_NASHOR' ? 'B' : event.detail?.includes('DRAGON') ? 'D' : null)
      : event.type === 'building' && event.detail === 'INHIBITOR_BUILDING' ? 'I' : null;
    if (letter) {
      flags.push({ t: event.t, letter, ink: FLAG_INK[letter], color: sideColor(event.team === 100 ? 'blue' : 'red'), title: `${duration(event.t)} ${eventText(match, data, event)}` });
    }
  });
  (timeline.chances.aces || []).forEach((i) => {
    const event = timeline.events[i];
    flags.push({ t: event.t, letter: 'A', ink: FLAG_INK.A, color: sideColor(event.team === 100 ? 'blue' : 'red'), title: `${duration(event.t)} ACE für ${event.team === 100 ? 'Blau' : 'Rot'}` });
  });
  const onPick = (t) => setPicks((now) => (now.includes(t) ? now.filter((p) => p !== t) : now.length >= MAX_PICKS ? now : [...now, t].sort((a, b) => a - b)));
  // Die ganze Ansicht ist aus Sicht der eigenen Seite: oben liegt dein Team (Siegchance und Gold-Differenz laufen in dieselbe Richtung).
  const ownSide = match.teams.find((team) => team.players.some((p) => p.self))?.side === 'red' ? 'red' : 'blue';
  const otherSide = ownSide === 'red' ? 'blue' : 'red';
  const flip = ownSide === 'red' ? -1 : 1;
  const sideName = (side) => (side === 'red' ? 'Rot' : 'Blau');
  const leading = (v) => `${sideName(v >= 0 ? ownSide : otherSide)} ${percent(500 + Math.abs(v) * 10)}`;
  const note = (index) => {
    const { event, step } = points[index];
    if (!event) {
      return null;
    }
    const side = (value) => (event.team === 200 ? 1000 - value : value);
    // Kills: gewählte Champions grün (Kill) bzw. rot (Tod) wie die Marker, die anderen bleiben ungefärbt.
    const named = (slot) => {
      const player = playersOf(match).find((p) => p.slot === slot);
      const name = player ? championName(data, player) : null;
      return name && selected.includes(slot) ? html`<span style=${{ color: slot === event.victim ? 'var(--bad)' : 'var(--good)', fontWeight: 600 }}>${name}</span>` : name;
    };
    const text = event.type !== 'kill' ? eventText(match, data, event)
      : event.killer != null && named(event.killer) ? html`${named(event.killer)} tötet ${named(event.victim)}`
        : html`${named(event.victim)} stirbt ohne Champion`;
    return html`${text} <strong>${event.team === 200 ? 'Rot' : 'Blau'} ${percent(side(step.before))} → ${percent(side(step.after))}</strong>`;
  };
  // Gold-Differenz auf einer eigenen Achse rechts, zwischen den Messpunkten linear; ±Gold-Höchstwert füllt die Höhe.
  // Geglättet: die Siegchance an den Messpunkten (je Minute) ohne die Sprünge der einzelnen Ereignisse, dazwischen linear; sie ersetzt die Kurve mit den Markern.
  const atTime = (values, t) => {
    const i = Math.min(timeline.times.length - 1, Math.max(1, timeline.times.findIndex((time) => time >= t)));
    const [a, b] = [timeline.times[i - 1], timeline.times[i]];
    return values[i - 1] + ((values[i] - values[i - 1]) * Math.min(1, Math.max(0, (t - a) / (b - a || 1))));
  };
  const chanceFormat = { format: (v) => `${decimal(50 + v)} %`, diffFormat: (d) => `${d > 0 ? '+' : ''}${decimal(d)} %-Pkt.` };
  const series = [smooth
    ? { key: 'chance', label: 'Siegchance geglättet', ...chanceFormat, color: 'var(--text)', values: points.map((p) => flip * (atTime(timeline.chances.blue, p.t) / 10 - 50)) }
    : { key: 'chance', label: 'Siegchance', ...chanceFormat, color: 'var(--text)', values: points.map((p) => flip * (p.value / 10 - 50)) }];
  if (showGold) {
    const gold = goldDiff(match, timeline).map((v) => flip * v);
    const peak = Math.max(1000, Math.ceil(Math.max(...gold.map(Math.abs)) / 1000) * 1000);
    series.push({ key: 'gold', label: ownSide === 'red' ? 'Gold-Differenz (Rot)' : 'Gold-Differenz (Blau)', color: 'var(--warn)', dashed: true, values: points.map((p) => atTime(gold, p.t)),
      format: signedGold, diffFormat: signedGold, right: { range: peak, axis: (v) => `${v > 0 ? '+' : ''}${shortAxis(v)}`, text: signedGold } });
  }
  // Tabelle der Punkte: Siegchance und Gold-Differenz aus Sicht der eigenen Seite (Vorsprung = positiv); Plus/Minus in der Farbe des Teams, das dafür verantwortlich ist.
  const summary = series.map((row) => (row.key === 'chance'
    ? { ...row, label: `${row.label} ${sideName(ownSide)}`,
      tone: (d) => sideColor(d > 0 ? ownSide : otherSide) }
    : { ...row, tone: (d) => sideColor(d > 0 ? ownSide : otherSide) }));
  return html`<${ChampionTiles} match=${match} data=${data} selected=${selected} onToggle=${onToggle}
      label="Kills und Tode im Diagramm" teamAction=${teamAction} />
    <div class="match-legend">
      <span><span style=${{ color: 'var(--good)' }}>●</span> Kill · <span style=${{ color: 'var(--bad)' }}>✕</span> Tod</span>
      <span><b style=${{ color: FLAG_INK.D }}>D</b> Drache · <b style=${{ color: FLAG_INK.B }}>B</b> Baron · <b style=${{ color: FLAG_INK.I }}>I</b> Inhibitor · <b style=${{ color: FLAG_INK.A }}>A</b> ACE</span>
    </div>
    <${LineChart} label="Siegchance" times=${points.map((p) => p.t)} format=${leading} axis=${(v) => `${50 + Math.abs(v)} %`} area=${true} topSide=${ownSide}
      zoomExtra=${html`<${Switch} checked=${smooth} onChange=${onSmooth}>Siegchance geglättet<//><${Switch} checked=${showGold} onChange=${setShowGold}>Gold-Differenz<//>`}
      domain=${[-50, 50]} tickStep=${25} markers=${smooth ? [] : markers} flags=${flags} zoomable=${true} note=${note} data=${data}
      series=${series} picks=${picks} onPick=${onPick} />
    <${IntervalSummary} data=${data} series=${summary} times=${points.map((p) => p.t)} picks=${picks} format=${(v) => decimal(v)} after=${true}
      onClear=${() => setPicks([])} hint=${advancedTips} />
`;
}

const shortAxis = (v) => (v < 0 ? `-${shortNumber(-v)}` : shortNumber(v));

/** Runde Schrittweite für etwa fünf Linien. */
function niceStep(range) {
  const raw = range / 5;
  const power = 10 ** Math.floor(Math.log10(raw || 1));
  return [1, 2, 2.5, 5, 10].map((f) => f * power).find((step) => step >= raw) || 10 * power;
}

const HEIGHT = 250;
const PAD = { left: 46, right: 12, top: 10, bottom: 22 };
let clipCounter = 0;

/**
 * Liniendiagramm über die Spielzeit. Beim Überfahren (oder mit den Pfeiltasten) stehen die Werte des Messpunkts in
 * einem Kasten neben der Linie und in der Legende darunter, sonst zeigt die Legende das Spielende. `symmetric` macht Plus und Minus gleich hoch, `area` füllt die
 * Fläche zur Nulllinie in den Seitenfarben. `markers` setzt Kills (Punkt) und Tode (Kreuz) auf die erste Linie,
 * `note(index)` ergänzt den Kasten am Messpunkt.
 */
function LineChart({ label, times, series, format, axis, domain, tickStep = 2, markers = [], flags = [], zoomable = false, note, area = false, topSide = 'blue', symmetric = false, zoomExtra = null, mark = null, fiveMinutes = false, picks = [], onPick = null, data }) {
  const box = useRef();
  const [width, setWidth] = useState(640);
  const [hover, setHover] = useState(null);
  const [clip] = useState(() => ++clipCounter);
  const [zoom, setZoom] = useState(null); // sichtbarer Zeitraum [von, bis] in Sekunden, nur bei `zoomable`
  const drag = useRef(null);
  const dragged = useRef(false); // nach dem Verschieben kommt noch ein Klick; der setzt keinen Punkt
  useEffect(() => {
    const observer = new ResizeObserver(() => box.current && setWidth(Math.max(240, box.current.clientWidth)));
    observer.observe(box.current);
    return () => observer.disconnect();
  }, []);

  // Reihen mit `right` (Wert, Achse, Text) haben eine eigene Achse rechts: `range` ist der Wert, der ganz oben (und negativ ganz unten) steht.
  const all = series.filter((s) => !s.right).flatMap((s) => s.values).filter((v) => Number.isFinite(v));
  let low = domain ? domain[0] : Math.min(0, ...all);
  let high = domain ? domain[1] : Math.max(area ? 0 : 1, ...all);
  const step = domain ? tickStep : niceStep(high - low || 1);
  if (!domain) {
    low = Math.floor(low / step) * step;
    high = Math.ceil(high / step) * step || step;
    if (symmetric) {
      // Plus und Minus gleich weit: Der Vorsprung eines Teams ist so an der Höhe abzulesen.
      high = Math.max(high, -low);
      low = -high;
    }
  }
  const end = times[times.length - 1] || 1;
  const [from, to] = zoomable && zoom ? zoom : [0, end];
  const rightSeries = series.find((s) => s.right);
  // Mit Flaggen steht oberhalb des Diagramms eine eigene Zeile für sie, damit sie die Kurve (nahe 100 %) nicht verdecken.
  const padTop = flags.length ? PAD.top + 22 : PAD.top;
  const H = HEIGHT + padTop - PAD.top;
  const padRight = rightSeries ? 50 : PAD.right;
  const plotWidth = width - PAD.left - padRight;
  const plotHeight = H - padTop - PAD.bottom;
  const x = (t) => PAD.left + ((t - from) / (to - from || 1)) * plotWidth;
  const y = (v) => padTop + (1 - (v - low) / (high - low || 1)) * plotHeight;
  // Werte einer Reihe mit eigener Achse werden auf die Höhe der linken Achse umgerechnet.
  const put = (s, v) => (s.right ? (v / s.right.range) * high : v);
  const path = (values, s = null) => values.map((v, i) => `${i ? 'L' : 'M'}${x(times[i]).toFixed(1)} ${y(s ? put(s, v) : v).toFixed(1)}`).join(' ');
  const ticks = [];
  for (let v = low; v <= high + step / 100; v += step) {
    ticks.push(v);
  }
  const span = to - from;
  const every = span > 2400 ? 600 : span > 900 ? 300 : span > 360 ? 120 : span > 150 ? 60 : span > 70 ? 30 : 10;
  const minutes = [];
  for (let t = Math.ceil(from / every) * every; t <= to; t += every) {
    minutes.push(t);
  }
  const setWindow = (a, b) => {
    const size = Math.max(Math.min(60, end), Math.min(end, b - a));
    const start = Math.max(0, Math.min(end - size, a));
    setZoom(size >= end ? null : [start, start + size]);
  };
  // Zoom um den Zeitpunkt `anchor` (Sekunden); `factor` < 1 vergrößert.
  const zoomBy = (factor, anchor = (from + to) / 2) => {
    const size = span * factor;
    setWindow(anchor - (anchor - from) * factor, anchor - (anchor - from) * factor + size);
  };
  const index = hover ?? times.length - 1;
  const valueText = (s) => (Number.isFinite(s.values[index]) ? (s.right ? s.right.text(s.values[index]) : format(s.values[index])) : '–');
  // Höchster Wert oben, wie die Linien im Diagramm.
  const ordered = hover === null ? [] : [...series].sort((a, b) => (put(b, b.values[hover]) ?? -Infinity) - (put(a, a.values[hover]) ?? -Infinity));

  const timeAt = (e) => from + ((e.clientX - e.currentTarget.getBoundingClientRect().left - PAD.left) / plotWidth) * span;
  const nearest = (e) => {
    if (drag.current) {
      dragged.current ||= Math.abs(e.clientX - drag.current.x) > 3;
      const moved = ((e.clientX - drag.current.x) / plotWidth) * drag.current.span;
      setWindow(drag.current.from - moved, drag.current.from - moved + drag.current.span);
      return;
    }
    const time = timeAt(e);
    setHover(times.reduce((best, t, i) => (Math.abs(t - time) <= Math.abs(times[best] - time) ? i : best), 0));
  };
  const onWheel = (e) => {
    if (zoomable) {
      e.preventDefault();
      zoomBy(e.deltaY < 0 ? 0.8 : 1.25, timeAt(e));
    }
  };
  const onDown = (e) => {
    dragged.current = false;
    if (zoomable && zoom && e.button === 0) {
      drag.current = { x: e.clientX, from, span };
    }
  };
  const onClick = (e) => {
    if (onPick && !dragged.current) {
      const time = timeAt(e);
      onPick(times.reduce((best, t) => (Math.abs(t - time) < Math.abs(best - time) ? t : best), times[0]));
    }
  };
  const onKeyDown = (e) => {
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
      e.preventDefault();
      setHover(Math.max(0, Math.min(times.length - 1, index + (e.key === 'ArrowLeft' ? -1 : 1))));
    }
  };

  return html`<div class="match-chart" ref=${box}>
    ${zoomable ? html`<div class="match-chart-zoom">
      ${zoomExtra}
      <button type="button" aria-label="Hineinzoomen" onClick=${() => zoomBy(0.6)}>＋</button>
      <button type="button" aria-label="Herauszoomen" onClick=${() => zoomBy(1.6)} disabled=${!zoom}>−</button>
      <button type="button" onClick=${() => setZoom(null)} disabled=${!zoom}>Alles</button>
    </div>` : null}
    <svg width=${width} height=${H} viewBox=${`0 0 ${width} ${H}`} tabindex="0" role="img" style=${zoomable && zoom ? { cursor: 'grab' } : onPick ? { cursor: 'crosshair' } : null}
      aria-label=${`${label} im Spielverlauf, Pfeiltasten wählen den Zeitpunkt`} onMouseMove=${nearest} onMouseLeave=${() => { drag.current = null; setHover(null); }}
      onMouseDown=${onDown} onMouseUp=${() => { drag.current = null; }} onWheel=${onWheel} onKeyDown=${onKeyDown}
      onClick=${onClick}>
      <defs><clipPath id=${`match-plot-${clip}`}><rect x=${PAD.left} y="0" width=${plotWidth} height=${H} /></clipPath></defs>
      ${ticks.map((v) => html`<g key=${v}>
        <line class=${v === 0 && area ? 'zero' : 'grid'} x1=${PAD.left} x2=${width - padRight} y1=${y(v)} y2=${y(v)} />
        <text x=${PAD.left - 6} y=${y(v) + 3.5} text-anchor="end">${axis(v)}</text>
        ${rightSeries ? html`<text class="axis-right" x=${width - padRight + 6} y=${y(v) + 3.5} style=${{ fill: rightSeries.color }}>${rightSeries.right.axis(v / (high || 1) * rightSeries.right.range)}</text>` : null}</g>`)}
      ${minutes.map((t) => html`<text key=${t} x=${x(t)} y=${H - 6} text-anchor="middle">${every < 60 ? duration(t) : `${t / 60}m`}</text>`)}
      <g clip-path=${`url(#match-plot-${clip})`}>
      ${area ? [[topSide, padTop, y(0) - padTop], [topSide === 'blue' ? 'red' : 'blue', y(0), padTop + plotHeight - y(0)]].map(([side, top, height]) => html`<g key=${side}>
        <clipPath id=${`match-clip-${clip}-${side}`}><rect x=${PAD.left} y=${top} width=${plotWidth} height=${Math.max(0, height)} /></clipPath>
        <path class="area" clip-path=${`url(#match-clip-${clip}-${side})`} style=${{ fill: sideColor(side) }}
          d=${`${path(series[0].values)} L${x(times[series[0].values.length - 1])} ${y(0)} L${x(times[0])} ${y(0)} Z`} />
      </g>`) : null}
      ${fiveMinutes ? Array.from({ length: Math.floor(end / 300) }, (_, i) => (i + 1) * 300).map((t) => html`<line key=${`five-${t}`} class=${`five-line${mark != null && Math.abs(t - mark) < 60 ? ' on' : ''}`}
        x1=${x(t)} x2=${x(t)} y1=${padTop} y2=${padTop + plotHeight} />`) : null}
      ${picks.map((t, i) => html`<g key=${`pick-${t}`} class="pick-mark"><line x1=${x(t)} x2=${x(t)} y1=${padTop} y2=${padTop + plotHeight} />
        <text x=${x(t)} y=${padTop + 10} text-anchor="middle">${String.fromCharCode(65 + (i % 26))}</text></g>`)}
      ${mark !== null && mark !== undefined ? html`<line class="flag-line mark-line" x1=${x(mark)} x2=${x(mark)} y1=${padTop} y2=${padTop + plotHeight} />` : null}
      ${series.map((s) => html`<path key=${s.key} class=${`series${s.dashed ? ' dashed' : ''}`} d=${path(s.values, s)} style=${{ stroke: s.color }} />`)}
      ${markers.map((m) => {
        const cx = x(times[m.index]);
        const cy = y(series[0].values[m.index]);
        return m.death
          ? html`<path key=${`${m.index}-${m.color}`} class="chart-mark death" style=${{ stroke: m.color }} d=${`M${cx - 4} ${cy - 4} l8 8 M${cx + 4} ${cy - 4} l-8 8`} />`
          : html`<circle key=${`${m.index}-${m.color}`} class="chart-mark" style=${{ fill: m.color }} cx=${cx} cy=${cy} r="4.5" />`;
      })}
      ${flags.map((f, i) => html`<g key=${`flag-${i}`} data-tip=${f.title}>
        <line class="flag-line" x1=${x(f.t)} x2=${x(f.t)} y1=${PAD.top + 8} y2=${padTop + plotHeight} style=${{ stroke: f.color }} />
        <circle class="flag-ring" cx=${x(f.t)} cy=${PAD.top + 8} r="7.5" style=${{ stroke: f.color }} />
        <text class="flag-letter" style=${{ fill: f.ink }} x=${x(f.t)} y=${PAD.top + 8} dy=".35em" text-anchor="middle">${f.letter}</text></g>`)}
      </g>
      ${hover !== null ? html`<g><line class="cursor" x1=${x(times[hover])} x2=${x(times[hover])} y1=${padTop} y2=${padTop + plotHeight} />
        ${series.map((s) => (Number.isFinite(s.values[hover]) ? html`<circle key=${s.key} cx=${x(times[hover])} cy=${y(put(s, s.values[hover]))} r="3.5" style=${{ fill: s.color }} />` : null))}</g>` : null}
    </svg>
    ${hover === null ? null : html`<div class="match-chart-tip" aria-hidden="true"
      style=${x(times[hover]) > width / 2 ? { right: `${width - x(times[hover]) + 10}px` } : { left: `${x(times[hover]) + 10}px` }}>
      <strong>${duration(times[hover])}</strong>
      ${ordered.map((s) => html`<span key=${s.key}>
        <span class=${`match-swatch${s.dashed ? ' dashed' : ''}`} style=${{ borderTopColor: s.color }}></span>
        ${s.player ? html`<${ChampionIcon} data=${data} player=${s.player} size=${14} tip=${null} />` : null}
        <span>${s.label}</span><strong>${valueText(s)}</strong></span>`)}
      ${note?.(hover) ? html`<span class="match-chart-note">${note(hover)}</span>` : null}
    </div>`}
    <div class="match-chart-legend" aria-live="polite">
      <strong>${hover === null ? 'Spielende' : 'Stand'} ${duration(times[index])}</strong>
      ${series.map((s) => html`<span key=${s.key}>
        <span class=${`match-swatch${s.dashed ? ' dashed' : ''}`} style=${{ borderTopColor: s.color }}></span>
        ${s.player ? html`<${ChampionIcon} data=${data} player=${s.player} size=${16} tip=${null} />` : null}
        ${s.label} <strong>${valueText(s)}</strong></span>`)}
    </div>
  </div>`;
}
