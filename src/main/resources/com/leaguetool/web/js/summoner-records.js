// Summoner-Tab, Bereich „Rekorde“: Karte mit den besten Einzelspielen je Kategorie. Gerechnet wird nur aus den
// Match-Zeilen und den Zeitpunkten aus gespeicherten Timelines (`POST summoner/moments`). Umfang wie auf LeagueOfGraphs,
// dazu eigene Listen. Gewertet wird Summoner's Rift gegen Menschen im Modus-Filter, ohne Auswertungsfenster; andere Modi
// erscheinen nur als Hinweis, wenn sie den Platz 1 einer Liste übertreffen.
import { html, useEffect, useMemo, useState } from '/vendor/htm-preact.js';
import { api, percent, useAdvancedTips, useFetch, useStore } from './core.js';
import { Card, Img, Segmented } from './ui.js';
import { MatchDetail } from './summoner-match.js';
import { championName, duration } from './summoner-match-base.js';
import { reportUnexpected } from './errors.js';

const TOP = 5;
export const RIFT_QUEUES = new Set([400, 420, 430, 440, 480, 490, 700, 710]);
/** Custom Games und Coop vs. KI (830–890) zählen weder in den Listen noch im Hinweis. */
const CUSTOM_QUEUES = new Set([0, 3100, 3130]);
const isCoop = (queue) => queue >= 830 && queue <= 890;

const number = (value) => Math.round(value).toLocaleString('de-DE');
const fixed = (digits) => (value) => value.toLocaleString('de-DE', { minimumFractionDigits: digits, maximumFractionDigits: digits });
const share = (value) => percent(value, 1);
const playedAt = (m) => m.startedAt || m.endedAt;
const day = (m) => new Date(playedAt(m)).toLocaleDateString('de-DE', { day: '2-digit', month: '2-digit', year: 'numeric' });

// Fehlende Werte (alte Cache-Einträge) bleiben fehlend und zählen nie als 0.
const field = (key) => (m) => m[key];
const perMinute = (key) => (m) => (typeof m[key] === 'number' && m.durationSec > 0 ? (m[key] * 60) / m.durationSec : null);

/**
 * Eine Liste: `value(m)` (Zahl oder nichts), `show(v)` für die Zeile, `say(text)` für den Hinweis auf andere Modi;
 * `ascending` = kleinster Wert gewinnt.
 */
const list = (key, title, value, show, say, more = {}) => ({ key, title, value, show, say, ...more });
const counted = (key, title, noun = title) => list(key, title, field(key), number, (v) => `${v} ${noun}`);
/** Wert aus `records` der Match-Zeile; kennen nur Spiele, die seit der Einführung geladen wurden. */
const recorded = (key, title, noun = title, show = number) => list(key, title, (m) => m.records?.[key], show, (v) => `${v} ${noun}`,
  { source: 'records' });
/** Wert aus der Timeline. Kein Hinweis auf andere Modi: Dort gibt es den ersten Kill oder Drachen zu ganz anderen Zeiten. */
const moment = (key, title, show = duration, more = {}) => list(key, title, (m) => m.moments?.[key], show, (v) => v,
  { source: 'moments', riftOnly: true, ...more });
const earliest = (key, title) => moment(key, title, duration, { ascending: true });

/** Quellen, die nicht jedes Spiel hat: `has(m)` und der Text zur Abdeckung. */
const SOURCES = {
  records: { has: (m) => m.records, label: 'Spielen mit diesen Werten' },
  moments: { has: (m) => m.moments, label: 'Spielen mit geladener Timeline' },
  casts: { has: (m) => m.casts, label: 'Spielen mit Cast-Werten' },
};
const REFETCH = 'Sie sind erst nach einer neuen Abfrage da: dazu ein Konto einzeln abfragen; die Gesamtansicht aller Konten lädt nichts nach.';
const SOURCE_HELP = {
  records: REFETCH,
  casts: REFETCH,
  moments: 'Die Timeline lädt RiftLens für die neuesten 20 Spiele eigener Konten und Favoriten und für Spiele, die du aufklappst (nicht Swiftplay).',
};

const GROUPS = [
  {
    value: 'combat', label: 'Kampf', lists: [
      counted('kills', 'Kills'),
      counted('assists', 'Assists'),
      counted('deaths', 'Tode'),
      // Ohne Tod wird wie bei Riot durch 1 geteilt, sonst stünde jedes 0/0/1 ganz oben.
      list('kda', 'KDA', (m) => (m.kills + m.assists) / Math.max(1, m.deaths), fixed(2), (v) => `KDA ${v}`,
        { extra: (m) => `${m.kills} / ${m.deaths} / ${m.assists}` }),
      counted('soloKills', 'Solo-Kills'),
      recorded('spree', 'Killing Spree', 'Kills ohne Tod'),
      list('kp', 'Killbeteiligung', field('kp'), share, (v) => `${v} Killbeteiligung`),
      list('damage', 'Schaden an Champions', field('damage'), number, (v) => `${v} Schaden`),
      list('dpm', 'Schaden pro Minute', perMinute('damage'), number, (v) => `${v} Schaden pro Minute`),
      list('damageShare', 'Schadensanteil', field('damageShare'), share, (v) => `${v} Schadensanteil`),
      list('damageTaken', 'Erlittener Schaden', field('damageTaken'), number, (v) => `${v} erlittener Schaden`),
      recorded('crit', 'Größter kritischer Treffer', 'Schaden mit einem kritischen Treffer'),
      recorded('heal', 'Heilung'),
    ],
  },
  {
    value: 'multi', label: 'Mehrfachkills', lists: ['Pentakills', 'Quadrakills', 'Triplekills', 'Doublekills']
      .map((title, i) => list(title, title, (m) => m.multi?.[3 - i], number, (v) => `${v} ${title}`, { total: i === 0 })),
  },
  {
    value: 'farm', label: 'Farm und Gold', lists: [
      counted('cs', 'CS'),
      list('cspm', 'CS pro Minute', perMinute('cs'), fixed(2), (v) => `${v} CS pro Minute`),
      counted('gold', 'Gold'),
      list('gpm', 'Gold pro Minute', perMinute('gold'), number, (v) => `${v} Gold pro Minute`),
    ],
  },
  {
    value: 'vision', label: 'Vision', lists: [
      counted('vision', 'Vision Score'),
      list('vspm', 'Vision Score pro Minute', perMinute('vision'), fixed(2), (v) => `${v} Vision Score pro Minute`),
      counted('wardsPlaced', 'Platzierte Wards', 'platzierte Wards'),
      counted('wardsKilled', 'Zerstörte Wards', 'zerstörte Wards'),
      counted('controlWards', 'Control Wards'),
    ],
  },
  {
    value: 'objectives', label: 'Objectives', lists: [
      recorded('dragons', 'Getötete Drachen', 'getötete Drachen'),
      recorded('barons', 'Getötete Barons', 'getötete Barons'),
      earliest('dragon', 'Frühester erster Drache'),
      earliest('herald', 'Frühester erster Herald'),
      earliest('baron', 'Frühester erster Baron'),
    ],
  },
  {
    value: 'early', label: 'Spielbeginn', lists: [
      earliest('kill', 'Frühester erster Kill'),
      earliest('death', 'Frühester erster Tod'),
      moment('kills10', 'Kills bis Minute 10', number),
      moment('kills20', 'Kills bis Minute 20', number),
    ],
  },
  {
    value: 'game', label: 'Spiel', lists: [
      list('longest', 'Längstes Spiel', field('durationSec'), duration, (v) => v, { prefix: 'Länger', perGame: true }),
      list('fastest', 'Schnellster Sieg', (m) => (m.win ? m.durationSec : null), duration, (v) => v,
        { prefix: 'Schneller', ascending: true, perGame: true }),
      recorded('alive', 'Längste Zeit am Leben', 'am Leben', duration),
    ],
  },
  {
    value: 'casts', label: 'Fähigkeiten', lists: ['Q', 'W', 'E', 'R']
      .map((slot, i) => list(`casts${slot}`, `Meiste ${slot}-Casts`, (m) => m.casts?.[i], number, (v) => `${v} ${slot}-Casts`, { slot, source: 'casts' })),
  },
];

/** Alle Spiele mit einem Wert über 0, beste zuerst; bei Gleichstand steht das neuere oben. */
function ranking(matches, spec) {
  const entries = [];
  matches.forEach((m) => {
    const value = spec.value(m);
    if (value > 0) {
      entries.push({ m, value });
    }
  });
  const sign = spec.ascending ? 1 : -1;
  entries.sort((a, b) => sign * (a.value - b.value) || playedAt(b.m) - playedAt(a.m));
  if (!spec.perGame) {
    return entries;
  }
  // Werte des ganzen Spiels: zwei eigene Konten im selben Match zählen dort nur einmal.
  const seen = new Set();
  return entries.filter(({ m }) => !seen.has(m.matchId || m.id) && seen.add(m.matchId || m.id));
}

/** Name der Fähigkeit eines Champions (Champion-Details aus dem Antwort-Cache), bis dahin die Taste. */
function AbilityName({ champion, slot }) {
  const detail = useFetch(champion ? `/api/champions/${champion.id}/detail` : null);
  return detail.data?.abilities?.find((a) => a.slot === slot)?.name || slot;
}

/** Ein Platz eines Rekords; {@code top} (Platz 1) groß, die übrigen als flache Zeile. */
function RecordRow({ entry: { m, value }, spec, data, account, top, open, onClick }) {
  const advanced = useAdvancedTips();
  const champion = data.championByKey.get(m.championKey);
  const name = championName(data, m);
  return html`<button type="button" class=${`record-row ${top ? 'top ' : ''}${m.win ? 'win' : 'loss'}${open ? ' open' : ''}`} aria-expanded=${open} onClick=${onClick}>
    <${Img} src=${champion?.icon} size=${top ? 44 : 22} cls="round" alt=${name} tip=${advanced ? name : null} />
    <span class="record-value"><strong>${spec.show(value)}</strong>${spec.extra ? html`<small class="muted">${spec.extra(m)}</small>` : null}</span>
    <span class="record-outcome">${m.win ? 'Sieg' : 'Niederlage'}</span>
    ${spec.slot ? html`<span class="record-ability">${name} · <${AbilityName} champion=${champion} slot=${spec.slot} /></span>` : null}
    <small class="record-when muted">${m.mode} · ${day(m)}</small>
    ${account ? html`<small class="record-meta muted">${account}</small>` : null}
  </button>`;
}

const momentKey = (m) => `${m.matchId || m.id}:${m.championKey}`;
/** Höchstens so viele Matches je Anfrage, wie bei den Wertungen. */
const MOMENTS_PER_REQUEST = 1000;

/** Ergänzt `moments` (Zeitpunkte aus gespeicherten Timelines); lädt neu, wenn das Backend Timelines nachgeholt hat.
 * `matches` muss stabil sein (useMemo). Auch für den Spielstil. */
export function useMoments(matches, result) {
  const [moments, setMoments] = useState({});
  const version = useStore((s) => s.momentsVersion);
  useEffect(() => {
    let current = true;
    const profile = result.combined ? { combined: true } : { riotId: `${result.gameName}#${result.tagLine}`, platform: result.platform };
    const load = async () => {
      for (let start = 0; current && start < matches.length; start += MOMENTS_PER_REQUEST) {
        const part = matches.slice(start, start + MOMENTS_PER_REQUEST).map((m) => ({ id: m.matchId || m.id, champion: m.championKey }));
        const response = await api.post('/api/summoner/moments', { ...profile, matches: part });
        if (current) {
          setMoments((previous) => ({ ...previous, ...response.moments }));
        }
      }
    };
    load().catch(reportUnexpected); // ohne Antwort bleiben diese Listen leer
    return () => { current = false; };
  }, [matches, result, version]);
  return useMemo(() => matches.map((m) => (moments[momentKey(m)] ? { ...m, moments: moments[momentKey(m)] } : m)), [matches, moments]);
}

/**
 * @param result  angezeigtes Profil (alle Matches für den Hinweis auf andere Modi, Konten der Übersicht)
 * @param matches Matches der Modus-Auswahl (ohne Auswertungsfenster)
 * @param state   gemerkte Gruppe und aufgeklapptes Match ({@code { group, open: { list, id, tab } }})
 */
export function RecordsCard({ matches, result, data, state, onState, onSearch }) {
  const group = GROUPS.find((g) => g.value === state?.group) || GROUPS[0];
  const open = state?.open || null;
  const accounts = result.combined ? result.accounts : null;
  const rift = useMemo(() => matches.filter((m) => !m.remake && RIFT_QUEUES.has(m.queueId)), [matches]);
  const scored = useMoments(rift, result);
  const others = useMemo(() => result.matches.filter((m) => !m.remake && !RIFT_QUEUES.has(m.queueId)
    && !CUSTOM_QUEUES.has(m.queueId) && !isCoop(m.queueId)), [result]);
  const lists = useMemo(() => group.lists.map((spec) => {
    const entries = ranking(scored, spec);
    const first = entries[0];
    const other = first && !spec.riftOnly ? ranking(others, spec)[0] : null;
    const beats = other && (spec.ascending ? other.value < first.value : other.value > first.value);
    return {
      spec, entries: entries.slice(0, TOP), other: beats ? other : null,
      total: spec.total ? entries.reduce((sum, e) => sum + e.value, 0) : null,
    };
  }), [group, scored, others]);

  if (scored.length === 0) {
    return html`<${Card} title="Rekorde" cls="records">
      <p class="muted">Keine Rekorde in dieser Auswahl: Gewertet werden nur Spiele auf Summoner's Rift gegen Menschen.</p>
    <//>`;
  }
  const oldest = scored.reduce((a, b) => (playedAt(b) < playedAt(a) ? b : a));
  const sources = [...new Set(group.lists.map((spec) => spec.source).filter(Boolean))].map((key) => {
    const only = group.lists.filter((spec) => spec.source === key);
    return { key, games: scored.filter(SOURCES[key].has).length, titles: only.length < group.lists.length ? only.map((spec) => spec.title).join(', ') : '' };
  }).filter((source) => source.games < scored.length);
  // Konto nur in der Übersicht aller eigenen Konten, dort ohne den Tag.
  const accountOf = (m) => accounts?.[m.account]?.riotId.split('#')[0] || null;

  return html`<${Card} title="Rekorde" cls="records" aside=${html`<span class="muted">${scored.length} ${scored.length === 1 ? 'Spiel' : 'Spiele'} auf Summoner's Rift · ältestes vom ${day(oldest)}</span>`}>
    <div class="record-groups"><${Segmented} label="Rekord-Gruppe" value=${group.value} options=${GROUPS}
      onChange=${(value) => onState({ group: value, open: null })} /></div>
    ${sources.map((source) => html`<p class="muted small" key=${source.key}>${source.titles ? `${source.titles}: aus` : 'Aus'} ${source.games} von ${scored.length} ${SOURCES[source.key].label}. ${source.key === 'moments' || source.games === 0 ? SOURCE_HELP[source.key] : ''}</p>`)}
    <div class="record-grid">${lists.flatMap(({ spec, entries, other, total }) => {
      const shown = open?.list === spec.key ? entries.find((e) => e.m.id === open.id) : null;
      const column = html`<section class="record-list" key=${spec.key}>
        <h4>${spec.title}${total === null ? null : html`<small class="muted">gesamt ${number(total)}</small>`}</h4>
        ${entries.length === 0 ? html`<p class="muted record-none">–</p>` : entries.map((entry, rank) => html`<${RecordRow} key=${entry.m.id} top=${rank === 0}
          entry=${entry} spec=${spec} data=${data} account=${accountOf(entry.m)} open=${shown === entry}
          onClick=${() => onState({ group: group.value, open: shown === entry ? null : { list: spec.key, id: entry.m.id, tab: 'overview' } })} />`)}
        ${other ? html`<small class="record-other muted">${spec.prefix || 'Höher'} in ${other.m.mode}: ${spec.say(spec.show(other.value))} (${championName(data, other.m)}, ${day(other.m)})</small>` : null}
      </section>`;
      if (!shown) {
        return [column];
      }
      // Volle Kartenbreite unter der Reihe der Liste; die folgenden Listen füllen die Reihe auf (grid-auto-flow: dense).
      const { m } = shown;
      return [column, html`<div class="record-detail" key="detail">
        <div class="record-detail-head"><strong>${spec.title}: ${spec.show(shown.value)}</strong>
          <span class="muted">${championName(data, m)} · ${m.kills} / ${m.deaths} / ${m.assists} · ${m.mode} · ${day(m)}</span></div>
        <${MatchDetail} key=${m.id} id=${m.matchId || m.id} data=${data} onSearch=${onSearch} tab=${open.tab}
          onTab=${(tab) => onState({ group: group.value, open: { ...open, tab } })} />
      </div>`];
    })}</div>
  <//>`;
}
