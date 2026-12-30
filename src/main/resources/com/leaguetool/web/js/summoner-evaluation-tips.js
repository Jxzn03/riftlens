// Evaluation im Summoner-Tab: macht aus den gezählten Belegen des Backends (`EvaluationFindings`) konkrete Tipps.
// Ein Rat steht nur dort, wo der Spieler schlechter dasteht als seine Gegner; sonst bleibt es bei der Zahl.
import { percent } from './core.js';

const MAX_FOUND = 4;
const MIN_FOUND = 2;
export const POSITIONS = { TOP: 'Toplaner', JUNGLE: 'Jungler', MIDDLE: 'Midlaner', BOTTOM: 'ADC', UTILITY: 'Support' };
const PHASES = ['vor Minute 10', 'zwischen Minute 10 und 20', 'zwischen Minute 20 und 30', 'nach Minute 30'];
const ZONES = { own: 'in deiner Kartenhälfte', river: 'am Fluss und auf der Mittellinie', enemy: 'in der gegnerischen Kartenhälfte' };
const number = (v, digits = 1) => v.toLocaleString('de-DE', { minimumFractionDigits: digits, maximumFractionDigits: digits });

/** Allgemeines Spielwissen je Kennzahl, wenn die Spiele wenig hergeben; `JUNGLE` und `UTILITY` ersetzen den allgemeinen Text. */
const ADVICE = {
  DEATHS: {
    all: ['Nach jedem Tod kurz festhalten: Wusste ich, wo der Jungler war, und was wollte ich dort? Meist wiederholen sich ein oder zwei Muster.',
      'Ohne Sicht auf mehrere Gegner nicht über den Fluss hinaus pushen.'],
    JUNGLE: ['Vor dem Gang in den gegnerischen Jungle prüfen, welche Lanes zuerst helfen können.',
      'Einen verlorenen Kampf früh verlassen, statt noch einen Kill zu suchen: Danach fehlt der Smite am nächsten Objective.'],
    UTILITY: ['Wards mit einem Mitspieler oder nach dem Pushen der Wave setzen, nicht allein im Dunkeln.',
      'Vor Drache und Baron früher da sein: Wer zuerst Sicht hat, muss nicht hineinlaufen.'],
  },
  DEATHS10: {
    all: ['Vor dem ersten Gank-Fenster einen Ward setzen und die Wave nicht ohne Sicht nach vorn schieben.',
      'Bei wenig Leben und Mana lieber eine Wave verlieren und zurückkehren, als auf Kosten eines Todes zu bleiben.'],
    JUNGLE: ['Den ersten Clear vorher planen und nur Lanes ganken, die CC oder eine gute Wave haben.',
      'Ist der gegnerische Jungler früh stärker, Camps auf der anderen Kartenseite nehmen.'],
  },
  CS10: {
    all: ['Zehn Minuten Last-Hits im Übungstool, erst ohne Fähigkeiten, dann unter dem Turm.',
      'Erst nach dem Pushen einer Wave zurückkehren, damit unter dem Turm wenig verloren geht.'],
    JUNGLE: ['Den Clear im Übungstool wiederholen, bis alle sechs Camps ohne Pause sitzen.',
      'Ganks auf dem Weg zum nächsten Camp planen, statt für einen unsicheren Gank Camps stehen zu lassen.'],
  },
  XP15: {
    all: ['Waves mitnehmen, auch wenn der letzte Treffer nicht gelingt: Erfahrung gibt es schon in der Nähe.',
      'Roams und Rückkehr so legen, dass gerade keine Wave unter dem eigenen Turm stirbt.'],
    JUNGLE: ['Nach jedem Gank sofort zum nächsten Camp; Camps nicht lange stehen lassen.',
      'Kommt ein Gank nicht zustande, abbrechen statt im Gebüsch zu warten.'],
    UTILITY: ['Nach dem Roamen zügig zurück oder direkt weiter, möglichst selten zwischen den Lanes stehen.',
      'Frühe Tode vermeiden: Sie kosten auf der Bot-Lane meist mehrere Waves Erfahrung.'],
  },
  CS_LATE: {
    all: ['Zwischen zwei Kämpfen immer die nächste sichere Side-Wave holen, statt in der Mitte zu warten.',
      'Vor jedem Objective eine Wave pushen: bringt Gold und zwingt einen Gegner zum Verteidigen.'],
    JUNGLE: ['Eigene Camps nehmen, sobald sie wieder da sind; der Weg zum nächsten Kampf führt meist an einem vorbei.',
      'Ganks und Kämpfe auf die Seite legen, auf der die nächsten Camps stehen.'],
  },
  DAMAGE_MINUTE: {
    all: ['In Kämpfen zuerst das nächste erreichbare Ziel angreifen, statt auf den Carry zu warten.',
      'Prüfen, ob es an den Champions liegt: Tanks und Utility-Picks machen naturgemäß weniger Schaden.'],
  },
  VISION_MINUTE: {
    all: ['Den Trinket nie voll geladen mit sich tragen.', 'Vor einem Objective rechtzeitig Sicht aufbauen, nicht erst, wenn es da ist.'],
  },
  CONTROL_WARDS: {
    all: ['Bei jeder Rückkehr einen Control Ward kaufen, solange der letzte nicht mehr steht.',
      'Dort setzen, wo das Team ihn verteidigen kann, z. B. am eigenen Jungle-Eingang.'],
  },
  OBJECTIVE_DAMAGE: {
    all: ['Nach einem gewonnenen Kampf zuerst fragen: Welcher Turm, Drache oder Baron ist jetzt frei?',
      'Mit Vorsprung die Wave bis zum Turm mitnehmen, statt sofort zurückzukehren.'],
    JUNGLE: ['Den nächsten Drachen oder Herold im Blick behalten und vorher die nahen Camps geleert haben.',
      'Ganks vor einem Objective auf die Seite legen, auf der es erscheint.'],
  },
};
const generalFor = (metric, role) => ADVICE[metric]?.[role] || ADVICE[metric]?.all || [];


/** Was gegen Tode in diesem Zeitraum hilft; erst für Jungler, dann für alle anderen. */
const PHASE_ADVICE = [
  ['Bis Minute 10 nur ganken, wenn die Lane CC hat oder der Gegner über der Mitte steht; sonst weiter zum nächsten Camp.',
    'Bis Minute 10 die Wave nur über die Mitte schieben, wenn ein Ward steht oder der gegnerische Jungler gerade woanders zu sehen war.'],
  ['Ab Minute 10 vor jedem Weg in den gegnerischen Jungle zählen: Fehlen mehr als zwei Gegner auf der Karte, umdrehen.',
    'Sobald der erste Turm fällt, nur so weit vorgehen, wie Wards stehen; fehlen drei Gegner auf der Karte, zurück.'],
  ['Ab Minute 20 nicht mehr allein vor dem Team laufen: Erst Camps auf der sicheren Seite, dann gemeinsam zum Objective.',
    'Ab Minute 20 Side-Waves nur bis zur Mitte schieben, wenn dein Team nicht auf derselben Kartenseite steht.'],
  ['Nach Minute 30 nur noch mit dem Team bewegen: Ein Tod kostet hier oft Baron oder das Spiel.',
    'Nach Minute 30 nur noch mit dem Team bewegen: Ein Tod kostet hier oft Baron oder das Spiel.'],
];
const ZONE_ADVICE = {
  own: 'Bei Rückstand den eigenen Jungle-Eingang mit einem Control Ward sichern und Camps oder Waves dort abgeben, wo drei Gegner stehen.',
  river: 'Nicht als Erster ohne Sicht in den Fluss: vorher einen Ward hineinsetzen oder auf einen Mitspieler warten.',
  enemy: 'Vor dem Überschreiten der Mitte den Rückweg festlegen und nach einem Kill oder Camp sofort gehen.',
};
const KILLER_ADVICE = {
  JUNGLE: 'Beim Laden merken, auf welcher Seite er startet, und bei jedem Wegtauchen annehmen, dass er zu dir kommt.',
  UTILITY: 'Seine CC-Fähigkeit abwarten, bevor du in Reichweite gehst; danach hast du ein Zeitfenster.',
};
const killerAdvice = (position, role) => (position === role ? 'Die ersten Duelle meiden, bis du sein Champion-Matchup und seine Level-Vorteile kennst; Trades nur mit einsatzbereiten Fähigkeiten.'
  : KILLER_ADVICE[position] || `Vor jedem Kampf auf der Karte nachsehen, wo der gegnerische ${POSITIONS[position]} ist, und ohne ihn in Sicht nicht anfangen.`);

const SEGMENT_ADVICE = {
  JUNGLE: {
    '0–5': 'Den vollen Clear im Übungstool nachspielen; Vorlagen mit Zeiten stehen im Champions-Tab beim Champion unter „Jungle-Clears“.',
    '5–10': 'Zwischen Minute 5 und 10 höchstens einen Gank ohne Ertrag zulassen und danach zuerst die stehenden Camps nehmen.',
    '10–15': 'Vor jedem Weg zu einem Kampf ein Camp mitnehmen, das am Weg liegt.',
    '15–20': 'Nach jedem Objective erst die eigene Jungle-Seite leeren, dann neu gruppieren.',
  },
  all: {
    '0–5': 'Die ersten fünf Minuten im Übungstool nur mit Autoattacks last-hitten, bis du den Wert deiner Gegner sicher erreichst.',
    '5–10': 'Die Rückkehr so legen, dass du vorher eine Wave in den gegnerischen Turm schiebst.',
    '10–15': 'Beim Roamen erst die Wave schieben, dann gehen; ohne geschobene Wave bleiben.',
    '15–20': 'Jede Minute eine Side-Wave holen, bevor du dich dem Team anschließt.',
  },
};

/** Beleg → Satz mit den Zahlen und, wenn der Spieler hier zurückliegt, was er anders machen soll. */
function describe(finding, role, { show, championName, lastPlayed, selectable }) {
  const { code, key, own, opponent, count, games } = finding;
  const clear = finding.certainty !== 'none';
  const than = (value) => `(deine Gegner ${percent(value, 0)})`;
  const jungle = role === 'JUNGLE';
  switch (code) {
    case 'PHASE': return { fact: `${clear ? 'Am meisten verlierst du' : 'Kein Zeitraum fällt klar ab, am ehesten'} ${PHASES[key]}: ${number(own)} Tode je Spiel, deine Gegner ${number(opponent)} (${games} Spiele mit Timeline).`,
      advice: clear ? PHASE_ADVICE[key][jungle ? 0 : 1] : null };
    case 'ALONE': return { fact: `${percent(own, 0)} deiner Tode passieren ohne Mitspieler im Kampf ${than(opponent)}.`,
      advice: 'Vor dem Vorgehen prüfen, ob ein Mitspieler in wenigen Sekunden da sein kann; sonst abdrehen.' };
    case 'OBJECTIVE': return { fact: `Nach ${percent(own, 0)} deiner Tode nimmt der Gegner binnen einer Minute Drache, Herold oder Baron ${than(opponent)}.`,
      advice: 'In der Minute vor einem Objective keinen Kampf mehr suchen, den du nicht brauchst.' };
    case 'ZONE': return { fact: `${percent(own, 0)} deiner Tode liegen ${ZONES[key]} ${than(opponent)}.`, advice: ZONE_ADVICE[key] };
    case 'KILLER': return { fact: `${percent(own, 0)} deiner Tode gehen an den gegnerischen ${POSITIONS[key]} ${than(opponent)}.`, advice: killerAdvice(key, role) };
    case 'SEGMENT': return clear
      ? { fact: `Am meisten verlierst du zwischen Minute ${key.replace('–', ' und ')}: ${number(own)} CS, deine Gegner ${number(opponent)} (${games} Spiele mit Timeline).`,
        advice: role === 'UTILITY' ? null : (SEGMENT_ADVICE[role] || SEGMENT_ADVICE.all)[key] }
      : { fact: `In keinem 5-Minuten-Abschnitt liegst du bei den CS klar zurück (${games} Spiele mit Timeline).`, advice: null };
    case 'FEW_WARDS': return { fact: `In ${count} von ${games} Spielen hast du höchstens einen Control Ward gekauft (${percent(own, 0)}, deine Gegner ${percent(opponent, 0)}).`,
      advice: clear ? 'Bei der ersten und zweiten Rückkehr je einen kaufen, noch vor dem Rest des Goldes.' : null };
    case 'CHAMPION': return { fact: `Am schwächsten mit ${championName(key)}: ${show(own)} statt üblicher ${show(opponent)} (${count} Spiele${lastPlayed(key) ? `, zuletzt ${lastPlayed(key)}` : ''}).`,
      advice: selectable(key) ? `Hier zuerst ansetzen: oben ${championName(key)} wählen und die Spiele unten ansehen.`
        : 'Hier zuerst ansetzen: gezielt üben, bevor es wieder Ranked geht.' };
    default: return null;
  }
}

/** `found` sind Tipps aus den eigenen Spielen, `general` ergänzt nur, wenn davon zu wenige einen Rat enthalten. */
export function concreteTips(focus, role, names) {
  const found = focus.findings.map((f) => ({ ...describe(f, role, names), maybe: f.certainty === 'maybe' })).filter((t) => t.fact).slice(0, MAX_FOUND);
  const advised = found.filter((t) => t.advice).length;
  return { found, general: advised >= MIN_FOUND ? [] : generalFor(focus.metric, role).slice(0, MIN_FOUND - advised) };
}
