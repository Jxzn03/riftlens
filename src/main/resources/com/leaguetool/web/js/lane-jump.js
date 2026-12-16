// Lane-Verlauf: Sprung in die Draft-Analyse, sobald dein Matchup feststeht, und Vorladen der OP.GG-Einschätzungen.
import { useEffect } from '/vendor/htm-preact.js';
import { preload } from './core.js';
import { guideUrl } from './lane-sources.js';

const MIN_ROLE_SHARE = 0.8;

/**
 * Stehen dein Champion und dein Lane-Gegner fest (dessen Rolle mit mindestens 80 % Sicherheit)? `slots` kann noch zum
 * vorherigen Brett gehören, deshalb müssen beide auch in `view` stehen.
 */
function laneSettled(slots, ownRole, view) {
  const on = (team) => (slots?.[team] || []).find((s) => s.role === ownRole && view[team].some((v) => v && v.champion === s.champion));
  const enemy = ownRole ? on('enemy') : null;
  return Boolean(enemy && on('ally') && (!enemy.auto || (enemy.probabilities?.[ownRole] ?? 0) >= MIN_ROLE_SHARE));
}

/**
 * Holt die Einschätzungen von OP.GG, sobald die Rollen eines Duells feststehen: Ein neues Matchup dauert dort rund eine
 * Sekunde. Nacheinander und deine Lane zuerst; ändert sich das Brett, entfallen die noch offenen.
 */
function usePreloadedGuides(result, ownRole, view, enabled) {
  const urls = enabled && result?.lanes ? result.lanes.roles.filter((l) => laneSettled(result.slots, l.role, view))
    .sort((a, b) => (b.role === ownRole) - (a.role === ownRole)).map(guideUrl).join(' ') : '';
  useEffect(() => {
    let stopped = false;
    (async () => {
      for (const url of urls.split(' ').filter(Boolean)) {
        if (stopped) {
          return;
        }
        await preload(url);
      }
    })();
    return () => {
      stopped = true;
    };
  }, [urls]);
}

/**
 * Sprung schon geschehen, und in welcher Champion-Auswahl? Modulebene, damit ein Tab-Wechsel ihn nicht wiederholt. `done`
 * ist `null`, bis der Draft-Tab zum ersten Mal offen ist.
 */
const jump = { done: null, gameId: null };

/**
 * Meldet einmal je Draft über `onJump`, dass dein Matchup feststeht; ein späterer Gegnerwechsel ändert nur den Inhalt. Ein
 * leeres Brett oder eine neue Champion-Auswahl beginnt neu.
 *
 * @param archived geladener Draft oder Serienspiel: kein Sprung und kein Vorladen, dort lädt nur, was aufgeklappt ist
 */
export function useLaneJump({ result, loading, ownRole, view, gameId, archived, onJump }) {
  const boardEmpty = ![...view.ally, ...view.enemy].some(Boolean);
  const settled = !loading && laneSettled(result?.slots, ownRole, view);
  usePreloadedGuides(result, ownRole, view, !loading && !archived);
  useEffect(() => {
    if (jump.done === null) {
      jump.done = !boardEmpty; // ein vom letzten Mal wiederhergestelltes Brett springt nicht von selbst
    }
    if (boardEmpty || (gameId !== null && gameId !== jump.gameId)) {
      jump.done = false;
    }
    jump.gameId = gameId ?? jump.gameId;
    if (settled && !jump.done) {
      jump.done = true;
      if (view.tab === 'picks' && !archived) {
        onJump();
      }
    }
  }, [boardEmpty, gameId, settled]);
}
