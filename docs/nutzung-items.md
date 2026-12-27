# RiftLens – Items-Tab

Ergänzt [`nutzung.md`](nutzung.md).

## Item-Liste

Die Suche findet Items nach Name und Kategorie (z. B. „boots“), ohne auf Groß- und Kleinschreibung zu achten.
„support“ findet die Support-Items (World Atlas mit allen Stufen und Endstufen).
„Nur fertige Items“ blendet Boots, Support-Items und Jungle-Pets aus. Die Spalten „Goldwert“ und „Effizienz“ zeigen den
Goldwert der Stats und die Goldeffizienz (siehe unten; grün ab 100 %). Eine eigene Kategorien-Spalte gibt es nicht,
sortieren lässt sich nach Kategorie über den Knopf „Kategorie“ (erneut klicken kehrt die Richtung um). Die Spalte
„Stats“ zeigt die Werte eines Items
getrennt von den Kategorien. Sie lässt sich nach einem Stat filtern und sortieren, mit Filter nach dessen Wert, sonst
nach der Anzahl der Stats. Die Stat-Namen folgen der eingestellten Data-Dragon-Sprache.

## Build-Rechner

Unter der Liste steht der Build-Rechner. Er bearbeitet denselben Build wie die linke Seite im
[Simulator](nutzung-simulator.md) (bei mehreren Varianten die gewählte); was an einer Stelle geändert wird, gilt auch an
der anderen.

- **Champion und Rolle:** Ein gewählter Champion bekommt seine übliche Rolle, beide lassen sich ändern.
- **Items:** über „+“, per Ziehen aus der Liste oder dem Baupfad oder im Detail über „In den Build“. Passt ein Item nicht
  (z. B. schon Boots im Build, falsche Rolle, kein Platz frei), steht der Grund auf dem Knopf bzw. in der Auswahl.
  Ein Klick auf ein Item im Build zeigt seine Details, Ziehen ordnet um, Ziehen auf die Liste oder das × entfernt.
- Dazu Gold, Summe der Werte, nicht verrechnete Angaben und die Runenseite.

## Baupfad, Goldwert und Goldeffizienz

Im Detail eines Items zeigt „Baut aus“ den Baupfad wie im Spiel als Baum von oben nach unten bis zu den Basis-Items, je Item mit Gesamtpreis. Der Tooltip
einer Komponente nennt den Namen und in Klammern die Stats in Kurzform (mit „Show Advanced Tooltips“ auch Preis und Kombinationskosten), ein Klick öffnet
sie; das betrachtete Item oben hat keinen Tooltip. Darunter stehen der Goldwert der Stats und die Goldeffizienz
(Goldwert ÷ Preis, Passiven nicht eingerechnet). Der Goldwert je Stat-Einheit wird wie im League-Wiki aus den
Komponenten abgeleitet: aus dem billigsten Basis-Item mit nur diesem Stat (z. B. Long Sword für Angriffsschaden),
sonst per Abzug aus dem billigsten gebauten Item, bei dem nur dieser Stat fehlt (Ausnahme wie im Wiki: prozentuales Lauftempo ist der Durchschnitt über alle Komponenten mit diesem Stat); mit „Show Advanced Tooltips“ nennt ein Tooltip die Quelle. Stats
ohne solche Komponente (z. B. kritischer Schaden) bleiben unbewertet. Die Werte folgen so jedem Patch ohne Abruf.

Immer aktive Passiven, die sich in Stats umrechnen lassen, zählen zusätzlich als „Goldwert inkl. Passiven“, unter der
Annahme, dass man nur dieses Item besitzt, wie das Wiki bei Rabadon's Deathcap (130 AP × 30 % = +39 AP, 96,57 %).
Bezug sind die Stats des Items selbst (z. B. Warmog's: Leben des Items, Awe: Mana des Items, Endless Hunger: Wert für
Nahkämpfer). Die Spalten „Goldwert“ und „Effizienz“ der Liste enthalten diese Passiven. Passiven mit Bedingungen,
Stacks, Champion-Bezug (Sterak's, Swiftmarch) oder Haste nur für einzelne Fähigkeiten bleiben unbewertet.

Unter „Werte und Beschreibung“ steht bei jeder Passive und Aktive die Abklingzeit laut League-Wiki (Feld `cd` von
`Module:ItemData` oder „… second cooldown“ im Wiki-Text), z. B. Spellblade 1,5 s. Ohne Wiki-Zugriff fehlt sie.
Leere Platzhalter aus Data Dragon wie „Lifeline (0s)“, „ACTIVE (0s)“ oder „Item Health (0)“ werden ausgeblendet und
die Abklingzeit aus dem Wiki eingesetzt (bei Heartsteel „30 s je Ziel“).

## Stapel, Effekte, Ziel und Trefferschäden

Siehe [`nutzung-effekte.md`](nutzung-effekte.md).
