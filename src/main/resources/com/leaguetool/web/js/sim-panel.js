// Battle-Simulator: eine Seite einstellen – Champion, Items, Runen, Ränge, Bedingungen, Buffs und Testwerte.
import { html, useMemo, useState } from '/vendor/htm-preact.js';
import { go, matchesChampion, normalize, number, ROLES, useAdvancedTips } from './core.js';
import { Icon, Img, Button, Modal, PickerDialog, Select, Slider, Switch, Segmented } from './ui.js';
import { AUTOMATIC, JACK_RUNE, FOOTWEAR_RUNE, isBoots, jackText, maxLevel, runePageRunes, setupItems } from './build.js';
import { ItemInfo, ItemPicker } from './items.js';
import { statGold } from './items-gold.js';
import { BuildSlots, RuneDialog } from './build-panel.js';
import {
  DRAKES, DUMMIES, EXTRAS, SKILLS, SPELLS, addItem, pickPatch, changeRole, changeSetup, clampRanks, drakeLimit, rankLimits,
  useStandardRole, useStandards, removeItem,
} from './sim-setup.js';

/** Woran die automatisch gerechneten hängen: eigenes Leben (Start HP unter Buffs) oder Leben des Ziels. */
const AUTOMATIC_BY = { 8014: 'Leben des Ziels', 8017: 'Leben des Ziels', 8299: 'eigenem Leben', 2501: 'eigenem Leben' };
/** Wachsen im Kampf von selbst: Conqueror, Lethal Tempo, Black Cleaver, Guinsoo's Rageblade, Spear of Shojin. */
const GROWING = new Set([8010, 8008, 3071, 3124, 3161]);

/** Regler in einer Zeile: Beschriftung, Regler, Wert. */
function LabeledSlider({ label, value, text, min = 0, max, step = 1, onInput }) {
  return html`<div class="sim-slider"><span>${label}</span>
    <${Slider} label=${label} value=${value} min=${min} max=${max} step=${step} onInput=${onInput} /><strong>${text ?? value}</strong></div>`;
}

/** Zugeklappte Zeile; `summary` nennt rechts den Stand, damit man sie dafür nicht öffnen muss. */
function Section({ title, summary, children }) {
  const [shown, setShown] = useState(false);
  return html`<section class="sim-section">
    <button type="button" class="sim-section-toggle" aria-label=${title} aria-expanded=${shown} onClick=${() => setShown(!shown)}>
      <${Icon} name="chevron" size=${14} /><span>${title}</span><em>${summary}</em></button>
    ${shown ? html`<div class="sim-section-body">${children}</div>` : null}
  </section>`;
}

function ChampionPicker({ data, onPick, onClose }) {
  const [query, setQuery] = useState('');
  const sorted = useMemo(() => [...data.champions].sort((a, b) => a.name.localeCompare(b.name, 'de')), [data]);
  const q = normalize(query);
  const matches = sorted.filter((c) => !q || matchesChampion(c, q));
  const choose = (champion) => {
    onPick(champion.id);
    onClose();
  };
  return html`<${PickerDialog} title="Champion wählen" cls="champion-picker" query=${query} onQuery=${setQuery} onClose=${onClose}
    onEnter=${() => matches[0] && choose(matches[0])} placeholder="Champion suchen, Enter wählt den ersten">
    ${matches.map((c) => html`<button type="button" key=${c.id} onClick=${() => choose(c)}><${Img} src=${c.icon} size=${44} /><span>${c.name}</span></button>`)}
  <//>`;
}

/**
 * @param side 'me' oder 'enemy'
 * @param result Antwort des Servers zu dieser Seite (Regler, Ränge); {@code null}, solange nichts gerechnet ist
 */
export function SetupPanel({ data, side, setup, result }) {
  const [picker, setPicker] = useState(null); // 'champion' | 'runes' | { item: Suchtext } | { view: Platz }
  const change = (patch) => changeSetup(side, typeof patch === 'function' ? patch : () => patch);
  const champion = setup.champion ? data.championById.get(setup.champion) : null;
  // Nach einem Championwechsel gehört die letzte Antwort noch zum vorigen Champion.
  const current = result && result.champion === setup.champion ? result : null;
  const who = side === 'me' ? 'Ich' : 'Gegner';
  useStandardRole(side, setup);
  useStandards(side, setup);
  const items = setupItems(setup);
  const runes = runePageRunes(setup.runePage);
  const gold = items.reduce((sum, id) => sum + data.itemById.get(id).gold.total, 0);
  const viewed = picker && picker.view !== undefined ? data.itemById.get(picker.view === 'boots' ? setup.boots : setup.build[picker.view]) : null;

  return html`<div class="sim-setup">
    <div class="sim-champion">
      <button type="button" class="sim-champion-btn" aria-label=${`Champion wählen (${who})`} onClick=${() => setPicker('champion')}>
        ${champion ? html`<${Img} src=${champion.icon} size=${40} cls="round" />` : html`<span class="sim-champion-empty"><${Icon} name="plus" size=${16} /></span>`}
        <strong>${champion ? champion.name : 'Champion wählen'}</strong>
      </button>
      ${champion && setup.role ? html`<${Select} label=${`Rolle (${who})`} value=${setup.role}
        onChange=${(role) => changeRole(side, role)} options=${ROLES} />` : null}
    </div>
    <${LabeledSlider} label="Level" value=${setup.level} min=${1} max=${maxLevel(setup.role)} onInput=${(level) => change({ level })} />
    <div>
      <${BuildSlots} data=${data} side=${side} setup=${setup} onAdd=${(item) => setPicker({ item })}
        onOpen=${(_, view) => setPicker({ view })} />
      ${items.length ? html`<p class="gold small sim-gold">${number(gold)} Gold</p>` : null}
    </div>
    <button type="button" class="sim-runes" aria-label=${`Runen bearbeiten (${who})`} onClick=${() => setPicker('runes')}>
      ${runes.length ? runes.map((id) => html`<${Img} key=${id} src=${data.runeById.get(id).icon} size=${26} tip=${data.runeById.get(id).name} />`)
        : html`<${Icon} name="plus" size=${14} /><span>Runen wählen</span>`}
    </button>
    ${current && runes.includes(JACK_RUNE) ? html`<p class="build-jack small"><${Img} src=${data.runeById.get(JACK_RUNE).icon} size=${20} />
      Jack of All Trades: <strong>${jackText(current)}</strong></p>` : null}
    <div>
      <${Ranks} setup=${setup} current=${current} change=${change} />
      <${Conditions} data=${data} setup=${setup} current=${current} items=${items} runes=${runes} change=${change} />
      <${Buffs} data=${data} setup=${setup} current=${current} change=${change} />
    </div>

    ${picker === 'champion' ? html`<${ChampionPicker} data=${data} onClose=${() => setPicker(null)}
      onPick=${(id) => change((s) => (id === s.champion ? {} : pickPatch(side, id)))} />` : null}
    ${picker === 'runes' ? html`<${RuneDialog} data=${data} side=${side} setup=${setup} title=${champion ? champion.name : who}
      jack=${jackText(current)} onClose=${() => setPicker(null)} />` : null}
    ${viewed ? html`<${Modal} title="Item im Build" onClose=${() => setPicker(null)} footer=${html`
        <${Button} onClick=${() => { setPicker(null); go('items', viewed.id); }}>Im Items-Tab ansehen<//>
        <${Button} kind="primary" icon="trash" onClick=${() => { removeItem(side, picker.view); setPicker(null); }}>Entfernen<//>`}>
      <${ItemInfo} data=${data} item=${viewed} />
    <//>` : null}
    ${picker && picker.item !== undefined ? html`<${ItemPicker} data=${data} setup=${setup} query=${picker.item} onClose=${() => setPicker(null)}
      onPick=${(id) => addItem(side, id)} />` : null}
  </div>`;
}

/** Ränge: von selbst nach der Skill-Reihenfolge (sonst Q vor W vor E) oder von Hand. */
function Ranks({ setup, current, change }) {
  // Aphelios steckt keine Punkte in Fähigkeiten, sein R kommt mit dem Level.
  if (!setup.champion || setup.champion === 'Aphelios') {
    return null;
  }
  const { champion, level } = setup;
  const automatic = current ? Object.fromEntries(SKILLS.map((k, i) => [k, current.ranks[i]])) : {};
  const shown = clampRanks(champion, level, setup.ranks || automatic);
  const max = rankLimits(champion, level);
  const step = (k, by) => change({ ranks: { ...Object.fromEntries(SKILLS.map((s) => [s, shown[s]])), [k]: shown[k] + by } });
  // R verdrängt sonst Punkte der übrigen Fähigkeiten: Erhöhen geht nur mit freiem Punkt.
  return html`<${Section} title="Ränge" summary=${SKILLS.map((k) => shown[k]).join(' / ')}>
    <div class="sim-ranks">${SKILLS.map((k) => html`<div key=${k} class="sim-rank">
      <button type="button" aria-label=${`Rang ${k} senken`} disabled=${shown[k] <= 0 || (k === 'R' && champion === 'Jayce')} onClick=${() => step(k, -1)}>−</button>
      <span><small>${k}</small><strong>${shown[k]}</strong></span>
      <button type="button" aria-label=${`Rang ${k} erhöhen`} disabled=${shown[k] >= max[k] || shown.free <= 0} onClick=${() => step(k, 1)}>+</button>
    </div>`)}</div>
    <p class="muted small">${!setup.ranks ? `Automatisch: ${setup.skillPath.length ? 'laut Statistik' : 'Q vor W vor E'}`
      : html`${shown.free > 0 ? `Noch ${shown.free} Skillpunkte frei · ` : ''}<button type="button" class="sim-link" onClick=${() => change({ ranks: null })}>Automatisch</button>`}</p>
  <//>`;
}

/** Eine Liste aller Stapel und Bedingungen aus Items, Runen und Passiven; nur was zum Setup gehört. */
function Conditions({ data, setup, current, items, runes, change }) {
  const advancedTips = useAdvancedTips();
  const stacks = setup.runePage.stacks;
  const stackEntry = (key, icon, owner, label, max) => ({
    key: `s${key}`, gain: `stack:${key}`, icon, label, max, tip: `${owner}${GROWING.has(key) ? ' – wächst im Kampf, der Regler ist der Startwert' : ''}`, value: Math.min(max, Number(stacks[key]) || 0),
    auto: AUTOMATIC.has(key), own: stacks[key] !== undefined, key2: key,
    apply: (s, value) => ({ ...s, runePage: { ...s.runePage, stacks: { ...s.runePage.stacks, [key]: value } } }),
  });
  // Zurück auf „Auto“ heißt: keinen eigenen Wert mehr führen.
  const release = (key) => change((s) => {
    const { [key]: gone, ...rest } = s.runePage.stacks;
    return { ...s, runePage: { ...s.runePage, stacks: rest } };
  });
  const passives = current && current.insights && current.insights.passives;
  const counter = current && current.insights && current.insights.championStacks;
  const championIcon = setup.champion ? data.championById.get(setup.champion).icon : null;
  const entries = [
    ...(current ? current.itemControls : []).filter((c) => items.includes(c.itemId))
      .map((c) => stackEntry(c.key, data.itemById.get(c.itemId).icon, c.name, c.label, c.max)),
    ...runes.map((id) => [data.runeById.get(id), data.runeEffectById.get(id)])
      .filter(([rune, effect]) => effect && rune.id !== JACK_RUNE && (effect.kind === 'stacks' || effect.kind === 'toggle'))
      .map(([rune, effect]) => ({ ...stackEntry(rune.id, rune.icon, rune.name, effect.stackLabel, effect.kind === 'toggle' ? 1 : effect.maxStacks), rune: rune.id })),
    ...(passives ? passives.controls : []).map((c) => ({
      // Aphelios hat immer eine Hauptwaffe: ohne Wahl rechnet der Server mit Calibrum.
      key: `p${c.key}`, gain: `passive:${c.key}`, icon: championIcon, label: c.label, max: c.max, min: c.key === 'waffe' ? 1 : 0,
      value: Math.min(c.max, setup.passives[c.key] || (c.key === 'waffe' ? 1 : 0)),
      apply: (s, value) => ({ ...s, passives: { ...s.passives, [c.key]: value } }),
    })),
    ...(counter ? [{
      key: 'champion', gain: 'champStacks', icon: championIcon, label: counter.label, max: counter.max, step: counter.step, value: Math.min(counter.max, setup.champStacks),
      apply: (s, value) => ({ ...s, champStacks: value }),
    }] : []),
  ];
  // „Alles aus/voll“ lässt die automatischen in Ruhe.
  const all = (full) => change((s) => entries.filter((e) => !e.auto).reduce((next, e) => e.apply(next, full ? e.max : 0), s));
  const set = (entry, value) => change((s) => entry.apply(s, value));
  // Was zu tun oder falsch ist, steht immer da; was nur erklärt, erst mit „Show Advanced Tooltips“.
  const notes = [
    runes.includes(FOOTWEAR_RUNE) && !items.some((id) => isBoots(data.itemById.get(id))) ? 'Magical Footwear wirkt erst mit Boots im Build' : '',
    passives && passives.unread.length ? `Nicht eingerechnet, Wiki-Text geändert: ${passives.unread.join(', ')}` : '',
    advancedTips && passives && passives.applied.length ? `Eingerechnete Passiven: ${passives.applied.join(', ')}` : '',
  ].filter(Boolean);
  if (!entries.length && !notes.length) {
    return null;
  }
  const on = (e) => e.value > 0 || (e.auto && !e.own);
  const active = entries.filter(on).length;
  const gold = goldSum(data, entries.filter(on).map((e) => current?.gains?.[e.gain] || []));
  return html`<${Section} title="Stapel" summary=${`${active} von ${entries.length} aktiv`}>
    ${entries.length > 1 ? html`<p class="small"><button type="button" class="sim-link" onClick=${() => all(false)}>Alles aus</button> · <button type="button" class="sim-link" onClick=${() => all(true)}>Alles voll</button></p>` : null}
    ${entries.map((e) => html`<div class="sim-condition" key=${e.key}>
      ${e.rune ? html`<button type="button" class="icon-link" aria-label=${`${e.tip} ansehen`} onClick=${() => go('runes', e.rune)}>
        <${Img} src=${e.icon} size=${22} tip=${e.tip} /></button>` : html`<${Img} src=${e.icon} size=${22} tip=${e.tip} />`}
      ${e.auto ? html`<div class="sim-auto">
          <span class="small">${e.label}</span>
          <${Segmented} label=${e.label} value=${!e.own ? 'auto' : e.max === 1 ? (e.value > 0 ? 'on' : 'off') : 'own'}
            options=${e.max === 1 ? [{ value: 'auto', label: 'Auto' }, { value: 'on', label: 'An' }, { value: 'off', label: 'Aus' }]
              : [{ value: 'auto', label: 'Auto' }, { value: 'own', label: 'Eigener Wert' }]}
            onChange=${(mode) => (mode === 'auto' ? release(e.key2) : set(e, mode === 'off' ? 0 : mode === 'on' ? 1 : e.value))} />
          ${e.own && e.max > 1 ? html`<${LabeledSlider} label=${e.label} value=${e.value} text=${`${e.value}/${e.max}`} max=${e.max} onInput=${(v) => set(e, v)} />` : null}
          ${!e.own ? html`<small class="muted">Aktiviert sich im Kampf nach ${AUTOMATIC_BY[e.key2]}.</small>` : null}
        </div>`
        : e.max === 1 ? html`<${Switch} checked=${e.value > 0} onChange=${(checked) => set(e, checked ? 1 : 0)}>${e.label}<//>`
        : html`<${LabeledSlider} label=${e.label} value=${e.value} text=${`${e.value}/${e.max}`} min=${e.min || 0} max=${e.max} step=${e.step || 1} onInput=${(v) => set(e, v)} />`}
      ${on(e) ? html`<${Gain} data=${data} lines=${current?.gains?.[e.gain]} />` : null}
    </div>`)}
    ${gold ? html`<p class="small">Aus den Stapeln: <b class="gold">≈ ${number(gold)} g</b></p>` : null}
    ${notes.map((n) => html`<p class="muted small" key=${n}>${n}</p>`)}
  <//>`;
}

/** Leben zu Beginn, Beschwörerzauber (höchstens zwei), Drachen samt Seele, Baron, Elder Drake und freie Testwerte. */
/** Was die Zauber, Drachen und Buffs bewirken (Werte: calc.SummonerEffects und calc.Objectives). */
const SPELL_HINTS = { ignite: 'True DMG over 5s', barrier: 'Shield', heal: 'Healing' };
const DRAKE_HINTS = {
  Infernal: '+3 % AD and AP', Mountain: '+5 % Armor and MR', Ocean: 'Healing every 5s', Cloud: '+5 % Slow Resist',
  Hextech: '+5 Haste, +5 % Attack Speed', Chemtech: '+6 % Tenacity and Heal Power',
};

/** Baron-Bonus je zwei Minuten ab Minute 20; ab Minute 40 steigt er nicht mehr (wie calc.Objectives, laut Wiki). */
const BARON_AD = [12, 14, 16, 19, 22, 26, 30, 34, 39, 43, 48];
const BARON_AP = [20, 23, 27, 32, 37, 43, 50, 57, 65, 72, 80];
/** Ungerade Minuten liegen in der Mitte der beiden Nachbarwerte. */
const baronValue = (values, minute) => Math.round((values[Math.floor((minute - 20) / 2)] + values[Math.ceil((minute - 20) / 2)]) / 2);

/** Eine Zeile mit Name, kurzer Erklärung und Bedienelement rechts. */
function Option({ data, label, hint, on, gain, children }) {
  return html`<div class=${`sim-option ${on ? 'on' : ''}`}><div><strong>${label}</strong>${on && gain?.length ? null : html`<small>${hint}</small>`}</div>${children}
    ${on ? html`<${Gain} data=${data} lines=${gain} />` : null}</div>`;
}

/** Goldwert einer Zeile aus `gains`, {@code null} ohne Goldpreis. */
const goldOf = (data, line) => (line.stat ? statGold(data, line.stat, line.amount) : null);

/** Was ein Buff oder Stapel gerade bringt (`gains` des Servers), je Wert mit Goldwert; ohne Ergebnis nichts. */
function Gain({ data, lines }) {
  if (!lines) {
    return null;
  }
  return html`<p class="sim-gain">${lines.length ? lines.map((line, i) => {
    const gold = goldOf(data, line);
    return html`<span key=${i}>${line.text}${gold === null ? null : html` <b class="gold">${number(Math.round(gold))} g</b>`}</span>`;
  }) : 'no calculated value changes right now'}</p>`;
}

/** Summe der Goldwerte mehrerer Einträge; 0, wenn keiner einen hat. */
const goldSum = (data, entries) => Math.round(entries.flat().reduce((sum, line) => sum + (line ? goldOf(data, line) || 0 : 0), 0));

function Buffs({ data, setup, current, change }) {
  const gains = current?.gains || {};
  // Stapel zählt der Abschnitt „Stapel“.
  const gold = goldSum(data, Object.entries(gains).filter(([key]) => /^(baron|elder|drake:|spell:|extra:)/.test(key)).map(([, lines]) => lines));
  const { spells, drakes, baron, elder, hpPct, extra } = setup;
  const total = DRAKES.reduce((n, d) => n + (drakes[d] || 0), 0);
  const soul = total === 4 ? DRAKES.find((d) => drakes[d] > 1) : null;
  const tested = EXTRAS.filter(([key]) => extra[key]).length;
  // Zugeklappt steht da, was gerade gilt.
  const summary = [hpPct < 100 ? `${hpPct} % HP` : '', ...SPELLS.filter(([id]) => spells.includes(id)).map(([, label]) => label),
    baron ? 'Baron' : '', elder ? 'Elder' : '', total ? `${total} ${total === 1 ? 'Drake' : 'Drakes'}` : '',
    tested ? `${tested} Test Values` : ''].filter(Boolean).join(' · ') || 'off';
  const toggle = (label, checked, onChange) => html`<${Switch} checked=${checked} onChange=${onChange}><span class="sr-only">${label}</span><//>`;
  const setDrake = (d, v) => change((s) => ({ drakes: { ...s.drakes, [d]: drakeLimit(s.drakes, d, v) } }));
  return html`<${Section} title="Buffs and Test Values" summary=${summary}>
    ${summary !== 'off' ? html`<p class="small"><button type="button" class="sim-link"
      onClick=${() => change({ hpPct: 100, spells: [], drakes: {}, baron: 0, elder: 0, extra: {} })}>Reset all</button></p>` : null}
    ${gold ? html`<p class="small">Stats from buffs: <b class="gold">≈ ${number(gold)} g</b></p>` : null}

    <h4>HP at Fight Start</h4>
    <${LabeledSlider} label="Start HP" value=${hpPct} text=${`${hpPct} %`} min=${5} max=${100} step=${5} onInput=${(v) => change({ hpPct: v })} />

    <h4>Epic Monsters</h4>
    <${Option} data=${data} label="Baron" hint=${baron ? `+${baronValue(BARON_AD, baron)} AD, +${baronValue(BARON_AP, baron)} AP${baron >= 40 ? ' (max)' : ''}`
      : '+12 to 48 AD, +20 to 80 AP (max from minute 40)'} on=${baron > 0} gain=${gains.baron}>${toggle('Baron', baron > 0, (on) => change({ baron: on ? 25 : 0 }))}<//>
    ${baron ? html`<${LabeledSlider} label="Baron minute" value=${baron} min=${20} max=${40} step=${1} onInput=${(v) => change({ baron: v })} />` : null}
    <${Option} data=${data} label="Elder Drake" hint="Execute below 20%" on=${elder > 0} gain=${gains.elder}>${toggle('Elder Drake', elder > 0, (on) => change({ elder: on ? 35 : 0 }))}<//>
    ${elder ? html`<${LabeledSlider} label="Elder minute" value=${elder} min=${25} max=${45} step=${1} onInput=${(v) => change({ elder: v })} />` : null}

    <h4>Drakes <small class="muted">${total} of 4${soul ? ` · Soul: ${soul}` : ' · four grant the soul'}</small></h4>
    ${DRAKES.map((d) => {
      const count = drakes[d] || 0;
      return html`<${Option} data=${data} key=${d} label=${d} hint=${`${DRAKE_HINTS[d]} per drake`} on=${count > 0} gain=${gains[`drake:${d}`]}>
        <div class="sim-stepper">
          <button type="button" aria-label=${`${d} less`} disabled=${count <= 0} onClick=${() => setDrake(d, count - 1)}>−</button>
          <b>${count}</b>
          <button type="button" aria-label=${`${d} more`} disabled=${drakeLimit(drakes, d, count + 1) <= count} onClick=${() => setDrake(d, count + 1)}>+</button>
        </div><//>`;
    })}

    <h4>Summoner Spells <small class="muted">max. 2</small></h4>
    ${SPELLS.map(([id, label]) => html`<${Option} data=${data} key=${id} label=${label} hint=${SPELL_HINTS[id]} on=${spells.includes(id)} gain=${gains[`spell:${id}`]}>
      ${toggle(label, spells.includes(id), (on) => change((s) => ({ spells: on ? [...s.spells, id].slice(-2) : s.spells.filter((x) => x !== id) })))}<//>`)}

    <h4>Test Values</h4>
    <p class="muted small">Added on top, to try out what a stat is worth.</p>
    <div class="sim-pairs">${EXTRAS.map(([key, label]) => html`<${NumberField} key=${key} label=${label} value=${extra[key] || 0} max=${5000}
      onChange=${(v) => change((s) => ({ extra: { ...s.extra, [key]: v } }))} />`)}</div>
    ${EXTRAS.filter(([key]) => extra[key] && gains[`extra:${key}`]).map(([key, label]) => html`<div key=${key}>
      <strong class="small">${label}</strong><${Gain} data=${data} lines=${gains[`extra:${key}`]} /></div>`)}
  <//>`;
}

function NumberField({ label, value, max, onChange }) {
  return html`<label class="sim-number"><span>${label}</span>
    <input type="number" min="0" max=${max} value=${value} onChange=${(e) => {
      const next = Math.max(0, Math.min(max, Math.round(Number(e.currentTarget.value)) || 0));
      e.currentTarget.value = next;
      onChange(next);
    }} /></label>`;
}

/** Ziel ohne Champion: feste Werte, wehrt sich nicht. */
export function DummyPanel({ dummy, duel, onChange }) {
  const set = (patch) => onChange({ ...dummy, ...patch });
  return html`<div class="sim-setup">
    <div class="sim-presets">${DUMMIES.map(({ label, ...values }) => html`<button type="button" key=${label}
      class=${`tree-btn ${Object.entries(values).every(([k, v]) => dummy[k] === v) ? 'selected' : ''}`} onClick=${() => set(values)}>${label}</button>`)}</div>
    <${LabeledSlider} label="Leben" value=${dummy.hp} min=${500} max=${8000} step=${100} onInput=${(hp) => set({ hp, bonusHp: Math.min(dummy.bonusHp, hp) })} />
    <${LabeledSlider} label="Rüstung" value=${dummy.armor} max=${500} step=${5} onInput=${(armor) => set({ armor })} />
    <${LabeledSlider} label="Magieresistenz" value=${dummy.mr} max=${500} step=${5} onInput=${(mr) => set({ mr })} />
    ${duel ? html`<p class="muted small">Der Dummy wehrt sich nicht. Für ein Duell einen Champion wählen.</p>` : null}
    <${Section} title="Weitere Werte" summary=${`${dummy.bonusHp} Bonus-Leben${dummy.hpPct < 100 ? ` · ${dummy.hpPct} % Leben` : ''}`}>
      <${LabeledSlider} label="Bonus-Leben" value=${dummy.bonusHp} max=${Math.min(5000, dummy.hp)} step=${100} onInput=${(bonusHp) => set({ bonusHp })} />
      <${LabeledSlider} label="Startleben" value=${dummy.hpPct} text=${`${dummy.hpPct} %`} min=${5} max=${100} step=${5} onInput=${(hpPct) => set({ hpPct })} />
    <//>
  </div>`;
}
