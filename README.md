# RiftLens

Desktop-Tool für Windows rund um League of Legends: Draft-Analyse, Champion-Statistiken, Build- und Kampf-Simulator und
Summoner-Auswertung in einem Fenster.

## Installation

1. Unter **Releases** die Datei `RiftLens-<version>-win64.zip` herunterladen.
2. Die ZIP-Datei in einen beliebigen Ordner entpacken.
3. `RiftLens.exe` starten.

**Voraussetzungen:** Windows 10/11 (64 Bit), Microsoft Edge oder Google Chrome (die Oberfläche läuft als
App-Fenster) und eine Internetverbindung beim ersten Start. Java muss nicht installiert sein, eine Laufzeit ist
enthalten.

Windows SmartScreen kann beim ersten Start warnen, weil die Datei nicht signiert ist: *Weitere Informationen →
Trotzdem ausführen*.

**Update:** RiftLens sucht beim Start auf GitHub nach einer neuen Version (abschaltbar in den Einstellungen). Gibt es
eine, steht unten rechts in der Statusleiste „Update auf X.Y.Z“: Ein Klick lädt das Update, prüft die digitale
Signatur und den Inhalt, tauscht den Programmordner aus und startet RiftLens neu; startet die neue Version nicht, kommt
die alte zurück. Das klappt, wenn RiftLens in einem eigenen Ordner liegt (so, wie das ZIP ihn anlegt). Von Hand geht es
weiterhin: den alten Ordner durch den neuen ersetzen. Einstellungen und Cache bleiben in beiden Fällen erhalten.

## Funktionen

| Tab | Was er kann |
|---|---|
| **Draft** | Picks und Bans beider Teams eintragen, die fünf besten Picks je Situation, erwartete Winrate, Matchups, Synergien, Lane-Verlauf je Level, Schadensverteilung und ein lokales Archiv vergangener Drafts. Optional liest RiftLens die Champion-Auswahl aus dem League-Client mit (standardmäßig aus), Fearless-Serien für Scrims und Bo3/Bo5. |
| **Champions** | Sortierbare Tabelle mit Winrate, Pickrate und Stärke je Rolle, Server und Rang-Bereich, dazu Builds, Runen, Skill-Reihenfolge, Counters und Scaling je Level je Champion, bei Junglern die besten Jungle-Clears. |
| **Items** | Item-Liste mit Goldwert, Effizienz und Baupfad, darunter ein Build-Rechner für den Simulator. |
| **Simulator** | Eigenes Setup (Items, Runen, Ränge, Stapel) gegen einen Dummy oder einen Champion mit eigenem Setup: Combo, Kampf über Zeit oder Duell, Werte beider Seiten, Fähigkeiten und Verlauf je Level, bis zu drei Builds im Vergleich. |
| **Summoner** | Ränge, meistgespielte Champions, häufige Mitspieler, Rollen, Rekorde, eine Evaluation (woran du am besten arbeitest) und Match-Verlauf über die Riot-API (bis 1000 Spiele), je Match Details mit eigener Wertung, Build, Team-Vergleich, Verlaufskurven, Siegchance und Timeline. |

Schnellsuche über alles mit `Strg`+`K`. Helles und dunkles Design; Build, Filter und Layout bleiben gespeichert.

## Erste Schritte

- **Statistiken:** Oben Zeitraum (30 Tage oder letzter Patch), Server und Rang-Bereich wählen, Standard ist Global und Emerald+.
- **Summoner-Tab:** Braucht einen eigenen Riot-API-Key. Den Key unter *Einstellungen* eintragen und die
  Riot-Abfragen dort aktivieren (standardmäßig aus). RiftLens enthält keinen eigenen Key.
- **Client-Abgleich:** Im Draft-Tab einschalten (standardmäßig aus). RiftLens liest nur die Champion-Auswahl, klickt
  nichts, liest keine Spielernamen und nichts im laufenden Spiel.

## Hinweise und Risiken

**Eigener Riot-API-Key**
- Einen Key gibt es kostenlos im [Riot Developer Portal](https://developer.riotgames.com/). Ein Development-Key läuft
  nach 24 Stunden ab; für die eigene, dauerhafte Nutzung lässt sich dort ein Personal-Key beantragen.
- Der Key gilt nur für dich: nicht weitergeben, nicht veröffentlichen. Er wird nur lokal gespeichert und nur an
  Riot gesendet.
- Es gelten Riots [Developer-Richtlinien](https://developer.riotgames.com/policies/general). Mit einem Dev- oder
  Personal-Key erlaubt Riot nur 100 Anfragen in 2 Minuten, große Abfragen dauern deshalb einige Minuten.

**Client-Abgleich**
- Die Schnittstelle des League-Clients wird von Riot für Drittanbieter-Apps nicht offiziell unterstützt und kann
  sich jederzeit ändern. Die Nutzung erfolgt auf eigenes Risiko.
- RiftLens nutzt sie nur lesend und nur für eine Abfrage der Champion-Auswahl (Session).
  Es automatisiert nichts, deckt keine verborgenen Spieler auf, greift nicht auf Prozesse oder den Spielspeicher
  zu und liest nichts im laufenden Spiel. Das entspricht dem, was Riot bei Drittanbieter-Apps duldet; eine
  Garantie gegen Sperren kann trotzdem niemand geben.

**Statistiken**
- Die Statistiken stammen von Lolalytics und werden gedrosselt und zwischengespeichert abgerufen. RiftLens steht in
  keiner Verbindung zu Lolalytics; der Abruf lässt sich in den Einstellungen abschalten.

Die Software wird ohne Gewährleistung bereitgestellt (siehe [Lizenz](LICENSE)).

## Daten und Datenschutz

- Einstellungen, Cache und Draft-Archiv liegen unter `%USERPROFILE%\.leaguetool`. Ordner löschen = Zurücksetzen.
- Der Riot-API-Key bleibt lokal in `settings.properties`.
- Fehler stehen in einem lokalen Protokoll (`logs`, Knopf „Protokollordner öffnen“ in den Optionen) ohne Riot-Key,
  Spielernamen und Champion-Auswahl; verschickt wird nichts.
- Die Oberfläche läuft über einen Server nur auf `127.0.0.1`, von außen ist nichts erreichbar.
- Datenquellen: Riot Data Dragon, League of Legends Wiki, Lolalytics, die Riot-API, für den Lane-Verlauf OP.GG (gesendet werden nur Rolle und die beiden Champions,
  abschaltbar in den Einstellungen) und für die Jungle-Clears die
  Community-Tabelle [Jungle Clear Compilation](https://docs.google.com/spreadsheets/d/1jE8bnlnIJnmWv9pnVW9veMKRXJNaaJf5tneQB3xUkbI/edit)
  (Google Sheets). Die Werte für das Scaling je Level (Machine LoLing, ergänzt um eigene Auswertungen) sind mitgeliefert
  und werden nicht abgerufen. Abrufe werden gedrosselt und zwischengespeichert; ohne Netz arbeitet RiftLens mit dem Cache weiter.
- Update-Prüfung: beim Start eine Anfrage an die GitHub-API (`api.github.com`, nur das neueste Release dieses
  Repositorys), ohne Nutzerdaten. Abschaltbar in den Einstellungen, im Offline-Modus aus.

## Aus dem Quellcode bauen

Voraussetzung: JDK 21 oder neuer. Maven wird vom Wrapper selbst geladen.

```powershell
.\riftlens-build.cmd             # bauen und starten (Windows)
.\riftlens-build.cmd --rebuild   # nach Änderungen neu bauen (App vorher schließen)
.\mvnw.cmd clean verify          # bauen und alle Tests ausführen
```

```bash
./riftlens-build.sh               # bauen und starten (Linux/macOS)
./riftlens-build.sh --rebuild     # nach Änderungen neu bauen
./riftlens-build.sh --no-launch   # nur bauen
./mvnw clean verify               # bauen und alle Tests ausführen
```

Hinweis (Linux/macOS): Zum Bauen wird ein JDK >= 21 benötigt. Das Script versucht automatisch ein passendes JDK zu
verwenden (bevorzugt über `RIFTLENS_JAVA_HOME`, sonst `JAVA_HOME`, sonst abgeleitet aus `javac`). Bei Bedarf:

```bash
export RIFTLENS_JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
```

Browser (Linux Dev): Das Script startet RiftLens ohne eingebautes App-Fenster (`--no-window`) und öffnet die URL
automatisch im Browser (bevorzugt `BROWSER`, sonst Chromium/Chrome als App-Fenster, dann Firefox, zuletzt `xdg-open`).

## Weitere Details

- [Bedienung im Detail](docs/nutzung.md): Statistiken, Stärke-Formel, Startparameter
- [Summoner-Tab](docs/nutzung-summoner.md): Match-Details, Champions und Matchups, Spielstil, Evaluation, Rekorde, Meisterschaft, Live-Spiel, eigenes Konto. Eigene Konten und „Alle meine Konten“: [nutzung-summoner-konten.md](docs/nutzung-summoner-konten.md).
- [Simulator](docs/nutzung-simulator.md): Setups, Kampfarten, Annahmen der Rechnung
- [Items-Tab](docs/nutzung-items.md): Item-Liste, Build-Rechner, Baupfad
- [Draft-Tab im Detail](docs/nutzung-draft.md): Bedienung, Favoriten, Client-Abgleich
- [Draft: Rechenmodell und Daten](docs/nutzung-draft-modell.md): Siegchance, Glättung, Bewertung der Vorschläge
- [Lane-Verlauf](docs/nutzung-lane.md): Vorsprung je Level, Kampfstärke, Runen und Skills gegen den Gegner
- [Draft-Archiv](docs/nutzung-archiv.md): Archiv, Papierkorb, Rollen korrigieren, Ergebnis
- [Fearless-Serien](docs/nutzung-fearless.md): Hard Fearless, Serien-Archiv
- [Konfiguration und Grenzen](docs/konfiguration.md): Speicherorte, Sicherheit, Architektur, bekannte Einschränkungen

## Lizenz

[MIT](LICENSE). Das Draft-Rechenmodell folgt [DraftGap](https://github.com/vigovlugt/draftgap) (MIT).
Mitgelieferte Fremdsoftware (Jackson, htm, Preact, Java-Laufzeit) und ihre Lizenzen:
[THIRD-PARTY-NOTICES.txt](THIRD-PARTY-NOTICES.txt), Lizenztexte in [`licenses/`](licenses/). Alles liegt auch im
Release-ZIP bei. Die Wiki-Testdaten unter `src/test/resources/fixtures/wiki/` stehen unter CC BY-SA 3.0.

RiftLens isn't endorsed by Riot Games and doesn't reflect the views or opinions of Riot Games or anyone officially
involved in producing or managing Riot Games properties. Riot Games, and all associated properties are trademarks
or registered trademarks of Riot Games, Inc. RiftLens steht in keiner Verbindung zu Lolalytics oder OP.GG.
