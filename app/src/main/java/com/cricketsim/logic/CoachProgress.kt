package com.cricketsim.logic

/**
 * Patch 684: the coach's career - his reputation, the board's patience, what the board wants and what it makes of the season.
 *
 * WHAT MOVES, AND BY HOW MUCH. Every match he takes on moves two numbers, and the numbers are small on purpose so a single result never
 * decides his career:
 *  - a win: the board's confidence +6, his reputation +2;
 *  - a draw or a no result: confidence +1, reputation unchanged;
 *  - a loss: confidence -6, reputation -1.
 * Both are kept between 0 and 100. A trophy at the end of a season is worth +12 reputation and +15 confidence, which is what makes a
 * winning season a step up rather than a longer stay.
 *
 * WHAT THE BOARD WANTS. One objective per competition he plays in, and it is the same shape every time: finish in the top half of that
 * competition's table. It is read from the competition's own standings, so the objective and the table can never disagree. A competition
 * with no matches played yet has no verdict either way.
 *
 * WHAT IT MAKES OF THE SEASON. Every objective is met, half of them, or none: that is the verdict, and it decides what happens next.
 * All met and the board is delighted - a new contract, and the level above comes asking. Half met and it is a new contract and nothing
 * more. None met and he is warned: the confidence takes another fifteen off, and if it is under thirty after that the board lets him go.
 * A sacking is never the end of the save: it means the offers come from a lower level, which is a thing to live with, not a file to lose.
 *
 * NOTHING HERE WRITES ANYTHING. This file works out numbers and lines; the screens decide what to keep and the stores write it. That is
 * how the rule holds that a coach's save is never destroyed by a decision about his career.
 */
object CoachProgress {

    const val WIN_CONFIDENCE = 6
    const val WIN_REPUTATION = 2
    const val DRAW_CONFIDENCE = 1
    const val LOSS_CONFIDENCE = -6
    const val LOSS_REPUTATION = -1
    const val TROPHY_CONFIDENCE = 15
    const val TROPHY_REPUTATION = 12
    const val WARNING_CONFIDENCE = -15
    const val SACK_BELOW = 30

    /** The two numbers after one result: (confidence, reputation), both kept between 0 and 100. */
    fun afterMatch(confidence: Int, reputation: Int, result: MatchResult): Pair<Int, Int> = when (result) {
        MatchResult.WIN -> (confidence + WIN_CONFIDENCE).coerceIn(0, 100) to (reputation + WIN_REPUTATION).coerceIn(0, 100)
        MatchResult.DRAW -> (confidence + DRAW_CONFIDENCE).coerceIn(0, 100) to reputation.coerceIn(0, 100)
        MatchResult.LOSS -> (confidence + LOSS_CONFIDENCE).coerceIn(0, 100) to (reputation + LOSS_REPUTATION).coerceIn(0, 100)
    }

    /** The two numbers after a trophy. */
    fun afterTrophy(confidence: Int, reputation: Int): Pair<Int, Int> =
        (confidence + TROPHY_CONFIDENCE).coerceIn(0, 100) to (reputation + TROPHY_REPUTATION).coerceIn(0, 100)

    enum class MatchResult { WIN, DRAW, LOSS }

    /** The result of one fixture for his club: null when it has not been played. */
    fun resultOf(state: TournamentState): MatchResult? {
        val mine = state.userTeamId
        state.fixtures.forEach { f ->
            val result = f.result ?: return@forEach
            if (f.homeId != mine && f.awayId != mine) return@forEach
            return when (result.winnerId) {
                null -> MatchResult.DRAW
                mine -> MatchResult.WIN
                else -> MatchResult.LOSS
            }
        }
        return null
    }

    /** What the board wants from one competition: to finish in its top half. Null when it has no table to judge. */
    fun objectiveFor(state: TournamentState): String? {
        if (state.teams.size < 2) return null
        return "Finish in the top half of the ${CoachSeason.competitionOf(state).label.lowercase()}."
    }

    /** What the board wants from the season, one line per competition. */
    fun objectives(states: List<TournamentState>): List<String> = states.mapNotNull { objectiveFor(it) }

    /** His club's place in one competition's table, counting from one; 0 when he is not in it. */
    fun placeIn(state: TournamentState): Int {
        val rows = CplData.standings(state)
        val index = rows.indexOfFirst { it.team.id == state.userTeamId }
        return if (index < 0) 0 else index + 1
    }

    /** True when he finished in the top half of that competition. */
    fun objectiveMet(state: TournamentState): Boolean {
        val place = placeIn(state)
        if (place == 0) return false
        val half = (state.teams.size + 1) / 2
        return place <= half
    }

    /** What the board makes of the season: how many objectives were met, and the line he hears. */
    data class Verdict(val met: Int, val total: Int, val line: String) {
        val allMet: Boolean get() = total > 0 && met == total
        val noneMet: Boolean get() = total > 0 && met == 0
    }

    /** The verdict on a season: each competition judged by the table it ended with. */
    fun verdict(states: List<TournamentState>): Verdict {
        val judged = states.filter { it.fixtures.any { f -> f.result != null } }
        if (judged.isEmpty()) return Verdict(0, 0, "The board has nothing to judge yet: no competition has been played.")
        val met = judged.count { objectiveMet(it) }
        val line = when {
            met == judged.size -> "The board is delighted: every objective met, and the level above has noticed."
            met == 0 -> "The board is not happy: not one objective met."
            else -> "The board is satisfied: $met of ${judged.size} objectives met."
        }
        return Verdict(met, judged.size, line)
    }

    /** What happens next, and the line he hears. Never deletes anything: a sacking only lowers where the offers come from. */
    data class Outcome(val confidence: Int, val reputation: Int, val sacked: Boolean, val promoted: Boolean, val line: String)

    /**
     * The end of a season. A season with nothing played changes nothing. All objectives met raises confidence and reputation and offers the
     * level above; half met is a new contract; none met is a warning, and a board under thirty confidence lets him go.
     */
    fun endOfSeason(coach: CoachProfile, states: List<TournamentState>): Outcome {
        val verdict = verdict(states)
        if (verdict.total == 0) {
            return Outcome(coach.boardConfidence, coach.reputation, sacked = false, promoted = false, line = verdict.line)
        }
        val trophy = states.any { CplData.standings(it).firstOrNull()?.team?.id == it.userTeamId && it.fixtures.all { f -> f.result != null } }
        val (conf, rep) = if (trophy) afterTrophy(coach.boardConfidence, coach.reputation) else coach.boardConfidence to coach.reputation
        return when {
            verdict.allMet -> Outcome((conf + 10).coerceIn(0, 100), (rep + 6).coerceIn(0, 100), false, true, verdict.line + " A new contract, and the level above is interested.")
            !verdict.noneMet -> Outcome(conf, rep, false, false, verdict.line + " A new contract for another season.")
            else -> {
                val warned = (conf + WARNING_CONFIDENCE).coerceIn(0, 100)
                if (warned < SACK_BELOW) {
                    Outcome(warned, rep, sacked = true, promoted = false, line = verdict.line + " The board has let you go. Offers will come from a lower level, and your save carries on.")
                } else {
                    Outcome(warned, rep, sacked = false, promoted = false, line = verdict.line + " The board has given you a warning: the next season has to be better.")
                }
            }
        }
    }

    /** The level a sacked coach's offers come from: one below his own, or the same at club level, which is as low as the game goes. */
    fun levelAfterSack(level: String?): String {
        val i = CoachWorld.LEVELS.indexOfFirst { it.label == level }
        if (i <= 0) return CoachWorld.CLUB
        return CoachWorld.LEVELS[i - 1].label
    }
}
