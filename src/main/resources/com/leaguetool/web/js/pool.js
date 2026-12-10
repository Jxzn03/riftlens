// Pool-Analyse der Favoriten (Champions-Tab): Abdeckung der Lane-Gegner, Lücken, Bann-Vorschläge, Blind-Pick.
// Idee und Formeln nach dem Champion Pool Designer von Machine LoLing; nur Lane-Matchups, nur auf Knopfdruck.
import { html, useMemo, useState, useRef, useLayoutEffect } from '/vendor/htm-preact.js';
import { useStore, useViewState, useSourceLabel, api, percent, useAdvancedTips, ROLES } from './core.js';
import { Icon, Img, Card, Button, Segmented, Tag, Empty, Loading, ErrorNote } from './ui.js';
import { useFavorites, useFavoriteInfo } from './favorites.js';

// Hier heißt die ADC-Rolle „Bot“.
const POOL_ROLES = ROLES.map((r) => (r.value === 'BOTTOM' ? { ...r, label: 'Bot' } : r));
const MAX_POOL = 8;
const DEFAULTS = { role: 'TOP', topX: '1' };
const BLIND_LABELS = { STABLE: ['blind gut', 'good-tag'], MEDIUM: ['blind mittel', 'soft'], POLARIZED: ['nicht blind', 'bad-tag'] };
/** Ab diesem Effekt (Prozentpunkte) ist eine Zelle der Heatmap voll eingefärbt. */
const FULL_COLOR_POINTS = 3;
/** Breite einer Gegner-Spalte samt Abstand und der Beschriftungsspalte der Heatmap in Pixeln (passend zu app.css). */
const HEATMAP_COLUMN = 28;
const HEATMAP_LABEL = 36;

const points = (value, decimals = 1) => (value === null || value === undefined ? '–'
  : `${value > 0 ? '+' : value < 0 ? '−' : ''}${Math.abs(value * 100).toFixed(decimals)}`);
const tone = (value) => (value === null || value === undefined ? '' : value >= 0.0005 ? 'good' : value <= -0.0005 ? 'bad' : '');

function cellStyle(value) {
  if (value === null || value === undefined) {
    return undefined;
  }
  const strength = Math.min(1, Math.abs(value * 100) / FULL_COLOR_POINTS);
  return { background: `color-mix(in srgb, var(${value >= 0 ? '--good' : '--bad'}) ${Math.round(8 + strength * 47)}%, transparent)` };
}

/**
 * Favoriten einer Rolle: zuerst die mit dieser Rolle als feste Rolle, dann die ohne feste Rolle (das Backend nimmt sie
 * nur, wenn sie die Rolle wirklich spielen). Höchstens {@link MAX_POOL}.
 */
function poolOf(favorites, info, role) {
  const fixed = favorites.filter((key) => (info[key]?.roles || []).includes(role));
  const open = favorites.filter((key) => !(info[key]?.roles || []).length);
  return { fixed, champions: [...fixed, ...open].slice(0, MAX_POOL) };
}

export function PoolPanel({ onClose }) {
  const data = useStore((s) => s.data);
  const tier = useStore((s) => s.dataSource.tier);
  const region = useStore((s) => s.dataSource.region);
  const advancedTips = useAdvancedTips();
  const sourceLabel = useSourceLabel();
  const favoritesSet = useFavorites();
  const favorites = useMemo(() => [...favoritesSet], [favoritesSet]);
  const info = useFavoriteInfo();
  const [view, setView] = useViewState('pool', DEFAULTS);
  const [state, setState] = useState({ loading: false, error: null, result: null, key: null });
  const pool = useMemo(() => poolOf(favorites, info, view.role), [favorites, info, view.role]);
  const requestKey = JSON.stringify([view.role, view.topX, tier, region, pool.champions]);

  const analyse = () => {
    setState({ loading: true, error: null, result: null, key: requestKey });
    api.post('/api/pool', { role: view.role, champions: pool.champions, fixed: pool.fixed, topX: Number(view.topX), tier, region })
      .then((result) => setState({ loading: false, error: null, result, key: requestKey }))
      .catch((error) => setState({ loading: false, error, result: null, key: requestKey }));
  };
  const stale = state.result && state.key !== requestKey;

  return html`<div class="pool-panel">
    <${Card} title="Pool-Analyse" aside=${html`<${Button} kind="ghost" icon="x" onClick=${onClose} title="Pool-Analyse schließen" />`}>
      <p class="muted small">Wie gut decken deine Favoriten die gängigen Lane-Gegner ab? Je Gegner zählt die beste Antwort aus deinem Pool
        (gedämpfte Matchup-Effekte wie in den Counters). Lädt je Champion seine Lolalytics-Seite (12 h Cache), nur auf Knopfdruck.</p>
      <div class="pool-controls">
        <${Segmented} label="Rolle" value=${view.role} onChange=${(role) => setView({ role })} options=${POOL_ROLES} />
        <${Segmented} label="Beste Antworten je Gegner" value=${view.topX} onChange=${(topX) => setView({ topX })}
          options=${[{ value: '1', label: 'Top 1', tip: 'Nur die beste Antwort zählt (Solo Queue: du wählst einen Champion)' },
            { value: '2', label: 'Top 2', tip: 'Mittel der zwei besten Antworten' },
            { value: '3', label: 'Top 3', tip: 'Mittel der drei besten Antworten: belohnt Tiefe, z. B. für Turniere' }]} />
        <${Button} icon="search" onClick=${analyse} disabled=${state.loading || pool.champions.length === 0}>Analysieren<//>
      </div>
      <div class="pool-members-preview">
        ${pool.champions.length === 0
          ? html`<span class="muted small">Keine Favoriten für ${POOL_ROLES.find((r) => r.value === view.role).label}. Favoriten mit Stern markieren, Rollen in den Draft-Optionen festlegen.</span>`
          : pool.champions.map((key) => {
            const champion = data.championByKey.get(key);
            const fixed = pool.fixed.includes(key);
            return html`<span key=${key} class=${`pool-member-chip ${fixed ? 'fixed' : ''}`}
              data-tip=${`${champion?.name || key}${fixed ? ' (feste Rolle)' : ' (ohne feste Rolle: zählt nur, wenn er die Rolle spielt)'}`}>
              ${champion ? html`<${Img} src=${champion.icon} size=${28} />` : null}</span>`;
          })}
        ${favorites.length > MAX_POOL ? html`<span class="muted small">höchstens ${MAX_POOL} je Pool</span>` : null}
      </div>
      <small class="muted">${sourceLabel.replace(/letzter Patch|30 Tage/, '30 Tage')}</small>
    <//>
    ${state.loading ? html`<${Loading} text="Pool wird analysiert …" />` : null}
    ${state.error ? html`<${ErrorNote} prefix="Pool-Analyse fehlgeschlagen" error=${state.error} />` : null}
    ${state.result ? html`<${PoolResult} result=${state.result} data=${data} stale=${stale} advancedTips=${advancedTips} />` : null}
  </div>`;
}

function ChampionIcon({ data, champion, size = 26 }) {
  const c = data.championByKey.get(champion);
  return c ? html`<${Img} src=${c.icon} size=${size} cls="round" />` : html`<span class="muted">#${champion}</span>`;
}

const name = (data, key) => data.championByKey.get(key)?.name || `#${key}`;

function PoolResult({ result, data, stale, advancedTips }) {
  if (!result.members || result.members.length === 0) {
    const skipped = (result.skipped || []).map((k) => name(data, k)).join(', ');
    return html`<${Card} title="Ergebnis"><${Empty} title="Keine auswertbaren Champions">
      ${[...(result.warnings || []), skipped ? `Nicht auf dieser Rolle gespielt: ${skipped}.` : ''].filter(Boolean).join(' ')}<//><//>`;
  }
  const percentileTip = 'Anteil zufälliger Pools gleicher Größe mit schlechterer Wertung. Modell: Für zufällige Champions fehlen die Seiten, '
    + 'darum zufällige, unabhängige Matchup-Effekte mit der Streuung deines Pools. Ergänzen sich deine Champions, liegst du hoch.';
  return html`
    ${stale ? html`<p class="note"><${Icon} name="alert" size=${14} /> Einstellungen geändert: „Analysieren“ rechnet neu.</p>` : null}
    ${result.warnings && result.warnings.length ? html`<ul class="draft-warnings">${result.warnings.map((w, i) => html`<li key=${i}><${Icon} name="alert" size=${14} /> ${w}</li>`)}</ul>` : null}
    ${result.skipped && result.skipped.length ? html`<p class="muted small">Nicht auf dieser Rolle gespielt (ohne feste Rolle): ${result.skipped.map((k) => name(data, k)).join(', ')}</p>` : null}
    <div class="pool-kpis">
      <div class="pool-kpi" data-tip="Anteil der gängigen Lane-Gegner (nach Pickrate gewichtet), gegen die dein Pool mindestens ausgeglichen steht">
        <span class="muted small">Abdeckung</span><strong>${percent(result.coverage, 0)}</strong></div>
      <div class="pool-kpi" data-tip="Nach Pickrate gewichtetes Mittel der besten Antworten deines Pools, in Prozentpunkten Winrate">
        <span class="muted small">Matchup-Wertung</span><strong class=${tone(result.score)}>${points(result.score, 2)}</strong></div>
      ${result.percentile !== null && result.percentile !== undefined ? html`<div class="pool-kpi" data-tip=${percentileTip}>
        <span class="muted small">Besser als</span><strong>${percent(result.percentile, 0)}</strong><small class="muted">zufälliger Pools</small></div>` : null}
      ${result.blindPick ? html`<div class="pool-kpi" data-tip="Pool-Champion mit der höchsten geschätzten Winrate gegen seine drei stärksten Konter: am sichersten, wenn du zuerst pickst">
        <span class="muted small">Bester Blind-Pick</span><span class="pool-kpi-champ"><${ChampionIcon} data=${data} champion=${result.blindPick} size=${24} /><strong>${name(data, result.blindPick)}</strong></span></div>` : null}
    </div>
    <div class="pool-grid">
      <${MembersCard} result=${result} data=${data} advancedTips=${advancedTips} />
      <${GapsCard} result=${result} data=${data} />
      <${BansCard} result=${result} data=${data} advancedTips=${advancedTips} />
    </div>
    <${Heatmap} result=${result} data=${data} />`;
}

function MembersCard({ result, data, advancedTips }) {
  const similar = result.similar || [];
  return html`<${Card} title="Dein Pool">
    <div class="grid-scroll"><table class="data pool-members">
      <thead><tr><th>Champion</th><th>WR</th>
        <th data-tip="Wie viel schlechter die Matchup-Wertung ohne diesen Champion wäre">Beitrag</th>
        <th data-tip="Gegen so viele Gegner ist er die beste Antwort deines Pools">Beste Antwort</th>
        <th data-tip="Blind-Pick-Sicherheit und geschätzte Winrate gegen seine drei stärksten Konter">Blind</th></tr></thead>
      <tbody>${result.members.map((m) => {
        const blind = m.blind ? BLIND_LABELS[m.blind.level] || BLIND_LABELS.MEDIUM : null;
        return html`<tr key=${m.champion}>
          <td><span class="cell-hero"><${ChampionIcon} data=${data} champion=${m.champion} /><strong>${name(data, m.champion)}</strong></span></td>
          <td>${percent(m.winRate)}</td>
          <td class=${tone(m.contribution)}>${points(m.contribution, 2)}</td>
          <td>${m.bestAgainst}</td>
          <td>${blind ? html`<span data-tip=${advancedTips ? `Streuung ±${(m.blind.spread * 100).toFixed(1)} Punkte, gegen die 3 stärksten Konter ${percent(m.blind.counterWinRate)}` : `Gegen die 3 stärksten Konter ${percent(m.blind.counterWinRate)}`}>
            <${Tag} kind=${blind[1]}>${blind[0]}<//></span>` : html`<span class="muted">–</span>`}</td>
        </tr>`;
      })}</tbody>
    </table></div>
    ${similar.length ? html`<p class="muted small pool-similar" data-tip="Ähnliches Matchup-Profil (Korrelation der Effekte ab 0,5): Die beiden decken weitgehend dieselben Gegner ab, einer von beiden ist eher verzichtbar.">
      Ähnlich: ${similar.map((s) => `${name(data, s.first)} & ${name(data, s.second)} (r ${s.correlation.toFixed(2).replace('.', ',')})`).join(', ')}</p>` : null}
  <//>`;
}

function GapsCard({ result, data }) {
  return html`<${Card} title="Lücken" aside=${html`<span class="muted small">Gegner, gegen die nichts aus deinem Pool ausgeglichen steht</span>`}>
    ${result.gaps.length === 0 ? html`<p class="muted small">Keine Lücke: Gegen jeden gängigen Gegner hast du mindestens eine ausgeglichene Antwort.</p>`
      : html`<ul class="pool-list">${result.gaps.map((g) => html`<li key=${g.champion}>
        <${ChampionIcon} data=${data} champion=${g.champion} />
        <span><strong>${name(data, g.champion)}</strong> <small class="muted">${percent(g.pickRate, 1)} Pickrate</small></span>
        <span class="pool-list-value" data-tip=${g.bestBy ? `Beste Antwort im Pool: ${name(data, g.bestBy)}` : undefined}>
          <span class="bad">${points(g.best)}</span>${g.bestBy ? html` <small class="muted">${name(data, g.bestBy)}</small>` : null}</span>
      </li>`)}</ul>`}
  <//>`;
}

function BansCard({ result, data, advancedTips }) {
  const tip = 'Wen solltest du bannen? Gegner, die oft gewählt werden und gegen die dein Pool schlecht dasteht.'
    + (advancedTips ? ' Ban(X) = w / (W − w) · (μ − r): w = Pickrate ohne Bann-Effekt, r = beste Antwort deines Pools, μ = deren gewichtetes Mittel (Champion Pool Designer von Machine LoLing).' : '');
  return html`<${Card} title="Bann-Vorschläge" aside=${html`<span class="muted small" data-tip=${tip}>für diesen Pool</span>`}>
    ${result.bans.length === 0 ? html`<p class="muted small">Kein Gegner fällt deutlich heraus.</p>`
      : html`<ul class="pool-list">${result.bans.map((b, i) => html`<li key=${b.champion}>
        <span class="pool-rank">${i + 1}</span><${ChampionIcon} data=${data} champion=${b.champion} />
        <span><strong>${name(data, b.champion)}</strong> <small class="muted">${percent(b.share, 1)} der Picks</small></span>
        <span class="pool-list-value"><span class=${tone(b.best)}>${points(b.best)}</span> <small class="muted">beste Antwort</small></span>
      </li>`)}</ul>`}
  <//>`;
}

/**
 * Heatmap Pool × Gegner (nach Pickrate), fett die beste Antwort je Gegner, umrandet die Lücken. Sie bricht in Blöcke
 * um, die in die Breite passen, statt seitlich zu scrollen.
 */
function Heatmap({ result, data }) {
  const box = useRef();
  const [perBlock, setPerBlock] = useState(20);
  useLayoutEffect(() => {
    const measure = () => setPerBlock(Math.max(1, Math.floor((box.current.clientWidth - HEATMAP_LABEL) / HEATMAP_COLUMN)));
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(box.current);
    return () => observer.disconnect();
  }, []);
  const starts = [];
  for (let start = 0; start < result.opponents.length; start += perBlock) {
    starts.push(start);
  }
  return html`<${Card} title="Matchups deines Pools" aside=${html`<span class="muted small">Gedämpfter Effekt in Prozentpunkten, Gegner nach Pickrate</span>`}>
    <div class="pool-heatmap-blocks" ref=${box}>
      ${starts.map((start) => html`<${HeatmapBlock} key=${start} result=${result} data=${data} start=${start} end=${start + perBlock} />`)}
    </div>
  <//>`;
}

function HeatmapBlock({ result, data, start, end }) {
  const opponents = result.opponents.slice(start, end);
  return html`<table class="pool-heatmap">
    <thead><tr><th></th>${opponents.map((o) => html`<th key=${o.champion} class=${o.best !== null && !o.covered ? 'gap' : ''}
      data-tip=${`${name(data, o.champion)} · ${percent(o.pickRate, 1)} Pickrate${o.best === null ? ' · keine Daten' : ` · beste Antwort ${points(o.best)}`}`}>
      <${ChampionIcon} data=${data} champion=${o.champion} size=${22} /></th>`)}</tr></thead>
    <tbody>
      ${result.members.map((m) => html`<tr key=${m.champion}>
        <th><${ChampionIcon} data=${data} champion=${m.champion} size=${22} /></th>
        ${m.effects.slice(start, end).map((value, i) => {
          const o = opponents[i];
          const best = o.bestBy === m.champion;
          return html`<td key=${o.champion} class=${best ? 'best' : ''} style=${cellStyle(value)}
            data-tip=${`${name(data, m.champion)} gegen ${name(data, o.champion)}: ${value === null ? 'keine Daten' : `${points(value, 2)} Punkte`}`}>
            ${value === null ? '' : points(value, 0)}</td>`;
        })}
      </tr>`)}
      <tr class="pool-heatmap-total"><th class="muted small">Pool</th>
        ${opponents.map((o) => html`<td key=${o.champion} class=${o.best !== null && !o.covered ? 'gap' : ''} style=${cellStyle(o.best)}>
          ${o.best === null ? '' : points(o.best, 0)}</td>`)}</tr>
    </tbody>
  </table>`;
}
