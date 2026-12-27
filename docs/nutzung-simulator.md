# RiftLens – Simulator

Ergänzt [`nutzung.md`](nutzung.md). Der Tab **Simulator** ist die zentrale Stelle für Builds: links dein Setup, rechts
der Gegner, dazwischen das Ergebnis. Jede Änderung rechnet sofort neu. Die Spieldaten kommen aus Wiki und Data Dragon,
die üblichen Werte eines Champions (Skill-Reihenfolge, Runen und Items des Gegners) von Lolalytics.

## Setup je Seite

Offen stehen nur Champion, Rolle, Level, Items und Runen. Alles Weitere liegt in drei zugeklappten Zeilen, die rechts
ihren Stand nennen (z. B. „1 von 6 aktiv“).

- **Champion und Rolle:** Ein neuer Champion behält bei dir Items und Runen (beim Gegner kommen seine üblichen, siehe
  „Ergebnis“), setzt aber Ränge und Passiven zurück. Seine übliche Rolle (erste Position laut
  League-Client, aus dem Wiki) ist gleich eingestellt und lässt sich ändern. Die Rolle
  gilt nur hier, nicht im Champions-Tab.
- **Level:** 1 bis 18, mit der Rolle Top bis 20. Auf 19 und 20 wachsen nur die Grundwerte; Skillpunkte, Runen,
  Items und Passiven bleiben beim Stand von Level 18.
- **Items:** „+“ öffnet die Auswahl (Suche nach Name oder Kategorie, Filter nach Werten, rechts
  Werte und Passiven des Items unter der Maus; Enter nimmt das erste passende), ein Klick auf ein
  Item im Build zeigt es, das × entfernt es. Items lassen sich auf einen anderen Platz ziehen; Boots stehen immer vorn, beim
  ADC auf dem eigenen Platz darunter. Denselben Build bearbeitet auch der Build-Rechner im Items-Tab. Boots, Support-Item, Jungle-Pet und jedes fertige Item passen je nur einmal hinein. Die Rolle ändert:
  - **ADC:** 6 normale Items, Boots auf einem festen 7. Platz.
  - **Mid:** Boots werden aufgewertet; aufgewertete Boots gibt es nur hier.
  - **Support:** World Atlas und Runic Compass werden zu Bounty of Worlds. Solange kein Champion gewählt ist, stellt ein Support-Item Support ein.
  - **Jungle:** Nur hier passt ein Jungle-Pet in den Build.
- **Runen:** Ein Klick auf die Runenreihe öffnet die Runenseite mit Shards und dem, was jede Rune einrechnet; die Details der angeklickten Rune stehen daneben. Unter
  „Stapel“ öffnet ein Klick auf die Rune ihre Details. Eine Seite aus der Match-Statistik kommt per
  „In den Simulator“ samt Champion, Rolle und Skill-Reihenfolge herein.
- **Ränge:** automatisch nach der übernommenen Skill-Reihenfolge, sonst Q vor W vor E, oder von Hand.
- **Stapel:** eine Liste für Items, Runen und Passiven, nur was zum Setup gehört. Bei Conqueror, Lethal Tempo, Black
  Cleaver, Guinsoo's Rageblade und Spear of Shojin ist der Regler der Startwert, sie wachsen im Kampf weiter. Coup de
  Grace, Cut Down, Last Stand und Overlord's Bloodmail stehen auf „Auto“ und richten sich nach dem Leben; Coup de
  Grace und Cut Down lassen sich auf „An“ oder „Aus“ stellen, Last Stand und Bloodmail auf „Eigener Wert“.
- **Buffs and Test Values:** Leben zu Beginn, Baron (Bonus steigt bis Minute 40), Elder Drake, Drachen,
  Beschwörerzauber (höchstens zwei) und freie Zuschläge (z. B. 20 Haste mehr); „Reset all“ leert den Abschnitt.

Unter jedem aktiven Buff, Testwert und Stapel steht grün, was er gerade bringt, dahinter in Gold der Goldwert des
Stats (wie im Items-Tab; ohne Goldpreis keiner). Bei Stapeln kommt sein Schaden in diesem Kampf dazu, mit Kill als DPS
und gewonnene Zeit (beim Gegner nur im Duell).

Der Gegner ist ein **Dummy** (Squishy, Bruiser, Tank oder eigene Werte) oder ein **Champion** mit eigenem Setup.
„+“ neben „Ich“ kopiert deinen Build, bis zu drei lassen sich gegen denselben Gegner vergleichen. Das Menü mit den drei
Punkten speichert und lädt Setups, kopiert dein Setup zum Gegner, tauscht die Seiten oder leert eine Seite. Bis zu 30
Setups werden gespeichert, danach ersetzt ein neues das älteste.

## Ergebnis

- **Kampf:** *Combo* spielt eine Abfolge (z. B. `E Q AA R`) und wartet dabei auf Zauber- und Abklingzeiten. *Dauer* greift
  die ganze Zeit an, der Gegner steckt nur ein. Im *Duell* kämpfen beide, bis einer stirbt oder die Zeit um ist; wer
  nicht beginnt, startet eine halbe Sekunde später. Stirbt ein Ziel, auch der Dummy, endet der Kampf dort. Dazu Schaden
  und DPS, Leben im Verlauf und die größten Schadensquellen; jeder einzelne Schritt lässt sich aufklappen.
- **Werte:** Summe je Seite, daneben klein Basis auf dem Level + Setup; der höhere Wert ist grün. Der Pfeil darunter
  („Alle Werte“) zeigt auch Nebensächliches. Darunter stehen die Effekte beider Seiten nebeneinander; grün wird dort
  nur, was bei beiden eine einzelne Zahl in derselben Einheit ist.
- **Basiswerte:** Werte ohne Items und Runen (Level 1, Zuwachs, eingestelltes Level) und eine Tabelle über alle Level,
  je Seite; aus dem LoL-Wiki, ohne Wiki aus Data Dragon. Ein Gegner ist dafür nicht nötig.
- **Übliche Werte (Lolalytics, wie im Champions-Tab):** Die Skill-Reihenfolge gilt für beide Seiten nach Champion und
  Rolle. Ein neu gewählter Gegner bekommt außerdem die meistgespielten Runen, den Core-Build und die Boots; bei einem
  Rollenwechsel neu, solange du Runen bzw. Items nicht selbst geändert hast. Ränge von Hand gehen immer vor. Es gelten
  Zeitraum, Server und Rang-Bereich wie bei den Statistiken; ist Lolalytics nicht erreichbar oder abgeschaltet,
  erscheint ein Hinweis und du stellst selbst ein.
- **Fähigkeiten:** Schaden, Schaden am Ziel und Abklingzeit auf dem eingestellten Rang; ein Klick zeigt alle Ränge. Die Abklingzeiten
  der Beschwörerzauber stehen auch ohne gewählten Champion da.
- **Level-Verlauf:** derselbe Kampf auf Level 1 bis 18, mit einem Toplaner bis 20.

## Was die Rechnung annimmt

Es ist eine Schätzung: Alles trifft, ohne Laufwege, Kontrolleffekte und Ausweichen. Bereite Fähigkeiten kommen vor
Angriffen, die mit dem meisten Schaden zuerst. Im Kampf wirken Lebensraub, Omnivampir, Conqueror-Heilung, Regeneration,
Lifeline-Schilde sowie Barrier und Heal unter 30 % Leben, Bone Plating, Frozen Heart, Randuin's Omen und Grievous Wounds.
Reicht das Mana nicht, steht ein Hinweis da, gerechnet wird weiter. Was fehlt, steht unter „Schätzung“ am Ende des Kampfs. Ohne Wiki
fehlt der Schaden der Fähigkeiten, Werte und Angriffe gehen weiter. Einzelne Effekte: [`nutzung-effekte.md`](nutzung-effekte.md).
