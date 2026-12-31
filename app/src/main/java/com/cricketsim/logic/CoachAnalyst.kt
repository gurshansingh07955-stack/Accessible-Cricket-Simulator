package com.cricketsim.logic

/**
 * Patch 707: the analyst - what the season's own numbers say about his side, in plain sentences.
 *
 * WHAT THIS IS. A coach has a man with a laptop, and what that man does is count: who is scoring the runs, who is taking the wickets, who is carrying the
 * side and who is not. Every line here is read from the competition's own stats, so it is the truth about what has happened rather than an opinion about
 * what might. Nothing in it changes a match, a rating or a number anywhere else.
 *
 * WHY IT IS SPOKEN AND NOT A TABLE. A table of numbers is a thing to read with your eyes. This is a handful of sentences a person would say out loud, each
 * one about one man or one pattern, so it can be listened to while walking to the ground.
 */
object CoachAnalyst {

    /** One line of analysis, and the numbers behind it so the page can be checked. */
    data class Finding(val line: String, val value: Int = 0)

    /** Everything the analyst has to say about this competition, in the order he would say it. */
    fun report(state: TournamentState): List<String> {
        val mine = state.playerStats.values.filter { it.teamId == state.userTeamId }
        val out = ArrayList<String>()
        val played = state.fixtures.count { f -> f.result != null && (f.homeId == state.userTeamId || f.awayId == state.userTeamId) }
        val won = state.fixtures.count { f ->
            f.result != null && (f.homeId == state.userTeamId || f.awayId == state.userTeamId) && f.result.winnerId == state.userTeamId
        }
        out.add(
            if (played == 0) "Nothing has been played in this competition yet, so there is nothing to count."
            else "You have played $played and won $won. " + when {
                won * 2 > played -> "That is a side winning more than it loses."
                won * 2 == played -> "That is a side breaking even."
                else -> "That is a side losing more than it wins."
            }
        )
        if (mine.isEmpty()) return out

        val bat = mine.maxByOrNull { it.runs }
        val ball = mine.maxByOrNull { it.wickets }
        if (bat != null && bat.runs > 0) {
            out.add(
                "Your runs come from ${bat.name}: ${bat.runs} of them in ${bat.matches} matches" +
                    (if (bat.highScore > 0) ", with a best of ${bat.highScore}." else ".")
            )
        }
        if (ball != null && ball.wickets > 0) {
            out.add("Your wickets come from ${ball.name}: ${ball.wickets} in ${ball.matches} matches.")
        }
        // Who is carrying the side, by the game's own impact points, and who has contributed least of the men who have played.
        val playedMen = mine.filter { it.matches > 0 }
        val most = playedMen.maxByOrNull { it.impact }
        val least = playedMen.minByOrNull { it.impact }
        if (most != null && least != null && most.playerId != least.playerId) {
            out.add("${most.name} is carrying the side, on ${most.impact.toInt()} impact points.")
            out.add("${least.name} has had the least of it so far, on ${least.impact.toInt()} points, and may need a week of work.")
        }
        // The pattern in the results: close matches, and whether the side is winning them.
        val close = state.fixtures.count { f ->
            val r = f.result ?: return@count false
            (f.homeId == state.userTeamId || f.awayId == state.userTeamId) && kotlin.math.abs(r.firstRuns - r.secondRuns) <= 15
        }
        if (close > 0) out.add("$close of your matches have been decided by fifteen runs or fewer.")
        return out
    }
}
