# RiftLens – Draft: Lane-Verlauf

Ergänzt [`nutzung-draft.md`](nutzung-draft.md).

Der Abschnitt **Lane-Verlauf** in der Draft-Analyse zeigt, auf welchem Level du in deinem Matchup vorne oder hinten liegst. Die
Draft-Analyse öffnet sich einmal je Draft von selbst, sobald dein Champion und dein Lane-Gegner feststehen (dessen Rolle mit mindestens 80 % Sicherheit), aber nur aus
„Beste Picks“ heraus und nicht bei geladenen Archiv-Drafts. Deine Lane steht aufgeklappt oben, jede Lane lässt sich per Klick
auf ihre Zeile auf- und zuklappen. Ein Klick auf ein Champion-Icon in der Zeile öffnet dessen Match-Statistik auf dieser Rolle. Deine Lane ist in jedem Draft
wieder offen, auch in geladenen.
Deine Rolle kommt aus dem Client-Abgleich, dem geladenen Draft oder der Rolle unter „Beste Picks“.

**Aufbau:** In der Zeile steht, wer vorne liegt; der Balken zwischen den Champions schlägt zu dem Team aus, das bis Minute 14 öfter vorne ist (voll ab 65 %). Aufgeklappt steht links „Das Wichtigste“ mit OP.GG und im Jungle den Clear-Zeiten,
rechts die Diagramme „Level-Vergleich“ (je Level, wie oft du vorne liegst, darunter Minute und durchschnittlicher Goldabstand), „Spieldauer“ und „Scaling“ (nicht im 2 gegen 2). Unten folgen Werte und Empfehlungen.

**Für dein Spiel:** Empfohlene Spielweise aus Verlauf, 1 gegen 1 und Spieldauer zusammen. Das ist eine Regel aus diesen Werten, keine
eigens gemessene Vorhersage.

**Drei getrennte Werte**, keiner davon ändert Siegchance oder Vorschläge:
- **Lane-Verlauf:** Chance, mit Gold und Erfahrung vorne zu liegen, je Level und bei Minute 14, dazu der durchschnittliche
  Abstand (Erfahrung zählt mit 0,6 Gold je Punkt).
  Auch die schon feststehenden Champions auf den anderen Lanes zählen etwas mit, beim ADC vor allem die beiden Supports. Der Wert
  kann sich deshalb im Lauf des Drafts noch leicht verschieben. Im 2 gegen 2 zählen nur die vier Champions der Botlane.
- **Kampfstärke 1 gegen 1:** Anteil der Solo-Kills, die du in diesem Duell holst (Level 1–5, 6–8, 9–11); grün über, rot unter 50 %.
  Gezählt sind nur Kills bis Minute 15; wer im Lategame stärker ist, zeigt „Spieldauer“.
- **Spielgewinn:** Winrate des Matchups laut Lolalytics.

**Scaling** zeigt beide Champions je Level über das ganze Spiel: wie viele Punkte Siegchance sie je Minute mehr oder weniger bringen als ein
durchschnittlicher Champion ihrer Rolle, wenn es ausgeglichen steht. Das gilt allgemein, nicht nur für dieses Matchup. Werte:
[Machine LoLing](https://machineloling.com/2026/12/04/the-math-behind-scaling-2026-edition/), Patch 16.18 bis 16.23, ab Level 13 zur Hälfte mit eigenen Ranked-Spielen gemischt; seltene Picks nur aus eigenen Ranked-Spielen, gestützt auf Lolalytics-Winraten. Im 2 gegen 2 steht es bei „Nur ADC“ und
„Nur Support“. Siegchance und Vorschläge des Drafts ändert es nicht.

**Scaling der Teams** (Draft-Analyse, „Profil der Teams“) zeigt aus denselben Werten in den Zeitabschnitten des Spieldauer-Diagramms, wessen Picks bei
ausgeglichenem Stand im Vorteil sind, sobald auf beiden Seiten Champions stehen; graue Säulen gelten als ausgeglichen. Die Zeile **Scaling** der Gesamteinschätzung fasst
das zusammen: wer in welchen Minuten stärker ist.

**Spieldauer** zeigt ab Minute 15, welchem der beiden Champions kurze oder lange Spiele mehr liegen. Im 2 gegen 2 ist es das Mittel der beiden Duelle.

**Botlane:** Stehen alle vier Champions fest, rechnet die Karte 2 gegen 2; daneben wählst du „Nur ADC“ oder „Nur Support“. Ist das deine Rolle, öffnet sich gleich dein eigenes Duell. Ein Klick auf einen Champion lässt ihn weg (er zählt dann
als durchschnittlicher Champion), so siehst du etwa deinen Support allein gegen beide Gegner.

**Jungle:** Statt einer Lane zeigt die Karte das Duell der Jungler und die Bestzeiten für den ersten Full Clear mit Route und
Video aus der öffentlichen Tabelle „Jungle Clear Compilation“. Fehlt ein Champion in der laufenden Saison, wird seine Zeit aus
einer älteren umgerechnet und gekennzeichnet. Unter 5 Sekunden Abstand gelten beide als gleich schnell.

**Runen, Skills, Start:** Runen, Skill-Reihenfolge und Startitems aus Spielen genau dieses Matchups (Lolalytics, 30 Tage). Eine
Abweichung vom Standard erscheint nur, wenn sie nach Abzug des Zufalls noch mindestens 1 Prozentpunkt bringt. Dafür lädt die
App für deine und jede aufgeklappte Lane die Lolalytics-Seite „X gegen Y“, mit denselben
[Abrufregeln](nutzung.md#statistiken-lolalytics) wie die Statistiken.

**Nebenrunen:** Basis ist die übliche Seite. Eine Nebenrune wird nur ersetzt, wenn die andere gegen diesen Gegner klar öfter gewählt wird, der Zweitbaum
wechselt nur als Ganzes. Bei wenigen Spielen bleibt der Standard stehen.

**Runenseite:** Lolalytics nennt je Matchup nur zwei fertige Seiten. Gehört der empfohlene Keystone zu keiner davon, ergänzt die App die
meistgespielten Runen je Reihe; der Zweitbaum ist dann eine Näherung (Hinweis im Tooltip von „Runen“).

**Hervorhebung:** Was vom Standard abweicht, ist bei Runen, Skills, Start und Items umrandet bzw. farbig; hinter „statt“ steht das Übliche.

**Items:** der übliche Build (Boots und fünf Items), angepasst an deinen Lane-Gegner und die übrigen Champions beider Teams. Getauscht wird nur, wenn dort eindeutig etwas anderes gekauft wird als sonst. „Gegen X öfter“ zeigt Items, die nicht schon im Build stehen, mit mindestens 5 Prozentpunkten höherer Kaufrate als gegen alle Gegner, etwa „83 % statt 64 %“. Für Runen steht dasselbe direkt neben der Runenseite.

Passt ein anderes Item besser zu allen bisher gewählten Gegnern, steht es umrandet im Build und hinter „statt“, was es ersetzt. Der Tooltip nennt
die Gegner als Grund, etwa Mortal Reminder wegen Soraka oder Mercurial Scimitar wegen Malzahar. Das ändert sich mit jedem Pick. Die Werte dafür sind aus rund 180.000 Ranked-Spielen
ab Emerald geschätzt und lösen keinen zusätzlichen Abruf aus.

**Situativ:** höchstens zwei sonst seltene Items, die dein Champion gegen solche Gegner mindestens doppelt so oft kauft, etwa Randuin's Omen auf Yone Mid
gegen Crit-Champions oder Mercurial Scimitar gegen Zoe. Sie ersetzen nichts im Build und erscheinen nur bei Champions, die das Item in solchen Spielen
wirklich kaufen. Daneben stehen die Gegner, wegen denen es passt.

Alle diese Werte sind Kaufraten, kein Beleg für mehr Siege: Die Winrates einzelner Items unterscheiden sich je Matchup nicht messbar vom Zufall.

**OP.GG:** Einschätzung und englischer Tipp kommen vom öffentlichen MCP-Server von OP.GG, gesendet werden nur Rolle und die beiden
Champions; im 2 gegen 2 stehen die Tipps für ADC und Support einzeln da. Sobald die Rollen feststehen, lädt
die App die Tipps aller Lanes im Voraus (nicht bei geladenen Drafts); sie bleiben 7 Tage gespeichert, ältere erscheinen sofort und werden im Hintergrund erneuert. Abschalten: **Optionen** → „Lane-Einschätzung von OP.GG laden“. Widerspricht OP.GG dem eigenen Modell, steht
„Quellen uneins“ unter „Das Wichtigste“: Solche Lanes waren in der Prüfung ein Münzwurf. In der Zeile steht dann „Offen“ statt
„Leicht vorne“ oder „Leicht hinten“ (auch statt „Klar …“), und „Für dein Spiel“ rät zu einer vorsichtigeren Spielweise. Prozentwerte und Diagramme
bleiben gleich. Bei zugeklappten Lanes gilt das erst, wenn die Einschätzung geladen ist. Das 2 gegen 2 der Botlane bleibt davon unberührt. Nennt die Gesamteinschätzung eine solche Lane als stärkste oder schwächste,
steht auch dort „Offen“ davor.

**Genauigkeit:** Das Modell ist an rund 151.000 Matches (fast alle fremde Ranked-Matches ab Emerald aus EUW, NA, Korea und Vietnam) geeicht und an europäischen geprüft. Wo es jemanden klar vorne sieht, lag dieser in 64 bis 72 % der geprüften
Spiele wirklich vorne. Ein einzelnes Spiel schwankt aber um rund 1.500 Gold, deshalb sind die meisten Lanes nur leicht verschoben. Auf der
Mid-Lane ist die Vorhersage am schwächsten, und 1 gegen 1 trifft sie in 58 % der Fälle den Sieger.
