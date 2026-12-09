# RiftLens – Summoner-Tab: Champions, Empfehlungen, Spielstil, Mastery, Live-Spiel

Teil der Nutzer-Doku zum Summoner-Tab ([`nutzung-summoner.md`](nutzung-summoner.md)). Sortieren, Modus-Filter und
Auswertungsfenster gelten wie dort beschrieben.

- **Champions:** „Meine Champions“ und „Gegnerische Champions“ wie bei op.gg mit Gespielt (Siege/Niederlagen, Winrate),
  KDA mit Kill-Beteiligung, Schaden
  pro Minute und Schadensanteil, Wards (Vision Score, Control Wards, platziert/zerstört), CS, Gold und Mehrfachkills. Der
  Pfeil vor einem Champion klappt die Matchups auf: deine Bilanz gegen jeden Lane-Gegner (z. B. Talon gegen Taliyah 0:2)
  bzw. bei einem Gegner-Champion deine Champions gegen ihn. Lane-Gegner ist der Spieler des anderen Teams auf derselben
  Position; ARAM, Arena, URF und ähnliche Modi haben keinen, deshalb steht bei „Gegnerische Champions“, in wie vielen
  Spielen ein Lane-Gegner bekannt ist; aufgeklappt steht je Champion, wie viele seiner Spiele ohne Lane-Gegner waren
  (z. B. „Arena 7, ARURF 4“). Die OP-Wertung ist ein eigenes Verfahren von op.gg und fehlt.
- **Empfohlene Champions** (Bereich Champions, dritter Knopf neben „Meine“ und „Gegnerische Champions“): kaum gespielte Champions deiner Haupt- und Nebenposition, gewichtet nach
  Stärke laut Lolalytics, Nähe zu deinen Champions (ähnliche Klassen wie die, die du viel und erfolgreich spielst), Meisterschaft und Bann-Druck; höchstens drei derselben Klasse, mit
  den Kennzeichen „Haupt-/Nebenposition passt“, „Spielstil passt“, „Neu für dich“ bzw. „Schon vertraut“, „Starker Pick #n“ und „Geringer
  Bann-Druck“. Genutzt werden nur Lolalytics-Tierlisten, die schon im Cache liegen; fehlt die Liste deiner Hauptposition,
  steht dort ein Hinweis (einmal im Champions-Tab den Rollenfilter wählen). Bei einem eigenen Konto zählen die gespeicherten Spiele deiner
  übrigen Konten mit (halb gewichtet, ohne neue Abfrage): Was du auf dem Zweitkonto spielst, gilt nicht als neu. Bei
  fremden Spielern zählen nur deren eigene Spiele.
  Dazu kommen drei **empfohlene Bans** (rot, „B“): starke Lane-Gegner deiner Hauptposition laut Lolalytics, verstärkt
  durch deine Bilanz gegen sie (z. B. „Deine Bilanz 0:4“) und ihre Bannrate; mehr Spiele mit klar negativer Bilanz wiegen schwerer (3:8 vor 0:3).
  Gegner mit negativer Bilanz erscheinen nie als Pick, Bans nie unter den Picks, eigene
  Champions nie als Bann. Neun Picks und drei Bans füllen zwei Reihen.
- **Spielstil:** Spiele, Winrate, KDA, Kill-Beteiligung, Gesamtspielzeit und Ø Spiellänge; Vergleich der letzten 20 Spiele
  mit der ganzen Auswahl; blaue und rote Seite; Spiele je Wochentag (Balkenhöhe, Farbe = Winrate); Spiele je Stunde (drei Stunden um die aktuelle
  Uhrzeit und alle 24 Stunden als Farbstreifen); Champion-Pool und -Fokus (Anteil der drei meistgespielten) und
  Leistungsmetriken (Schaden, Gold, CS und Sicht pro Minute, Control Wards, Solo-Kills, Mehrfachkills).
- **Mastery Points:** die sieben höchsten Champions (aufklappen zeigt alle; bei Suche alle Treffer) des Kontos mit Stufe, Punkten, Fortschritt zur nächsten Stufe, Noten der laufenden
  Saison-Meilensteine und zuletzt gespielt; sortierbar nach Punkten (Standard, wie op.gg), Stufe, zuletzt gespielt oder
  Name, mit Suche.
- **Live-Spiel:** Beim Wechsel auf diesen Bereich wird das laufende Spiel des gerade angezeigten Summoners einmal
  abgefragt, danach nur per Knopf („… neu abfragen“, je eigenem Konto oder eine andere Riot-ID). Es gibt kein
  regelmäßiges Nachladen.
  Angezeigt werden je Team Name, Champion, Beschwörerzauber, Rang (Solo/Duo mit LP und Saison-Winrate, Flex) und die
  Banns. Ein Klick auf einen Namen fragt dessen Profil ab (wie im Match-Verlauf: die letzten 20 Matches, „Zurück zu …“
  führt zurück). Die Champion-Winrate steht beim eigenen Konto sofort da (aus den gespeicherten Matches), bei anderen Spielern
  lädt „Champion-WR laden“ deren letzte 20 Ranked-Spiele. Spiele gegen KI liefert die Riot-API nicht.
