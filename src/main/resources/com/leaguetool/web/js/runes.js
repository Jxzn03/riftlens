// Runen: Runenseite für ein Setup des Simulators und das Nachschlage-Fenster mit Bäumen, Runen und Shards.
import { html, useState } from '/vendor/htm-preact.js';
import { EMPTY_RUNE_PAGE, gamePatch, useAdvancedTips } from './core.js';
import { Img, Card, Button, DataGrid, Tag, Slider, Switch, ShardGrid, ShardIcon } from './ui.js';
import { AUTOMATIC, FOOTWEAR_RUNE, JACK_RUNE, isBoots, runePageRunes } from './build.js';

const rowLabel = (slot) => (slot === 0 ? 'Keystone' : `Reihe ${slot}`);
// Bildgrößen der Runen [Keystone, übrige Reihen].
const PAGE_SIZES = [50, 36];

// ------------------------------------------------------------------ Runenseite

/** Auswahl der Runenseite; `onChange` bekommt eine Funktion vom aktuellen Stand zu den geänderten Feldern. */
export function RunePageEditor({ data, page, items = [], jack = '', onChange }) {
  const primary = page.primary ? data.treeById.get(page.primary) : null;
  const secondary = page.secondary ? data.treeById.get(page.secondary) : null;
  // Zuletzt angeklickte Rune, sonst der Keystone der Seite: ihre Details stehen daneben.
  const [viewed, setViewed] = useState(null);
  const shown = data.runeById.get(viewed ?? page.keystone) || null;

  const choosePrimary = (id) => onChange((p) => (id === p.primary ? {} : {
    primary: id, keystone: null, rows: [null, null, null], ...(p.secondary === id ? { secondary: null, secondaryRunes: [] } : {}),
  }));
  const chooseSecondary = (id) => onChange((p) => (id === p.secondary ? {} : { secondary: id, secondaryRunes: [] }));
  const pickPrimary = (slot, id) => {
    setViewed(id);
    onChange((p) => (slot === 0 ? { keystone: p.keystone === id ? null : id }
      : { rows: p.rows.map((old, i) => (i !== slot - 1 ? old : old === id ? null : id)) }));
  };
  // Wie im Client: zwei Runen aus verschiedenen Reihen; eine dritte verdrängt die älteste.
  const pickSecondary = (rune) => {
    setViewed(rune.id);
    onChange((p) => ({
      secondaryRunes: p.secondaryRunes.includes(rune.id) ? p.secondaryRunes.filter((id) => id !== rune.id)
        : [...p.secondaryRunes.filter((id) => data.runeById.get(id).slot !== rune.slot), rune.id].slice(-2),
    }));
  };
  const pickShard = (row, id) => onChange((p) => ({ shards: p.shards.map((old, i) => (i !== row ? old : old === id ? null : id)) }));

  return html`<div class="rune-page-grid">
      <${Card} title="Primärbaum">
        <${TreePicker} data=${data} value=${page.primary} onPick=${choosePrimary} />
        ${primary ? html`<div class="rune-tree">
          ${primary.slots.map((row, slot) => html`<${RuneRow} key=${slot} row=${row} slot=${slot}
            selected=${(r) => (slot === 0 ? page.keystone === r.id : page.rows[slot - 1] === r.id)} onPick=${(r) => pickPrimary(slot, r.id)} />`)}
        </div>` : html`<p class="muted small">Primärbaum wählen: ein Keystone und je eine Rune aus drei Reihen.</p>`}
      <//>
      <${Card} title="Sekundärbaum">
        <${TreePicker} data=${data} value=${page.secondary} onPick=${chooseSecondary} exclude=${page.primary} />
        ${secondary ? html`<div class="rune-tree">
          ${secondary.slots.slice(1).map((row, i) => html`<${RuneRow} key=${i} row=${row} slot=${i + 1}
            selected=${(r) => page.secondaryRunes.includes(r.id)} onPick=${pickSecondary} />`)}
        </div>` : html`<p class="muted small">Sekundärbaum wählen: zwei Runen aus verschiedenen Reihen.</p>`}
        <h4 class="shard-title">Shards</h4>
        <${ShardGrid} data=${data} selected=${page.shards} onPick=${pickShard} />
        <p class="muted small">Shards zählen erst, wenn alle drei Reihen gewählt sind.</p>
      <//>
      <${Card} title="Rune-Detail" cls="rune-aside"><${RuneDetail} data=${data} rune=${shown} /><//>
    </div>
    <${RuneValues} data=${data} page=${page} items=${items} jack=${jack} onView=${setViewed} onChange=${onChange} />
    <div class="rune-page-foot">
      ${data.runeEffectStatus ? html`<${RuneEffectStatus} info=${data.runeEffectStatus} />` : null}
      <${Button} icon="trash" kind="ghost" onClick=${() => onChange(() => EMPTY_RUNE_PAGE)}>Runenseite leeren<//>
    </div>`;
}

/** Was jede gewählte Rune einrechnet, samt Stapeln und Bedingungen. */
function RuneValues({ data, page, items, jack, onView, onChange }) {
  const runes = runePageRunes(page).map((id) => data.runeById.get(id)).filter(Boolean);
  const shards = page.shards.filter((id) => id !== null);
  if (!runes.length && !shards.length) {
    return null;
  }
  const setStacks = (id, value) => onChange((p) => ({ stacks: { ...p.stacks, [id]: value } }));
  // Zurück auf automatisch heißt: keinen eigenen Wert mehr führen.
  const release = (id) => onChange((p) => {
    const { [id]: gone, ...stacks } = p.stacks;
    return { stacks };
  });
  const boots = items.some((id) => isBoots(data.itemById.get(id)));
  return html`<${Card} title="Verrechnete Werte"><div class="rune-effects">
    ${runes.map((r) => {
      const effect = data.runeEffectById.get(r.id);
      const stacks = Number(page.stacks[r.id]) || 0;
      // Ohne eigenen Wert rechnet der Server nach dem Leben: kein Regler, der „aus“ zeigen würde.
      const auto = AUTOMATIC.has(r.id) && page.stacks[r.id] === undefined;
      return html`<div class=${`rune-effect ${effect ? '' : 'none'}`} key=${r.id}>
        <button type="button" class="icon-link" aria-label=${`${r.name} ansehen`} onClick=${() => onView(r.id)}><${Img} src=${r.icon} size=${32} /></button>
        <div class="rune-effect-text"><strong>${r.name}</strong>
          <small class="muted">${effect ? effect.summary : 'keine dauerhaften Werte'}</small></div>
        ${r.id === JACK_RUNE ? html`<div class="rune-effect-control"><span class="control-label">Aus den Items: <strong>${jack}</strong></span></div>` : null}
        ${AUTOMATIC.has(r.id) ? html`<div class="rune-effect-control">
          ${auto ? html`<${Tag} kind="soft">automatisch nach Leben<//> <button type="button" class="sim-link" onClick=${() => setStacks(r.id, 0)}>Selbst einstellen</button>`
            : html`<button type="button" class="sim-link" onClick=${() => release(r.id)}>Wieder automatisch</button>`}
        </div>` : null}
        ${!auto && effect && effect.kind === 'stacks' && r.id !== JACK_RUNE ? html`<div class="rune-effect-control">
          <span class="control-label">${effect.stackLabel}: <strong>${stacks}</strong> / ${effect.maxStacks}</span>
          <${Slider} label=${`${r.name} Stacks`} value=${stacks} min=${0} max=${effect.maxStacks} onInput=${(v) => setStacks(r.id, v)} />
        </div>` : null}
        ${!auto && effect && effect.kind === 'toggle' ? html`<div class="rune-effect-control">
          <${Switch} checked=${stacks > 0} onChange=${(on) => setStacks(r.id, on ? 1 : 0)}>${effect.stackLabel}<//></div>` : null}
        ${effect && effect.kind === 'always' ? html`<${Tag} kind="soft">${r.id !== FOOTWEAR_RUNE ? 'immer aktiv'
          : boots ? 'aktiv: Boots im Build' : 'ohne Boots inaktiv'}<//>` : null}
      </div>`;
    })}
    ${shards.map((id, i) => html`<div class="rune-effect" key=${`s${i}`}>
      <${ShardIcon} data=${data} id=${id} size=${24} />
      <div class="rune-effect-text"><strong>${data.shardById.get(id) || id}</strong>
        <small class="muted">${data.runeEffectById.get(id)?.summary || ''}</small></div>
    </div>`)}
  </div><//>`;
}

function TreePicker({ data, value, onPick, exclude }) {
  return html`<div class="tree-picker" role="radiogroup">
    ${data.runeTrees.map((t) => html`<button type="button" key=${t.id} role="radio" aria-checked=${value === t.id}
      class=${`tree-btn ${value === t.id ? 'selected' : ''}`} disabled=${t.id === exclude} onClick=${() => onPick(t.id)}>
      <${Img} src=${t.icon} size=${30} /><span>${t.name}</span>
    </button>`)}
  </div>`;
}

/**
 * Eine Reihe Runen zum Anklicken (Runenseite, Nachschlagen und Build eines Matches im Summoner-Tab).
 *
 * @param sizes Bildgröße [Keystone, übrige Reihen]
 * @param keystoneLabel Beschriftung der Keystone-Reihe
 * @param compact nur Symbole (Name im Tooltip), ohne Reihenbeschriftung
 */
export function RuneRow({ row, slot, selected, onPick, sizes = PAGE_SIZES, keystoneLabel = rowLabel(0), compact = false }) {
  return html`<div class="rune-row">
    ${compact ? null : html`<span class="rune-row-label">${slot === 0 ? keystoneLabel : rowLabel(slot)}</span>`}
    <div class=${`rune-row-items ${slot === 0 ? 'keystones' : ''}`}>
      ${row.map((r) => html`<button type="button" key=${r.id} data-tip=${compact ? r.name : r.short}
        aria-label=${compact ? r.name : undefined} aria-pressed=${compact ? selected(r) : undefined}
        class=${`rune-btn ${slot === 0 ? 'keystone' : ''} ${selected(r) ? 'selected' : ''}`} onClick=${() => onPick(r)}>
        <${Img} src=${r.icon} size=${sizes[slot === 0 ? 0 : 1]} />${compact ? null : html`<span>${r.name}</span>`}
      </button>`)}
    </div>
  </div>`;
}

/** Stand des automatischen Abgleichs beim ersten Start nach einem Patchwechsel; Details nur mit „Show Advanced Tooltips“. */
function RuneEffectStatus({ info }) {
  const advancedTips = useAdvancedTips();
  const tip = [...info.changes, ...info.review, ...info.notes].join('\n');
  return html`<p class="muted small" data-tip=${advancedTips && tip ? tip : undefined}>
    Runenwerte für Patch ${info.patch ? gamePatch(info.patch) : '–'} abgeglichen${info.checkedAt ? ` (${info.checkedAt})` : ''}${info.changes.length ? ` · ${info.changes.length} automatisch aktualisiert` : ''}${info.review.length ? ` · ${info.review.length} nicht auswertbar` : ''}
  </p>`;
}

/** Name, Beschreibung und was der Simulator von der Rune einrechnet (Runenseite und Nachschlagen). */
function RuneDetail({ data, rune }) {
  if (!rune) {
    return html`<p class="muted">Rune anklicken, um Details zu sehen.</p>`;
  }
  const effect = data.runeEffectById.get(rune.id);
  return html`<div class="rune-detail">
      <${Img} src=${rune.icon} size=${64} />
      <div>
        <h2>${rune.name}</h2>
        <p class="hero-sub">${data.treeById.get(rune.treeId)?.name} · ${rowLabel(rune.slot)}</p>
        <p class="muted small">ID ${rune.id} · ${rune.key}</p>
      </div>
    </div>
    ${rune.text ? html`<p class="prose">${rune.text}</p>` : html`<p class="muted">Keine Beschreibung vorhanden</p>`}
    <p class="muted small">Simulator: ${effect ? effect.summary : 'keine dauerhaften Werte'}</p>`;
}

// ------------------------------------------------------------------ Nachschlagen

/** Fenster zum Nachschlagen: Baum mit gewählter Rune und die Shards. `id` = Runen-ID, sonst der erste Baum. */
export function RuneReference({ data, id }) {
  const start = data.runeById.get(Number(id)) || null;
  const [treeId, setTreeId] = useState(start ? start.treeId : data.runeTrees[0]?.id);
  const [rune, setRune] = useState(start);
  const tree = data.treeById.get(treeId);
  if (!tree) {
    return html`<p class="muted">Keine Runen geladen.</p>`;
  }
  return html`<${TreePicker} data=${data} value=${treeId} onPick=${(next) => { setTreeId(next); setRune(null); }} />
    <div class="rune-split">
      <div class="rune-tree">
        ${tree.slots.map((row, slot) => html`<${RuneRow} key=${slot} row=${row} slot=${slot} keystoneLabel="Keystones"
          selected=${(r) => Boolean(rune) && r.id === rune.id} onPick=${setRune} />`)}
      </div>
      <${Card} title="Rune-Detail"><${RuneDetail} data=${data} rune=${rune} /><//>
    </div>
    <${Card} title="Rune-Shards">
      <${DataGrid} head=${['ID', 'Shard', 'Wert']} rows=${data.shards.map((s) => [html`<span class="muted">${s.id}</span>`,
        html`<span class="shard-name"><${ShardIcon} data=${data} id=${s.id} size=${18} />${s.name}</span>`,
        data.runeEffectById.has(s.id) ? data.runeEffectById.get(s.id).summary : html`<span class="muted">nicht mehr wählbar</span>`])} />
    <//>`;
}
