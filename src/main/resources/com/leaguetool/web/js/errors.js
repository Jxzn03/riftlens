// Unbehandelte Fehler gehen an das lokale Protokoll (`POST /api/client-errors`, das Backend filtert private Daten).
// Bewusst ohne Importe: läuft als eigenes Skript vor `main.js` und auch dann, wenn ein anderes Modul nicht lädt.

const MAX_REPORTS = 20; // je Sitzung
const REPEAT_MS = 60_000;
const MAX_STACK = 5000;
const MAX_MESSAGE = 1000;

let sent = 0;
const lastSent = new Map(); // Fehlerkennung → Zeitpunkt
let started = false;

const currentView = () => location.hash.replace(/^#\/?/, '').split('/')[0] || 'champions';

/** Meldet einen Fehler (kind: 'render' | 'error' | 'promise'). Schlägt das selbst fehl, passiert nichts. */
export function reportError(kind, error, view = currentView()) {
  try {
    const name = String(error?.name || 'Error');
    const message = String(error?.message ?? error ?? '').slice(0, MAX_MESSAGE);
    const stack = String(error?.stack || '').slice(0, MAX_STACK);
    const key = `${name}|${stack ? stack.split('\n', 3).join('\n') : message}`;
    const now = Date.now();
    if (sent >= MAX_REPORTS || now - (lastSent.get(key) ?? -REPEAT_MS) < REPEAT_MS) {
      return;
    }
    sent += 1;
    lastSent.set(key, now);
    fetch('/api/client-errors', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, keepalive: true,
      body: JSON.stringify({ kind, view, name, message, stack }),
    }).catch(() => {});
  } catch {
    // Das Melden darf nie selbst zum Fehler werden.
  }
}

/** `main.js` ruft dies nach dem ersten Rendern auf; ab dann gibt es keinen Startfehler mehr. */
export function appStarted() {
  started = true;
}

/** Start gescheitert: statt „Lade Spieldaten …“ einen Hinweis zeigen (ohne Preact, das selbst fehlen kann). */
export function showBootError() {
  const app = document.getElementById('app');
  if (started || !app || app.querySelector('.boot-error')) {
    return;
  }
  const element = (tag, text, cls = '') => Object.assign(document.createElement(tag), { textContent: text, className: cls });
  const box = element('div', '', 'boot boot-error');
  box.setAttribute('role', 'alert');
  const retry = element('button', 'Erneut versuchen', 'btn primary');
  retry.type = 'button';
  retry.addEventListener('click', () => location.reload());
  box.append(element('h2', 'RiftLens konnte nicht geladen werden'),
    element('p', 'Der Fehler steht im Protokoll (Ordner „logs“ im Nutzerordner .leaguetool).'), retry);
  app.replaceChildren(box);
}

/**
 * Kein Fehler der Oberfläche: abgebrochene Anfragen, API-Antworten (`status`, protokolliert schon das Backend) und
 * „Failed to fetch“ (das Programm ist dann beendet).
 */
const expected = (error, message) => error?.name === 'AbortError' || error?.status !== undefined
  || String(error?.message ?? message ?? '').endsWith('Failed to fetch');

/** Für `catch`-Zweige, die auch Antworten verarbeiten: meldet nur Programmfehler, keine API- oder Netzfehler. */
export function reportUnexpected(error) {
  if (!expected(error)) {
    reportError('error', error);
  }
}

// In der Capture-Phase, weil Ladefehler von Elementen nicht bis zum Fenster aufsteigen.
window.addEventListener('error', (event) => {
  if (event.target !== window) {
    // Von den Elementen zählen nur Skripte (ein Modul fehlt), Bilder und Stile nicht.
    if (event.target?.tagName === 'SCRIPT') {
      reportError('error', { name: 'Error', message: 'Modul konnte nicht geladen werden' });
      showBootError();
    }
    return;
  }
  if (event.message?.includes('ResizeObserver loop') || expected(event.error, event.message)) {
    return;
  }
  reportError('error', event.error
    ?? { name: 'Error', message: event.message, stack: `at ${event.filename}:${event.lineno}:${event.colno}` });
  showBootError();
}, true);

window.addEventListener('unhandledrejection', ({ reason }) => {
  if (expected(reason)) {
    return;
  }
  // Ohne Fehlerobjekt nur die Tatsache melden: Der Wert könnte private Daten enthalten.
  reportError('promise', reason instanceof Error ? reason : { name: 'Error', message: 'Promise ohne Fehlerobjekt abgelehnt' });
});
