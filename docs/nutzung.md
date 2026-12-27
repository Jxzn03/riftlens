# RiftLens – Bedienung im Detail

Ergänzt die [README](../README.md). Items-Tab und Build-Rechner: [`nutzung-items.md`](nutzung-items.md), Draft-Tab: [`nutzung-draft.md`](nutzung-draft.md), Lane-Verlauf: [`nutzung-lane.md`](nutzung-lane.md), Archiv: [`nutzung-archiv.md`](nutzung-archiv.md), Fearless: [`nutzung-fearless.md`](nutzung-fearless.md), Speicherorte und Grenzen: [`konfiguration.md`](konfiguration.md).

## Startparameter

| Parameter | Wirkung |
|---|---|
| `--no-window` | Nur der Server startet, die URL erscheint auf der Konsole, der Prozess beendet sich nicht von selbst |
| `--port=N` | Fester Port statt eines freien |
| `--smoke-test` | Prüft alle Endpunkte und beendet sich mit `SMOKE OK …` bzw. `SMOKE FAILED …` |

Ohne `--no-window` beendet sich der Prozess wenige Sekunden nach dem Schließen des letzten Fensters. Für Tests und den
Smoke-Test empfiehlt sich ein eigenes Home-Verzeichnis (siehe [`konfiguration.md`](konfiguration.md)).

## Funktionen

### Oberfläche

Die Tabs sind **Draft**, **Champions**, **Items**, **Runen**, **Abilities** und **Summoner**. Champions, Items, Runen und
Abilities zeigen die Daten aus Data Dragon und Wiki, dazu den Build-Rechner mit Stats, Cooldowns und Schadensvorschau.
Items-Tab und Build-Rechner (Item-Liste, Hinzufügen per „+“ oder Ziehen, Schalter, Champion und Rolle):
[`nutzung-items.md`](nutzung-items.md).

In der Übersicht eines Champions zeigen „Basiswerte“ und „Werte mit Build“ zuerst die Kernwerte; der Pfeil unter der
Tabelle („Alle Werte“) erweitert sie um alle übrigen. Die Basiswerte nehmen die Werte aus dem LoL-Wiki, ohne Wiki aus Data Dragon (Data Dragon ist z. B. beim
Angriffsschaden pro Level oft ungenau). Abweichende Werte sind unterstrichen, der Tooltip nennt den Data-Dragon-Wert.
Dazu kommen Angriffstempo-Ratio, Windup, Positionen, adaptiver Typ und Nah-/Fernkampf aus dem Wiki. „Werte mit Build“
enthält dieselben Werte (dazu Fähigkeitsstärke, Haste, Krit usw.) und führt über
„Items bearbeiten“ zum Build-Rechner, über „Runen bearbeiten“ zur Runenseite.

- Patch-Notes: Oben rechts steht der Spiel-Patch (z. B. „Patch 26.23“). Ein Klick darauf zeigt die Änderungen des
  aktuellen Patches für Summoner's Rift laut League-Wiki: Hotfixes zuerst, am Ende die gesammelten Bugfixes. Über die
  Patch-Auswahl lassen sich auch die 10 Patches davor anzeigen; sie werden erst bei Auswahl geladen. Jeder
  Block lässt sich auf- und zuklappen; allgemeine Abschnitte und die Bugfixes sind anfangs zu. Die Darstellung folgt
  dem Wiki (Icons, farbige Werte); ▲ markiert einen Buff, ▼ einen Nerf. Das wird aus dem Text geschätzt („increased“
  oder „reduced“, bei Abklingzeit und Kosten umgekehrt). Ein Klick auf Champion, Item oder Fähigkeit öffnet die
  passende Ansicht. In der Übersicht eines Champions zeigt der Block „Patch-Änderungen“ unter den Fähigkeiten die letzte
  Änderung; „Alle Änderungen“ klappt die ganze Liste auf. Die Patch-Notes werden höchstens einmal täglich neu geladen,
  damit Hotfixes erscheinen, die Änderungen eines Champions einmal je Patch.
- **Optionen** (unten in der Navigation) öffnet die Einstellungen in den Abschnitten Daten, Oberfläche, Updates,
  Riot-API und League-Client.
- Statusleiste unten rechts: installierte Version und Update-Stand, ein gefundenes Update startet per Klick:
  [`nutzung-update.md`](nutzung-update.md)
- Schnellsuche über alles (`Strg`+`K`)
- Sortierbare Spalten, fehlende Werte stehen immer unten; der dritte Klick auf dieselbe Spalte stellt die Ausgangssortierung wieder her
- Pfeiltasten-Navigation, Splash-Art, helles und dunkles Design, verschiebbare Trennlinien
- Build, Filter und Layout bleiben über Neustarts erhalten (`modern-ui/ui-state.json`)
- `modern-ui/browser-profile` ist das eigene Browserprofil des App-Fensters
- Links auf fremde Seiten (Videos, Quellen, Release) öffnen im Standard-Browser, nicht im App-Fenster
- Lässt sich eine Ansicht nicht anzeigen, steht dort statt einer leeren Seite ein Hinweis mit „Erneut versuchen“; die
  übrigen Bereiche laufen weiter. Der Fehler steht im Protokoll (**Optionen** → „Protokollordner öffnen“, siehe
  [`konfiguration.md`](konfiguration.md)).

### Statistiken (Lolalytics)

**Auswahl:** In der Leiste oben wählst du den Zeitraum (**30 Tage** als Standard oder **Letzter Patch**), den
Server (Standard **Global**; BR, EUNE, EUW, JP, KR, LAN, LAS, NA, OCE, RU, TR) und den Rang-Bereich von Iron bis
Challenger (Standard **Emerald+**). Die Wahl bleibt gespeichert. Einzelne Server haben weniger Spiele als Global.

**Datenquellen:** Eine Tierlisten-Seite liefert alle Champions (ohne Rollenfilter je Champion die Hauptlane), eine
Champion-Seite Builds, Runen, Spells und Skill-Reihenfolgen. Der Core-Build enthält auch Boots.

**Balken an den Werten:** In der Champions-Tabelle zeigt der Balken neben der Winrate den Abstand zum Durchschnitt des
Rang-Bereichs (voll ab 3 Punkten; der Durchschnitt steht im Spaltenkopf), in den Draft-Matchups den Ausschlag von „Δ Team-WR“.

**Rolle je Champion:** Über den Reitern der Vorschau wählst du die Rolle des Champions. **Auto** nimmt den
Rollenfilter und ohne Filter die häufigste Rolle. Eine andere Rolle lädt ihre Daten erst bei Auswahl und gilt für
Match-Statistik, Counters und Pairing. Die Wahl bleibt je Champion gespeichert. Klick auf Champions in Counters/Pairing öffnet sie. [Jungle-Clears](nutzung-jungle.md).

**Abrufregeln:** höchstens ein Abruf alle 2 Sekunden, 12 Stunden Cache, nur für privaten Eigengebrauch. Ältere
30-Tage-Statistik erscheint sofort und wird im Hintergrund einmal erneuert (wie im Draft), die
offene Match-Statistik übernimmt die neuen Werte nach einigen Sekunden von selbst; „Letzter Patch“ wird nach
Ablauf frisch geholt. Abrufe, auf die du wartest, haben dabei Vorrang.

**Ranglisten, Farben und Builds zu einem ersten Item:** [nutzung-ranglisten.md](nutzung-ranglisten.md). Ein Klick auf
ein Item in „Erstes Item“ zeigt die passenden Builds, zweiten Items und Boots.

### Summoner-Tab (Riot-API)

Abfrage eines Spielers mit Rängen, Match-Details, Champions und Matchups, Spielstil, Rekorden, Meisterschaften und Live-Spiel; ein Konto lässt
sich als eigenes festlegen, dann zeigt der Draft deine Matchup-Bilanz: [`nutzung-summoner.md`](nutzung-summoner.md).
