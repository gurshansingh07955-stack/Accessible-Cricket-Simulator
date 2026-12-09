package com.cricketsim.online

import com.cricketsim.audio.GameServices
import com.cricketsim.logic.CommentaryCategory
import com.google.gson.JsonObject

/**
 * The sound of an online match (patch 198). An ordinary match gets its sound from MatchAudioDirector, which needs the whole MatchState and the BallOutcome of every
 * delivery. Online the server plays the match, so the phone has neither. What it does have is the view the server sends about once a second, and this plays the sound of
 * that view: the crowd bed and its mood, the ball leaving the bowler's hand, the outcome effects and buzzes, and the commentary a score alone can be sure of (an over
 * ending, an innings ending, the match ending).
 *
 * Nothing here is invented. Every sound comes from something the view says: a ball number that went up, the runs and wickets that changed, the phase, the innings. Where
 * the view does not say what happened (which kind of dismissal, a wide, a no ball, an edge, a leave, a batter's own score) nothing is guessed and no sound is played for
 * it. Those need the server to send the ball's outcome as well; that is written up on its own.
 *
 * One instance per online match screen.
 */
class OnlineMatchAudio(private val services: GameServices) {

    private val sound get() = services.sound

    private var started = false
    private var sawFirstView = false
    private var sawToss = false
    private var tossHeard = false
    private var finished = false

    private var lastBallNo = -1
    private var lastWhooshBall = -1
    private var lastInnings = 0
    private var lastRuns = 0
    private var lastWickets = 0
    private var lastOvers = 0
    private var lastTension = -1f

    /** The crowd comes up as the screen opens, as it does for an ordinary match. */
    fun start() {
        if (started) return
        started = true
        sound.startCrowdAmbience()
    }

    /** Everything the screen leaves behind when it goes: the crowd, any rain, and commentary still talking over the result. */
    fun stop() {
        started = false
        sound.stopCrowdAmbience()
        sound.stopRainAmbience()
        sound.stopCommentary()
    }

    /** One changed view from the server. Never call it for the "nothing has changed" answer. */
    fun onView(v: JsonObject) {
        val phase = v.str("phase") ?: ""
        val innings = v.int("innings") ?: 0
        val score = v.obj("score")
        val runs = score?.int("runs") ?: 0
        val wickets = score?.int("wickets") ?: 0
        val overs = score?.int("overs") ?: 0
        val balls = score?.int("balls") ?: 0
        val ballNo = v.int("ballNo") ?: 0

        if (!sawFirstView) {
            sawFirstView = true
            // The toss: the coin, at the moment this screen first shows who won it.
            if (phase == "toss") {
                sawToss = true
                sound.playCoinFlip()
            }
        }
        // The toss is decided: the same two lines the toss screen plays, once, and only for a toss this screen was there for.
        val tossChoice = v.str("tossChoice")
        if (tossChoice != null && sawToss && !tossHeard) {
            tossHeard = true
            sound.enqueueCommentary(if (tossChoice == "bat") CommentaryCategory.TOSS_BAT else CommentaryCategory.TOSS_BOWL)
        }

        // The delivery is on its way to the batter: the whoosh, and the last ball's commentary cut off (the ordinary screen's onDelivery).
        if ((phase == "shot" || phase == "tap") && ballNo != lastWhooshBall) {
            lastWhooshBall = ballNo
            sound.playBallDelivery()
            sound.stopCommentary()
        }

        if (lastBallNo >= 0 && ballNo > lastBallNo) {
            // A ball has been played since the last view. The score is the only record of what it did, and it carries the effects: a wicket fell, or runs were scored.
            // Which kind of dismissal it was, and a wide or a no ball, the view does not say, so those sounds wait for the server (see the class comment).
            val sameInnings = innings == lastInnings
            val runsScored = if (sameInnings) (runs - lastRuns).coerceAtLeast(0) else 0
            val wicketFell = sameInnings && wickets > lastWickets
            val teamMilestone = sameInnings && runs / TEAM_MILESTONE_STEP > lastRuns / TEAM_MILESTONE_STEP
            val overComplete = sameInnings && balls == 0 && overs > lastOvers
            val inningsEnded = innings > lastInnings && lastInnings >= 1
            // 400ms after the ball, as on the ordinary screen: the ball's travel time before the crowd and the effect.
            sound.schedule(400L) {
                if (sameInnings) {
                    sound.playBowlRelease()
                    sound.playOutcomeSounds(isWicket = wicketFell, runs = runsScored)
                    if (wicketFell) sound.vibrate(200, 100, 200) else if (runsScored >= 4) sound.vibrate(100)
                    if (teamMilestone) sound.playStadiumCelebration()
                    if (overComplete) sound.enqueueCommentary(CommentaryCategory.OVER_COMPLETE)
                }
                if (inningsEnded) sound.enqueueCommentary(CommentaryCategory.INNINGS_BREAK)
            }
        }

        if (phase == "finished" && !finished) {
            finished = true
            // A tie has nobody to congratulate, and a drawn Test has lines of its own that do not fit a short match.
            if (v.obj("result")?.bool("tie") != true) sound.enqueueCommentary(CommentaryCategory.MATCH_WIN)
            sound.stopCrowdAmbience()
        } else if (phase != "finished") {
            val tension = tensionFor(v, innings, runs, wickets, overs, balls)
            if (lastTension < 0f || tension - lastTension > 0.05f || lastTension - tension > 0.05f) {
                lastTension = tension
                sound.setCrowdTension(tension)
            }
        }

        lastBallNo = ballNo
        lastInnings = innings
        lastRuns = runs
        lastWickets = wickets
        lastOvers = overs
    }

    /**
     * The crowd's mood, 0..1. The ordinary screen asks MatchEngine.calculateWinProbability for it, which needs the whole match state the phone does not have online, so
     * this reads it off the score instead: the crowd creeps up as wickets fall, and a chase raises it the faster the runs are needed (a run a ball is calm, three an over
     * is frantic). It only sets the bed's volume and pace.
     */
    private fun tensionFor(v: JsonObject, innings: Int, runs: Int, wickets: Int, overs: Int, balls: Int): Float {
        val wicketsTerm = (wickets / 10.0).coerceAtMost(1.0) * 0.5
        val target = v.int("target")
        if (innings < 2 || target == null) return wicketsTerm.toFloat()
        val needed = target - runs
        val oversLimit = v.int("oversLimit") ?: 20
        val ballsLeft = oversLimit * 6 - (overs * 6 + balls)
        if (needed <= 0 || ballsLeft <= 0) return 0f
        val required = needed.toDouble() / ballsLeft
        val chase = ((required - 0.8) / 2.2).coerceIn(0.0, 1.0)
        return maxOf(wicketsTerm, 0.5 + 0.5 * chase).toFloat()
    }

    private companion object {
        const val TEAM_MILESTONE_STEP = 50
    }
}
