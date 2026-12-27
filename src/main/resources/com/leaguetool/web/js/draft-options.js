// Draft-Tab: Draft-Optionen mit Favoriten und Marvins-Liste samt den Markierungen am Champion.
import { html, useState } from '/vendor/htm-preact.js';
import { ROLES, roleLabel, useAdvancedTips, useStore } from './core.js';
import { AUTO_MIN_GAMES, MIN_GAMES, MIN_PICK_RATES, autoLabel } from './draft-base.js';
import { Button, FavoriteMark, Icon, Img, MenuButton, Select, Switch, confirmDialog } from './ui.js';
import { clearAvoid, setFavoriteOffMeta, setFavoritePractice, setFavoriteRoles, toggleAvoid, toggleFavorite, useAvoid, useFavoriteInfo, useFavorites } from './favorites.js';

/**
 * Schalter des Menüs abseits des Standards, je mit Text und Rücksetzung. Das Menü zählt sie, die Tags in der
 * Bereichszeile zeigen sie über der Liste, auf die sie wirken: So bleibt nichts unbemerkt eingeschaltet.
 * Pickrate bzw. Mindestspiele fehlen hier, sie stehen ohnehin sichtbar neben dem Menü (`QuickFilter`).
 */
function changedOptions(view, ownMastery) {
  const changed = [];
  if (view.ignoreChampionWinRates) {
    changed.push({ key: 'synergy', label: 'Nur Synergien und Matchups', reset: { ignoreChampionWinRates: false } });
  }
  if (view.similarChampions === false) {
    changed.push({ key: 'similar', label: 'Ohne ähnliche Champions', reset: { similarChampions: true } });
  }
  if (view.rarePicks) {
    changed.push({ key: 'rare', label: 'Seltene Picks', reset: { rarePicks: false } });
  }
  if (view.favoritesOnly) {
    changed.push({ key: 'favorites', label: 'Nur Favoriten', reset: { favoritesOnly: false } });
  }
  if (view.ownAnyRole) {
    changed.push({ key: 'ownAnyRole', label: 'Bilanz rollenunabhängig', reset: { ownAnyRole: false } });
  }
  // Ohne eigenes Konto mit Mastery Points wirkt der Schalter nicht und fehlt auch im Menü.
  if (view.mastery && ownMastery) {
    changed.push({ key: 'mastery', label: 'Mastery', reset: { mastery: false } });
  }
  return changed;
}

/**
 * Mindest-Pickrate (bzw. mit „Seltene Picks zeigen“ die Mindestspiele) direkt neben „Draft-Optionen“: Der Filter wird
 * während eines Drafts am häufigsten nachgestellt und soll ohne Aufklappen erreichbar sein.
 */
export function QuickFilter({ view, setView, result }) {
  const advancedTips = useAdvancedTips();
  // Eigener Pfeil statt des Browser-Pfeils: schmaler und an fester Stelle, der Fokus umrahmt den ganzen Kasten.
  const caret = html`<span class="draft-quick-caret" aria-hidden="true"><${Icon} name="chevron" size=${14} /></span>`;
  return view.rarePicks ? html`<label class="draft-quick-filter" data-tip=${advancedTips ? 'Mindestspiele eines Vorschlags auf seiner Rolle in den letzten 30 Tagen. Auto richtet sich nach der Spielmenge des Rang-Bereichs; in Emerald+ entspricht das etwa dem Standard von DraftGap.' : undefined}>
      <span class="draft-quick-label">Games</span>
      <${Select} label="Mindestspiele" value=${view.minGames} onChange=${(minGames) => setView({ minGames })}
        options=${[{ value: AUTO_MIN_GAMES, label: autoLabel(result, true) }, ...MIN_GAMES]} />
      ${caret}
    </label>`
    : html`<label class="draft-quick-filter" data-tip=${advancedTips ? 'Mindest-Pickrate eines Vorschlags auf seiner Rolle in den letzten 30 Tagen, in jedem Rang-Bereich gleich streng. Höher heißt weniger exotische Picks.' : undefined}>
      <span class="draft-quick-label">Pickrate</span>
      <${Select} label="Mindest-Pickrate" value=${view.minPickRate || AUTO_MIN_GAMES} onChange=${(minPickRate) => setView({ minPickRate })}
        options=${[{ value: AUTO_MIN_GAMES, label: autoLabel(result, false) }, ...MIN_PICK_RATES]} />
      ${caret}
    </label>`;
}

/**
 * Markierungen je Champion im Draft: Favorit samt „Üben“ und „Off-Meta“ (die es nur an Favoriten gibt) und die
 * Marvins-Liste (`markAvoid`: nur, wo du selbst wählst). `cls` sind die CSS-Klassen dazu.
 */
export function useDraftMarks(markAvoid) {
  const favorites = useFavorites();
  const info = useFavoriteInfo();
  const avoidList = useAvoid();
  return (key) => {
    const favorite = favorites.has(key);
    const practice = favorite && Boolean(info[key]?.practice);
    const offMeta = favorite && Boolean(info[key]?.offMeta);
    const avoid = markAvoid && avoidList.has(key);
    const cls = [favorite && 'favorite', practice && 'practice', offMeta && 'offmeta', avoid && 'avoid'].filter(Boolean).join(' ');
    return { favorite, practice, offMeta, avoid, cls };
  };
}

/** Schilder „Üben“ (gold) und „Off-Meta“ (violett) am Namen eines Favoriten. */
export function FavTags({ practice = false, offMeta = false }) {
  return html`${practice ? html`<span class="draft-fav-tag practice">Üben</span>` : null}${offMeta ? html`<span class="draft-fav-tag offmeta">Off-Meta</span>` : null}`;
}

/** Stern für Favoriten; zum Üben hohl statt gefüllt. */
export function FavMark({ practice = false, size = 14, tip }) {
  return practice
    ? html`<${FavoriteMark} size=${size} tip=${tip === '' ? '' : 'Favorit zum Üben'} cls="practice" />`
    : html`<${FavoriteMark} size=${size} tip=${tip} />`;
}

/** Kurzform der Rollen für das Icon in der Favoritenliste. */
const ROLE_LETTER = { TOP: 'T', JUNGLE: 'J', MIDDLE: 'M', BOTTOM: 'A', UTILITY: 'S' };

/**
 * Favoriten in den Draft-Optionen: alle als Icons, „+“ fügt hinzu (Auswahl bleibt offen). Ein Klick aufs Icon öffnet
 * darunter Rollen (Mehrfachwahl; ohne Rolle gilt jede), „Üben“ und „Off-Meta“. Mit Rollen zeigt der Draft den
 * Favoriten fürs eigene Team nur auf diesen Rollen. Wirkt sofort, nur lokal.
 */
function FavoriteList({ data, setView }) {
  const favorites = useStore((s) => s.favorites);
  const info = useFavoriteInfo();
  const [editing, setEditing] = useState(null);
  const practiceCount = favorites.filter((key) => info[key]?.practice).length;
  const offMetaCount = favorites.filter((key) => info[key]?.offMeta).length;
  const counts = [practiceCount ? `${practiceCount} zum Üben` : '', offMetaCount ? `${offMetaCount} Off-Meta` : ''].filter(Boolean).join(', ');
  const current = editing !== null && favorites.includes(editing) ? data.championByKey.get(editing) : null;
  const roles = current ? info[editing]?.roles || [] : [];
  const toggleRole = (role) => setFavoriteRoles(editing, roles.includes(role) ? roles.filter((r) => r !== role) : [...roles, role]);
  return html`<div class="draft-avoid draft-favs">
    <span class="menu-row-text"><span>Favoriten (${favorites.length}${counts ? `, davon ${counts}` : ''})</span>
      <small class="muted">Klick aufs Icon: Rollen, Üben, Off-Meta</small></span>
    <div class="draft-avoid-list">
      ${favorites.map((key) => {
        const champion = data.championByKey.get(key);
        if (!champion) {
          return null;
        }
        const own = info[key] || {};
        const letters = (own.roles || []).map((r) => ROLE_LETTER[r]).join('');
        return html`<button type="button" key=${key} aria-pressed=${editing === key}
          class=${`draft-avoid-item draft-fav-item ${own.practice ? 'practice' : ''} ${own.offMeta ? 'offmeta' : ''} ${editing === key ? 'active' : ''}`}
          aria-label=${`${champion.name}${own.practice ? ', zum Üben' : ''}${own.offMeta ? ', Off-Meta' : ''}${letters ? `, Rollen: ${own.roles.map(roleLabel).join(', ')}` : ''}: bearbeiten`}
          onClick=${() => setEditing(editing === key ? null : key)}>
          <${Img} src=${champion.icon} size=${30} />${letters ? html`<span class="draft-fav-roles">${letters}</span>` : null}
        </button>`;
      })}
      <button type="button" class="draft-avoid-item add" aria-label="Champion zu den Favoriten hinzufügen" onClick=${() => setView({ favoritePicker: true })}>
        <${Icon} name="plus" size=${15} />
      </button>
    </div>
    ${current ? html`<div class="draft-fav-editor">
      <strong>${current.name}</strong>
      <div class="draft-fav-role-pick" role="group" aria-label=${`Rollen von ${current.name}`}>
        ${ROLES.map((r) => html`<button type="button" key=${r.value} class=${`chip ${roles.includes(r.value) ? 'active' : ''}`}
          aria-pressed=${roles.includes(r.value)} onClick=${() => toggleRole(r.value)}>${r.label}</button>`)}
      </div>
      <small class="muted">${roles.length ? 'Vorschläge fürs eigene Team nur auf diesen Rollen' : 'Keine Rolle gewählt: Vorschlag auf jeder Rolle'}</small>
      <div class="draft-fav-editor-foot">
        <div class="draft-fav-flags">
          <${Switch} checked=${Boolean(info[editing]?.practice)} onChange=${(practice) => setFavoritePractice(editing, practice)}>Üben<//>
          <${Switch} checked=${Boolean(info[editing]?.offMeta)} onChange=${(offMeta) => setFavoriteOffMeta(editing, offMeta)}>Off-Meta<//>
        </div>
        <${Button} kind="ghost" icon="trash" onClick=${() => { toggleFavorite(editing); setEditing(null); }}>Entfernen<//>
      </div>
    </div>` : null}
  </div>`;
}

/** Rotes Kennzeichen der Marvins-Liste: Champion solltest du besser nicht spielen. */
export function AvoidTag() {
  return html`<span class="draft-avoid-tag"><${Icon} name="x" size=${10} />Besser nicht spielen</span>`;
}

/**
 * Marvins-Liste in den Draft-Optionen: Champions, die man besser nicht spielt. Anzeigen, per „+“ (Auswahl wie beim Pick)
 * hinzufügen, per Klick aufs Icon entfernen. Wirkt sofort und nur lokal, wie die Favoriten.
 */
function AvoidList({ data, setView }) {
  const avoid = useStore((s) => s.avoid);
  const clear = async () => {
    if (await confirmDialog({ title: `Alle ${avoid.length} Champions von der Marvins-Liste entfernen?`, confirmLabel: 'Entfernen', danger: true,
      message: 'Im Draft wird danach kein Champion mehr als „Besser nicht spielen“ markiert.' })) {
      clearAvoid();
    }
  };
  return html`<div class="draft-avoid">
    <span class="menu-row-text"><span>Besser nicht spielen (Marvins-Liste)</span>
      <small class="muted">Im Draft rot markiert: dein Team, Picks, Vorschläge</small></span>
    <div class="draft-avoid-list">
      ${avoid.map((key) => {
        const champion = data.championByKey.get(key);
        return champion ? html`<button type="button" key=${key} class="draft-avoid-item" aria-label=${`${champion.name} von der Marvins-Liste entfernen`}
          onClick=${() => toggleAvoid(key)}>
          <${Img} src=${champion.icon} size=${30} /><span class="draft-avoid-remove"><${Icon} name="x" size=${14} /></span>
        </button>` : null;
      })}
      <button type="button" class="draft-avoid-item add" aria-label="Champion zur Marvins-Liste hinzufügen" onClick=${() => setView({ avoidPicker: true })}>
        <${Icon} name="plus" size=${15} />
      </button>
    </div>
    ${avoid.length ? html`<${Button} kind="ghost" icon="trash" onClick=${clear}>Marvins-Liste leeren<//>` : null}
  </div>`;
}

/**
 * Menü „Draft-Optionen“ an der Stelle der früheren Quellenangabe: Schalter für die Vorschläge, Favoriten (mit Rollen
 * und Üben) und Marvins-Liste. Gilt nur im Draft-Tab, Zeitraum und Rang bleiben in der Kopfleiste.
 */
export function DraftOptions({ view, setView, sourceLabel, data, ownMastery = null }) {
  const advancedTips = useAdvancedTips();
  const changed = changedOptions(view, ownMastery);
  const resetAll = () => setView(Object.assign({}, ...changed.map((c) => c.reset)));
  // Kurz „Optionen“: Mit der Pickrate davor passt die Zeile so neben „Draft leeren“; die Überschrift im Menü bleibt lang.
  // Auswahl für Favoriten oder Marvins-Liste liegt außerhalb des Menüs: Es bleibt offen, bis sie geschlossen ist.
  return html`<${MenuButton} cls="draft-options-menu" icon="sliders" label="Optionen" badge=${changed.length} title="Draft-Optionen"
    keepOpen=${Boolean(view.favoritePicker || view.avoidPicker)}
    tip=${advancedTips ? `Filter und Bewertung der Vorschläge. Daten: ${sourceLabel}` : undefined}>
    <div class="menu-row">
      <${Switch} checked=${view.ignoreChampionWinRates} onChange=${(ignoreChampionWinRates) => setView({ ignoreChampionWinRates })}
        tip=${advancedTips ? 'Bewertet nur Synergien und Matchups, nicht die allgemeine Stärke der Champions' : undefined}>
        <span class="menu-row-text"><span>Nur Synergien und Matchups</span><small class="muted">Ohne die allgemeine Stärke der Champions</small></span>
      <//>
    </div>
    <div class="menu-row">
      <${Switch} checked=${view.similarChampions !== false} onChange=${(similarChampions) => setView({ similarChampions })}
        tip=${advancedTips ? 'Hat ein Duo oder Matchup wenige Spiele, zählt zusätzlich, wie ähnliche Champions darin abschneiden. Champions, deren eigene Seite sie überschätzt, werden berichtigt. An getrennten Ranked-Spielen sagt das Siege besser voraus. Aus: frühere Rechnung.' : undefined}>
        <span class="menu-row-text"><span>Ähnliche Champions einrechnen</span><small class="muted">Schätzt Paare mit wenigen Spielen, nur bei Emerald+</small></span>
      <//>
    </div>
    <div class="menu-row">
      <${Switch} checked=${Boolean(view.rarePicks)} onChange=${(rarePicks) => setView({ rarePicks })}
        tip=${advancedTips ? 'Bisheriges Verhalten: auch Off-Role-Picks wie Tahm Kench ADC, Filter nur nach Spielzahl. Sonst braucht ein Vorschlag mindestens 10 % der Spiele seines Champions auf dieser Rolle und die gewählte Pickrate.' : undefined}>
        <span class="menu-row-text"><span>Seltene Picks zeigen</span><small class="muted">Auch Off-Role-Picks, Filter nach Spielzahl</small></span>
      <//>
    </div>
    <div class="menu-row">
      <${Switch} checked=${Boolean(view.favoritesOnly)} onChange=${(favoritesOnly) => setView({ favoritesOnly })}
        tip=${advancedTips ? 'Beste Picks für dein Team zeigen nur Favoriten, auch die zum Üben, auf ihren Rollen. Die Champion-Auswahl bleibt vollständig.' : undefined}>
        <span class="menu-row-text"><span>Nur Favoriten</span><small class="muted">Vorschläge fürs eigene Team nur aus deinen Favoriten</small></span>
      <//>
    </div>
    <div class="menu-row">
      <${Switch} checked=${Boolean(view.ownAnyRole)} onChange=${(ownAnyRole) => setView({ ownAnyRole })}
        tip=${advancedTips ? 'Deine Bilanz steht an jedem Gegner und an Vorschlägen jeder Rolle, nicht nur gegen den Lane-Gegner auf deiner Rolle. Aus: wie bisher. Die Werte stammen aus deinen gespeicherten Spielen.' : undefined}>
        <span class="menu-row-text"><span>Bilanz rollenunabhängig</span><small class="muted">Deine Bilanz an jedem Gegner, nicht nur auf deiner Rolle</small></span>
      <//>
    </div>
    ${ownMastery ? html`<div class="menu-row">
      <${Switch} checked=${Boolean(view.mastery)} onChange=${(mastery) => setView({ mastery })}
        tip=${advancedTips ? 'Deine Mastery Points (alle eigenen Konten, Stand der letzten Abfrage im Summoner-Tab) ändern Siegchance und Reihenfolge: −1,3 Prozentpunkte ohne Punkte, 0 bei etwa 100.000, höchstens +0,8 ab gut 400.000. Gilt nur für deinen Pick und Vorschläge auf deiner Rolle.' : undefined}>
        <span class="menu-row-text"><span>Mastery einrechnen</span><small class="muted">Deine Übung zählt zur Siegchance, nur auf deiner Rolle</small>
          ${ownMastery.missing.length ? html`<small class="muted">Ohne ${ownMastery.missing.join(', ')}: erst im Summoner-Tab abfragen</small>` : null}</span>
      <//>
    </div>` : null}
    <${FavoriteList} data=${data} setView=${setView} />
    <${AvoidList} data=${data} setView=${setView} />
    <div class="menu-foot">
      <span class="muted small" data-tip=${advancedTips ? 'Zeitraum und Rang-Bereich stellst du oben in der Kopfleiste ein' : undefined}>${sourceLabel}</span>
      ${changed.length ? html`<${Button} kind="ghost" icon="undo" onClick=${resetAll}>Standard<//>` : null}
    </div>
  <//>`;
}

/** Tags der geänderten Draft-Optionen rechts in der Bereichszeile; ✕ setzt die jeweilige Option zurück. */
export function ActiveOptions({ view, setView, ownMastery = null }) {
  const changed = changedOptions(view, ownMastery);
  if (!changed.length) {
    return null;
  }
  return html`<div class="draft-active-options" aria-label="Geänderte Draft-Optionen">
    ${changed.map((c) => html`<button type="button" key=${c.key} class="tag draft-option-tag" aria-label=${`${c.label} zurücksetzen`}
      data-tip=${`${c.label} zurücksetzen`} onClick=${() => setView(c.reset)}>
      <span>${c.label}</span><${Icon} name="x" size=${12} />
    </button>`)}
  </div>`;
}
