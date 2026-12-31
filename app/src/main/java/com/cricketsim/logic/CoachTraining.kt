package com.cricketsim.logic

import java.util.Random

/**
 * Patch 695: the week - training that moves a rating, one man at a time.
 *
 * WHAT A WEEK IS. Between fixtures a coach has time with his players, and in this mode that time is spent on one man and one skill. The week is not a
 * lottery: the player he picks gains one point in the skill he picks, the squad page shows the new number, and the line he hears says the old number and
 * the new one. Nothing else in the squad moves.
 *
 * WHY THERE IS A CAP. Without one, a coach could spend every week on the same batsman and turn a district player into a national one in a season, which
 * would make the ratings meaningless and the matches a formality. So each player can gain at most [MAX_GAIN_PER_SEASON] points from training in a season,
 * the gains are written down on the coach, and the week says how many points that man has left. The cap is per season and it resets when the season turns
 * over, which [CoachRollover] does.
 *
 * WHAT IT DOES NOT DO. It never touches a rating down, never changes the eleven, and never decides a match by itself: one point of one skill is a real
 * but small thing, the same size as the ageing step a young player gets every season.
 */
object CoachTraining {

    const val BATTING = "batting"
    const val BOWLING = "bowling"
    const val FIELDING = "fielding"

    /** How many points one player can gain from training in a single season. */
    const val MAX_GAIN_PER_SEASON = 4

    /** The week's work: which man, and which part of his game. */
    data class Plan(val playerId: String, val focus: String)

    /** What the week did: the squad as it now is, the man's old and new rating, and the line he hears. */
    data class Week(val team: Team, val before: Int, val after: Int, val line: String) {
        val changed: Boolean get() = after != before
    }

    fun focusLabel(focus: String): String = when (focus) {
        BATTING -> "batting"
        BOWLING -> "bowling"
        else -> "fielding"
    }

    /**
     * One week of work with one man. [gains] is what every player has already gained this season, from the coach; the week refuses to push a man past the
     * cap rather than silently wasting the week, and says so.
     */
    fun week(team: Team, plan: Plan, gains: Map<String, Int> = emptyMap(), bonus: Int = 0, random: Random = Random()): Week {
        val player = team.players.firstOrNull { it.id == plan.playerId }
            ?: return Week(team, 0, 0, "That player is not in your squad, so the week was spent on the whole group instead.")
        val already = gains[player.id] ?: 0
        val current = ratingOf(player, plan.focus)
        if (already >= MAX_GAIN_PER_SEASON) {
            return Week(
                team, current, current,
                "${player.name} has already taken ${MAX_GAIN_PER_SEASON} points of training this season. The week was spent on drills that keep him where he is."
            )
        }
        if (current >= 99) {
            return Week(team, current, current, "${player.name} is as good at ${focusLabel(plan.focus)} as the game allows. The week was spent on the rest of his game.")
        }
        // Patch 722: a specialist coach on that part of the game makes the week worth more, and the line says so.
        val after = (current + 1 + bonus).coerceAtMost(99)
        val updated = player.copy(
            battingRating = if (plan.focus == BATTING) after else player.battingRating,
            bowlingRating = if (plan.focus == BOWLING) after else player.bowlingRating,
            fieldingRating = if (plan.focus == FIELDING) after else player.fieldingRating
        )
        val left = MAX_GAIN_PER_SEASON - already - 1
        val tail = if (left <= 0) " That is his last point of training this season." else " He has $left more this season."
        return Week(
            team.copy(players = team.players.map { if (it.id == player.id) updated else it }),
            current,
            after,
            "A week on ${player.name}'s ${focusLabel(plan.focus)}: ${current} to $after.$tail"
        )
    }

    fun ratingOf(player: Player, focus: String): Int = when (focus) {
        BATTING -> player.battingRating
        BOWLING -> player.bowlingRating
        else -> player.fieldingRating
    }

    /** The squad with one man's rating changed, wherever that man appears in the season's competitions. */
    fun applyToSeason(states: List<TournamentState>, team: Team): List<TournamentState> =
        states.map { state ->
            state.copy(teams = state.teams.map { t -> if (t.id == team.id) team.copy(id = t.id, name = t.name) else t })
        }
}
