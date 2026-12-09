// Eigener Champion-Pool (Favoriten) und Marvins-Liste.
import { useMemo } from '/vendor/htm-preact.js';
import { CHAMPION_ROLES, ROLES, cached, statsUrlOf, store, useStore } from './core.js';

// ------------------------------------------------------------------ Favoriten (eigener Champion-Pool)

/** Obergrenze gegen kaputte gespeicherte Stände; mehr Champions gibt es nicht. */
const MAX_FAVORITES = 400;

/** Favorisierte Champion-Keys als Set; ändert sich nur, wenn sich die Favoriten ändern. */
export function useFavorites() {
  const favorites = useStore((s) => s.favorites);
  return useMemo(() => new Set(favorites), [favorites]);
}

/**
 * Rolle, die der Champions-Tab gerade für den Champion zeigt: von Hand gewählt, sonst Rollenfilter, sonst die häufigste
 * Lane aus der schon geladenen Champions-Liste. Fragt nichts an; leer, wenn die Liste noch nicht da ist.
 */
export function shownRole(championKey) {
  const { views, filter, dataSource } = store.get();
  const chosen = views[CHAMPION_ROLES]?.[championKey] || filter.role;
  if (chosen) {
    return chosen;
  }
  const lane = cached(statsUrlOf('/api/stats/champions', '', dataSource))?.[championKey]?.lane;
  return ROLES.find((r) => r.label === lane)?.value || '';
}

/** @param role beim Hinzufügen mitgespeicherte feste Rolle; leer = ohne feste Rolle */
export function toggleFavorite(key, role = '') {
  const { favorites, favoriteInfo } = store.get();
  if (favorites.includes(key)) {
    // Rollen und „Üben“ gehören zum Favoriten und gehen mit ihm.
    const { [key]: removed, ...rest } = favoriteInfo;
    store.set({ favorites: favorites.filter((k) => k !== key), favoriteInfo: rest });
  } else {
    store.set({ favorites: [...favorites, key] });
    if (role) {
      setFavoriteRoles(key, [role]);
    }
  }
}

export function clearFavorites() {
  store.set({ favorites: [], favoriteInfo: {} });
}

/**
 * Rollen, „Üben“ und „Off-Meta“ je Favorit: Champion-Key → `{ roles, practice, offMeta }`. Ohne Rollen gilt der Favorit auf jeder Rolle;
 * mit Rollen zeigt der Draft ihn nur dort als Vorschlag fürs eigene Team.
 */
export function useFavoriteInfo() {
  return useStore((s) => s.favoriteInfo);
}

function updateFavoriteInfo(key, patch) {
  const info = store.get().favoriteInfo;
  const next = { roles: [], practice: false, offMeta: false, ...info[key], ...patch };
  const rest = { ...info };
  delete rest[key];
  store.set({ favoriteInfo: next.roles.length || next.practice || next.offMeta ? { ...rest, [key]: next } : rest });
}

/** Off-Meta: unkonventioneller Pick (z. B. Off-Role), im Draft eigens markiert. */
export function setFavoriteOffMeta(key, offMeta) {
  updateFavoriteInfo(key, { offMeta: Boolean(offMeta) });
}

export function setFavoriteRoles(key, roles) {
  updateFavoriteInfo(key, { roles: FAVORITE_ROLES.filter((r) => roles.includes(r)) });
}

export function setFavoritePractice(key, practice) {
  updateFavoriteInfo(key, { practice: Boolean(practice) });
}

const FAVORITE_ROLES = ROLES.map((r) => r.value);

export function sanitizeFavoriteInfo(value, favorites) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return {};
  }
  const keep = new Set(favorites);
  const result = {};
  Object.entries(value).forEach(([key, info]) => {
    if (!keep.has(Number(key)) || !info || typeof info !== 'object') {
      return;
    }
    const roles = Array.isArray(info.roles) ? FAVORITE_ROLES.filter((r) => info.roles.includes(r)) : [];
    const practice = info.practice === true;
    const offMeta = info.offMeta === true;
    if (roles.length || practice || offMeta) {
      result[key] = { roles, practice, offMeta };
    }
  });
  return result;
}

export function sanitizeFavorites(value) {
  return Array.isArray(value) ? [...new Set(value.filter((k) => Number.isInteger(k)))].slice(0, MAX_FAVORITES) : [];
}

// ------------------------------------------------------------------ Marvins-Liste (besser nicht spielen)

/** Champion-Keys der Marvins-Liste als Set; gepflegt in den Draft-Optionen, im Draft rot markiert. */
export function useAvoid() {
  const avoid = useStore((s) => s.avoid);
  return useMemo(() => new Set(avoid), [avoid]);
}

export function toggleAvoid(key) {
  const avoid = store.get().avoid;
  store.set({ avoid: avoid.includes(key) ? avoid.filter((k) => k !== key) : [...avoid, key] });
}

export function clearAvoid() {
  store.set({ avoid: [] });
}
