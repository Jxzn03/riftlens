# RiftLens – Summoner-Tab (Riot-API)

Ergänzt [`nutzung.md`](nutzung.md). Alle Daten kommen über die offizielle Riot-API; der League-Client wird dafür nicht
abgefragt. Aufbau und Kennzahlen orientieren sich an op.gg, gerechnet wird aber selbst aus den abgerufenen Matches.

**Eingabe:** Riot-ID (`Name#TAG`), Region und Anzahl der Matches (20, 50, 100, 200, 300, 500 oder 1000; Remakes werden durch ältere Spiele ersetzt, damit so viele gewertete Spiele zusammenkommen). Die Anzahl bestimmt, wie weit neu geladen wird: Schon gespeicherte ältere Matches des Spielers werden immer mit angezeigt, auch bei 20. Ein API-Key in den
Optionen ist nötig, und die Riot-Abfragen müssen in den Einstellungen aktiviert sein (Standard: aus). Die Region ist
standardmäßig `EUW1`. Schlägt eine Abfrage fehl, steht unter dem Fehler eine Anleitung für einen neuen Dev-Key.
Der zuletzt gesuchte Summoner wird mit Matchanzahl und Auswertungsfenster gespeichert (`ui-state.json`) und nach
einem Neustart beim ersten Öffnen des Tabs einmal neu abgefragt; bereits geladene Matches kommen dabei aus dem Cache.
Unter der Suche stehen die zuletzt gesuchten Summoner (bis zu 8) zum schnellen Neuabfragen; das ✕ neben einem Eintrag
entfernt ihn aus der Liste (gespeicherte Matches bleiben erhalten).
**Favoriten:** Der Stern neben einem Eintrag (oder **Als Favorit** im Profilkopf) merkt einen Spieler, ohne ihn als
eigenes Konto festzulegen. Favoriten stehen mit gefülltem Stern vor der letzten Suche, zählen nicht zu den 8 Plätzen
und fallen nie heraus (bis zu 30, nur lokal in `ui-state.json`). Ihre gespeicherten Matches räumt die App wie bei eigenen
Konten nie automatisch weg. Ein Klick auf den gefüllten Stern entfernt den Favoriten;
der Spieler steht dann wieder vorn in der letzten Suche. Zur Matchup-Bilanz im Draft zählen weiter nur eigene Konten.
Während neue Matches laden, zeigen die Fortschrittskarte im Tab und die Statusleiste unten (auch in anderen Tabs) den
Stand mit **Abbrechen**: Das Laden endet, angezeigt werden die bis dahin geladenen Matches. Sie bleiben gespeichert,
die nächste Abfrage lädt nur den Rest. Bremst Riots Rate-Limit (Dev-Key: 100 Anfragen in 2 Minuten) das Laden spürbar,
zeigen Karte und Statusleiste das in Gelb mit der Wartezeit („Riot-Rate-Limit erreicht: … weiter in ca. 1:24 Min.“).
Das gilt auch, bevor die Matches laden (Profil-Abfrage, Klick auf einen Spieler, Live-Spiel): Die Statusleiste zählt
die Wartezeit herunter. **Abbrechen** beendet alle wartenden Anfragen, danach wird nichts nachgeladen.
Ist ein schon einmal abgefragter Summoner gespeichert (ab Version mit dieser Funktion), erscheint er im Rate-Limit sofort aus dem Cache (gelber Hinweis mit
Stand; Ränge und Mastery Points von der letzten Abfrage, keine neuen Matches). „Neu abfragen“ lädt dann doch bei Riot.
Eine neue Suche während einer laufenden Abfrage bricht diese ab.

**Eigene Konten** (Haupt- und Zweitkonten, „Alle meine Konten“, deine Bilanz im Draft):
[`nutzung-summoner-konten.md`](nutzung-summoner-konten.md).

## Bereiche

Alle Tabellen lassen sich per Klick auf einen Spaltenkopf sortieren (zweiter Klick dreht die Richtung, dritter stellt die ursprüngliche Reihenfolge wieder her); die Champion-Tabellen zeigen vorne die Platznummer. Bei „Meine Champions“ sind die Matchups des Champions auf Platz 1 aufgeklappt, bis du selbst auf- oder zuklappst.

Ein Klick auf einen Spielmodus filtert Übersicht, Champions, Spielstil und Rekorde; mehrere Modi lassen sich zusammen wählen und
werden addiert, „Alle“ hebt die Auswahl auf. „Summoner's Rift“ fasst alle Spiele mit direktem Lane-Gegner zusammen,
egal in welcher Queue (Ranked, Normal, Swiftplay, Custom Games …). Danach folgen Modi ohne Lane (ARURF, Arena,
ARAM …) und dann die einzelnen Summoner's-Rift-Modi. „Summoner's Rift“ schaltet diese Rift-Modi mit an und beim
erneuten Klick wieder aus; wird danach ein einzelner Rift-Modus abgewählt, verliert „Summoner's Rift“ seine Markierung. Rechts daneben begrenzt „Auswertung“ die
Rechnung auf die letzten 10, 20, 30, 50 … Spiele dieser Auswahl (z. B. 50 abgerufen, nur die letzten 20 ausgewertet).
Angeboten werden nur Stufen unter der vorhandenen Spielzahl, Remakes zählen nicht mit. Die Einstellung bleibt für weitere
Abfragen erhalten; abgerufen und gespeichert werden weiter alle Matches, die Karte „Spielmodi“ zählt alle.
In der Übersicht steht daneben der Filter **Champion**: Er grenzt die Kacheln oben und „Letzte Matches“ auf einen Champion
ein, die übrigen Karten bleiben bei der ganzen Auswahl. Die Kachel **Ø Wertung** ist das Mittel der Wertungen dieser
Spiele und nennt, für wie viele eine vorliegt. Alle Rollen sind auf dasselbe Niveau umgerechnet,
damit Schnitte vergleichbar sind: Üblich ist 5,4, bei Jungle-Spielen ist es genau das Mittel der angezeigten Wertungen.
„±“ zeigt, wie weit der Schnitt bei so wenigen Spielen allein durch Zufall abweichen kann. Sie beschreibt nur die gezeigten Spiele und ist kein Rang.

- **Übersicht:** Ränge, meistgespielte Champions mit Anteil an den Spielen, Winrate, KDA und CS/Min, häufige Mitspieler, Spielmodi, Rollen, die
  sieben höchsten Mastery Points (aufklappen: erst 20 weitere, dann alle) und der Match-Verlauf (zuerst 50 Spiele, „weitere anzeigen“ und „Alle anzeigen“ laden den
  Rest). Jede Zeile zeigt die eigene Wertung mit
  Platz bzw. MVP/ACE („–“ ohne gespeicherte Werte). In der Titelzeile lässt sich die Liste sortieren: neueste, älteste,
  beste KDA, höchster Schaden, meist getankt. Ein Klick auf ein Match (oder den Pfeil rechts) klappt alle Teilnehmer auf: beide Teams (Arena: Duos nach
  Platzierung) mit Ergebnis, Kills, Gold, Zielen und Bans, je Spieler Champion-Stufe, Spells, Runen, KDA mit
  Kill-Beteiligung, Schaden an Champions (Balken), CS je Minute, Gold, Vision und Items, dazu weitere Reiter
  ([`nutzung-summoner-match.md`](nutzung-summoner-match.md)). Ein Klick auf einen Namen
  fragt dessen Profil ab (mit seiner aktuellen Riot-ID, auch nach einer Umbenennung), dabei immer nur die letzten
  20 Matches, egal welche Anzahl gewählt ist (gilt auch für Namen unter „Häufige Mitspieler“); „Zurück zu …“ über dem Profil
  führt zum vorher angezeigten (bis zu 5 Profile, jedes nur einmal). Die Zurück-Liste entsteht nur über solche Klicks auf Spieler; eine normale Abfrage (Suche, zuletzt gesuchte, eigene Konten) beginnt ohne sie.
  Ganz unten unter „Letzte Matches“ lädt „Weitere … Matches laden“ ältere Spiele bei Riot nach: erst bis 50, dann bis
  100 Matches (Modus-Filter und Zurück-Liste bleiben dabei erhalten). Der Knopf fehlt, wenn Riot keine älteren Spiele hat.
- **Champions, Empfohlene Champions, Spielstil, Rekorde, Mastery Points, Live-Spiel:**
  [`nutzung-summoner-bereiche.md`](nutzung-summoner-bereiche.md).

**Häufige Mitspieler (Duo):** Riot meldet keine Premades. Als Mitspieler gilt, wer in der Auswahl mindestens dreimal im
eigenen Team war (Arena: im selben Zweierteam). Angezeigt werden Spiele und Winrate zusammen; die eigene Winrate in den
übrigen Spielen und die Differenz stehen im Hinweis über der Winrate. Ein Klick auf den Namen fragt diesen Spieler ab.

## Hinweise

Abruf, Anfragen und Speicherorte: [`nutzung-summoner-hinweise.md`](nutzung-summoner-hinweise.md).
