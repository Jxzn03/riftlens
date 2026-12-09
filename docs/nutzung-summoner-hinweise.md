# RiftLens – Summoner-Tab: Hinweise zu Abruf und Speicher

Teil der Nutzer-Doku zum Summoner-Tab ([`nutzung-summoner.md`](nutzung-summoner.md)).

- Winrates beziehen sich auf die abgerufenen Matches, Remakes zählen nicht mit.
- Riot liefert höchstens 100 Match-IDs je Aufruf; größere Mengen werden seitenweise geholt.
- Je Spieler liegt eine gzip-Datei `cache/_global/riot/history/<puuid>.json.gz` mit der eigenen Zeile je Match, dem
  Lane-Gegner, den Teamkollegen (PUUID, Riot-ID) und bei 5 gegen 5 den fünf Gegner-Champions (nur Champions, für die
  Bilanz im Draft), höchstens 1200 Matches je Spieler. Weitere Abfragen laden nur neue Spiele. Matches aus älteren
  Versionen (ohne Lane-Gegner oder ohne Gegner-Champions) werden bei der nächsten Abfrage einmal neu geladen.
- Die Teilnehmer eines Matches liegen getrennt davon je Match in `cache/_global/riot/participants/<matchId>.json.gz`
  (rund 2 KB). Neue Spiele bringen sie ohne zusätzliche Anfrage mit; ältere Spiele laden sie beim ersten Aufklappen
  mit einer Anfrage nach. Ohne API-Key lassen sich nur schon gespeicherte Matches aufklappen. Beide Ordner sind
  begrenzt (Teilnehmer 5000 Matches, Historien 40 Spieler, eigene Konten bleiben immer):
  [`nutzung-speicher.md`](nutzung-speicher.md).
- Mit einem Dev- oder Personal-Key gelten 100 Anfragen in 2 Minuten. Der erste Abruf dauert dadurch bei 500 Matches
  etwa 10, bei 1000 etwa 20 Minuten; für 1000 erscheint ein eigener Warnhinweis. Die Anzeige schätzt die Restzeit.
  Zwischendurch wird gespeichert, ein Abbruch verliert nichts. Riot hält Matches nur etwa zwei Jahre vor.
- Live-Spiel: etwa 12 Anfragen (Spiel und Rang je Spieler), die Champion-Winrate eines anderen Spielers bis zu 21.
