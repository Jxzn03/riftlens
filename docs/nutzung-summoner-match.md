# RiftLens – Summoner-Tab: Aufgeklapptes Match

Teil der Nutzer-Doku zum Summoner-Tab ([`nutzung-summoner.md`](nutzung-summoner.md)). Ein frisch aufgeklapptes Match beginnt
mit der Übersicht; der gewählte Reiter gilt nur für dieses Match und beide Teams. Nach einem Wechsel in einen anderen
Tab sind die Matches samt Reiter noch offen, und die Seite steht an derselben Stelle. Fehlende Werte stehen als „–“.

- **Übersicht:** dazu die eigene **Wertung** von 0 bis 10 mit Platz bzw. MVP/ACE; der Tooltip an der Überschrift
  „Wertung“ zeigt, was je Rolle wie viel zählt, der Tooltip an jeder Wertung der Teilnehmer den Rechenweg mit den Zahlen
  des Spiels (in der Match-Zeile nur mit „Show Advanced Tooltips“). Wer laut Riot AFK war, bekommt „AFK“ statt einer
  Wertung (nur bei neu geladenen Spielen). Üblich sind 5 bei Mid und ADC, 5,3 im Jungle, 4,8 bei Top und Support (nach
  dem Rollenausgleich); die Spieldauer ist eingerechnet, jede Rolle streut gleich stark. KDA und Tode zählen am meisten; beim
  Support wiegen Tode weniger, und wenig Schaden ist dort kein Nachteil. Bei Mid und ADC bringen CC, Heilung und Tanken
  einen kleinen Bonus, fehlen sie, kostet das nichts. Dazu kommen 0,2 Punkte je 1000 Gold Vorsprung auf den Lane-Gegner nach
  15 Minuten, bei Rückstand entsprechend weniger (nicht in Swiftplay, ARAM und URF, bei AFK eines der beiden oder ohne erkannte Rollen). Dieser Wert wird beim ersten Aufklappen
  geladen, bei eigenen Konten für die neuesten 20 Spiele schon mit der Abfrage; die Wertung kann sich dann noch ändern. Im Rechenweg ist Plus grün und Minus rot.
  Die Beteiligung zählt weniger, wenn das Team kaum Kills hatte. Die Wertung gilt für dieses Spiel (keine in Arena,
  Remakes und abgebrochenen Spielen unter 10 Minuten, im ARAM und in URF unter 5) und steht auch in der Match-Zeile.
- **Build:** Items nach Kaufzeit (Verkäufe mit ✕), Skill-Reihenfolge und volle Runenseite je Champion.
- **Team-Analyse:** Ringe und Balken je Spieler für Kills, Gold, Schaden, Wards, erlittenen Schaden und CS (nicht in der
  Arena).
- **DMG, DEF & SUPP, CS, Vision, Casts & Pings:** weitere Werte je Spieler. Ältere gespeicherte
  Matches ohne diese Werte zeigen „Erweiterte Werte nicht verfügbar“. Im schmalen Fenster fallen in der Übersicht Gold
  und Vision weg. In DMG, DEF & SUPP und CS ist je
  Spalte und Team der beste Wert grün und der schlechteste rot (keine Farbe, wenn mehr als zwei Spieler ihn teilen; im Reiter CS nie beim Support, bei Vorsprung und
  den Δ-Spalten grün nur, wer wirklich vorne lag, und rot nur, wer zurücklag; bei Plates, Solo und Multi keine). Δ5, Δ10 usw. zeigen die CS gegen
  den Lane-Gegner nach so vielen Minuten (aus der Timeline): bis Δ20 immer, danach in 5-Minuten-Schritten so weit, wie
  das Spiel dauerte.
- **Timeline:** Kurven für Wertung (Endstand unter jedem Champion, Team-Schnitt abschaltbar), Gold, Erfahrung und CS (Champions an- und abwählen, beim Überfahren oder mit den
  Pfeiltasten stehen die Werte direkt am Zeiger), Gold-Differenz mit Lane-Vergleich bei Minute 15 und **Ereignisse** (Kills, Monster mit letztem Treffer, Gebäude; beim Filtern nach Champions sind seine Beteiligungen mit
  „Assist“ markiert) mit Filtern
  und Karte; Klick auf einen Eintrag hebt den Marker hervor.

Die Timeline wird beim ersten Aufklappen mitgeladen (für die Wertung), sonst beim Öffnen von „Timeline“, „Build“ oder „CS“. Ohne API-Key gehen nur schon gespeicherte.
