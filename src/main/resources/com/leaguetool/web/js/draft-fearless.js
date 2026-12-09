// Draft-Tab: Fearless-Serie (Zustand, Kachel, Panel, gesperrte Champions) und die Modus-Kachel, die auch der Client-Abgleich nutzt.
import { html, useState, useEffect, useRef } from '/vendor/htm-preact.js';
import { store, useStore, api, number, toast, useAdvancedTips } from './core.js';
import { Icon, Img, Button, Select, Segmented, ErrorNote, confirmDialog } from './ui.js';
import { roleOrder, TEAM_SIZE, MAX_BANS, DEFAULTS, count, shownRolesOf, bumpDraftArchive, ModeTile, boardSlots } from './draft-base.js';

const FEARLESS_FORMATS = [{ value: 'BO3', label: 'Bo3' }, { value: 'BO5', label: 'Bo5' }, { value: 'OPEN', label: 'Offen' }];
export const formatLabel = (format) => FEARLESS_FORMATS.find((f) => f.value === format)?.label || format;
/** Höchstzahl der Spiele je Serie wie `FearlessSeries.MAX_GAMES`; „Offen“ ohne gewählte Spielzahl nutzt sie. */
const MAX_SERIES_GAMES = 10;
const GAME_COUNT_OPTIONS = Array.from({ length: MAX_SERIES_GAMES }, (_, i) => ({ value: String(i + 1), label: `${i + 1} ${i ? 'Games' : 'Game'}` }));
/** Ob die Serie eine feste Spielzahl hat: Bo3/Bo5 oder „Offen“ mit beim Start gewählter Zahl. */
const limitedSeries = (series) => series.format !== 'OPEN' || series.maxGames < MAX_SERIES_GAMES;
/** „Bo3“, „Offen“ oder mit gewählter Spielzahl „Offen, max. 4“. */
export const seriesFormatLabel = (series) => (series.format === 'OPEN' && limitedSeries(series)
  ? `${formatLabel(series.format)}, max. ${series.maxGames}` : formatLabel(series.format));
export const NO_LOCKS = [];
/** Ab so langer Pause ohne neues Spiel fragt der Tab, ob die Serie noch läuft. */
const STALE_SERIES_MS = 12 * 60 * 60 * 1000;
const SERIES_DATE = { dateStyle: 'medium', timeStyle: 'short' };

/**
 * Stand der Fearless-Serien, einmal beim Start geladen: Auch die Archiv-Aufzeichnung muss wissen, ob eine Serie läuft.
 * Alles bleibt lokal (`/api/fearless`), es gibt dafür keine Abfrage beim League-Client.
 */
api.get('/api/fearless').then((state) => store.set({ fearless: state })).catch(() => {});

/** Nur Champion und feste Rolle eines Teams, für den Vergleich und zum Speichern. */
const teamRoles = (team) => team.filter(Boolean).map((s) => ({ champion: s.champion, role: s.role || null }));

/**
 * Der gespeicherte Draft, aus dem das Brett geladen wurde: ein Archiv-Eintrag (`view.loadedDraft`, Stand beim Laden bzw.
 * letzten Speichern) oder ein Serienspiel (`view.fearlessContext`, Stand aus `store.fearless`). `sameChampions`: jede
 * Seite hat genau seine Champions, nur dann lassen sich die Rollen überschreiben; mit anderen Champions bleibt alles
 * bei der normalen Aufnahme. `rolesChanged`: das Brett weicht in festen Rollen ab.
 */
export function storedTarget(view, fearlessState) {
  let target = null;
  if (view.fearlessContext && fearlessState) {
    const { seriesId, game: number } = view.fearlessContext;
    const series = [...(fearlessState.active ? [fearlessState.active] : []), ...fearlessState.finished].find((s) => s.id === seriesId);
    const game = series?.games.find((g) => g.number === number);
    if (game) {
      target = { kind: 'game', seriesId, number, ally: game.ally, enemy: game.enemy };
    }
  } else if (view.loadedDraft) {
    target = { kind: 'draft', ...view.loadedDraft };
  }
  return target;
}

/** Ob das Brett (`ally`/`enemy` als Brett-Plätze) dieselben Champions je Seite hat und ob feste Rollen abweichen. */
export function compareStored(target, ally, enemy) {
  const board = { ally: teamRoles(ally), enemy: teamRoles(enemy) };
  const same = (side) => board[side].length === target[side].length
    && target[side].every((s) => board[side].some((b) => b.champion === s.champion));
  const sameChampions = same('ally') && same('enemy');
  const rolesChanged = sameChampions && ['ally', 'enemy'].some((side) => target[side]
    .some((s) => (board[side].find((b) => b.champion === s.champion).role || null) !== (s.role || null)));
  return { sameChampions, rolesChanged, board };
}

/**
 * Überschreibt die festen Rollen des geladenen gespeicherten Drafts mit denen vom Brett. Nur das eigene Backend,
 * Champions und Bans bleiben unverändert. Liefert ein Promise mit einem Zusatz für die Meldung (z. B. „, auch unter „Drafts““).
 */
export function saveStoredRoles(target, board, setView) {
  if (target.kind === 'game') {
    return api.put(`/api/fearless/${target.seriesId}/game/${target.number}`, board).then((next) => {
      store.set({ fearless: next });
      // Der gleiche Draft unter „Drafts“ hat die Rollen mitbekommen oder wurde neu angelegt: die Liste dort neu laden.
      if (next.draftsUpdated || next.draftsRecreated) {
        bumpDraftArchive();
      }
      return next.draftsRecreated ? ', unter „Drafts“ neu angelegt' : next.draftsUpdated ? ', auch unter „Drafts“' : '';
    });
  }
  return api.put(`/api/draft-archive/${target.id}`, board).then(async (next) => {
    setView({ loadedDraft: { id: next.entry.id, ally: next.entry.ally, enemy: next.entry.enemy, ownRole: next.entry.ownRole || null } });
    bumpDraftArchive();
    // Gleiche Spiele einer Fearless-Serie haben die Rollen mitbekommen: deren Stand neu holen.
    if (next.seriesUpdated) {
      // Gespeichert ist schon alles: Scheitert nur das Nachladen des Serienstands, bleibt es bei der Erfolgsmeldung.
      try {
        store.set({ fearless: await api.get('/api/fearless') });
      } catch {
        // Der angezeigte Serienstand bleibt bis zum nächsten Abruf alt
      }
      return ', auch in der Fearless-Serie';
    }
    return '';
  });
}

/** Aktionen auf die Serien; jede Antwort ist der neue Gesamtstand und landet im Store. */
export function useFearless() {
  const state = useStore((s) => s.fearless);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const call = (promise) => {
    setBusy(true);
    return promise
      .then((next) => {
        store.set({ fearless: next });
        setError(null);
        return next;
      })
      .catch((e) => {
        setError(e);
        return null;
      })
      .finally(() => setBusy(false));
  };
  return {
    state, error, busy,
    start: (format, label, maxGames) => call(api.post('/api/fearless', { format, label, ...(format === 'OPEN' ? { maxGames: Number(maxGames) } : {}) })),
    finish: (draft, result) => call(api.post('/api/fearless/game', { ...draft, result })),
    addDraftTo: (id, draftId) => call(api.post(`/api/fearless/${id}/game`, { draftId })),
    undo: () => call(api.del('/api/fearless/game')),
    end: () => call(api.post('/api/fearless/end')),
    rename: (id, label, maxGames) => call(api.put(`/api/fearless/${id}`, { label, ...(maxGames ? { maxGames: Number(maxGames) } : {}) })),
    reorder: (id, order) => call(api.put(`/api/fearless/${id}`, { order })),
    remove: (id) => call(api.del(`/api/fearless/${id}`)),
    removeGame: (id, number) => call(api.del(`/api/fearless/${id}/game/${number}`)),
    replaceGame: (id, number, board) => call(api.put(`/api/fearless/${id}/game/${number}`, { replace: true, ...board })),
    setResult: (id, number, result) => call(api.put(`/api/fearless/${id}/game/${number}`, { result })),
    restore: (id) => call(api.post(`/api/fearless/${id}/restore`)),
    purge: (id) => call(api.del(`/api/fearless/trash/${id}`)),
    emptyTrash: () => call(api.del('/api/fearless/trash')),
  };
}

/**
 * Das Brett zum Speichern als Serienspiel (Abschließen oder geladenes Spiel überschreiben): Picks je Team in
 * Rollen-Reihenfolge (Top bis Support), damit Sperrleiste und Serienansicht danach geordnet sind. Gespeichert wird nur
 * die Reihenfolge; die Rolle bleibt fest oder leer wie auf dem Brett. Die gerade angezeigten Auto-Rollen gehen als
 * `shownRoles` mit: Damit ordnet das Backend auch Gegner ohne feste Rolle, ohne neu vorherzusagen. Während die Analyse
 * lädt oder wenn sie nicht zu diesem Brett gehört, gibt es keine Auto-Rollen (wie bei „Rollen speichern“).
 *
 * @param slots `result.slots` der fertigen Analyse, `null` während des Ladens
 */
function seriesBoard(view, slots) {
  const shownRoles = shownRolesOf(view, slots);
  const ordered = (team) => view[team].filter(Boolean)
    .map((slot, i) => ({ slot, i, order: roleOrder(slot.role || shownRoles[slot.champion]) }))
    .sort((a, b) => a.order - b.order || a.i - b.i).map(({ slot }) => slot);
  return { ally: ordered('ally'), enemy: ordered('enemy'), bans: view.bans, shownRoles };
}

/** Meldung nach geänderter Spielzahl: beendet, wieder geöffnet oder blockiert durch eine andere laufende Serie; sonst `null`. */
export function maxGamesNote(next, series, maxGames) {
  const name = series.label ? `„${series.label}“` : 'Die Serie';
  return next.ended ? `${name} ist beendet: alle ${maxGames} Games gespielt`
    : next.reopened ? `${name} läuft wieder, Platz für ${maxGames} Games`
      : next.reopenBlocked ? `${name} bleibt beendet, weil schon eine andere Serie läuft` : null;
}

/** „Spiel 3/5 · 2:0“; ohne eingetragene Ergebnisse ohne Stand. */
function seriesProgress(series) {
  const game = limitedSeries(series) ? `Game ${series.nextGame}/${series.maxGames}` : `Game ${series.nextGame}`;
  return series.wins + series.losses > 0 ? `${game} · ${series.wins}:${series.losses}` : game;
}

/** Titel des Bearbeiten-Knopfs: Bei offenen Serien lässt sich dort auch die Spielzahl ändern. */
export const editTitle = (series) => (series.format === 'OPEN' ? 'Bezeichnung und Anzahl Games ändern' : 'Bezeichnung ändern');

/**
 * Bezeichnung ändern: Eingabe mit Enter/Escape, leer entfernt die Bezeichnung. Bei offenen Serien dazu die Spielzahl,
 * nicht unter der Zahl gespielter Spiele; `onSave(label, maxGames)`, `maxGames` nur bei offenen Serien.
 * Eine laufende offene Serie mit mindestens einem Game lässt sich hier vorzeitig beenden: Die Anzahl Games wird auf die
 * gespielten gesetzt, damit ist sie voll und endet (mehr Games öffnen sie später wieder). Bo3/Bo5 nicht.
 */
export function LabelEditor({ series, maxLength, onSave, onCancel }) {
  const [text, setText] = useState(series.label || '');
  const open = series.format === 'OPEN';
  const [maxGames, setMaxGames] = useState(String(series.maxGames));
  const input = useRef();
  useEffect(() => input.current.focus(), []);
  const save = () => onSave(text, open ? maxGames : undefined);
  const played = series.games.length;
  const canEnd = open && !series.endedAt && played > 0;
  const endNow = async () => {
    if (await confirmDialog({ title: 'Serie jetzt beenden?', icon: 'lock', confirmLabel: 'Beenden',
      message: `Die Anzahl Games wird auf ${played} gesetzt. ${played === 1 ? 'Das gespielte Game bleibt' : `Die ${played} gespielten Games bleiben`} unter Archiv › Fearless erhalten; danach gibt es keine Sperren mehr. Mehr Games öffnen die Serie später wieder.` })) {
      onSave(text, String(played));
    }
  };
  const countOptions = GAME_COUNT_OPTIONS.filter((o) => Number(o.value) >= Math.max(1, played));
  return html`<div class="draft-fearless-rename">
    <input ref=${input} class="input" type="text" maxlength=${maxLength} spellcheck="false" value=${text} aria-label="Bezeichnung"
      placeholder="Bezeichnung (optional)" onInput=${(e) => setText(e.currentTarget.value)}
      onKeyDown=${(e) => (e.key === 'Enter' ? save() : e.key === 'Escape' ? onCancel() : null)} />
    ${open ? html`<${Select} label="Anzahl Games" cls="draft-fearless-count" value=${maxGames} options=${countOptions} onChange=${setMaxGames} />` : null}
    <${Button} icon="ok" kind="icon" title=${open ? 'Speichern' : 'Bezeichnung speichern'} onClick=${save} />
    ${canEnd ? html`<${Button} icon="lock" kind="ghost" onClick=${endNow}
      title=${`Serie nach ${played} ${played === 1 ? 'Game' : 'Games'} beenden`}>Jetzt beenden<//>` : null}
    <${Button} icon="x" kind="icon" title="Abbrechen" onClick=${onCancel} />
  </div>`;
}

/** Schalter an: Start-Formular öffnen; aus: Formular schließen oder die laufende Serie (nach Rückfrage) beenden. */
async function toggleFearless(on, fearless, form, setForm) {
  const active = fearless.state?.active || null;
  if (on) {
    setForm({ format: 'BO3', label: '', maxGames: String(MAX_SERIES_GAMES) });
  } else if (form) {
    setForm(null);
  } else if (active) {
    const games = active.games.length;
    if (games > 0 && !(await confirmDialog({ title: 'Fearless-Serie beenden?', icon: 'lock', confirmLabel: 'Serie beenden',
      message: `${games === 1 ? 'Das gespielte Game bleibt' : `Die ${games} gespielten Games bleiben`} unter Archiv › Fearless erhalten. Danach gibt es keine Sperren mehr.` }))) {
      return;
    }
    fearless.end().then((next) => next && toast(games > 0 ? 'Fearless-Serie beendet' : 'Fearless-Serie verworfen'));
  }
}

/**
 * Kachel der Fearless-Serie unter den Bans: zeigt ohne Serie, wofür sie da ist, und mit Serie Format und Fortschritt.
 * Formular und Stand zeigt `FearlessPanel` unter dem Brett.
 */
export function FearlessTile({ fearless, form, setForm }) {
  const advancedTips = useAdvancedTips();
  const active = fearless.state?.active || null;
  // Sperren und Bezeichnung stehen in der Serienzeile unter dem Brett; die Kachel zeigt nur, wo die Serie steht.
  const status = active ? `${seriesFormatLabel(active)} · ${seriesProgress(active)}`
    : form ? 'Format wählen und starten ↓' : 'Picks für Folge-Games sperren';
  return html`<${ModeTile} kind="fearless" icon="lock" title="Fearless-Serie" on=${Boolean(active || form)} status=${status}
    tip=${advancedTips ? 'Hard Fearless für Bo3, Bo5 oder offene Scrim-Blöcke: Champions, die ein Team in einem früheren Game der Serie gepickt hat, sind danach für beide Teams gesperrt. Bans werden nicht übertragen. Nur lokal, ohne Abfrage beim League-Client.' : undefined}
    onClick=${() => toggleFearless(!(active || form), fearless, form, setForm)} />`;
}

/**
 * Stand der Fearless-Serie (Hard Fearless): Picks beider Teams aus abgeschlossenen Spielen sind in den
 * folgenden Spielen gesperrt, Bans nicht. Ein Spiel zählt erst nach „Spiel abschließen“, nie automatisch.
 */
export function FearlessPanel({ fearless, form, setForm, view, setView, data, locked, analysisSlots, boardComplete, lcuStatus, conflicts }) {
  const advancedTips = useAdvancedTips();
  const staleAck = useStore((s) => s.fearlessStaleAck);
  const { state, busy } = fearless;
  const active = state?.active || null;
  const context = view.fearlessContext || null;
  const maxLength = state?.maxLabelLength || 60;
  const [finishing, setFinishing] = useState(false);
  const [renaming, setRenaming] = useState(false);
  const [offer, setOffer] = useState(false);
  useEffect(() => setFinishing(false), [boardComplete, active?.nextGame]);

  // Endet die Champion-Auswahl im Client mit vollem Brett, schlägt das Panel vor, das Spiel abzuschließen. Automatisch
  // zählt es nie: In der Finalisierungsphase kann noch jemand dodgen. Gelesen wird dafür nichts Zusätzliches.
  const previousStatus = useRef(lcuStatus);
  useEffect(() => {
    if (lcuStatus === 'CHAMP_SELECT') {
      setOffer(false);
    } else if (previousStatus.current === 'CHAMP_SELECT' && active && boardComplete && !context) {
      setOffer(true);
    }
    previousStatus.current = lcuStatus;
  }, [lcuStatus]);
  useEffect(() => {
    if (!active || !boardComplete) {
      setOffer(false);
    }
  }, [active?.nextGame, boardComplete]);

  // Eine vergessene Serie würde im Ranked Vorschläge wegnehmen: nach 12 h ohne neues Spiel einmal je Sitzung nachfragen.
  const lastActivity = active ? Date.parse(active.games.length ? active.games[active.games.length - 1].playedAt : active.startedAt) : 0;
  const stale = active && Date.now() - lastActivity > STALE_SERIES_MS && staleAck !== active.id;

  const toggle = (on) => toggleFearless(on, fearless, form, setForm);
  const start = () => fearless.start(form.format, form.label, form.maxGames).then((next) => {
    if (next) {
      setForm(null);
      setView({ fearlessContext: null });
      toast('Fearless-Serie gestartet: Der aktuelle Draft ist Game 1');
    }
  });
  // Aus dem Archiv geladenes Spiel einer Serie (laufend oder beendet): Es ist kein neues Spiel, sondern lässt sich mit
  // geänderten Champions, Rollen oder Bans überschreiben. Normale Archiv-Drafts bekommen das nicht (nur Rollen speichern).
  const allSeries = state ? [...(active ? [active] : []), ...state.finished] : [];
  const contextSeries = context ? allSeries.find((s) => s.id === context.seriesId) || null : null;
  const contextGame = contextSeries ? contextSeries.games.find((g) => g.number === context.game) || null : null;
  const loaded = Boolean(contextGame);
  const head = active || (loaded ? contextSeries : null);
  const sameKeys = (a, b) => a.length === b.length && a.every((key) => b.includes(key));
  const keys = (slots) => slots.filter(Boolean).map((s) => s.champion);
  const gameChanged = loaded && !(sameKeys(keys(view.ally), keys(contextGame.ally)) && sameKeys(keys(view.enemy), keys(contextGame.enemy))
    && sameKeys(view.bans, contextGame.bans));
  // Hard Fearless über die ganze Serie: Ein Champion aus einem anderen Spiel (auch einem späteren) darf nicht hinein.
  const clashes = loaded ? [...view.ally, ...view.enemy].filter(Boolean).map((slot) => ({ slot,
    other: contextSeries.games.find((g) => g.number !== contextGame.number && [...g.ally, ...g.enemy].some((s) => s.champion === slot.champion)) }))
    .filter((c) => c.other) : [];
  const gameName = loaded ? `Game ${contextGame.number}${contextSeries.id !== head.id ? ` von ${contextSeries.label ? `„${contextSeries.label}“` : 'der beendeten Serie'}` : ''}` : '';
  const saveGame = () => fearless.replaceGame(contextSeries.id, contextGame.number, seriesBoard(view, analysisSlots)).then((next) => {
    if (next) {
      if (next.draftsUpdated || next.draftsRecreated) {
        bumpDraftArchive();
      }
      toast(`${gameName} gespeichert${next.draftsUpdated ? ', auch unter „Drafts“' : ''}`);
    }
  });
  const closeGame = async () => {
    if (gameChanged && !(await confirmDialog({ title: 'Änderungen verwerfen?', icon: 'x', confirmLabel: 'Verwerfen',
      message: `${gameName} bleibt, wie es gespeichert ist.` }))) {
      return;
    }
    setView({ ally: DEFAULTS.ally, enemy: DEFAULTS.enemy, bans: [], picker: null, fearlessContext: null, loadedDraft: null });
  };
  const saveTip = !gameChanged ? 'Champions und Bans entsprechen dem gespeicherten Game (Rollen: „Rollen speichern“)'
    : !boardComplete ? 'Erst alle zehn Champions eintragen'
      : clashes.length ? `In der Serie schon gespielt: ${clashes.map((c) => `${data.championByKey.get(c.slot.champion)?.name} (Game ${c.other.number})`).join(', ')}`
        : advancedTips ? 'Überschreibt Champions, Rollen und Bans dieses Games; Ergebnis und Datum bleiben' : undefined;

  const finish = (result) => {
    fearless.finish(seriesBoard(view, analysisSlots), result).then((next) => {
      if (!next) {
        return;
      }
      setView({ ally: DEFAULTS.ally, enemy: DEFAULTS.enemy, bans: [], picker: null });
      // Das Spiel steht jetzt auch unter „Drafts“: die Liste dort neu laden.
      if (next.draftRecorded) {
        bumpDraftArchive();
      }
      const series = next.series;
      toast(next.ended ? `Serie beendet nach Game ${next.game}${series.wins + series.losses > 0 ? ` (${series.wins}:${series.losses})` : ''}`
        : `Game ${next.game} abgeschlossen, ${next.locked.length} Champions gesperrt`);
    });
  };
  const undo = async () => {
    const board = view.ally.some(Boolean) || view.enemy.some(Boolean) || view.bans.length > 0;
    if (board && !(await confirmDialog({ title: `Game ${active.games.length} zurücknehmen?`, icon: 'undo', confirmLabel: 'Zurücknehmen',
      message: 'Sein Draft ersetzt das aktuelle Brett, seine Champions sind wieder frei.' }))) {
      return;
    }
    fearless.undo().then((next) => {
      if (next && next.undone) {
        const game = next.undone;
        setView({ ally: boardSlots(game.ally, data), enemy: boardSlots(game.enemy, data),
          bans: game.bans.filter((key) => data.championByKey.has(key)).slice(0, MAX_BANS), picker: null, fearlessContext: null });
        toast(`Game ${game.number} zurückgenommen`);
      }
    });
  };
  const rename = (label, maxGames) => fearless.rename(head.id, label, maxGames).then((next) => {
    if (next) {
      setRenaming(false);
      const note = maxGamesNote(next, head, maxGames);
      if (note) {
        toast(note);
      }
    }
  });

  // Eigene Zeile unter dem Brett, alles nebeneinander: In der mittleren Spalte würde das Panel (und die mit jedem Spiel
  // wachsende Sperrleiste) die Team-Spalten in die Höhe strecken.
  // Ein- und ausgeschaltet wird über die Kachel unter den Bans (`FearlessTile`); ohne Serie und Formular bleibt die Zeile leer.
  return html`<div class="draft-fearless">
    ${head || form ? html`<div class="draft-fearless-main open">
      ${form ? html`
        <${Segmented} label="Format" value=${form.format} options=${FEARLESS_FORMATS} onChange=${(format) => setForm({ ...form, format })} />
        ${form.format === 'OPEN' ? html`<span data-tip=${advancedTips ? 'Nach so vielen Games endet die Serie von selbst; vorher lässt sie sich jederzeit beenden' : undefined}>
          <${Select} label="Anzahl Games" cls="draft-fearless-count" value=${form.maxGames} options=${GAME_COUNT_OPTIONS}
            onChange=${(maxGames) => setForm({ ...form, maxGames })} />
        </span>` : null}
        <input class="input draft-fearless-label" type="text" maxlength=${maxLength} spellcheck="false" value=${form.label} aria-label="Bezeichnung"
          placeholder="Bezeichnung (optional), z. B. Scrim Dienstag" onInput=${(e) => setForm({ ...form, label: e.currentTarget.value })}
          onKeyDown=${(e) => e.key === 'Enter' && start()} />
        <div class="draft-fearless-actions">
          <${Button} kind="primary" icon="ok" onClick=${start} disabled=${busy}>Serie starten<//>
          <${Button} kind="ghost" onClick=${() => setForm(null)}>Abbrechen<//>
        </div>` : null}
      ${head ? html`
        ${renaming ? html`<${LabelEditor} series=${head} maxLength=${maxLength} onSave=${rename} onCancel=${() => setRenaming(false)} />`
          : html`<div class="draft-fearless-head">
            <strong class="draft-fearless-title">${head.label || 'Fearless-Serie'}</strong>
            <${Button} icon="edit" kind="ghost" title=${editTitle(head)} onClick=${() => setRenaming(true)}
              tip=${advancedTips ? 'Freie Bezeichnung, nur lokal gespeichert' : undefined} />
          </div>`}
        <span class="muted small">${active ? `${seriesFormatLabel(active)} · ${seriesProgress(active)} · ${state.locked.length} gesperrt`
          : `${seriesFormatLabel(head)} · ${head.games.length} ${head.games.length === 1 ? 'Game' : 'Games'} · beendet`}</span>
        <div class="draft-fearless-actions">
          ${loaded ? html`
            <span class="small">${gameName} geladen</span>
            <${Button} kind="primary" icon="ok" onClick=${saveGame} disabled=${busy || !gameChanged || !boardComplete || clashes.length > 0}
              tip=${saveTip}>Änderungen in Game ${contextGame.number} speichern<//>
            <${Button} kind="ghost" icon="x" onClick=${closeGame} disabled=${busy}
              tip=${advancedTips ? `Leert das Brett${active ? '; danach geht es mit der laufenden Serie weiter' : ''}` : undefined}>Schließen<//>`
          : !active ? null
          : finishing ? html`
            <span class="small">Ergebnis für dein Team:</span>
            <${Button} kind="primary" onClick=${() => finish('WIN')} disabled=${busy}>Gewonnen<//>
            <${Button} onClick=${() => finish('LOSS')} disabled=${busy}>Verloren<//>
            <${Button} kind="ghost" onClick=${() => finish(null)} disabled=${busy}>Ohne Ergebnis<//>
            <${Button} icon="x" kind="icon" title="Abbrechen" onClick=${() => setFinishing(false)} />`
          : html`
            <${Button} icon="lock" onClick=${() => setFinishing(true)} disabled=${!boardComplete || busy || Boolean(context)}
              tip=${context ? 'Erst das geladene Serien-Game schließen' : !boardComplete ? 'Erst alle zehn Champions eintragen' : advancedTips ? 'Sperrt die zehn Picks für die folgenden Games und leert das Brett' : undefined}>Game ${active.nextGame} abschließen<//>
            <${Button} icon="undo" kind="icon" title="Letztes Game zurücknehmen" onClick=${undo} disabled=${busy || active.games.length === 0}
              tip=${active.games.length ? `Game ${active.games.length} zurücknehmen` : undefined} />`}
        </div>` : null}
    </div>` : null}
    ${stale ? html`<div class="draft-fearless-notice">
      <${Icon} name="alert" size=${15} />
      <span>${active.label ? `„${active.label}“` : 'Die Fearless-Serie'} läuft seit ${new Date(active.startedAt).toLocaleString('de-DE', SERIES_DATE)}. Noch aktuell?</span>
      <div class="draft-fearless-actions">
        <${Button} kind="ghost" onClick=${() => store.set({ fearlessStaleAck: active.id })}>Fortsetzen<//>
        <${Button} onClick=${() => toggle(false)} disabled=${busy}>Serie beenden<//>
      </div>
    </div>` : null}
    ${active && conflicts.length ? html`<div class="draft-fearless-notice">
      <${Icon} name="alert" size=${15} />
      <span>Im League-Client gepickt, aber in der Serie gesperrt: ${conflicts.map((key) => data.championByKey.get(key)?.name).filter(Boolean).join(', ')}.
        Läuft gerade kein Fearless-Game?</span>
      <div class="draft-fearless-actions"><${Button} onClick=${() => toggle(false)} disabled=${busy}>Serie beenden<//></div>
    </div>` : null}
    ${offer && active && !finishing ? html`<div class="draft-fearless-notice offer">
      <${Icon} name="lock" size=${15} />
      <span>Champion-Auswahl beendet. Draft als Game ${active.nextGame} der Serie übernehmen?</span>
      <div class="draft-fearless-actions">
        <${Button} kind="primary" onClick=${() => { setOffer(false); setFinishing(true); }}>Übernehmen<//>
        <${Button} kind="ghost" onClick=${() => setOffer(false)}>Nicht übernehmen<//>
      </div>
    </div>` : null}
    <${FearlessLocks} locked=${locked} data=${data} />
    ${fearless.error ? html`<${ErrorNote} prefix="Fearless" error=${fearless.error} />` : null}
  </div>`;
}

/** Gesperrte Champions nach Spiel, nebeneinander in der Fearless-Zeile; einklappbar, der Stand wird gespeichert. */
function FearlessLocks({ locked, data }) {
  const open = useStore((s) => s.draftFearlessLocksOpen !== false);
  if (locked.size === 0) {
    return null;
  }
  const games = new Map();
  locked.forEach((game, champion) => games.set(game, [...(games.get(game) || []), champion]));
  return html`<div class="draft-locks" aria-label="Fearless-Sperren">
    <button type="button" class="draft-locks-head" aria-expanded=${open} onClick=${() => store.set({ draftFearlessLocksOpen: !open })}>
      <${Icon} name="lock" size=${14} /><span>Fearless-Sperren</span><span class="muted small">${locked.size}</span>
      <span class=${`draft-locks-chevron ${open ? 'open' : ''}`}><${Icon} name="chevron" size=${14} /></span>
    </button>
    ${open ? html`<div class="draft-locks-games">${[...games].map(([game, champions]) => {
      // Je Spiel zuerst die fünf Picks deines Teams, dann die des Gegners, jeweils Top bis Support (so gespeichert).
      // Die Spiele stehen untereinander in festen Spalten, damit Top unter Top steht; Unbekanntes hält seinen Platz frei.
      const icons = (keys) => keys.map((key, i) => {
        const champion = data.championByKey.get(key);
        return champion ? html`<span key=${key} class="draft-lock-icon" data-tip=${`${champion.name}: in Game ${game} gespielt`}>
          <${Img} src=${champion.icon} size=${24} alt=${champion.name} />
        </span>` : html`<span key=${`empty-${i}`} class="draft-lock-icon empty"></span>`;
      });
      return html`<div class="draft-locks-game" key=${game}>
        <span class="muted small">Game ${game}</span>
        <span class="draft-locks-team ally" aria-label="Dein Team">${icons(champions.slice(0, TEAM_SIZE))}</span>
        ${champions.length > TEAM_SIZE ? html`<span class="draft-locks-team enemy" aria-label="Gegner">${icons(champions.slice(TEAM_SIZE))}</span>` : null}
      </div>`;
    })}</div>` : null}
  </div>`;
}
