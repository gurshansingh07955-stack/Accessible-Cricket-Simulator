package com.cricketsim.logic

/**
 * Patch 631: where a ball left the match, so the ball's own line can say it.
 *
 * Shape E of the text commentary design. The score, the man out's figures, the stand and the chase are what make one ball's
 * line that ball's line rather than the same sentence about a different delivery, and a log without them is a sequence of
 * descriptions rather than a ball-by-ball feed.
 *
 * None of it is on the outcome and none of it can be rebuilt from the outcome afterwards: an outcome is one ball, not a
 * match. So it is built once, where the ball is made ([MatchEngine.simulateBall]), and carried on the ball
 * ([BallOutcome.ballContext]) to every place that words it, which is what keeps an offline match and an online one saying
 * the same thing.
 *
 * The numbers are the scoreboard's own. The state a ball leaves is not worked out again here: [MatchStateMachine.applyBallOutcome]
 * is the engine's pure function for it, the same one the match screen and the server apply every ball with, so a line can
 * never disagree with the score it is read beside. The one number that function does not carry is the wicket, which is
 * recorded separately (MatchState.recordWicketFall); it is added here the way that function adds it.
 *
 * Not saved and not sent. The field on the outcome is transient: the commentary string is saved with the ball and already
 * carries these numbers, a match rewrites its save after every ball, and a Test would write four innings of them for nothing.
 */
data class BallContext(
    /** The side batting, in the words the scoreboard uses ("India"). */
    val battingTeamName: String,
    /** The score after this ball. */
    val scoreRuns: Int,
    val scoreWickets: Int,
    /** The score before it, so a line can tell the fifty this ball brought up. */
    val scoreBefore: Int,
    /** The striker as the ball left him. */
    val strikerName: String,
    val strikerRuns: Int,
    val strikerBalls: Int,
    /** The man out, on a wicket. Not always the striker: a run out can take either batter. Null on every other ball. */
    val outName: String? = null,
    val outRuns: Int = 0,
    val outBalls: Int = 0,
    /** The bowler and his figures as the ball left them. */
    val bowlerName: String = "",
    val bowlerWickets: Int = 0,
    val bowlerRuns: Int = 0,
    /** The stand as the ball left it, and as it stood before it. */
    val standRuns: Int = 0,
    val standBalls: Int = 0,
    val standBefore: Int = 0,
    /** A chase: the runs still needed and the balls still to come. Null in the first innings, and once the runs are made. */
    val runsNeeded: Int? = null,
    val ballsLeft: Int? = null,
    /** The batting side's reviews still in hand. Carried so a line can say it; no ball line does yet (see BallCommentary). */
    val reviewsLeft: Int = 0,
    /** This ball finished the over, so the over's own entry (MomentEntries) will carry the score and the bowler's spell. */
    val overEnds: Boolean = false,
    /** A run out: the wicket is the fielding side's, not the bowler's. */
    val runOut: Boolean = false
) {
    companion object {

        /** The context for one ball, read off the match it was bowled in and the ball's own facts. */
        fun of(state: MatchState, outcome: BallOutcome): BallContext {
            // The state the ball leaves, from the engine's own function rather than a second guess at it.
            val after = MatchStateMachine.applyBallOutcome(state, outcome)
            val innings = after.currentInningsData
            val strikerId = state.currentBatsmen.first.id
            val striker = innings.batsmanStats.firstOrNull { it.playerId == strikerId }
            val bowler = innings.bowlerStats.firstOrNull { it.playerId == outcome.bowlerId }
            val outId = outcome.outBatsmanId ?: strikerId
            val out = if (outcome.isWicket) {
                innings.batsmanStats.firstOrNull { it.playerId == outId } ?: striker
            } else {
                null
            }
            val legal = !outcome.isWide && !outcome.isNoBall
            val overEnds = legal && after.score.balls == 0 && after.score.overs > state.score.overs
            // The chase is the second innings' business only, and only while there is something left to get.
            val target = state.target
            val chasing = state.currentInnings == 2 && target != null
            val needed = if (chasing && target != null) target - after.score.runs else 0
            val left = state.oversLimit * 6 - (after.score.overs * 6 + after.score.balls)
            val live = chasing && needed > 0 && left > 0
            return BallContext(
                battingTeamName = after.battingTeam.name,
                scoreRuns = after.score.runs,
                // A wicket is counted by recordWicketFall, not by applyBallOutcome, so it is added here the same way.
                scoreWickets = after.score.wickets + if (outcome.isWicket) 1 else 0,
                scoreBefore = state.score.runs,
                strikerName = striker?.playerName ?: state.currentBatsmen.first.name,
                strikerRuns = striker?.runs ?: 0,
                strikerBalls = striker?.ballsFaced ?: 0,
                outName = out?.playerName,
                outRuns = out?.runs ?: 0,
                outBalls = out?.ballsFaced ?: 0,
                bowlerName = bowler?.playerName ?: state.currentBowler.name,
                bowlerWickets = bowler?.wickets ?: 0,
                bowlerRuns = bowler?.runsConceded ?: 0,
                standRuns = innings.currentPartnership.totalRuns,
                standBalls = innings.currentPartnership.balls,
                standBefore = state.currentInningsData.currentPartnership.totalRuns,
                runsNeeded = if (live) needed else null,
                ballsLeft = if (live) left else null,
                reviewsLeft = DrsSystem.reviewsRemaining(state),
                overEnds = overEnds,
                runOut = outcome.dismissalType == DismissalType.RUN_OUT
            )
        }
    }
}
