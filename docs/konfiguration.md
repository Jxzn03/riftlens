# RiftLens – Konfiguration, Sicherheit, Architektur und Grenzen

Ergänzt die [README](../README.md).

## Konfiguration

### Daten, Cache, Einstellungen

Alles liegt im Home-Verzeichnis des Tools, standardmäßig `~/.leaguetool` (Windows: `C:\Users\<name>\.leaguetool`).
Überschreibbar mit `-Dleaguetool.home=…` oder der Umgebungsvariable `LEAGUETOOL_HOME`.

**Patchwechsel:** Beim ersten Start nach einem neuen Patch erneuert die App alles Patch-Abhängige selbst und meldet das
kurz: Data-Dragon-Daten des neuen Patches, Item-Passiven, Runen- und Shard-Werte (abgeglichen und gespeichert), die
Wiki-Championdaten sofort, Wiki-Fähigkeiten, Lolalytics-Statistiken und Jungle-Clears beim nächsten Aufruf. Spätere Starts mit
demselben Patch nutzen den gespeicherten Stand. Ohne Netz bleiben die alten Daten nutzbar. Die Lolalytics-Team-Werte
für die Draft-Synergien behalten ihre 12 Stunden Cache.

**Kaputte Einstellungen:** Lässt sich `settings.properties` nicht lesen, legt die App sie als
`settings.properties.bad` daneben und startet mit den Standardwerten, statt den Start abzubrechen.

| Pfad | Inhalt |
|---|---|
| `settings.properties` | Einstellungen (Sprache, Offline-Modus, Wiki/Riot/Lolalytics/OP.GG an/aus, Plattform, Größe von Draft-Archiv und Fearless-Serien, optional API-Key) |
| `cache/<patch>/data/<sprache>/…` | Data-Dragon-JSON pro Patch (unveränderlich, cache-first) |
| `cache/<patch>/img/…`, `cache/_global/img/…` | Bilder (Champions, Items, Spells, Runen) |
| `cache/_global/ddragon/versions.json` | Patch-Liste (beim Programmstart frisch geprüft, danach 6 h, sonst Netz mit Cache-Fallback) |
| `cache/_global/patch/state.json` | Zuletzt geladener Patch und Zeitpunkt des letzten Patchwechsels |
| `cache/_global/wiki/…` | Wiki-Zusatzdaten (3 Tage frisch, Item-Daten 1 Tag, höchstens bis zum Patchwechsel, sonst Netz mit Cache-Fallback; abgelaufene Einträge werden erst per Revisionsnummer geprüft und nur bei Änderungen neu geladen; Championdaten erneuern sich im Hintergrund) |
| `cache/_global/lolalytics/…` | Lolalytics-Abrufe (12 h frisch, Statistiken höchstens bis zum Patchwechsel, sonst Netz mit Cache-Fallback) |
| `cache/_global/opgg/…` | Lane-Einschätzungen von OP.GG (7 Tage frisch, höchstens bis zum Patchwechsel) |
| `cache/_global/jungle-clears/` | Jungle-Clears (7 Tage frisch, höchstens bis zum Patchwechsel) |
| `cache/_global/rune-effects/` | Stand und Verlauf der automatisch abgeglichenen Runen- und Shard-Werte |
| `cache/_global/riot/history/…` | Match-Historie je Spieler (gzip, Summoner-Tab) |
| `cache/_global/riot/participants/…` | Alle Teilnehmer je Match (gzip) |
| `cache/_global/riot/timeline/…` | Timeline je Match (gzip): aufgeklappte, dazu die neuesten eigener Konten und Favoriten |
| `cache/_global/riot/ids.json` | Riot-IDs früherer Abfragen mit PUUID |
| `cache/_global/riot/match/…` | Früherer Match-Cache; wird nur noch gelesen und in die Historie übernommen |
| `cache/_global/item-passives/` | Stand und Verlauf der automatischen Item-Passiv-Updates |
| `modern-ui/` | UI-Zustand (`ui-state.json`, u. a. Favoriten und Marvins-Liste des Draft-Tabs) und Browserprofil |
| `logs/riftlens.log`, `logs/riftlens.1.log` | Protokoll für die Fehlersuche: Fehler von Programm und Oberfläche, zu öffnen über Optionen → „Protokollordner öffnen“ (zwei Dateien je höchstens 1 MB, ohne Riot-Key, Namen, Kennungen und Champion-Auswahl) |
| `draft-archive.json` | Draft-Archiv (nur Champions, Rollen, Bans; Anzahl in den Einstellungen) |
| `update/` | Automatisches Update: `update.log`, Updater-Skript mit Auftrag (`update-params.json`), Sperrdatei; Download und entpackte Version nur während eines Updates |

Grenzen je Ordner: [`nutzung-speicher.md`](nutzung-speicher.md).

### Offline-Betrieb

Fehlt das Netz, wird der neueste vollständig gecachte Patch verwendet. Der Offline-Modus in den Einstellungen
erzwingt das.

### Riot-API-Key

Nur für den Summoner-Tab und die optionale Verifizierung nötig.

- Den Key in den Einstellungen eintragen oder die Umgebungsvariable `RIOT_API_KEY` setzen.
- Der Key wird nie ins Repository geschrieben, nur lokal in `settings.properties`.
- Kostenlose Dev-Keys laufen nach 24 h ab. Für dauerhafte Nutzung einen Personal-Key beantragen.
- Eigene Konten (Summoner-Tab „Als mein Konto festlegen“, bis zu 10): `riot.own.<n>.riotId`, `riot.own.<n>.platform`
  und `riot.own.<n>.puuid` (n = 1, 2, …) in `settings.properties`, nur lokal; Grundlage für das Live-Spiel ohne Eingabe
  und „Deine Bilanz“ im Draft. Ein früherer Einzeleintrag `riot.own.riotId` wird als erstes Konto übernommen.

## Sicherheit

- Der Server hört nur auf `127.0.0.1` mit zufälligem Port.
- Er verlangt ein Sitzungs-Token als HttpOnly-Cookie und prüft Host und Origin.
- Der Riot-API-Key wird nie an das Frontend herausgegeben.

## Architektur

Pakete unter `com.leaguetool`:

| Paket | Aufgabe |
|---|---|
| `data.ddragon` | Data-Dragon-Client und -Parser (versions, champion, champion/{id}, item, runesReforged, summoner) |
| `data.wiki` | MediaWiki-Client (`wiki.leagueoflegends.com/en-us/api.php`): Base-Stats, Ability-Details |
| `data.riot` | Riot-API-Client (league-v4, summoner-v4, account-v1, match-v5, champion-mastery-v4, spectator-v5), Rate-Limiter, Verifizierung |
| `data.lolalytics` | Lolalytics-Abruf mit Cache (gedrosselt) und Einlesen der Antworten |
| `data.opgg` | Lane-Einschätzungen von OP.GG (MCP-Server) |
| `data.clears` | Jungle-Clears (Google Sheets) |
| `data.http` | HTTP-Abstraktion (testbar mit Fakes), Offline-Schalter |
| `data.lcu` | Lesender Abgleich mit der Champion-Auswahl des League-Clients |
| `cache` | Datei-Cache pro Patch-Version |
| `model` | Records: Champion, Ability, Item, RuneTree/Rune, SummonerSpell, … |
| `calc` | Stats nach Level, Item-Stat-Summen, Cooldowns mit Ability Haste, Schadensvorschau |
| `draft` | Draft-Bewertung und Vorschläge, Rollen-Vorhersage, Datenbeschaffung aus Lolalytics |
| `stats` | Datenformen der Statistik-Anzeige (Ranglisten, Wilson-Intervall, Bayes-Ranking) und Item-Einordnung; `stats.lolalytics` wertet die Lolalytics-Daten aus (Champion-Seite, Counters, Pairing, Runen, Builds) |
| `update` | Automatisches Update: neuestes GitHub-Release prüfen, ZIP laden, Ed25519-Signatur und Inhalt prüfen, Programmordner austauschen (mit Rückfall) |
| `web` | Oberfläche: lokaler Server und JSON-API (Frontend in `src/main/resources/com/leaguetool/web`) |
| `summoner` | Summoner-Tab: Riot-Abfrage, Match-Historie, Auswertung, Empfehlungen |
| `config`, `util` | Einstellungen, Text-/Patch-Hilfen |

## Bekannte Einschränkungen

### Rechner und Schadensvorschau

- **Werte mit Build / Schadensvorschau** rechnen immer aktive Item-Effekte ein (z. B. Rabadons +30 % AP, Riftmaker,
  Awe, adaptive Kraft von Swiftmarch, Haste nur für bestimmte Fähigkeiten).
- **Runenseite:** Im Tab Runen unter „Runenseite (Build-Rechner)“ Primär- und Sekundärbaum, Runen und Shards wählen; eine
  Seite aus der Champion-Statistik lässt sich mit „In Build-Rechner“ übernehmen. Verrechnet werden Shards und Runen mit
  Werten (z. B. Transcendence, Cosmic Insight, Celerity, Magical Footwear mit Stiefeln im Build); Stapel (Legend,
  Ultimate Hunter, Gathering Storm, Conqueror, Lethal Tempo, Biscuit Delivery) und
  Bedingungen (Conditioning nach 12 Minuten, Absolute Focus) stellt man ein. Bei vollen Stacks zeigt „Werte mit Build“ zusätzlich die Heilung von Conqueror und den Bolzen von Lethal Tempo (vor
  Resistenzen). Weitere Runen-Effekte: `nutzung-effekte.md`.
- **Item-Effekte, Passiven und Ziel:** siehe `nutzung-effekte.md`.
- **Nicht berücksichtigt:** Wirkzeiten, Mana und Laufwege (auch in der Kampf-Rechnung); gegnerische
  Resistenzen zählen nur mit „Gegen Ziel rechnen“.
  Ratios auf Zielwerte (z. B. „% des maximalen Lebens des Ziels“) fehlen in „mit Build“; mit Ziel stehen erkannte
  Anteile am Leben in der Zeile „am Ziel“.
- Ob eine Fähigkeit immobilisiert (Imperial Mandate), wird aus ihrer Wiki-Beschreibung gelesen.
- Angriffstempo-Obergrenze im Rechner: 3.003 (seit Patch V25.S1.3, laut Wiki).

### Item-Effekte je Patch

Bei jedem Laden prüft `ItemPassiveUpdater` die Passiv-Texte aus Data Dragon und `Module:ItemData/data` des Wikis
(bei neuem Patch sofort, sonst täglich) und übernimmt Änderungen automatisch. Bei Abweichungen gilt Data Dragon.

- Neue Items mit bekanntem Satzbau kommen von selbst dazu.
- Völlig neue Effektarten kann das Programm nicht selbst berechnen: Sie erscheinen als „nicht auswertbar“ unter
  „Werte mit Build“.

### Datenquellen

- **Wiki-Leveling:** Werte, die mit dem Champion-Level skalieren (`{{pp}}`), Formeln mit Champion-Daten (`{{ccd}}`)
  und Ratios ohne Prozentangabe („+ 0.5 per 100 AP“) erscheinen nur als Text.
- **Item-Werte** werden aus der englischen Item-Beschreibung gelesen. Bei anderen Sprachen greift der
  (unvollständige) Data-Dragon-Fallback.
