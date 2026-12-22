# RiftLens – Summoner-Tab: Hinweise zu Abruf und Speicher

Teil der Nutzer-Doku zum Summoner-Tab ([`nutzung-summoner.md`](nutzung-summoner.md)).

- Winrates beziehen sich auf die abgerufenen Matches, Remakes zählen nicht mit.
- Riot liefert höchstens 100 Match-IDs je Aufruf; größere Mengen werden seitenweise geholt.
- Je Spieler liegt eine gzip-Datei `cache/_global/riot/history/<puuid>.json.gz` mit der eigenen Zeile je Match, dem
  Lane-Gegner, den Teamkollegen (PUUID, Riot-ID) und bei 5 gegen 5 den fünf Gegner-Champions (nur Champions, für die
  Bilanz im Draft), höchstens 1200 Matches je Spieler. Weitere Abfragen laden nur neue Spiele. Matches aus älteren
  Versionen (z. B. ohne Casts je Taste oder Drachen und Barons für die Rekorde) werden einmal neu geladen, sobald eine Abfrage sie mit ihrer
  Matchanzahl erreicht; bei vielen Spielen dauert das mit einem Dev-Key lange (siehe unten).
- Die Teilnehmer eines Matches liegen getrennt davon je Match in `cache/_global/riot/participants/<matchId>.json.gz`
  (rund 3,5 KB). Neue Spiele bringen sie ohne zusätzliche Anfrage mit; ältere Spiele laden sie beim ersten Aufklappen
  mit einer Anfrage nach. Ohne API-Key lassen sich nur schon gespeicherte Matches aufklappen. Beide Ordner sind
  begrenzt (Teilnehmer 5000 Matches, Historien 40 Spieler, eigene Konten bleiben immer):
  [`nutzung-speicher.md`](nutzung-speicher.md).
- Die Timeline eines Matches kostet einmal eine Anfrage: beim ersten Aufklappen (Zeitpunkte für
  die Rekorde, Spielstand für die Wertung) und bei eigenen Konten und Favoriten für die neuesten 20 Spiele nach der
  Abfrage im Hintergrund, beides nur bei gewerteten Spielen mit Lanes (nicht Swiftplay); sonst erst in einem Reiter,
  der sie braucht (z. B. „Timeline“ oder „Build“). Ungefragt wird dafür nie auf das Rate-Limit gewartet. Sie liegt dann in
  `cache/_global/riot/timeline/<matchId>.json.gz` (höchstens 500 Matches), die Zeitpunkte dauerhaft bei den Teilnehmern.
- Mit einem Dev- oder Personal-Key gelten 100 Anfragen in 2 Minuten. Der erste Abruf dauert dadurch bei 500 Matches
  etwa 10, bei 1000 etwa 20 Minuten; für 1000 erscheint ein eigener Warnhinweis. Die Anzeige schätzt die Restzeit.
  Zwischendurch wird gespeichert, ein Abbruch verliert nichts. Riot hält Matches nur etwa zwei Jahre vor.
- Live-Spiel: etwa 12 Anfragen (Spiel und Rang je Spieler), die Champion-Winrate eines anderen Spielers bis zu 21.
