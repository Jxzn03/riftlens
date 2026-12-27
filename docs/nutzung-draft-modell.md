# RiftLens – Draft: Rechenmodell und Daten

Ergänzt [`nutzung-draft.md`](nutzung-draft.md) (Draft-Tab im Detail).

## Rechenmodell

Es folgt [DraftGap](https://github.com/vigovlugt/draftgap) (MIT-Lizenz): Winrates werden zu Rating-Punkten, Champions,
Synergien (Duos) und Matchups addieren sich. Kleine Stichproben werden zur Erwartung hin geglättet. Abweichungen:

- Die Glättung richtet sich je Rollenpaar nach der gemessenen Streuung echter Effekte. Lane-Matchups und das
  Botlane-Duo zählen schon bei wenigen Spielen, Duos über die Map erst bei sehr vielen. Außer bei den
  Lane-Matchups Top und Mid wird zusätzlich stärker geglättet, weil sich Effekte nur zum Teil auf andere Spiele
  übertragen (getestet auf getrennten Spielen anderer Rang-Bereiche). Einen Regler „Risiko“ gibt es nicht:
  Messungen zeigten, dass eine pauschal andere Stärke der Glättung die Schätzung verschlechtert.
- **Ähnliche Champions einrechnen** (Option, Standard an, wirkt nur bei Emerald+): Hat ein Duo oder Matchup wenige
  Spiele, wird es zu dem Ergebnis gezogen, das ähnliche Champions erwarten lassen, statt zu „keine Besonderheit“.
  Außerdem wird die Champion-Winrate berichtigt, wo die eigene Seite sie überschätzt. Die Zahlen dafür stammen aus
  Lolalytics und liegen dem Programm bei; neue Champions laufen ohne dieses Vorwissen. An getrennten Ranked-Spielen sagt
  der Draft damit Siege etwas besser voraus. Ausgeschaltet und in anderen Rang-Bereichen gilt nur die Glättung oben.
- Die Champion-Winrate wird auch bei „30 Tage“ zum Durchschnitt hin geglättet. Bei „letzter Patch“ wird sie so stark
  zum 30-Tage-Wert gezogen, wie sich Champions zwischen Patches tatsächlich verschieben (aus den Daten geschätzt).

## Bewertung der Vorschläge

- „Bester Pick“ heißt: höchste erwartete Winrate mit den bisher bekannten Picks. Spätere Antworten des Gegners und
  die Beherrschung des Champions fließen nicht ein, deine eigene Übung nur mit „Mastery einrechnen“.
- Champions auf Nebenrollen können wegen ihrer spezialisierten Spieler hoch stehen. Dagegen hilft standardmäßig die
  Mindest-Pickrate; mit „Seltene Picks zeigen“ gilt stattdessen der Filter **Mindestspiele** (beides neben „Optionen“). Sein Standard **Auto** richtet sich nach der Spielmenge des Rang-Bereichs und
  entspricht in Emerald+ etwa DraftGaps Standard.
- Auch bei „ab 0 Spiele“ braucht ein Vorschlag mindestens ein Spiel auf seiner Rolle.

## Datenbeschaffung

- Champion-Winrates folgen dem gewählten Zeitraum, Matchups und Synergien kommen immer aus 30 Tagen.
- Jeder gewählte Champion kostet bis zu zwei Abrufe: seine Build-Seite und, je Team für höchstens vier Champions,
  die Team-Werte. Zusätze: [Lane-Verlauf](nutzung-lane.md).
- Die Team-Werte stehen nicht in der Seite. Dafür nutzt das Tool die **nicht dokumentierte** Schnittstelle
  `a1.lolalytics.com/mega/`, die auch die Website im Browser verwendet. Es gelten dieselbe Drosselung und derselbe
  Cache.
- Schlägt eine Quelle fehl, erscheint ein Hinweis, ihr Beitrag fehlt und sie wird 10 Minuten lang nicht erneut
  angefragt. Ändert Lolalytics die Schnittstelle, fehlen die Synergien, bis der Client angepasst ist.
