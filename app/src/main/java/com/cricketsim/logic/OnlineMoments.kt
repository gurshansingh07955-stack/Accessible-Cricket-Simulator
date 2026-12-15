package com.cricketsim.logic

/**
 * Patch 456: the moments an ordinary match says at the end of an over, and the two per-ball moments that go with a new batter and a free hit, for an online match.
 *
 * An online match is played by the server, so the phone has no MatchState and MatchAudioDirector cannot run: it needs the whole state to decide these. The view the
 * server sends about once a second does carry what they need (the format, the innings, the target, the overs limit, and the score before and after the ball), so the
 * rules are here, once, in plain Kotlin with no phone and no JSON, and both the online audio and its test read the same code.
 *
 * Every rule below is the ordinary match's own, moved rather than invented:
 *  - [overSummary] is MatchAudioDirector's maiden / tight / expensive choice.
 *  - [overMoment] is MatchAudioDirector.overMomentFor: the close finish, the chase's rate passing ten, the powerplay ending and the death overs starting.
 *  - [newBatter] is its "the striker has faced no ball yet" test, which a wide or a no ball does not count against.
 *  - [freeHitOnThisBall] is its free-hit flag: the ball after a no ball, in limited overs only.
 */
class OnlineMoments {

    private var freeHitPending = false
    private var closeFinishSpoken = false

    /** A new innings starts these again, as the ordinary screen does at the innings break. */
    fun reset() {
        freeHitPending = false
        closeFinishSpoken = false
    }

    /**
     * What the over that has just ended was worth. A maiden is its own moment, because calling six balls that never offered a run merely "tight" undersells it.
     *
     * Patch 460: a maiden with a wicket in it is the bigger fact and REPLACES the plain maiden, exactly as on the ordinary screen: one over gets one line about what
     * it was worth. [wicketsInOver] is the count including the ball that ended the over; a view that does not say it leaves it at 0, which is a plain maiden.
     */
    fun overSummary(runsInOver: Int, wicketsInOver: Int = 0): CommentaryCategory? = when {
        runsInOver == 0 && wicketsInOver > 0 -> CommentaryCategory.WICKET_MAIDEN
        runsInOver == 0 -> CommentaryCategory.MAIDEN_OVER
        runsInOver < 5 -> CommentaryCategory.TIGHT_OVER
        runsInOver > 12 -> CommentaryCategory.EXPENSIVE_OVER
        else -> null
    }

    /**
     * The one extra thing worth saying at the end of this over, if any: a finish coming down to the last few balls, the chase getting away from the side batting second,
     * the powerplay ending, or the death overs starting. Each is rare by design, so an ordinary over returns null.
     *
     * [format] is the view's own format key ("T20", "ODI", "T10", "TEST", and the short formats, which have no powerplay or death phase to announce, exactly as the
     * ordinary match decides it).
     */
    fun overMoment(
        format: String,
        innings: Int,
        target: Int?,
        oversLimit: Int,
        before: OnlineScore,
        after: OnlineScore
    ): CommentaryCategory? {
        if (innings >= 2 && target != null) {
            val need = target - after.runs
            val ballsLeft = (oversLimit - after.overs) * 6 - after.balls
            if (!closeFinishSpoken && ballsLeft in 1..6 && need in 1..8) {
                closeFinishSpoken = true
                return CommentaryCategory.CLOSE_FINISH
            }
            // Only on the over the required rate crosses ten, not on every over it stays there.
            val ballsBefore = (oversLimit - before.overs) * 6 - before.balls
            val needBefore = target - before.runs
            val rateAfter = if (ballsLeft > 0) need * 6.0 / ballsLeft else 0.0
            val rateBefore = if (ballsBefore > 0) needBefore * 6.0 / ballsBefore else 0.0
            if (ballsLeft > 6 && rateBefore < 10.0 && rateAfter >= 10.0) return CommentaryCategory.CHASE_PRESSURE
        }
        val powerplayEnd = when (format) {
            "T20" -> 6
            "ODI" -> 10
            "T10" -> 6
            else -> 0
        }
        if (powerplayEnd > 0 && after.overs == powerplayEnd) return CommentaryCategory.POWERPLAY_END
        val deathStart = when (format) {
            "T20" -> 16
            "ODI" -> 40
            "T10" -> 7
            else -> 0
        }
        if (deathStart > 0 && after.overs == deathStart) return CommentaryCategory.DEATH_OVERS
        return null
    }

    /**
     * A batter's first ball of the innings, which is the moment the ordinary match marks with NEW_BATTER: both openers at the top, then every batter in after a wicket.
     * [seen] is false until he has faced a legal delivery, and a wide or a no ball is not a ball faced.
     */
    fun newBatter(seen: Boolean, isWide: Boolean, isNoBall: Boolean): Boolean = !seen && !isWide && !isNoBall

    /**
     * Whether THIS ball is the free hit: the one after a no ball, in limited overs only. Read before the flag moves on, so the line lands on the ball it describes.
     */
    fun freeHitOnThisBall(isNoBall: Boolean, freeHitsApply: Boolean): Boolean {
        val onFreeHit = freeHitPending && freeHitsApply
        freeHitPending = isNoBall && freeHitsApply
        return onFreeHit
    }
}

/** Where the score stood, for the moments that are about the over that just ended. */
data class OnlineScore(val overs: Int, val balls: Int, val runs: Int)
