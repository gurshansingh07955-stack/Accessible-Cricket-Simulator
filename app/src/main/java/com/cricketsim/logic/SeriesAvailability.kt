package com.cricketsim.logic

/**
 * Patch 614: who is unavailable for the rest of a series, and for how long.
 *
 * The record lives in the tournament itself (TournamentState.unavailable): player id to the number of this series' matches
 * he misses. Nothing follows a player into another competition, nothing is written on the player, and when the series ends
 * the record goes with it, because it was only ever part of that tournament's state.
 *
 * An unavailable man is simply not picked: he is taken out of the squad before the eleven is chosen, and if that leaves
 * fewer than eleven the side plays a man short, the way it already does inside a match when a man pulls up.
 */
object SeriesAvailability {

    /** How many of this series' matches he misses; 0 when he is available. */
    fun matchesOut(state: TournamentState, playerId: String): Int = state.unavailable?.get(playerId) ?: 0

    /** The squad without the men who are unavailable for this match. */
    fun available(squad: Team, state: TournamentState): Team {
        if (state.unavailable.isNullOrEmpty()) return squad
        val fit = squad.players.filter { matchesOut(state, it.id) == 0 }
        if (fit.isEmpty()) return squad
        return squad.copy(players = fit)
    }

    /** He is hurt in this series: out for [matches] of its matches. */
    fun note(state: TournamentState, playerId: String, matches: Int): TournamentState {
        if (matches <= 0) return state
        return state.copy(unavailable = (state.unavailable ?: emptyMap()) + (playerId to matches))
    }

    /** One match of the series has been played: everyone on the list misses one fewer, and a man who is back is dropped. */
    fun afterMatch(state: TournamentState): TournamentState {
        val list = state.unavailable
        if (list.isNullOrEmpty()) return state
        val left = list.mapValues { (_, n) -> n - 1 }.filterValues { it > 0 }
        return state.copy(unavailable = left)
    }
}
