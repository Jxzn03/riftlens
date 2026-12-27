// Build-Bausteine für Simulator und Items-Tab: Item-Plätze, Runenfenster und der Build-Rechner unter der Item-Liste.
// Beide Stellen bearbeiten dasselbe: den aktiven eigenen Build des Simulators.
import { html, useMemo, useState } from '/vendor/htm-preact.js';
import { go, number, ROLES, useAdvancedTips, useFetch } from './core.js';
import { Icon, Img, Button, Modal, Select, Segmented, RuneIcons, ShardIcons } from './ui.js';
import { JACK_RUNE, MAX_BUILD, isBoots, jackText, runePageRunes, setupItems } from './build.js';
import { RunePageEditor } from './runes.js';
import {
  activeSetup, championPatch, changeRole, changeSetup, moveItem, removeItem, setSim, useSim, useStandardRole,
} from './sim-setup.js';

/** Item-ID auf dem Platz {@code index} (Zahl oder 'boots'). */
const slotItem = (setup, index) => (index === 'boots' ? setup.boots : setup.build[index]);

/**
 * Die Item-Plätze eines Setups. Ein Klick auf ein Item ruft `onOpen`, das × entfernt es, ein leerer Platz ruft `onAdd`
 * (`'boots'` für den Boots-Platz des ADC).
 *
 * @param dnd optional: `drag`/`setDrag` und `onDropItem(id, Platz)`, um auch aus der Item-Liste zu ziehen; ohne gilt das
 *            Umsortieren nur innerhalb der Plätze
 */
export function BuildSlots({ data, side, setup, selected = null, onOpen, onAdd, dnd: outer = null }) {
  const [own, setOwn] = useState(null);
  const dnd = outer || { drag: own, setDrag: setOwn };
  const drag = dnd.drag;
  const fromList = Boolean(drag) && drag.from === 'list';
  // Leere Plätze stehen immer hinten; der Boots-Platz tauscht nicht mit normalen Plätzen.
  const target = (index) => (index === 'boots' ? 'boots' : Math.min(index, fromList ? setup.build.length : setup.build.length - 1));
  const accepts = (index) => Boolean(drag) && (fromList || (drag.from !== 'boots' && index !== 'boots'));
  const dropProps = (index) => ({
    onDragOver: (e) => {
      if (accepts(index)) {
        e.preventDefault();
        e.stopPropagation();
        e.dataTransfer.dropEffect = fromList ? 'copy' : 'move';
        if (drag.over !== target(index)) {
          dnd.setDrag({ ...drag, over: target(index) });
        }
      }
    },
    onDrop: (e) => {
      if (accepts(index)) {
        e.preventDefault();
        e.stopPropagation();
        if (fromList) {
          dnd.onDropItem(drag.id, target(index));
        } else {
          moveItem(side, drag.from, target(index));
        }
        dnd.setDrag(null);
      }
    },
  });
  const classes = (index, id) => ['build-slot', id ? 'filled' : '', index === 'boots' ? 'boots' : '',
    id && id === selected ? 'selected' : '', drag && drag.from === index ? 'dragging' : '',
    drag && drag.over === index && drag.from !== index ? 'drop-target' : ''].join(' ');
  const slot = (index) => {
    const id = slotItem(setup, index);
    const item = id ? data.itemById.get(id) : null;
    const boots = index === 'boots';
    if (!item) {
      return html`<button type="button" key=${index} class=${classes(index, null)} aria-label=${boots ? 'Boots hinzufügen' : 'Item hinzufügen'}
        onClick=${() => onAdd(boots ? 'boots' : '')} ...${dropProps(index)}>${boots ? 'Boots' : html`<${Icon} name="plus" size=${14} />`}</button>`;
    }
    // Boots auf dem ersten Platz bleiben dort.
    const movable = index === 'boots' || setup.role === 'BOTTOM' || !isBoots(item);
    return html`<span class="build-slot-wrap" key=${index}>
      <button type="button" class=${classes(index, id)} aria-label=${`${item.name} ansehen`} data-tip=${`${item.name} (${item.gold.total} Gold)`}
        draggable=${movable} onClick=${() => onOpen(item, index)}
        onDragStart=${movable ? (e) => {
          e.dataTransfer.effectAllowed = 'move';
          e.dataTransfer.setData('text/plain', String(item.id));
          dnd.setDrag({ from: index, over: null });
        } : undefined}
        onDragEnd=${() => dnd.setDrag(null)} ...${dropProps(index)}><${Img} src=${item.icon} size=${36} /></button>
      <button type="button" class="build-slot-remove" aria-label=${`${item.name} entfernen`}
        onClick=${() => removeItem(side, index)}><${Icon} name="x" size=${10} /></button>
    </span>`;
  };
  return html`<div class="build-slots">${Array.from({ length: MAX_BUILD }, (_, i) => slot(i))}
    ${setup.role === 'BOTTOM' ? html`<span class="build-slot-sep" aria-hidden="true"></span>${slot('boots')}` : null}</div>`;
}

/** Runenseite eines Setups als Fenster. */
export function RuneDialog({ data, side, setup, title, jack, onClose }) {
  return html`<${Modal} title=${`Runenseite: ${title}`} cls="wide rune-modal" onClose=${onClose}
      footer=${html`<${Button} kind="primary" onClick=${onClose}>Fertig<//>`}>
    <${RunePageEditor} data=${data} page=${setup.runePage} items=${setupItems(setup)} jack=${jack}
      onChange=${(edit) => changeSetup(side, (s) => ({ runePage: { ...s.runePage, ...edit(s.runePage) }, autoRunes: false }))} />
  <//>`;
}

/**
 * Build-Rechner unter der Item-Liste.
 *
 * @param dnd wie bei {@link BuildSlots}
 * @param onAdd öffnet die Item-Auswahl (`''` oder `'boots'`)
 * @param runesOpen, setRunesOpen Zustand des Runenfensters
 */
export function BuildPanel({ data, selected, dnd, onAdd, onOpen, runesOpen, setRunesOpen }) {
  const sim = useSim();
  const setup = activeSetup(sim);
  useStandardRole('me', setup);
  const advancedTips = useAdvancedTips();
  const champions = useMemo(() => [...data.champions].sort((a, b) => a.name.localeCompare(b.name, 'de')), [data]);
  const champion = setup.champion ? data.championById.get(setup.champion) : null;
  const items = setupItems(setup);
  const runes = runePageRunes(setup.runePage);
  const totals = useFetch(items.length ? `/api/build?items=${items.join(',')}` : null, { keep: true }).data;
  const stats = items.length ? totals : null;
  const chooseChampion = (id) => changeSetup('me', (s) => (id === (s.champion || '') ? {} : championPatch(id || null)));

  return html`<section class="build-panel" onDragOver=${() => dnd.drag && dnd.drag.over !== null && dnd.setDrag({ ...dnd.drag, over: null })}>
    <header class="card-head">
      <h3>Build-Rechner</h3>
      <div class="card-aside">
        ${stats ? html`<strong class="gold">${number(stats.gold)} Gold</strong>` : null}
        <${Button} icon="arrow" kind="ghost" onClick=${() => go('simulator')}>Zum Simulator<//>
        <${Button} icon="trash" kind="ghost" disabled=${!items.length} onClick=${() => changeSetup('me', () => ({ build: [], boots: null, autoItems: false }))}>Leeren<//>
      </div>
    </header>
    <div class="build-champion">
      ${champion ? html`<button type="button" class="icon-link" aria-label=${`${champion.name} öffnen`} onClick=${() => go('champions', champion.id)}>
          <${Img} src=${champion.icon} size=${28} /></button>`
        : html`<span class="build-champion-empty"><${Icon} name="user" size=${14} /></span>`}
      <${Select} label="Champion für den Build" value=${setup.champion || ''} cls="build-champion-select" onChange=${chooseChampion}
        options=${[{ value: '', label: 'Kein Champion' }, ...champions.map((c) => ({ value: c.id, label: c.name }))]} />
      <${Select} label="Rolle für den Build" value=${setup.role || 'TOP'} onChange=${(role) => changeRole('me', role)} options=${ROLES} />
      ${champion ? html`<${Button} icon="x" kind="ghost" onClick=${() => chooseChampion('')}>Champion entfernen<//>` : null}
      ${sim.variants.length > 1 ? html`<${Segmented} label="Build-Variante" value=${sim.active} onChange=${(active) => setSim({ active })}
        options=${sim.variants.map((_, i) => ({ value: i, label: String(i + 1), tip: `Build ${i + 1}` }))} />` : null}
    </div>
    <${BuildSlots} data=${data} side="me" setup=${setup} selected=${selected} dnd=${dnd} onAdd=${onAdd} onOpen=${onOpen} />
    ${!items.length ? html`<p class="muted small">Leer – Items über „+“, per Ziehen aus der Liste oder im Detail über „In den Build“ ergänzen.${setup.role === 'BOTTOM' ? ' Als ADC kommen Boots auf den eigenen 7. Platz.' : ''}</p>`
      : advancedTips ? html`<p class="muted small">Klick zeigt Details, Ziehen ordnet um, auf die Liste ziehen oder × entfernt.</p>` : null}
    ${runes.includes(JACK_RUNE) ? html`<p class="build-jack small"><${Img} src=${data.runeById.get(JACK_RUNE)?.icon} size=${20} />
      Jack of All Trades: <strong>${jackText(stats)}</strong></p>` : null}
    <div class="build-runes">
      ${runes.length ? html`<${RuneIcons} data=${data} ids=${runes} size=${26} />` : html`<span class="muted small">Keine Runenseite</span>`}
      <${ShardIcons} data=${data} ids=${setup.runePage.shards} />
      <${Button} kind="ghost" onClick=${() => setRunesOpen(true)}>${runes.length ? 'Runen bearbeiten' : 'Runen wählen'}<//>
    </div>
    ${stats ? html`<div class="stat-chips">${stats.stats.map((s) => html`<span class="stat-chip" key=${s.label}><strong>${s.value}</strong> ${s.label}</span>`)}</div>
      ${stats.unparsed.length ? html`<details class="unparsed"><summary>Nicht verrechnet (${stats.unparsed.length})</summary>${stats.unparsed.map((u, i) => html`<p class="muted small" key=${i}>• ${u}</p>`)}</details>` : null}` : null}
    ${runesOpen ? html`<${RuneDialog} data=${data} side="me" setup=${setup} title=${champion ? champion.name : 'Ich'} jack=${jackText(stats)}
      onClose=${() => setRunesOpen(false)} />` : null}
  </section>`;
}
