# Ranglisten und Farben der Match-Statistik

Teil von [nutzung.md](nutzung.md), Champions-Tab.

**Scaling je Level** (Säulen in der Übersicht, grün über und rot unter dem Durchschnitt): wie viele Punkte Siegchance der Champion je Minute mehr oder weniger bringt als ein durchschnittlicher Champion seiner
Rolle, wenn das Spiel ausgeglichen steht. Das Kennzeichen nennt den stärksten Abschnitt (Early Game, Midgame, Lategame oder gleichmäßig).
Werte von [Machine LoLing](https://machineloling.com/2026/12/04/the-math-behind-scaling-2026-edition/), Patch 16.18 bis 16.23, aus Grafiken
abgelesen, ab Level 13 zur Hälfte mit Kurven aus rund 160.000 eigenen Ranked-Spielen gemischt; Level 1 bis 3 sind ungenauer. Auf Top geht die Kurve bis Level 20, auf den anderen Rollen bis 18.
Seltene Picks haben eine Kurve aus 140.000 eigenen Ranked-Spielen (ab 30 Spielen des Champions, gestützt auf Lolalytics-Winraten), die Box weist darauf hin. Die Box funktioniert auch ohne Lolalytics.


- Ranglisten berücksichtigen nur Einträge mit mindestens 1 % der Spiele des Champions, damit keine Nischen-Builds
  aus ohnehin gewonnenen Spielen oben stehen.
- Core-Builds mit denselben zwei Items in derselben Reihenfolge zählen als ein Build, egal mit welchen Boots (gezeigt
  mit den häufigsten Boots). Ausgewählt wird möglichst je ein Build pro erstem Item, damit verschiedene Starts
  sichtbar sind; angezeigt werden sie nach Rang.
  Builds mit drei Items ohne Boots zählen zu ihren ersten beiden Items, weil sie nur in weit fortgeschrittenen Spielen
  entstehen und sonst zu weit oben stünden.
- „Erstes Item“ und „Zweites Item“ zeigen je sechs Items in zwei Spalten, ohne Boots.
- **Builds zu einem ersten Item:** Ein Klick auf ein Item in „Erstes Item“ filtert Core-Build, „Zweites Item“ und Boots
  auf Builds, die damit beginnen. Die farbige Zahl (z. B. „+1.4“) ist der Abstand in Prozentpunkten zum Durchschnitt
  aller Builds mit diesem ersten Item. Ausgegraut ist, was in unter 2 % dieser Spiele (oder unter 100) vorkommt. Ein
  zweiter Klick oder „Filter“ hebt die Auswahl auf. Items ohne gespeicherte Builds sind nicht anklickbar.
  Bei „Zweites Item“ ist diese Grenze auf alle Spiele mit dem Item als zweitem Item hochgerechnet, weil den Builds bei
  seltenen Items mehr Spiele fehlen (ab 300 gemessenen Spielen). „Items nach dem Core-Build“ gilt weiter für alle Spiele, nur ohne das
  gewählte erste Item (ohne Filter: ohne das erste Item des obersten Core-Builds). Zweite Items stehen dort auch, wenn
  sie oft erst als drittes bis fünftes Item gekauft werden.
- „Selten, aber stark“ (schmale Reihe unter den acht häufigsten späten Items): bis zu vier seltenere Items, deren Winrate klar über dem
  Durchschnitt derselben Itemplätze (ohne Mejai's) liegt. Nötig sind 300 Spiele und auch nach Abzug der statistischen Unsicherheit
  mindestens 1 Prozentpunkt; die grüne Zahl ist der Abstand, darüber steht die Pickrate (Winrate im Tooltip bei „Show Advanced Tooltips“). Gibt es keine solchen Items, fehlt die Reihe. Es sind
  Hinweise auf einzelne Items, keine kompletten Builds: Manche werden vor allem in gut laufenden Spielen gekauft.
- Core-Build und „Zweites Item“ zählen nur Spiele, in denen diese Items fertig wurden, und liegen deshalb im Schnitt
  über der Winrate des Champions. Die Zahlen sind die gemessenen Werte; die Farben rechnen diesen Abstand heraus.
- Mejai's Soulstealer ist als „Snowballing“ markiert und ausgegraut: Es wird meist nur mit Vorsprung gekauft, seine
  Winrate ist dadurch überhöht. Es steht hinter den übrigen Items und nimmt keinen Platz im Core-Build.
  Für Rabadon's Deathcap gilt dasselbe, aber nur als zweites Item; als erstes oder spätes Item zählt es normal.
- Der Core-Build zeigt immer vier verschiedene Builds nach Rang. Der meistgespielte ist immer dabei: an seinem Rang oder,
  falls er nicht unter den ersten vier steht, statt des vierten, unabhängig von der
  Winrate (Markierung „Meistgespielt“).
- Boots und Startitems zeigen sechs Einträge in zwei Spalten, Beschwörerzauber drei (z. B. beim Jungler auch Smite +
  Ignite). Freie Plätze füllen die häufigsten Einträge unter der Mindest-Stichprobe, deutlich ausgegraut.
- Runenseiten: Lolalytics nennt je Seite nur die Werte des Keystones. Die Winrate ist deshalb aus den einzelnen Runen
  und Shards geschätzt (die drei Shards zählen zusammen so viel wie eine Rune), die Spiele sind die kleinste
  Spielzahl davon. Winrate und Spiele jeder Rune stehen im Tooltip ihres Icons.
- Die dritte Zeile ist eine Empfehlung: die meistgespielte Seite, in der einzelne Runen oder Shards durch eine klar
  bessere Wahl derselben Reihe ersetzt sind. Keystone und Bäume bleiben gleich. Dort steht die geschätzte Winrate, in
  Klammern der Unterschied zur meistgespielten Seite in Prozentpunkten, z. B. „53.36 % (+0.38 %)“. Ausgetauschte Runen
  sind umrandet, ebenso ausgetauschte Shards; was ersetzt wurde, zeigt der Tooltip bei „Show Advanced Tooltips“. Gleicht
  die Empfehlung einer der beiden anderen Seiten, entfällt sie.
- Die Skillung zeigt Level 1–15 aus der besten kompletten Skillung laut Lolalytics; Level 16–18 sind aus der besten
  Max-Reihenfolge ergänzt. Jede Fähigkeit hat eine Zeile, die Zahl im Feld ist das Level; ergänzte Level sind nur umrandet.
- Die Überschrift von „Items nach dem Core-Build“ nennt die durchschnittliche Kaufminute auf den Itemplätzen 3–5
  (z. B. „⌀ Min. 29“). Späte Items haben hohe Winrates vor allem, weil sie erst in gut laufenden Spielen gekauft
  werden.
- Skill-Reihenfolgen (Max) unter 5 % Pickrate sind leicht ausgegraut; an der Sortierung ändert das nichts.
- Einträge mit einer Winrate unter 48,5 % sind leicht ausgegraut, bei hoher Pickrate (ab 15 %) nur schwach.
- Spalte „Stärke“, Counters, Pairing und Pool-Analyse der Favoriten: [`nutzung-pool.md`](nutzung-pool.md).
- Grün oder Rot bei Winrates: mindestens 1 Punkt über bzw. mehr als 1 Punkt unter dem Durchschnitt des gewählten
  Datensatzes.
