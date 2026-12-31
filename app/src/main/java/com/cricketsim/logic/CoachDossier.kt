package com.cricketsim.logic

/**
 * Patch 701: the dossier - what the coach actually knows about the side he is about to play.
 *
 * WHERE IT COMES FROM. Nothing here is invented. Every line is read from the season itself: their record in this competition is counted from the
 * fixtures that have a result, their danger with the bat and with the ball are the highest ratings in their squad, and what those men have actually done
 * is read from the competition's own stats. A side that has not played yet is described as a side that has not played yet, rather than guessed at.
 *
 * WHY IT MATTERS AND WHAT IT DOES NOT DO. A coach who can hear who their danger is, and which of their bowlers is the one to attack, can plan for it.
 * The dossier changes nothing by itself: it is information, and the plan he makes from it is his. That is the whole point of it being spoken - he is
 * the one who decides what to do about it.
 */
object CoachDossier {

    /** One side as the season has left them: their record, their danger, and the man to attack. */
    data class Dossier(
        val lines: List<String>,
        val dangerBatName: String? = null,
        val dangerBatRating: Int = 0,
        val dangerBallName: String? = null,
        val dangerBallRating: Int = 0,
        val weakLinkName: String? = null,
        val weakLinkRating: Int = 0
    ) {
        /** Everything, as one spoken paragraph. */
        fun spoken(): String = lines.joinToString(" ")
    }

    fun of(state: TournamentState, opponentId: String): Dossier {
        val team = state.teams.firstOrNull { it.id == opponentId }
            ?: return Dossier(listOf("That side is not in this competition, so there is nothing to know about them."))
        val played = state.fixtures.count { f -> f.result != null && (f.homeId == opponentId || f.awayId == opponentId) }
        val won = state.fixtures.count { f ->
            f.result != null && (f.homeId == opponentId || f.awayId == opponentId) &&
                (f.result.winnerId == opponentId || f.result.summary.contains(team.name))
        }
        val lines = ArrayList<String>()
        lines.add(
            if (played == 0) "${team.name} have not played a match in this competition yet, so there is no form to read."
            else "${team.name} have played $played, won $won and lost ${played - won} in this competition."
        )

        val bat = team.players.maxByOrNull { it.battingRating }
        val ball = team.players.maxByOrNull { it.bowlingRating }
        // The end to attack is the weakest of the men who actually bowl, not a batsman whose bowling rating is a formality.
        val bowlers = team.players.filter { it.role == PlayerRole.BOWLER || it.role == PlayerRole.ALL_ROUNDER }
        val weak = (if (bowlers.isEmpty()) team.players else bowlers).minByOrNull { it.bowlingRating }

        if (bat != null) {
            val st = state.playerStats[bat.id]
            val runs = if (st != null && st.matches > 0) " He has ${st.runs} runs in ${st.matches} matches." else ""
            lines.add("Their danger with the bat is ${bat.name}, at ${bat.battingRating}.$runs")
        }
        if (ball != null) {
            val st = state.playerStats[ball.id]
            val wkts = if (st != null && st.matches > 0) " He has ${st.wickets} wickets in ${st.matches} matches." else ""
            lines.add("Their man with the ball is ${ball.name}, at ${ball.bowlingRating}.$wkts")
        }
        if (weak != null && weak.id != ball?.id) {
            lines.add("The end to attack is ${weak.name}: his bowling is ${weak.bowlingRating}, the weakest in their side.")
        }
        return Dossier(
            lines,
            dangerBatName = bat?.name, dangerBatRating = bat?.battingRating ?: 0,
            dangerBallName = ball?.name, dangerBallRating = ball?.bowlingRating ?: 0,
            weakLinkName = weak?.name, weakLinkRating = weak?.bowlingRating ?: 0
        )
    }

    /** The dossier for the side he plays next in this competition, or null when there is no next fixture. */
    fun forNext(state: TournamentState): Dossier? {
        val f = CoachSeason.nextFixture(state) ?: return null
        val them = if (f.homeId == state.userTeamId) f.awayId else f.homeId
        return of(state, them ?: return null)
    }
}
