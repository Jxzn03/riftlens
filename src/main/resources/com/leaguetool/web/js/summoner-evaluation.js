// Summoner-Tab, Bereich „Evaluation“: woran der Spieler am besten arbeitet. Verglichen wird mit den direkten Gegnern auf derselben
// Position, über alle gespeicherten Spiele des Profils (`POST summoner/evaluation`, nur aus dem Cache); Regeln und Hebel stehen in `PlayerEvaluation`. Keine Gesamtnote.
import { html, useEffect, useMemo, useState } from '/vendor/htm-preact.js';
import { api, percent, useAdvancedTips, useStore, winRateTone } from './core.js';
import { Card, ChampionLink, DataGrid, DeltaBar, ErrorNote, Loading, MoreToggle, Segmented, Select, Tag } from './ui.js';
import { sessionStats, habit, statGroup, addStat, HABIT_GAMES } from './summoner-stats.js';
import { RIFT_QUEUES } from './summoner-records.js';
import { MatchDetail } from './summoner-match.js';
import { duration } from './summoner-match-base.js';
import { POSITIONS, concreteTips } from './summoner-evaluation-tips.js';
import { reportUnexpected } from './errors.js';

const TOP = 3;
/** Ab so vielen Prozentpunkten lohnt eine Empfehlung: Bei Hunderten Spielen ist auch ein winziger Abstand belegt. */
const MIN_IMPACT = 0.5;
const TOP_STRENGTHS = 6;
/** So viele Picks stehen ohne Aufklappen da. */
const TOP_CHAMPIONS = 5;
/** Weitere Positionen stehen bei den Empfehlungen nur zur Wahl, wenn sie wirklich gespielt werden (Nutzerwunsch 29.12.2026): genug Spiele und genug Anteil. */
const ROLE_GAMES = 10;
const ROLE_SHARE = 0.15;

const fixed = (digits) => (v) => v.toLocaleString('de-DE', { minimumFractionDigits: digits, maximumFractionDigits: digits });
const share = (v) => percent(v, 1);

/** Beschriftung und Format je Kennzahl des Backends. */
const METRICS = {
  DEATHS: ['Tode je Spiel', fixed(1)],
  DEATHS10: ['Tode vor Minute 10', fixed(1)],
  ISOLATED: ['Tode ohne Mitspieler im Kampf', fixed(1)],
  SHUTDOWN: ['Tode mit Shutdown-Gold', fixed(1)],
  DEAD_SHARE: ['Anteil der Spielzeit tot', share],
  CS10: ['CS bis Minute 10', fixed(1)],
  XP15: ['Erfahrung bei Minute 15', fixed(0)],
  GOLD10: ['Gold bei Minute 10', fixed(0)],
  GOLD15: ['Gold bei Minute 15', fixed(0)],
  KILLS10: ['Kills vor Minute 10', fixed(1)],
  PLATES: ['Turmplatten mit Beteiligung', fixed(1)],
  CS_LATE: ['CS pro Minute nach Minute 10', fixed(1)],
  GOLD_MINUTE: ['Gold pro Minute', fixed(0)],
  DAMAGE_MINUTE: ['Schaden pro Minute', fixed(0)],
  DAMAGE_SHARE: ['Schadensanteil im Team', share],
  KILLS: ['Kills', fixed(1)],
  ASSISTS: ['Assists', fixed(1)],
  PARTICIPATION: ['Killbeteiligung', share],
  SOLO_KILLS: ['Solo-Kills', fixed(1)],
  TANK: ['Erlittener und verhinderter Schaden pro Minute', fixed(0)],
  HEAL: ['Heilung und Schilde für Mitspieler pro Minute', fixed(0)],
  CONTROL: ['Sekunden CC', fixed(0)],
  VISION_MINUTE: ['Vision Score pro Minute', fixed(2)],
  CONTROL_WARDS: ['Control Wards', fixed(1)],
  WARDS_PLACED: ['Platzierte Wards', fixed(1)],
  WARDS_KILLED: ['Zerstörte Wards', fixed(1)],
  OBJECTIVE_DAMAGE: ['Schaden an Objectives pro Minute', fixed(0)],
  TURRET_DAMAGE: ['Schaden an Türmen pro Minute', fixed(0)],
  TURRETS: ['Turm-Beteiligungen', fixed(1)],
  MONSTERS: ['Team-Anteil an Drachen, Herolden, Grubs', share],
};

const GROUPS = [
  ['Überleben', ['DEATHS', 'DEATHS10', 'ISOLATED', 'SHUTDOWN', 'DEAD_SHARE']],
  ['Lane und Spielbeginn', ['CS10', 'XP15', 'GOLD10', 'GOLD15', 'KILLS10', 'PLATES']],
  ['Farm und Gold', ['CS_LATE', 'GOLD_MINUTE']],
  ['Kampf', ['DAMAGE_MINUTE', 'DAMAGE_SHARE', 'KILLS', 'ASSISTS', 'PARTICIPATION', 'SOLO_KILLS', 'TANK', 'HEAL', 'CONTROL']],
  ['Vision', ['VISION_MINUTE', 'CONTROL_WARDS', 'WARDS_PLACED', 'WARDS_KILLED']],
  ['Objectives', ['OBJECTIVE_DAMAGE', 'TURRET_DAMAGE', 'TURRETS', 'MONSTERS']],
];

/** Je Arbeitsbereich: Titel, verwandte Kennzahlen als Beleg. */
const TOPICS = {
  SURVIVAL: ['Weniger sterben', ['DEATHS', 'DEATHS10', 'ISOLATED', 'SHUTDOWN']],
  LANE: ['Besserer Spielbeginn', ['CS10', 'XP15', 'GOLD15', 'DEATHS10']],
  FARM: ['Nach Minute 10 weiter farmen', ['CS_LATE', 'GOLD_MINUTE']],
  DAMAGE: ['Mehr Schaden in Kämpfen', ['DAMAGE_MINUTE', 'DAMAGE_SHARE', 'PARTICIPATION', 'DEAD_SHARE']],
  VISION: ['Mehr Vision', ['VISION_MINUTE', 'CONTROL_WARDS', 'WARDS_PLACED', 'WARDS_KILLED']],
  OBJECTIVES: ['Vorteile in Objectives umsetzen', ['OBJECTIVE_DAMAGE', 'TURRETS', 'MONSTERS']],
};

/** Riots Feld für die ersten zehn Minuten endet beim ADC schon etwa bei Minute 9. */
const labelOf = (metric, role) => (metric === 'CS10' && role === 'BOTTOM' ? 'CS bis etwa Minute 9' : METRICS[metric][0]);

const IMPACT_TIP = `Wie stark der Wert mit späteren Siegen zusammenhängt (38.799 Ranked-Spiele), mal deinem Rückstand.
Bewusst nur grob: Es ist ein Zusammenhang, keine Zusage.`;
/** Stufen des Hebels nach der geschätzten Wirkung in Prozentpunkten; die Zahl selbst wäre genauer, als sie belegt ist. */
const leverOf = (impact) => (impact <= -3 ? 'groß' : impact <= -1.5 ? 'mittel' : 'klein');
const VERDICTS = {
  weak: ['bad-tag', 'Belegt', 'Der Abstand zu deinen Gegnern ist klar größer als der übliche Zufall'],
  tendency: ['honey', 'Tendenz', 'Wahrscheinlich, aber bei so vielen Spielen noch nicht sicher'],
};
const isWeak = (v) => v.verdict === 'weak' || v.verdict === 'tendency';

/** Antwort des Backends, wahlweise nur für einen Champion, `combined` = alle eigenen Konten; lädt neu, wenn Timelines nachgeholt wurden. */
function useEvaluation(champion, result, combined) {
  const [state, setState] = useState({ data: null, error: null });
  const version = useStore((s) => s.momentsVersion);
  useEffect(() => {
    let current = true;
    const profile = combined ? { combined: true } : { riotId: `${result.gameName}#${result.tagLine}`, platform: result.platform };
    api.post('/api/summoner/evaluation', { ...profile, champion: Number(champion) || 0 })
      .then((data) => current && setState({ data, error: null }))
      .catch((error) => {
        reportUnexpected(error);
        if (current) {
          setState({ data: null, error });
        }
      });
    return () => { current = false; };
  }, [champion, result, combined, version]);
  return state;
}

const day = (at) => new Date(at).toLocaleDateString('de-DE', { day: '2-digit', month: '2-digit' });

/** Ziel in zählbaren Einheiten, wo der Schnitt allein wenig sagt. */
function goalText(metric, own, goal) {
  const step = Math.abs(goal - own);
  if (metric === 'DEATHS' || metric === 'DEATHS10') {
    const fewer = Math.max(1, Math.round(step * 10));
    return `auf 10 Spiele rund ${fewer} ${fewer === 1 ? 'Tod' : 'Tode'} weniger`;
  }
  if (metric === 'CONTROL_WARDS') return `auf 10 Spiele rund ${Math.max(1, Math.round(step * 10))} mehr`;
  if (metric === 'CS_LATE') return `rund ${Math.max(1, Math.round(step * 10))} CS mehr je 10 Minuten`;
  return 'halber Weg zum Üblichen';
}

/** Einheit je Kennzahl für ein einzelnes Spiel. */
const UNITS = {
  DEATHS: 'Tode', CS10: 'CS', XP15: 'Erfahrung', CS_LATE: 'CS/min', DAMAGE_MINUTE: 'Schaden/min', VISION_MINUTE: 'Vision/min',
  CONTROL_WARDS: 'Control Wards', OBJECTIVE_DAMAGE: 'Objective-Schaden/min',
};

function ReviewRow({ review, focus, data, open, onToggle }) {
  const metric = focus.topic === 'SURVIVAL' ? 'DEATHS' : focus.metric;
  const show = (v) => (Number.isInteger(v) ? fixed(0)(v) : METRICS[metric][1](v));
  const name = (key) => data.championByKey.get(key)?.name || 'Unbekannt';
  return html`<li><button type="button" class="focus-review" aria-expanded=${open} onClick=${onToggle}>
    <strong>${name(review.champion)}</strong> gegen ${name(review.opponent)} · ${day(review.at)} · <span class=${review.win ? 'good' : 'bad'}>${review.win ? 'Sieg' : 'Niederlage'}</span>
    ${' · '}${show(review.own)} ${UNITS[metric]}, Gegner ${show(review.opponentValue)}</button>
    ${review.deaths.length ? html`<small class="muted">Tode: ${review.deaths.map((d) => `${duration(d.t)}${d.killer ? ` ${POSITIONS[d.killer]}` : ''}${d.alone ? ' (allein)' : ''}`).join(' · ')}</small>` : null}</li>`;
}

const lastPlayed = (history, key) => {
  const at = history.reduce((max, m) => (String(m.championKey) === key ? Math.max(max, m.endedAt || m.startedAt || 0) : max), 0);
  return at ? new Date(at).toLocaleDateString('de-DE', { month: '2-digit', year: 'numeric' }) : null;
};

/** @param selectable  hat der Champion auf dieser Position genug Spiele für die Auswahl oben? */
const tipsFor = (focus, role, data, history, selectable) => concreteTips(focus, role, { show: METRICS[focus.metric][1], selectable,
  championName: (key) => data.championByKey.get(Number(key))?.name || 'diesem Champion', lastPlayed: (key) => lastPlayed(history, key) });

/** @param weak  Schwäche mit Kosten; sonst ein Bereich ohne Rückstand, in dem ein Muster auffällt */
function FocusCard({ focus, rank, values, role, data, history, selectable, weak, open, onOpen }) {
  const [title, related] = TOPICS[focus.topic];
  const main = values.get(focus.metric);
  const show = METRICS[focus.metric][1];
  const [kind, verdict, tip] = weak ? VERDICTS[focus.verdict] : ['', 'Feinschliff', 'Insgesamt keine Schwäche gegenüber deinen Gegnern, aber einzelne Muster fallen auf'];
  const others = related.filter((key) => key !== focus.metric && values.has(key)).map((key) => values.get(key));
  const line = (v) => html`<li key=${v.metric}>${labelOf(v.metric, role)}: <strong>${METRICS[v.metric][1](v.own)}</strong>
    <span class="muted"> statt ${METRICS[v.metric][1](v.expected)}${v.games === main.games ? '' : ` (${v.games} Spiele)`}</span></li>`;
  const alsoWeak = others.filter(isWeak);
  const against = weak ? others.filter((v) => v.verdict === 'strong') : [];
  const goal = (main.own + main.expected) / 2;
  const fair = show(main.expected) !== show(main.opponent);
  const tips = tipsFor(focus, role, data, history, selectable);
  const found = tips.found.filter((t) => weak || t.advice);
  return html`<article class="focus-card">
    <header><span class="rec-rank">${rank}</span><h4>${title}</h4><span data-tip=${tip}><${Tag} kind=${kind}>${verdict}<//></span></header>
    <p class="focus-value"><strong>${show(main.own)}</strong> <span>${labelOf(focus.metric, role)}</span></p>
    <p class="muted small">Deine Gegner auf derselben Position: ${show(main.opponent)}${fair ? html` · <span data-tip="Deine Champions bringen hier von sich aus mehr oder weniger mit als die deiner Gegner. Verglichen wirst du mit diesem Wert.">mit deinen Champions üblich: <strong>${show(main.expected)}</strong></span>` : ''} · aus ${main.games} Spielen${focus.latest === null ? ''
      : ` · letzte 30: ${show(focus.latest)} bei üblichen ${show(focus.latestExpected)}`}</p>
    ${weak ? html`<p class="small" data-tip=${IMPACT_TIP}>Hebel: <strong class="bad">${leverOf(focus.impact)}</strong></p>
      <p class="small">Nächstes Ziel: <strong>${show(goal)}</strong> (${goalText(focus.metric, main.own, goal)})</p>` : null}
    ${alsoWeak.length ? html`<div><small class="muted">Passt dazu</small><ul class="focus-more">${alsoWeak.map(line)}</ul></div>` : null}
    ${against.length ? html`<div data-tip="Hier liegst du klar vor deinen Gegnern. Der Rückstand oben wiegt dann vielleicht weniger schwer."><small class="muted">Dagegen spricht</small><ul class="focus-more">${against.map(line)}</ul></div>` : null}
    ${found.length ? html`<div class="focus-advice"><small class="muted">Das zeigen deine Spiele</small><ul>${found.map((t) => html`<li key=${t.fact}>${t.maybe ? html`<em class="muted" data-tip="Auffällig, kann aber noch Zufall sein">Vermutung: </em>` : null}${t.fact}
      ${t.advice ? html` <strong>${t.advice}</strong>` : null}</li>`)}</ul></div>` : null}
    ${weak && tips.general.length ? html`<div class="focus-advice"><small class="muted">Allgemein hilft</small><ul>${tips.general.map((text) => html`<li key=${text}>${text}</li>`)}</ul></div>` : null}
    ${focus.reviews.length ? html`<div class="focus-advice"><small class="muted">Diese Spiele ansehen (deutlichste der letzten 30)</small><ul class="focus-reviews">${focus.reviews.map((review) => html`<${ReviewRow}
      key=${review.id} review=${review} focus=${focus} data=${data} open=${open === review.id} onToggle=${() => onOpen(open === review.id ? null : review.id)} />`)}</ul></div>` : null}
  </article>`;
}

function FocusSection({ role, values, data, history, selectable, onSearch }) {
  const [open, setOpen] = useState(null);
  const [tab, setTab] = useState('overview');
  const advanced = useAdvancedTips();
  const behind = role.focus.filter((f) => isWeak(f) && f.impact <= -MIN_IMPACT);
  const weak = behind.filter((f) => f.state === 'open').slice(0, TOP);
  const solved = [['gone', 'In den letzten 30 Spielen aufgeholt'], ['maybe', 'Vermutlich aufgeholt, weiter beobachten']]
    .map(([state, title]) => [title, behind.filter((f) => f.state === state)]).filter(([, list]) => list.length);
  const strong = role.values.filter((v) => v.verdict === 'strong').sort((a, b) => Math.abs(b.gap) - Math.abs(a.gap)).slice(0, TOP_STRENGTHS);
  const shown = weak.length ? weak : role.focus.filter((f) => !behind.includes(f) && tipsFor(f, role.role, data, history, selectable).found.some((t) => t.advice)).slice(0, TOP);
  const review = shown.flatMap((f) => f.reviews).find((r) => r.id === open);
  return html`<${Card} title="Daran arbeitest du am besten" aside=${html`<span class="muted" data-tip="Alle gespeicherten Spiele auf dieser Position. Was in den letzten 30 Spielen aufgeholt ist, zählt nicht mehr als Schwäche">${role.label} · ${role.games} Spiele · ${percent(role.wins / role.games)} Winrate</span>`}>
    ${weak.length ? null : html`<p>Keine nennenswerte Schwäche gegenüber deinen direkten Gegnern, die über den Zufall hinausgeht.${shown.length ? ' Einzelne Muster fallen trotzdem auf:' : ''}</p>`}
    <div class="focus-grid">${shown.map((focus, i) => html`<${FocusCard} key=${focus.topic} focus=${focus} rank=${i + 1} values=${values} role=${role.role}
      data=${data} history=${history} selectable=${selectable} weak=${weak.length > 0} open=${open} onOpen=${setOpen} />`)}</div>
    ${review ? html`<div class="focus-match"><${MatchDetail} key=${review.id} id=${review.id} data=${data} onSearch=${onSearch} tab=${tab} onTab=${setTab} /></div>` : null}
    ${solved.filter(([title]) => advanced || !title.startsWith('Vermutlich')).map(([title, list]) => html`<p class="muted small" key=${title}>${title}: ${list.map((f) => `${labelOf(f.metric, role.role)} (letzte 30: ${METRICS[f.metric][1](f.latest)}, üblich ${METRICS[f.metric][1](f.latestExpected)})`).join(', ')}.</p>`)}
    ${strong.length ? html`<div class="style-tags"><small class="muted">Stärken:</small>${strong.map((v) => html`<span key=${v.metric}
      data-tip=${`Du ${METRICS[v.metric][1](v.own)}, üblich ${METRICS[v.metric][1](v.expected)}`}><${Tag} kind="good-tag">${labelOf(v.metric, role.role)}<//></span>`)}</div>` : null}
  <//>`;
}

/** Gewohnheiten rund um das Spiel, nur wenn sie über dem Zufall liegen (Regeln wie im Spielstil). */
function habitsOf(matches, data) {
  const valid = matches.filter((m) => !m.remake && RIFT_QUEUES.has(m.queueId));
  if (valid.length < HABIT_GAMES) {
    return { games: valid.length, found: [] };
  }
  const all = statGroup();
  const champions = new Map();
  valid.forEach((m) => {
    addStat(all, m);
    if (!champions.has(m.championKey)) champions.set(m.championKey, statGroup({ name: m.championName }));
    addStat(champions.get(m.championKey), m);
  });
  const { after, nth } = sessionStats(valid);
  const late = statGroup();
  nth.slice(3).forEach((g) => { late.games += g.games; late.wins += g.wins; });
  const checks = [
    [after.loss, 'Nach einer Niederlage', 'Kurz Pause machen, statt sofort neu zu suchen.'],
    [after.cold, 'Nach drei oder mehr Niederlagen in Folge', 'Eine feste Grenze setzen: nach zwei Niederlagen in Folge Schluss für heute.'],
    [late, 'Ab dem vierten Spiel einer Session', 'Kürzere Sessions planen.'],
    ...[...champions].map(([key, g]) => [g, `Mit ${data.championByKey.get(key)?.name || g.name}`, 'Seltener spielen oder gezielt üben, bevor es wieder Ranked geht.']),
  ];
  // „sonst“ sind nur die übrigen Spiele; bei einem Abstand zum Schnitt gibt es immer welche.
  return { games: valid.length, found: checks.map(([g, label, text]) => ({ g, label, text, gap: habit(g, all) })).filter((h) => h.gap < 0)
    .map((h) => ({ ...h, others: (all.wins - h.g.wins) / (all.games - h.g.games) })) };
}

function HabitsCard({ matches, data }) {
  const habits = useMemo(() => habitsOf(matches, data), [matches, data]);
  return html`<${Card} title="Gewohnheiten" aside=${html`<span class="muted">alle Positionen und Champions · ${habits.games} Spiele</span>`}>
    ${habits.found.length ? html`<ul class="habit-list">${habits.found.map((h) => html`<li key=${h.label}><strong>${h.label}</strong> gewinnst du
        <strong class="bad"> ${percent(h.g.wins / h.g.games)}</strong> von ${h.g.games} Spielen, sonst ${percent(h.others)}. ${h.text}</li>`)}</ul>`
      : html`<p class="muted">${habits.games < HABIT_GAMES ? `Erst ab ${HABIT_GAMES} Spielen auf Summoner's Rift.`
        : `Nichts Auffälliges: Weder Niederlagen davor noch lange Sessions noch einzelne Champions (ab ${HABIT_GAMES} Spielen) senken deine Winrate über den Zufall hinaus.`}</p>`}
  <//>`;
}

function ValuesCard({ role, values }) {
  const advanced = useAdvancedTips();
  const rows = GROUPS.flatMap(([title, keys]) => {
    const known = keys.filter((key) => values.has(key)).map((key) => values.get(key));
    return known.length ? [[html`<strong class="muted">${title}</strong>`, '', '', '', '', '', '', ''], ...known.map((v) => {
      const show = METRICS[v.metric][1];
      const tone = isWeak(v) ? 'bad' : v.verdict === 'strong' || v.verdict === 'good' ? 'good' : '';
      const other = (value) => (value === null ? '–' : show(value));
      return [labelOf(v.metric, role.role), html`<strong class=${tone}>${show(v.own)}</strong>`, show(v.opponent), show(v.expected), html`<span class="delta-cell"><${DeltaBar} value=${v.gap * (v.better || 1)} full=${1} tone=${tone} /></span>`,
        other(v.wins), other(v.losses), v.games];
    })] : [];
  });
  return html`<${Card} title="Alle Kennzahlen im Vergleich" aside=${html`<span class="muted">Üblich = Gegner, umgerechnet auf deine Champions · Balken nach rechts = besser · Farbe nur, wenn der Abstand über dem Zufall liegt</span>`}>
    <${DataGrid} cls="evaluation-table" head=${['', 'Du', 'Deine Gegner', 'Üblich', 'Abstand', 'In Siegen', 'In Niederlagen', 'Spiele']} rows=${rows} />
    ${advanced && role.timelines < role.games ? html`<small class="muted style-note">Werte bis Minute 10 und 15, Tode ohne Mitspieler und Shutdowns brauchen die Timeline: vorhanden für ${role.timelines} von ${role.games} Spielen
      (neueste 20 eigener Konten und Favoriten, dazu aufgeklappte).</small>` : null}
  <//>`;
}

const SKIPPED = {
  NO_LANES: 'ohne feste Lanes (ARAM, Arena, URF, Custom)', SWIFTPLAY: 'Swiftplay', INCOMPLETE: 'ohne vollständige Werte (alter Speicherstand)',
  REMAKE: 'Remakes', NO_OPPONENT: 'ohne vergleichbaren Gegner (z. B. AFK)',
};

/** Wie viele der gespeicherten Spiele zählen und warum die übrigen nicht. */
function Coverage({ answer, role, games }) {
  const left = Object.entries(answer.skipped).sort((a, b) => b[1] - a[1]);
  const used = answer.champions.reduce((sum, c) => sum + c.games, 0);
  const chosen = answer.roles.reduce((sum, r) => sum + r.games, 0);
  const total = used + left.reduce((sum, [, n]) => sum + n, 0);
  const parts = [...left.map(([key, n]) => `${SKIPPED[key]}: ${n}`), games < chosen && `andere Positionen: ${chosen - games}`,
    chosen < used && `andere Champions: ${used - chosen}`].filter(Boolean);
  return html`<p class="muted small">Ausgewertet: ${games} von ${total} gespeicherten Spielen${role ? ` (${role.label})` : ''}.${parts.length ? ` Nicht dabei: ${parts.join(', ')}.` : ''}</p>`;
}

const TAG_KIND = { honey: 'honey', positive: 'good-tag', negative: 'bad-tag', neutral: 'soft' };

const REC_TIP = 'Gewichtet nach Nähe zu deinem Spielstil (gemessen an Ranked-Spielen), Mastery Points, Stärke und Verbreitung auf der Position (Lolalytics, nur gecacht). Bans: wie oft der Gegner auftaucht mal sein Vorteil, dazu gedämpft deine Bilanz.';

/** Picks und darunter die Bans; zuerst fünf Picks, auf Knopfdruck alle zehn und darunter die exotischen (Nutzerwunsch 29.12.2026).
 *  @param reason  eigener Grund je Pick (Text) oder nichts; steht unter den Kennzeichen */
function Recommendations({ rec, data, reason }) {
  const [all, setAll] = useState(false);
  const advanced = useAdvancedTips();
  if (!rec) {
    return html`<p class="muted">Keine Empfehlungen verfügbar.</p>`;
  }
  let body;
  if (rec.status === 'no-games') {
    body = html`<p class="muted">Noch nicht genug Spiele auf Summoner's Rift mit fester Position für eine Empfehlung.</p>`;
  } else if (!rec.lolalytics) {
    body = html`<p class="muted">Für Empfehlungen in den Optionen Lolalytics aktivieren. Es werden nur bereits geladene Tierlisten genutzt.</p>`;
  } else if (rec.status === 'no-meta') {
    body = html`<p class="muted">Für ${rec.mainRoleLabel} liegt noch keine Lolalytics-Tierliste im Cache. Einmal im Champions-Tab den Rollenfilter ${rec.mainRoleLabel} wählen, dann erscheinen hier Empfehlungen. Der Summoner-Tab ruft Lolalytics selbst nie ab.</p>`;
  } else if (rec.items.length === 0) {
    body = html`<p class="muted">Keine passenden Champions gefunden.</p>`;
  } else {
    // Gründe, die jeder Vorschlag wörtlich gleich hat, nur einmal über der Liste (z. B. nicht „Starker Pick #n“).
    const common = rec.items.length > 1
      ? rec.items[0].tags.filter((t) => rec.items.every((r) => r.tags.some((o) => o.code === t.code && o.label === t.label))) : [];
    const tag = (t) => html`<span key=${t.code} data-tip=${t.tip}><${Tag} kind=${TAG_KIND[t.tone] || 'soft'}>${t.label}<//></span>`;
    const exotic = rec.exotic || [];
    const bans = (rec.bans || []).map((b) => ({ ...b, ban: true }));
    const card = (r) => {
      const own = r.ban ? r.tags : r.tags.filter((t) => !common.some((c) => c.code === t.code && c.label === t.label));
      const champion = data.championByKey.get(r.championKey);
      return html`<div class=${`rec-card${r.ban ? ' ban' : ''}`} key=${`${r.ban ? 'b' : 'p'}${r.championKey}`}>
        <div class="rec-head">
          <span class="rec-rank" data-tip=${r.ban ? 'Empfohlener Bann' : null}>${r.rank}</span>
          <${ChampionLink} data=${data} championKey=${r.championKey} size=${28} />
        </div>
        <div class="rec-positions">${r.positions.map((p) => html`<span key=${p.role} data-tip=${`${p.label}: Winrate ${percent(p.winRate)}, Pickrate ${percent(p.pickRate)}, Bannrate ${percent(p.banRate)}`}>
          ${p.label} <strong>${p.tier || '–'}</strong> <span class=${winRateTone(p.winRate)}>${percent(p.winRate)}</span></span>`)}</div>
        ${own.length ? html`<div class="tags">${own.map(tag)}</div>` : null}
        ${!r.ban && reason(r) ? html`<small class="muted">${reason(r)}</small>` : null}
        ${champion ? null : html`<small class="muted">Champion ${r.championKey}</small>`}
      </div>`;
    };
    body = html`${common.length ? html`<div class="tags rec-common"><small class="muted">Bei allen:</small>${common.map(tag)}</div>` : null}
    <div class="rec-grid">${(all ? rec.items : rec.items.slice(0, TOP_CHAMPIONS)).map(card)}</div>
    ${all && exotic.length ? html`<h4 class="rec-title">Exotischere Picks</h4><div class="rec-grid">${exotic.map(card)}</div>
      ${advanced ? html`<p class="muted small">Selten gespielt auf ${rec.mainRoleLabel}, ausgewählt nach Spielstil und Mastery statt nach Winrate; klar schwache fehlen.</p>` : null}` : null}
    ${all && !exotic.length ? html`<p class="muted">Kein seltener Pick auf ${rec.mainRoleLabel} passt zu deinem Spielstil.</p>` : null}
    ${rec.items.length > TOP_CHAMPIONS || exotic.length ? html`<${MoreToggle} open=${all} total=${rec.items.length + exotic.length} top=${Math.min(TOP_CHAMPIONS, rec.items.length)} onToggle=${() => setAll(!all)} />` : null}
    ${bans.length ? html`<h4 class="rec-title">Diese ${bans.length} am besten bannen</h4><div class="rec-grid">${bans.map(card)}</div>` : null}`;
  }
  return html`${body}${advanced ? html`<p class="muted small">${REC_TIP}</p>` : null}`;
}

/** Empfehlungen je Position, mit Bezug zu eigenen Champions. Startet mit der oben gewählten Position. */
function ChampionsCard({ role, result, champions, data }) {
  const [picked, setPicked] = useState(null);
  const all = result.recommendations;
  const position = picked || role?.role || all?.mainRole;
  const gamesOn = (key) => champions.reduce((sum, c) => sum + (c.role === key ? c.games : 0), 0);
  const minimum = Math.max(ROLE_GAMES, ROLE_SHARE * champions.reduce((sum, c) => sum + c.games, 0));
  const options = Object.keys(POSITIONS).filter((key) => key === position || (all?.roles?.[key] && gamesOn(key) >= minimum))
    .map((key) => ({ value: key, label: all?.roles?.[key]?.mainRoleLabel || role?.label || key }));
  const rec = all?.roles?.[position] || (role ? null : all);
  const label = options.find((o) => o.value === position)?.label;
  // „Spielt sich wie …“: die vom Backend genannten eigenen Champions, mit der Bilanz auf dieser Position.
  const reason = (pick) => {
    const own = pick.similar.map((key) => champions.find((c) => c.role === position && c.key === key))
      .filter((c) => c && data.championByKey.has(c.key));
    return own.length ? `Spielt sich wie ${own.map((c) => `${data.championByKey.get(c.key).name} (${c.games} Spiele, ${percent(c.wins / c.games, 0)})`).join(' und ')}` : null;
  };
  return html`<${Card} title="Passende Champions und Bans" aside=${options.length > 1
    ? html`<${Segmented} label="Position der Empfehlungen" value=${position} onChange=${setPicked} options=${options} />`
    : label ? html`<span class="muted">${label}</span>` : null}>
    ${rec || !role ? html`<${Recommendations} key=${position} rec=${rec && { ...rec, lolalytics: all.lolalytics }} data=${data} reason=${reason} />`
      : html`<p class="muted">Für ${label} fehlen abgefragte Spiele dieses Profils, daraus entstehen die Empfehlungen.</p>`}
  <//>`;
}

/** Ein eigenes Konto wird über alle eigenen Konten ausgewertet (Nutzerwunsch 28.12.2026), umschaltbar; fremde immer allein. */
export function EvaluationSection({ result, data, own = false, ownAccounts = 0, onSearch }) {
  const choice = own && !result.combined && ownAccounts > 1;
  const [scope, setScope] = useState('all');
  const combined = result.combined || (choice && scope === 'all');
  const [champion, setChampion] = useState('');
  const { data: answer, error } = useEvaluation(champion, result, combined);
  const [picked, setPicked] = useState(null);
  const advanced = useAdvancedTips();
  if (error) {
    return html`<${ErrorNote} prefix="Evaluation nicht verfügbar" error=${error} />`;
  }
  if (!answer) {
    return html`<${Loading} />`;
  }
  const enough = answer.roles.filter((r) => r.games >= answer.minGames);
  const role = enough.find((r) => r.role === picked) || enough[0];
  const values = new Map((role?.values || []).map((v) => [v.metric, v]));
  const most = answer.roles[0];
  const selectable = (key) => answer.champions.some((c) => c.role === role?.role && String(c.key) === key && c.games >= answer.minGames);
  const games = new Map();
  answer.champions.forEach((c) => games.set(c.key, (games.get(c.key) || 0) + c.games));
  // Zur Wahl steht nur, wer auf einer Position genug Spiele hat: Über mehrere verteilt gäbe es keine Auswertung.
  const options = [{ value: '', label: 'Alle Champions' }, ...[...games].filter(([key]) => String(key) === champion
    || answer.champions.some((c) => c.key === key && c.games >= answer.minGames))
    .sort((a, b) => b[1] - a[1]).map(([key, n]) => ({ value: String(key), label: `${data.championByKey.get(key)?.name || key} (${n})` }))];
  return html`<div class="summoner-section">
    <div class="record-groups evaluation-filter">
      ${choice ? html`<${Segmented} label="Konten" value=${scope} onChange=${(value) => { setScope(value); setChampion(''); }}
        options=${[{ value: 'all', label: `Alle meine Konten (${ownAccounts})` }, { value: 'one', label: 'Nur dieses Konto' }]} />` : null}
      ${enough.length > 1 ? html`<${Segmented} label="Position" value=${role.role} onChange=${setPicked}
        options=${enough.map((r) => ({ value: r.role, label: `${r.label} (${r.games})` }))} />` : null}
      ${options.length > 1 ? html`<${Select} label="Champion" value=${champion} onChange=${setChampion} options=${options} />` : null}
    </div>
    ${role ? html`<${FocusSection} key=${`${role.role}${champion}`} role=${role} values=${values} data=${data} history=${answer.history} selectable=${selectable} onSearch=${onSearch} />` : html`<${Card} title="Daran arbeitest du am besten">
      <p class="muted">Dafür braucht es mindestens ${answer.minGames} Spiele auf einer Position${most ? ` (bisher ${most.games} als ${most.label})` : ''}. Gezählt werden Spiele auf Summoner's Rift
        mit festen Positionen und gespeicherten Teilnehmern, ohne Swiftplay, Remakes und Spiele mit AFK auf deiner Position.</p><//>`}
    <${Coverage} answer=${answer} role=${role} games=${role ? role.games : 0} />
    <${ChampionsCard} key=${role?.role} role=${role} result=${result} champions=${answer.champions} data=${data} />
    <${HabitsCard} matches=${answer.history} data=${data} />
    ${role ? html`<${ValuesCard} role=${role} values=${values} />` : null}
    ${advanced ? html`<p class="muted small">Grundlage sind alle gespeicherten Spiele ${combined ? 'deiner Konten' : 'dieses Summoners'}, auch aus früheren Saisons und ohne Modus-Filter. Verglichen wirst du mit deinem direkten Gegner auf derselben
      Position in denselben Spielen, umgerechnet auf die gespielten Champions, nicht mit einem Rang. Die Reihenfolge ergibt sich aus dem Abstand und daraus, wie stark der Wert mit späteren Siegen zusammenhängt.
    </p>` : null}
  </div>`;
}
