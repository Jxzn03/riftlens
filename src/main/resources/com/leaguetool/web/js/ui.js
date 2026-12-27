// Wiederverwendbare Bausteine: Icons, Bilder, Karten, Regler, virtualisierte Tabelle, Geteilte Ansicht.
import { html, useState, useEffect, useLayoutEffect, useRef, Component } from '/vendor/htm-preact.js';
import { api, store, useStore, useWinRateClass, go, nextSort, sortRows, setPref, DEFAULT_TARGET } from './core.js';
import { toggleFavorite, shownRole } from './favorites.js';
import { reportError } from './errors.js';

// ------------------------------------------------------------------ Icons

const ICONS = {
  swords: 'M14.5 17.5 3 6V3h3l11.5 11.5M13 19l6-6M16 16l4 4M19 21l2-2M9.5 6.5 14 2h3v3l-4.5 4.5M5 14l-2 2 2 2M8 17l-3 3M3 21l1-1',
  box: 'M21 8 12 3 3 8v8l9 5 9-5zM3.3 8 12 13l8.7-5M12 22v-9',
  gem: 'M6 3h12l4 6-10 12L2 9zM2 9h20M12 21 8 9l3-6M12 21l4-12-3-6',
  wand: 'M15 4V2M15 16v-2M8 9h2M20 9h2M17.8 11.8 19 13M17.8 6.2 19 5M12.2 6.2 11 5M3 21l9-9M12 12l1.5-1.5',
  settings: 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19.4 15a1.7 1.7 0 0 0 .3 1.9l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-2.9 1.2V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-2.9-1.2l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0-1.2-2.9H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.2-2.9l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.9.3h.1a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.9-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.9v.1a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z',
  download: 'M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3',
  check: 'M22 11.1V12a10 10 0 1 1-5.9-9.1M22 4 12 14l-3-3',
  refresh: 'M21 12a9 9 0 1 1-2.6-6.4L21 8M21 3v5h-5',
  sun: 'M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4',
  moon: 'M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z',
  search: 'M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM21 21l-4.3-4.3',
  x: 'M18 6 6 18M6 6l12 12',
  star: 'M12 2.8l2.85 5.8 6.4.93-4.63 4.5 1.1 6.37L12 17.4l-5.72 3l1.1-6.37-4.63-4.5 6.4-.93z',
  plus: 'M12 5v14M5 12h14',
  trash: 'M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6',
  arrow: 'M5 12h14M12 5l7 7-7 7',
  up: 'M12 19V5M5 12l7-7 7 7',
  down: 'M12 5v14M19 12l-7 7-7-7',
  sort: 'M7 4v16M3 16l4 4 4-4M17 20V4M13 8l4-4 4 4',
  dots: 'M12 3.8a1.2 1.2 0 1 0 0 2.4a1.2 1.2 0 1 0 0-2.4ZM12 10.8a1.2 1.2 0 1 0 0 2.4a1.2 1.2 0 1 0 0-2.4ZM12 17.8a1.2 1.2 0 1 0 0 2.4a1.2 1.2 0 1 0 0-2.4Z',
  chevron: 'M6 9l6 6 6-6',
  lock: 'M5 11h14v10H5zM8 11V7a4 4 0 0 1 8 0v4',
  edit: 'M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z',
  undo: 'M9 14 4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3',
  alert: 'M12 9v4M12 17h.01M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z',
  ok: 'M20 6 9 17l-5-5',
  folder: 'M3 7a2 2 0 0 1 2-2h4l2 2.5h8a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z',
  list: 'M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01',
  user: 'M20 21a8 8 0 0 0-16 0M12 13a5 5 0 1 0 0-10 5 5 0 0 0 0 10z',
  target: 'M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20zM12 18a6 6 0 1 0 0-12 6 6 0 0 0 0 12zM12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4z',
  sliders: 'M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6',
  plug: 'M9 2v6M15 2v6M6 8h12v4a6 6 0 0 1-12 0zM12 18v4',
};

export function Icon({ name, size = 18 }) {
  return html`<svg class="icon" width=${size} height=${size} viewBox="0 0 24 24" fill="none" stroke="currentColor"
    stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d=${ICONS[name]} /></svg>`;
}

/** Gefüllter Stern für Favoriten (nur Anzeige); `cls="practice"` zeigt ihn hohl (Favorit zum Üben). */
export function FavoriteMark({ size = 14, tip = 'Favorit', cls = '' }) {
  return html`<span class=${`fav-mark ${cls}`} data-tip=${tip || undefined} aria-label=${tip || undefined}><${Icon} name="star" size=${size} /></span>`;
}

/** Stern zum Setzen und Entfernen eines Favoriten; der Klick wählt nicht zusätzlich die Tabellenzeile aus. */
export function FavoriteToggle({ championKey, name, size = 16, label = false }) {
  const on = useStore((s) => s.favorites.includes(championKey));
  const text = on ? `${name} aus den Favoriten entfernen` : `${name} zu den Favoriten`;
  return html`<button type="button" class=${`fav-toggle ${on ? 'on' : ''} ${label ? 'btn' : ''}`} aria-pressed=${on} aria-label=${text}
    data-tip=${label ? undefined : text} onClick=${(e) => { e.stopPropagation(); toggleFavorite(championKey, shownRole(championKey)); }}>
    <${Icon} name="star" size=${size} />${label ? html`<span>${on ? 'Favorit' : 'Als Favorit'}</span>` : null}
  </button>`;
}

// ------------------------------------------------------------------ Einfache Bausteine

export function Img({ src, size, alt = '', cls = '', tip }) {
  // Kein loading="lazy": Die Tabellen rendern ohnehin nur sichtbare Zeilen, Lazy Loading verzögert dort nur.
  return html`<img class=${`img ${cls}`} src=${src} alt=${alt} width=${size} height=${size}
    decoding="async" draggable="false" data-tip=${tip}
    onError=${(e) => e.currentTarget.classList.add('img-broken')} />`;
}

export function Spinner({ small = false }) {
  return html`<span class=${small ? 'spinner small' : 'spinner'} role="status" aria-label="Lädt"></span>`;
}

export function Loading({ text = 'Lade …' }) {
  return html`<div class="loading"><${Spinner} small /> <span>${text}</span></div>`;
}

export function Skeleton({ lines = 3 }) {
  return html`<div class="skeleton">${Array.from({ length: lines }, (_, i) => html`<span key=${i} style=${{ width: `${92 - i * 17}%` }}></span>`)}</div>`;
}

export function Empty({ title, children }) {
  return html`<div class="empty"><strong>${title}</strong>${children ? html`<p>${children}</p>` : null}</div>`;
}

export function ErrorNote({ prefix, error }) {
  return html`<p class="note bad"><${Icon} name="alert" size=${15} /> ${prefix}: ${error.message || String(error)}</p>`;
}

/**
 * Fehlergrenze: Scheitert das Rendern darunter, bleibt der Rest der App benutzbar. Ein neuer `resetKey` oder „Erneut
 * versuchen“ rendert neu. `fallback(retry)` ersetzt den Standardhinweis, `title` und `text` nur seine Texte.
 */
export class ErrorBoundary extends Component {
  constructor(props) {
    super(props);
    this.state = { failed: false, resetKey: props.resetKey };
    this.retry = () => this.setState({ failed: false });
  }

  static getDerivedStateFromProps({ resetKey }, state) {
    return resetKey === state.resetKey ? null : { resetKey, failed: false };
  }

  static getDerivedStateFromError() {
    return { failed: true };
  }

  componentDidCatch(error) {
    reportError('render', error);
  }

  render({ children, fallback, title = 'Diese Ansicht konnte nicht angezeigt werden',
    text = 'Die übrigen Bereiche funktionieren weiter. Der Fehler steht im Protokoll (Optionen → Protokollordner öffnen).' }, { failed }) {
    // Die eigene Hülle (`display: contents`) ist nötig: Preact lässt beim Fehler sonst alte Elemente stehen.
    if (!failed) {
      return html`<div key="ok" class="boundary">${children}</div>`;
    }
    if (fallback) {
      return fallback(this.retry);
    }
    return html`<div key="failed" class="failed" role="alert"><${Empty} title=${title}>${text}<br /><br />
      <${Button} icon="refresh" onClick=${this.retry}>Erneut versuchen<//><//></div>`;
  }
}

/** Breiter Schalter unter einer gekürzten Tabelle; der Pfeil zeigt, dass es mehr Einträge gibt. */
export function MoreToggle({ open, total, top, onToggle }) {
  // Beim Einklappen zurück an den Anfang der Karte springen, falls dieser oberhalb des Sichtbereichs liegt.
  const click = (e) => {
    const card = e.currentTarget.closest('.card');
    onToggle();
    if (open && card) requestAnimationFrame(() => { if (card.getBoundingClientRect().top < 0) card.scrollIntoView({ block: 'start' }); });
  };
  return html`<button type="button" class="more-toggle" aria-expanded=${open} onClick=${click}>
    ${open ? `Nur Top ${top} zeigen` : `${total - top} weitere anzeigen`}<span class="more-arrow" aria-hidden="true">${open ? '▲' : '▼'}</span>
  </button>`;
}

/**
 * Aufklappen in zwei Schritten: erst `step` weitere, beim nächsten Klick der Rest; ganz offen klappt zurück auf `top`.
 * `shown` ist die Zahl der sichtbaren Einträge.
 */
export function StepToggle({ shown, total, top, step, onChange }) {
  const open = shown >= total;
  const next = open ? top : shown <= top ? Math.min(total, top + step) : total;
  return html`<${MoreToggle} open=${open} total=${top + (next - shown)} top=${top} onToggle=${() => onChange(next)} />`;
}

export function Card({ title, aside, children, cls = '' }) {
  return html`<section class=${`card ${cls}`}>
    ${title ? html`<header class="card-head"><h3>${title}</h3>${aside ? html`<div class="card-aside">${aside}</div>` : null}</header>` : null}
    ${children}
  </section>`;
}

export function Button({ icon, children, onClick, kind = '', disabled, tip, title }) {
  return html`<button type="button" class=${`btn ${kind}`} onClick=${onClick} disabled=${disabled} data-tip=${tip} aria-label=${title}>
    ${icon ? html`<${Icon} name=${icon} size=${16} />` : null}${children ? html`<span>${children}</span>` : null}
  </button>`;
}

/** Schließt etwas Aufgeklapptes bei Klick außerhalb von `box` oder mit Escape; `keep.current` hält es offen. */
export function useDismiss(open, box, close, keep = null) {
  useEffect(() => {
    if (!open) {
      return undefined;
    }
    const outside = (e) => !keep?.current && !box.current?.contains(e.target) && close();
    const escape = (e) => e.key === 'Escape' && !keep?.current && close();
    document.addEventListener('pointerdown', outside);
    document.addEventListener('keydown', escape);
    return () => {
      document.removeEventListener('pointerdown', outside);
      document.removeEventListener('keydown', escape);
    };
  }, [open]);
}

/**
 * Knopf mit aufklappendem Menü (z. B. Optionen einer Ansicht); schließt bei Klick außerhalb oder Escape.
 * Mit `label`: beschrifteter Knopf mit Pfeil (Draft-Optionen); ohne: nur das Icon. `badge` als Zahl zählt Einstellungen
 * abseits des Standards, `true` zeigt nur einen Punkt. `keepOpen`: solange wahr (z. B. eine aus dem Menü geöffnete
 * Auswahl), bleibt es offen, damit man danach ohne erneuten Klick weitermachen kann.
 */
export function MenuButton({ icon, label, badge = 0, title, tip, children, cls = '', keepOpen = false }) {
  const [open, setOpen] = useState(false);
  const box = useRef();
  // Als Ref, weil die Listener nur beim Öffnen angelegt werden und sonst den alten Wert sähen.
  const keep = useRef(keepOpen);
  keep.current = keepOpen;
  useDismiss(open, box, () => setOpen(false), keep);
  return html`<div class=${`menu ${cls}`} ref=${box}>
    <button type="button" class=${`btn menu-trigger ${label ? '' : 'ghost icon-only'} ${open ? 'open' : ''}`} aria-haspopup="dialog"
      aria-expanded=${open} aria-label=${title} data-tip=${open ? undefined : tip} onClick=${() => setOpen(!open)}>
      ${icon ? html`<${Icon} name=${icon} size=${label ? 16 : 18} />` : null}${label ? html`<span>${label}</span>` : null}
      ${badge === true ? html`<span class="menu-dot" aria-label="aktiv"></span>`
        : badge ? html`<span class="menu-badge" aria-label=${`${badge} geändert`}>${badge}</span>` : null}
      ${label ? html`<span class="menu-caret"><${Icon} name="chevron" size=${14} /></span>` : null}
    </button>
    ${open ? html`<div class="menu-panel" role="dialog" aria-label=${title || label}>${children}</div>` : null}
  </div>`;
}

export function Select({ value, onChange, options, label, cls = '', tip }) {
  return html`<select class=${`select ${cls}`} value=${value} aria-label=${label} data-tip=${tip} onChange=${(e) => onChange(e.currentTarget.value)}>
    ${options.map((o) => html`<option key=${o.value} value=${o.value}>${o.label}</option>`)}
  </select>`;
}

/** Auswahl aus wenigen Optionen als zusammenhängende Schaltfläche. */
export function Segmented({ value, options, onChange, label }) {
  return html`<div class="segmented" role="radiogroup" aria-label=${label}>
    ${options.map((o) => html`<button type="button" key=${o.value} role="radio" aria-checked=${value === o.value}
      class=${value === o.value ? 'active' : ''} data-tip=${o.tip} onClick=${() => onChange(o.value)}>${o.label}</button>`)}
  </div>`;
}

export function SearchInput({ value, onInput, placeholder }) {
  return html`<label class="search">
    <${Icon} name="search" size=${16} />
    <input type="search" value=${value} placeholder=${placeholder} spellcheck="false"
      onInput=${(e) => onInput(e.currentTarget.value)} />
    ${value ? html`<button type="button" class="search-clear" aria-label="Suche löschen" onClick=${() => onInput('')}><${Icon} name="x" size=${14} /></button>` : null}
  </label>`;
}

export function Switch({ checked, onChange, children, tip }) {
  return html`<label class="switch" data-tip=${tip}>
    <input type="checkbox" checked=${checked} onChange=${(e) => onChange(e.currentTarget.checked)} />
    <span class="switch-track"></span><span>${children}</span>
  </label>`;
}

export function Slider({ value, min, max, step = 1, onInput, label, ticks }) {
  const fill = ((value - min) / (max - min)) * 100;
  return html`<div class="slider-wrap">
    <input class="slider" type="range" min=${min} max=${max} step=${step} value=${value} aria-label=${label}
      style=${{ '--fill': `${fill}%` }} onInput=${(e) => onInput(Number(e.currentTarget.value))} />
    ${ticks ? html`<div class="slider-ticks">${ticks.map((t) => html`<span key=${t}>${t}</span>`)}</div>` : null}
  </div>`;
}

export function Tag({ children, kind = '' }) {
  return html`<span class=${`tag ${kind}`}>${children}</span>`;
}

/** Balken für Kennwerte von 0 bis 10 (Data-Dragon-Info: Angriff, Verteidigung, Magie). */
export function Meter({ label, value }) {
  return html`<div class="meter">
    <div class="meter-label"><span>${label}</span><strong>${value}</strong></div>
    <div class="meter-track"><span style=${{ width: `${(value / 10) * 100}%` }}></span></div>
  </div>`;
}

/** Zeile-Spalte-Tabelle für Kennwerte. */
export function DataGrid({ head, rows, cls = '' }) {
  return html`<div class="grid-scroll"><table class=${`data ${cls}`}>
    ${head ? html`<thead><tr>${head.map((h, i) => html`<th key=${i}>${h}</th>`)}</tr></thead>` : null}
    <tbody>${rows.map((row, i) => html`<tr key=${i}>${row.map((cell, j) => html`<td key=${j}>${cell}</td>`)}</tr>`)}</tbody>
  </table></div>`;
}


/**
 * Sortierung per Klick auf die Spaltenköpfe: `values[i]` liefert den Sortwert der Spalte i (Zahl oder Text; null =
 * nicht sortierbar bzw. fehlender Wert, der immer ans Ende kommt). Zahlen sortieren absteigend, Texte aufsteigend;
 * ein zweiter Klick auf dieselbe Spalte dreht die Richtung, ein dritter hebt die Sortierung auf.
 */
export function useSort(items, values) {
  const [sort, setSort] = useState({}); // ohne `key`: die gelieferte Reihenfolge
  const sorted = sortRows(items, values.map((value, key) => ({ key, value })), sort);
  const toggle = (col) => {
    const sample = items.map(values[col]).find((v) => v !== null && v !== undefined);
    setSort(nextSort(sort, col, typeof sample === 'string' ? 1 : -1, {}));
  };
  return { sorted, sort, toggle };
}

/** Spaltenkopf zu {@link useSort}; ohne Sortwert ein normaler Kopf. */
export function SortTh({ label, tip, col, state, sortable = true }) {
  if (!sortable) {
    return html`<th data-tip=${tip || null}>${label}</th>`;
  }
  const active = state.sort.key === col;
  const down = state.sort.dir === -1;
  return html`<th data-tip=${tip || null} aria-sort=${active ? (down ? 'descending' : 'ascending') : 'none'}>
    <button type="button" class=${`sort-head${active ? ' active' : ''}`} onClick=${() => state.toggle(col)}>${label}${active ? (down ? ' ▼' : ' ▲') : ''}</button></th>`;
}

/**
 * Sortierknopf eines Spaltenkopfs mit Richtungspfeil für Tabellen, die ihre Sortierung `{ key, dir }` selbst speichern.
 * `onSort` bekommt die Sortierung nach dem Klick ({@link nextSort}; der dritte Klick liefert `initial`).
 */
export function SortButton({ sort, colKey, title, tip, firstDir = -1, initial, onSort }) {
  const active = sort.key === colKey;
  return html`<button type="button" class=${`sort-head ${active ? 'active' : ''}`} data-tip=${tip}
    onClick=${() => onSort(nextSort(sort, colKey, firstDir, initial))}>
    <span>${title}</span>${active ? html`<${Icon} name=${sort.dir === 1 ? 'up' : 'down'} size=${12} />` : null}
  </button>`;
}

/** {@link SortButton} als ganze Kopfzelle einer eigenen Tabelle. */
export function SortColumnTh(props) {
  const { sort, colKey } = props;
  return html`<th aria-sort=${sort.key === colKey ? (sort.dir === 1 ? 'ascending' : 'descending') : 'none'}>
    <${SortButton} ...${props} />
  </th>`;
}

/**
 * Sortierbare Tabelle: `cells(item)` liefert die Zellen, `values` die Sortwerte je Spalte. `rank` stellt eine Spalte
 * „#“ mit der Platznummer in der aktuellen Sortierung voran, `limit` zeigt nur die ersten Zeilen (nach dem Sortieren).
 */
export function SortGrid({ head, items, cells, values, rank = false, limit, cls = '' }) {
  const state = useSort(items, values);
  const shown = limit ? state.sorted.slice(0, limit) : state.sorted;
  return html`<div class="grid-scroll"><table class=${`data ${cls}`}>
    <thead><tr>${rank ? html`<th class="rank-col">#</th>` : null}${head.map((h, i) => html`<${SortTh} key=${i} label=${h} col=${i} state=${state} sortable=${Boolean(values[i])} />`)}</tr></thead>
    <tbody>${shown.map((item, i) => html`<tr key=${i}>${rank ? html`<td class="rank-col">${i + 1}</td>` : null}${cells(item).map((cell, j) => html`<td key=${j}>${cell}</td>`)}</tr>`)}</tbody>
  </table></div>`;
}
/**
 * Kleiner Balken von der Mitte aus: nach rechts Plus, nach links Minus, voll ausgeschlagen ab {@code full}. Reine Zier neben
 * der Zahl, die den Wert nennt. {@code tone}: 'good', 'bad' oder '' (neutral).
 */
export function DeltaBar({ value, full, tone = '', color }) {
  const width = `${Math.min(1, Math.abs(value) / full) * 50}%`;
  return html`<span class=${`delta-bar ${tone}`} aria-hidden="true"><i style=${{ ...(value >= 0 ? { left: '50%', width } : { right: '50%', width }), ...(color ? { background: color } : {}) }}></i></span>`;
}

/** Winrate als Zahl; Farbe relativ zum Durchschnitt des Rang-Bereichs ({@link useWinRateClass}), {@code neutral} = ohne Farbe. */
export function RateCell({ value, neutral = false, decimals = 1 }) {
  const winRateClass = useWinRateClass();
  if (value === null || value === undefined) {
    return html`<span class="muted">–</span>`;
  }
  return html`<span class=${neutral ? '' : winRateClass(value)}>${(value * 100).toFixed(decimals)}</span>`;
}

// ------------------------------------------------------------------ Links

// Fremde Seiten im Standard-Browser öffnen: Im App-Fenster füllten sie dessen Profil. Klappt das nicht, öffnet das Fenster selbst.
export function installExternalLinks() {
  const open = (e) => {
    const link = e.target.closest?.('a[href]');
    if (!link || e.defaultPrevented || e.button > 1 || !/^https?:$/.test(link.protocol) || link.origin === location.origin) {
      return;
    }
    e.preventDefault();
    const url = link.href;
    api.post('/api/open-link', { url }).catch(() => window.open(url, '_blank', 'noopener,noreferrer'));
  };
  window.addEventListener('click', open);
  window.addEventListener('auxclick', open); // Mittelklick
}

// ------------------------------------------------------------------ Tooltips

/** Ein einziges Tooltip-Element für alle {@code data-tip}-Attribute. */
export function installTooltips() {
  const tip = document.getElementById('tip');
  let current = null;
  const show = (target) => {
    current = target;
    const rich = target.querySelector(':scope > .tip-content');
    tip.classList.toggle('tip-rich', Boolean(rich));
    tip.textContent = rich ? '' : target.dataset.tip;
    if (rich) {
      const content = rich.cloneNode(true);
      content.hidden = false;
      tip.append(content);
    }
    tip.hidden = false;
    const rect = target.getBoundingClientRect();
    const box = tip.getBoundingClientRect();
    const left = Math.min(Math.max(8, rect.left + rect.width / 2 - box.width / 2), innerWidth - box.width - 8);
    const above = rect.top - box.height - 8;
    tip.style.left = `${left}px`;
    // Passt ein hoher Tooltip weder darüber noch darunter, bleibt er ganz im Fenster und verdeckt das Ziel.
    tip.style.top = `${above > 8 ? above : Math.max(8, Math.min(rect.bottom + 8, innerHeight - box.height - 8))}px`;
  };
  const hide = () => {
    current = null;
    tip.hidden = true;
  };
  document.addEventListener('mouseover', (e) => {
    const target = e.target.closest ? e.target.closest('[data-tip]') : null;
    if (target && target.dataset.tip) {
      if (target !== current) {
        show(target);
      }
    } else if (current) {
      hide();
    }
  });
  document.addEventListener('scroll', hide, true);
  document.addEventListener('mousedown', hide);
  // Maus verlässt das Fenster (mouseout ohne neues Ziel) oder das Fenster verliert den Fokus.
  document.addEventListener('mouseout', (e) => {
    if (!e.relatedTarget && current) {
      hide();
    }
  });
  window.addEventListener('blur', hide);
  // Das Element unter der Maus verschwindet ohne Mausbewegung (z. B. Escape schließt einen Dialog, Pfeiltasten).
  const hideIfGone = () => {
    if (current && !current.isConnected) {
      hide();
    }
  };
  document.addEventListener('keydown', hideIfGone);
  document.addEventListener('keyup', hideIfGone);
}

/** „?“, das beim Hovern beliebigen Inhalt (z. B. eine Tabelle) als Tooltip zeigt. */
export function HelpTip({ label, children }) {
  return html`<span class="help-tip" data-tip=${label} aria-label=${label}>?<div class="tip-content" hidden>${children}</div></span>`;
}

// ------------------------------------------------------------------ Virtualisierte Tabelle

const OVERSCAN = 6;

/**
 * Tabelle, die nur die sichtbaren Zeilen rendert. Scrollen und Tippen bleiben dadurch unabhängig von der
 * Datenmenge flüssig; Bilder werden nur für sichtbare Zeilen geladen.
 */
export function VirtualTable({ rows, columns, rowKey, selected, onSelect, onDeselect, sort, onSort, initialSort = { key: 'name', dir: 1 }, rowHeight = 48, empty, rowProps }) {
  const scroller = useRef();
  const frame = useRef(0);
  const [viewport, setViewport] = useState({ top: 0, height: 600 });
  const template = columns.map((c) => c.width).join(' ');
  // Breiten in px oder `minmax(<px>, 1fr)` (Spalte füllt den Rest); für die Mindestbreite zählt der px-Wert.
  const minWidth = columns.reduce((sum, c) => sum + (parseInt(String(c.width || '').replace(/^minmax\(/, ''), 10) || 0), 0);
  const headerHeight = 38;

  useLayoutEffect(() => {
    const element = scroller.current;
    const observer = new ResizeObserver(() => setViewport((v) => ({ ...v, height: element.clientHeight })));
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  useEffect(() => () => cancelAnimationFrame(frame.current), []);

  const onScroll = () => {
    if (!frame.current) {
      frame.current = requestAnimationFrame(() => {
        frame.current = 0;
        if (scroller.current) {
          setViewport((v) => ({ ...v, top: scroller.current.scrollTop }));
        }
      });
    }
  };

  // Ausgewählte Zeile in den sichtbaren Bereich holen (Pfeiltasten, Sprünge aus anderen Ansichten).
  const selectedIndex = selected === null || selected === undefined ? -1 : rows.findIndex((r) => rowKey(r) === selected);
  useLayoutEffect(() => {
    const element = scroller.current;
    if (selectedIndex < 0 || !element) {
      return;
    }
    const top = selectedIndex * rowHeight;
    const bottom = top + rowHeight;
    const visibleHeight = element.clientHeight - headerHeight;
    if (top < element.scrollTop) {
      element.scrollTop = top;
    } else if (bottom > element.scrollTop + visibleHeight) {
      element.scrollTop = bottom - visibleHeight;
    }
  }, [selectedIndex, rows.length]);

  const onKeyDown = (e) => {
    if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') {
      return;
    }
    e.preventDefault();
    const next = Math.max(0, Math.min(rows.length - 1, selectedIndex + (e.key === 'ArrowDown' ? 1 : -1)));
    if (rows[next]) {
      onSelect(rows[next]);
    }
  };

  const first = Math.max(0, Math.floor(viewport.top / rowHeight) - OVERSCAN);
  const last = Math.min(rows.length, Math.ceil((viewport.top + viewport.height) / rowHeight) + OVERSCAN);
  const visible = rows.slice(first, last);

  return html`<div class="vt" ref=${scroller} onScroll=${onScroll} onKeyDown=${onKeyDown} tabindex="0" role="grid" aria-rowcount=${rows.length}>
    <div class="vt-head" style=${{ gridTemplateColumns: template, minWidth: `${minWidth}px`, height: `${headerHeight}px` }} role="row">
      ${columns.map((c, i) => {
        const active = sort && sort.key === c.key;
        return html`<button key=${c.key} type="button" role="columnheader" disabled=${!c.value}
          class=${`vt-th ${c.align || ''} ${i === 0 ? 'sticky' : ''} ${active ? 'active' : ''}`} data-tip=${c.tip}
          onClick=${() => c.value && onSort(nextSort(sort, c.key, c.firstDir || 1, initialSort))}>
          <span>${c.title}</span>${active ? html`<${Icon} name=${sort.dir === 1 ? 'up' : 'down'} size=${12} />` : null}
        </button>`;
      })}
    </div>
    ${rows.length === 0 ? html`<div class="vt-empty">${empty}</div>` : html`
      <div class="vt-body" style=${{ height: `${rows.length * rowHeight}px`, minWidth: `${minWidth}px` }}>
        ${visible.map((row, offset) => {
          const key = rowKey(row);
          return html`<div key=${key} role="row" class=${`vt-row ${key === selected ? 'selected' : ''}`}
            style=${{ gridTemplateColumns: template, height: `${rowHeight}px`, transform: `translateY(${(first + offset) * rowHeight}px)` }}
            ...${rowProps ? rowProps(row) : {}}
            onClick=${() => {
              if (key === selected && onDeselect) {
                // Erneuter Klick hebt die Auswahl auf; die Tabelle soll danach auch nicht mehr fokussiert wirken.
                onDeselect();
                scroller.current.blur();
              } else {
                onSelect(row);
              }
            }}>
            ${columns.map((c, i) => html`<div key=${c.key} role="gridcell" class=${`vt-td ${c.align || ''} ${i === 0 ? 'sticky' : ''}`}>${c.render(row)}</div>`)}
          </div>`;
        })}
      </div>`}
  </div>`;
}

// ------------------------------------------------------------------ Geteilte Ansicht

/** Liste links, Detail rechts, mit verschiebbarer und gemerkter Trennlinie. */
export function MasterDetail({ name, master, detail, detailKey, initial = 0.5, min = 0.2, max = 0.8 }) {
  const fraction = useStore((s) => s.split[name]) ?? initial;
  const container = useRef();
  const detailPane = useRef();

  // Neue Auswahl beginnt oben, statt die Scrollposition der vorherigen zu übernehmen.
  useLayoutEffect(() => {
    if (detailPane.current) {
      detailPane.current.scrollTop = 0;
    }
  }, [detailKey]);

  const startDrag = (e) => {
    e.preventDefault();
    const element = container.current;
    const rect = element.getBoundingClientRect();
    element.classList.add('dragging');
    const onMove = (move) => {
      const value = Math.min(max, Math.max(min, (move.clientX - rect.left) / rect.width));
      element.style.setProperty('--split', `${value * 100}%`);
      element.dataset.value = value;
    };
    const onUp = () => {
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      element.classList.remove('dragging');
      if (element.dataset.value) {
        store.set({ split: { ...store.get().split, [name]: Number(element.dataset.value) } });
      }
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
  };

  return html`<div class="md" ref=${container} style=${{ '--split': `${fraction * 100}%` }}>
    <div class="md-master">${master}</div>
    <div class="md-handle" onPointerDown=${startDrag} role="separator" aria-orientation="vertical"></div>
    <div class="md-detail" ref=${detailPane}>${detail}</div>
  </div>`;
}

// ------------------------------------------------------------------ Verweise auf Spieldaten

/** Champion mit Icon als Link in den Champions-Tab; unbekannte Keys nur als Text. */
export function ChampionLink({ data, championKey, name, size = 28 }) {
  const champion = data.championByKey.get(championKey);
  if (!champion) {
    return html`<span>${name || `Champion ${championKey}`}</span>`;
  }
  return html`<button type="button" class="champion-link" onClick=${() => go('champions', champion.id)}>
    <${Img} src=${champion.icon} size=${size} cls="round" /><span>${champion.name}</span>
  </button>`;
}

/** Ein mehrfach vorhandenes Item (z. B. zwei Control Wards) erscheint nur einmal, die Anzahl steht klein rechts unten. {@code marked}: hervorgehobene IDs. */
/** {@code details}: Zusatz je Item-ID für den Tooltip; {@code marked}: IDs, die hervorgehoben werden. */
export function ItemIcons({ data, ids, size = 30, marked = null, details = null }) {
  const shown = [...new Set(ids)];
  return html`<span class="icon-row">${shown.map((id, i) => {
    const item = data.itemById.get(id);
    const count = ids.filter((other) => other === id).length;
    return item
      ? html`<button key=${i} type="button" class=${`icon-link ${marked && marked.has(id) ? 'marked' : ''}`} onClick=${() => go('items', id)}><${Img} src=${item.icon} size=${size} tip=${`${count > 1 ? `${count}× ` : ''}${item.name} · ${item.gold.total} Gold${details?.[id] ? ` · ${details[id]}` : ''}`} />${count > 1 ? html`<span class="icon-count">${count}</span>` : null}</button>`
      : html`<span key=${i} class="muted">${count > 1 ? `${count}× ` : ''}Item ${id}</span>`;
  })}</span>`;
}

/**
 * {@code details}: Zusatz je Runen-ID für den Tooltip (z. B. Winrate und Spiele); {@code marked}: IDs, die hervorgehoben
 * werden (z. B. ausgetauschte Runen einer Empfehlung).
 */
export function RuneIcons({ data, ids, size = 30, details = null, marked = null }) {
  return html`<span class="icon-row">${ids.map((id, i) => {
    const rune = data.runeById.get(id);
    if (rune) {
      const tip = details && details[id] ? `${rune.name} · ${details[id]}` : rune.name;
      return html`<button key=${i} type="button" class=${`icon-link ${marked && marked.has(id) ? 'marked' : ''}`} onClick=${() => go('runes', id)}><${Img} src=${rune.icon} size=${size} tip=${tip} /></button>`;
    }
    const tree = data.treeById.get(id);
    if (tree) {
      return html`<${Img} key=${i} src=${tree.icon} size=${size} tip=${tree.name} />`;
    }
    return html`<span key=${i} class="muted">${data.shardById.get(id) || `Shard ${id}`}</span>`;
  })}</span>`;
}

/** Name und Wert eines Shards, z. B. „Adaptive Force · +9 adaptive Kraft“. */
function shardTip(data, id) {
  const effect = data.runeEffectById.get(id);
  const name = data.shardById.get(id) || `Shard ${id}`;
  return effect ? `${name} · ${effect.summary}` : name;
}

/** Rundes Shard-Symbol wie auf Lolalytics. */
export function ShardIcon({ data, id, size = 22 }) {
  const icon = data.shardIcon.get(id);
  return icon
    ? html`<span class="shard-icon"><${Img} src=${icon} size=${size} /></span>`
    : html`<span class="muted">Shard ${id}</span>`;
}

/**
 * Gewählte Shards nebeneinander (kompakte Listen); ein Klick öffnet die Runenseite. {@code details}: Tooltip-Zusatz je
 * Stelle; {@code marked}: hervorgehobene Stellen (beides nach Stelle, weil derselbe Shard in zwei Reihen stehen kann).
 */
export function ShardIcons({ data, ids, size = 20, details = null, marked = null }) {
  return html`<span class="icon-row">${ids.map((id, i) => {
    if (id === null) {
      return null;
    }
    const name = data.shardById.get(id) || `Shard ${id}`;
    const tip = details && details[i] ? `${name} · ${details[i]}` : shardTip(data, id);
    return html`<button key=${i} type="button" class=${`icon-link shard-link ${marked && marked.has(i) ? 'marked' : ''}`}
      data-tip=${tip} aria-label=${name} onClick=${() => go('runes', 'page')}><${ShardIcon} data=${data} id=${id} size=${size} /></button>`;
  })}</span>`;
}

/**
 * Alle drei Shard-Reihen als Symbole wie auf Lolalytics, die Wahl hervorgehoben, der Rest ausgegraut.
 *
 * @param selected gewählte ID je Reihe
 * @param onPick (Reihe, ID) beim Anklicken
 */
export function ShardGrid({ data, selected, onPick, size = 24 }) {
  const labels = ['Offensive', 'Flex', 'Defensive'];
  return html`<div class="shard-grid">
    ${(data.shardRows || []).map((row, i) => html`<div key=${i} class="shard-grid-row" role="group" aria-label=${labels[i]}>
      ${row.map((id) => html`<button type="button" key=${id} class=${`shard-btn ${selected[i] === id ? 'selected' : ''}`}
        data-tip=${shardTip(data, id)} aria-label=${data.shardById.get(id) || `Shard ${id}`} aria-pressed=${selected[i] === id}
        onClick=${() => onPick(i, id)}><${ShardIcon} data=${data} id=${id} size=${size} /></button>`)}
    </div>`)}
  </div>`;
}

export function SpellIcons({ data, keys, size = 30 }) {
  return html`<span class="icon-row">${keys.map((key, i) => {
    const spell = data.spellByKey.get(key);
    return spell
      ? html`<${Img} key=${i} src=${spell.icon} size=${size} tip=${spell.name} />`
      : html`<span key=${i} class="muted">Spell ${key}</span>`;
  })}</span>`;
}

// ------------------------------------------------------------------ Dialoge

/** Abdunkelung mit Fenster und Kopfzeile; ein Klick daneben schließt. */
export function Dialog({ title, cls = '', onClose, onKeyDown, children }) {
  return html`<div class="overlay" onMouseDown=${(e) => e.target === e.currentTarget && onClose()}>
    <div class=${`modal ${cls}`} role="dialog" aria-modal="true" aria-label=${title} onKeyDown=${onKeyDown}>
      <header class="modal-head"><h2>${title}</h2><${Button} icon="x" kind="icon" title="Schließen" onClick=${onClose} /></header>
      ${children}
    </div>
  </div>`;
}

/**
 * Auswahl-Dialog mit Suchfeld und Kacheln (`children`): Das Feld hat den Fokus, Escape schließt, Enter ruft `onEnter`
 * (die aufrufende Auswahl nimmt dann den ersten passenden Eintrag).
 */
export function PickerDialog({ title, query, onQuery, placeholder, onEnter, onClose, children }) {
  const input = useRef();
  useEffect(() => input.current.focus(), []);
  const onKeyDown = (e) => {
    if (e.key === 'Escape') {
      onClose();
    } else if (e.key === 'Enter') {
      onEnter();
    }
  };
  return html`<${Dialog} title=${title} cls="draft-picker" onClose=${onClose} onKeyDown=${onKeyDown}>
    <label class="search">
      <${Icon} name="search" size=${16} />
      <input ref=${input} type="search" value=${query} spellcheck="false" placeholder=${placeholder}
        onInput=${(e) => onQuery(e.currentTarget.value)} />
    </label>
    <div class="draft-picker-grid">${children}</div>
  <//>`;
}

// ------------------------------------------------------------------ Bestätigung

/**
 * Eingebettete Rückfrage statt `window.confirm`: `await confirmDialog({ title, message, confirmLabel, danger })` liefert
 * true oder false. Angezeigt wird sie von `ConfirmHost` (im Rahmen in `shell.js`); Escape bricht ab, Enter bestätigt.
 */
export function confirmDialog({ title, message = '', confirmLabel = 'OK', danger = false, icon = null }) {
  const previous = store.get().confirm;
  if (previous) {
    previous.resolve(false);
  }
  return new Promise((resolve) => store.set({ confirm: { title, message, confirmLabel, danger, icon, resolve } }));
}

export function ConfirmHost() {
  const request = useStore((s) => s.confirm);
  const confirmButton = useRef();
  useEffect(() => {
    if (request && confirmButton.current) {
      confirmButton.current.focus();
    }
  }, [request]);
  if (!request) {
    return null;
  }
  const close = (answer) => {
    store.set({ confirm: null });
    request.resolve(answer);
  };
  const onKeyDown = (e) => {
    if (e.key === 'Escape') {
      e.stopPropagation();
      close(false);
    }
  };
  return html`<div class="overlay confirm-overlay" onMouseDown=${(e) => e.target === e.currentTarget && close(false)}>
    <div class=${`modal confirm ${request.danger ? 'danger' : ''}`} role="alertdialog" aria-modal="true" aria-label=${request.title} onKeyDown=${onKeyDown}>
      <div class="confirm-body">
        <span class="confirm-icon"><${Icon} name=${request.icon || (request.danger ? 'trash' : 'alert')} size=${20} /></span>
        <div class="confirm-text">
          <h2>${request.title}</h2>
          ${request.message ? html`<p class="muted">${request.message}</p>` : null}
        </div>
      </div>
      <footer class="modal-foot">
        <${Button} kind="ghost" onClick=${() => close(false)}>Abbrechen<//>
        <button type="button" ref=${confirmButton} class=${`btn ${request.danger ? 'danger' : 'primary'}`} onClick=${() => close(true)}>
          <span>${request.confirmLabel}</span>
        </button>
      </footer>
    </div>
  </div>`;
}

/** Schalter und Regler für das Ziel, gegen das der Build-Rechner Schaden rechnet (gilt für alle Ansichten). */
/** Reglerstände der Passiven je Champion; 0 = nicht eingerechnet. */
export function usePassiveQuery(championId) {
  const values = useStore((s) => (s.prefs.passives || {})[championId]) || {};
  const set = Object.entries(values).filter(([, value]) => value).map(([key, value]) => `${key}:${value}`);
  return set.length ? `&passives=${set.join(',')}` : '';
}

export function PassiveControl({ championId, passives }) {
  const all = useStore((s) => s.prefs.passives) || {};
  if (!passives) return null;
  const values = all[championId] || {};
  const set = (key, value) => setPref({ passives: { ...all, [championId]: { ...values, [key]: value } } });
  const { controls, applied, unread } = passives;
  if (!controls.length && !applied.length && !unread.length) return null;
  return html`<div>
    ${controls.map((c) => {
      // Aphelios hat immer eine Hauptwaffe: ohne Wahl rechnet der Server mit Calibrum.
      const min = c.key === 'waffe' ? 1 : 0;
      const value = values[c.key] || min;
      return html`<div class="rune-effect" key=${c.key}><div class="rune-effect-control">
        <span class="control-label">${c.label}: <strong>${value || 'aus'}</strong></span>
        <${Slider} label=${c.label} value=${value} min=${min} max=${c.max} step=${1} onInput=${(v) => set(c.key, v)} />
      </div></div>`;
    })}
    ${applied.length ? html`<p class="muted">Eingerechnete Passiven: ${applied.join(', ')}</p>` : null}
    ${unread.length ? html`<p class="muted">Nicht eingerechnet, Wiki-Text geändert: ${unread.join(', ')}</p>` : null}
  </div>`;
}

/** Drachen in der Reihenfolge, in der der Server sie erwartet. */
export const DRAKES = ['Infernal', 'Mountain', 'Ocean', 'Cloud', 'Hextech', 'Chemtech'];

const SPELLS = [['ignite', 'Ignite'], ['barrier', 'Barrier'], ['heal', 'Heal']];

/**
 * So viele Drachen einer Art sind noch möglich: vier insgesamt aus höchstens drei Arten, nur die Art des Rifts
 * mehrfach. Wie `Objectives.of` im Server.
 */
function drakeLimit(drakes, drake, wanted) {
  const others = DRAKES.filter((d) => d !== drake).map((d) => drakes[d] || 0);
  if (others.filter(Boolean).length >= 3) return 0;
  const free = 4 - others.reduce((a, b) => a + b, 0);
  return Math.max(0, Math.min(wanted, free, others.some((n) => n > 1) ? 1 : 4));
}

/** Beschwörerzauber (höchstens zwei), Drachen-Stacks mit der daraus folgenden Seele, Baron und Ältester Drache (`prefs.buffs`). */
export function BuffControl() {
  const buffs = useStore((s) => s.prefs.buffs) || {};
  const set = (patch) => setPref({ buffs: { ...buffs, ...patch } });
  const spells = buffs.spells || [];
  // Ältere gespeicherte Stände in Reihenfolge auf das Mögliche kürzen.
  const drakes = DRAKES.reduce((kept, d) => ({ ...kept, [d]: drakeLimit(kept, d, (buffs.drakes || {})[d] || 0) }), {});
  const soul = DRAKES.reduce((n, d) => n + drakes[d], 0) === 4 ? DRAKES.find((d) => drakes[d] > 1) : null;
  const [open, setOpen] = useState(false);
  const slider = (label, value, min, max, step, onInput) => html`<div class="rune-effect-control" key=${label}>
    <span class="control-label">${label}: <strong>${value}</strong></span>
    <${Slider} label=${label} value=${value} min=${min} max=${max} step=${step} onInput=${onInput} />
  </div>`;
  const active = spells.length + DRAKES.filter((d) => drakes[d]).length + (soul ? 1 : 0)
    + (buffs.baron ? 1 : 0) + (buffs.elder ? 1 : 0);
  return html`<div class="rune-effect">
    <button type="button" class="stat-more" aria-expanded=${open} onClick=${() => setOpen(!open)}>
      Beschwörerzauber, Drachen und Baron${active ? ` (${active} aktiv)` : ''}<${Icon} name="chevron" size=${14} /></button>
    ${open ? html`
      <div class="buff-group">${SPELLS.map(([id, label]) => html`<${Switch} key=${id} checked=${spells.includes(id)}
        onChange=${(on) => set({ spells: on ? [...spells, id].slice(-2) : spells.filter((s) => s !== id) })}>${label}<//>`)}</div>
      <div class="buff-group">${DRAKES.map((d) => slider(`${d}-Drachen`, drakes[d] || 0, 0, 4, 1, (v) => set({ drakes: { ...drakes, [d]: drakeLimit(drakes, d, v) } })))}</div>
      <div class="buff-group"><span class="muted small">Höchstens 4 Drachen aus 3 Arten, nur die Art des Rifts mehrfach.
        Drachenseele: <strong>${soul || 'erst mit 4 Drachen'}</strong></span></div>
      <div class="buff-group"><${Switch} checked=${Boolean(buffs.baron)} onChange=${(baron) => set({ baron })}>Baron-Buff<//>
      ${buffs.baron ? slider('Baron getötet in Minute', buffs.baronMinute || 25, 20, 40, 2, (v) => set({ baronMinute: v })) : null}</div>
      <div class="buff-group"><${Switch} checked=${Boolean(buffs.elder)} onChange=${(elder) => set({ elder })}>Ältester Drache<//>
      ${buffs.elder ? slider('Ältester Drache in Minute', buffs.elderMinute || 35, 25, 45, 2, (v) => set({ elderMinute: v })) : null}</div>
    ` : null}
  </div>`;
}

export function TargetControl() {
  const saved = useStore((s) => s.prefs.target);
  const target = { ...DEFAULT_TARGET, ...saved };
  const set = (patch) => setPref({ target: { ...target, ...patch } });
  const slider = (key, label, max, step) => html`<div class="rune-effect-control">
    <span class="control-label">${label}: <strong>${target[key]}</strong></span>
    <${Slider} label=${`Ziel: ${label}`} value=${target[key]} min=${0} max=${max} step=${step} onInput=${(v) => set({ [key]: v })} />
  </div>`;
  const fight = useStore((s) => s.prefs.fightSeconds) || 0;
  return html`<div class="rune-effect">
    <div class="rune-effect-control">
      <span class="control-label">Kampfdauer: <strong>${fight ? `${fight} s` : 'aus'}</strong></span>
      <${Slider} label="Kampfdauer in Sekunden" value=${fight} min=${0} max=${30} step=${1} onInput=${(v) => setPref({ fightSeconds: v })} />
    </div>
    <${Switch} checked=${target.on} onChange=${(on) => set({ on })}>Gegen Ziel rechnen<//>
    ${target.on ? html`${slider('maxHp', 'Leben', 6000, 100)}${slider('hpPct', 'Aktuelles Leben in %', 100, 5)}${slider('bonusHp', 'Bonus-Leben', 3000, 100)}${slider('armor', 'Rüstung', 300, 5)}${slider('mr', 'Magieresistenz', 300, 5)}` : null}
  </div>`;
}
