package com.leaguetool.summoner;

/** Den abgefragten Summoner gibt es nicht (Riot-ID unbekannt oder kein LoL-Konto in der Region). */
public final class SummonerNotFoundException extends RuntimeException {

    SummonerNotFoundException(String message) {
        super(message);
    }
}
