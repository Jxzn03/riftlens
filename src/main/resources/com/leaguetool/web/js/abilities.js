// Fähigkeiten: Karten je Fähigkeit (Simulator und Detailfenster eines Champions) und Beschwörerzauber.
import { html, useMemo, useState } from '/vendor/htm-preact.js';
import { useFetch, number } from './core.js';
import { Img, Card, Button, DataGrid, Skeleton, ErrorNote } from './ui.js';

/** Obergrenze für Ability Haste samt Basic/Ultimate Haste laut Wiki (83,33 % kürzer). */
const HASTE_CAP = 500;
/** Abklingzeit mit Haste (Formel wie calc.CooldownCalculator): Basis × 100 / (100 + Haste). */
const withHaste = (base, haste, cap = HASTE_CAP) => (base * 100) / (100 + Math.min(cap, Math.max(0, haste)));
const seconds = (value) => number(Number(value.toFixed(2)));

/** Alle Fähigkeiten eines Champions ohne Setup; `insights` sind die Wiki-Werte. */
function AbilityList({ championId, insights }) {
  const details = useFetch(`/api/champions/${championId}/detail`);
  if (details.error) {
    return html`<${ErrorNote} prefix="Fähigkeiten nicht verfügbar" error=${details.error} />`;
  }
  if (!details.data) {
    return html`<${Skeleton} lines=${8} />`;
  }
  return details.data.abilities.map((a) => html`<${AbilityCard} key=${a.slot} ability=${a}
    staticCooldown=${(insights?.staticCooldowns || []).includes(a.slot)}
    wiki=${insights?.abilities?.[a.slot]} />`);
}

/** Zeile je Fähigkeit auf dem Rang des Setups: Schaden, am Ziel, Abklingzeit; ein Klick klappt alle Werte auf. */
export function AbilityRows({ championId, insights, ranks }) {
  const details = useFetch(`/api/champions/${championId}/detail`);
  const [open, setOpen] = useState(null);
  if (details.error) {
    return html`<${ErrorNote} prefix="Fähigkeiten nicht verfügbar" error=${details.error} />`;
  }
  if (!details.data) {
    return html`<${Skeleton} lines=${5} />`;
  }
  return html`<div class="card sim-abilities">
    <div class="sim-ability head"><span></span><span>Fähigkeit</span><span>Rang</span><span>Schaden</span><span>am Ziel</span><span>Abklingzeit</span></div>
    ${details.data.abilities.map((a) => {
      const wiki = insights?.abilities?.[a.slot];
      const fixed = (insights?.staticCooldowns || []).includes(a.slot);
      const haste = insights?.haste?.[a.slot] ?? 0;
      const rank = a.passive ? 0 : ranks['QWER'.indexOf(a.slot)] ?? 0;
      const at = (values) => (rank > 0 && values && values[rank - 1]) || '–';
      const line = damageLine(wiki);
      const cooldown = rank > 0 ? cooldownsOf(a, wiki)[rank - 1] : 0;
      return html`<div key=${a.slot}>
        <button type="button" class="sim-ability" aria-expanded=${open === a.slot} onClick=${() => setOpen(open === a.slot ? null : a.slot)}>
          <${Img} src=${a.icon} size=${32} />
          <span><strong>${a.slotLabel} · ${a.name}</strong>${line && rank > 0 ? html`<small class="muted">${line.label}</small>` : null}</span>
          <span>${a.passive ? '–' : rank}</span><span>${at(line?.previews)}</span><strong>${at(line?.target)}</strong>
          <span>${cooldown > 0 ? `${seconds(fixed ? cooldown : withHaste(cooldown, haste))} s` : '–'}</span>
        </button>
        ${open === a.slot ? html`<${AbilityCard} ability=${a} buildHaste=${haste} staticCooldown=${fixed} wiki=${wiki} />` : null}
      </div>`;
    })}
  </div>`;
}

/** Schadenszeile wie in der Kampf-Rechnung: die Gesamtzeile, sonst die erste. */
function damageLine(wiki) {
  const lines = (wiki || []).flatMap((w) => w.levelings).filter((l) => l.previews && l.previews.length && /damage/i.test(l.label));
  return lines.find((l) => /^total/i.test(l.label)) || lines[0] || null;
}

/** Fenster „Im Detail“: Fähigkeiten eines Champions zum Nachschlagen, ohne das Setup im Simulator zu ändern. */
export function AbilityReference({ championId }) {
  const insights = useFetch(`/api/champions/${championId}/insights?level=1`);
  return html`${insights.error ? html`<${ErrorNote} prefix="Wiki nicht verfügbar" error=${insights.error} />` : null}
    <${AbilityList} championId=${championId} insights=${insights.data} />`;
}

/** Abklingzeiten je Rang; Data Dragon nennt bei einzelnen Fähigkeiten (z. B. Kalista E) nur Nullen, dann gelten die des Wikis. */
function cooldownsOf(a, wiki) {
  const own = wiki && wiki[0] ? wiki[0].cooldowns : [];
  return a.cooldowns.every((c) => c === 0) && own.some((c) => c > 0)
    ? Array.from({ length: a.ranks }, (_, i) => own[Math.min(i, own.length - 1)]) : a.cooldowns;
}

/**
 * Eine Fähigkeit mit Rängen, Abklingzeit und Wiki-Werten.
 *
 * @param buildHaste Ability Haste des Setups für diese Fähigkeit; {@code null} = ohne Setup
 */
export function AbilityCard({ ability: a, buildHaste = null, staticCooldown, wiki }) {
  const ranks = Array.from({ length: a.ranks }, (_, i) => i);
  const cooldowns = cooldownsOf(a, wiki);
  const cooldownRow = (label, value) => [label, ...ranks.map((i) => html`<strong>${i < cooldowns.length ? seconds(withHaste(cooldowns[i], value)) : '–'}</strong>`)];
  // Statische Abklingzeiten verringert Haste laut Wiki nicht.
  const hasteRows = staticCooldown || cooldowns.length === 0 ? [] : [
    ...(buildHaste ? [cooldownRow(`Abklingzeit im Setup (${Number(buildHaste.toFixed(1))} Haste)`, buildHaste)] : []),
  ];
  const rows = [
    [staticCooldown ? 'Abklingzeit statisch (s)' : 'Abklingzeit Basis (s)', ...(cooldowns === a.cooldowns ? a.cooldownTexts : cooldowns.map(seconds))],
    ...hasteRows,
    [a.costType ? `Kosten (${a.costType})` : 'Kosten', ...a.costs],
    ['Reichweite', ...a.ranges],
  ];
  return html`<section class="card ability-card">
    <header class="ability-head">
      <${Img} src=${a.icon} size=${52} />
      <div>
        <h3><span class="slot">${a.slotLabel}</span> ${a.name}</h3>
        ${!a.passive ? html`<small class="muted">Max. Rang ${a.maxRank}${a.costType ? ` · ${a.costType}` : ''}</small>` : null}
      </div>
    </header>
    <p class="prose">${a.description}</p>
    ${a.hasRankTable ? html`<${DataGrid} head=${['Wert', ...ranks.map((i) => `Rang ${i + 1}`)]} rows=${rows} />` : null}
    ${staticCooldown ? html`<p class="muted small">Statische Abklingzeit laut Wiki: Ability Haste verringert sie nicht.</p>` : null}
    ${wiki ? wiki.map((w, i) => html`<${WikiBox} key=${i} ability=${w} plain=${buildHaste === null} />`) : null}
  </section>`;
}

/** Typische Quellen von Summoner Spell Haste (Wiki): Boots, Cosmic Insight, Crimson Lucidity und Kombinationen. */
const SPELL_HASTE_STEPS = [
  { label: 'CDR-Boots (+10)', haste: 10 },
  { label: 'Cosmic Insight (+18)', haste: 18 },
  { label: 'CDR-Boots + Insight (+28)', haste: 28 },
  { label: 'Upgraded CDR-Boots (+20)', haste: 20 },
  { label: 'Upgraded CDR-Boots + Insight (+38)', haste: 38 },
];

/** Beschwörerzauber von Summoner's Rift mit Summoner Spell Haste aus dem Build (eigene Haste-Art, kein Cap). */
export function SummonerSpells({ data, haste, startTable = false }) {
  const [table, setTable] = useState(startTable);
  const spells = useMemo(() => [...data.spellByKey.values()].filter((s) => s.classic && s.cooldown > 0)
    .sort((a, b) => a.name.localeCompare(b.name, 'de')), [data]);
  if (spells.length === 0) {
    return null;
  }
  const toggle = html`<${Button} onClick=${() => setTable(!table)}>${table ? 'Kacheln' : 'Tabelle mit Reduzierungen'}<//>`;
  const aside = html`<span class="muted">Summoner Spell Haste: ${Number(haste.toFixed(1))}</span> ${toggle}`;
  const note = html`<p class="muted small">Wirkt nur auf Beschwörerzauber, nicht Ability Haste. Zählt: CDR-Boots (Ionian Boots of Lucidity, +10), Upgraded CDR-Boots (Crimson Lucidity, +20) und Cosmic Insight (+18) aus der Runenseite; der ARAM-Bonus nicht.</p>`;
  if (table) {
    const head = ['Beschwörerzauber', 'Basis', ...SPELL_HASTE_STEPS.map((x) => x.label), ...(haste > 0 ? [`Build (${Number(haste.toFixed(1))})`] : [])];
    return html`<${Card} title="Beschwörerzauber" aside=${aside}>
      <${DataGrid} cls="compact" head=${head} rows=${spells.map((s) => [
        html`<div class="cell-hero"><${Img} src=${s.icon} size=${24} /><span>${s.name}</span></div>`,
        `${seconds(s.cooldown)} s`,
        ...SPELL_HASTE_STEPS.map((x) => `${seconds(withHaste(s.cooldown, x.haste, Infinity))} s`),
        ...(haste > 0 ? [html`<strong>${seconds(withHaste(s.cooldown, haste, Infinity))} s</strong>`] : []),
      ])} />
      ${note}
    <//>`;
  }
  return html`<${Card} title="Beschwörerzauber" aside=${aside}>
    <div class="spell-grid">
      ${spells.map((s) => html`<div class="spell-chip" key=${s.key || s.name}>
        <${Img} src=${s.icon} size=${24} />
        <span class="spell-name">${s.name}</span>
        <span class="spell-cd">${seconds(s.cooldown)} s${haste > 0 ? html` <strong>→ ${seconds(withHaste(s.cooldown, haste, Infinity))} s</strong>` : null}</span>
      </div>`)}
    </div>
    ${note}
  <//>`;
}

/** Werte laut Wiki; `plain` ohne die Zeilen, die ein Setup voraussetzen. */
function WikiBox({ ability: w, plain }) {
  const ranks = Array.from({ length: w.ranks }, (_, i) => i);
  const rows = [];
  w.levelings.forEach((l) => {
    if (!l.values) {
      rows.push([l.label, html`<span class="muted">${l.text}</span>`]);
      return;
    }
    rows.push([l.label, ...ranks.map((r) => l.values[r] ?? ''), html`<span class="muted">${l.ratios}</span>`]);
    if (plain) {
      return;
    }
    if (l.previews.length) {
      rows.push([html`<strong class="preview-label">im Setup</strong>`, ...ranks.map((r) => html`<strong>${l.previews[r] ?? ''}</strong>`),
        l.complete ? '' : html`<span class="muted">(Ratios auf Zielwerte nicht eingerechnet)</span>`]);
    }
    if (l.support) {
      rows.push([html`<strong class="preview-label">mit Heil-/Schildstärke</strong>`,
        ...ranks.map((r) => html`<strong>${l.support[r] ?? ''}</strong>`), '']);
    }
    if (l.target) {
      rows.push([html`<strong class="preview-label">am Ziel</strong>`, ...ranks.map((r) => html`<strong>${l.target[r] ?? ''}</strong>`),
        l.targetComplete ? '' : html`<span class="muted">(nicht alle Anteile eingerechnet)</span>`]);
    }
  });
  return html`<div class="wiki-box">
    <h4>Wiki: ${w.name}</h4>
    ${w.facts ? html`<p class="muted small">${w.facts}</p>` : null}
    ${w.levelings.length ? html`<${DataGrid} cls="compact" head=${['Wert', ...ranks.map((r) => `R${r + 1}`), 'Ratios']} rows=${rows} />` : null}
  </div>`;
}
