// Draft-Assistent: Eingabe der Picks und Bans, die fünf besten nächsten Picks und die Gesamteinschätzung.
import { html, useState, useEffect, useMemo, useRef } from '/vendor/htm-preact.js';
import { store, useStore, useViewState, useSourceLabel, api, normalize, percent, sortRows, activeSort, openChampion, toast, useAdvancedTips, ROLES, roleLabel } from './core.js';
import { Icon, Img, Button, Segmented, Switch, Card, Empty, ErrorNote, Loading, Tag, Spinner, FavoriteMark, useDismiss, SortColumnTh, PickerDialog } from './ui.js';
import { ratingParts, partText, TEAM_SIZE, MAX_BANS, TOP_PICKS, MAX_TABLE_ROWS, AUTO_MIN_GAMES, CLIENT_ID, DEFAULTS, impact, signed, impactText, toneOf, count, ARCHIVE_DELAY_MS, completeDraftKey, shownRolesOf, bumpDraftArchive, ModeTile, NO_PICKER_LOCKS } from './draft-base.js';
import { NO_LOCKS, storedTarget, compareStored, saveStoredRoles, useFearless, FearlessTile, FearlessPanel } from './draft-fearless.js';
import { draftChanges, Archive } from './draft-archive.js';
import { Analysis, WinPanel } from './draft-analysis.js';
import { useLaneJump } from './lane-jump.js';
import { ActiveOptions, AvoidTag, DraftOptions, FavMark, FavTags, QuickFilter, useDraftMarks } from './draft-options.js';
import { OwnLaneRecord, OwnPickRecord, localChampionOf, ownLaneMatch, ownLaneOf, ownRoleOf, ownSidePatch, masteryRoleOf, masteryTip, useOwnMatchups, withMastery } from './draft-own.js';
import { useFavorites, useFavoriteInfo, toggleFavorite, useAvoid, toggleAvoid } from './favorites.js';
import { reportUnexpected } from './errors.js';

// ------------------------------------------------------------------ Archiv: Aufzeichnung


/**
 * Plätze der zuletzt berechneten Analyse (`result.slots`), solange der Draft-Tab offen ist und die Analyse nicht lädt;
 * sonst `null`. Die Archiv-Aufnahme läuft auch bei geschlossenem Tab und holt sich hier nur ab, was das Brett ohnehin
 * zeigt: Es gibt dafür keine eigene Anfrage, keine Vorhersage und keinen Zugriff auf den Client.
 */
let shownSlots = null;


/**
 * Legt vollständige Drafts im lokalen Archiv ab, auch wenn der Tab gerade nicht offen ist. Hinaus gehen nur Champions,
 * feste Rollen und Bans vom Brett, und zwar nur an das eigene Backend (`POST /api/draft-archive`). Das Backend nimmt
 * nur Drafts auf, die sich von jedem gezeigten Eintrag in mindestens drei Champions unterscheiden: Ein geladener Draft
 * mit ein, zwei anderen Picks verdrängt so keine älteren.
 */
let archiveKey = null;
let archiveTimer = null;
const UNSEEN = {}; // Startwert: Der erste Aufruf rechnet immer
let seenDraftView = UNSEEN;
let seenFearless = UNSEEN;
store.subscribe(() => {
  // Nur Brett und Serienstand zählen: Andere Änderungen (z. B. `busy` je Anfrage) brauchen keine neue Prüfung.
  const { views: { draft: draftView }, fearless } = store.get();
  if (draftView === seenDraftView && fearless === seenFearless) {
    return;
  }
  seenDraftView = draftView;
  seenFearless = fearless;
  // Während einer Fearless-Serie nimmt die Aufzeichnung nichts auf: Erst „Spiel abschließen“ legt das Spiel (im Backend)
  // auch unter „Drafts“ an. Ein geladenes Serienspiel ebenso wenig.
  const view = store.get().views.draft;
  const key = store.get().fearless?.active || view?.fearlessContext || isSeriesGame(view) ? null : completeDraftKey(view);
  if (key === archiveKey) {
    return;
  }
  archiveKey = key;
  clearTimeout(archiveTimer);
  archiveTimer = key ? setTimeout(() => archiveDraft(key), ARCHIVE_DELAY_MS) : null;
});

/**
 * Ob das volle Brett einem Spiel einer Fearless-Serie entspricht (laufend, beendet oder im Papierkorb). Solche Drafts
 * gehören zur Serie: Ohne diese Prüfung käme z. B. ein wieder geöffnetes oder geladenes Serienspiel nach dem Beenden
 * erneut als neuer Draft oben ins Archiv, und nach dem Löschen der Serie stünde es dort weiter.
 */
function isSeriesGame(view) {
  const state = store.get().fearless;
  if (!state || !view || completeDraftKey(view) === null) {
    return false;
  }
  const board = { ally: view.ally.filter(Boolean), enemy: view.enemy.filter(Boolean) };
  return [...(state.active ? [state.active] : []), ...state.finished, ...(state.trash || [])]
    .some((series) => series.games.some((game) => draftChanges(game, board) === 0));
}

function archiveDraft(key) {
  const view = store.get().views.draft;
  if (completeDraftKey(view) !== key || store.get().fearless?.active || view.fearlessContext || isSeriesGame(view)) {
    return;
  }
  // Die eigene Rolle geht mit, damit ein später geladener Draft deine Bilanz am Lane-Gegner zeigt. Den eigenen Platz
  // kennt nur der bestehende Client-Abgleich (auch bei geschlossenem Tab im Store); es gibt dafür keine eigene Abfrage.
  const lcu = store.get().lcu;
  const hints = lcu && lcu.status === 'CHAMP_SELECT' && lcu.champSelect ? lcu.champSelect.ally : [];
  api.post('/api/draft-archive', { ally: view.ally.filter(Boolean), enemy: view.enemy.filter(Boolean), bans: view.bans || [],
    shownRoles: shownRolesOf(view, shownSlots), ownRole: ownRoleOf(view, shownSlots, localChampionOf(view.ally, hints)) })
    .then((outcome) => {
      if (outcome.saved) {
        bumpDraftArchive();
        toast('Draft im Archiv gespeichert');
      }
    })
    .catch(reportUnexpected);
}

/**
 * Vollständige Antworten je Anfrage (Schlüssel: Anfrage-Text). Zurück zu einem schon berechneten Brett, etwa beim
 * Wechsel „Für mein Team“/„Für den Gegner“ oder beim erneuten Öffnen des Tabs, zeigt sofort das gemerkte Ergebnis.
 * Die Anfrage geht trotzdem genau wie ohne Speicher hinaus und ersetzt es; an den Abrufen ändert sich nichts.
 */
const draftResults = new Map();
const DRAFT_RESULT_LIMIT = 20;
const DRAFT_DEBOUNCE_MS = 150;

function rememberDraftResult(body, result) {
  draftResults.delete(body);
  draftResults.set(body, result);
  if (draftResults.size > DRAFT_RESULT_LIMIT) {
    draftResults.delete(draftResults.keys().next().value);
  }
}

/**
 * Die Felder, nach denen das Backend entscheidet, was es lädt (`DraftDataLoader`: Picks samt Rollen, Seite, Rang-Bereich,
 * Zeitraum). Bleiben sie gleich und ändern sich nur Bans, Sperren oder Filter, lädt die Anfrage nichts Neues und
 * braucht nie eine Wartezeit.
 */
function loadKey(body) {
  const { ally, enemy, side, tier, region, period } = JSON.parse(body);
  return JSON.stringify([ally, enemy, side, tier, region, period]);
}

/** Letzte Änderung am Brett (Modulebene: gilt auch über Schließen und Öffnen des Tabs hinweg). */
let lastLoadKey = null;
let lastChangeAt = -Infinity;

/** Die erste Änderung geht sofort hinaus; nur was ihr in weniger als 150 ms folgt, wird zusammengefasst. */
function sendDelay(body) {
  const key = loadKey(body);
  if (key === lastLoadKey) {
    return 0;
  }
  const now = performance.now();
  const quick = now - lastChangeAt < DRAFT_DEBOUNCE_MS;
  lastLoadKey = key;
  lastChangeAt = now;
  return quick ? DRAFT_DEBOUNCE_MS : 0;
}

function useDraftResult(view, dataSource, locked) {
  const body = JSON.stringify({
    ally: view.ally.filter(Boolean), enemy: view.enemy.filter(Boolean), bans: view.bans, side: view.side,
    // Fearless: in früheren Spielen der Serie gespielte Champions fehlen in den Vorschlägen.
    locked: [...locked.keys()],
    // Spielzahlen gelten nur für seltene Picks, sonst die Pickrate auf der Rolle.
    rarePicks: Boolean(view.rarePicks),
    minGames: !view.rarePicks || view.minGames === AUTO_MIN_GAMES ? null : Number(view.minGames),
    minPickRate: view.rarePicks || !view.minPickRate || view.minPickRate === AUTO_MIN_GAMES ? null : Number(view.minPickRate),
    ignoreChampionWinRates: view.ignoreChampionWinRates, similarChampions: view.similarChampions !== false,
    tier: dataSource.tier, region: dataSource.region, period: dataSource.period,
  });
  // Beim erneuten Öffnen des Tabs steht ein gemerktes Ergebnis schon im ersten Bild.
  const [state, setState] = useState(() => {
    const remembered = draftResults.get(body);
    return { result: remembered || null, error: null, loading: !remembered, completing: false };
  });
  const sequence = useRef(0);
  // Zwei Schritte: Die schnelle Anfrage lädt nur, was die Vorschläge bestimmen, und zeigt sie sofort. Fehlt danach noch
  // etwas für die Gesamtanalyse ("complete": false), lädt eine zweite Anfrage den Rest (completing).
  useEffect(() => {
    const requestId = ++sequence.current;
    const controller = new AbortController();
    const post = (id, quick) => api.post('/api/draft', { ...JSON.parse(body), client: CLIENT_ID, requestId: id, quick }, controller.signal);
    const delay = sendDelay(body);
    // Mit gemerktem Ergebnis gilt das Brett nicht als ladend: Die Antwort ersetzt es still.
    const remembered = draftResults.get(body);
    setState((previous) => (remembered
      ? { result: remembered, error: null, loading: false, completing: false, requestId }
      : { ...previous, error: null, loading: true, completing: false, requestId }));
    const show = (result, id) => {
      if (result.complete !== false) {
        rememberDraftResult(body, result);
      }
      setState({ result, error: null, loading: false, completing: result.complete === false, requestId: id });
    };
    const send = () => {
      post(requestId, true)
        .then((result) => {
          if (controller.signal.aborted) {
            return null;
          }
          if (result.complete !== false) {
            show(result, requestId);
            return null;
          }
          const fullId = ++sequence.current;
          // Ein gemerktes vollständiges Ergebnis bleibt stehen, bis die vollständige Antwort da ist.
          if (!remembered) {
            show(result, fullId);
          }
          return post(fullId, false).then((full) => !controller.signal.aborted && show(full, fullId));
        })
        .catch((error) => {
          reportUnexpected(error);
          if (!controller.signal.aborted) {
            setState((previous) => ({ ...previous, error, loading: false, completing: false }));
          }
        });
    };
    const timer = delay ? setTimeout(send, delay) : undefined;
    if (!delay) {
      send();
    }
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [body]);
  return state;
}

/**
 * Abgleich mit dem League-Client (nur lesend, im Backend). Ändert sich die Champion-Auswahl, werden Picks, Bans und die
 * eigenen Rollen übernommen. Eine von Hand geänderte Rolle eines schon übernommenen Champions bleibt erhalten.
 */
let appliedSelect = null;
let lcuStateFetched = false;

/**
 * Übernimmt die Champion-Auswahl aufs Brett. Läuft auf Modulebene (nicht im Hook von `DraftView`), damit auch bei
 * geschlossenem Draft-Tab kein Pick verloren geht und die Archiv-Aufnahme das volle Brett sieht.
 */
function applyChampSelect() {
  const { lcu, data } = store.get();
  const champSelect = lcu && lcu.status === 'CHAMP_SELECT' ? lcu.champSelect : null;
  if (!champSelect || !data?.championByKey) {
    return;
  }
  const signature = JSON.stringify([champSelect.gameId, champSelect.ally.map((m) => [m.champion, m.role]),
    champSelect.enemy.map((m) => m.champion), champSelect.bans]);
  if (signature === appliedSelect) {
    return;
  }
  {
    const views = store.get().views;
    const view = views.draft || DEFAULTS;
    const setView = (patch) => store.set({ views: { ...store.get().views, draft: { ...view, ...patch } } });
    const sameGame = appliedSelect !== null && JSON.parse(appliedSelect)[0] === champSelect.gameId;
    appliedSelect = signature;
    const known = (key) => data.championByKey.has(key);
    const toSlots = (members, previous) => {
      const slots = Array(TEAM_SIZE).fill(null);
      const taken = new Set();
      members.slice(0, TEAM_SIZE).forEach((m, i) => {
        if (!m.champion || !known(m.champion)) {
          return;
        }
        const before = sameGame ? previous.find((s) => s && s.champion === m.champion) : null;
        let role = before ? before.role : m.role || null;
        // Eine Rolle darf nur einmal fest vergeben sein; sonst wird der spätere Platz automatisch zugeteilt.
        if (role && taken.has(role)) {
          role = null;
        }
        if (role) {
          taken.add(role);
        }
        slots[i] = { champion: m.champion, role };
      });
      return slots;
    };
    setView({
      ally: toSlots(champSelect.ally, view.ally), enemy: toSlots(champSelect.enemy, view.enemy),
      bans: champSelect.bans.filter(known).slice(0, MAX_BANS), picker: null,
      // Eine neue Champion-Auswahl ersetzt ein aus dem Archiv geladenes Serienspiel samt dessen Sperren.
      ...(sameGame ? {} : { fearlessContext: null, loadedDraft: null }),
    });
  }
}

store.subscribe(applyChampSelect);

function useClientSync() {
  const lcu = useStore((s) => s.lcu);
  useEffect(() => {
    // Anfangszustand einmal holen, danach kommen Änderungen als Ereignis.
    if (!lcuStateFetched) {
      lcuStateFetched = true;
      api.get('/api/lcu').then((state) => store.set({ lcu: state })).catch(() => { lcuStateFetched = false; });
    }
  }, []);
  const champSelect = lcu && lcu.status === 'CHAMP_SELECT' ? lcu.champSelect : null;
  const toggle = (enabled) => api.post('/api/lcu', { enabled }).then((state) => store.set({ lcu: state }))
    .catch((error) => store.set({ lcu: { status: 'UNREACHABLE', message: error.message } }));
  return { lcu, champSelect, toggle };
}

const CLIENT_STATUS = {
  CONNECTING: 'Suche den League-Client …',
  NO_CLIENT: 'League-Client nicht gefunden',
  IDLE: 'Verbunden, wartet auf die Champion-Auswahl',
  CHAMP_SELECT: 'Champion-Auswahl wird übernommen',
};


function ClientTile({ lcu, onToggle }) {
  const advancedTips = useAdvancedTips();
  const enabled = Boolean(lcu) && lcu.status !== 'OFF';
  const live = enabled && lcu.status === 'CHAMP_SELECT';
  return html`<${ModeTile} kind="client" icon="plug" title="League-Client" on=${enabled} live=${live}
    status=${enabled ? CLIENT_STATUS[lcu.status] || lcu.message || 'An' : 'Picks und Bans live übernehmen'}
    tip=${advancedTips ? 'Liest während der Champion-Auswahl Picks, Bans und eure Rollen aus dem League-Client (nur lesend, wie DraftGap). Keine Namen, keine Aktionen im Client.' : undefined}
    onClick=${() => onToggle(!enabled)} />`;
}

// ------------------------------------------------------------------ Fearless-Serie


/**
 * „Beste Picks“ beginnt für dein Team: beim Start der App (auch wenn zuletzt der Gegner gewählt war) und bei jedem Wechsel
 * auf den Reiter. Zum Gegner wechselt die Seite nur von selbst, wenn ein Gegner-Pick entfernt wird (am Brett oder per
 * Klick im Archiv), oder von Hand.
 */
let sideResetDone = false;

export function DraftView() {
  const data = useStore((s) => s.data);
  const advancedTips = useAdvancedTips();
  const dataSource = useStore((s) => s.dataSource);
  const [view, setView] = useViewState('draft', DEFAULTS);
  useEffect(() => {
    if (!sideResetDone) {
      sideResetDone = true;
      if (view.side !== 'ally') {
        setView(ownSidePatch());
      }
    }
  }, []);
  const fearless = useFearless();
  // Start-Formular der Serie: geöffnet über die Fearless-Kachel, angezeigt in der Fearless-Zeile.
  const [fearlessForm, setFearlessForm] = useState(null);
  const fearlessActive = fearless.state?.active || null;
  const fearlessContext = view.fearlessContext || null;
  // Champion-Key → Spiel, in dem er gespielt wurde. Ein geladenes Serienspiel bringt seine eigenen Sperren mit.
  const lockedList = fearlessContext ? fearlessContext.locked : fearlessActive ? fearless.state.locked : NO_LOCKS;
  const locked = useMemo(() => new Map(lockedList.map((l) => [l.champion, l.game])), [lockedList]);
  const { result: plainResult, error, loading, completing, requestId } = useDraftResult(view, dataSource, locked);
  const ownMatchups = useOwnMatchups();
  const ownMastery = ownMatchups?.mastery || null;
  const client = useClientSync();
  const hints = useMemo(() => {
    const cs = client.champSelect;
    return cs ? { ally: cs.ally, enemy: cs.enemy } : { ally: [], enemy: [] };
  }, [client.champSelect]);
  const localChampion = localChampionOf(view.ally, hints.ally);
  // Mastery einrechnen: nur mit eigenem Konto und bekannter eigener Rolle, ohne neue Anfrage.
  const masteryOn = Boolean(view.mastery && ownMastery);
  // Immer aufrufen: Es merkt sich die Filterrolle auch, solange die Option noch aus ist.
  const ownMasteryRole = masteryRoleOf(view, plainResult?.slots, localChampion, hints.ally);
  const masteryRole = masteryOn ? ownMasteryRole : null;
  const result = useMemo(() => withMastery(plainResult, masteryOn ? ownMastery : null, masteryRole), [plainResult, ownMastery, masteryOn, masteryRole]);
  // Für die Archiv-Aufnahme (Modulebene) merken, was das Brett an Auto-Rollen zeigt; ohne offenen Tab gibt es nichts.
  useEffect(() => {
    shownSlots = loading || !result ? null : result.slots;
    return () => {
      shownSlots = null;
    };
  }, [result, loading]);
  const sourceLabel = useSourceLabel();
  // Markierungen (Favoriten, Marvins-Liste) am Brett nur am eigenen Pick und am direkten Lane-Gegner.
  const own = { role: ownRoleOf(view, loading ? null : result?.slots, localChampion), champion: localChampion };
  const ownLane = useMemo(() => ownLaneOf(ownMatchups, view, loading ? null : result, localChampion, Boolean(view.ownAnyRole)),
    [ownMatchups, view.ally, view.enemy, view.side, view.role, view.loadedDraft, view.ownAnyRole, loading, result, localChampion]);

  useLaneJump({ result, loading, ownRole: own.role, view, gameId: client.champSelect?.gameId ?? null,
    archived: Boolean(view.loadedDraft || fearlessContext), onJump: () => setView({ tab: 'analysis' }) });

  const used = useMemo(() => new Set([...view.ally, ...view.enemy].filter(Boolean).map((s) => s.champion).concat(view.bans)),
    [view.ally, view.enemy, view.bans]);
  // Gesperrte Champions auf dem Brett, z. B. aus dem Client-Abgleich in einer Ranked-Auswahl bei vergessener Serie.
  const lockedOnBoard = useMemo(() => [...view.ally, ...view.enemy].filter((s) => s && locked.has(s.champion))
    .map((s) => s.champion), [view.ally, view.enemy, locked]);

  const assign = (picker, champion) => {
    if (picker.team === 'bans') {
      setView({ bans: [...view.bans, champion], picker: null });
    } else {
      const team = [...view[picker.team]];
      team[picker.index] = { champion, role: picker.role || null };
      setView({ [picker.team]: team, picker: null });
    }
  };

  // Pick, dessen Rolle gerade geändert wurde: Er zeigt einen Spinner, bis seine Daten nachgeladen sind.
  const [pendingRole, setPendingRole] = useState(null);
  // Auch bei gemerktem Ergebnis: Dann bleibt "loading" false, nur das Ergebnis wechselt.
  useEffect(() => {
    if (!loading) {
      setPendingRole(null);
    }
  }, [loading, result]);

  // Geladener Archiv-Draft: eigene Rolle von Hand setzen (Menü „Das bin ich“), gleich im Eintrag gespeichert.
  const setOwnRole = view.loadedDraft ? (role) => {
    const target = view.loadedDraft;
    setView({ loadedDraft: { ...target, ownRole: role } });
    api.put(`/api/draft-archive/${target.id}`, { ownRole: role })
      .then(bumpDraftArchive)
      .catch((error) => toast(`Eigene Rolle nicht gespeichert: ${error.message || error}`));
  } : null;

  const setSlotRole = (teamName, index, role) => {
    setPendingRole(`${teamName}:${view[teamName][index].champion}`);
    // Eine fest vergebene Rolle wandert: Der bisherige Champion dieser Rolle wird wieder automatisch zugeteilt.
    const team = view[teamName].map((slot, i) => {
      if (i === index) {
        return { ...slot, role: role || null };
      }
      return slot && role && slot.role === role ? { ...slot, role: null } : slot;
    });
    // Ein geladener gespeicherter Draft wird erst mit „Rollen speichern“ überschrieben.
    setView({ [teamName]: team });
  };

  const stored = storedTarget(view, fearless.state);
  const storedState = stored ? compareStored(stored, view.ally, view.enemy) : null;
  const [savingRoles, setSavingRoles] = useState(false);
  const saveRoles = (board) => {
    setSavingRoles(true);
    // Die jetzt angezeigten Auto-Rollen gehen mit (nur zum Sortieren); ohne passende Analyse bleibt die Liste leer.
    saveStoredRoles(stored, { ...board, shownRoles: shownRolesOf(view, loading ? null : result?.slots) }, setView)
      .then((also) => toast(`Rollen ${stored.kind === 'game' ? `in Game ${stored.number} der Serie` : 'im gespeicherten Draft'} übernommen${also}`))
      .catch((e) => toast(`Rollen nicht gespeichert: ${e.message || e}`))
      .finally(() => setSavingRoles(false));
  };

  // Ein entfernter Gegner-Pick schaltet „Beste Picks“ auf den Gegner um (was an seiner Stelle am stärksten wäre);
  // sonst bleibt die Seite, wie sie ist.
  const clearSlot = (teamName, index) => {
    const team = [...view[teamName]];
    team[index] = null;
    setView({ [teamName]: team, ...(teamName === 'enemy' ? { side: 'enemy' } : {}) });
  };

  const takeSuggestion = (suggestion) => {
    // Während des Ladens gehören die angezeigten Vorschläge noch zum vorherigen Draft.
    const team = view.side;
    const roleTaken = view[team].some((slot) => slot && slot.role === suggestion.role);
    if (loading || !result || result.side !== team || used.has(suggestion.champion) || locked.has(suggestion.champion) || roleTaken) {
      return;
    }
    const index = view[team].findIndex((slot) => !slot);
    if (index >= 0) {
      assign({ team, index, role: suggestion.role }, suggestion.champion);
    }
  };

  const reset = () => setView({ ally: DEFAULTS.ally, enemy: DEFAULTS.enemy, bans: [], fearlessContext: null, loadedDraft: null });
  const picks = view.ally.filter(Boolean).length + view.enemy.filter(Boolean).length;

  return html`<div class="page draft">
    <section class="draft-board">
      <${TeamColumn} title="Dein Team" team="ally" slots=${view.ally} result=${result} data=${data} pending=${pendingRole} hints=${hints.ally} own=${own} onOwnRole=${setOwnRole}
        onPick=${(index) => setView({ picker: { team: 'ally', index } })} onRole=${setSlotRole} onClear=${clearSlot} />
      <div class="draft-center">
        <${WinPanel} analysis=${result?.analysis} picks=${picks} loading=${loading} completing=${completing} />
        <${BanRow} bans=${view.bans} data=${data} onAdd=${() => setView({ picker: { team: 'bans' } })}
          onRemove=${(key) => setView({ bans: view.bans.filter((b) => b !== key) })} />
        <div class="draft-modes">
          <${FearlessTile} fearless=${fearless} form=${fearlessForm} setForm=${setFearlessForm} />
          <${ClientTile} lcu=${client.lcu} onToggle=${client.toggle} />
        </div>
        <div class="draft-actions">
          <div class="draft-actions-main">
            ${storedState && storedState.sameChampions ? html`
              <${Button} icon="trash" kind="icon" onClick=${reset} disabled=${picks === 0 && view.bans.length === 0 && !fearlessContext}
                title="Draft leeren" tip="Draft leeren" />
              <${Button} icon="ok" kind=${storedState.rolesChanged ? 'icon primary' : 'icon'} onClick=${() => saveRoles(storedState.board)}
                disabled=${savingRoles || !storedState.rolesChanged || (loading && stored.kind === 'draft')}
                title=${storedState.rolesChanged ? 'Rollen speichern' : 'Gespeichert'}
                tip=${(storedState.rolesChanged ? 'Rollen speichern: in den gespeicherten Draft übernehmen' : 'Gespeichert: Rollen sind im gespeicherten Draft')
                  + (advancedTips ? `. Überschreibt nur die Rollen ${stored.kind === 'game' ? `von Game ${stored.number} der Fearless-Serie` : 'des geladenen Drafts im Archiv'}; mit anderen Champions entsteht wie bisher ein neuer Draft` : '')} />`
              : html`<${Button} icon="trash" onClick=${reset} disabled=${picks === 0 && view.bans.length === 0 && !fearlessContext}>Draft leeren<//>`}
          </div>
          <div class="draft-actions-side">
            <${QuickFilter} view=${view} setView=${setView} result=${result} />
            <${DraftOptions} view=${view} setView=${setView} sourceLabel=${sourceLabel} data=${data} ownMastery=${ownMastery} />
          </div>
        </div>
      </div>
      <${TeamColumn} title="Gegner" team="enemy" slots=${view.enemy} result=${result} data=${data} pending=${pendingRole} hints=${hints.enemy} own=${own}
        ownLane=${ownLane} onPick=${(index) => setView({ picker: { team: 'enemy', index } })} onRole=${setSlotRole} onClear=${clearSlot} />
    </section>
    <${FearlessPanel} fearless=${fearless} form=${fearlessForm} setForm=${setFearlessForm} view=${view} setView=${setView} data=${data} locked=${locked}
      analysisSlots=${loading ? null : result?.slots}
      boardComplete=${picks === 2 * TEAM_SIZE} lcuStatus=${client.lcu?.status} conflicts=${client.champSelect ? lockedOnBoard : NO_LOCKS} />

    ${error ? html`<${ErrorNote} prefix="Draft konnte nicht berechnet werden" error=${error} />` : null}
    ${loading || completing ? html`<${ProgressNote} requestId=${requestId} completing=${completing} />` : null}
    ${result && result.warnings.length ? html`<ul class="draft-warnings">
      ${result.warnings.map((w, i) => html`<li key=${i}><${Icon} name="alert" size=${14} /> ${w}</li>`)}
    </ul>` : null}

    <div class="draft-tabs">
      <${Segmented} label="Bereich" value=${view.tab}
        onChange=${(tab) => setView(tab === 'picks' && view.tab !== 'picks' && view.side !== 'ally' ? { tab, ...ownSidePatch() } : { tab })}
        options=${[{ value: 'picks', label: 'Beste Picks' }, { value: 'analysis', label: 'Draft-Analyse' }, { value: 'archive', label: 'Archiv' }]} />
      ${view.tab === 'archive' ? null : html`<${ActiveOptions} view=${view} setView=${setView} ownMastery=${ownMastery} />`}
    </div>

    ${view.tab === 'archive' ? html`<${Archive} data=${data} view=${view} setView=${setView} />`
      : !result ? (loading ? null : html`<${Empty} title="Noch keine Daten" />`)
      : view.tab === 'picks'
        ? html`<${Suggestions} result=${result} data=${data} view=${view} setView=${setView} onTake=${takeSuggestion} busy=${loading}
          ownLane=${ownLane} masteryHint=${masteryOn && !masteryRole} />`
        : html`<${Analysis} result=${result} data=${data} picks=${picks} ownRole=${own.role} ready=${!loading && !completing} />`}

    ${view.picker ? html`<${ChampionPicker} data=${data} used=${used} locked=${locked} markAvoid=${view.picker.team === 'ally'}
      title=${view.picker.team === 'bans' ? 'Champion bannen' : view.picker.team === 'ally' ? 'Pick für dein Team' : 'Pick des Gegners'}
      onChoose=${(champion) => assign(view.picker, champion)} onClose=${() => setView({ picker: null })} />` : null}
    ${view.avoidPicker ? html`<${AvoidPicker} data=${data} onClose=${() => setView({ avoidPicker: false })} />` : null}
    ${view.favoritePicker ? html`<${FavoritePicker} data=${data} onClose=${() => setView({ favoritePicker: false })} />` : null}
  </div>`;
}

function ProgressNote({ requestId, completing }) {
  const progress = useStore((s) => s.draftProgress);
  const loads = progress && progress.requestId === requestId && progress.done < progress.total;
  const counter = loads ? ` ${progress.done} von ${progress.total}` : '';
  const text = completing
    ? `Vorschläge sind aktuell, die Analyse wird vervollständigt …${counter}`
    : loads
      ? `Lade Daten von Lolalytics …${counter} (neue Daten brauchen je etwa 2 Sekunden)`
      : 'Berechne Draft …';
  return html`<${Loading} text=${text} />`;
}

// ------------------------------------------------------------------ Eingabe

const sharePercent = (share) => (share > 0 && share < 0.005 ? '<1 %' : `${Math.round((share || 0) * 100)} %`);

/**
 * Rolle eines Picks: Ohne Vorgabe gilt die häufigste Rolle des Champions (bei Doppelbelegung die wahrscheinlichste
 * Verteilung im Team). Ein Klick öffnet die Auswahl; danach lädt nur dieser Pick seine Daten neu.
 */
function RolePicker({ champion, slot, prediction, shares, pending, onChoose, ownRole = null }) {
  const [open, setOpen] = useState(false);
  const advancedTips = useAdvancedTips();
  const box = useRef();
  useDismiss(open, box, () => setOpen(false));

  const auto = !slot.role;
  const role = slot.role || prediction?.role || null;
  const choose = (value) => {
    setOpen(false);
    if (value !== (slot.role || '')) {
      onChoose(value);
    }
  };
  const tip = !role ? 'Rolle wird ermittelt'
    : auto ? `Automatisch: ${roleLabel(role)}${shares ? `, ${sharePercent(shares[role])} der Spiele` : ''}. Klicken, um eine andere Rolle zu wählen.`
      : `Fest gewählt: ${roleLabel(role)}. Klicken zum Ändern.`;
  return html`<div class="draft-role" ref=${box}>
    <button type="button" class=${`draft-role-chip ${auto ? 'auto' : 'fixed'}`} aria-haspopup="menu" aria-expanded=${open}
      aria-label=${`Rolle von ${champion.name}: ${role ? roleLabel(role) : 'wird ermittelt'}${auto ? ', automatisch' : ''}`}
      data-tip=${open || !advancedTips ? undefined : tip} onClick=${() => setOpen(!open)}>
      ${pending ? html`<${Spinner} small />` : null}
      <span>${role ? roleLabel(role) : '…'}</span>
      ${auto && role ? html`<span class="draft-role-auto">Auto</span>` : null}
      <span class="draft-role-caret" aria-hidden="true">▾</span>
    </button>
    ${open ? html`<div class="draft-role-menu" role="menu" aria-label=${`Rolle von ${champion.name}`}>
      ${ROLES.map((r) => html`<button type="button" key=${r.value} role="menuitemradio" aria-checked=${role === r.value}
        class=${`${role === r.value ? 'active' : ''} ${shares && shares[r.value] < 0.02 ? 'rare' : ''}`}
        onClick=${() => choose(r.value)}>
        <span>${r.label}</span>${shares ? html`<span class="small">${sharePercent(shares[r.value])}</span>` : null}
      </button>`)}
      ${!auto ? html`<button type="button" role="menuitem" class="draft-role-reset" onClick=${() => choose('')}>Automatisch</button>` : null}
      ${ownRole && role ? html`<button type="button" role="menuitem" class="draft-role-reset"
        onClick=${() => { setOpen(false); ownRole.set(ownRole.mine ? null : role); }}>${ownRole.mine ? 'Bin ich nicht' : 'Das bin ich'}</button>` : null}
    </div>` : null}
  </div>`;
}

/**
 * Markiert ein Platz Favoriten und Marvins-Liste? Nur der eigene Pick (Champion aus dem Client oder Platz auf der
 * eigenen Rolle) und der Gegner auf der eigenen Rolle; ohne bekannte eigene Rolle nur der eigene Champion.
 */
function isOwnMatchup(own, ally, champion, role) {
  if (ally && own.champion != null && champion === own.champion) {
    return true;
  }
  return Boolean(own.role && role === own.role);
}

function TeamColumn({ title, team, slots, result, data, pending, hints = [], ownLane = null, own = NO_OWN, onOwnRole = null, onPick, onRole, onClear }) {
  const predicted = new Map((result?.slots[team] || []).map((s) => [s.champion, s]));
  const favorites = useFavorites();
  const avoid = useAvoid();
  const advancedTips = useAdvancedTips();
  return html`<section class=${`draft-team ${team}`}>
    <h3>${title}</h3>
    ${slots.map((slot, index) => {
      if (!slot) {
        // Aus dem Client: Ansage oder Hover eines eigenen Mitspielers, der noch nicht gesperrt hat.
        const hint = hints[index];
        const intent = hint && hint.intent ? data.championByKey.get(hint.intent) : null;
        const label = intent ? `${hint.picking ? 'Zeigt' : 'Ansage'}: ${intent.name}`
          : hint && hint.picking ? 'Wählt gerade …' : 'Champion wählen';
        return html`<button type="button" key=${index} class=${`draft-slot empty-slot ${hint && hint.picking ? 'picking' : ''}`}
          onClick=${() => onPick(index)} data-tip=${intent ? 'Noch nicht gesperrt, zählt nicht zur Analyse' : undefined}>
          ${intent ? html`<span class="draft-intent"><${Img} src=${intent.icon} size=${40} /></span>`
            : html`<span class="draft-plus"><${Icon} name="plus" size=${18} /></span>`}
          <span class="muted">${label}</span>${intent && hint.local && favorites.has(intent.key) ? html`<${FavoriteMark} size=${13} />` : null}
          ${hint && hint.local ? html`<${Tag} kind="soft">Du<//>` : null}
        </button>`;
      }
      const champion = data.championByKey.get(slot.champion);
      // Die Antwort kann noch zum vorherigen Draft gehören: nur verwenden, wenn sie die gewählte Rolle schon kennt.
      const prediction = predicted.get(slot.champion);
      const current = prediction && (!slot.role || prediction.role === slot.role) ? prediction : null;
      // Eigenes Team: Build (Match-Statistik); Gegner: beste Picks dagegen (Counters).
      const ally = team === 'ally';
      const role = slot.role || current?.role || null;
      // Hervorgehoben werden nur dein Pick und dein Lane-Gegner (Team-Farbe); Favoriten färben das Brett nicht.
      const mine = isOwnMatchup(own, ally, slot.champion, role);
      // Marvins-Liste gilt nur für dich, also nur am eigenen Pick.
      const avoided = mine && ally && avoid.has(slot.champion);
      // Gegner auf deiner Rolle: deine Bilanz gegen ihn, auch im geladenen Draft nur am Lane-Gegner (Nutzerwunsch
      // 05.12.2026). Nur bei unbekannter eigener Rolle steht sie an jedem Gegner.
      const laneEnemy = !ally && ownLane && (!ownLane.role || ownLane.enemyByRole.get(ownLane.role) === slot.champion);
      return html`<div key=${index} class=${`draft-slot ${mine ? 'own-matchup' : ''} ${avoided ? 'avoid' : ''}`}
        data-tip=${advancedTips && mine ? (ally ? 'Dein Pick' : 'Dein Lane-Gegner') : undefined}>
        <button type="button" class="icon-link draft-slot-icon" onClick=${() => openChampion(champion, ally ? 'stats' : 'counters', role)}
          aria-label=${`${champion.name}: ${ally ? 'Match-Statistik' : 'Counters'} öffnen`}
          data-tip=${!advancedTips ? undefined : ally ? `Build von ${champion.name} öffnen (Match-Statistik)` : `Counters gegen ${champion.name} öffnen`}>
          <${Img} src=${champion.icon} size=${40} />
        </button>
        <button type="button" class="draft-slot-champion" onClick=${() => onPick(index)} data-tip=${advancedTips ? 'Champion ändern' : undefined}>
          ${avoided || laneEnemy ? html`<span class="draft-name-stack"><span class="draft-name">${champion.name}</span>
              ${avoided ? html`<span class="draft-tag-row"><${AvoidTag} /></span>` : null}
              ${laneEnemy ? html`<${OwnLaneRecord} ownLane=${ownLane} champion=${slot.champion} data=${data} />` : null}</span>`
            : html`<span class="draft-name">${champion.name}</span>`}
        </button>
        <${RolePicker} champion=${champion} slot=${slot} prediction=${current} shares=${prediction?.shares}
          pending=${pending === `${team}:${slot.champion}`} onChoose=${(role) => onRole(team, index, role)}
          ownRole=${ally && onOwnRole ? { mine: Boolean(role && own.role === role), set: onOwnRole } : null} />
        <${Button} icon="x" kind="icon" title=${`${champion.name} entfernen`} onClick=${() => onClear(team, index)} />
      </div>`;
    })}
  </section>`;
}

function BanRow({ bans, data, onAdd, onRemove }) {
  const favorites = useFavorites();
  return html`<div class="draft-bans" aria-label="Bans">
    <span class="muted small">Bans</span>
    ${bans.map((key) => {
      const champion = data.championByKey.get(key);
      const favorite = favorites.has(key);
      return html`<button type="button" key=${key} class=${`draft-ban ${favorite ? 'favorite' : ''}`} onClick=${() => onRemove(key)}
        data-tip=${`${champion.name}${favorite ? ' (Favorit)' : ''}: Ban entfernen`}>
        <${Img} src=${champion.icon} size=${30} />${favorite ? html`<${FavoriteMark} size=${11} tip="" />` : null}
      </button>`;
    })}
    ${bans.length < MAX_BANS ? html`<button type="button" class="draft-ban add" onClick=${onAdd} aria-label="Ban hinzufügen"><${Icon} name="plus" size=${15} /></button>` : null}
  </div>`;
}

/** Auswahl für die Marvins-Liste: bleibt offen, damit sich mehrere Champions nacheinander hinzufügen lassen. */
function AvoidPicker({ data, onClose }) {
  const avoid = useAvoid();
  return html`<${ChampionPicker} data=${data} used=${avoid} locked=${NO_PICKER_LOCKS} title="Besser nicht spielen: zur Marvins-Liste"
    onChoose=${(key) => toggleAvoid(key)} onClose=${onClose} />`;
}

/** Auswahl für neue Favoriten; bleibt offen wie die der Marvins-Liste. */
function FavoritePicker({ data, onClose }) {
  const favorites = useFavorites();
  return html`<${ChampionPicker} data=${data} used=${favorites} locked=${NO_PICKER_LOCKS} title="Zu den Favoriten"
    onChoose=${(key) => toggleFavorite(key)} onClose=${onClose} />`;
}

function ChampionPicker({ data, used, locked, title, onChoose, onClose, markAvoid = false }) {
  const [query, setQuery] = useState('');
  const marksOf = useDraftMarks(markAvoid);
  const matches = useMemo(() => {
    const q = normalize(query);
    return [...data.champions]
      .filter((c) => c.name.toLowerCase().includes(q))
      .sort((a, b) => a.name.localeCompare(b.name, 'de'));
  }, [query, data]);
  const chooseFirst = () => {
    const first = matches.find((c) => !used.has(c.key) && !locked.has(c.key));
    if (first) {
      onChoose(first.key);
    }
  };
  return html`<${PickerDialog} title=${title} query=${query} onQuery=${setQuery} onEnter=${chooseFirst} onClose=${onClose}
    placeholder="Champion suchen, Enter wählt den ersten">
    ${matches.map((c) => {
      const marks = marksOf(c.key);
      // Fearless-Sperre: nicht wählbar, aber mit Tooltip (deaktivierte Buttons zeigen keinen).
      const game = locked.get(c.key);
      return html`<button type="button" key=${c.key} disabled=${used.has(c.key)} aria-disabled=${game ? 'true' : undefined}
        onClick=${() => !game && onChoose(c.key)} class=${`${marks.cls} ${game ? 'locked' : ''}`}
        data-tip=${game ? `${c.name}: in Game ${game} gespielt (Fearless)` : undefined}>
        <${Img} src=${c.icon} size=${48} /><span>${c.name}</span>
        ${marks.favorite ? html`<${FavMark} size=${13} practice=${marks.practice} />` : null}
        ${marks.practice || marks.offMeta ? html`<span class="draft-picker-tags"><${FavTags} practice=${marks.practice} offMeta=${marks.offMeta} /></span>` : null}
        ${marks.avoid ? html`<span class="avoid-mark" aria-label="Besser nicht spielen"><${Icon} name="x" size=${12} /></span>` : null}
        ${game ? html`<span class="draft-lock-mark"><${Icon} name="lock" size=${12} /></span>` : null}
      </button>`;
    })}
  <//>`;
}

// ------------------------------------------------------------------ Vorschläge

/** Spalten der Tabelle „Weitere Picks“; Klick auf den Kopf sortiert, Zahlen zuerst absteigend. */
function suggestionColumns(data, ownLane, parts) {
  const ownMatch = (s) => ownLaneMatch(ownLane, s.champion, s.role)?.mine;
  const own = ownLane ? [{ key: 'own', title: 'Du', tip: 'Deine Bilanz mit diesem Champion gegen den Lane-Gegner auf dieser Rolle (eigene Konten)',
    value: (s) => { const m = ownMatch(s); return m ? m.wins / m.games + m.games / 1000 : -1; } }] : [];
  return [
    { key: 'rank', title: '#', firstDir: 1, tip: 'Rang in der Gesamtwertung', value: (s) => s.rank },
    { key: 'name', title: 'Champion', firstDir: 1, value: (s) => data.championByKey.get(s.champion)?.name ?? String(s.champion) },
    { key: 'role', title: 'Rolle', firstDir: 1, value: (s) => ROLES.findIndex((r) => r.value === s.role) },
    { key: 'winRate', title: 'Team-WR', tip: 'Winrate des Teams mit diesem Pick', value: (s) => s.winRate },
    { key: 'delta', title: 'Δ', tip: 'Änderung gegenüber dem Draft ohne diesen Pick', value: (s) => s.delta },
    ...parts.map((p) => ({ key: p.field, title: p.single, tip: `${p.question} ${p.column}`, value: (s) => s[p.field] })),
    { key: 'pickRate', title: 'Pickrate', tip: 'Pickrate auf dieser Rolle in den letzten 30 Tagen', value: (s) => s.pickRate },
    { key: 'games', title: 'Spiele', tip: 'Spiele auf dieser Rolle in den letzten 30 Tagen', value: (s) => s.games },
    ...own,
  ];
}

function Suggestions({ result, data, view, setView, onTake, busy, ownLane: ownLaneAll = null, masteryHint = false }) {
  // Deine Bilanz nur an Vorschlägen für dein Team: Gegner-Picks spielst nicht du.
  const ownLane = result.side === 'ally' ? ownLaneAll : null;
  const openRoles = ROLES.filter((r) => result.openRoles.includes(r.value));
  const role = view.role && result.openRoles.includes(view.role) ? view.role : '';
  const favorites = useFavorites();
  const favoriteInfo = useFavoriteInfo();
  // Nur für dein Team: Favoriten mit festen Rollen erscheinen nur dort; „Nur Favoriten“ blendet alle anderen aus.
  const ally = result.side === 'ally';
  const favoritesOnly = ally && Boolean(view.favoritesOnly);
  const rows = useMemo(() => result.suggestions.filter((s) => {
    const roles = ally && favorites.has(s.champion) ? favoriteInfo[s.champion]?.roles : null;
    return (!role || s.role === role)
      && (!roles || roles.length === 0 || roles.includes(s.role)) && (!favoritesOnly || favorites.has(s.champion));
  }), [result, role, ally, favorites, favoriteInfo, favoritesOnly]);
  const top = rows.slice(0, TOP_PICKS);
  // Die Spalte „Mastery“ nur, wo sie etwas aussagt: deine Rolle ist offen und in der Liste zu sehen.
  const parts = ratingParts(Boolean(result.masteryInSuggestions) && rows.some((s) => s.mastery));
  const columns = useMemo(() => suggestionColumns(data, ownLane, parts), [data, ownLane, parts.length]);
  const sort = activeSort(columns, { key: view.restSort || 'rank', dir: view.restDir || 1 });
  // Sortiert werden alle übrigen Vorschläge, angezeigt die ersten; der Rang bleibt der aus der Gesamtwertung.
  const rest = useMemo(() => sortRows(rows.slice(TOP_PICKS).map((s, i) => ({ ...s, rank: i + TOP_PICKS + 1 })), columns, sort)
    .slice(0, MAX_TABLE_ROWS), [rows, columns, sort.key, sort.dir]);
  const headCell = (column) => html`<${SortColumnTh} key=${column.key} sort=${sort} colKey=${column.key} title=${column.title}
    tip=${column.tip} firstDir=${column.firstDir || -1} initial=${{ key: 'rank', dir: 1 }}
    onSort=${({ key, dir }) => setView({ restSort: key, restDir: dir })} />`;
  const advancedTips = useAdvancedTips();
  // Marvins-Liste nur bei Vorschlägen für dein Team: Gegner-Picks spielst nicht du.
  const marksOf = useDraftMarks(result.side === 'ally');
  const sideText = result.side === 'ally' ? 'dein Team' : 'den Gegner';
  const baseText = result.side === 'ally' ? 'deines Teams' : 'des Gegners';

  return html`<div class=${`draft-suggestions ${busy ? 'busy' : ''}`}>
    <div class="draft-filters">
      <${Segmented} label="Empfehlungen für" value=${view.side} onChange=${(side) => setView(side === 'ally' && view.side !== 'ally' ? ownSidePatch() : { side })}
        options=${[{ value: 'ally', label: 'Für mein Team' }, { value: 'enemy', label: 'Für den Gegner' }]} />
      <${Segmented} label="Rolle" value=${role} onChange=${(value) => setView({ role: value })}
        options=${[{ value: '', label: 'Alle offenen' }, ...openRoles]} />
      ${masteryHint && ally ? html`<span class="muted small">Mastery zählt, sobald du deine Rolle wählst</span>` : null}
    </div>
    ${rows.length === 0 ? html`<${Empty} title="Keine Vorschläge">
      ${result.openRoles.length === 0 ? 'Dieses Team ist vollständig.'
        : favoritesOnly ? 'Kein Favorit unter den Vorschlägen. Schalte „Nur Favoriten“ in den Optionen aus, senke die Pickrate oder prüfe die Rollen deiner Favoriten.'
        : view.rarePicks ? 'Senke die Mindestspiele oder wähle eine andere Rolle.' : 'Senke die Pickrate, zeige seltene Picks oder wähle eine andere Rolle.'}<//>` : html`
      <h3 class="draft-section-title">Top ${top.length} für ${sideText}${role ? ` auf ${roleLabel(role)}` : ''}</h3>
      <div class="draft-top">
        ${top.map((s, i) => html`<${TopCard} key=${`${s.champion}-${s.role}`} rank=${i + 1} suggestion=${s} data=${data} onTake=${onTake} baseText=${baseText}
          marks=${marksOf(s.champion)} parts=${parts}
          ownMatch=${ownLaneMatch(ownLane, s.champion, s.role)} />`)}
      </div>
      ${rest.length ? html`<${Card} title="Weitere Picks">
        <div class="grid-scroll"><table class="data draft-table">
          <thead><tr>${columns.map(headCell)}</tr></thead>
          <tbody>${rest.map((s) => {
            const champion = data.championByKey.get(s.champion);
            const marks = marksOf(s.champion);
            return html`<tr key=${`${s.champion}-${s.role}`} class=${`draft-row ${marks.cls}`} onClick=${() => onTake(s)} data-tip=${advancedTips ? 'Pick übernehmen' : undefined}>
              <td class="muted">${s.rank}</td>
              <td><span class="draft-cell-champion">${champion ? html`<${Img} src=${champion.icon} size=${26} />` : null}${champion?.name || s.champion}${marks.favorite ? html`<${FavMark} size=${13} practice=${marks.practice} />` : null}<${FavTags} practice=${marks.practice} offMeta=${marks.offMeta} />${marks.avoid ? html`<${AvoidTag} />` : null}</span></td>
              <td>${roleLabel(s.role)}</td><td><strong>${percent(s.winRate)}</strong></td>
              <td class=${toneOf(s.delta * 100)}>${signed(s.delta * 100)}</td>
              ${parts.map((p) => html`<td key=${p.field} class=${toneOf(impact(s[p.field] || 0))} data-tip=${p.field === 'masteryRating' ? masteryTip(s.mastery) : undefined}>${partText(s[p.field])}</td>`)}
              <td class="muted" data-tip=${advancedTips ? `${percent(s.laneShare)} der Spiele von ${champion?.name || s.champion} auf dieser Rolle` : undefined}>${percent(s.pickRate, 2)}</td>
              <td class="muted">${count(s.games)}</td>
              ${ownLane ? html`<td><${OwnPickRecord} match=${ownLaneMatch(ownLane, s.champion, s.role)} champion=${s.champion} data=${data} empty="–" /></td>` : null}
            </tr>`;
          })}</tbody>
        </table></div>
      <//>` : null}`}
  </div>`;
}

function TopCard({ rank, suggestion: s, data, onTake, baseText, marks, parts, ownMatch = null }) {
  const advancedTips = useAdvancedTips();
  const champion = data.championByKey.get(s.champion);
  const favorites = useFavorites();
  const details = [...s.details].sort((a, b) => Math.abs(b.rating) - Math.abs(a.rating)).slice(0, 3);
  const { favorite, practice, offMeta, avoid } = marks;
  return html`<button type="button" class=${`draft-top-card ${rank === 1 ? 'best' : ''} ${marks.cls}`} onClick=${() => onTake(s)}
    data-tip=${advancedTips ? `Pick übernehmen · Winrate ${baseText} mit diesem Pick` : undefined}>
    <span class="draft-rank">${rank}</span>
    <span class="draft-top-head">
      ${champion ? html`<${Img} src=${champion.icon} size=${48} />` : null}
      <span class="draft-top-name"><strong>${champion?.name || s.champion}${favorite ? html` <${FavMark} size=${14} practice=${practice} />` : null}</strong><${Tag} kind="soft">${roleLabel(s.role)}<//>
        <${OwnPickRecord} match=${ownMatch} champion=${s.champion} data=${data} />
        ${practice || offMeta || avoid ? html`<span class="draft-tag-row"><${FavTags} practice=${practice} offMeta=${offMeta} />${avoid ? html`<${AvoidTag} />` : null}</span>` : null}</span>
    </span>
    <span class="draft-top-value">${percent(s.winRate)}<small class=${toneOf(s.delta * 100)}>${signed(s.delta * 100)}</small></span>
    <span class="draft-top-parts">
      ${parts.map((p) => html`<span key=${p.field} data-tip=${p.field === 'masteryRating' ? masteryTip(s.mastery) : p.question}>${p.single} <b class=${toneOf(impact(s[p.field] || 0))}>${partText(s[p.field])}</b></span>`)}
    </span>
    ${details.length ? html`<span class="draft-top-details">
      ${details.map((d) => {
        const other = data.championByKey.get(d.champion);
        const otherFavorite = favorites.has(d.champion);
        return html`<span key=${`${d.kind}-${d.champion}`} class=${`draft-chip ${otherFavorite ? 'favorite' : ''}`}
          data-tip=${`${d.kind === 'duo' ? 'Mit' : 'Gegen'} ${other?.name}${otherFavorite ? ' (Favorit)' : ''}: ${d.winRate === null ? 'keine Spiele' : `${percent(d.winRate)} in ${count(d.games)} Spielen`}`}>
          ${other ? html`<${Img} src=${other.icon} size=${20} />` : null}<b class=${toneOf(impact(d.rating))}>${impactText(d.rating)}</b>
        </span>`;
      })}
    </span>` : null}
  </button>`;
}
