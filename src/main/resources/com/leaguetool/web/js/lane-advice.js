// Lane-Verlauf: Runen, Skills, Startitems und Build gegen genau diesen Gegner (Lolalytics).
import { html, useRef } from '/vendor/htm-preact.js';
import { percent, queryString, useFetch, useStore } from './core.js';
import { ItemIcons, Loading, RuneIcons } from './ui.js';
import { count, signed } from './draft-base.js';

const skillText = (order) => [...order].join(' › ');

/** Skill-Reihenfolge; Stellen, die vom Standard abweichen, sind hervorgehoben. */
const SkillOrder = ({ order, standard }) => html`<strong>${[...order].map((skill, i) => html`${i ? ' › ' : ''}<span class=${skill === standard[i] ? '' : 'lane-changed'}>${skill}</span>`)}</strong>`;

/** Was in `list` steht, aber nicht in `other`; mehrfach gekaufte Items zählen einzeln. */
function without(list, other) {
  const rest = [...other];
  return list.filter((id) => {
    const at = rest.indexOf(id);
    if (at >= 0) {
      rest.splice(at, 1);
    }
    return at < 0;
  });
}

/** Was statt der hervorgehobenen Wahl üblich wäre. */
const Instead = ({ children }) => html`<span class="lane-instead"><span class="muted small">statt</span>${children}</span>`;

/**
 * Abweichungen vom Standard sind hervorgehoben (`marked`), dahinter steht, was sie ersetzen.
 * @param instead das Ersetzte; `null`, wenn alles dem Standard entspricht
 */
function AdviceItem({ title, tip, choice, instead = null, children }) {
  return html`<div class="lane-advice-item"><span class="muted small" data-tip=${tip}>${title}${choice.changed || instead ? null : ' (Standard)'}</span>
    <span class="lane-advice-choice">${children}${instead ? html`<${Instead}>${instead}<//>` : null}${choice.changed ? html`<strong class="good small"
      data-tip=${`${signed(choice.gain * 100)} Prozentpunkte gegenüber dem Standard, aus ${count(choice.games)} Spielen gegen diesen Gegner`}>${signed(choice.gain * 100)}</strong>` : null}</span></div>`;
}

/** Namen der Gegner, wegen denen ein Item passt. */
const becauseOf = (fit, data) => fit.because.map((key) => data.championByKey.get(key)?.name).filter(Boolean).join(', ');

/** Alternativen mit ihrem Anteil hier und sonst; stehen direkt neben den Runen bzw. Items, mit `because` samt den Gegnern als Grund. `reasons`: Zusatz je Item-ID im Tooltip. */
function Alternatives({ title, list, Icons, data, tip, reasons }) {
  return list.length ? html`<div class="lane-advice-item"><span class="muted small" data-tip=${tip}>${title}</span>
    <span class="lane-advice-choice lane-alternatives">${list.map((m) => html`<span key=${m.item} class="lane-more"><${Icons} data=${data} ids=${[m.item]} size=${26} details=${reasons} />
      <span><strong>${percent(m.share, 0)}</strong> <span class="muted small">statt ${percent(m.usual, 0)}${m.because ? ` · ${becauseOf(m, data)}` : null}</span></span></span>`)}</span></div>` : null;
}

/** Üblicher Build und was gegen den Lane-Gegner deutlich öfter gewählt wird. Nur Kaufraten: Winrates je Item sind hier Zufall. */
function ItemAdvice({ items, enemy, data }) {
  const { build, added, removed, more, team, situational } = items;
  const reasons = Object.fromEntries([...team, ...situational].map((t) => [t.item, `${percent(t.share, 0)} statt ${percent(t.usual, 0)} der Spiele wegen ${becauseOf(t, data)}`]));
  return html`<div class="lane-advice-item"><span class="muted small" data-tip="Meistgekaufte Boots und Items je Platz (Lolalytics), angepasst an den Lane-Gegner und die übrigen Champions des Drafts">Items${added.length ? null : ' (Standard)'}</span>
      <span class="lane-advice-choice"><${ItemIcons} data=${data} ids=${build} size=${26} marked=${new Set(added)} details=${reasons} />
        ${added.length ? html`<${Instead}><${ItemIcons} data=${data} ids=${removed} size=${20} /><//>` : null}</span></div>
    <${Alternatives} title=${`Gegen ${enemy} öfter`} list=${more} Icons=${ItemIcons} data=${data} tip="Anteil der Spiele mit diesem Item, verglichen mit allen Gegnern. Das zeigt, was andere hier kaufen, nicht, dass es öfter gewinnt." />
    <${Alternatives} title="Situativ" list=${situational} Icons=${ItemIcons} data=${data} reasons=${reasons}
      tip="Sonst seltene Items, die dein Champion gegen solche Gegner mindestens doppelt so oft kauft (geschätzt aus Ranked-Spielen ab Emerald). Das zeigt, was andere hier kaufen, nicht, dass es öfter gewinnt." />`;
}

/** Champions einer Seite als Parameter, sortiert: Die Reihenfolge der Picks soll keine neue Anfrage auslösen. */
const keysOf = (rows) => rows.map((r) => r.champion).sort((a, b) => a - b).join(',');

/** Runen, Skill-Reihenfolge, Startitems und Build gegen genau diesen Gegner (Lolalytics, 30 Tage). */
export function Advice({ lane, analysis, data, ready }) {
  const source = useStore((s) => s.dataSource);
  // Mit jedem weiteren Pick bleibt der alte Stand stehen, bis der neue da ist: Solange die Analyse lädt, gilt die letzte
  // Adresse weiter (ohne Adresse verwirft `useFetch` die Daten trotz `keep`).
  const url = useRef(null);
  if (ready) {
    url.current = `/api/stats/lane-advice?${queryString({ role: lane.role, ally: lane.ally, enemy: lane.enemy,
      allies: keysOf(analysis.allyChampions), enemies: keysOf(analysis.enemyChampions), laTier: source.tier, laRegion: source.region })}`;
  }
  const { data: advice, error } = useFetch(url.current, { keep: true });
  if (error) {
    return html`<p class="muted small" data-tip=${error.message || String(error)}>Runen und Skills für dieses Matchup sind gerade nicht verfügbar.</p>`;
  }
  if (!advice) {
    return html`<${Loading} text="Lade Runen und Skills …" />`;
  }
  const { keystone, page, standardPage, skills, starters, moreRunes, items } = advice;
  const enemy = data.championByKey.get(lane.enemy)?.name;
  const ids = (p) => [...p.primary, ...p.sub];
  const runes = page ? ids(page) : keystone?.best || [];
  // Ohne Seite bleibt der Vergleich beim Keystone.
  const usualRunes = page && standardPage ? ids(standardPage) : page ? runes : keystone?.standard || [];
  const newRunes = without(runes, usualRunes);
  const newStarters = starters ? without(starters.best, starters.standard) : [];
  const oldStarters = starters ? without(starters.standard, starters.best) : [];
  // Zwei feste Zeilen (Nutzerwunsch): In einer bräche es je Matchup an anderer Stelle um.
  return html`<div class="lane-advice"><div class="lane-advice-row">
    ${keystone ? html`<${AdviceItem} title="Runen" choice=${keystone}
      tip=${advice.assembled ? 'Zu diesem Keystone liefert Lolalytics keine fertige Seite. Die übrigen Runen sind die meistgespielten je Reihe, der Zweitbaum ist eine Näherung.' : undefined}
      instead=${newRunes.length ? html`<${RuneIcons} data=${data} ids=${without(usualRunes, runes)} size=${20} />` : null}>
      <${RuneIcons} data=${data} ids=${runes} size=${26} marked=${new Set(newRunes)} /><//>` : null}
    <${Alternatives} title=${`Gegen ${enemy} öfter`} list=${moreRunes} Icons=${RuneIcons} data=${data} tip="Anteil der Spiele mit dieser Rune, verglichen mit allen Gegnern. Das zeigt, was andere hier wählen, nicht, dass es öfter gewinnt." />
    ${skills ? html`<${AdviceItem} title="Skills maxen" choice=${skills}
      instead=${skills.changed ? html`<span class="muted small">${skillText(skills.standard)}</span>` : null}>
      <${SkillOrder} order=${skills.best} standard=${skills.standard} /><//>` : null}
    ${starters ? html`<${AdviceItem} title="Start" choice=${starters}
      instead=${oldStarters.length ? html`<${ItemIcons} data=${data} ids=${oldStarters} size=${20} />` : null}>
      <${ItemIcons} data=${data} ids=${starters.best} size=${26} marked=${new Set(newStarters)} /><//>` : null}
    </div>
    ${items ? html`<div class="lane-advice-row"><${ItemAdvice} items=${items} enemy=${enemy} data=${data} /></div>` : null}
  </div>`;
}
