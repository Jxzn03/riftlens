// Lane-Verlauf: Rechnen mit den Beiträgen des Modells (ohne Zustand, ohne Anfragen, ohne Markup).
import { number, roleLabel } from './core.js';

/** Level 1 fehlt: Vor den ersten Minions gibt es noch keinen Abstand. */
const FIRST_LEVEL = 2;

/** Chance, in einem einzelnen Spiel vorne zu liegen (Normalverteilung, als logistische Kurve genähert). */
export const aheadChance = (value) => 1 / (1 + Math.exp(-1.702 * value));

/** @param scale Schwellen des Modells: unter `even` ausgeglichen, ab `clear` klar statt leicht verschoben
 *  @param open eine zweite Quelle widerspricht dem Modell */
export function verdict(value, scale, open = false) {
  if (open) {
    return { text: 'Offen', tone: '' };
  }
  if (Math.abs(value) < scale.even) {
    return { text: 'Ausgeglichen', tone: '' };
  }
  const clear = Math.abs(value) >= scale.clear;
  return value > 0 ? { text: clear ? 'Klar vorne' : 'Leicht vorne', tone: 'good' }
    : { text: clear ? 'Klar hinten' : 'Leicht hinten', tone: 'bad' };
}

/** Summe der Beiträge je Minute, samt der Champions auf anderen Lanes (`others`); `off` enthält abgewählte Champions (an ihrer Stelle steht ein durchschnittlicher). */
export function totals(curve, off = null) {
  const sum = [...curve.others];
  const add = (value) => value.forEach((v, i) => { sum[i] += v; });
  const on = (champion) => !off?.has(champion);
  curve.shares.filter((s) => on(s.champion)).forEach((s) => add(s.value));
  curve.pairs.filter((p) => on(p.ally) && on(p.enemy)).forEach((p) => add(p.value));
  return sum;
}

/**
 * Vorteil deiner Seite je Spieldauer-Abschnitt in Prozentpunkten, gemittelt über die Duelle (wie `Curve.late` im
 * Backend); abgewählte Champions zählen als durchschnittlich. Leer, wenn Daten eines Champions fehlen.
 */
export function lateOf(curve, off = null) {
  if (curve.shares.some((s) => !s.late.length)) {
    return [];
  }
  const on = curve.shares.filter((s) => !off?.has(s.champion));
  return curve.shares[0].late.map((_, i) => on.reduce((sum, s) => sum + (s.ally ? 1 : -1) * s.late[i], 0) / curve.pairs.length);
}

/** Wert zu einer Game-Minute (Minute 1 ist der erste Eintrag), dazwischen linear. */
function atMinute(values, minute) {
  const position = Math.min(values.length, Math.max(1, minute)) - 1;
  const low = Math.floor(position);
  const high = Math.min(values.length - 1, low + 1);
  return values[low] + (position - low) * (values[high] - values[low]);
}

export const last = (list) => list[list.length - 1];

export function levelPoints(curve, sum) {
  return curve.levelMinutes.map((minute, i) => ({ level: i + 1, minute }))
    .filter((p) => p.level >= FIRST_LEVEL && p.minute <= sum.length)
    .map((p) => {
      const value = atMinute(sum, p.minute);
      return { ...p, value, chance: aheadChance(value), gold: value * atMinute(curve.spread, p.minute) };
    });
}

/** Stand am Ende der Lane (Minute 14). */
export const laneEnd = (curve, sum) => ({ value: last(sum), gold: last(sum) * last(curve.spread) });

export const roundGold = (gold) => `${gold < 0 ? '−' : '+'}${number(Math.round(Math.abs(gold) / 10) * 10)}`;

export const BOT_ROLES = ['BOTTOM', 'UTILITY'];

/** Einträge der Ansicht von Top bis Botlane; die Botlane zusammen, sobald alle vier Champions feststehen. */
export function entriesOf({ roles, botlane }) {
  const bot = (l) => BOT_ROLES.includes(l.role);
  const single = roles.filter((l) => !botlane || !bot(l)).map((l) => ({ key: l.role, roles: [l.role], lanes: [l], curve: l.curve }));
  return botlane ? [...single, { key: 'BOTLANE', roles: BOT_ROLES, lanes: roles.filter(bot), curve: botlane.curve }] : single;
}

/** Beste und schwächste Lane des Drafts; `null`, wenn keine vorne bzw. hinten liegt. */
export function laneExtremes(lanes) {
  if (!lanes) {
    return { best: null, worst: null };
  }
  const all = entriesOf(lanes).map((entry) => ({ title: entry.key === 'BOTLANE' ? 'Botlane' : roleLabel(entry.key), lanes: entry.lanes, value: last(totals(entry.curve)) }))
    .map((e) => ({ ...e, chance: aheadChance(e.value) })).sort((a, b) => b.value - a.value);
  const best = all[0];
  const worst = last(all);
  return { best: best?.value >= lanes.scale.even ? best : null, worst: worst?.value <= -lanes.scale.even ? worst : null };
}
