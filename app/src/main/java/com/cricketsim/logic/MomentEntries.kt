package com.cricketsim.logic

/**
 * Patch 626: the entries in the log that are not balls.
 *
 * A ball entry says what happened to one delivery, and patch 623 gave it several ways to say it. What a log still needs is
 * the things that happen between deliveries: the over that cost nothing, the man coming on for another, the fifty, the
 * stand, the ball before a hat-trick. Every one of them already has a recorded clip, and a clip cannot carry a figure.
 * These entries carry the figure and leave the clip the mood, so the two never say the same thing.
 *
 * Every line here is a fact of the match at that moment: the over and what it cost, the bowler's own spell, the team's
 * score, the stand and the balls it took, the name of the man on a hat-trick. No line explains why anything happened, and
 * no line says what an umpire has not said.
 *
 * Nothing here is spoken. The clip is the voice of these moments; this is the writing beside it.
 */
object MomentEntries {

    /**
     * The entries that belong around one ball: [before] goes above the ball's own entry, [after] below it. A new bowler is
     * named before his first ball, the way a card names him before the over; the over he has just finished is read after
     * the last ball of it.
     */
    data class BallMoments(val before: List<String> = emptyList(), val after: List<String> = emptyList()) {
        val isEmpty: Boolean get() = before.isEmpty() && after.isEmpty()
    }

    fun forBall(before: MatchState, after: MatchState, outcome: BallOutcome): BallMoments {
        val beforeLines = ArrayList<String>(1)
        val afterLines = ArrayList<String>(3)

        // A change of bowler, above his first ball.
        newBowlerLine(before)?.let { beforeLines.add(it) }

        // The over that has just finished, below its last ball.
        overLine(before, after, outcome)?.let { afterLines.add(it) }

        // The team's fifty and hundred, and the stand's, in the order they were reached.
        teamMilestoneLine(before, after)?.let { afterLines.add(it) }
        partnershipLine(before, after)?.let { afterLines.add(it) }

        // Two wickets in two balls: the next ball is the hat-trick ball.
        hatTrickLine(before, outcome)?.let { afterLines.add(it) }

        return BallMoments(beforeLines, afterLines)
    }

    // ---- the lines ----

    /**
     * A new bowler, named above his first ball with the spell the man he replaced has just finished.
     *
     * The test is the one the audio director has used since patch 460: the man on this ball against the man on the last
     * one. The first ball of an innings has no last one, so an opening bowler is never called a change.
     */
    private fun newBowlerLine(before: MatchState): String? {
        val lastBall = before.ballByBall.lastOrNull() ?: return null
        if (lastBall.bowlerId == before.currentBowler.id) return null
        val over = before.score.overs + 1
        val coming = before.currentBowler.name
        val previous = before.currentInningsData.bowlerStats.firstOrNull { it.playerId == lastBall.bowlerId }
            ?: return "Over $over: $coming comes on."
        // His figures as they stand, not "finishes with": he may come back for another spell, and the log does not know that yet.
        return "Over $over: $coming comes on for ${previous.playerName}, ${figures(previous)}."
    }

    /**
     * The over that has just finished: what it cost, and the bowler's spell as it now stands.
     *
     * The runs are the over's own, counted the way the score counts them (a wide and a no-ball are runs against the over),
     * so the entry and the scoreboard can never disagree. A maiden and a wicket maiden are named as such, the same
     * distinction the audio makes, and the plain over is only called plain.
     */
    private fun overLine(before: MatchState, after: MatchState, outcome: BallOutcome): String? {
        val completed = after.score.balls == 0 && after.score.overs > before.score.overs
        if (!completed) return null
        // The over that has just finished is the one this ball was bowled in. Its runs are counted off the score the way the
        // score counts them, from the first ball after the last completed over, so a wide or a no ball in it is included and
        // the entry can never disagree with the scoreboard. Read from the balls themselves, not from the ball's own number,
        // because a ball built outside the engine carries no number.
        val legalBefore = before.score.overs * 6
        var legal = 0
        var runs = outcome.runs + outcome.extraRuns
        var wickets = if (outcome.isWicket) 1 else 0
        for (ball in before.ballByBall) {
            if (legal >= legalBefore) {
                runs += ball.runs + ball.extraRuns
                if (ball.isWicket) wickets++
            }
            if (!ball.isWide && !ball.isNoBall) legal++
        }
        val overNo = before.score.overs + 1
        val spell = after.currentInningsData.bowlerStats.firstOrNull { it.playerId == outcome.bowlerId }
            ?.let { " ${it.playerName} ${figures(it)}." } ?: ""
        val score = "${after.battingTeam.name} ${after.score.runs} for ${after.score.wickets}."
        return when {
            runs == 0 && wickets > 0 -> "Over $overNo, a wicket maiden: ${plural(wickets, "wicket")} and no run.$spell $score"
            runs == 0 -> "Over $overNo, a maiden: six balls, no run.$spell $score"
            wickets > 0 -> "End of over $overNo: ${plural(runs, "run")}, ${plural(wickets, "wicket")}.$spell $score"
            else -> "End of over $overNo: ${plural(runs, "run")}.$spell $score"
        }
    }

    /** The team's fifty or hundred, with the score it came at and the two men who were there. */
    private fun teamMilestoneLine(before: MatchState, after: MatchState): String? {
        val mark = when {
            before.score.runs < 100 && after.score.runs >= 100 -> 100
            before.score.runs < 50 && after.score.runs >= 50 -> 50
            else -> return null
        }
        val word = if (mark == 100) "Hundred" else "Fifty"
        return ("$word up for ${after.battingTeam.name}: ${after.score.runs} for ${after.score.wickets} after " +
            "${after.score.overs}.${after.score.balls} overs. ${battersText(after)}").trimEnd()
    }

    /** A stand's fifty, hundred, hundred and fifty or two hundred, with the balls it took. */
    private fun partnershipLine(before: MatchState, after: MatchState): String? {
        val stand = after.currentInningsData.currentPartnership
        val was = before.currentInningsData.currentPartnership.totalRuns
        val mark = listOf(200, 150, 100, 50).firstOrNull { was < it && stand.totalRuns >= it } ?: return null
        val word = when (mark) {
            200 -> "Two hundred"
            150 -> "One hundred and fifty"
            100 -> "Hundred"
            else -> "Fifty"
        }
        return "$word partnership: ${stand.batsman1Name} and ${stand.batsman2Name}, " +
            "${stand.totalRuns} off ${plural(stand.balls, "ball")}."
    }

    /**
     * The ball before a hat-trick ball: two wickets in two balls, both the bowler's own, so the next delivery is the one
     * that would make it three. A run out is not the bowler's wicket and never counts, the same rule the scorecard uses.
     */
    private fun hatTrickLine(before: MatchState, outcome: BallOutcome): String? {
        if (!outcome.isWicket || outcome.dismissalType == DismissalType.RUN_OUT) return null
        var streak = 1
        for (ball in before.ballByBall.asReversed()) {
            // A wide or a no ball is not a ball of the over and neither breaks nor extends the run, as in the audio.
            if (ball.isWide || ball.isNoBall) continue
            if (ball.bowlerId != outcome.bowlerId) break
            if (!ball.isWicket || ball.dismissalType == DismissalType.RUN_OUT) break
            streak++
            if (streak == 2) break
        }
        if (streak != 2) return null
        return "${before.currentBowler.name} is on a hat-trick."
    }

    // ---- the small pieces ----

    private fun plural(count: Int, word: String): String = if (count == 1) "1 $word" else "$count ${word}s"

    /** A bowler's spell the way a card writes it: overs.balls-maidens-runs-wickets. */
    private fun figures(bowler: BowlerStats): String =
        "${bowler.overs}.${bowler.balls}-${bowler.maidens}-${bowler.runsConceded}-${bowler.wickets}"

    /** The two men at the crease with their own scores; a man already out on a wicket ball is not one of them. */
    private fun battersText(state: MatchState): String {
        val stats = state.currentInningsData.batsmanStats
        val there = state.currentBatsmen.toList().mapNotNull { player ->
            stats.firstOrNull { it.playerId == player.id && !it.isOut }
        }
        return when (there.size) {
            2 -> "${there[0].playerName} ${there[0].runs}, ${there[1].playerName} ${there[1].runs}."
            1 -> "${there[0].playerName} ${there[0].runs}."
            else -> ""
        }
    }
}
