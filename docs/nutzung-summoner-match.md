# RiftLens – Summoner-Tab: Aufgeklapptes Match

Teil der Nutzer-Doku zum Summoner-Tab ([`nutzung-summoner.md`](nutzung-summoner.md)). Ein frisch aufgeklapptes Match beginnt
mit der Übersicht; der gewählte Reiter gilt nur für dieses Match und beide Teams. Nach einem Wechsel in einen anderen
Tab sind die Matches samt Reiter noch offen, und die Seite steht an derselben Stelle. Fehlende Werte stehen als „–“.

- **Übersicht:** dazu die eigene **Wertung** von 0 bis 10 mit Platz bzw. MVP/ACE; der Tooltip an der Überschrift
  „Wertung“ zeigt, was je Rolle wie viel zählt, der Tooltip an jeder Wertung der Teilnehmer den Rechenweg mit den Zahlen
  des Spiels (in der Match-Zeile nur mit „Show Advanced Tooltips“). Wer laut Riot AFK war, bekommt „AFK“ statt einer
  Wertung (nur bei neu geladenen Spielen). Üblich sind 5 bei Mid und ADC, 5,4 im Jungle, 4,6 bei Top und 4,8 beim Support (nach
  dem Rollenausgleich); die Spieldauer ist eingerechnet, jede Rolle streut gleich stark. KDA und Tode zählen am meisten; beim
  Support wiegen Tode weniger, und wenig Schaden ist dort kein Nachteil. Die Hälfte der KDA-Note ist die Kill-Bilanz
  (Kills und Assists gegen Tode, jeder Tod kostet gleich viel; nicht in Swiftplay, ARAM und URF). Vision zählt nur beim Support. Beim Jungler zählt zur Hälfte
  der Objectives der Anteil des Teams an Drachen, Grubs und Herolden, Schaden dafür wenig. Bei Mid, ADC und Support bringen CC, Heilung und Tanken
  einen kleinen Bonus, fehlen sie, kostet das nichts. Im Rechenweg ist Plus grün und Minus rot.
  Sehr gute Wertungen werden gespreizt: Über 7 zählt jeder Punkt 1,3-fach, über 9,5 nur 0,44-fach (nicht im ARAM und in URF).
  Die Beteiligung zählt weniger, wenn das Team kaum Kills hatte. Die Wertung gilt für dieses Spiel (keine in Arena,
  Remakes und abgebrochenen Spielen unter 10 Minuten, im ARAM und in URF unter 5) und steht auch in der Match-Zeile.
- **Build:** Items nach Kaufzeit (Verkäufe mit ✕), Skill-Reihenfolge und volle Runenseite je Champion.
- **Team-Analyse** hat Unterreiter: Überblick, DMG, DEF & SUPP, CS, Vision, Casts & Pings. Überblick: Ringe und Balken je Spieler für Kills, Gold, Schaden, Wards, erlittenen Schaden und CS (nicht in der
  Arena).
- **DMG, DEF & SUPP, CS, Vision, Casts & Pings** (Unterreiter von Team-Analyse; in der Arena heißt der Hauptreiter „Werte“): weitere Werte je Spieler. Ältere gespeicherte
  Matches ohne diese Werte zeigen „Erweiterte Werte nicht verfügbar“. Im schmalen Fenster fallen in der Übersicht Gold
  und Vision weg. In DMG, DEF & SUPP und CS ist je
  Spalte und Team der beste Wert grün und der schlechteste rot (keine Farbe, wenn mehr als zwei Spieler ihn teilen; im Reiter CS nie beim Support, bei Vorsprung und
  den Δ-Spalten grün nur, wer wirklich vorne lag, und rot nur, wer zurücklag; bei Plates, Solo und Multi keine). Δ5, Δ10 usw. zeigen die CS gegen
  den Lane-Gegner nach so vielen Minuten (aus der Timeline): bis Δ20 immer, danach in 5-Minuten-Schritten so weit, wie
  das Spiel dauerte.
- **Wertung** (eigener Reiter vor Siegchance): Kurve der Wertung (Endstand unter jedem Champion, Team-Schnitt je Team schaltbar). Ein Klick auf eine Wertung öffnet ihn.
- **Verlauf** (eigener Reiter rechts neben Team-Analyse, Unterreiter LANE, GOLD, XP, CS): Kurven (vorgewählt: man selbst und der Lane-Gegner, bei der Wertung nur man selbst mit dem Schnitt des eigenen Teams; Champions an- und abwählen, beim Überfahren oder mit den
  Pfeiltasten stehen die Werte direkt am Zeiger).
- **LANE** (Unterreiter von Verlauf): Gold-, XP- und CS-Differenz je Lane-Gegner zum Wählen in 5-Minuten-Schritten und zum Ende („31 min (Ende)“, am Anfang Minute 15). Dein Team steht links; unter jedem Wert zeigt ein Balken den Vorsprung (nach links und Plus = dein Team vorn). Ein Klick auf einen Wert springt in die Kurve (GOLD, XP oder CS) mit beiden Lane-Gegnern und einer gestrichelten senkrechten Linie bei der gewählten Minute; zurück in LANE steht wieder derselbe Zeitpunkt. In GOLD, XP, CS, in der Wertung und in der Siegchance lassen sich außerdem bis zu 5 eigene Punkte setzen: jeder Klick ins Diagramm setzt einen Punkt (A, B, C …, rastet auf die nächste Minute ein); darunter stehen je Kurve die Werte an allen Punkten und die Differenz je Intervall zwischen benachbarten Punkten (bei GOLD, XP, CS auch je Minute). Ist die Grenze erreicht, setzt ein weiterer Klick nichts mehr. Die Siegchance-Ansicht ist aus Sicht deiner Seite: oben liegt dein Team (Fläche in deiner Teamfarbe), die Gold-Differenz (rechte Achse, Legende „(Rot)“/„(Blau)“) läuft in dieselbe Richtung: positiv heißt, dein Team liegt vorn. In der Siegchance stehen Siegchance und (wenn eingeblendet) Gold-Differenz an den Punkten, immer aus Sicht deiner Seite (Vorsprung positiv); die Differenz je Intervall ist in der Farbe des Teams eingefärbt, das sie verursacht hat (Siegchance in %-Punkten). Wechselst du in einen anderen Reiter (auch in die Wertung) und zurück, bleiben Champion-Auswahl und Punkte von GOLD, XP, CS und der Siegchance erhalten (je Spiel); die Wertung beginnt immer neu mit dem eigenen Champion und dem Team-Schnitt. Ein Klick auf einen Punkt löscht ihn, „Punkte entfernen“ räumt alles ab.
- **Timeline:** nur noch die **Ereignisse** (Kills mit Assists, Monster, Gebäude) mit Filtern; ist genau eine der drei Arten gewählt, erscheinen Unterfilter (Kills: First Blood, Lane, Art; Monster: Dragon, Elder Dragon, Baron, Herald, Void-Grubs, Atakhan; Gebäude: T1, T2, T3, Nexus-Turret, Inhibitor), Kampf-Summenzeilen
  und Karte; Klick auf einen Eintrag hebt den Marker hervor. Kämpfe gibt es bei Spielen mit Siegchance: Teamfight, Kampf oder Solo-Kill, in den ersten 14 Minuten auch 2v2-Kill, Gank, Roam, Lane-Kampf, Jungle-Kill und Jungle-Kampf. Ein Tod ohne Champion (Turm, Vasallen, Monster) heißt „Kill“.
- **Türme** heißen in der Timeline T1 (außen), T2, T3 (vor dem Inhibitor) und Nexus-Turret, erkannt am Ort (nur Summoner's Rift).
- **Siegchance** (eigener Reiter): geschätzte Siegchance beider Teams über das Spiel, mit den Kills (●) und Toden (✕) der gewählten
  Champions (vorgewählt: man selbst; je Team ein Schalter „Ganzes Team“ neben der Teamüberschrift). Neben den Zoom-Knöpfen schalten „Gold-Differenz“ (Standard an, zweite Achse rechts) und „Siegchance geglättet“ (Wert je Minute ohne die Sprünge der Ereignisse) weitere Linien; „geglättet“ ersetzt die Auswahl der Champions und Teams, ein Klick darauf schaltet es wieder ab. Flaggen markieren Drache (D), Baron (B), Inhibitor (I) und ACE (A). Zoomen per Mausrad oder ＋/−, gezoomt durch Ziehen verschieben, „Alles“ setzt zurück. In der **Timeline** unter „Ereignisse“ steht rechts, wie viel jedes Ereignis gebracht hat, und über jedem Kampf die Summe bis eine Minute
  nach dem letzten Kill. Geschätzt wird aus Gold, Erfahrung, Türmen, Inhibitoren, Drachen, Baron und der Zeit, die tote Spieler
  fehlen, dazu das Scaling der Champions: Steht es gleich, ist das Team mit den später stärkeren Picks vorn. Gold von Top und Support zählt etwas weniger, ein einzelner sehr reicher Spieler etwas mehr, und je länger das Spiel nach Minute 25 dauert, desto weniger entscheidet ein Goldvorsprung (gemessen an rund 150.000 Ranked-Spielen ab Emerald). Shutdown-Gold macht einen Kill mehr wert (Tooltip am Wert), die Drachenseele steckt im
  Wert des vierten Drachen. Früher gespeicherte Timelines werden dafür beim Öffnen einmal neu geladen. Nur für gewertete Spiele mit Lanes, nicht in Swiftplay, ARAM, URF und Arena. Auf die
  Wertung hat das keinen Einfluss.

Die Timeline lädt bei gewerteten Spielen mit Lanes (nicht Swiftplay) beim ersten Aufklappen mit, sonst erst in einem Reiter, der sie braucht. Ohne API-Key gehen nur gespeicherte.
