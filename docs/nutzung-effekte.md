# RiftLens – Effekte im Simulator

Ergänzt [`nutzung-simulator.md`](nutzung-simulator.md).

Im Simulator unter „Stapel“, „Buffs and Test Values“ und „Werte“:

- **Item-Stacks:** Dark Seal und Mejai's (Glory), Blackfire Torch (brennende Ziele), Yun Tal (gesammelte Krit-Chance) und
  Black Cleaver (Carve-Stacks auf dem Ziel) stellt man per Regler ein (Start: 0).
- **Bedingte Item-Effekte:** Zu Items mit Bedingungen (z. B. Jak'Sho, Force of Nature, Riftmaker, Hubris, Terminus,
  Rod of Ages, gesammeltes Mana oder Leben, Elixiere) gibt es Regler oder Schalter (Start: aus). Elixiere im Build
  wirken erst mit dem Schalter.
- **Item-Schaden:** Spellblades, Zusatzschaden je Angriff, Auslöser und Aktive stehen als eigene Zeilen in der
  Werte-Tabelle (ohne Abklingzeiten, kein Schaden pro Sekunde). Anteile am Leben des Ziels brauchen ein Ziel.
- **Runen:** Stapel, Schalter, Schaden und Heilung der Keystones und Nebenrunen zählen ebenso, soweit sie Werte,
  Schaden oder Heilung ändern. Cut Down, Coup de Grace und Last Stand richten sich von selbst nach dem
  Leben, lassen sich aber auch selbst einstellen.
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
- **Zauber, Drachen und Baron:** aufklappbar je Seite: Ignite, Barrier und Heal (höchstens zwei),
  Drachen (höchstens 4 aus 3 Arten, nur die Rift-Art mehrfach; die Seele folgt daraus), Baron und Ältester Drache mit Spielminute. Die Werte stammen aus dem Wiki und ziehen
  beim Patchwechsel nicht nach.
- **Am Ziel:** Neben Autoangriff und den Treffern stehen die Werte am eingestellten Gegner, mit
  Durchdringung, Black Cleaver, Lord Dominik's und Schadensverstärkungen. Unter „Fähigkeiten“ kommt je Schadenswert die Zeile „am Ziel“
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

## Im Kampf

- Item-Effekte wiederholen sich nach der Abklingzeit des Wikis, Runen-Schaden (z. B. Electrocute, Comet) nach der
  des Spieltexts; Summon Aery ist mit 2 s angenommen. Passiven ohne Angriffs-Takt und Ignite zählen einmal.
- Fähigkeiten zählen mit ihrer Gesamt- bzw. ersten Schadenszeile.
- Alle übrigen Annahmen: [`nutzung-simulator.md`](nutzung-simulator.md).

Die Zahlen dieser Effekte liest das Programm aus den Wiki-Daten und folgt damit jedem Patch. Findet es eine nach
einem Patch nicht mehr, rechnet es mit dem bisherigen Wert und nennt das Item unter „Item-Effekte für Patch … geprüft“
als „Wiki-Zahlen nicht bestätigt“.
