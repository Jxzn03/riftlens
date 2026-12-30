# RiftLens – Summoner-Tab: eigene Konten

Ergänzt [`nutzung-summoner.md`](nutzung-summoner.md). Eigene Konten werden nur lokal gespeichert (`settings.properties`).

## Meine Konten

„Als mein Konto festlegen“ merkt sich das abgefragte Konto lokal (`settings.properties`). Mehrere
Konten sind möglich (bis zu 10, z. B. Haupt- und Zweitkonto): einfach jedes Konto abfragen und festlegen. Sie stehen dann
als erste Schnellzugriffe unter der Suche, das Live-Spiel hat je Konto einen Knopf, und der Draft-Tab zeigt in der Karte
„Deine Bilanz“ die Spiele aller eigenen Konten zusammen. „Nicht mehr mein Konto“ entfernt das angezeigte Konto wieder.

## Alle meine Konten

Ab zwei eigenen Konten steht unter der Suche der Knopf „Alle meine Konten“. Er zeigt Übersicht,
Champions, Spielstil, Evaluation, Rekorde und Mastery Points über alle eigenen Konten zusammen: Matches und Mitspieler aus den gespeicherten
Spielen (auch ohne API-Key), jedes Match mit seinem Konto. Mit aktivierter Riot-API kommen die Ränge je Konto und die
Meisterschaft dazu (Punkte zusammengezählt, Stufe vom stärksten Konto); bremst Riots Rate-Limit, erscheinen beide sofort
mit dem Stand der letzten Abfrage. Neue Spiele erscheinen erst, wenn ein Konto
einzeln abgefragt wurde; die Kontonamen oben führen direkt dorthin. Die Auswahl bleibt wie eine normale Suche nach einem
Neustart erhalten. Das Live-Spiel gibt es nur je Konto.

## Deine Bilanz im Draft

Mit festgelegtem eigenen Konto zeigt der Draft-Tab deine Bilanz gegen deinen direkten Lane-Gegner an zwei Stellen:

- **Am Platz des Gegners** auf deiner Rolle steht unter dem Namen „Deine Bilanz 5:7“; beim Überfahren listet der Tooltip alle deine
  Champions gegen ihn mit ihrer Bilanz (z. B. „Zaahen: 3:1“). Deine Rolle kommt aus „Das bin ich“ im geladenen Draft (hat Vorrang vor dem Client-Abgleich), sonst
  aus dem Client-Abgleich (dein Platz), sonst aus der unter „Beste Picks“ gewählten Rolle fürs eigene Team. Die Bilanz bleibt auch nach allen Picks und nach dem Ende der
  Champion-Auswahl stehen, solange dein Champion auf dem Brett ist. Das Archiv speichert deine Rolle mit, ein
  geladener Draft zeigt die Bilanz also wieder an deinem Lane-Gegner. Ist deine Rolle unbekannt (z. B. ältere
  Einträge ohne gespeicherte Rolle), steht sie an jedem Gegner. Ist dein Champion bekannt (Client-Abgleich oder dein
  Pick auf deiner Rolle), folgt in Klammern deine Bilanz mit genau diesem Champion gegen den Gegner, z. B.
  „Deine Bilanz 7:2 (0:0)“, wenn du das Duell noch nie gespielt hast. Ganz ohne Spiele gegen den Gegner steht nur
  „Deine Bilanz –“.
- **In „Beste Picks“** (nur für dein Team) zeigt jeder Vorschlag „Du 4:1“, deine Bilanz mit diesem Champion gegen den
  Gegner auf seiner Rolle; die Tabelle „Weitere Picks“ hat dafür die sortierbare Spalte „Du“. Ist deine Rolle bekannt,
  gilt das nur für sie.

Die Draft-Option **„Bilanz rollenunabhängig“** (Optionen im Draft-Tab, Standard aus) hebt die Beschränkung auf deine Rolle
auf: Deine Bilanz steht dann an jedem Gegner auf dem Brett und an den Vorschlägen jeder Rolle (gegen den Gegner auf
der Rolle des Vorschlags). Dann zählen auch Spiele, in denen der Gegner auf einer anderen Position stand als du; dafür
speichert die Match-Historie je neuem 5-gegen-5-Spiel die fünf Gegner-Champions (nur Champions, ca. 20 Byte je Match).
Ältere gespeicherte Spiele werden bei der nächsten Abfrage im Summoner-Tab (mit Riot-API, bis zur gewählten Matchanzahl) automatisch neu geladen; bis dahin
zählen sie nur gegen den Lane-Gegner. Das Nachladen kann bei vielen Spielen etwas dauern (Riot-Drosselung). Der Schalter ändert nur die Ansicht und bleibt wie die anderen Draft-Optionen über Neustarts erhalten; ein Tag in der
Bereichszeile zeigt, dass er an ist.

Die Werte stammen nur aus den gespeicherten
Matches deines Kontos (neue Spiele kommen mit der nächsten Abfrage im Summoner-Tab dazu); der Draft fragt dafür weder
Riot noch den League-Client ab und zeigt keine Daten anderer Spieler.
