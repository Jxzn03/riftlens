// Battle-Simulator: Setups beider Seiten, ihre Prüfung beim Laden, gespeicherte Setups und die Anfrage an den Server.
import { useState, useEffect, useRef } from '/vendor/htm-preact.js';
import { api, store, useStore, go, toast, gamePatch, roleLabel, statsUrlOf, EMPTY_RUNE_PAGE, ROLES } from './core.js';
import { MAX_BUILD, bootsFirst, isBoots, maxLevel, runePageOf, runePageRunes, sanitizeRunePage, setupItems, withItem, withoutItem, withRole } from './build.js';

export const MAX_VARIANTS = 3;
export const MAX_SAVED = 30;
export const MAX_COMBO = 30;
/** Skillpunkte, Runen und Passiven enden bei 18; Toplaner erreichen Level 20. */
export const MAX_SKILL_LEVEL = 18;
export const SKILLS = ['Q', 'W', 'E', 'R'];
/** Drachen in der Reihenfolge, in der der Server sie erwartet. */
export const DRAKES = ['Infernal', 'Mountain', 'Ocean', 'Cloud', 'Hextech', 'Chemtech'];
export const SPELLS = [['ignite', 'Ignite'], ['barrier', 'Barrier'], ['heal', 'Heal']];
/** Freie Zuschläge zum Ausprobieren. */
export const EXTRAS = [['ad', 'AD'], ['ap', 'AP'], ['haste', 'Haste'], ['hp', 'HP'], ['armor', 'Armor'], ['mr', 'MR'],
  ['as', 'Attack Speed %'], ['crit', 'Crit %'], ['ms', 'MS']];

/**
 * Setup eines Champions: alles, was in die Rechnung geht. `champion` ist die Data-Dragon-ID, `ranks` null = Skillung
 * nach `skillPath` (ohne: Q vor W vor E).
 */
export const EMPTY_SETUP = Object.freeze({
  champion: null, role: '', level: 11, hpPct: 100, build: [], boots: null, runePage: EMPTY_RUNE_PAGE, passives: {}, champStacks: 0,
  ranks: null, skillPath: [], spells: [], drakes: {}, baron: 0, elder: 0, extra: {},
});

export const DUMMIES = [
  { label: 'Squishy', hp: 2000, bonusHp: 200, armor: 70, mr: 50 },
  { label: 'Bruiser', hp: 3200, bonusHp: 1200, armor: 130, mr: 90 },
  { label: 'Tank', hp: 4500, bonusHp: 2500, armor: 250, mr: 180 },
];
const { label: _, ...SQUISHY } = DUMMIES[0];

export const EMPTY_SIM = Object.freeze({
  variants: [EMPTY_SETUP], active: 0,
  enemy: { kind: 'dummy', dummy: { ...SQUISHY, hpPct: 100 }, setup: EMPTY_SETUP },
  fight: { mode: 'time', seconds: 8, combo: ['E', 'Q', 'A', 'W', 'A', 'R'], enemyFirst: false },
  saved: [],
});

export const simOf = (state) => state.sim || EMPTY_SIM;
export const useSim = () => useStore(simOf);
export const activeSetup = (sim) => sim.variants[sim.active];

export const setSim = (patch) => store.set({ sim: { ...simOf(store.get()), ...patch } });
export const setFight = (patch) => setSim({ fight: { ...simOf(store.get()).fight, ...patch } });
export const setEnemy = (patch) => setSim({ enemy: { ...simOf(store.get()).enemy, ...patch } });

/** Ändert das Setup einer Seite; `change` bekommt den aktuellen Stand und liefert die geänderten Felder. */
export function changeSetup(side, change) {
  const sim = simOf(store.get());
  if (side === 'enemy') {
    setEnemy({ setup: { ...sim.enemy.setup, ...change(sim.enemy.setup) } });
  } else {
    setSim({ variants: sim.variants.map((v, i) => (i === sim.active ? { ...v, ...change(v) } : v)) });
  }
}

/** Neuer Champion: Items und Runen bleiben, Rolle, Ränge und Passiven gehören zum alten. */
export const championPatch = (champion) => ({
  champion, role: '', passives: {}, champStacks: 0, ranks: null, skillPath: [], skillFor: '',
});

/**
 * Champion-Wahl in der Setup-Spalte. Beim Gegner lädt {@link useStandards} danach dessen übliche Runen und Items
 * (`autoRunes`, `autoItems`: true = laden, Rolle = dafür geladen, false = von Hand geändert).
 */
export const pickPatch = (side, champion) => ({
  ...championPatch(champion),
  ...(side === 'enemy' ? { runePage: EMPTY_RUNE_PAGE, autoRunes: true, build: [], boots: null, autoItems: true } : {}),
});

export function changeRole(side, role) {
  const { data } = store.get();
  let dropped = [];
  changeSetup(side, (setup) => {
    const next = withRole(data, setup, role);
    dropped = next.dropped;
    return next.setup;
  });
  if (dropped.length) {
    toast(`Entfernt, passt nicht zur Rolle: ${dropped.map((id) => data.itemById.get(id)?.name).join(', ')}`);
  }
}

/** Legt das Item in das Setup einer Seite, sofern es passt. */
export function addItem(side, id) {
  const { data } = store.get();
  changeSetup(side, (setup) => {
    const next = withItem(data, setup, id);
    if (next.role !== setup.role) {
      toast(`Rolle auf ${roleLabel(next.role)} gestellt`);
    }
    return next === setup ? {} : { ...next, autoItems: false };
  });
}

/** Verschiebt das Item von Platz {@code from} auf Platz {@code to} (hinter das Ende = ans Ende). */
export function moveItem(side, from, to) {
  changeSetup(side, (setup) => {
    const build = [...setup.build];
    if (from < 0 || from >= build.length) {
      return {};
    }
    const [id] = build.splice(from, 1);
    build.splice(Math.max(0, Math.min(to, build.length)), 0, id);
    return { build: bootsFirst(store.get().data, setup.role, build), autoItems: false };
  });
}

/** Entfernt das Item auf Platz {@code index} (oder {@code 'boots'}) von Hand. */
export const removeItem = (side, index) => changeSetup(side, (setup) => ({ ...withoutItem(setup, index), autoItems: false }));

/** Ohne Rolle (neuer Champion, alter Stand) gilt die übliche Position des Champions. */
export function useStandardRole(side, setup) {
  useEffect(() => {
    if (!setup.champion || setup.role) {
      return undefined;
    }
    let stale = false;
    api.get(`/api/champions/${setup.champion}/role`)
      .then(({ role }) => !stale && changeRole(side, role))
      .catch((error) => toast(error.message));
    return () => { stale = true; };
  }, [side, setup.champion, setup.role]);
}

/** Meistgespielter Eintrag einer Rangliste des Reports, sonst der erste. */
const usual = (ranking) => (ranking?.mostPlayed || ranking?.lines?.[0])?.key;

/** Meistgespielter Core-Build und Boots, nach den Regeln der Rolle eingesetzt. */
function usualItems(data, setup, report) {
  const ids = [...(usual(report.coreBuilds) || []), ...(usual(report.boots) || [])];
  const next = ids.reduce((s, id) => withItem(data, s, id), { ...setup, build: [], boots: null });
  return { build: next.build, boots: next.boots };
}

/**
 * Übliche Werte laut Champion-Seite der Rolle (Lolalytics, wie im Champions-Tab; Nutzerfreigabe 27.12.2026): für beide
 * Seiten die Skill-Reihenfolge, beim Gegner nach einer Champion-Wahl auch Runen und Items, solange sie nicht von Hand
 * geändert sind.
 */
export function useStandards(side, setup) {
  const stale = (auto) => side === 'enemy' && (auto === true || (Boolean(auto) && auto !== setup.role));
  const ready = Boolean(setup.champion && setup.role);
  const skills = ready && setup.skillFor !== setup.role;
  const runes = ready && stale(setup.autoRunes);
  const items = ready && stale(setup.autoItems);
  const wanted = skills || runes || items;
  useEffect(() => {
    if (!wanted) {
      return undefined;
    }
    const { data, dataSource } = store.get();
    const champion = data.championById.get(setup.champion);
    let outdated = false;
    // Kurz warten wie die Champions-Vorschau: Durchklicken löst keine Abrufe aus.
    const timer = setTimeout(() => api.get(statsUrlOf(`/api/stats/report/${champion.key}`, setup.role, dataSource))
      .then((report) => {
        if (outdated) {
          return;
        }
        changeSetup(side, (s) => {
          // Stand beim Eintreffen: Was inzwischen von Hand geändert wurde, bleibt.
          const page = s.autoRunes && usual(report.runePages);
          return {
            skillPath: report.skillPath || [], skillFor: s.role,
            ...(side === 'enemy' && s.autoRunes ? { autoRunes: s.role } : {}),
            ...(side === 'enemy' && page ? { runePage: runePageOf(page, data, s.runePage.stacks) } : {}),
            ...(side === 'enemy' && s.autoItems ? { ...usualItems(data, s, report), autoItems: s.role } : {}),
          };
        });
      })
      // Nicht als geladen merken: Beim nächsten Öffnen des Simulators wird es erneut versucht.
      .catch((error) => !outdated && toast(`Statistik nicht geladen: ${error.message}`)), 350);
    return () => { outdated = true; clearTimeout(timer); };
  }, [wanted, setup.champion, setup.role]);
}

/** Tauscht das eigene Setup mit dem des Gegners. */
export function swapSides() {
  const sim = simOf(store.get());
  setSim({
    variants: sim.variants.map((v, i) => (i === sim.active ? sim.enemy.setup : v)),
    enemy: { ...sim.enemy, setup: activeSetup(sim) },
  });
}

/** Übernimmt Champion, Rolle, Runenseite oder Skillung aus einer anderen Ansicht und öffnet den Simulator. */
export function sendToSimulator(side, { champion, role, runes, skillPath }) {
  const { data } = store.get();
  changeSetup(side, (setup) => ({
    ...(champion && champion.id !== setup.champion ? pickPatch(side, champion.id) : {}),
    ...(runes ? { runePage: runePageOf(runes, data, setup.runePage.stacks), autoRunes: false } : {}),
    ...(skillPath && skillPath.length ? { skillPath, ranks: null } : {}),
  }));
  if (side === 'enemy') {
    setEnemy({ kind: 'champion' });
  }
  if (role) {
    changeRole(side, role);
  }
  go('simulator');
}

// ------------------------------------------------------------------ Skillpunkte

/** R ab Level 1 geschenkt, weitere Ränge kosten auf 6, 11 und 16 einen Punkt. */
const FREE_FIRST_ULT = ['Elise', 'Karma', 'Nidalee'];

/** Höchster Rang je Fähigkeit auf diesem Level. */
export function rankLimits(championId, championLevel) {
  const level = Math.min(MAX_SKILL_LEVEL, championLevel);
  const six = championId === 'Jayce' || championId === 'Udyr';
  const basic = Math.min(six ? 6 : 5, Math.ceil(level / 2));
  const ult = level >= 16 ? 3 : level >= 11 ? 2 : level >= 6 ? 1 : 0;
  const free = FREE_FIRST_ULT.includes(championId) ? 1 : 0;
  const R = championId === 'Jayce' ? 1 : championId === 'Udyr' ? basic : ult + free;
  return { Q: basic, W: basic, E: basic, R };
}

/** Skillpunkte, die ein R-Rang kostet. */
const ultCost = (championId, rank) => (championId === 'Jayce' ? 0 : rank - (FREE_FIRST_ULT.includes(championId) ? 1 : 0));

/** Gewünschte Ränge auf das Mögliche gekürzt, Punkte zuerst an R, dann Q, W, E; wie `SkillRanks.limit` im Server. */
export function clampRanks(championId, championLevel, wanted) {
  const level = Math.min(MAX_SKILL_LEVEL, championLevel);
  const max = rankLimits(championId, level);
  const min = championId === 'Jayce' || FREE_FIRST_ULT.includes(championId) ? 1 : 0;
  const ranks = { R: championId === 'Jayce' ? 1 : Math.max(min, Math.min(max.R, wanted.R || 0)) };
  let points = level - ultCost(championId, ranks.R);
  for (const slot of ['Q', 'W', 'E']) {
    ranks[slot] = Math.max(0, Math.min(wanted[slot] || 0, max[slot], points));
    points -= ranks[slot];
  }
  return { ...ranks, free: points };
}

/**
 * So viele Drachen einer Art sind noch möglich: vier insgesamt aus höchstens drei Arten, nur die Art des Rifts
 * mehrfach. Wie `Objectives.of` im Server.
 */
export function drakeLimit(drakes, drake, wanted) {
  const others = DRAKES.filter((d) => d !== drake).map((d) => drakes[d] || 0);
  if (others.filter(Boolean).length >= 3) return 0;
  const free = 4 - others.reduce((a, b) => a + b, 0);
  return Math.max(0, Math.min(wanted, free, others.some((n) => n > 1) ? 1 : 4));
}

// ------------------------------------------------------------------ Gespeicherte Setups

export function saveSetup(name, side) {
  const { data } = store.get();
  const sim = simOf(store.get());
  const entry = { name, patch: gamePatch(data.patch), setup: side === 'me' ? activeSetup(sim) : sim.enemy.setup };
  // Gleicher Name überschreibt; ist die Liste voll, fällt der älteste Eintrag weg.
  setSim({ saved: [entry, ...sim.saved.filter((s) => s.name !== name)].slice(0, MAX_SAVED) });
}

export const deleteSaved = (name) => setSim({ saved: simOf(store.get()).saved.filter((s) => s.name !== name) });

// ------------------------------------------------------------------ Laden und Prüfen

const between = (value, min, max, fallback) => (Number.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback);
const record = (value) => (value && typeof value === 'object' && !Array.isArray(value) ? value : {});
const list = (value) => (Array.isArray(value) ? value : []);
const numbers = (value) => Object.fromEntries(Object.entries(record(value)).filter(([, v]) => Number.isFinite(v) && v > 0));

/** Bringt ein gespeichertes Setup in Form; unbekannte Champions, Items und Runen (nach einem Patch) fallen weg. */
const autoMark = (value) => (value === true || ROLES.some((r) => r.value === value) ? value : false);

function sanitizeSetup(raw, data) {
  const s = record(raw);
  const champion = data.championById.has(s.champion) ? s.champion : null;
  const item = (id) => data.itemById.has(id);
  const role = ROLES.some((r) => r.value === s.role) ? s.role : '';
  const setup = {
    champion, role, level: Math.round(between(s.level, 1, maxLevel(role), 11)), hpPct: between(s.hpPct, 1, 100, 100),
    build: list(s.build).filter(item).slice(0, MAX_BUILD), boots: item(s.boots) && isBoots(data.itemById.get(s.boots)) ? s.boots : null,
    runePage: sanitizeRunePage(s.runePage, data), passives: champion ? numbers(s.passives) : {},
    champStacks: champion ? between(s.champStacks, 0, 100_000, 0) : 0,
    ranks: champion && s.ranks && typeof s.ranks === 'object' ? Object.fromEntries(SKILLS.map((k) => [k, between(s.ranks[k], 0, 6, 0)])) : null,
    skillPath: list(s.skillPath).filter((k) => SKILLS.includes(k)).slice(0, 18),
    spells: list(s.spells).filter((id) => SPELLS.some(([key]) => key === id)).slice(0, 2),
    drakes: DRAKES.reduce((kept, d) => ({ ...kept, [d]: drakeLimit(kept, d, between(record(s.drakes)[d], 0, 4, 0)) }), {}),
    baron: between(s.baron, 0, 40, 0), elder: between(s.elder, 0, 60, 0),
    extra: Object.fromEntries(Object.entries(numbers(s.extra)).filter(([k]) => EXTRAS.some(([key]) => key === k))),
    autoRunes: autoMark(s.autoRunes), autoItems: autoMark(s.autoItems),
    skillFor: champion && ROLES.some((r) => r.value === s.skillFor) ? s.skillFor : '',
  };
  return withRole(data, setup, role).setup;
}

export function sanitizeSim(raw, data) {
  const sim = record(raw);
  const enemy = record(sim.enemy);
  const dummy = record(enemy.dummy);
  const fight = record(sim.fight);
  const variants = list(sim.variants).slice(0, MAX_VARIANTS).map((v) => sanitizeSetup(v, data));
  const base = EMPTY_SIM.enemy.dummy;
  return {
    variants: variants.length ? variants : [EMPTY_SETUP],
    active: Math.round(between(sim.active, 0, Math.max(0, variants.length - 1), 0)),
    enemy: {
      kind: enemy.kind === 'champion' ? 'champion' : 'dummy', setup: sanitizeSetup(enemy.setup, data),
      dummy: {
        hp: between(dummy.hp, 100, 10_000, base.hp), bonusHp: between(dummy.bonusHp, 0, 10_000, base.bonusHp),
        armor: between(dummy.armor, 0, 1000, base.armor), mr: between(dummy.mr, 0, 1000, base.mr), hpPct: between(dummy.hpPct, 1, 100, 100),
      },
    },
    fight: {
      mode: ['combo', 'time', 'duel'].includes(fight.mode) ? fight.mode : 'time', seconds: between(fight.seconds, 1, 60, 8),
      combo: Array.isArray(fight.combo) ? fight.combo.filter((k) => k === 'A' || SKILLS.includes(k)).slice(0, MAX_COMBO) : EMPTY_SIM.fight.combo,
      enemyFirst: fight.enemyFirst === true,
    },
    saved: list(sim.saved).filter((s) => s && typeof s.name === 'string').slice(0, MAX_SAVED)
      .map((s) => ({ name: s.name.slice(0, 60), patch: String(s.patch || ''), setup: sanitizeSetup(s.setup, data) })),
  };
}

const MODE_ROLES = { adc: 'BOTTOM', mid: 'MIDDLE', support: 'UTILITY', jungle: 'JUNGLE' };

/** Einmalige Übernahme aus Ständen vor dem Simulator: Build, Runenseite, Regler und Ziel (alte Felder bleiben liegen). */
export function migrateSim(old, data) {
  const state = record(old);
  const prefs = record(state.prefs);
  const champion = data.champions.find((c) => String(c.key) === state.buildChampion);
  const buffs = record(prefs.buffs);
  const target = record(prefs.target);
  const own = champion ? record(record(prefs.skillRanks)[champion.id]) : {};
  const mode = state.buildMode || (state.buildAdc === true ? 'adc' : '');
  return {
    variants: [{
      champion: champion ? champion.id : null, role: MODE_ROLES[mode] || state.buildRole, level: prefs.previewLevel,
      build: state.build, boots: state.buildBoots, runePage: state.runePage,
      passives: champion ? record(prefs.passives)[champion.id] : {}, ranks: own.on ? own : null, spells: buffs.spells,
      drakes: buffs.drakes, baron: buffs.baron ? buffs.baronMinute || 25 : 0, elder: buffs.elder ? buffs.elderMinute || 35 : 0,
    }],
    enemy: target.on ? { kind: 'dummy', dummy: { hp: target.maxHp, bonusHp: target.bonusHp, armor: target.armor, mr: target.mr, hpPct: target.hpPct } } : {},
    fight: prefs.fightSeconds ? { mode: 'time', seconds: prefs.fightSeconds } : {},
  };
}

// ------------------------------------------------------------------ Anfrage

/** Setup als Teil der Anfrage; Stapel nur zu Runen und Items, die gerade gewählt sind. */
export function setupBody(setup) {
  const items = setupItems(setup);
  const runes = runePageRunes(setup.runePage);
  const shards = setup.runePage.shards.filter((id) => id !== null);
  // Weitere Regler eines Items liegen bei Item-ID + 1 000 000 je Regler.
  const active = new Set([...runes, ...items]);
  const stacks = Object.fromEntries(Object.entries(setup.runePage.stacks).filter(([key]) => active.has(Number(key) % 1000000)));
  return {
    champion: setup.champion, role: setup.role, level: setup.level, hpPct: setup.hpPct, items, runes, shards: shards.length === 3 ? shards : [], stacks,
    passives: setup.passives, champStacks: setup.champStacks, ranks: setup.ranks ? SKILLS.map((k) => setup.ranks[k] || 0) : [],
    skills: setup.skillPath.join(''), spells: setup.spells,
    drakes: DRAKES.some((d) => setup.drakes[d]) ? DRAKES.map((d) => setup.drakes[d] || 0) : [], baron: setup.baron, elder: setup.elder,
    extra: setup.extra,
  };
}

/** Anfrage für eine eigene Variante; {@code null}, solange auf einer Seite der Champion fehlt. */
export function battleBody(sim, variant) {
  const { kind, dummy, setup } = sim.enemy;
  if (!variant.champion || (kind === 'champion' && !setup.champion)) {
    return null;
  }
  const { hpPct, ...values } = dummy;
  return { me: setupBody(variant), enemy: kind === 'champion' ? setupBody(setup) : { dummy: values, hpPct }, fight: sim.fight };
}

/** Wartezeit nach einer Änderung: Beim Ziehen eines Reglers zählt nur der letzte Stand. */
const SETTLE = 120;

/**
 * Rechnet mehrere Anfragen und hält das vorige Ergebnis, bis das neue da ist. Überholte Anfragen werden abgebrochen.
 *
 * @param bodies Anfragen; {@code null} = nichts zu rechnen
 * @returns {{ results: Array, error: Error | null, loading: boolean }} Ergebnisse in der Reihenfolge der Anfragen
 */
export function useBattles(path, bodies) {
  const version = useStore((s) => s.data?.version ?? 0);
  const key = JSON.stringify(bodies);
  const [state, setState] = useState({ results: [], error: null, key: null });
  const first = useRef(true);
  useEffect(() => {
    const controller = new AbortController();
    const run = async () => {
      try {
        const results = await Promise.all(bodies.map((body) => (body ? api.post(path, body, controller.signal) : null)));
        if (!controller.signal.aborted) {
          setState({ results, error: null, key });
        }
      } catch (error) {
        if (!controller.signal.aborted) {
          setState({ results: [], error, key });
        }
      }
    };
    const timer = setTimeout(run, first.current ? 0 : SETTLE);
    first.current = false;
    return () => {
      clearTimeout(timer);
      controller.abort();
    };
  }, [path, key, version]);
  return { results: state.results, error: state.error, loading: state.key !== key };
}
