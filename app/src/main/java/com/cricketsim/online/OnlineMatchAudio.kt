package com.cricketsim.online

import com.cricketsim.audio.GameServices
import com.cricketsim.logic.BallFacts
import com.cricketsim.logic.BallOutcome
import com.cricketsim.logic.CommentaryCategory
import com.cricketsim.logic.CommentaryLibrary
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.OnlineMoments
import com.cricketsim.logic.OnlineScore
import com.google.gson.JsonObject

/**
 * The sound of an online match (patches 198 and 199). An ordinary match gets its sound from MatchAudioDirector, which needs the whole MatchState and the BallOutcome of
 * every delivery. Online the server plays the match, so the phone has neither; what it does have is the view the server sends about once a second. Patch 198 played what a
 * score alone can be sure of: the crowd bed and its mood, the ball leaving the bowler's hand, the outcome effects, and the over, innings and match commentary. Patch 199
 * has the server send each ball's own outcome with the view, so this also plays the rest of an ordinary match's sound for a ball: the umpire's wide and no ball calls, the
 * siren, the commentary line for the kind of ball it was, the dismissal sounds and the duck, the batter's and the partnership's milestones, a bowler's run of wickets, and
 * the tight or the expensive over.
 *
 * Nothing here is invented. Every sound comes from something the view says. A server that does not send the ball (one not yet redeployed) gets exactly the score-only sound
 * of 198, and nothing is guessed: where the score does not say what happened, no sound is played for it.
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

    // What the ball-by-ball sound remembers between balls, exactly as MatchAudioDirector keeps it: the last boundary (for back-to-back fours and sixes), how many fours and
    // sixes this over, the runs this over (for a tight or an expensive one), and the bowler's run of consecutive wickets (for a hat-trick). Plus the last total of each
    // batter and of the partnership, so a fifty is told apart from a single.
    private var lastBoundary = 0
    private var overRuns = 0
    private var overWickets = 0
    private var overFours = 0
    private var overSixes = 0
    private var streakBowlerId = ""
    private var streak = 0
    // Patch 460: the bowler on the last ball, so a change of bowler is noticed the way the hat-trick streak notices one, and whether the innings-start line has
    // been said.
    private var lastBowlerId = ""
    private var inningsStartSpoken = false
    private val batterRuns = HashMap<String, Int>()
    private val bowlerWickets = HashMap<String, Int>()
    private var lastPartnership = 0
    private var freeHitsApply = true

    // Patch 456: the moments an ordinary match says at the end of an over (a maiden, the powerplay ending, the death overs starting, the chase slipping, a finish coming
    // down to the last few balls) and the two per-ball moments online never played (a new batter, the free hit). The rules live in OnlineMoments, which is plain Kotlin
    // with no phone and no JSON, so app/src/test/java/com/cricketsim/logic/OnlineMomentsTest.kt can pin them: see that file.
    private val moments = OnlineMoments()
    private var lastBalls = 0
    // The kind of page the server is holding the match for, so the drinks break is noticed when it opens and when it closes.
    private var lastHoldKind = ""
    // The men whose entrance has already sounded this innings, and the batters who have faced a ball, as an ordinary match keeps both.
    private val starSeen = HashSet<String>()
    private val batterSeen = HashSet<String>()

    /** The crowd comes up as the screen opens, as it does for an ordinary match. */
    fun start() {
        if (started) return
        started = true
        // Patch 504: chatter is offline only, on purpose (see ChatterDirector). The gate is closed here, once, for the
        // whole of an online match, so no later call site can open it by accident.
        com.cricketsim.audio.ChatterDirector.setSuppressed(true)
        sound.startCrowdAmbience()
    }

    /** Everything the screen leaves behind when it goes: the crowd, any rain, and commentary still talking over the result. */
    fun stop() {
        started = false
        // Patch 504: the gate opens again when the online match screen goes, so the next offline match has chatter.
        com.cricketsim.audio.ChatterDirector.setSuppressed(false)
        sound.stopCrowdAmbience()
        sound.stopRainAmbience()
        sound.stopCommentary()
        // Patch 462: the match music goes with the screen, as on the ordinary one.
        sound.stopMatchMusic()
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
        val format = v.str("format") ?: ""
        // Every online format is limited-overs, so a no ball carries the free hit; the flag keeps a Test's lines out if a Test is ever played online.
        freeHitsApply = format != "TEST"
        // Where the score stood before this view: the two over-end moments need the over that just ended and the one before it.
        val beforeScore = OnlineScore(overs = lastOvers, balls = lastBalls, runs = lastRuns)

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

        // Patch 456: the drinks break. The server raises it as a page of kind "drinks" and clears it when play carries on, so the ordinary match's two lines are played on
        // the way in and on the way out, at the same moments and with the same drink sound (MatchAudioDirector.onDrinksStarted and onDrinksEnded).
        val holdKind = v.obj("hold")?.str("kind") ?: ""
        if (holdKind == "drinks" && lastHoldKind != "drinks") {
            sound.schedule(1200L) { sound.playDrinksBreak() }
            sound.schedule(2600L) { sound.enqueueCommentary(CommentaryCategory.DRINKS_START) }
        } else if (holdKind != "drinks" && lastHoldKind == "drinks") {
            sound.enqueueCommentary(CommentaryCategory.DRINKS_END)
        }
        lastHoldKind = holdKind

        // The delivery is on its way to the batter: the whoosh, and the last ball's commentary cut off (the ordinary screen's onDelivery).
        if ((phase == "shot" || phase == "tap") && ballNo != lastWhooshBall) {
            lastWhooshBall = ballNo
            sound.playBallDelivery()
            sound.stopCommentary()
        }
        // Patch 460: the match beginning. Queued after the whoosh above, because the whoosh cuts whatever is playing, and said only once, at the first ball of the
        // first innings, with the score still empty. Nothing is guessed: the view says the innings, the score and the phase.
        if (!inningsStartSpoken && innings == 1 && runs == 0 && wickets == 0 && overs == 0 && balls == 0 &&
            phase != "toss" && phase != "finished"
        ) {
            inningsStartSpoken = true
            sound.enqueueCommentary(CommentaryCategory.INNINGS_START)
        }

        // Patch 199: the server now sends the ball itself with the view (what it did, and the striker's and the partnership's totals), so every sound an ordinary match
        // makes for a ball can be played. A server not yet redeployed sends no ball, and then the score-only sound of 198 plays instead.
        val ball = v.obj("ball")
        if (lastBallNo >= 0 && ballNo > lastBallNo) {
            val sameInnings = innings == lastInnings
            val overComplete = sameInnings && balls == 0 && overs > lastOvers
            val inningsEnded = innings > lastInnings && lastInnings >= 1
            if (ball != null) {
                onBall(
                    ball = ball,
                    sameInnings = sameInnings,
                    teamRunsAfter = runs,
                    overComplete = overComplete,
                    inningsEnded = inningsEnded,
                    innings = innings,
                    format = format,
                    target = v.int("target"),
                    // Patch 458: the view names the striker, and a chant needs his name to know whether he has a title with a chant behind it.
                    strikerName = v.str("striker"),
                    oversLimit = v.int("oversLimit") ?: 20,
                    before = beforeScore,
                    after = OnlineScore(overs = overs, balls = balls, runs = runs)
                )
            }
            // Patch 456: a star's entrance, the ordinary match's own rule (a rating of 90 or more, once per player per innings), from the ratings the view carries: the
            // bowler's today, and the two batters' when the server sends them. A rating the view does not send is 0, so nothing is guessed from a missing field.
            if (starEntranceFor(v, innings)) sound.schedule(STAR_ENTRANCE_DELAY_MS) {
                sound.playStadiumCelebration()
                // Patch 458: the title line and the crowd's chant of it, the ordinary screen's own pair, from the names this view carries. Patch 457 queued the title
                // line for the ordinary match only, which left online with a fanfare and no announcement; that gap is closed here.
                val starName = v.str("striker") ?: v.obj("bowler")?.str("name")
                val starTitle = starName?.let { CommentaryLibrary.titleFor(it) }
                // Patch 462: the entrance music starts with the announcement, as on the ordinary screen.
                if (starTitle != null) sound.playEntranceMusic()
                starTitle?.let { sound.enqueueCommentaryPair(it) }
                starName?.let { CommentaryLibrary.chantFor(it) }?.let { sound.playTitleChant(it) }
            }
            else onScoreOnlyBall(innings, runs, wickets, overComplete, inningsEnded)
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

        // A new innings starts the ball-by-ball counts again, as the ordinary screen does at the innings break.
        if (innings != lastInnings && lastInnings >= 1) {
            resetTrackers()
            // Patch 460: the reply beginning, when the view names a target to chase.
            if (v.int("target") != null) sound.enqueueCommentary(CommentaryCategory.CHASE_ON)
        }
        lastBallNo = ballNo
        lastInnings = innings
        lastRuns = runs
        lastWickets = wickets
        lastOvers = overs
        lastBalls = balls
    }

    /**
     * One ball, from the ball the server now sends with the view (patch 199). This is the ordinary screen's onBallResolved (MatchAudioDirector), with the same sounds in the
     * same order: the release, the siren and the umpire's calls at once, then the outcome, its effects and the commentary 400ms later, standing in for the ball's travel time.
     */
    private fun onBall(
        ball: JsonObject,
        sameInnings: Boolean,
        teamRunsAfter: Int,
        overComplete: Boolean,
        inningsEnded: Boolean,
        innings: Int,
        format: String,
        target: Int?,
        strikerName: String?,
        oversLimit: Int,
        before: OnlineScore,
        after: OnlineScore
    ) {
        val outcome = outcomeOf(ball)
        val strikerId = ball.str("strikerId") ?: ""
        // Patch 456: the new man's first ball, and the free hit that follows a no ball, decided by the ordinary match's own rules (see OnlineMoments). The free hit is read
        // before the flag moves on, so the line lands on the ball it describes rather than the one before it.
        val newBatterCall = moments.newBatter(
            seen = batterSeen.contains(strikerId),
            isWide = outcome.isWide,
            isNoBall = outcome.isNoBall
        )
        val freeHitCall = moments.freeHitOnThisBall(outcome.isNoBall, freeHitsApply)
        // A wide or a no ball is not a ball faced, so it does not make him anything but new.
        if (!outcome.isWide && !outcome.isNoBall) batterSeen.add(strikerId)
        val strikerRunsAfter = ball.int("strikerRuns") ?: 0
        val strikerRunsBefore = batterRuns[strikerId] ?: 0
        batterRuns[strikerId] = strikerRunsAfter
        val partnershipAfter = ball.int("partnershipRuns") ?: 0
        val partnershipBefore = lastPartnership
        lastPartnership = partnershipAfter
        val bowlerId = ball.str("bowlerId") ?: ""
        // Patch 460: a change of bowler, the ordinary screen's own test, and the first ball of an innings is never a change.
        val newBowler = lastBowlerId.isNotEmpty() && lastBowlerId != bowlerId
        lastBowlerId = bowlerId
        val bowlerWicketsAfter = ball.int("bowlerWickets") ?: 0
        val bowlerWicketsBefore = bowlerWickets[bowlerId] ?: 0
        bowlerWickets[bowlerId] = bowlerWicketsAfter

        // A no ball is announced by the siren. When this player was batting, the batting screen already sounded it as the delivery was revealed, so it is not repeated.
        sound.playBowlRelease()
        val sirenAlreadySounded = sound.takeSirenSounded()
        if (outcome.isNoBall && !sirenAlreadySounded) sound.playNoBallSiren()
        // The umpire's own calls, in his voice: wide ball, and no ball with the free hit that follows it.
        if (outcome.isWide) sound.playUmpire("um_wide")
        CommentaryLibrary.freeHitsApply = freeHitsApply
        if (outcome.isNoBall) {
            if (freeHitsApply) sound.playUmpire("um_no_ball", "um_free_hit") else sound.playUmpire("um_no_ball")
        }
        // Playing it marked it sounded; clear that again so it only ever covers this one ball.
        sound.takeSirenSounded()

        val batterMilestone = CommentaryLibrary.getMilestoneCrossed(strikerRunsBefore, strikerRunsAfter)
        val partnershipMilestone = CommentaryLibrary.getPartnershipMilestoneCrossed(partnershipBefore, partnershipAfter)
        // A run out is not the bowler's wicket, so it never counts towards a haul or a hat-trick.
        val bowlerWicketMilestone = if (outcome.isWicket && outcome.dismissalType != DismissalType.RUN_OUT) {
            CommentaryLibrary.getBowlerWicketMilestoneCrossed(bowlerWicketsBefore, bowlerWicketsAfter)
        } else {
            null
        }

        // Back-to-back boundaries, three in an over, and the bowler's run of wickets: legal deliveries only, as on the ordinary screen.
        var backToBack: CommentaryCategory? = null
        var tripleBoundary: CommentaryCategory? = null
        var hatTrick: CommentaryCategory? = null
        if (!outcome.isWide && !outcome.isNoBall) {
            if (outcome.isWicket && outcome.dismissalType != DismissalType.RUN_OUT) {
                lastBoundary = 0
                streak = if (streakBowlerId == bowlerId) streak + 1 else 1
                streakBowlerId = bowlerId
                hatTrick = CommentaryLibrary.getHatTrickCategory(streak)
            } else if (outcome.runs == 4) {
                if (lastBoundary == 4) backToBack = CommentaryCategory.BACK_TO_BACK_FOUR
                lastBoundary = 4
                overFours++
                if (overFours == 3) tripleBoundary = CommentaryCategory.TRIPLE_FOUR_OVER
                streakBowlerId = bowlerId
                streak = 0
            } else if (outcome.runs == 6) {
                if (lastBoundary == 6) backToBack = CommentaryCategory.BACK_TO_BACK_SIX
                lastBoundary = 6
                overSixes++
                if (overSixes == 3) tripleBoundary = CommentaryCategory.TRIPLE_SIX_OVER
                streakBowlerId = bowlerId
                streak = 0
            } else {
                lastBoundary = 0
                streakBowlerId = bowlerId
                streak = 0
            }
        }

        // Wides and no balls DO count toward the runs conceded in the over.
        val overRunsBeforeThisBall = overRuns
        overRuns += outcome.runs + outcome.extraRuns
        val overRunsThisOver = overRuns
        if (outcome.isWicket) overWickets++
        val wicketInThisOver = overWickets > 0
        var overSummary: CommentaryCategory? = null
        var overMoment: CommentaryCategory? = null
        if (overComplete) {
            // Patch 456: a maiden is its own moment, and the over that just ended can also be the one the innings changed gear on. Both are the ordinary match's own rules.
            overSummary = moments.overSummary(overRuns, overWickets)
            overMoment = moments.overMoment(format, innings, target, oversLimit, before, after)
            overRuns = 0
            overWickets = 0
            overFours = 0
            overSixes = 0
        }

        // A duck (out for no runs) quacks once; a golden duck (out on the first ball he faced) quacks three times.
        val outRuns = ball.int("outRuns")
        val duckTimes = if (outcome.isWicket && outRuns != null && outRuns == 0) {
            if (ball.int("outBalls") == 1) 3 else 1
        } else {
            0
        }
        val teamMilestone = sameInnings && teamRunsAfter / TEAM_MILESTONE_STEP > lastRuns / TEAM_MILESTONE_STEP
        // Patch 460: the team's fifty and hundred, from the same crossing the celebration uses.
        val teamMilestoneCategory = when {
            sameInnings && lastRuns < 100 && teamRunsAfter >= 100 -> CommentaryCategory.TEAM_100
            sameInnings && lastRuns < 50 && teamRunsAfter >= 50 -> CommentaryCategory.TEAM_50
            else -> null
        }
        // Patch 458: a milestone on this ball owns the crowd moment, exactly as on the ordinary screen.
        val bigMoment = batterMilestone != null || teamMilestone

        // Patch 458: the crowd's chant of the striker's title, always on a six and now and then on a four, unless a milestone owns this ball.
        if (!bigMoment && !outcome.isWide && !outcome.isNoBall) {
            val chantWanted = outcome.runs == 6 || (outcome.runs == 4 && Math.random() < FOUR_CHANT_CHANCE)
            if (chantWanted) {
                strikerName?.let { CommentaryLibrary.chantFor(it) }?.let { sound.playTitleChant(it) }
            }
        }
        // Patch 462: the boundary music, every four and every six, never on a milestone, as on the ordinary screen. Patch 501: started 1.2 s after the ball, so the
        // boundary sound is heard first and the track is not buried under it.
        if (!bigMoment && !outcome.isWide && !outcome.isNoBall && (outcome.runs == 4 || outcome.runs == 6)) {
            sound.playBoundaryMusicAfter(BOUNDARY_MUSIC_DELAY_MS)
        }
        // What the ball actually was, in the terms the lines use (see CommentaryLibrary.BallFacts).
        // A server that does not send the shot (one not yet redeployed) leaves it unknown, and then no
        // line is ruled out: nothing is guessed from a view that does not say it.
        val facts = BallFacts(
            shot = outcome.shot,
            leftAlone = outcome.leftAlone,
            edge = outcome.isEdge == true,
            runs = outcome.runs,
            overRunsBefore = overRunsBeforeThisBall,
            overRuns = if (overComplete) overRunsThisOver else -1,
            wicketInOver = wicketInThisOver,
            bowlerSpin = outcome.bowlerSpin,
            unknown = outcome.shot == null && !outcome.leftAlone
        )
        // The headline is the umpire's news; `also` is what the batter did with it (patch 302).
        val call = CommentaryLibrary.categorizeBall(outcome)
        // The outcome sound and the voice commentary wait for the siren to finish on a no ball.
        sound.scheduleCommentary(if (outcome.isNoBall) 1500L else 400L) {
            sound.playOutcomeSounds(
                outcome.isWicket,
                outcome.runs,
                outcome.leftAlone,
                isEdge = outcome.isEdge == true,
                stumpsHit = outcome.dismissalType == DismissalType.BOWLED ||
                    outcome.dismissalType == DismissalType.STUMPED ||
                    outcome.dismissalType == DismissalType.RUN_OUT,
                isWide = outcome.isWide
            )
            if (outcome.isWicket) sound.vibrate(200, 100, 200) else if (outcome.runs >= 4) sound.vibrate(100)
            if (duckTimes > 0) sound.playDuck(duckTimes)
            // Patch 458: and the crowd's own roar, wordless, for any player.
            // Patch 535: the roar now covers the moments patch 458 said it covered and never did: a bowler's 3, 5 and 10 wickets, and a completed
            // hat-trick or double hat-trick. The hat-trick ball itself is a warning and still does not celebrate, and the horn and drum stay where they were.
            val bowlerHaul = bowlerWicketMilestone != null
            val hatTrickDone = hatTrick == CommentaryCategory.HAT_TRICK || hatTrick == CommentaryCategory.DOUBLE_HAT_TRICK
            val roarOnThisBall = bigMoment || bowlerHaul || hatTrickDone
            if (bigMoment) sound.playStadiumCelebration()
            if (roarOnThisBall) sound.playMilestoneCelebration()
            if (partnershipMilestone != null) sound.schedule(PARTNERSHIP_CELEBRATION_DELAY_MS) {
                sound.playStadiumCelebration()
                // Patch 535: and the crowd's roar, which a partnership never got. Only when nothing else on this ball roared, so two roars never cut each other off.
                if (!roarOnThisBall) sound.playMilestoneCelebration()
            }

            // The ball's own line first: see MatchAudioDirector.
            // Patch 503 tagged this ball line for the chatter rule. Patch 504 made chatter offline only, so the tag is now
            // harmless here rather than load-bearing: nothing can start a chatter line in an online match (see ChatterDirector).
            call.also?.let { sound.enqueueCommentary(it, facts, ball = true) }
            sound.enqueueCommentary(call.headline, facts, ball = true)
            if (newBatterCall) sound.enqueueCommentary(CommentaryCategory.NEW_BATTER, facts)
            if (freeHitCall) sound.enqueueCommentary(CommentaryCategory.FREE_HIT, facts)
            hatTrick?.let { sound.enqueueCommentary(it, facts) }
            bowlerWicketMilestone?.let { sound.enqueueCommentary(it, facts) }
            backToBack?.let { sound.enqueueCommentary(it, facts) }
            tripleBoundary?.let { sound.enqueueCommentary(it, facts) }
            batterMilestone?.let { sound.enqueueCommentary(it, facts) }
            teamMilestoneCategory?.let { sound.enqueueCommentary(it, facts) }
            partnershipMilestone?.let { sound.enqueueCommentary(it, facts) }
            if (overComplete) {
                sound.enqueueCommentary(CommentaryCategory.OVER_COMPLETE, facts)
                // Patch 420: the same sting at the end of an over online, from the same one-shot.
                sound.playOverSting()
            }
            overSummary?.let { sound.enqueueCommentary(it, facts) }
            overMoment?.let { sound.enqueueCommentary(it, facts) }
            // Patch 460: the man who will bowl the next over, last, as on the ordinary screen.
            if (newBowler) sound.enqueueCommentary(CommentaryCategory.NEW_BOWLER, facts)
            if (inningsEnded) sound.enqueueCommentary(CommentaryCategory.INNINGS_BREAK)
        }
    }

    /**
     * The ball as patch 198 played it, for a server that does not send the ball: the score is the only record of what it did, so only what the score can be sure of plays.
     */
    private fun onScoreOnlyBall(innings: Int, runs: Int, wickets: Int, overComplete: Boolean, inningsEnded: Boolean) {
        val sameInnings = innings == lastInnings
        val runsScored = if (sameInnings) (runs - lastRuns).coerceAtLeast(0) else 0
        val wicketFell = sameInnings && wickets > lastWickets
        val teamMilestone = sameInnings && runs / TEAM_MILESTONE_STEP > lastRuns / TEAM_MILESTONE_STEP
        // 400ms after the ball, as on the ordinary screen: the ball's travel time before the crowd and the effect.
        sound.schedule(400L) {
            if (sameInnings) {
                sound.playBowlRelease()
                sound.playOutcomeSounds(isWicket = wicketFell, runs = runsScored)
                if (wicketFell) sound.vibrate(200, 100, 200) else if (runsScored >= 4) sound.vibrate(100)
                if (teamMilestone) sound.playStadiumCelebration()
                if (overComplete) {
                    sound.enqueueCommentary(CommentaryCategory.OVER_COMPLETE)
                    // Patch 420: and on the score-only path, which is the same end of the same over.
                    sound.playOverSting()
                }
            }
            if (inningsEnded) sound.enqueueCommentary(CommentaryCategory.INNINGS_BREAK)
        }
    }

    /** A new innings: the counts that carry across balls start again, as on the ordinary screen. */
    private fun resetTrackers() {
        lastBoundary = 0
        overRuns = 0
        overWickets = 0
        overFours = 0
        overSixes = 0
        streakBowlerId = ""
        streak = 0
        lastBowlerId = ""
        lastPartnership = 0
        batterRuns.clear()
        bowlerWickets.clear()
        // Patch 456: the per-ball flags and who has faced a ball start again with the innings, as they do on the ordinary screen.
        moments.reset()
        batterSeen.clear()
    }

    /**
     * Patch 456: whether this view is the first time a player rated 90 or more is at the crease or bowling this innings, which is the moment an ordinary match plays the
     * horn and drum for him. The view sends the current bowler with his rating and the two batters' ids; a batter's rating is read if a server ever sends one, and a
     * missing rating counts as 0, so a field the server does not send can never invent an entrance.
     */
    private fun starEntranceFor(v: JsonObject, innings: Int): Boolean {
        var star = false
        val bowler = v.obj("bowler")
        val bowlerId = bowler?.str("id") ?: ""
        if ((bowler?.int("rating") ?: 0) >= STAR_RATING && bowlerId.isNotEmpty() && starSeen.add("$innings:bowl:$bowlerId")) {
            star = true
        }
        val strikerId = v.str("strikerId") ?: ""
        if ((v.int("strikerRating") ?: 0) >= STAR_RATING && strikerId.isNotEmpty() && starSeen.add("$innings:bat:$strikerId")) {
            star = true
        }
        val nonStrikerId = v.str("nonStrikerId") ?: ""
        if ((v.int("nonStrikerRating") ?: 0) >= STAR_RATING && nonStrikerId.isNotEmpty() && starSeen.add("$innings:bat:$nonStrikerId")) {
            star = true
        }
        return star
    }

    /** The ball the server sent, as the engine's own BallOutcome, so the same commentary line and the same sounds are chosen as in an ordinary match. */
    private fun outcomeOf(ball: JsonObject): BallOutcome = BallOutcome(
        runs = ball.int("runs") ?: 0,
        isWicket = ball.bool("isWicket") == true,
        isWide = ball.bool("isWide") == true,
        isNoBall = ball.bool("isNoBall") == true,
        extraRuns = ball.int("extraRuns") ?: 0,
        batsmanId = ball.str("strikerId") ?: "",
        bowlerId = ball.str("bowlerId") ?: "",
        commentary = "",
        dismissalType = dismissalOf(ball.str("dismissalType")),
        isEdge = ball.bool("isEdge"),
        leftAlone = ball.bool("leftAlone") == true,
        byes = ball.int("byes") ?: 0,
        legByes = ball.int("legByes") ?: 0,
        // Patch 282: the shot and the bowler's style, so the commentary line for an online ball is
        // picked with the same facts as an ordinary one. An older server sends neither.
        shot = ball.str("shot")?.let { name -> enumValues<NamedShot>().firstOrNull { it.name == name } },
        bowlerSpin = ball.bool("bowlerSpin") == true
    )

    private fun dismissalOf(name: String?): DismissalType? =
        if (name == null) null else enumValues<DismissalType>().firstOrNull { it.name == name }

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
        /** Patch 458: how often a four raises a title chant, the ordinary screen's own dial. */
        const val FOUR_CHANT_CHANCE = 0.25
        const val PARTNERSHIP_CELEBRATION_DELAY_MS = 3500L
        /** Patch 501: how long after a four or a six the music starts, the ordinary screen's own delay (MatchAudioDirector.BOUNDARY_MUSIC_DELAY_MS). */
        const val BOUNDARY_MUSIC_DELAY_MS = 1_200L
        // Patch 456: the ordinary match's own star dials (MatchAudioDirector.STAR_RATING and STAR_ENTRANCE_DELAY_MS).
        const val STAR_RATING = 90
        const val STAR_ENTRANCE_DELAY_MS = 700L
    }
}
