// Ansicht "Simulator": beide Setups nebeneinander, dazwischen Kampf, Werte, Fähigkeiten und Verlauf je Level.
import { html, useState } from '/vendor/htm-preact.js';
import { gamePatch, number, useAdvancedTips, useFetch, useStore, useViewState } from './core.js';
import { maxLevel } from './build.js';
import { Icon, Button, Card, DataGrid, Empty, ErrorNote, Img, MenuButton, Segmented, Skeleton, Slider, Switch } from './ui.js';
import { AbilityRows, SummonerSpells } from './abilities.js';
import { LineChart } from './sim-chart.js';
import { DummyPanel, SetupPanel } from './sim-panel.js';
import {
  EMPTY_SETUP, MAX_COMBO, MAX_SAVED, MAX_VARIANTS, activeSetup, battleBody, changeSetup, deleteSaved, saveSetup, setEnemy, setFight, setSim, swapSides,
  useBattles, useSim,
} from './sim-setup.js';

const TABS = [{ value: 'fight', label: 'Kampf' }, { value: 'base', label: 'Basiswerte' }, { value: 'values', label: 'Werte' },
  { value: 'abilities', label: 'Fähigkeiten' },
  { value: 'levels', label: 'Level-Verlauf' }];
const MODES = [
  { value: 'combo', label: 'Combo', tip: 'Du spielst eine feste Abfolge, der Gegner steckt nur ein' },
  { value: 'time', label: 'Dauer', tip: 'Du greifst die ganze Zeit an, der Gegner steckt nur ein' },
  { value: 'duel', label: 'Duell', tip: 'Beide greifen an, bis einer stirbt oder die Zeit um ist' },
];
const round = (value) => number(Math.round(value));
const seconds = (value) => `${value.toLocaleString('de-DE', { minimumFractionDigits: 1, maximumFractionDigits: 1 })} s`;
const share = (part, whole) => `${Math.round((part / whole) * 100)} %`;

export function SimulatorView() {
  const data = useStore((s) => s.data);
  const sim = useSim();
  const [view, setView] = useViewState('simulator', { tab: 'fight', abilities: 'me' });
  const battles = useBattles('/api/battle', sim.variants.map((v) => battleBody(sim, v)));
  const result = battles.results[sim.active] || null;
  const setup = activeSetup(sim);
  const { enemy } = sim;
  const versus = enemy.kind === 'champion';

  let body;
  if (view.tab === 'base') {
    // Braucht keinen Gegner und keine Kampf-Rechnung.
    body = html`<${BaseValues} data=${data} setup=${setup} foe=${versus ? enemy.setup : null} side=${view.base} onSide=${(base) => setView({ base })} />`;
  } else if (!battleBody(sim, setup)) {
    body = html`<${Empty} title=${setup.champion ? 'Gegner wählen' : 'Champion wählen'}>
      ${setup.champion ? 'Rechts einen Champion als Gegner wählen oder auf Dummy umschalten.' : 'Links einen Champion wählen, dann Items und Runen dazu.'}<//>
      ${view.tab === 'abilities' ? html`<${SummonerSpells} data=${data} haste=${0} startTable=${true} />` : null}`;
  } else if (battles.error) {
    body = html`<${ErrorNote} prefix="Berechnung nicht möglich" error=${battles.error} />`;
  } else if (!result) {
    body = html`<${Skeleton} lines=${8} />`;
  } else if (view.tab === 'values') {
    body = html`<${Values} data=${data} result=${result} />`;
  } else if (view.tab === 'abilities') {
    body = html`<${Abilities} data=${data} result=${result} side=${view.abilities} onSide=${(abilities) => setView({ abilities })} />`;
  } else if (view.tab === 'levels') {
    body = html`<${Levels} sim=${sim} />`;
  } else {
    body = html`<${Fight} data=${data} sim=${sim} result=${result} results=${battles.results} />`;
  }

  return html`<div class="sim">
    <aside class="sim-side me">
      <header class="sim-side-head"><h2><i></i>Ich</h2><${Variants} sim=${sim} /><${SideMenu} side="me" sim=${sim} setup=${setup} data=${data} /></header>
      <${SetupPanel} key=${sim.active} data=${data} side="me" setup=${setup} result=${result && result.me} />
    </aside>
    <section class="sim-main">
      <header class="sim-bar">
        <${Segmented} label="Ansicht" value=${view.tab} options=${TABS} onChange=${(tab) => setView({ tab })} />
        ${view.tab === 'fight' || view.tab === 'levels' ? html`<${FightBar} fight=${sim.fight} versus=${versus} />` : null}
      </header>
      ${body}
    </section>
    <aside class="sim-side enemy">
      <header class="sim-side-head"><h2><i></i>Gegner</h2>
        <${Segmented} label="Art des Gegners" value=${enemy.kind} onChange=${(kind) => setEnemy({ kind })}
          options=${[{ value: 'dummy', label: 'Dummy' }, { value: 'champion', label: 'Champion' }]} />
        <${SideMenu} side="enemy" sim=${sim} setup=${versus ? enemy.setup : null} data=${data} /></header>
      ${versus ? html`<${SetupPanel} data=${data} side="enemy" setup=${enemy.setup} result=${result && result.enemy} />`
        : html`<${DummyPanel} dummy=${enemy.dummy} duel=${sim.fight.mode === 'duel'} onChange=${(dummy) => setEnemy({ dummy })} />`}
    </aside>
  </div>`;
}

const variantName = (index) => `Build ${index + 1}`;

/** Bis zu drei eigene Builds gegen denselben Gegner; „+“ kopiert den aktuellen. */
function Variants({ sim }) {
  const { variants, active } = sim;
  return html`<div class="sim-variants">
    ${variants.length > 1 ? html`<${Segmented} label="Build-Variante" value=${active} onChange=${(index) => setSim({ active: index })}
      options=${variants.map((_, i) => ({ value: i, label: String(i + 1), tip: variantName(i) }))} />` : null}
    ${variants.length < MAX_VARIANTS ? html`<${Button} icon="plus" kind="ghost" title="Build zum Vergleichen kopieren" tip="Build kopieren und vergleichen"
      onClick=${() => setSim({ variants: [...variants, variants[active]], active: variants.length })} />` : null}
  </div>`;
}

/** Alles, was man selten braucht: Setups speichern und laden, kopieren, tauschen, leeren. `setup` ist beim Dummy leer. */
function SideMenu({ side, sim, setup, data }) {
  const me = side === 'me';
  const champion = setup && setup.champion ? data.championById.get(setup.champion).name : '';
  const [name, setName] = useState('');
  const save = () => {
    saveSetup((name.trim() || champion).slice(0, 60), side);
    setName('');
  };
  const load = (saved) => {
    if (!me) {
      setEnemy({ kind: 'champion' });
    }
    // Ein geladenes Setup gilt wie gespeichert: Beim Gegner ersetzt es keine Statistik mehr durch übliche Werte.
    changeSetup(side, () => ({ ...saved, autoRunes: false, autoItems: false, skillFor: saved.skillFor || '' }));
  };
  const patch = gamePatch(data.patch);
  return html`<${MenuButton} icon="dots" title=${me ? 'Mein Setup verwalten' : 'Setup des Gegners verwalten'} tip="Speichern, laden, kopieren" cls="sim-menu">
    ${champion ? html`<div class="sim-save"><input type="text" class="sim-text" value=${name} maxlength="60" placeholder=${`${champion} speichern als …`}
        aria-label="Name des Setups" onInput=${(e) => setName(e.currentTarget.value)} onKeyDown=${(e) => e.key === 'Enter' && save()} />
      <${Button} onClick=${save}>Speichern<//></div>` : null}
    ${sim.saved.length ? html`<div class="sim-saved">${sim.saved.map((s) => html`<div class="sim-saved-row" key=${s.name}>
      <button type="button" class="sim-menu-item" onClick=${() => load(s.setup)}>
        ${s.setup.champion ? html`<${Img} src=${data.championById.get(s.setup.champion).icon} size=${22} cls="round" />` : null}
        <span>${s.name}${s.patch !== patch ? html` <small class="muted">${s.patch}</small>` : null}</span></button>
      <${Button} kind="ghost" icon="trash" title=${`${s.name} löschen`} onClick=${() => deleteSaved(s.name)} />
    </div>`)}</div>` : null}
    ${me ? null : html`<button type="button" class="sim-menu-item" onClick=${() => setEnemy({ kind: 'champion', setup: activeSetup(sim) })}>Kopie von mir</button>`}
    ${sim.enemy.kind === 'champion' ? html`<button type="button" class="sim-menu-item" onClick=${swapSides}>Seiten tauschen</button>` : null}
    ${me && sim.variants.length > 1 ? html`<button type="button" class="sim-menu-item"
      onClick=${() => setSim({ variants: sim.variants.filter((_, i) => i !== sim.active), active: Math.max(0, sim.active - 1) })}>${variantName(sim.active)} entfernen</button>` : null}
    ${setup ? html`<button type="button" class="sim-menu-item" onClick=${() => changeSetup(side, () => EMPTY_SETUP)}>Seite leeren</button>` : null}
    ${sim.saved.length >= MAX_SAVED ? html`<p class="muted small">Liste voll: Ein neues Setup ersetzt das älteste.</p>` : null}
  <//>`;
}

// ------------------------------------------------------------------ Kampf

const STEP_LABEL = { A: 'AA' };
const comboText = (combo) => combo.map((s) => STEP_LABEL[s] || s).join(' ');
/** „E Q AA R“ oder „eqar“ → Schritte; Unbekanntes fällt weg. */
const parseCombo = (text) => (text.toUpperCase().replace(/AA/g, 'A').match(/[QWERA]/g) || []).slice(0, MAX_COMBO);

function FightBar({ fight, versus }) {
  const advancedTips = useAdvancedTips();
  const modes = advancedTips ? MODES : MODES.map(({ tip, ...mode }) => mode);
  return html`<div class="sim-fight-bar">
    <${Segmented} label="Kampfart" value=${fight.mode} options=${modes} onChange=${(mode) => setFight({ mode })} />
    ${fight.mode === 'combo' ? html`<input type="text" class="sim-text sim-combo" aria-label="Abfolge der Combo" value=${comboText(fight.combo)} placeholder="z. B. E Q AA R" spellcheck="false"
        onChange=${(e) => {
          const combo = parseCombo(e.currentTarget.value);
          e.currentTarget.value = comboText(combo);
          setFight({ combo });
        }} />` : html`<div class="sim-duration"><${Slider} label="Kampfdauer in Sekunden" value=${fight.seconds} min=${1} max=${60} onInput=${(value) => setFight({ seconds: value })} /><strong>${fight.seconds} s</strong></div>`}
    ${fight.mode === 'duel' && versus ? html`<${Switch} checked=${fight.enemyFirst} onChange=${(enemyFirst) => setFight({ enemyFirst })}>Gegner beginnt<//>` : null}
  </div>`;
}

/** Ergebnis in einem Satz. */
function verdict(fight, duel) {
  const { mine, enemy } = fight;
  if (mine.killTime !== null && (enemy.killTime === null || mine.killTime <= enemy.killTime)) {
    return { tone: 'good', text: `Gegner tot nach ${seconds(mine.killTime)}` };
  }
  if (enemy.killTime !== null) {
    return { tone: 'bad', text: `Du bist tot nach ${seconds(enemy.killTime)}` };
  }
  return { tone: '', text: duel ? `Niemand stirbt in ${seconds(fight.duration)}`
    : `Gegner überlebt mit ${round(enemy.healthLeft)} Leben (${share(enemy.healthLeft, fight.enemyMax)})` };
}

function Fight({ data, sim, result, results }) {
  const { fight } = result;
  const { mine, enemy } = fight;
  const duel = sim.fight.mode === 'duel' && Boolean(result.enemy);
  const end = verdict(fight, duel);
  const percentLine = (key, max) => fight.points.map((p) => [p.time, (p[key] / max) * 100]);
  const lines = [
    ...(duel ? [{ key: 'mine', label: 'Ich', cls: 'ally', points: percentLine('mine', fight.myMax) }] : []),
    { key: 'enemy', label: 'Gegner', cls: 'enemy', points: percentLine('enemy', fight.enemyMax) },
  ];
  const ignored = [['Ich', result.me], ...(result.enemy ? [['Gegner', result.enemy]] : [])]
    .flatMap(([who, side]) => side.ignored.map((name) => `${who}: ${name}`));
  const perSecond = fight.duration > 0 ? ` · ${round(mine.damage / fight.duration)} DPS` : '';
  return html`<${Card} cls="sim-result">
      <p class=${`sim-verdict ${end.tone}`}>${end.text}</p>
      <p class="muted"><strong>${round(mine.damage)}</strong> Schaden (${share(mine.damage, fight.enemyStart)})${perSecond}${duel ? html` · <strong>${round(enemy.damage)}</strong> erlitten (${share(enemy.damage, fight.myStart)})` : null}${duel && mine.healed + mine.shielded >= 1 ? ` · ${round(mine.healed + mine.shielded)} geheilt und abgeschirmt` : ''}</p>
      ${mine.manaOut !== null ? html`<p class="note warn"><${Icon} name="alert" size=${15} />Dein Mana reicht nur bis ${seconds(mine.manaOut)}.</p>` : null}
      <${LineChart} label="Leben in Prozent über die Zeit" lines=${lines} max=${100} step xText=${(x) => seconds(x)} yText=${(y) => `${Math.round(y)} %`} />
    <//>
    ${sim.variants.length > 1 ? html`<${Compare} data=${data} sim=${sim} results=${results} duel=${duel} />` : null}
    <div class=${`sim-columns ${duel ? 'two' : ''}`}>
      <${Sources} title="Dein Schaden" outcome=${mine} cls="ally" />
      ${duel ? html`<${Sources} title="Schaden des Gegners" outcome=${enemy} cls="enemy" />` : null}
    </div>
    <details class="sim-details"><summary>Ablauf Schritt für Schritt</summary>
      <${DataGrid} cls="compact" head=${['Zeit', 'Wer', 'Aktion', 'Schaden', 'Leben des Ziels']}
        rows=${fight.events.map((e) => [seconds(e.time), e.side ? 'Gegner' : 'Ich', e.action, round(e.damage), round(e.targetHealth)])} />
    </details>
    <details class="sim-details"><summary>Schätzung: Alles trifft${ignored.length ? `, ${ignored.length} ${ignored.length === 1 ? 'Effekt fehlt' : 'Effekte fehlen'}` : ''}</summary>
      <p class="muted small">Ohne Laufwege, Kontrolleffekte und Ausweichen. Stapel wie Conqueror wachsen im Kampf.</p>
      ${ignored.length ? html`<p class="small">Nicht eingerechnet:</p><ul>${ignored.map((name) => html`<li key=${name}>${name}</li>`)}</ul>` : null}
    </details>`;
}

/** So viele Quellen stehen einzeln da, der Rest als „Übrige“. */
const TOP_SOURCES = 5;

/** Balken je Schadensquelle, größte zuerst. */
function Sources({ title, outcome, cls }) {
  const [all, setAll] = useState(false);
  const { sources } = outcome;
  const max = Math.max(1, ...sources.map((s) => s.damage));
  const cut = all || sources.length <= TOP_SOURCES + 1 ? sources.length : TOP_SOURCES;
  const rest = sources.slice(cut);
  return html`<${Card} title=${title}>
    ${sources.length ? html`<ul class="sim-sources">${sources.slice(0, cut).map((s) => html`<li key=${s.name}>
      <span>${s.name}</span><span class="sim-source-bar"><i class=${cls} style=${{ width: `${(s.damage / max) * 100}%` }}></i></span><strong>${round(s.damage)}</strong>
    </li>`)}${rest.length ? html`<li key="rest"><button type="button" class="sim-link" onClick=${() => setAll(true)}>${rest.length} weitere</button><span></span><strong>${round(rest.reduce((n, s) => n + s.damage, 0))}</strong></li>` : null}</ul>`
      : html`<p class="muted">Kein Schaden.</p>`}
  <//>`;
}

/** Eigene Varianten gegen denselben Gegner; der höchste Schaden ist hervorgehoben. */
function Compare({ data, sim, results, duel }) {
  const damage = results.map((r) => (r ? r.fight.mine.damage : 0));
  const best = Math.max(...damage);
  const rows = sim.variants.map((v, i) => {
    const r = results[i];
    const name = html`<button type="button" class="sim-variant-link" onClick=${() => setSim({ active: i })}>${variantName(i)}${i === sim.active ? ' (aktiv)' : ''}</button>`;
    if (!r) {
      return [name, '–', '–', '–', ...(duel ? ['–'] : [])];
    }
    const { mine, enemy } = r.fight;
    return [name, html`<span class="gold">${number(r.me.gold)}</span>`,
      html`<strong class=${damage[i] === best ? 'good' : ''}>${round(mine.damage)}</strong>`,
      mine.killTime === null ? 'überlebt' : seconds(mine.killTime), ...(duel ? [round(enemy.damage)] : [])];
  });
  return html`<${Card}>
    <${DataGrid} cls="compact" head=${['Vergleich', 'Gold', 'Schaden', 'Gegner tot nach', ...(duel ? ['erlitten'] : [])]} rows=${rows} /><//>`;
}

// ------------------------------------------------------------------ Werte und Fähigkeiten

/** Nebensächliche Werte, erst nach dem Aufklappen. */
const MINOR_VALUES = new Set(['Lebensreg. (5 s)', 'Ressource', 'Reichweite', 'Lauftempo']);

/** Effektwerte, die sich vergleichen lassen: eine einzelne Zahl, höchstens in Prozent (höher ist besser). */
const PLAIN_VALUE = /^\d+(?:[.,]\d+)?( %)?$/;

/** `[mine, theirs]`: Welche Seite den höheren Wert hat; ohne vergleichbare Zahlen keine. */
function better(a, b) {
  return [a > b, b > a];
}

function betterEffect(a, b) {
  const [x, y] = [PLAIN_VALUE.exec(a?.total || ''), PLAIN_VALUE.exec(b?.total || '')];
  return x && y && x[1] === y[1] ? better(parseFloat(x[0].replace(',', '.')), parseFloat(y[0].replace(',', '.'))) : [false, false];
}

/** Effekte beider Seiten je Name in einer Zeile; ein Name kann je Seite mehrfach vorkommen. */
function pairEffects(mine, theirs) {
  const rows = new Map();
  [mine, theirs].forEach((effects, side) => {
    const seen = {};
    effects.forEach((effect) => {
      seen[effect.label] = (seen[effect.label] || 0) + 1;
      const key = `${effect.label}|${seen[effect.label]}`;
      const row = rows.get(key) || [null, null];
      row[side] = effect;
      rows.set(key, row);
    });
  });
  return [...rows.values()];
}

function Values({ data, result }) {
  const { me, enemy } = result;
  const advancedTips = useAdvancedTips();
  const [all, setAll] = useState(false);
  const theirs = enemy ? enemy.values : [];
  const rows = me.values.map((r, i) => [r, theirs[i]])
    .filter(([a, b]) => all || (!MINOR_VALUES.has(a.label) && (a.value !== 0 || (b && b.value !== 0))));
  const head = [`Ich, Level ${me.level}`, ...(enemy ? [`Gegner, Level ${enemy.level}`] : [])];
  // Gesamtwert groß, daneben woraus er entsteht: Basis auf dem Level + Setup.
  const cell = (r, best) => html`<strong class=${best ? 'sim-better' : ''}>${r.total}</strong>${r.bonus === '–' ? null : html` <small class="muted">${r.base} ${r.bonus.replace('+', '+ ')}</small>`}`;
  const effect = (r, best) => (r ? html`<strong class=${best ? 'sim-better' : ''}>${r.total}</strong>${r.bonus ? html` <small class="muted">${r.bonus}</small>` : null}`
    : html`<span class="muted">–</span>`);
  const effects = pairEffects(me.effects, enemy ? enemy.effects : []);
  const info = data.itemPassives;
  const problem = info && (info.review.length > 0 || (info.unconfirmed || []).length > 0);
  return html`<${Card}>
      <${DataGrid} cls="sim-values" head=${[html`<span>Basis + Setup</span>`, ...head]} rows=${rows.map(([a, b]) => {
        // Mana und andere Ressourcen stehen in derselben Zeile, sind aber nicht vergleichbar.
        const [mine, their] = b && b.label === a.label ? better(a.value, b.value) : [false, false];
        return [a.label, cell(a, mine), ...(b ? [cell(b, their)] : [])];
      })} />
      <button type="button" class="stat-more" aria-expanded=${all} onClick=${() => setAll(!all)}>
        ${all ? 'Weniger Werte' : 'Alle Werte'}<${Icon} name="chevron" size=${14} /></button>
    <//>
    ${effects.length ? html`<${Card} title="Effekte">
      <${DataGrid} cls="sim-values sim-effects" head=${['Effekt', ...head]} rows=${effects.map(([a, b]) => {
        const [mine, their] = betterEffect(a, b);
        return [(a || b).label, effect(a, mine), ...(enemy ? [effect(b, their)] : [])];
      })} />
    <//>` : null}
    ${info && (problem || advancedTips) ? html`<${PassiveStatus} info=${info} />` : null}`;
}

/** Stand der automatisch je Patch geprüften Item-Effekte; Details stehen im Tooltip. */
function PassiveStatus({ info }) {
  const advancedTips = useAdvancedTips();
  const tip = [...info.changes, ...info.review.map((r) => `Nicht auswertbar: ${r}`), ...info.notes].join('\n');
  return html`<p class="muted small" data-tip=${advancedTips && tip ? tip : undefined}>
    Item-Effekte für Patch ${info.patch ? gamePatch(info.patch) : '–'} geprüft: ${info.count} aktiv${info.changes.length ? ` · ${info.changes.length} automatisch aktualisiert` : ''}${info.review.length ? ` · ${info.review.length} nicht auswertbar` : ''}${(info.unconfirmed || []).length ? ` · Wiki-Zahlen nicht bestätigt: ${info.unconfirmed.join(', ')}` : ''}
  </p>`;
}

function Abilities({ data, result, side, onSide }) {
  const shown = side === 'enemy' && result.enemy ? result.enemy : result.me;
  const { insights } = shown;
  return html`${result.enemy ? html`<${Segmented} label="Seite" value=${shown === result.enemy ? 'enemy' : 'me'} onChange=${onSide}
      options=${[{ value: 'me', label: 'Meine' }, { value: 'enemy', label: 'Gegner' }]} />` : null}
    ${insights.disabled ? html`<p class="muted">Wiki-Zusatzdaten sind in den Optionen ausgeschaltet: Schaden der Fähigkeiten fehlt.</p>` : null}
    <${AbilityRows} key=${shown.champion} championId=${shown.champion} insights=${insights} ranks=${shown.ranks} />
    <details class="sim-details"><summary>Beschwörerzauber</summary><${SummonerSpells} data=${data} haste=${insights.summonerSpellHaste || 0} /></details>`;
}

// ------------------------------------------------------------------ Basiswerte

/** Werte des Champions ohne Items und Runen: Wachstum und jedes Level; `foe` = Setup des gegnerischen Champions. */
function BaseValues({ data, setup, foe, side, onSide }) {
  const theirs = side === 'enemy' && Boolean(foe);
  const shown = theirs ? foe : setup;
  const sides = foe ? html`<${Segmented} label="Seite" value=${theirs ? 'enemy' : 'me'} onChange=${onSide}
    options=${[{ value: 'me', label: 'Meine' }, { value: 'enemy', label: 'Gegner' }]} />` : null;
  return html`${sides}${shown.champion
    ? html`<${BaseTables} key=${shown.champion} name=${data.championById.get(shown.champion).name} setup=${shown} />`
    : html`<${Empty} title="Champion wählen">Die Basiswerte gehören zu einem Champion.<//>`}`;
}

function BaseTables({ name, setup }) {
  const advancedTips = useAdvancedTips();
  const { data, error } = useFetch(`/api/champions/${setup.champion}/levels`);
  if (error) {
    return html`<${ErrorNote} prefix="Werte nicht verfügbar" error=${error} />`;
  }
  if (!data) {
    return html`<${Skeleton} lines=${8} />`;
  }
  const max = maxLevel(setup.role);
  const growing = data.base.filter((r) => r.perLevel !== '–');
  const levels = Array.from({ length: max }, (_, i) => i + 1);
  return html`<${Card} title=${`Basiswerte: ${name}`} aside=${html`<span class="muted">${data.wiki ? 'LoL-Wiki, sonst Data Dragon' : 'Data Dragon'}</span>`}>
      <${DataGrid} cls="compact" head=${['Wert', 'Level 1', 'pro Level', `Level ${setup.level}`]} rows=${data.base.map((r) => [r.label,
        advancedTips && r.dd ? html`<span class="wiki-diff" data-tip=${`Data Dragon: ${r.dd}`}>${r.base}</span>` : r.base,
        r.perLevel, html`<strong>${r.values[setup.level - 1]}</strong>`])} />
      ${data.wikiInfo ? html`<p class="muted small">${data.wikiInfo}</p>` : null}
      ${advancedTips && data.base.some((r) => r.dd) ? html`<p class="muted small">Unterstrichene Werte weichen von Data Dragon ab (Wiki gilt); der Tooltip nennt den Data-Dragon-Wert.</p>` : null}
    <//>
    <${Card} title="Alle Level">
      <div class="grid-scroll"><table class="data compact sim-levels">
        <thead><tr><th>Level</th>${growing.map((r) => html`<th key=${r.label}>${r.label}</th>`)}</tr></thead>
        <tbody>${levels.map((level) => html`<tr key=${level} class=${level === setup.level ? 'current' : ''}>
          <td>${level}</td>${growing.map((r) => html`<td key=${r.label}>${r.values[level - 1]}</td>`)}</tr>`)}</tbody>
      </table></div>
    <//>`;
}

// ------------------------------------------------------------------ Level-Verlauf

function Levels({ sim }) {
  const body = battleBody(sim, activeSetup(sim));
  const { results, error } = useBattles('/api/battle/levels', [body]);
  if (error) {
    return html`<${ErrorNote} prefix="Verlauf nicht verfügbar" error=${error} />`;
  }
  if (!results[0]) {
    return html`<${Skeleton} lines=${8} />`;
  }
  const { levels } = results[0];
  const duel = sim.fight.mode === 'duel' && sim.enemy.kind === 'champion';
  const lines = [{ key: 'damage', label: 'Dein Schaden', cls: 'ally', points: levels.map((l) => [l.level, l.damage]) },
    ...(duel ? [{ key: 'taken', label: 'Schaden des Gegners', cls: 'enemy', points: levels.map((l) => [l.level, l.taken]) }] : [])];
  return html`<${Card} title="Schaden je Level">
      <${LineChart} label="Schaden je Level" lines=${lines} xText=${(x) => `Level ${x}`} yText=${round} ticks=${levels.length > 18 ? [1, 6, 11, 16, 20] : [1, 6, 11, 16, 18]} />
      <p class="muted small">Gleiche Items und Runen auf jedem Level, ${sim.enemy.kind === 'champion' ? 'beide Seiten gleich hoch' : 'der Dummy bleibt gleich'}.</p>
    <//>
    <details class="sim-details"><summary>Tabelle</summary>
      <${DataGrid} cls="compact" head=${['Level', 'Dein Schaden', 'Anteil', 'Gegner tot nach', ...(duel ? ['erlitten', 'Du tot nach'] : [])]}
        rows=${levels.map((l) => [l.level, html`<strong>${round(l.damage)}</strong>`, share(l.damage, l.enemyHealth), l.killTime === null ? '–' : seconds(l.killTime),
          ...(duel ? [round(l.taken), l.deathTime === null ? '–' : seconds(l.deathTime)] : [])])} />
    </details>`;
}
