// Start der Oberfläche.
import { html, render } from '/vendor/htm-preact.js';
import { store, startRouter } from './core.js';
import { installExternalLinks, installTooltips } from './ui.js';
import { reportError, appStarted, showBootError } from './errors.js';
import { Root } from './shell.js';
import { loadData, loadUiState } from './startup.js';
import { setUpdate, loadUpdate, showNewReleaseNotes } from './update.js';

function connectEvents() {
  const events = new EventSource('/api/events');
  events.addEventListener('open', () => store.set({ connected: true }));
  events.addEventListener('error', () => store.set({ connected: false }));
  events.addEventListener('data-changed', (e) => {
    const { version } = JSON.parse(e.data);
    const { data } = store.get();
    if (!data || data.version < version) {
      loadData(version); // läuft schon ein Laden, folgt höchstens eins, falls es eine ältere Version liefert
    }
  });
  events.addEventListener('summoner-progress', (e) => store.set({ summonerProgress: JSON.parse(e.data) }));
  events.addEventListener('summoner-moments', () => store.set({ momentsVersion: store.get().momentsVersion + 1 }));
  // Riots Rate-Limit hält eine Anfrage spürbar auf: Ende merken, Statusleiste und Summoner-Tab zählen herunter.
  events.addEventListener('riot-wait', (e) => store.set({ riotWaitUntil: Math.max(store.get().riotWaitUntil || 0, JSON.parse(e.data).until) }));
  events.addEventListener('draft-progress', (e) => store.set({ draftProgress: JSON.parse(e.data) }));
  events.addEventListener('lcu', (e) => store.set({ lcu: JSON.parse(e.data) }));
  events.addEventListener('update', (e) => setUpdate(JSON.parse(e.data)));
}

function installShortcuts() {
  window.addEventListener('keydown', (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
      e.preventDefault();
      store.set({ palette: !store.get().palette });
    }
  });
}

async function start() {
  await loadUiState();
  document.documentElement.dataset.theme = store.get().theme;
  startRouter();
  installTooltips();
  installShortcuts();
  installExternalLinks();
  render(html`<${Root} />`, document.getElementById('app'));
  appStarted();
  connectEvents();
  loadData();
  loadUpdate();
  showNewReleaseNotes();
}

start().catch((error) => {
  reportError('error', error);
  showBootError();
});
