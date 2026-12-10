// Ansicht "Items": Liste mit Filtern, Build-Rechner und Detail mit Werten und Baupfad.
import { html, useMemo, useEffect, useState, useCallback } from '/vendor/htm-preact.js';
import {
  useStore, useViewState, useFetch, select, go, normalize, number, sortRows, store,
  api, useChampionRole,
  ROLES, nextSort,
  useAdvancedTips,
  roleLabel, 
} from './core.js';
import {
  Img, Card, Button, Select, SearchInput, Switch, Tag, DataGrid, VirtualTable, MasterDetail, Empty, Icon, RuneIcons, ShardIcons,
  PickerDialog,
} from './ui.js';
import { addToBuild, removeFromBuild, moveInBuild, MAX_BUILD, runePageRunes, useBuildItems, canAddToBuild, setBuildMode, isBoots, isJunglePet, isSupportItem, supportLocked, upgradedBootsLocked, JACK_RUNE, jackText, modeForRole, roleForMode, useBuildTotals, useBuildChampion } from './build.js';
import { goldValueOf } from './items-gold.js';

const DEFAULTS = { q: '', tag: '', stat: '', completed: false, sort: { key: 'name', dir: 1 } };

// Data-Dragon-Tags, die nur einen Wert beschreiben: Sie stehen in der Spalte „Stats“, nicht unter den Kategorien.
const STAT_TAGS = new Set([
  'Health', 'HealthRegen', 'Mana', 'ManaRegen', 'Armor', 'SpellBlock', 'MagicResist', 'Damage', 'SpellDamage',
  'AttackSpeed', 'CriticalStrike', 'LifeSteal', 'SpellVamp', 'AbilityHaste', 'CooldownReduction', 'ArmorPenetration',
  'MagicPenetration', 'NonbootsMovement', 'Tenacity',
]);
// Korrekturen an den Data-Dragon-Kategorien (nur Anzeige, Suche und Filter): falsch zugeordnete Tags entfernen,
// „Jungle“ nur für die Jungle-Pets, „Stealth“ entfällt (Vision reicht), lesbare Namen. „GoldPer“ wird zu „Support“,
// aber nur für die Support-Items selbst (isSupportItem): Data Dragon vergibt den Tag auch an Stormsurge und Your Cut.
const CATEGORY_LABELS = { OnHit: 'On-Hit', GoldPer: 'Support' };
const WRONG_TAGS = { 2031: ['Active'], 6697: ['Active'], 6699: ['Active'] }; // Refillable Potion, Hubris, Voltaic Cyclosword
const categoriesOf = (item) => {
  const categories = item.tags.filter((t) => !STAT_TAGS.has(t) && t !== 'Stealth'
    && !(WRONG_TAGS[item.id] || []).includes(t)
    && !(t === 'GoldPer' && !isSupportItem(item))
    && !(t === 'Jungle' && !isJunglePet(item))
    && !(t === 'Active' && item.tags.includes('Trinket')))
    .map((t) => CATEGORY_LABELS[t] || t);
  // Support-Items ohne den Tag (falls Data Dragon ihn einmal weglässt) bekommen die Kategorie trotzdem.
  return isSupportItem(item) && !categories.includes('Support') ? [...categories, 'Support'] : categories;
};

// Stat-Namen in der Data-Dragon-Sprache (Bootstrap `statNames`, Schlüssel = StatType); Kurzname für die Tabelle.
const statName = (names, s) => (names && names[s.key]) || { label: s.label, short: s.label };

function columnsFor(stat, names, advancedTips) {
  return [
    {
      key: 'name', title: 'Item', width: '190px', value: (r) => r.item.name,
      render: (r) => html`<div class="cell-hero"><${Img} src=${r.item.icon} size=${32} /><div><strong>${r.item.name}</strong></div></div>`,
    },
    { key: 'gold', title: 'Gold', width: '64px', align: 'right', firstDir: -1, value: (r) => r.item.gold.total, render: (r) => html`<span class="gold">${r.item.gold.total}</span>` },
    {
      key: 'goldValue', title: 'Goldwert', width: '76px', align: 'right', firstDir: -1,
      value: (r) => r.value.passiveTotal ?? (r.value.total || null),
      render: (r) => (r.value.total ? html`<span class="gold">${goldText(r.value.passiveTotal ?? r.value.total)}</span>` : null),
    },
    {
      key: 'efficiency', title: 'Effizienz', width: '76px', align: 'right', firstDir: -1,
      tip: advancedTips ? 'Goldwert der bewertbaren Stats ÷ Preis, mit immer aktiven Passiven (nur dieses Item im Besitz)' : undefined,
      value: (r) => r.value.passiveEfficiency ?? r.value.efficiency,
      render: (r) => {
        const eff = r.value.passiveEfficiency ?? r.value.efficiency;
        return eff === null ? null : html`<span class=${eff >= 1 ? 'good' : 'bad'}>${percentText(eff)}</span>`;
      },
    },
    {
      key: 'stats', title: 'Stats', width: 'minmax(300px, 1fr)', firstDir: -1,
      // Tooltips nur bei „Show Advanced Tooltips“ (Nutzerwunsch).
      tip: !advancedTips ? undefined
        : stat ? 'Sortiert nach dem gewählten Stat' : 'Sortiert nach Anzahl der Stats; mit Stat-Filter nach dessen Wert',
      value: (r) => (stat ? (r.item.stats.find((s) => s.key === stat) || {}).amount : r.item.stats.length || null),
      render: (r) => html`<span class="ellipsis item-stats"
        data-tip=${advancedTips && r.item.stats.length ? r.item.stats.map((s) => `${s.value} ${statName(names, s).label}`).join(' · ') : undefined}>
        ${r.item.stats.map((s, i) => html`${i ? ' · ' : ''}<span class=${s.key === stat ? 'hit' : ''}>${s.value} ${statName(names, s).short}</span>`)}
      </span>`,
    },
  ];
}

/** Sortierung nach Kategorie ohne eigene Spalte (Knopf neben der Kategorie-Auswahl). */
const CATEGORY_SORT = { key: 'tags', value: (r) => r.categories.join(', ') || null };

export function ItemsView({ id }) {
  const data = useStore((s) => s.data);
  const [view, setView] = useViewState('items', DEFAULTS);
  const itemId = id === null ? null : Number(id);

  const rows = useMemo(() => data.items.filter((item) => item.rift)
    .map((item) => ({ item, categories: categoriesOf(item), value: goldValueOf(data, item) })), [data]);
  const tags = useMemo(() => [...new Set(rows.flatMap((r) => r.categories))].sort(), [rows]);
  // Nur Stats, die Rift-Items wirklich haben; gleiche Namen (flach/prozentual) bekommen ein „(%)“.
  const stats = useMemo(() => {
    const byKey = new Map();
    rows.forEach((r) => r.item.stats.forEach((s) => byKey.set(s.key, s)));
    const labels = [...byKey.values()].map((s) => statName(data.statNames, s).label);
    return [...byKey.values()]
      .map((s) => {
        const label = statName(data.statNames, s).label;
        return { value: s.key, label: s.percent && labels.filter((l) => l === label).length > 1 ? `${label} (%)` : label };
      })
      .sort((a, b) => a.label.localeCompare(b.label));
  }, [rows]);
  // Gespeicherte Filter, die es nicht mehr gibt (z. B. ein alter Stat-Tag als Kategorie), wirken nicht.
  const tag = tags.includes(view.tag) ? view.tag : '';
  const stat = stats.some((s) => s.value === view.stat) ? view.stat : '';
  const advancedTips = useAdvancedTips();
  const columns = useMemo(() => columnsFor(stat, data.statNames, advancedTips), [stat, data, advancedTips]);

  const matches = (r, v) => {
    const q = normalize(v.q);
    return (!q || r.item.name.toLowerCase().includes(q) || String(r.item.id) === q
        || r.categories.some((c) => c.toLowerCase().replace('-', '').startsWith(q.replace('-', ''))))
      && (!v.tag || r.categories.includes(v.tag)) && (!v.stat || r.item.stats.some((s) => s.key === v.stat))
      && (!v.completed || (r.item.completed && !isBoots(r.item) && !isSupportItem(r.item) && !isJunglePet(r.item)));
  };
  const filters = { ...view, tag, stat };
  const visible = useMemo(() => sortRows(rows.filter((r) => matches(r, filters)), [...columns, CATEGORY_SORT], view.sort),
    [rows, columns, view.q, tag, stat, view.completed, view.sort]);

  // Leere Liste: zeigen, welche Zusatzfilter Treffer der Suche/Kategorie ausblenden.
  const hiddenBy = useMemo(() => {
    if (visible.length || (!stat && !view.completed)) {
      return null;
    }
    const base = rows.filter((r) => matches(r, { ...filters, stat: '', completed: false }));
    return base.length ? { count: base.length, names: [stat && 'Stat-Filter', view.completed && '„Nur fertige Items“'].filter(Boolean) } : null;
  }, [visible, rows, view.q, tag, stat, view.completed]);
  const empty = hiddenBy
    ? html`<span>Keine Items gefunden: ${hiddenBy.names.join(' und ')} blendet ${hiddenBy.count} ${hiddenBy.count === 1 ? 'Item' : 'Items'} aus.
        <${Button} kind="ghost" onClick=${() => setView({ stat: '', completed: false })}>Zusatzfilter zurücksetzen<//></span>`
    : 'Keine Items gefunden';

  // Sprung aus einer anderen Ansicht: Filter zurücksetzen, damit das Item in der Liste sichtbar ist.
  useEffect(() => {
    const target = rows.find((r) => r.item.id === itemId);
    if (target && !matches(target, filters)) {
      setView({ q: '', tag: '', stat: '', completed: false });
    }
  }, [itemId]);

  const item = itemId !== null ? data.itemById.get(itemId) : null;

  // Ziehen im Build-Rechner: from = Platz des gezogenen Items oder 'list' (aus Liste oder „Baut aus“, dazu id), over = Ziel
  // (Platznummer, 'boots' oder 'table'). Ablegen auf der Liste entfernt nur Items aus dem Build.
  const [drag, setDrag] = useState(null);
  const fromBuild = Boolean(drag) && drag.from !== 'list';
  // Zeilen der Liste und Icons in „Baut aus“ lassen sich in den Build ziehen; passt das Item nicht, startet kein Ziehen.
  // Kostet kaum etwas: nur die sichtbaren Zeilen sind im DOM, geprüft wird erst beim Start des Ziehens.
  const itemDragProps = useCallback((dragged) => ({
    draggable: 'true',
    onDragStart: (e) => {
      if (!canAddToBuild(store.get(), dragged)) {
        e.preventDefault();
        return;
      }
      e.dataTransfer.effectAllowed = 'copy';
      e.dataTransfer.setData('text/plain', String(dragged.id));
      setDrag({ from: 'list', id: dragged.id, over: null });
    },
    onDragEnd: () => setDrag(null),
  }), []); // hängt nur an setDrag (stabil): bleibt gleich, damit das Detail nicht neu rendert
  const listDragProps = (r) => itemDragProps(r.item);
  const overTable = (e) => {
    if (fromBuild) {
      e.preventDefault();
      e.dataTransfer.dropEffect = 'move';
      if (drag.over !== 'table') {
        setDrag({ ...drag, over: 'table' });
      }
    }
  };
  const leaveTable = (e) => {
    if (drag && drag.over === 'table' && !e.currentTarget.contains(e.relatedTarget)) {
      setDrag({ ...drag, over: null });
    }
  };
  const dropOnTable = (e) => {
    if (fromBuild) {
      e.preventDefault();
      removeFromBuild(drag.from);
      setDrag(null);
    }
  };
  // Gleiche Elemente wie beim letzten Rendern: Preact überspringt Build-Rechner und Detail beim Tippen in die Suche
  // oder bei Filteränderungen. Eigene Store-Abos rendern sie weiter selbst neu.
  const buildPanel = useMemo(() => html`<${BuildPanel} data=${data} selected=${itemId} drag=${drag} setDrag=${setDrag} />`,
    [data, itemId, drag]);
  const detail = useMemo(() => (item
    ? html`<${ItemDetail} key=${item.id} item=${item} data=${data} dragProps=${itemDragProps} />`
    : html`<${Empty} title="Item auswählen">Wähle links ein Item für Werte, Beschreibung und Baupfad.<//>`), [item, data]);

  const master = html`<div class="pane">
    <div class="toolbar">
      <${SearchInput} value=${view.q} onInput=${(q) => setView({ q })} placeholder="Item suchen …" />
      <${Select} label="Kategorie" value=${tag} onChange=${(value) => setView({ tag: value })}
        options=${[{ value: '', label: 'Alle Kategorien' }, ...tags.map((t) => ({ value: t, label: t }))]} />
      <${Select} label="Stat" value=${stat} onChange=${(value) => setView({ stat: value })}
        options=${[{ value: '', label: 'Alle Stats' }, ...stats]} />
    </div>
    <div class="count-line">
      <span>${visible.length} Items</span>
      <div class="switches">
        <${Button} kind="ghost" icon=${view.sort.key !== 'tags' ? 'sort' : view.sort.dir === -1 ? 'down' : 'up'} title="Nach Kategorie sortieren"
          tip=${advancedTips ? 'Nach Kategorie sortieren (erneut klicken kehrt die Richtung um, beim dritten Klick wieder nach Name)' : undefined}
          onClick=${() => setView({ sort: nextSort(view.sort, 'tags', 1, DEFAULTS.sort) })}>Kategorie<//>
        <${Switch} checked=${view.completed} onChange=${(completed) => setView({ completed })}>Nur fertige Items<//>
      </div>
    </div>
    <div class=${`build-drop-zone ${fromBuild ? 'armed' : ''} ${fromBuild && drag.over === 'table' ? 'over' : ''}`}
      onDragOver=${overTable} onDragLeave=${leaveTable} onDrop=${dropOnTable}>
      <${VirtualTable} rows=${visible} columns=${columns} rowKey=${(r) => r.item.id} selected=${itemId}
        onSelect=${(r) => select('items', r.item.id)} sort=${view.sort} onSort=${(sort) => setView({ sort })}
        rowHeight=${44} empty=${empty} rowProps=${listDragProps} />
      ${fromBuild ? html`<div class="build-drop-hint"><${Icon} name="trash" size=${16} /> Hier ablegen, um aus dem Build zu entfernen</div>` : null}
    </div>
    ${buildPanel}
  </div>`;

  return html`<${MasterDetail} name="items" detailKey=${id} initial=${0.5} master=${master}
    detail=${detail} />`;
}

// Was die Rolle im Build-Rechner ändert (früher Schalter im Menü „Rollen-Modus“), nur bei „Show Advanced Tooltips“.
const ROLE_TIP = [
  'Die Rolle steuert den Build-Rechner:',
  'Jungle: erlaubt ein Jungle-Pet im Build (kommt nicht von selbst hinein); bei anderer Rolle wird es entfernt',
  'Mid: Boots aufgewertet; aufgewertete Boots gibt es nur hier',
  'ADC: 6 normale Items, Boots auf einem festen 7. Platz',
  'Support: World Atlas und Runic Compass werden zu Bounty of Worlds; ohne Champion schaltet ein Support-Item Support ein',
  'Top: nichts davon',
].join('\n');

/**
 * Auswahl des Build-Champions und seiner Rolle (die Rolle wendet {@link BuildRoleSync} an). Ohne Champion setzt das
 * Rollenfeld den Modus direkt; es zeigt den aktuellen Modus (Top und keine Rolle sind derselbe Zustand).
 */
function BuildChampion({ data }) {
  const champion = useBuildChampion(data);
  const championKey = champion ? String(champion.key) : '';
  const roleState = useChampionRole(champion ? champion.key : null);
  const auto = useStore((s) => s.buildAuto);
  const mode = useStore((s) => s.buildMode);
  const advancedTips = useAdvancedTips();
  const champions = useMemo(() => [...data.champions].sort((a, b) => a.name.localeCompare(b.name)), [data]);

  const autoLabel = roleState.chosen ? 'Auto'
    : `Auto (${roleState.role ? roleLabel(roleState.role) : !auto.known ? '…' : auto.role ? roleLabel(auto.role) : 'unbekannt'})`;
  // „Kein Champion“ wirkt wie „Champion entfernen“: alle Rollen-Schalter aus.
  const chooseChampion = (value) => {
    store.set({ buildChampion: value || null });
    if (!value) {
      setBuildMode('');
    }
  };
  return html`<div class="build-champion">
    ${champion ? html`<button type="button" class="icon-link" onClick=${() => go('champions', champion.id)}>
        <${Img} src=${champion.icon} size=${28} /></button>`
      : html`<span class="build-champion-empty"><${Icon} name="user" size=${14} /></span>`}
    <${Select} label="Champion für den Build" value=${championKey} cls="build-champion-select"
      onChange=${chooseChampion}
      options=${[{ value: '', label: 'Kein Champion' }, ...champions.map((c) => ({ value: String(c.key), label: c.name }))]} />
    ${champion ? html`<${Select} label=${`Rolle von ${champion.name}`} value=${roleState.chosen} onChange=${roleState.setRole}
        tip=${advancedTips ? ROLE_TIP : undefined} options=${[{ value: '', label: autoLabel }, ...ROLES]} />`
      : html`<${Select} label="Rolle für den Build" value=${roleForMode(mode)} onChange=${(role) => setBuildMode(modeForRole(role))}
        tip=${advancedTips ? ROLE_TIP : undefined}
        options=${[{ value: '', label: 'Top' }, ...ROLES.filter((r) => modeForRole(r.value))]} />`}
  </div>`;
}

function BuildPanel({ data, selected, drag, setDrag }) {
  const build = useStore((s) => s.build);
  const mode = useStore((s) => s.buildMode);
  const adc = mode === 'adc';
  const boots = useStore((s) => s.buildBoots);
  const championSet = useStore((s) => Boolean(s.buildChampion));
  const all = useBuildItems();
  const runePage = useStore((s) => s.runePage);
  const advancedTips = useAdvancedTips();
  const runes = runePageRunes(runePage);
  const totals = useBuildTotals(all);
  const slots = Array.from({ length: MAX_BUILD }, (_, i) => build[i]);
  const [picker, setPicker] = useState(null); // Item-Auswahl über einen leeren Platz: { query }

  // Leere Plätze stehen immer hinten: Ablegen dort schiebt das Item ans Ende.
  // Der Boots-Platz tauscht nicht mit normalen Plätzen; von dort geht es nur auf die Liste (entfernen).
  // Aus der Liste gezogene Items nimmt jeder Platz an; wohin sie kommen (Boots-Platz, Modus), entscheidet addToBuild.
  const fromList = Boolean(drag) && drag.from === 'list';
  const target = (index) => (index === 'boots' ? 'boots' : Math.min(index, fromList ? build.length : build.length - 1));
  const accepts = (index) => Boolean(drag) && (fromList || (drag.from !== 'boots' && index !== 'boots'));
  const dropFromList = (id, index) => {
    const before = store.get().build.length;
    addToBuild(id);
    const after = store.get().build;
    if (index !== 'boots' && after.length === before + 1 && index < after.length - 1) {
      moveInBuild(after.length - 1, index);
    }
  };
  const dragProps = (index) => ({
    onDragOver: (e) => {
      if (accepts(index)) {
        e.preventDefault();
        e.stopPropagation();
        e.dataTransfer.dropEffect = fromList ? 'copy' : 'move';
        if (drag.over !== target(index)) {
          setDrag({ ...drag, over: target(index) });
        }
      }
    },
    onDrop: (e) => {
      if (accepts(index)) {
        e.preventDefault();
        e.stopPropagation();
        if (fromList) {
          dropFromList(drag.id, target(index));
        } else {
          moveInBuild(drag.from, target(index));
        }
        setDrag(null);
      }
    },
  });
  const slotClass = (index, filled) => ['build-slot', filled ? 'filled' : '', index === 'boots' ? 'boots' : '',
    filled && (index === 'boots' ? boots : build[index]) === selected ? 'selected' : '',
    drag && drag.from === index ? 'dragging' : '',
    drag && drag.over === index && drag.from !== index ? 'drop-target' : ''].join(' ');
  // Zwischen den Plätzen: keine Ablage möglich, Markierung entfernen.
  const clearOver = () => {
    if (drag && drag.over !== null) {
      setDrag({ ...drag, over: null });
    }
  };
  const filledSlot = (item, index, extraProps) => html`<button key=${index} type="button" class=${slotClass(index, true)} draggable="true"
    onClick=${() => select('items', item.id)}
    onDragStart=${(e) => {
      e.dataTransfer.effectAllowed = 'move';
      e.dataTransfer.setData('text/plain', String(item.id));
      setDrag({ from: index, over: null });
    }}
    onDragEnd=${() => setDrag(null)} ...${extraProps}>
    <${Img} src=${item.icon} size=${40} tip=${`${item.name} (${item.gold.total} Gold)${advancedTips ? ' – Klick zeigt Details, Ziehen ordnet um, auf die Liste ziehen entfernt' : ''}`} />
  </button>`;
  const bootsItem = adc && boots !== null ? data.itemById.get(boots) : null;
  return html`<section class="build-panel" onDragOver=${clearOver}>
    <header class="card-head">
      <h3>Build-Rechner</h3>
      <div class="card-aside">
        ${all.length ? html`<strong class="gold">${number(totals ? totals.gold : 0)} Gold</strong>` : null}
        <${Button} icon="x" kind="ghost" disabled=${!championSet} onClick=${() => { store.set({ buildChampion: null }); setBuildMode(''); }}>Champion entfernen<//>
        <${Button} icon="trash" kind="ghost" disabled=${!all.length} onClick=${() => { store.set({ build: [], buildBoots: null }); setBuildMode(''); }}>Leeren<//>
      </div>
    </header>
    <${BuildChampion} data=${data} />
    <div class="build-slots">
      ${slots.map((id, index) => {
        const item = id === undefined ? null : data.itemById.get(id);
        return item ? filledSlot(item, index, dragProps(index))
          : html`<button key=${index} type="button" class=${slotClass(index, false)} aria-label="Item hinzufügen"
              onClick=${() => setPicker({ query: '' })} ...${dragProps(index)}><${Icon} name="plus" size=${14} /></button>`;
      })}
      ${adc ? html`<span class="build-slot-sep" aria-hidden="true"></span>
        ${bootsItem ? filledSlot(bootsItem, 'boots', {})
          : html`<button key="boots" type="button" class=${slotClass('boots', false)} aria-label="Boots-Platz"
              onClick=${() => setPicker({ query: 'boots' })} ...${dragProps('boots')}>Boots</button>`}` : null}
    </div>
    ${picker ? html`<${ItemPicker} data=${data} query=${picker.query} onClose=${() => setPicker(null)} />` : null}
    ${all.length === 0 ? html`<p class="muted small">Leer – Items über „+“, per Ziehen aus der Liste oder im Detail über „Zum Build hinzufügen“ ergänzen.${adc ? ' Als ADC kommen Boots auf den eigenen 7. Platz.' : ''}</p>` : null}
    ${runes.includes(JACK_RUNE) ? html`<p class="build-jack small"><${Img} src=${(data.runeById.get(JACK_RUNE) || {}).icon} size=${20} />
      Jack of All Trades: <strong>${jackText(all.length ? totals : null)}</strong></p>` : null}
    <div class="build-runes">
      ${runes.length ? html`<${RuneIcons} data=${data} ids=${runes} size=${26} />` : html`<span class="muted small">Keine Runenseite</span>`}
      <${ShardIcons} data=${data} ids=${runePage.shards} />
      <${Button} kind="ghost" onClick=${() => go('runes', 'page')}>${runes.length ? 'Runen bearbeiten' : 'Runen wählen'}<//>
    </div>
    ${all.length && totals ? html`<div class="stat-chips">${totals.stats.map((s) => html`<span class="stat-chip" key=${s.label}><strong>${s.value}</strong> ${s.label}</span>`)}</div>
      ${totals.unparsed.length ? html`<details class="unparsed"><summary>Nicht verrechnet (${totals.unparsed.length})</summary>${totals.unparsed.map((u, i) => html`<p class="muted small" key=${i}>• ${u}</p>`)}</details>` : null}` : null}
  </section>`;
}

/**
 * Item-Auswahl für den Build (wie die Champion-Auswahl im Draft): Suche nach Name oder Kategorie, Enter nimmt das
 * erste passende Item. Trinkets und Verbrauchsgegenstände fehlen, Items, die gerade nicht passen, sind ausgegraut.
 */
function ItemPicker({ data, query: initial, onClose }) {
  const [query, setQuery] = useState(initial || '');
  // Nur was canAddToBuild liest: Andere Store-Änderungen (z. B. `busy` je Anfrage) rendern das Raster nicht neu.
  const buildKey = useStore((s) => `${s.build.join(',')}|${s.buildMode}|${s.buildBoots}|${s.buildChampion}|${s.buildRole}`);
  const items = useMemo(() => data.items
    .filter((i) => i.rift && !i.tags.includes('Trinket') && !i.tags.includes('Consumable'))
    .map((item) => ({ item, categories: categoriesOf(item).map((c) => c.toLowerCase().replace('-', '')) }))
    .sort((a, b) => a.item.name.localeCompare(b.item.name, 'de')), [data]);
  const matches = useMemo(() => {
    const q = normalize(query);
    return items.filter((r) => !q || r.item.name.toLowerCase().includes(q)
      || r.categories.some((c) => c.startsWith(q.replace('-', ''))));
  }, [query, items]);
  // Items, die gerade in den Build passen (Stand aus dem Store, neu bei geändertem Build oder Spieldaten).
  const allowed = useMemo(() => {
    const state = store.get();
    return new Set(matches.filter((r) => canAddToBuild(state, r.item)).map((r) => r.item.id));
  }, [buildKey, data, matches]);
  const choose = (item) => {
    addToBuild(item.id);
    onClose();
  };
  const chooseFirst = () => {
    const first = matches.find((r) => allowed.has(r.item.id));
    if (first) {
      choose(first.item);
    }
  };
  return html`<${PickerDialog} title="Item hinzufügen" query=${query} onQuery=${setQuery} onEnter=${chooseFirst} onClose=${onClose}
    placeholder="Item oder Kategorie suchen, Enter wählt das erste">
    ${matches.map(({ item }) => html`<button type="button" key=${item.id} disabled=${!allowed.has(item.id)}
      onClick=${() => choose(item)} data-tip=${`${item.name} (${item.gold.total} Gold)`}>
      <${Img} src=${item.icon} size=${40} /><span>${item.name}</span>
    </button>`)}
  <//>`;
}

const goldText = (value) => number(Math.round(value));
const formatAmount = (value) => `+${value.toLocaleString('de-DE', { maximumFractionDigits: 1 })}`;
const percentText = (ratio, digits = 1) => `${(ratio * 100).toLocaleString('de-DE', { minimumFractionDigits: digits, maximumFractionDigits: digits })} %`;

/**
 * Baupfad als Baum wie im Spiel: das Item oben, seine Komponenten nebeneinander darunter, verbunden durch Linien.
 * Unter jedem Icon der Gesamtpreis. Komponenten öffnen sich per Klick und zeigen im Tooltip „Name (Stats in Kurzform)“
 * (Preis und Kombinationskosten nur bei „Show Advanced Tooltips“); das betrachtete Item selbst hat keinen Tooltip.
 * Alle Icons lassen sich in den Build-Rechner ziehen (`dragProps` aus {@link ItemsView}).
 */
function RecipeNode({ item, data, root, dragProps, depth = 0 }) {
  const advancedTips = useAdvancedTips();
  const children = depth < 4 ? item.from.map((id) => data.itemById.get(id)).filter((i) => i && (!item.rift || i.rift)) : [];
  const details = ` – ${goldText(item.gold.total)} Gold${children.length ? ` (Kombination ${goldText(item.gold.base)})` : ''}`;
  const stats = item.stats.map((s) => `${s.value} ${statName(data.statNames, s).short}`).join(', ');
  const tip = root ? undefined : `${item.name}${stats ? ` (${stats})` : ''}${advancedTips ? details : ''}`;
  const icon = html`<${Img} src=${item.icon} size=${34} />`;
  const node = html`<li>
    <div class=${`recipe-item ${root ? 'root' : ''}`} data-tip=${tip}>
      ${root ? html`<span ...${dragProps(item)}>${icon}</span>`
        : html`<button type="button" class="icon-link" aria-label=${item.name} onClick=${() => go('items', item.id)} ...${dragProps(item)}>${icon}</button>`}
      <span class="gold">${goldText(item.gold.total)}</span>
    </div>
    ${children.length ? html`<ul>${children.map((c, i) => html`<${RecipeNode} key=${`${c.id}-${i}`} item=${c} data=${data} dragProps=${dragProps} depth=${depth + 1} />`)}</ul>` : null}
  </li>`;
  return root ? html`<div class="recipe-tree"><ul>${node}</ul></div>` : node;
}

/** Block „Baut aus“: Baum, Goldwert der Stats und Goldeffizienz. */
function RecipeCard({ item, data, from, dragProps }) {
  // Herleitung des Goldwerts nur bei „Show Advanced Tooltips“ (Nutzerwunsch).
  const advancedTips = useAdvancedTips();
  const value = useMemo(() => goldValueOf(data, item), [data, item]);
  const rated = value.rows.filter((r) => r.gold !== null);
  const unrated = value.rows.filter((r) => r.gold === null);
  if (!from.length && !rated.length) {
    return null;
  }
  return html`<${Card} title=${from.length ? 'Baut aus' : 'Goldwert'}>
    ${from.length ? html`<${RecipeNode} item=${item} data=${data} root=${true} dragProps=${dragProps} />` : null}
    ${rated.length ? html`<div class=${from.length ? 'cost-analysis' : 'cost-analysis no-tree'}>
      ${from.length ? html`<h4>Goldwert</h4>` : null}
      <ul>
        ${rated.map((r) => html`<li key=${r.stat.key} data-tip=${advancedTips ? `${r.ref.gold.toLocaleString('de-DE', { maximumFractionDigits: 2 })} Gold je Einheit, abgeleitet aus ${r.ref.source}` : undefined}>
          ${r.stat.value} ${r.stat.label} = <span class="gold">${goldText(r.gold)}</span></li>`)}
        ${unrated.map((r) => html`<li key=${r.stat.key} class="muted">${r.stat.value} ${r.stat.label}: ohne Vergleichs-Komponente nicht bewertet</li>`)}
        <li class="cost-total"><strong>Goldwert gesamt</strong> = <span class="gold">${goldText(value.total)}</span></li>
      </ul>
      ${value.passives.length ? html`<h4>Goldwert der Passiven</h4>
        <ul>
          ${value.passives.map((p, i) => html`<li key=${i} class=${p.gold === null ? 'muted' : ''}>
            ${formatAmount(p.amount)} ${statName(data.statNames, { key: p.key, label: p.key }).label} (${p.name})
            ${p.gold === null ? ': ohne Vergleichs-Komponente nicht bewertet' : html` = <span class="gold">${goldText(p.gold)}</span>`}</li>`)}
          ${value.passiveTotal !== null ? html`<li class="cost-total"><strong>Goldwert inkl. Passiven</strong> = <span class="gold">${goldText(value.passiveTotal)}</span></li>` : null}
        </ul>` : null}
      <h4>Goldeffizienz</h4>
      <p><${Img} src=${item.icon} size=${20} /> Die Grundwerte von <strong>${item.name}</strong> sind
        <strong class=${value.efficiency >= 1 ? 'good' : 'bad'}>${percentText(value.efficiency, 2)}</strong>
        goldeffizient${unrated.length ? ' (ohne nicht bewertete Stats und Passiven)' : ' (ohne Passiven)'}.</p>
      ${value.passiveEfficiency !== null ? html`<p>Mit Passiven (nur dieses Item im Besitz):
        <strong class=${value.passiveEfficiency >= 1 ? 'good' : 'bad'}>${percentText(value.passiveEfficiency, 2)}.</strong></p>`
        : passiveText(item) ? html`<p class="muted">Passiven mit Bedingungen, Stacks oder Champion-Bezug sind nicht bewertbar.</p>` : null}
    </div>` : null}
  <//>`;
}

function ItemLinks({ ids, data }) {
  return html`<div class="chip-links">${ids.map((id) => {
    const item = data.itemById.get(id);
    return item ? html`<button type="button" class="chip-link" key=${id} data-tip=${`${item.gold.total} Gold`} onClick=${() => go('items', id)}><${Img} src=${item.icon} size=${26} /><span>${item.name}</span></button>` : null;
  })}</div>`;
}

/**
 * Beschreibung ohne die Stat-Zeilen am Anfang (z. B. „80 Attack Damage“), die schon in der Tabelle stehen; übrig
 * bleiben Passiven und Aktive. Leer, wenn nichts übrig ist.
 */
function passiveText(item) {
  const lines = item.description.split('\n');
  let start = 0;
  while (item.stats.length && start < lines.length && /^\s*[+-]?\d/.test(lines[start])) {
    start++;
  }
  return lines.slice(start).join('\n').trim();
}

// Data Dragon setzt für Abklingzeiten und berechnete Werte leere Platzhalter ein, z. B. „Lifeline (0s)“,
// „Item Health (0)“ oder „(5(0s))“. Sie werden entfernt; die Abklingzeit kommt aus dem Wiki.
const PLACEHOLDER = /\s*\([\d.]*\(?0s?\)?\)/g;

/**
 * Zerlegt die Beschreibung in Effekt-Blöcke: erste Zeile = Name (ohne Platzhalter; „ACTIVE“ mit dem Namen in der
 * nächsten Zeile wird zu „Aktiv: Name“), `tail` = Rest der Namenszeile hinter dem Platzhalter (z. B. „per target“).
 * Data Dragon klebt manche Blöcke an den vorigen Satz („…champions.Pledge (0s)“), die werden zuerst getrennt.
 */
function effectBlocks(text) {
  return text.replace(/([.!?])([A-Z][A-Za-z' ]{1,40} \([\d.]*\(?0s?\)?\))/g, '$1\n\n$2')
    .split(/\n\s*\n/).map((b) => b.trim()).filter(Boolean).map((block) => {
      const [first, ...rest] = block.split('\n');
      const m = first.match(/^(.*?)\s*\([\d.]*\(?0s?\)?\)\s*(.*)$/);
      let name = (m ? m[1] : first).trim();
      let label = '';
      if (/^active$/i.test(name) && rest.length) {
        label = 'Aktiv: ';
        name = rest.shift().trim();
      }
      return { name, label, tail: m ? m[2].trim() : '', body: rest.join('\n').replace(PLACEHOLDER, '') };
    });
}

/** Abklingzeit laut Wiki als Text, z. B. „1,5 s“, „198–99 s“, „30 s je Ziel“. */
function cooldownText(cooldown, tail) {
  const perTarget = /per target/i.test(`${cooldown} ${tail}`);
  const value = cooldown.replace(/\s*per target/i, '').replace(/\s+to\s+/, '–').replace(/\./g, ',');
  return `${value} s Abklingzeit${perTarget ? ' je Ziel' : ''}`;
}

/**
 * Passiven und Aktive aus der Data-Dragon-Beschreibung, je Block mit der Abklingzeit laut Wiki (erst Passiven, dann
 * Aktive; `/api/items/<id>/wiki`). Zuordnung über den Namen (auch als Anfang, z. B. „Colossal Consumption per
 * target“), sonst über die Reihenfolge, wenn die Anzahl übereinstimmt (andere Sprache). Ohne Wiki keine Zeiten.
 */
function PassiveBlocks({ item }) {
  const text = passiveText(item);
  const wiki = useFetch(text ? `/api/items/${item.id}/wiki` : null).data;
  if (!text) {
    return null;
  }
  const blocks = effectBlocks(text);
  const effects = wiki ? [...(wiki.passives || []), ...(wiki.actives || [])].filter((p) => p.name) : [];
  const cooldownOf = (block, index) => {
    const name = block.name.toLowerCase();
    const byName = effects.find((p) => p.name.toLowerCase() === name)
      || effects.find((p) => name.startsWith(p.name.toLowerCase()));
    const match = byName || (effects.length === blocks.length ? effects[index] : null);
    return match && match.cooldown ? match.cooldown : '';
  };
  return html`<div class="prose item-passive">${blocks.map((block, i) => {
    const cd = cooldownOf(block, i);
    return html`<p key=${i}><strong>${block.label}${block.name}</strong>${cd ? html` <span class="passive-cd">(${cooldownText(cd, block.tail)})</span>` : null}
      ${block.body ? html`<br />${block.body}` : null}</p>`;
  })}</div>`;
}

function ItemDetail({ item, data, dragProps }) {
  const canAdd = useStore((s) => canAddToBuild(s, item));
  const toBootsSlot = useStore((s) => s.buildMode === 'adc' && isBoots(item));
  const petLocked = useStore((s) => s.buildMode !== 'jungle' && isJunglePet(item));
  const notBuildable = item.tags.includes('Trinket') || item.tags.includes('Consumable');
  const inBuild = useStore((s) => item.completed && s.build.concat(s.buildBoots ?? []).includes(item.id));
  const supLocked = useStore((s) => isSupportItem(item) && supportLocked(s));
  const bootsLocked = useStore((s) => upgradedBootsLocked(s, item));
  const addLabel = notBuildable ? 'Nicht für den Build' : inBuild ? 'Schon im Build' : supLocked ? 'Nur als Support' : bootsLocked ? 'Nur mit „Mid“' : petLocked ? 'Nur mit „Jungle“' : toBootsSlot ? 'Auf den Boots-Platz' : 'Zum Build hinzufügen';
  // Bei SR-Items keine Modus-Varianten verlinken (Data Dragon listet sie mit im Baupfad).
  const linked = (ids) => (item.rift ? ids.filter((id) => (data.itemById.get(id) || {}).rift) : ids);
  const from = linked(item.from);
  const into = linked(item.into);
  return html`<div class="detail">
    <header class="plain-hero">
      <${Img} src=${item.icon} size=${72} cls="hero-icon" />
      <div class="hero-text">
        <h1>${item.name}</h1>
        <p class="hero-sub gold">${item.gold.total} Gold <span class="muted">(Kombination ${item.gold.base}, Verkauf ${item.gold.sell})</span></p>
        <div class="tags">${categoriesOf(item).map((t) => html`<${Tag} key=${t}>${t}<//>`)}<${Tag} kind="soft">ID ${item.id}<//></div>
      </div>
      <${Button} icon="plus" kind="primary" disabled=${!canAdd} onClick=${() => addToBuild(item.id)}>${addLabel}<//>
    </header>
    ${item.plaintext ? html`<p class="lore">${item.plaintext}</p>` : null}
    <${Card} title=${item.stats.length ? 'Werte und Beschreibung' : 'Beschreibung'}>
      ${item.stats.length ? html`<${DataGrid} cls="compact" rows=${item.stats.map((s) => [s.label, html`<strong>${s.value}</strong>`])} />` : null}
      <${PassiveBlocks} item=${item} />
    <//>
    <${RecipeCard} item=${item} data=${data} from=${from} dragProps=${dragProps} />
    ${into.length ? html`<${Card} title="Baut zu"><${ItemLinks} ids=${into} data=${data} /><//>` : null}
  </div>`;
}
