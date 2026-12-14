# RiftLens – Summoner-Tab: Aufgeklapptes Match

Teil der Nutzer-Doku zum Summoner-Tab ([`nutzung-summoner.md`](nutzung-summoner.md)). Ein frisch aufgeklapptes Match beginnt
mit der Übersicht; der gewählte Reiter gilt nur für dieses Match und beide Teams. Nach einem Wechsel in einen anderen
Tab sind die Matches samt Reiter noch offen, und die Seite steht an derselben Stelle. Fehlende Werte stehen als „–“.

- **Übersicht:** dazu die eigene **Wertung** von 0 bis 10 mit Platz bzw. MVP/ACE; mit „Show Advanced Tooltips“ zeigt ein
  Tooltip Teilwerte und Gewichte. 5 heißt „für Rolle und Spieldauer üblich“; jede Rolle streut gleich stark, damit
  Platz 1, MVP und ACE keine Rolle bevorzugen. KDA und Tode zählen am meisten. Sie gilt für dieses Spiel (keine in Arena
  und Remakes) und steht auch in der Match-Zeile.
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

Die Timeline wird erst beim Öffnen von „Timeline“, „Build“ oder „CS“ geladen. Ohne API-Key gehen nur schon gespeicherte.
