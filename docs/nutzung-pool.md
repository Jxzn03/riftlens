# RiftLens – Stärke, Counters, Pairing, Blind-Pick und Pool-Analyse

Ergänzt [`nutzung.md`](nutzung.md) (Champions-Tab). Die Ideen hinter Blind-Pick, Pool-Analyse und Bann-Formel stammen
aus den Artikeln und dem Champion Pool Designer von [Machine LoLing](https://machineloling.com/); gerechnet wird mit den
Lolalytics-Daten dieses Tools.

## Spalte „Stärke“ (nur mit Rollenfilter)

```text
Stärke = (Winrate − Rollen-Durchschnitt) × P / (P + 1)    mit    P = Pickrate / (1 − Banrate)
```

Das ist eine eigene Gewichtung dieses Tools. Berücksichtigt werden nur Champions mit mindestens 15 % ihrer Spiele auf
der Rolle. Mit Rollenfilter werden außerdem Champions ausgeblendet, die auf dieser Rolle eine angezeigte Pickrate von
höchstens 0,2 % oder keine Spiele haben.

## Counters

- „Beste/Schlechteste Picks dagegen“ sortieren nach Pick-WR, der geschätzten Winrate des Picks aus seiner allgemeinen
  Stärke plus dem gedämpften Matchup-Effekt (Bewertung); darunter steht die Anzahl der Spiele.
- Die Bewertung dämpft kleine Stichproben: `Delta 2 × Spiele / (Spiele + k)`. Das `k` hängt von der Lane ab (Top 1400,
  Mid 2000, Jungle, Bot und Support 2800), weil echte Matchup-Effekte auf Top am stärksten streuen. Getestet auf
  getrennten Spielen anderer Rang-Bereiche.
- Berücksichtigt werden Gegner ab 0,5 % der Spiele des Champions (mindestens 100), etwa 1 % Pickrate auf der Lane. Die
  Blind-Pick-Einstufung rechnet weiter mit 1 %.

## Pairing

Reiter **Pairing** neben Counters: mit welchen Mitspielern der Champion am häufigsten gewinnt, je Rolle des
Mitspielers (Standard: Botlane ↔ Support, Jungle → Mid, sonst Jungle). Die Team-Werte lädt das Tool erst, wenn der
Reiter offen ist (ein Abruf je Champion, Rolle und Rang-Bereich, 12 Stunden Cache wie im Draft, immer 30 Tage).

- Zwei Listen mit je 7 Mitspielern, ein Umschalter wählt die Sichtweise:
  - **Synergie** (Standard; „Passt am besten/schlechtesten“): Wer ergänzt den Champion besser, als seine allgemeine Stärke
    erwarten lässt? Sortiert nach gedämpfter Synergie in Prozentpunkten. Außerhalb von Botlane und Support überträgt
    sich Synergie nur schwach auf andere Spiele, die Liste ist dort eher ein Fingerzeig.
  - **Gewinnchance** („Gewinnt am häufigsten/seltensten“): Mit wem gewinnt der Champion am häufigsten? Sortiert nach
    Duo-WR, der Erwartung aus der Stärke beider Champions plus der gedämpften Synergie
    (`Delta 2 × Spiele / (Spiele + k)`). Ein starker Mitspieler steht hier oben, auch wenn er nicht besonders passt.
- `k` ist für Botlane mit Support 4000 und sonst 15000: Auf getrennten Spielen hielten sich nur die Synergien zwischen
  Botlane und Support deutlich. Bei den übrigen Rollen zählt vor allem, wie stark der Mitspieler allgemein ist.
- Berücksichtigt werden Mitspieler ab 0,5 % der Spiele des Champions (mindestens 100). Das entspricht etwa 1 %
  Pickrate auf ihrer Rolle, schließt also auch Champions ein, die die Rolle nur als Zweitrolle spielen.
- Advanced Stats: alle Mitspieler mit WR, Duo-WR, Delta 1, Delta 2, Synergie und Spielen, per Klick sortierbar.

## Blind-Pick

Unter den Counters, über den Advanced Stats, steht, wie gefährlich es ist, den Champion zu picken, bevor der Lane-Gegner feststeht:

- **Streuung der Matchups:** wie stark seine Matchup-Effekte (Delta 2) über alle Lane-Gegner schwanken, nach Spielen
  gewichtet und um das Zufallsrauschen kleiner Stichproben bereinigt.
- **Gegen die 3 stärksten Konter:** seine geschätzte Winrate, wenn der Gegner einen der drei schlechtesten Matchups
  pickt. So zählt auch die allgemeine Stärke, nicht nur die Streuung.
- **Einstufung** im Vergleich mit anderen Champions derselben Lane: „Gut blind spielbar“, „Mittel“ oder „Lieber nicht
  blind“ (besser als Counterpick).

## Pool-Analyse

Knopf **Pool** in der Champions-Liste (nur mit Favoriten). Die Analyse nutzt die ganze Breite, das X führt zurück zur Liste. Gewählt werden Rolle und „Top 1/2/3“ (wie viele beste
Antworten je Gegner zählen; Top 1 passt zu Solo Queue). Gerechnet wird erst nach **Analysieren**: Dann lädt das Tool je
Pool-Champion seine Lolalytics-Seite (12 Stunden Cache, höchstens 8 Champions).

- Im Pool stehen die Favoriten mit dieser Rolle als fester Rolle (Draft-Optionen), dazu Favoriten ohne feste Rolle,
  sofern sie die Rolle in mindestens 10 % ihrer Spiele spielen.
- Gegner sind die gängigen Champions der Rolle (Pickrate ab 0,75 %, mindestens 10 % ihrer Spiele auf der Rolle).
- **Abdeckung:** Anteil der Gegner (nach Pickrate), gegen die mindestens ein Pool-Champion ausgeglichen oder besser
  steht. **Matchup-Wertung:** gewichtetes Mittel der besten Antworten in Prozentpunkten.
- **Besser als … zufälliger Pools:** Schätzung mit einem Modell (zufällige, unabhängige Matchups mit der Streuung
  deines Pools), weil echte Zufalls-Pools Dutzende Abrufe bräuchten.
- **Dein Pool:** Beitrag jedes Champions (wie viel schlechter der Pool ohne ihn wäre), gegen wie viele Gegner er die
  beste Antwort ist, Blind-Pick-Einstufung. „Ähnlich“ nennt Paare mit fast gleichem Matchup-Profil.
- **Lücken:** Gegner ohne ausgeglichene Antwort. **Bann-Vorschläge:** `Ban(X) = w / (W − w) · (μ − r)` mit `w` =
  Pickrate ohne Bann-Effekt, `r` = beste Antwort deines Pools, `μ` = deren gewichtetes Mittel: häufige Gegner, gegen
  die dein Pool schlecht steht, zuerst.
- **Heatmap:** alle Pool-Champions gegen alle Gegner, umrandet die beste Antwort je Gegner und die Lücken. Passt sie nicht in die Breite, geht sie darunter weiter.

Nur Lane-Matchups zählen; Synergien und Matchups gegen andere Rollen fehlen in der Pool-Analyse.
