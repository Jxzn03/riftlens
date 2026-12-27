# RiftLens – Effekte im Build-Rechner

Ergänzt [`nutzung-items.md`](nutzung-items.md).

Im Champion-Detail unter „Werte mit Build“ (Passiven-Regler und Ziel auch im Tab „Abilities“):

- **Item-Stacks:** Dark Seal und Mejai's (Glory), Blackfire Torch (brennende Ziele), Yun Tal (gesammelte Krit-Chance) und
  Black Cleaver (Carve-Stacks auf dem Ziel) stellt man per Regler ein (Start: 0).
- **Bedingte Item-Effekte:** Zu Items mit Bedingungen (z. B. Jak'Sho, Force of Nature, Riftmaker, Hubris, Terminus,
  Rod of Ages, gesammeltes Mana oder Leben, Elixiere) gibt es Regler oder Schalter (Start: aus). Elixiere im Build
  wirken erst mit dem Schalter.
- **Item-Schaden:** Spellblades, Zusatzschaden je Angriff, Auslöser und Aktive stehen als eigene Zeilen in der
  Werte-Tabelle (ohne Abklingzeiten, kein Schaden pro Sekunde). Anteile am Leben des Ziels brauchen ein Ziel.
- **Runen:** Stapel, Schalter, Schaden und Heilung der Keystones und Nebenrunen zählen ebenso, soweit sie Werte,
  Schaden oder Heilung ändern. Verstärkungen wie Cut Down oder Coup de Grace schaltet man selbst ein; sie prüfen das
  Ziel nicht.
  Alles Übrige steht als eigene Zeile darunter: Gold, Sicht, Mana, Schadensminderung, Turmschaden und Abklingzeiten
  (z. B. Presence of Mind, Bone Plating, Demolish, Cash Back). Das Item-Tempo von Cosmic Insight verkürzt die
  Item-Abklingzeiten in der Kampf-Rechnung.
- **Weitere Item- und Champion-Effekte:** Schilde, Heilung, Verlangsamungen, Schadensminderung und Rückschaden stehen
  als eigene Zeilen.
- **Begleiter:** Naafiri, Zyra, Yorick und Heimerdinger zeigen den Schaden ihrer Begleiter je Angriff. Er zählt nicht in
  die Kampf-Rechnung, weil offen ist, wie lange sie treffen.
- **Gnar und Smolder:** „Mega Gnar“ ist ein Regler (Grundwerte und Fähigkeiten der großen Form). Smolders
  Dragon-Practice-Stacks erhöhen Q, W und E (alle Geschosse auf ein Ziel).
- **Jungle-Begleiter:** Liegt das Start-Item im Build, erscheint der Buff der entwickelten Stufe.
- **Zauber, Drachen und Baron:** aufklappbar unter „Werte mit Build“: Ignite, Barrier und Heal (höchstens zwei),
  Drachen (höchstens 4 aus 3 Arten, nur die Rift-Art mehrfach; die Seele folgt daraus), Baron und Ältester Drache mit Spielminute. Die Werte stammen aus dem Wiki und ziehen
  beim Patchwechsel nicht nach.
- **Gegen Ziel rechnen:** Leben, aktuelles Leben in %, Bonus-Leben, Rüstung und Magieresistenz eines Gegners (Start: aus). Dann stehen neben
  Autoangriff und den Treffern die Werte am Ziel, mit
  Durchdringung, Black Cleaver, Lord Dominik's und Schadensverstärkungen. Im Reiter „Abilities“ kommt je Schadenswert die Zeile „am Ziel“
  dazu, samt Anteilen am maximalen, aktuellen, fehlenden oder Bonus-Leben des Ziels. Für Stapel in Fähigkeitswerten (Kindred, Cho'Gath,
  Aurelion Sol, Mel, Nasus) erscheint ein eigener Regler. Mischschaden wird nach Schadensarten aufgeteilt.
- **Passiven:** Dauerhafte Grund-Passiven (z. B. Rammus, Jhin, Nasus) wirken von selbst und werden genannt.
  Bedingte oder gestapelte Passiven (z. B. Veigar, Thresh, Darius) und Passiven auf Fähigkeiten (z. B. Pantheon R,
  Mordekaiser E) haben einen Regler (Standard: aus). Die Zahlen kommen aus dem Wiki; hat sich dort ein Satz so
  geändert, dass er nicht mehr lesbar ist, steht es dabei und die Passive zählt nicht. Neue Passiven erscheinen nicht
  von selbst. Bei Kindred und Cho'Gath gilt der Regler für Marken bzw. Feast-Stacks zugleich für die Fähigkeiten;
  der Rang von Feast richtet sich nach dem Level (6, 11, 16). Aurelion Sols Sternenstaub ändert nur Fähigkeiten.
  Aktive Buffs (Singed R, Elise W, Briar W, Kindred Q, Bel'Veths R) zählen per Regler. Zusatzschaden je Angriff
  (Janna, Rumble) und Nilahs Heilung stehen als eigene Zeilen in der Werte-Tabelle.

## Passiven-Schaden, Heilung und Schilde

In der Werte-Tabelle stehen als eigene Zeilen der Schaden der Champion-Passiven (z. B. Aatrox, Fiora, Gwen) sowie
Heilung und Schilde aus Items und Runen (z. B. Locket, Redemption, Sterak's, Guardian), jeweils mit Heil- und
Schildstärke. Bei Fähigkeiten kommt dafür die Zeile „mit Heil-/Schildstärke“ dazu. Ob eine Passive bereit ist oder
das Ziel die Bedingung erfüllt, wird nicht geprüft. Besonderer Angriff: Graves (alle
Schrotkugeln), Yone (Stahl und Azakana im Wechsel), Yunara und Zeri; Yasuo und Yone haben doppelte Krit-Chance. Bei
Aphelios (Regler Hauptwaffe und Chakrams:
Fähigkeit, Angriff, Calibrum-Marke, Severum-Heilung). Bei Kayn wählt der Regler Form Rhaast (Q, R, Heilung) oder
Shadow Assassin.

## Kampf über mehrere Sekunden

Der Regler „Kampfdauer“ (Start: aus) ergänzt Schaden aus Angriffen, aus Items, Runen und Passiven, aus Fähigkeiten,
die Summe und den Schaden pro Sekunde. Das ist eine Schätzung mit diesen Annahmen:

- Alles trifft; Laufwege, Wirkzeiten und Mana bleiben außen vor. Angriffe folgen dem Angriffstempo.
- Jede Fähigkeit wirkt sofort und dann nach jeder Abklingzeit (mit Haste), mit ihrer Gesamt- bzw. ersten
  Schadenszeile; unter 1 s Abklingzeit nur einmal.
- Ränge je Level: Reihenfolge der geladenen Champion-Statistik, ohne sie Q vor W vor E und R auf 6, 11, 16. Mit
  „Ränge selbst wählen“ legst du sie je Champion fest, nur so, wie es das Level erlaubt.
- Item-Effekte wiederholen sich nach der Abklingzeit des Wikis. Runen-Schaden (z. B. Electrocute, Comet) wiederholt sich nach der Abklingzeit
  des Spieltexts; Summon Aery ist mit 2 s angenommen. Passiven ohne Angriffs-Takt und Ignite zählen einmal.
- Die Werte bleiben über den Kampf gleich, auch Anteile am Leben des Ziels.

Die Zahlen dieser Effekte liest das Programm aus den Wiki-Daten und folgt damit jedem Patch. Findet es eine nach
einem Patch nicht mehr, rechnet es mit dem bisherigen Wert und nennt das Item unter „Item-Effekte für Patch … geprüft“
als „Wiki-Zahlen nicht bestätigt“.
