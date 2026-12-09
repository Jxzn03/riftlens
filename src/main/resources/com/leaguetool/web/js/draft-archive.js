// Draft-Tab: Archiv-Ansicht mit Papierkorb und Fearless-Serien.
import { html, useState, useEffect, useMemo } from '/vendor/htm-preact.js';
import { store, useStore, api, number, toast, gamePatch, useAdvancedTips } from './core.js';
import { Icon, Img, Button, Select, Segmented, Empty, ErrorNote, Loading, Tag, confirmDialog } from './ui.js';
import { TEAM_SIZE, MAX_BANS, ARCHIVE_DELAY_MS, bumpDraftArchive, boardSlots } from './draft-base.js';
import { formatLabel, seriesFormatLabel, useFearless, maxGamesNote, editTitle, LabelEditor } from './draft-fearless.js';

const ARCHIVE_DATE = { dateStyle: 'short', timeStyle: 'short' };
/** Drafts je Seite in Archiv-Listen: Bei bis zu 1000 gespeicherten Drafts würde die ganze Liste Zehntausende Icons zeichnen. */
const ARCHIVE_PAGE = 50;

/** Knopf unter einer Liste, die nur die ersten `shown` von `total` Einträgen zeigt. */
function ShowMore({ shown, total, onMore }) {
  if (shown >= total) {
    return null;
  }
  return html`<button type="button" class="more-toggle" onClick=${onMore}>
    ${Math.min(ARCHIVE_PAGE, total - shown)} weitere anzeigen (${shown} von ${total})<span class="more-arrow" aria-hidden="true">▼</span>
  </button>`;
}
const patchLabel = (patch) => (patch ? `Patch ${gamePatch(patch)}` : ''); // Spiel-Patch wie im Client (16.23.1 → 26.23)

/** Ausgetauschte Champions zwischen zwei Drafts, wie `DraftArchive.changes` im Backend (vertauschte Seiten zählen nicht). */
export function draftChanges(a, b) {
  const missing = (from, to) => {
    const champions = new Set(from.map((s) => s.champion));
    return to.filter((s) => !champions.has(s.champion)).length;
  };
  return Math.min(missing(a.ally, b.ally) + missing(a.enemy, b.enemy), missing(a.ally, b.enemy) + missing(a.enemy, b.ally));
}

/**
 * Die zuletzt vollständigen Drafts aus dem lokalen Archiv. „Laden“ setzt den ganzen Draft aufs Brett, ein Klick auf
 * einen Champion lädt ihn ohne diesen Pick: „Beste Picks“ zeigt dann, was an seiner Stelle am stärksten gewesen wäre.
 */
export function Archive({ data, view, setView }) {
  const rev = useStore((s) => s.draftArchiveRev || 0);
  const advancedTips = useAdvancedTips();
  const [state, setState] = useState({ list: null, error: null });
  const [shown, setShown] = useState(ARCHIVE_PAGE);
  useEffect(() => {
    let active = true;
    api.get('/api/draft-archive').then((list) => active && setState({ list, error: null }))
      .catch((error) => active && setState((previous) => ({ ...previous, error })));
    return () => {
      active = false;
    };
  }, [rev]);

  const board = { ally: view.ally.filter(Boolean), enemy: view.enemy.filter(Boolean) };
  const boardComplete = board.ally.length === TEAM_SIZE && board.enemy.length === TEAM_SIZE;
  const fearlessState = useStore((s) => s.fearless);
  // Randfall: Ein voller Draft wurde archiviert, bevor die Serie startete, und ist dann auch deren Spiel 1.
  const seriesGames = useMemo(() => (fearlessState ? [...(fearlessState.active ? [fearlessState.active] : []), ...fearlessState.finished] : [])
    .flatMap((series) => series.games.map((game) => ({ series, game }))), [fearlessState]);
  // Passendes Serienspiel je gezeigtem Eintrag, einmal je Liste und Serienstand statt je Rendern und Verwendung.
  const seriesMatch = useMemo(() => new Map((state.list?.entries || []).slice(0, shown).map((entry) =>
    [entry.id, seriesGames.find(({ game }) => draftChanges(entry, game) === 0) || null])), [state.list, seriesGames, shown]);
  const matchOf = (entry) => (seriesMatch.has(entry.id) ? seriesMatch.get(entry.id)
    : seriesGames.find(({ game }) => draftChanges(entry, game) === 0) || null);
  const fearlessBadge = (entry) => {
    const match = matchOf(entry);
    if (!match) {
      return null;
    }
    const { series, game } = match;
    const name = series.label ? `„${series.label}“` : `der Serie vom ${new Date(series.startedAt).toLocaleString('de-DE', ARCHIVE_DATE)}`;
    // Klick springt zum Spiel unter „Archiv › Fearless“.
    return html`<button type="button" class="tag fearless"
      data-tip=${`Game ${game.number} ${name} (${formatLabel(series.format)}): unter „Fearless“ öffnen`}
      onClick=${() => setView({ archiveMode: 'series', seriesFocus: { seriesId: series.id, game: game.number } })}>
      <${Icon} name="lock" size=${11} />${series.label ? html`<span class="tag-text">${series.label}</span><span>·</span>` : null}<span class="tag-fixed">Game ${game.number} (Fearless)</span>
    </button>`;
  };

  const setResult = (entry, result) => {
    api.put(`/api/draft-archive/${entry.id}`, { result }).then((next) => setState({ list: next, error: null }))
      .catch((error) => setState((previous) => ({ ...previous, error })));
  };
  // Gehört der Draft zu einem Fearless-Game, gilt dessen Ergebnis (dort geändert); sonst das eigene, per Klick wechselnd.
  const resultDot = (entry) => {
    const match = matchOf(entry);
    if (!match) {
      return html`<${ResultDot} result=${entry.result} advancedTips=${advancedTips} onChange=${(result) => setResult(entry, result)} />`;
    }
    const result = sameSides(entry, match.game) ? match.game.result : flipResult(match.game.result);
    return html`<${ResultDot} result=${result} advancedTips=${advancedTips}
      tip=${result ? `${RESULT_LABEL[result]} (aus Fearless-Game ${match.game.number}, dort änderbar)` : null} />`;
  };

  const load = (entry, without) => {
    // Gemerkt, damit spätere Rollen-Änderungen diesen Eintrag überschreiben können (nur bei gleichen Champions).
    // Die beim Speichern gemerkte eigene Rolle zeigt deine Bilanz am Lane-Gegner (`ownRoleOf`).
    const loadedDraft = { id: entry.id, ally: entry.ally, enemy: entry.enemy, ownRole: entry.ownRole || null };
    // Ein Spiel einer Fearless-Serie (gleiche zehn Champions) lädt wie unter „Fearless“ mit den Sperren der Spiele davor.
    const match = matchOf(entry);
    if (match) {
      const context = seriesGameContext(match.series, match.game);
      setView({ ...boardPatch(entry, data, without), loadedDraft, fearlessContext: context });
      toast(seriesGameToast(context, without, data));
      return;
    }
    setView({ ...boardPatch(entry, data, without), loadedDraft });
    toast(without ? `Draft ohne ${data.championByKey.get(without.champion).name} geladen` : 'Draft aus dem Archiv geladen');
  };

  const remove = async (entry) => {
    if (!(await confirmDialog({ title: 'Draft in den Papierkorb legen?', icon: 'trash', confirmLabel: 'In den Papierkorb',
      message: `Er bleibt ${state.list?.trashDays || 7} Tage im Papierkorb und lässt sich bis dahin wiederherstellen.` }))) {
      return;
    }
    api.del(`/api/draft-archive/${entry.id}`).then((next) => {
      setState({ list: next, error: null });
      toast('Draft im Papierkorb');
    }).catch((error) => setState((previous) => ({ ...previous, error })));
  };
  const restore = (item) => api.post(`/api/draft-archive/${item.id}/restore`).then((next) => {
    setState({ list: next, error: null });
    toast('Draft wiederhergestellt');
  }).catch((error) => setState((previous) => ({ ...previous, error })));
  const purge = async (item) => {
    if (!(await confirmDialog({ title: 'Draft endgültig löschen?', danger: true, confirmLabel: 'Endgültig löschen',
      message: 'Er wird aus dem Papierkorb entfernt. Das lässt sich nicht rückgängig machen.' }))) {
      return;
    }
    api.del(`/api/draft-archive/trash/${item.id}`).then((next) => setState({ list: next, error: null }))
      .catch((error) => setState((previous) => ({ ...previous, error })));
  };
  const emptyTrash = async () => {
    const n = state.list?.trash?.length || 0;
    if (!(await confirmDialog({ title: 'Papierkorb leeren?', danger: true, confirmLabel: 'Papierkorb leeren',
      message: `${n === 1 ? 'Ein Draft wird' : `${n} Drafts werden`} endgültig gelöscht. Das lässt sich nicht rückgängig machen.` }))) {
      return;
    }
    api.del('/api/draft-archive/trash').then((next) => {
      setState({ list: next, error: null });
      toast('Papierkorb geleert');
    }).catch((error) => setState((previous) => ({ ...previous, error })));
  };

  const mode = view.archiveMode === 'series' ? 'series' : 'drafts';
  const switcher = html`<${Segmented} label="Archiv" value=${mode} onChange=${(archiveMode) => setView({ archiveMode })}
    options=${[{ value: 'drafts', label: 'Drafts' }, { value: 'series', label: 'Fearless' }]} />`;
  if (mode === 'series') {
    return html`<div class="draft-archive">${switcher}<${SeriesList} data=${data} view=${view} setView=${setView} /></div>`;
  }
  const { list, error } = state;
  if (!list) {
    return error ? html`<${ErrorNote} prefix="Archiv nicht verfügbar" error=${error} />` : html`<${Loading} />`;
  }
  return html`<div class="draft-archive">
    ${switcher}
    ${advancedTips ? html`<p class="muted small draft-archive-note">
      Die letzten ${list.limit} vollständigen Drafts, nur lokal auf diesem Gerät gespeichert (Anzahl in den Einstellungen).
      Ein Draft kommt hinzu, sobald alle zehn Champions feststehen und ${ARCHIVE_DELAY_MS / 1000} Sekunden unverändert bleiben.
      Weicht er von einem gespeicherten in weniger als ${list.minChanges} Champions ab, gilt er als Variante und wird nicht
      gespeichert. Klick auf einen Champion lädt den Draft ohne ihn: „Beste Picks“ zeigt dann, was an seiner Stelle am
      stärksten gewesen wäre.
    </p>` : null}
    ${error ? html`<${ErrorNote} prefix="Aktion fehlgeschlagen" error=${error} />` : null}
    ${list.entries.length === 0
      ? html`<${Empty} title="Noch keine Drafts im Archiv">Vollständige Drafts erscheinen hier automatisch.<//>`
      : html`<ul class="draft-archive-list">
        ${list.entries.slice(0, shown).map((entry) => html`<${ArchiveEntry} key=${entry.id} entry=${entry} data=${data} advancedTips=${advancedTips}
          badge=${fearlessBadge(entry)} result=${resultDot(entry)}
          current=${boardComplete && draftChanges(entry, board) === 0} onLoad=${load} onRemove=${remove} />`)}
      </ul>
      <${ShowMore} shown=${shown} total=${list.entries.length} onMore=${() => setShown(shown + ARCHIVE_PAGE)} />`}
    ${list.trash && list.trash.length ? html`<${TrashSection} items=${list.trash} data=${data} days=${list.trashDays || 7}
      noun="Drafts" storeKey="draftTrashOpen" title=${(item) => new Date(item.savedAt).toLocaleString('de-DE', ARCHIVE_DATE)}
      body=${TrashedDraft} onRestore=${restore} onPurge=${purge} onEmpty=${emptyTrash} />` : null}
  </div>`;
}

const DAY_MS = 24 * 60 * 60 * 1000;

/** „noch 6 Tage“ bis zum endgültigen Löschen. */
function remainingText(expiresAt) {
  const days = Math.ceil((Date.parse(expiresAt) - Date.now()) / DAY_MS);
  return days <= 1 ? 'läuft heute ab' : `noch ${days} Tage`;
}

/** Kleine, ausgegraute Champion-Icons eines Teams für den Papierkorb. */
function trashIcons(team, data) {
  return team.map((slot) => {
    const champion = data.championByKey.get(slot.champion);
    return champion ? html`<${Img} key=${slot.champion} src=${champion.icon} size=${26} alt=${champion.name} />` : null;
  });
}

/** Papierkorb-Inhalt eines Drafts: beide Teams. */
function TrashedDraft({ item, data }) {
  return html`<div class="draft-archive-teams">
    <div class="draft-archive-team ally" aria-label="Dein Team">${trashIcons(item.ally, data)}</div>
    <span class="muted small">vs</span>
    <div class="draft-archive-team enemy" aria-label="Gegner">${trashIcons(item.enemy, data)}</div>
  </div>`;
}

/** Papierkorb-Inhalt einer Serie: Format, Spiele, Stand und die Picks deines Teams je Spiel. */
function TrashedSeries({ item, data }) {
  const score = item.wins + item.losses > 0 ? ` · ${item.wins}:${item.losses}` : '';
  return html`<div class="draft-trash-series">
    <span class="muted small">${seriesFormatLabel(item)} · ${item.games.length} ${item.games.length === 1 ? 'Game' : 'Games'}${score}</span>
    <div class="draft-trash-games">
      ${item.games.map((game) => html`<div key=${game.number} class="draft-archive-team ally" data-tip=${`Game ${game.number}, dein Team`}>
        ${trashIcons(game.ally, data)}</div>`)}
    </div>
  </div>`;
}

/**
 * Papierkorb (Drafts oder Fearless-Serien): Gelöschtes bleibt `days` Tage wiederherstellbar, danach räumt das Backend
 * es automatisch auf. Einklappbar (nur für die Sitzung, je `storeKey`), anfangs zu. `title` und `body` liefern Titel
 * und Inhalt eines Eintrags.
 */
function TrashSection({ items, data, days, noun, storeKey, title, body: Body, onRestore, onPurge, onEmpty }) {
  const open = useStore((s) => Boolean(s[storeKey]));
  return html`<section class="draft-trash" aria-label="Papierkorb">
    <div class="draft-trash-head">
      <button type="button" class="draft-trash-toggle" aria-expanded=${open} onClick=${() => store.set({ [storeKey]: !open })}>
        <${Icon} name="trash" size=${14} /><span>Papierkorb</span><span class="muted small">${items.length}</span>
        <span class=${`draft-locks-chevron ${open ? 'open' : ''}`}><${Icon} name="chevron" size=${14} /></span>
      </button>
      <span class="muted small">Gelöschte ${noun} bleiben ${days} Tage wiederherstellbar und werden danach automatisch entfernt.</span>
      ${open ? html`<${Button} kind="ghost" icon="trash" onClick=${onEmpty}>Papierkorb leeren<//>` : null}
    </div>
    ${open ? html`<ul class="draft-trash-list">
      ${items.map((item) => html`<li key=${item.id} class="draft-trash-entry">
        <div class="draft-archive-meta">
          <strong class="draft-trash-title">${title(item)}</strong>
          <span class="muted small" data-tip=${`Endgültig gelöscht am ${new Date(item.expiresAt).toLocaleString('de-DE', ARCHIVE_DATE)}`}>
            ${remainingText(item.expiresAt)}</span>
        </div>
        <${Body} item=${item} data=${data} />
        <div class="draft-archive-actions">
          <${Button} icon="undo" onClick=${() => onRestore(item)}>Wiederherstellen<//>
          <${Button} icon="trash" kind="icon" title="Endgültig löschen" onClick=${() => onPurge(item)} />
        </div>
      </li>`)}
    </ul>` : null}
  </section>`;
}

/** Sitzungs-Kontext eines geladenen Serienspiels: Picks beider Teams aus den Spielen davor sind gesperrt. */
function seriesGameContext(series, game) {
  const locked = series.games.filter((g) => g.number < game.number)
    .flatMap((g) => [...g.ally, ...g.enemy].map((s) => ({ champion: s.champion, game: g.number })));
  return { seriesId: series.id, label: series.label, game: game.number, locked };
}

const seriesGameToast = (context, without, data) => (without
  ? `Game ${context.game} ohne ${data.championByKey.get(without.champion).name} geladen, mit ${context.locked.length} Sperren`
  : `Game ${context.game} geladen, mit ${context.locked.length} Sperren`);

/** Brett-Stand eines gespeicherten Drafts; `without` lädt ihn ohne einen Pick („Beste Picks“ für dessen Platz). */
function boardPatch(entry, data, without = null) {
  const skip = (team) => (without && without.team === team ? without.champion : null);
  const patch = {
    ally: boardSlots(entry.ally, data, skip('ally')), enemy: boardSlots(entry.enemy, data, skip('enemy')),
    bans: entry.bans.filter((key) => data.championByKey.has(key)).slice(0, MAX_BANS), picker: null, fearlessContext: null, loadedDraft: null,
    // Ganzer Draft: die Analyse. Ohne einen Pick: die besten Picks für diese Seite und, wenn bekannt, seine Rolle.
    tab: without ? 'picks' : 'analysis',
  };
  if (without) {
    const removed = entry[without.team].find((s) => s.champion === without.champion);
    patch.side = without.team;
    patch.role = removed && removed.role ? removed.role : '';
  }
  return patch;
}

const RESULT_LABEL = { WIN: 'Sieg', LOSS: 'Niederlage' };
/** Ergebnis eines Serienspiels nachträglich ändern (Sicht „Dein Team“); leer = kein Ergebnis. */
const RESULT_OPTIONS = [{ value: '', label: 'Ohne Ergebnis' }, ...Object.entries(RESULT_LABEL).map(([value, label]) => ({ value, label }))];
/** So lange bleibt ein angesprungenes Serienspiel hervorgehoben. */
const FOCUS_MS = 2500;
const seriesGameId = (seriesId, game) => `fearless-${seriesId}-${game}`;

/**
 * Laufende und beendete Fearless-Serien mit ihren Spielen. Laden und der Klick auf einen Champion wirken wie im Archiv,
 * zusätzlich gelten die Sperren, die in diesem Spiel galten (Picks der Spiele davor).
 */
function SeriesList({ data, view, setView }) {
  const fearless = useFearless();
  const advancedTips = useAdvancedTips();
  const [renaming, setRenaming] = useState(null);
  // Serie, für die gerade ein Draft zum Hinzufügen gewählt wird („+“ im Kopf).
  const [adding, setAdding] = useState(null);
  const { state } = fearless;
  // Sprung aus dem Etikett unter „Drafts“: zum Spiel scrollen, kurz hervorheben, dann vergessen.
  const focus = view.seriesFocus || null;
  // Klappstand je Serie (nur Sitzung); ohne Eintrag sind die laufende und die neueste Serie offen.
  const openState = useStore((s) => s.fearlessSeriesOpen) || {};
  const setOpen = (id, open) => store.set({ fearlessSeriesOpen: { ...(store.get().fearlessSeriesOpen || {}), [id]: open } });
  useEffect(() => {
    if (!focus || !state) {
      return undefined;
    }
    // Das Ziel eines Sprungs muss aufgeklappt sein, bevor gescrollt wird.
    if (!(store.get().fearlessSeriesOpen || {})[focus.seriesId]) {
      setOpen(focus.seriesId, true);
    }
    const scroll = setTimeout(() => document.getElementById(seriesGameId(focus.seriesId, focus.game))
      ?.scrollIntoView({ block: 'center', behavior: 'smooth' }), 50);
    const timer = setTimeout(() => setView({ seriesFocus: null }), FOCUS_MS);
    return () => {
      clearTimeout(scroll);
      clearTimeout(timer);
    };
  }, [focus?.seriesId, focus?.game, Boolean(state)]);
  if (!state) {
    return html`<${Loading} />`;
  }
  const list = [...(state.active ? [state.active] : []), ...state.finished];
  const seriesName = (series) => (series.label ? `„${series.label}“` : 'Die Serie');
  // Gleiche Drafts unter „Drafts“ gehen mit in den Papierkorb und kommen mit zurück: die Liste dort neu laden.
  const draftsChanged = bumpDraftArchive;
  const alsoDrafts = (n, verb) => (n ? `, ${n === 1 ? 'ein Draft' : `${n} Drafts`} unter „Drafts“ ${verb}` : '');
  const restore = (item) => fearless.restore(item.id).then((next) => {
    if (next) {
      draftsChanged();
      toast(`${seriesName(item)} wiederhergestellt${alsoDrafts(next.draftsRestored, 'ebenfalls')}`);
    }
  });
  const purge = async (item) => {
    if (await confirmDialog({ title: 'Serie endgültig löschen?', danger: true, confirmLabel: 'Endgültig löschen',
      message: `${seriesName(item)} wird mit ${item.games.length === 1 ? 'ihrem Game' : `allen ${item.games.length} Games`} aus dem Papierkorb entfernt. Das lässt sich nicht rückgängig machen.` })) {
      fearless.purge(item.id);
    }
  };
  const emptyTrash = async () => {
    const n = state.trash?.length || 0;
    if (await confirmDialog({ title: 'Papierkorb leeren?', danger: true, confirmLabel: 'Papierkorb leeren',
      message: `${n === 1 ? 'Ein Eintrag wird' : `${n} Einträge werden`} endgültig gelöscht. Das lässt sich nicht rückgängig machen.` })) {
      fearless.emptyTrash().then((next) => next && toast('Papierkorb geleert'));
    }
  };
  const trash = state.trash && state.trash.length ? html`<${TrashSection} items=${state.trash} data=${data} days=${state.trashDays || 7}
    noun="Serien" storeKey="fearlessTrashOpen" body=${TrashedSeries}
    title=${(item) => item.label || `Serie vom ${new Date(item.startedAt).toLocaleDateString('de-DE', { dateStyle: 'short' })}`}
    onRestore=${restore} onPurge=${purge} onEmpty=${emptyTrash} />` : null;
  if (list.length === 0) {
    return html`<div class="draft-series-list">
      <${Empty} title="Noch keine Fearless-Serien">Eine Serie erscheint hier, sobald ihr erstes Game abgeschlossen ist.<//>
      ${trash}
    </div>`;
  }
  const board = { ally: view.ally.filter(Boolean), enemy: view.enemy.filter(Boolean) };
  const boardComplete = board.ally.length === TEAM_SIZE && board.enemy.length === TEAM_SIZE;
  const context = view.fearlessContext;

  const loadGame = (series, game, without) => {
    const context = seriesGameContext(series, game);
    setView({ ...boardPatch(game, data, without), fearlessContext: context });
    toast(seriesGameToast(context, without, data));
  };
  const rename = (series, label, maxGames) => fearless.rename(series.id, label, maxGames).then((next) => {
    if (next) {
      setRenaming(null);
      const note = maxGamesNote(next, series, maxGames);
      if (note) {
        toast(note);
      }
    }
  });
  // Verwechselte Reihenfolge korrigieren: Spiel um eine Stelle verschieben, die Nummern laufen danach wieder ab 1.
  const move = (series, number, step) => {
    const order = series.games.map((g) => g.number);
    const from = number - 1;
    const to = from + step;
    [order[from], order[to]] = [order[to], order[from]];
    fearless.reorder(series.id, order).then((next) => {
      if (!next) {
        return;
      }
      // Ein geladenes Spiel dieser Serie trüge sonst Nummer und Sperren der alten Reihenfolge.
      setView({ seriesFocus: { seriesId: series.id, game: to + 1 },
        ...(view.fearlessContext?.seriesId === series.id ? { fearlessContext: null } : {}) });
      toast(`Game ${number} ist jetzt Game ${to + 1}`);
    });
  };
  // Auch die laufende Serie (z. B. versehentlich gestartet): Sie endet dabei, ohne Spiel wird sie ohne Papierkorb verworfen.
  const remove = async (series) => {
    const running = !series.endedAt;
    if (running && series.games.length === 0) {
      if (await confirmDialog({ title: 'Serie löschen?', icon: 'trash', confirmLabel: 'Löschen',
        message: `${seriesName(series)} hat noch kein Game und wird verworfen. Es gibt danach keine Fearless-Sperren mehr.` })) {
        fearless.remove(series.id).then((next) => next && toast('Fearless-Serie gelöscht'));
      }
      return;
    }
    if (await confirmDialog({ title: 'Serie in den Papierkorb legen?', icon: 'trash', confirmLabel: 'In den Papierkorb',
      message: `${seriesName(series)} ${running ? 'endet und ' : ''}bleibt mit allen Games ${state.trashDays || 7} Tage im Papierkorb und lässt sich bis dahin wiederherstellen. Gleiche Drafts unter „Drafts“ gehen mit.` })) {
      fearless.remove(series.id).then((next) => {
        if (next) {
          draftsChanged();
          toast(`Serie im Papierkorb${alsoDrafts(next.draftsMoved, 'ebenfalls')}`);
        }
      });
    }
  };
  // Ergebnis korrigieren: Ist eine beendete Serie danach nicht mehr entschieden (z. B. 2:0 → 1:1), läuft sie wieder.
  const setResult = (series, game, value) => fearless.setResult(series.id, game.number, value || null).then((next) => {
    if (!next) {
      return;
    }
    const label = value ? RESULT_LABEL[value] : 'kein Ergebnis';
    if (next.reopened) {
      toast(`Game ${game.number}: ${label}. Die Serie ist nicht mehr entschieden und läuft wieder`);
    } else if (next.reopenBlocked) {
      toast(`Game ${game.number}: ${label}. Die Serie ist nicht mehr entschieden, bleibt aber beendet, weil schon eine andere läuft`);
    } else if (!series.endedAt && next.ended) {
      toast(`Game ${game.number}: ${label}. Die Serie ist damit entschieden und beendet`);
    } else {
      toast(`Game ${game.number}: ${label}`);
    }
  });
  // Falsch zugeordnetes Spiel aus der Serie lösen (x): ohne Papierkorb, der Draft bleibt unter „Drafts“ und wird dort
  // bei Bedarf gelöscht.
  const removeGame = async (series, game) => {
    if (!(await confirmDialog({ title: `Game ${game.number} aus der Serie entfernen?`, icon: 'x', confirmLabel: 'Entfernen',
      message: 'Die übrigen Games rücken nach, seine Sperren fallen weg. Der Draft bleibt unter „Drafts“ und lässt sich dort löschen oder mit „+“ an der Serie wieder hinzufügen.' }))) {
      return;
    }
    fearless.removeGame(series.id, game.number).then((next) => {
      if (next) {
        // Nummern und Sperren eines geladenen Spiels dieser Serie stimmen danach nicht mehr.
        if (view.fearlessContext?.seriesId === series.id) {
          setView({ fearlessContext: null });
        }
        if (next.draftRecreated) {
          draftsChanged();
        }
        toast(`Game ${game.number} aus der Serie entfernt, der Draft ${next.draftRecreated ? 'ist wieder' : 'bleibt'} unter „Drafts“`);
      }
    });
  };
  // Draft aus „Drafts“ als letztes Spiel nachtragen (z. B. nach versehentlichem Entfernen), solange die Serie nicht voll ist.
  const addDraft = (series, entry) => fearless.addDraftTo(series.id, entry.id).then((next) => {
    if (!next) {
      return;
    }
    setAdding(null);
    setOpen(series.id, true);
    setView({ seriesFocus: { seriesId: series.id, game: next.game },
      ...(view.fearlessContext?.seriesId === series.id ? { fearlessContext: null } : {}) });
    toast(`Als Game ${next.game} hinzugefügt${next.ended ? ', die Serie ist damit voll und beendet' : ''}; die Pfeile schieben es an die richtige Stelle`);
  });
  const reopen = async () => {
    const filled = view.ally.some(Boolean) || view.enemy.some(Boolean) || view.bans.length > 0;
    if (!(await confirmDialog({ title: 'Serie wieder öffnen?', icon: 'undo', confirmLabel: 'Wieder öffnen',
      message: `Ihr letztes Game wird zurückgenommen${filled ? ', sein Draft ersetzt das aktuelle Brett' : ' und kommt aufs Brett'}.` }))) {
      return;
    }
    fearless.undo().then((next) => {
      if (next && next.undone) {
        setView({ ...boardPatch(next.undone, data), tab: 'picks' });
        toast(`Serie läuft wieder, Game ${next.undone.number} ist zurück auf dem Brett`);
      }
    });
  };

  return html`<div class="draft-series-list">
    ${fearless.error ? html`<${ErrorNote} prefix="Aktion fehlgeschlagen" error=${fearless.error} />` : null}
    ${list.map((series, index) => {
      const running = !series.endedAt;
      const date = new Date(series.startedAt).toLocaleString('de-DE', ARCHIVE_DATE);
      const score = series.wins + series.losses > 0 ? ` · ${series.wins}:${series.losses}` : '';
      // Nur die zuletzt beendete Serie lässt sich wieder öffnen, und nur, wenn gerade keine läuft.
      const reopenable = !state.active && index === 0 && !running;
      // Das einzige Spiel einer beendeten Serie entfernt man mit der Serie.
      const removable = running || series.games.length > 1;
      const full = series.games.length >= series.maxGames;
      const open = openState[series.id] ?? (running || index === 0 || (Boolean(focus) && focus.seriesId === series.id));
      return html`<section key=${series.id} class=${`draft-series ${running ? 'running' : ''} ${open ? 'open' : 'collapsed'}`}>
        <header class="draft-series-head">
          <button type="button" class="draft-series-toggle" aria-expanded=${open}
            aria-label=${`${series.label || `Serie vom ${date}`} ${open ? 'einklappen' : 'aufklappen'}`} onClick=${() => setOpen(series.id, !open)}>
            <span class=${`draft-locks-chevron ${open ? 'open' : ''}`}><${Icon} name="chevron" size=${16} /></span>
          </button>
          ${renaming === series.id
            ? html`<${LabelEditor} series=${series} maxLength=${state.maxLabelLength || 60}
              onSave=${(label, maxGames) => rename(series, label, maxGames)} onCancel=${() => setRenaming(null)} />`
            : html`<div class="draft-fearless-head">
              <strong class="draft-fearless-title">${series.label || `Serie vom ${date}`}</strong>
              <${Button} icon="edit" kind="ghost" title=${editTitle(series)} onClick=${() => setRenaming(series.id)} />
            </div>`}
          <span class="muted small">${seriesFormatLabel(series)} · ${series.games.length} ${series.games.length === 1 ? 'Game' : 'Games'}${score}${series.label ? ` · ${date}` : ''}</span>
          ${running ? html`<${Tag}>Läuft<//>` : null}
          <div class="draft-archive-actions">
            ${reopenable ? html`<${Button} icon="undo" kind="icon" title="Wieder öffnen, letztes Game zurücknehmen" onClick=${reopen}
              tip=${advancedTips ? 'Für ein falsch eingetragenes letztes Game oder Ergebnis' : undefined} />` : null}
            <${Button} icon="plus" kind="icon" disabled=${full || fearless.busy}
              title=${full ? `Serie ist voll (${series.games.length} von ${series.maxGames} Games)` : 'Game aus „Drafts“ hinzufügen'}
              onClick=${() => setAdding(adding === series.id ? null : series.id)}
              tip=${advancedTips && !full ? 'Z. B. ein versehentlich entferntes Game; es kommt ans Ende, ohne Ergebnis' : undefined} />
            <${Button} icon="trash" kind="icon" title=${running && series.games.length === 0 ? 'Serie löschen' : 'Serie in den Papierkorb'}
              onClick=${() => remove(series)} disabled=${fearless.busy} />
          </div>
        </header>
        ${adding === series.id && !full ? html`<${AddGamePicker} series=${series} allSeries=${list} data=${data} busy=${fearless.busy}
          onAdd=${(entry) => addDraft(series, entry)} onClose=${() => setAdding(null)} />` : null}
        ${!open ? null : series.games.length === 0 ? html`<p class="muted small">Noch kein Game abgeschlossen.</p>` : html`<ul class="draft-archive-list">
          ${series.games.map((game) => html`<${ArchiveEntry} key=${game.number} data=${data} advancedTips=${advancedTips}
            domId=${seriesGameId(series.id, game.number)} focus=${Boolean(focus) && focus.seriesId === series.id && focus.game === game.number}
            entry=${{ ...game, savedAt: game.playedAt }} heading=${`Game ${game.number}`} result=${html`<${ResultDot} result=${game.result} advancedTips=${advancedTips} />`}
            badge=${html`<${Select} label=${`Ergebnis von Game ${game.number}`} cls="draft-result-select" value=${game.result || ''}
              options=${RESULT_OPTIONS} onChange=${(value) => setResult(series, game, value)} />`}
            current=${boardComplete && Boolean(context) && context.seriesId === series.id && context.game === game.number && draftChanges(game, board) === 0}
            actions=${html`${removable ? html`<${Button} icon="x" kind="icon" title=${`Game ${game.number} aus der Serie entfernen`}
              disabled=${fearless.busy} onClick=${() => removeGame(series, game)}
              tip=${advancedTips ? 'Für ein falsch zugeordnetes Game: nur aus der Serie, der Draft bleibt unter „Drafts“' : undefined} />` : null}
            ${series.games.length > 1 ? html`<div class="draft-move" role="group" aria-label=${`Game ${game.number} verschieben`}>
              <${Button} icon="up" kind="icon" title=${`Game ${game.number} nach vorn`} disabled=${fearless.busy || game.number === 1}
                onClick=${() => move(series, game.number, -1)} tip=${advancedTips ? 'Bei verwechselter Reihenfolge: Sperren je Game folgen der neuen Reihenfolge' : undefined} />
              <${Button} icon="down" kind="icon" title=${`Game ${game.number} nach hinten`} disabled=${fearless.busy || game.number === series.games.length}
                onClick=${() => move(series, game.number, 1)} />
            </div>` : null}`}
            onLoad=${(entry, without) => loadGame(series, game, without)} />`)}
        </ul>`}
      </section>`;
    })}
    ${trash}
  </div>`;
}

/**
 * Auswahl für „+“ an einer Serie: Drafts aus „Drafts“, die zu keiner Serie gehören und keinen hier schon gespielten
 * Champion enthalten. Der gewählte kommt als letztes Spiel ohne Ergebnis dazu.
 */
function AddGamePicker({ series, allSeries, data, busy, onAdd, onClose }) {
  const [state, setState] = useState({ list: null, error: null });
  useEffect(() => {
    let active = true;
    api.get('/api/draft-archive').then((list) => active && setState({ list, error: null }))
      .catch((error) => active && setState({ list: null, error }));
    return () => {
      active = false;
    };
  }, []);
  const { list, error } = state;
  const [shown, setShown] = useState(ARCHIVE_PAGE);
  const body = () => {
    if (error) {
      return html`<${ErrorNote} prefix="Drafts nicht verfügbar" error=${error} />`;
    }
    if (!list) {
      return html`<${Loading} />`;
    }
    const taken = new Set(series.games.flatMap((g) => [...g.ally, ...g.enemy].map((s) => s.champion)));
    const seriesGames = allSeries.flatMap((s) => s.games);
    const fits = list.entries.filter((entry) => !seriesGames.some((game) => draftChanges(entry, game) === 0)
      && ![...entry.ally, ...entry.enemy].some((s) => taken.has(s.champion)));
    if (fits.length === 0) {
      return html`<p class="muted small">Kein passender Draft unter „Drafts“. Es fehlen Drafts, die schon zu einer Serie gehören
        oder einen hier schon gespielten Champion enthalten.</p>`;
    }
    const team = (slots) => slots.map((slot) => {
      const champion = data.championByKey.get(slot.champion);
      return champion ? html`<${Img} key=${slot.champion} src=${champion.icon} size=${30} alt=${champion.name} />` : null;
    });
    return html`<ul class="draft-archive-list">
      ${fits.slice(0, shown).map((entry) => html`<li key=${entry.id} class="draft-archive-entry">
        <div class="draft-archive-meta">
          <strong>${new Date(entry.savedAt).toLocaleString('de-DE', ARCHIVE_DATE)}</strong>
          <span class="muted small">${patchLabel(entry.patch)}</span>
        </div>
        <div class="draft-archive-teams">
          <div class="draft-archive-team ally" aria-label="Dein Team">${team(entry.ally)}</div>
          <span class="muted small">vs</span>
          <div class="draft-archive-team enemy" aria-label="Gegner">${team(entry.enemy)}</div>
        </div>
        <div class="draft-archive-bans"></div>
        <div class="draft-archive-actions">
          <${Button} icon="plus" disabled=${busy} onClick=${() => onAdd(entry)}>Als Game ${series.nextGame}<//>
        </div>
      </li>`)}
    </ul>
    <${ShowMore} shown=${shown} total=${fits.length} onMore=${() => setShown(shown + ARCHIVE_PAGE)} />`;
  };
  return html`<div class="draft-series-add" role="region" aria-label="Game hinzufügen">
    <div class="draft-series-add-head">
      <strong>Game aus „Drafts“ hinzufügen</strong>
      <span class="muted small">${series.games.length} von ${series.maxGames} Games</span>
      <${Button} icon="x" kind="icon" title="Schließen" onClick=${onClose} />
    </div>
    ${body()}
  </div>`;
}

const NEXT_RESULT = { '': 'WIN', WIN: 'LOSS', LOSS: '' };
const flipResult = (result) => (result === 'WIN' ? 'LOSS' : result === 'LOSS' ? 'WIN' : null);
/** Gleiche Seiten wie {@code b} (nicht vertauscht): Dann gilt dessen Ergebnis unverändert. */
const sameSides = (a, b) => {
  const champions = new Set(a.ally.map((s) => s.champion));
  return b.ally.every((s) => champions.has(s.champion));
};

const RESULT_TEXT = { WIN: 'Win', LOSS: 'Loss' };

/**
 * Ergebnis neben dem Patch: „Win“ grün, „Loss“ rot (Sicht „Dein Team“). Mit {@code onChange} ein Knopf, der
 * offen → Win → Loss → offen wechselt (offen = „Offen“, ausgegraut); ohne nur Anzeige, offen dann unsichtbar.
 * Tooltip nur bei „Show Advanced Tooltips“.
 */
function ResultDot({ result, onChange = null, tip = null, advancedTips = false }) {
  const label = result ? RESULT_LABEL[result] : 'Ohne Ergebnis';
  const cls = `draft-result-dot ${result ? result.toLowerCase() : 'open'}`;
  const text = result ? RESULT_TEXT[result] : 'Offen';
  if (!onChange) {
    return result ? html`<span class=${cls} aria-label=${label} data-tip=${advancedTips ? tip || label : undefined}>${text}</span>` : null;
  }
  const next = NEXT_RESULT[result || ''];
  const action = `${label} – Klick: ${next ? RESULT_LABEL[next] : 'ohne Ergebnis'}`;
  return html`<button type="button" class=${cls} aria-label=${`Ergebnis: ${action}`} data-tip=${advancedTips ? action : undefined}
    onClick=${() => onChange(next || null)}>${text}</button>`;
}

function ArchiveEntry({ entry, data, advancedTips, current, onLoad, onRemove, heading = null, badge = null, result = null, domId, focus = false, actions = null }) {
  const pick = (slot, team) => {
    const champion = data.championByKey.get(slot.champion);
    if (!champion) {
      return null;
    }
    const label = `${champion.name}: Draft ohne diesen Pick laden`;
    return html`<button type="button" key=${slot.champion} class="draft-archive-pick" aria-label=${label}
      data-tip=${advancedTips ? label : undefined} onClick=${() => onLoad(entry, { team, champion: slot.champion })}>
      <${Img} src=${champion.icon} size=${34} />
    </button>`;
  };
  const bans = entry.bans.map((key) => data.championByKey.get(key)).filter(Boolean);
  return html`<li id=${domId} class=${`draft-archive-entry ${current ? 'current' : ''} ${focus ? 'focus' : ''}`}>
    <div class="draft-archive-meta">
      <strong>${heading || new Date(entry.savedAt).toLocaleString('de-DE', ARCHIVE_DATE)}</strong>
      <span class="draft-archive-patch"><span class="muted small">${patchLabel(entry.patch)}</span>${result}</span>
      ${badge}
      ${current ? html`<${Tag}>Auf dem Brett<//>` : null}
    </div>
    <div class="draft-archive-teams">
      <div class="draft-archive-team ally" aria-label="Dein Team">${entry.ally.map((s) => pick(s, 'ally'))}</div>
      <span class="muted small">vs</span>
      <div class="draft-archive-team enemy" aria-label="Gegner">${entry.enemy.map((s) => pick(s, 'enemy'))}</div>
    </div>
    <div class="draft-archive-bans" aria-label="Bans">
      ${bans.map((champion) => html`<${Img} key=${champion.key} src=${champion.icon} size=${22} alt=${champion.name} />`)}
    </div>
    <div class="draft-archive-actions">
      ${actions}
      <${Button} icon="download" onClick=${() => onLoad(entry)} tip=${advancedTips ? 'Ganzen Draft aufs Brett laden' : undefined}>Laden<//>
      ${onRemove ? html`<${Button} icon="trash" title="Aus dem Archiv löschen" onClick=${() => onRemove(entry)}
        tip=${advancedTips ? 'Aus dem Archiv löschen' : undefined} />` : null}
    </div>
  </li>`;
}
