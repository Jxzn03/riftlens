// Draft-Analyse, Abschnitt „Lane-Verlauf“: Vorsprung je Level, Kampfstärke, Spielgewinn, Hinweise und Empfehlungen je Matchup.
import { html, useMemo, useState } from '/vendor/htm-preact.js';
import { store, percent, queryString, roleLabel, useAdvancedTips, useCached, useFetch, useViewState } from './core.js';
import { DeltaBar, Icon, Img, Tag } from './ui.js';
import { count, impact, impactText, signed, toneOf } from './draft-base.js';
import { Advice } from './lane-advice.js';
import { FULL_CHANCE, LateChart, LevelChart } from './lane-charts.js';
import { BOT_ROLES, aheadChance, entriesOf, last, laneEnd, lateOf, levelPoints, roundGold, totals, verdict } from './lane-math.js';
import { LaneScaling } from './scaling.js';
import { ChampionIcon, Clears, DuoOpgg, OpggNote, clearInsight, guideUrl, opggConflict } from './lane-sources.js';

function Stat({ label, value, tone = '', tip }) {
  return html`<span class="lane-stat" data-tip=${tip}><span class="muted">${label}:</span><strong class=${tone}>${value}</strong></span>`;
}

const Insights = ({ list }) => (list.length ? html`<ul class="lane-tips">${list.map((t, i) => html`<li key=${i} class=${t.good ? 'good' : 'bad'}>
  <${Icon} name=${t.good ? 'ok' : 'alert'} size=${14} /><span>${t.text}</span></li>`)}</ul>` : null);

/** Gemeinsamer Aufbau jeder Lane: links Erkenntnisse und Quellen, rechts die Diagramme, darunter Werte und Empfehlungen. */
function LaneLayout({ insights, plan, planTitle = 'Für dein Spiel', notes, charts, stats, advice }) {
  return html`
    <div class="lane-main">
      <div class="lane-column"><div class="lane-block"><h4>Das Wichtigste</h4>${insights.length ? html`<${Insights} list=${insights} />`
        : html`<p class="muted">Kein klarer Vorteil: Hier entscheidet das Spiel, nicht der Pick.</p>`}</div>
        ${plan ? html`<div class="lane-block"><h4>${planTitle}: ${plan.title}</h4><p>${plan.text}</p></div>` : null}${notes}</div>
      <div class="lane-column lane-graphs">${charts}</div>
    </div>
    <div class="lane-stats">${stats}</div>
    ${advice}`;
}

const goldStat = (end, label) => html`<${Stat} label=${label} value=${`${roundGold(end.gold)} Gold`} tone="gold" tip="Durchschnittlicher Abstand bei Minute 14, Erfahrung eingerechnet" />`;

/** Duell-Chance je Level-Abschnitt, eingefärbt nach dem angezeigten (gerundeten) Wert: 50 % bleibt neutral. */
const duelText = (duel, levels) => duel.map((chance, i) => html`${i ? ' - ' : ''}<span class=${toneOf(Math.round(chance * 100) - 50)}>${i ? '' : 'Level '}${levels[i]}: ${percent(chance, 0)}</span>`);

function Thin({ curve, data }) {
  const names = curve.shares.filter((s) => s.thin).map((s) => data.championByKey.get(s.champion)?.name);
  return names.length ? html`<p class="muted small">Zu ${names.join(' und ')} gibt es hier kaum Vergleichsspiele, der Verlauf stützt sich
    fast nur auf Lolalytics.</p>` : null;
}

/** Ein direktes Duell. */
function LaneBody({ lane, result, data, ready }) {
  const sum = totals(lane.curve);
  const points = levelPoints(lane.curve, sum);
  const end = laneEnd(lane.curve, sum);
  const pair = queryString({ ally: lane.ally, enemy: lane.enemy });
  const guide = useFetch(guideUrl(lane));
  const jungle = lane.role === 'JUNGLE';
  const clears = useFetch(jungle ? `/api/lane/clears?${pair}` : null);
  const matchup = result.analysis.matchups.find((m) => m.first.role === lane.role && m.second.role === lane.role);
  const conflict = opggConflict(guide.data, end.value, result.lanes.scale, lane, data);
  const insights = [conflict, jungle ? clearInsight(clears.data) : null, ...lane.tips].filter(Boolean);
  return html`<${LaneLayout} insights=${insights} plan=${conflict ? lane.openPlan : lane.plan}
    charts=${html`<${LevelChart} points=${points} /><${LateChart} late=${lateOf(lane.curve)} starts=${result.lanes.lengthStartMinutes} /><${LaneScaling} lane=${lane} data=${data} />`}
    stats=${html`${goldStat(end, 'Minute 14')}
      <${Stat} label="1 vs 1" value=${duelText(lane.duel, result.lanes.duelLevels)} tip="Anteil der Solo-Kills, die du in diesem Duell holst, bis Minute 15. Wie es danach weitergeht, zeigt „Spieldauer“." />
      ${matchup ? html`<${Stat} label="Spielgewinn" value=${percent(matchup.winRate)} tone=${toneOf((matchup.winRate - 0.5) * 100)}
        tip=${`Winrate dieses Matchups aus ${count(matchup.games)} Spielen, ${impactText(matchup.rating)} Punkte über die übliche Stärke beider hinaus`} />` : null}`}
    advice=${html`<${Advice} key=${`${lane.role}-${lane.ally}-${lane.enemy}`} lane=${lane} analysis=${result.analysis} data=${data} ready=${ready} />`}
    notes=${html`${jungle ? html`<${Clears} lane=${lane} clears=${clears} data=${data} />` : null}
      <${OpggNote} lane=${lane} guide=${guide} data=${data} /><${Thin} curve=${lane.curve} data=${data} />`} />`;
}

const isDuo = (pair) => BOT_ROLES.includes(pair.first.role) && BOT_ROLES.includes(pair.second.role);

/** Ein Duo als Knöpfe: Abgewählte Champions zählen als durchschnittlicher Champion. */
function Duo({ shares, ally, off, onToggle, data }) {
  return html`<span class="lane-duo">${shares.filter((s) => s.ally === ally).map((s) => {
    const champion = data.championByKey.get(s.champion);
    const out = off.has(s.champion);
    return html`<button type="button" key=${s.champion} class=${`lane-pick ${ally ? 'ally' : 'enemy'} ${out ? 'off' : ''}`} aria-pressed=${!out}
      data-tip=${out ? `${champion.name} wieder einrechnen` : `${champion.name} weglassen (zählt dann als durchschnittlicher Champion)`}
      onClick=${() => onToggle(s.champion)}><${Img} src=${champion.icon} size=${30} /><span>${champion.name}</span></button>`;
  })}</span>`;
}

/** Ab diesem Beitrag (in Streuungen) bzw. Synergie-Unterschied (in Punkten) lohnt ein Hinweis. */
const SHARE_EDGE = 0.1;
const SYNERGY_EDGE = 1;

/** Erkenntnisse zur Botlane: bestes und schwächstes Level, wer sie entscheidet, Synergie. */
function duoInsights(curve, points, off, synergy, scale, data) {
  const insights = [];
  const best = points.reduce((a, b) => (b.value > a.value ? b : a));
  const worst = points.reduce((a, b) => (b.value < a.value ? b : a));
  if (best.value >= scale.even) {
    insights.push({ good: true, text: `Am stärksten seid ihr auf Level ${best.level}: in ${percent(best.chance, 0)} der Spiele vorne.` });
  }
  if (worst.value <= -scale.even) {
    insights.push({ good: false, text: `Auf Level ${worst.level} sind die Gegner am stärksten: in ${percent(1 - worst.chance, 0)} der Spiele vorne.` });
  }
  const shares = curve.shares.filter((s) => !off.has(s.champion)).map((s) => ({ ...s, end: last(s.value) }));
  const top = shares.length ? shares.reduce((a, b) => (Math.abs(b.end) > Math.abs(a.end) ? b : a)) : null;
  if (top && Math.abs(top.end) >= SHARE_EDGE) {
    const name = data.championByKey.get(top.champion)?.name;
    const good = top.end > 0;
    insights.push({ good, text: top.ally === good ? `${name} bringt ${good ? 'euch' : 'den Gegnern'} den größten Vorteil auf der Lane.`
      : `${name} ist auf der Lane meist anfällig: ${good ? 'dort Druck machen.' : 'dort aushelfen.'}` });
  }
  if (Math.abs(synergy) >= SYNERGY_EDGE) {
    insights.push({ good: synergy > 0, text: `${synergy > 0 ? 'Euer Duo' : 'Das Gegner-Duo'} passt besser zusammen (${signed(Math.abs(synergy))} Punkte Synergie).` });
  }
  return insights;
}

/** Synergie eines Duos aus dessen eigener Sicht, wie in den Synergie-Karten: grün heißt, es passt gut zusammen. */
const synergyText = (rating) => html`<span class=${toneOf(impact(rating))}>${impactText(rating)}</span>`;

/** Botlane als 2 gegen 2; einzelne Champions lassen sich abwählen, etwa nur der Support gegen beide Gegner. */
function DuoBody({ lanes, result, data, ownRole, ready }) {
  const { curve, plan } = result.lanes.botlane;
  const [off, setOff] = useState(() => new Set());
  const sum = totals(curve, off);
  const points = levelPoints(curve, sum);
  const toggle = (champion) => setOff((previous) => {
    const next = new Set(previous);
    next.has(champion) ? next.delete(champion) : next.add(champion);
    return next;
  });
  const on = (pair) => !off.has(pair.first.champion) && !off.has(pair.second.champion);
  const sumOf = (pairs) => pairs.filter((p) => isDuo(p) && on(p)).reduce((total, p) => total + p.rating, 0);
  const { analysis } = result;
  const ally = sumOf(analysis.allyDuos);
  const enemy = sumOf(analysis.enemyDuos);
  const total = sumOf(analysis.matchups) + ally - enemy;
  const own = lanes.find((l) => l.role === ownRole);
  return html`<div class="lane-duos"><${Duo} shares=${curve.shares} ally=${true} off=${off} onToggle=${toggle} data=${data} /><span class="muted">gegen</span>
      <${Duo} shares=${curve.shares} ally=${false} off=${off} onToggle=${toggle} data=${data} /></div>
    <${LaneLayout} insights=${duoInsights(curve, points, off, impact(ally) - impact(enemy), result.lanes.scale, data)}
      plan=${off.size ? null : plan} planTitle="Für euer Spiel"
      charts=${html`<${LevelChart} points=${points} /><${LateChart} late=${lateOf(curve, off)} starts=${result.lanes.lengthStartMinutes} duo />`}
      stats=${html`${goldStat(laneEnd(curve, sum), 'Minute 14 zusammen')}
        <${Stat} label="Synergie" value=${html`${synergyText(ally)} <span class="muted">gegen</span> ${synergyText(enemy)}`} tip="Dein Duo gegen das Gegner-Duo, in Prozentpunkten" />
        <${Stat} label="Spielgewinn" value=${`${impactText(total)} Punkte`} tone=${toneOf(impact(total))} tip="Alle Matchups der Botlane und beide Synergien" />`}
      advice=${own ? html`<${Advice} key=${`${own.role}-${own.ally}-${own.enemy}`} lane=${own} analysis=${result.analysis} data=${data} ready=${ready} />` : null}
      notes=${html`${lanes.filter((l) => !off.has(l.ally) && !off.has(l.enemy)).map((l) => html`<${DuoOpgg} key=${l.role} lane=${l} data=${data} />`)}
        <${Thin} curve=${curve} data=${data} />`} />`;
}

/**
 * Botlane: immer nur eine Sicht, das 2 gegen 2 oder eines der beiden direkten Duelle. Als ADC oder Support beginnt sie mit
 * dem eigenen Duell, sonst mit dem 2 gegen 2; von Hand Gewähltes bleibt.
 */
function BotlaneBody({ lanes, result, data, ownRole, ready }) {
  const [chosen, setFocus] = useState(null);
  const focus = chosen ?? (BOT_ROLES.includes(ownRole) ? ownRole : 'DUO');
  const detail = lanes.find((l) => l.role === focus);
  const options = [['DUO', '2 gegen 2'], ...lanes.map((l) => [l.role, `Nur ${roleLabel(l.role)}`])];
  return html`<div class="segmented lane-focus" role="radiogroup" aria-label="Sicht auf die Botlane">${options.map(([key, label]) => html`<button type="button" key=${key}
      role="radio" aria-checked=${focus === key} class=${focus === key ? 'active' : ''} onClick=${() => setFocus(key)}>${label}</button>`)}</div>
    ${detail ? html`<${LaneBody} key=${detail.role} lane=${detail} result=${result} data=${data} ready=${ready} />`
      : html`<${DuoBody} key="duo" lanes=${lanes} result=${result} data=${data} ownRole=${ownRole} ready=${ready} />`}`;
}

/** Schlüssel der Matchups einer Karte. */
const matchupKey = (entry) => entry.lanes.map((l) => `${l.ally}-${l.enemy}`).join('_');

const titleOf = (entry) => (entry.key === 'BOTLANE' ? 'Botlane' : entry.key === 'JUNGLE' ? 'Duell im Jungle' : roleLabel(entry.key));

/** Klappt die Karte dieser Lane auf (ein Eintrag aus `lanes`, die Botlane mit beiden). */
export function openLane(lanes) {
  const key = lanes.length > 1 ? 'BOTLANE' : lanes[0].role;
  const views = store.get().views;
  store.set({ views: { ...views, lanes: { ...views.lanes, open: { ...views.lanes?.open, [`${key}:${matchupKey({ lanes })}`]: true } } } });
  return `.lane-card-${key}`;
}

/** Beide Seiten der Kopfzeile, dein Team links, dazwischen der Balken zum Team, das bis Minute 14 öfter vorne liegt (dein Team = links, deshalb −lead). */
function Versus({ entry, data }) {
  const side = (name) => {
    const champions = entry.lanes.map((l) => ({ c: data.championByKey.get(l[name]), role: l.role })).filter(({ c }) => c);
    return html`<span class=${`lane-side ${name}`}><span class="lane-side-icons">${champions.map(({ c, role }) => html`<${ChampionIcon} key=${c.key} champion=${c} role=${role} size=${26} />`)}</span>
      <span class="lane-side-name">${champions.map(({ c }) => c.name).join(' + ')}</span></span>`;
  };
  const lead = aheadChance(last(totals(entry.curve))) - 0.5;
  return html`${side('ally')}<${DeltaBar} value=${-lead} full=${FULL_CHANCE} tone=${lead >= 0 ? 'ally' : 'enemy'} />${side('enemy')}`;
}

/** Urteil in der Zeile. Widerspricht OP.GG, ist die Lane offen; zugeklappt gilt das nur, wenn die Einschätzung schon geladen ist. */
function RowVerdict({ entry, scale, data }) {
  const lane = entry.key === 'BOTLANE' ? null : entry.lanes[0];
  const guide = useCached(lane ? guideUrl(lane) : null);
  const value = last(totals(entry.curve));
  const conflict = lane ? opggConflict(guide, value, scale, lane, data) : null;
  const state = verdict(value, scale, Boolean(conflict));
  return html`<span class="lane-row-verdict" data-tip=${conflict?.text}><strong class=${state.tone}>${state.text}</strong><span class="muted small">vorne in ${percent(aheadChance(value), 0)}</span></span>`;
}

/** @param ready ob die Draft-Analyse fertig geladen ist; erst dann fragt die Karte Lolalytics nach dem Matchup. */
export function LaneView({ result, data, ownRole, ready }) {
  const advancedTips = useAdvancedTips();
  // Von Hand auf- oder zugeklappt, je Matchup gemerkt: In jedem neuen Draft ist die eigene Lane wieder offen.
  const [{ open }, setView] = useViewState('lanes', { open: {} });
  const entries = useMemo(() => (result.lanes ? entriesOf(result.lanes) : []), [result.lanes]);
  if (!entries.length) {
    return html`<p class="muted small">Erscheint, sobald auf einer Rolle beide Champions feststehen.</p>`;
  }
  const own = entries.find((e) => ownRole && e.roles.includes(ownRole)) || null;
  const body = (entry) => {
    // Mit anderen Champions beginnt die Karte von vorn (Sicht der Botlane).
    const key = matchupKey(entry);
    return entry.key === 'BOTLANE'
      ? html`<${BotlaneBody} key=${key} lanes=${entry.lanes} result=${result} data=${data} ownRole=${ownRole} ready=${ready} />`
      : html`<${LaneBody} key=${key} lane=${entry.lanes[0]} result=${result} data=${data} ready=${ready} />`;
  };
  return html`<div class="lane-list">
    ${own ? null : html`<p class="muted small">${ownRole ? 'Auf deiner Rolle fehlt noch ein Champion.' : 'Wähle unter „Beste Picks“ deine Rolle, dann steht deine Lane hier oben.'}</p>`}
    ${(own ? [own, ...entries.filter((e) => e !== own)] : entries).map((entry) => {
      const key = `${entry.key}:${matchupKey(entry)}`;
      const shown = open[key] ?? entry === own;
      return html`<section key=${entry.key} class=${`card lane-card-${entry.key}`}>
        <div class="lane-row-head" onClick=${() => setView({ open: { ...open, [key]: !shown } })}>
          <span class="lane-row-title"><button type="button" class="lane-row-toggle" aria-expanded=${shown}><${Icon} name="chevron" size=${16} /><strong>${titleOf(entry)}</strong></button>${entry === own ? html`<${Tag} kind="soft">Deine Lane<//>` : null}</span>
          <${Versus} entry=${entry} data=${data} />
          <${RowVerdict} entry=${entry} scale=${result.lanes.scale} data=${data} />
        </div>
        ${shown ? html`<div class="lane-body">${body(entry)}</div>` : null}
      </section>`;
    })}
    ${advancedTips ? html`<p class="muted small">Geschätzter Durchschnitt vieler Spiele. Ein einzelnes Spiel schwankt deutlich stärker als der Unterschied zweier Champions.</p>` : null}
  </div>`;
}
