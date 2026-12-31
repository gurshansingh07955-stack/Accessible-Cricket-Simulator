package com.cricketsim.logic

import java.util.Random

/**
 * Patch 693: the turn of a season - the same club, a year older, and a new set of fixtures.
 *
 * WHY THIS EXISTS. Ending a season used to start the next one with the squad the club was born with, so a coach who stayed five years coached the same
 * eleven at the same ages for ever. A coach's career is a career because the men change under him: the young ones get better, the old ones get slower, and
 * the ones who have had enough leave the game and are replaced. That is exactly what [CareerInternational.evolved] already does for the player's career,
 * so this reuses it rather than writing a second set of ageing rules - one set of rules for the whole game, and the same names and the same retirements.
 *
 * WHAT IT DOES, in order: takes his club's squad as the season he has just finished left it, evolves it by one year, makes the next season's three
 * competitions through [CoachSeason.newSeason], and puts the evolved squad into his club in each of them. The other clubs are made fresh, which is what
 * a state league is: the clubs around him change as much as his does.
 *
 * WHAT HE HEARS. One line, with the numbers in it: how many came in, how many left the game, how many improved and how many slipped. Nothing is guessed
 * and nothing is hidden - the same squad page then lists every man with his ratings, so he can see the change for himself.
 */
object CoachRollover {

    /** The next season's competitions and the one line he hears about his squad. Null when there is no season to carry over. */
    data class Rollover(val states: List<TournamentState>, val line: String)

    fun nextSeason(coach: CoachProfile, previous: List<TournamentState>, random: Random = Random()): Rollover? {
        val first = previous.firstOrNull() ?: return null
        val before: Team? = first.teams.firstOrNull { it.id == first.userTeamId }
        val made = CoachSeason.newSeason(coach, CoachSeason.clubs(coach, random)) ?: return null
        if (before == null) return Rollover(made, "A new season, with a squad the club has made for you.")

        // One year older, exactly as the player's career ages a side: the young improve, the old slip, and the veterans are replaced.
        val after = CareerInternational.evolved(before, coach.seasonNumber, protectId = null, nameCountry = coach.country)
        val carried = made.map { state ->
            state.copy(teams = state.teams.map { t -> if (t.id == state.userTeamId) after.copy(id = t.id, name = t.name) else t })
        }
        return Rollover(carried, changeLine(before, after))
    }

    /** What happened to the squad, in one spoken line with the numbers in it. */
    fun changeLine(before: Team, after: Team): String {
        val oldIds = before.players.map { it.id }.toSet()
        val newIds = after.players.map { it.id }.toSet()
        val cameIn = after.players.count { it.id !in oldIds }
        val left = before.players.count { it.id !in newIds }
        var up = 0
        var down = 0
        after.players.forEach { p ->
            val was = before.players.firstOrNull { it.id == p.id } ?: return@forEach
            when {
                p.battingRating > was.battingRating || p.bowlingRating > was.bowlingRating -> up++
                p.battingRating < was.battingRating || p.bowlingRating < was.bowlingRating -> down++
            }
        }
        val parts = ArrayList<String>()
        if (cameIn > 0) parts.add(if (cameIn == 1) "one new player has come in" else "$cameIn new players have come in")
        if (left > 0) parts.add(if (left == 1) "one has left the game" else "$left have left the game")
        if (up > 0) parts.add(if (up == 1) "one has improved" else "$up have improved")
        if (down > 0) parts.add(if (down == 1) "one has slipped" else "$down have slipped")
        val squad = if (parts.isEmpty()) "the same squad, a year older" else parts.joinToString(", ")
        return "A new season: $squad. Your squad page lists every man and his ratings."
    }
}
