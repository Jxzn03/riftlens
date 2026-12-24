# RiftLens – Speicherplatz und Cache-Grenzen

Kein Cache wächst unbegrenzt. Beim Programmstart (und nach jeder Summoner-Abfrage) räumt RiftLens im Hintergrund auf:
Es bleiben die zuletzt geschriebenen bzw. zuletzt benutzten Einträge, ältere werden gelöscht und bei Bedarf neu geladen. Beim Start fallen auch Lolalytics-Einträge aus einem früheren
Format weg; zum Aufräumen wird nichts abgerufen.
Speicherorte: [`konfiguration.md`](konfiguration.md).

| Ordner unter `~/.leaguetool/` | Grenze |
|---|---|
| `cache/<patch>/…` | aktueller Patch, neuere und ein älterer als Rückfall ohne Netz |
| `cache/_global/riot/participants/` | 5000 Matches oder 15 MB (je Match rund 3,5 KB, auf der Platte meist 4 KB); zuletzt aufgeklappte bleiben zuerst |
| `cache/_global/riot/timeline/` | 500 Matches oder 10 MB (je Match rund 10 KB), für aufgeklappte Matches und die neuesten eigener Konten und Favoriten; zuletzt geöffnete bleiben zuerst |
| `cache/_global/riot/history/` | 40 Spieler oder 40 MB, je Spieler höchstens 1200 Matches; zuletzt abgefragte bleiben zuerst, eigene Konten und Summoner-Favoriten immer |
| `cache/_global/riot/ids.json` | eine Datei, höchstens 300 Riot-IDs mit PUUID (für die Anzeige aus dem Cache im Rate-Limit); älteste fallen zuerst heraus |
| `cache/_global/riot/match/` | 2000 Dateien oder 20 MB (früherer Cache, wird nicht mehr beschrieben) |
| `cache/_global/lolalytics/` | höchstens 30 Tage alt, dazu 3000 Einträge oder 150 MB |
| `cache/_global/img/` | 400 Bilder oder 60 MB (Runen, Splash-Arts) |
| `cache/_global/wiki/` | 500 Dateien oder 60 MB |
| `cache/_global/opgg/` | 2000 Dateien oder 2 MB |
| `cache/_global/jungle-clears/` | eine Datei, wird überschrieben |
| `logs/` | Protokoll: `riftlens.log` und `riftlens.1.log`, je höchstens 1 MB. Darin Start (Version, Java, Betriebssystem), geladener Patch, Warnungen und Fehler mit Stapel; gleiche Meldungen werden 10 Minuten lang zusammengefasst. Nie darin: Riot-Key, Spielernamen, Riot-IDs, PUUIDs, Champion-Auswahl. Bleibt lokal, nichts wird verschickt |
| `modern-ui/browser-profile/` | Browser-Cache des App-Fensters höchstens 50 MB; nachgeladene Browser-Komponenten (z. B. Shopping, Wallet) werden nicht mehr geladen und beim Start entfernt, solange kein App-Fenster offen ist. Browser-Erweiterungen sind im App-Fenster abgeschaltet |

Die übrigen Dateien (Einstellungen, Patch-Liste, Abgleichsstände) haben eine feste Größe und werden nur überschrieben;
Draft-Archiv und Fearless-Serien begrenzt ihre Einstellung in den Optionen.

**Beispiel:** Ein Spieler mit 1000 abgefragten Matches belegt etwa 0,3 MB Historie und rund 3,5 MB Teilnehmer
(auf der Platte etwas mehr als 4 MB, weil Windows je Datei mindestens 4 KB belegt).
