package com.cricketsim.audio

import com.cricketsim.logic.BallFacts
import com.cricketsim.logic.BallOutcome
import com.cricketsim.logic.CommentaryCategory
import com.cricketsim.logic.CommentaryLibrary
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.DrsSystem
import com.cricketsim.logic.MatchEngine
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.PlayerAwards
import kotlin.math.abs
import kotlin.math.min

/**
 * Decides what to play, and when, for each thing that happens in a match.
 * It is the audio half of pages/match.tsx's handlePlayBall and its
 * neighbours (checkInningsAndMatchEnd, handleResumeFromRain,
 * beginBattingFlow's fielding-change announcement, computeCrowdTension),
 * which live in the web's match screen rather than in helpers/ — so, like
 * AiSituation, they were never part of the logic port. The audio helpers
 * themselves are in SoundEngine.
 *
 * It keeps the running state the web keeps in refs and needs for the
 * "special event" commentary: the previous boundary (for back-to-back
 * fours and sixes), how many fours and sixes this over, the runs this
 * over (for tight and expensive overs), and the current bowler's run of
 * consecutive wickets (for hat-tricks). All of it counts legal deliveries
 * only, as the web does, and is reset at each innings.
 *
 * One instance per match screen.
 */
// Patch 175 dials: the rating that makes a player a star, how long after the delivery his entrance sounds, the team milestone (every this many runs), and how long after the
// ball a partnership milestone sounds (so it comes after the batter's or team's own milestone).
private const val STAR_RATING = 90
private const val STAR_ENTRANCE_DELAY_MS = 700L
private const val TEAM_MILESTONE_STEP = 50
// Patch 458: how often a four raises a title chant. A six always does, and a milestone owns the crowd moment outright.
private const val FOUR_CHANT_CHANCE = 0.25
private const val PARTNERSHIP_CELEBRATION_DELAY_MS = 3500L
// Patch 501: how long after a four or a six the music starts. The boundary sound runs for about 1.4 s from 400 ms and the crowd swell for 2.4 s, so 1.2 s is the
// point where the ball's own sound is finishing: the six is heard as the six first, and the track has the room after it instead of fighting it.
private const val BOUNDARY_MUSIC_DELAY_MS = 1_200L

class MatchAudioDirector(private val services: GameServices) {

    private val sound: SoundEngine get() = services.sound

    private var lastBoundary = 0 // 0 none, 4 or 6
    private var overRuns = 0
    private var overWickets = 0
    private var overFours = 0
    private var overSixes = 0
    private var streakBowlerId = ""
    private var streak = 0
    private var freeHitPending = false
    private var closeFinishSpoken = false
    // Patch 460: the bowler on the last ball, so a change of bowler is noticed the way the hat-trick streak notices one; whether the innings-start line has
    // been said; and whether the batting side has been told its last review has gone.
    private var lastBowlerId = ""
    private var inningsStartSpoken = false
    private var noReviewsSpoken = false

    private fun resetTrackers() {
        lastBoundary = 0
        overRuns = 0
        overWickets = 0
        overFours = 0
        overSixes = 0
        streakBowlerId = ""
        streak = 0
        freeHitPending = false
        closeFinishSpoken = false
        lastBowlerId = ""
        noReviewsSpoken = false
    }

    /**
     * How close the match feels, 0..1 (web: computeCrowdTension). In the
     * second innings it comes straight from the win probability — near 50
     * is a nail-biter (full tension), a near-certain result either way is
     * calm. The first innings has no target to be close to, so tension just
     * creeps up gently as wickets fall.
     */
    private fun tensionFor(state: MatchState): Float {
        if (state.currentInnings >= 2 && state.target != null) {
            val winProbability = MatchEngine.calculateWinProbability(state)
            return (1.0 - abs(winProbability - 50) / 50.0).coerceIn(0.0, 1.0).toFloat()
        }
        return (min(1.0, state.score.wickets / 10.0) * 0.5).toFloat()
    }

    /**
     * Patch 504: the trigger map's one entry point. Every moment calls this and nothing else, so the floor, the cap and
     * which moments are live are decided in one file (ChatterDirector) rather than in eighteen places.
     */
    fun chatter(moment: ChatterMoment) {
        ChatterDirector.onMoment(moment, sound)
    }

    fun startAmbience(state: MatchState) {
        // Patch 504: a new offline match starts with no chatter floor, no count, and the online gate open.
        ChatterDirector.reset()
        com.cricketsim.audio.ChatterDirector.setSuppressed(false)
        sound.startCrowdAmbience()
        sound.setCrowdTension(tensionFor(state))
        // Patch 460: the match beginning, said once over the crowd that has just come up. Only at the very start of the first innings: a match resumed from a save is
        // not a beginning and says nothing, and the second innings belongs to CHASE_ON. It goes through the same queue as every other line, so the first ball's own
        // commentary takes over the moment the ball is bowled, exactly as it does for any other line.
        if (!inningsStartSpoken && state.currentInnings == 1 && state.score.runs == 0 &&
            state.score.wickets == 0 && state.score.overs == 0 && state.score.balls == 0
        ) {
            inningsStartSpoken = true
            sound.enqueueCommentary(CommentaryCategory.INNINGS_START)
        }
    }

    fun stopAmbience() {
        sound.stopCrowdAmbience()
    }

    fun updateTension(state: MatchState) {
        sound.setCrowdTension(tensionFor(state))
    }

    /** The ball leaves the bowler's hand: the whoosh, and cut off any commentary still running from the last ball. */
    fun onDelivery(state: MatchState? = null) {
        sound.playBallDelivery()
        sound.stopCommentary()
        if (state != null) checkStarEntrance(state)
    }

    // Patch 175: a player rated 90 or more makes an entrance. Once per player per innings, at the first delivery after he is at the crease (a batter) or bowling (a bowler).
    // Set STAR_ENTRANCE_EVERY_OVER... is not built: it is once per innings. STAR_RATING is the rating needed; the delay lets the delivery's own sounds go first.
    private val starSeen = HashSet<String>()

    private fun checkStarEntrance(state: MatchState) {
        val innings = state.currentInnings
        val names = mutableListOf<String>()
        for (batter in listOf(state.currentBatsmen.first, state.currentBatsmen.second)) {
            if (batter.battingRating >= STAR_RATING && starSeen.add("$innings:bat:${batter.id}")) names.add(batter.name)
        }
        val bowler = state.currentBowler
        if (bowler.bowlingRating >= STAR_RATING && starSeen.add("$innings:bowl:${bowler.id}")) names.add(bowler.name)
        if (names.isEmpty()) return
        sound.schedule(STAR_ENTRANCE_DELAY_MS) {
            sound.playStadiumCelebration()
            // Patch 462: the entrance music starts HERE, with the announcement rather than after it, so it runs underneath the commentator instead of
            // following him. Only a player with a title has an announcement to run under; a man with no title keeps the fanfare alone, as he does with the line.
            val title = names.firstNotNullOfOrNull { CommentaryLibrary.titleFor(it) }
            if (title != null) sound.playEntranceMusic()
            // Patch 457: and his title, the lead line and the co-commentator's answer, queued behind the ball's own line as any other pair is. It is queued after
            // the delivery's commentary on purpose: the ball is the news and the entrance is the colour that follows it. A player with no title keeps the fanfare
            // and nothing is invented for him: see CommentaryLibrary.NO_TITLE.
            title?.let { sound.enqueueCommentaryPair(it) }
            // Patch 458: and the crowd's own chant of that title, when a chant was recorded for it. The chant waits for the queue like any other sound, so it cannot
            // land on top of the line the entrance has just queued.
            names.firstNotNullOfOrNull { CommentaryLibrary.chantFor(it) }?.let { sound.playTitleChantWhenClear(it) }
        }
    }

    /**
     * The AI captain has just re-set its field for the coming delivery.
     * Every change is announced on screen; a full voice line is reserved for
     * a real tactical reset (three or more fielders moving at once, like a
     * bouncer or yorker trap), so a one-fielder shuffle isn't constant chatter.
     */
    fun onFieldChanges(changes: List<String>) {
        if (changes.size >= 3) sound.enqueueCommentary(CommentaryCategory.FIELDING_CHANGE)
    }

    /**
     * A ball has been resolved. `before` is the state it was bowled in and
     * `after` the state straight after it (before any innings switch).
     * The outcome's sound and its commentary play 400ms later, as on the
     * web, standing in for the ball's travel time.
     */
    fun onBallResolved(before: MatchState, after: MatchState, outcome: BallOutcome) {
        // A no-ball is announced by the siren. When the batter was the user, the siren already
        // sounded as the delivery was revealed (BattingScreen) and is not repeated. The flag is
        // taken for EVERY ball so one left over from a ball abandoned part-way can never
        // silence a later siren.
        // The ball leaves the bowler's hand the moment the batter's shot, intent and timing are done.
        sound.playBowlRelease()
        val sirenAlreadySounded = sound.takeSirenSounded()
        if (outcome.isNoBall && !sirenAlreadySounded) sound.playNoBallSiren()
        // The umpire's own calls, in his voice: wide ball, and no ball with the free hit that follows it.
        if (outcome.isWide) sound.playUmpire("um_wide")
        // A free hit follows a no ball in limited-overs cricket only: there is none in a Test (patch 149), so the umpire says "No ball" and nothing more,
        // and the commentary leaves out the lines that talk about a free hit.
        val freeHitsApply = before.format != com.cricketsim.logic.MatchFormat.TEST
        CommentaryLibrary.freeHitsApply = freeHitsApply
        // The delivery after a no ball is the free hit, and only in limited overs. Read before the
        // flag is moved on, so the line lands on the ball it describes rather than the one before it.
        val onFreeHit = freeHitPending && freeHitsApply
        freeHitPending = outcome.isNoBall && freeHitsApply
        if (outcome.isNoBall) {
            if (freeHitsApply) sound.playUmpire("um_no_ball", "um_free_hit") else sound.playUmpire("um_no_ball")
        }
        // Playing it marked it sounded; clear that again so it only ever covers this one ball.
        sound.takeSirenSounded()

        val strikerId = before.currentBatsmen.first.id
        val strikerRunsBefore = before.currentInningsData.batsmanStats.firstOrNull { it.playerId == strikerId }?.runs ?: 0
        // A man on nought balls faced is facing his first delivery: both openers at the top, then
        // every batter after a wicket. A wide or a no ball is not a ball faced, so it does not count.
        val strikerBallsBefore = before.currentInningsData.batsmanStats
            .firstOrNull { it.playerId == strikerId }?.ballsFaced ?: 0
        val newBatter = strikerBallsBefore == 0 && !outcome.isWide && !outcome.isNoBall
        val strikerRunsAfter = after.currentInningsData.batsmanStats.firstOrNull { it.playerId == strikerId }?.runs ?: strikerRunsBefore
        val partnershipBefore = before.currentInningsData.currentPartnership.totalRuns
        val partnershipAfter = after.currentInningsData.currentPartnership.totalRuns
        val bowlerId = before.currentBowler.id
        // Patch 460: a change of bowler. The same test the hat-trick streak uses: the man on this ball against the man on the last one. The first ball of an
        // innings has no last one, so the opening bowler is never announced as a change.
        val newBowler = lastBowlerId.isNotEmpty() && lastBowlerId != bowlerId
        lastBowlerId = bowlerId
        val bowlerWicketsBefore = before.currentInningsData.bowlerStats.firstOrNull { it.playerId == bowlerId }?.wickets ?: 0
        val bowlerWicketsAfter = after.currentInningsData.bowlerStats.firstOrNull { it.playerId == bowlerId }?.wickets ?: bowlerWicketsBefore
        val isOverComplete = after.score.balls == 0 && after.score.overs > before.score.overs

        val milestone = CommentaryLibrary.getMilestoneCrossed(strikerRunsBefore, strikerRunsAfter)
        // Patch 458: the team's own milestone is read here rather than inside the sound block below, so the chant decision and the celebration read the same value.
        val teamMilestone = after.score.runs / TEAM_MILESTONE_STEP > before.score.runs / TEAM_MILESTONE_STEP
        // Patch 460: the team's fifty and hundred get a line of their own, read from the same crossing the horn and drum use. The step above still decides the
        // celebration, so a hundred is still one roar and not two; this only says which line the voices get, and only for the two marks that have one.
        val teamMilestoneCategory = when {
            before.score.runs < 100 && after.score.runs >= 100 -> CommentaryCategory.TEAM_100
            before.score.runs < 50 && after.score.runs >= 50 -> CommentaryCategory.TEAM_50
            else -> null
        }
        // Patch 460: the batting side's last review has just gone. Only a review that was LOST raises the count, so this cannot fire on a review that was kept, and
        // only the batting side is counted here: the fielding side's allowance is a separate count and these lines are about taking the umpire at his word.
        val noReviews = !noReviewsSpoken && after.drsReviewsUsed > before.drsReviewsUsed &&
            DrsSystem.reviewsRemaining(after) == 0
        if (noReviews) noReviewsSpoken = true
        // A milestone on this ball owns the crowd moment: the roar plays and any chant for the same ball is dropped.
        val bigMoment = milestone != null || teamMilestone
        // On a wicket ball the partnership total is unchanged, so this only
        // ever fires on a genuine scoring ball.
        val partnershipMilestone = CommentaryLibrary.getPartnershipMilestoneCrossed(partnershipBefore, partnershipAfter)
        // A run out is not the bowler's wicket, so it never counts towards a haul or a hat-trick.
        val bowlerWicketMilestone = if (outcome.isWicket && outcome.dismissalType != DismissalType.RUN_OUT) {
            CommentaryLibrary.getBowlerWicketMilestoneCrossed(bowlerWicketsBefore, bowlerWicketsAfter)
        } else {
            null
        }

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

        // Patch 458: the crowd's chant of the striker's title. Always on a six, and now and then on a four, because a four is the commonest boundary and a crowd that
        // sang every one of them would wear the chant out. A milestone on the same ball wins: the roar is the bigger moment and two crowd moments at once read as a mistake.
        // A player with no recorded chant (every title outside the six, and Hazlewood, who has no title at all) simply gets nothing, and his name is never spoken.
        if (!bigMoment && !outcome.isWide && !outcome.isNoBall) {
            val chantWanted = outcome.runs == 6 || (outcome.runs == 4 && Math.random() < FOUR_CHANT_CHANCE)
            if (chantWanted) {
                CommentaryLibrary.chantFor(before.currentBatsmen.first.name)?.let { sound.playTitleChantWhenClear(it) }
            }
        }
        // Patch 462: the boundary music, on every four and every six, and never on a milestone: those already have the roar and the horn and he does not want music
        // there. One piece of music at a time, so a boundary during the entrance music is dropped rather than stacked (SoundEngine.playMatchMusic). The chant above
        // and this can sound together on a six: the chant is the crowd, the music is the PA. Patch 501: it starts 1.2 s after the ball, not on it, so the boundary
        // sound has had its moment first.
        if (!bigMoment && !outcome.isWide && !outcome.isNoBall && (outcome.runs == 4 || outcome.runs == 6)) {
            sound.playBoundaryMusicAfter(BOUNDARY_MUSIC_DELAY_MS)
        }
        // Patch 510: a wicket is a music moment too, and so is the wicket that brings a bowler a haul or a hat-trick - which is a wicket, so this covers both.
        // It waits the same 1.2 s as a boundary, which puts it after the wicket sound and under the roar rather than on top of the ball. It does not replace
        // the roar or the commentary: the roar is a one-shot effect and the music is its own player, so a wicket is heard as the ball, the roar, the line, and
        // the PA track coming up underneath all three at 0.22 of full scale. A run out counts too: the crowd reacts to it the same way.
        if (!outcome.isWide && !outcome.isNoBall && outcome.isWicket) {
            sound.playBoundaryMusicAfter(BOUNDARY_MUSIC_DELAY_MS)
        }

        // Wides and no-balls DO count toward runs conceded in the over. The total is kept before and
        // after this ball: the end-of-over lines say what the over cost, and a dot's "he has not
        // scored for a while" is only true of an over with nothing in it.
        val overRunsBeforeThisBall = overRuns
        overRuns += outcome.runs + outcome.extraRuns
        val overRunsThisOver = overRuns
        if (outcome.isWicket) overWickets++
        val wicketInThisOver = overWickets > 0
        var overSummary: CommentaryCategory? = null
        var overMoment: CommentaryCategory? = null
        if (isOverComplete) {
            // A maiden is its own moment, and calling it a tight over undersells six balls that
            // never offered a run.
            // Patch 460: a maiden with a wicket in it is its own moment and REPLACES the plain maiden, rather than being played after it: one over gets one line
            // about what it was worth, and a wicket maiden is the bigger fact of the two.
            if (overRuns == 0 && overWickets > 0) overSummary = CommentaryCategory.WICKET_MAIDEN
            else if (overRuns == 0) overSummary = CommentaryCategory.MAIDEN_OVER
            else if (overRuns < 5) overSummary = CommentaryCategory.TIGHT_OVER
            else if (overRuns > 12) overSummary = CommentaryCategory.EXPENSIVE_OVER
            overMoment = overMomentFor(before, after)
            overRuns = 0
            overWickets = 0
            overFours = 0
            overSixes = 0
        }

        // Patch 174: a duck (out for no runs) quacks once; a golden duck (out on the first ball he faced) quacks three times. The batter who has just gone out is the one
        // who is out now and was not before (so a run out of either batter counts too).
        val outBefore = before.currentInningsData.batsmanStats.filter { it.isOut }.map { it.playerId }.toSet()
        val duckBat = if (outcome.isWicket) {
            after.currentInningsData.batsmanStats.firstOrNull { it.isOut && it.playerId !in outBefore && it.runs == 0 }
        } else {
            null
        }
        val duckTimes = if (duckBat == null) 0 else if (duckBat.ballsFaced == 1) 3 else 1

        // What the ball actually was, in the terms the lines use (see CommentaryLibrary.BallFacts).
        // Read from the outcome itself, which is where the text commentary reads the same facts, so
        // the voice and the text cannot describe different balls.
        val facts = BallFacts(
            shot = outcome.shot,
            leftAlone = outcome.leftAlone,
            edge = outcome.isEdge == true,
            runs = outcome.runs,
            overRunsBefore = overRunsBeforeThisBall,
            overRuns = if (isOverComplete) overRunsThisOver else -1,
            wicketInOver = wicketInThisOver,
            bowlerSpin = outcome.bowlerSpin,
            // An older save (or a replayed ball) carries no shot: then no line is ruled out.
            unknown = outcome.shot == null && !outcome.leftAlone
        )
        // The headline is the umpire's news; `also` is the second thing worth saying when the ball was
        // two things at once, which is a no ball the batter hit (patch 302).
        val call = CommentaryLibrary.categorizeBall(outcome)
        // The outcome sound and the voice commentary wait for the siren to finish on a no-ball.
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
            // Patch 504: the three outcomes that have their own chatter moment.
            if (outcome.isWicket) chatter(ChatterMoment.WICKET)
            if (!outcome.isWicket && outcome.runs >= 4) chatter(ChatterMoment.BOUNDARY)
            if (!outcome.isWicket && outcome.runs == 0) chatter(ChatterMoment.BEATEN)
            // Patch 175: the stadium horn and drum for a batter's milestone (50, 100, 150, 200, 250) or the team's (every 50 runs), now; and for a partnership milestone a few seconds later.
            // Patch 458: the milestone roar joins the horn and drum. It is the crowd itself, wordless, so it is tied to no player and no title.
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

            // The ball's own line goes first and everything else queues behind it: the next delivery
            // stops whatever is still queued, so a moment line put in front of it could be all the
            // player ever heard about that ball.
            // Patch 503: these two are the ball's own line, and the chatter layer may never cover them.
            call.also?.let { sound.enqueueCommentary(it, facts, ball = true) }
            sound.enqueueCommentary(call.headline, facts, ball = true)
            // Patch 613: a man who leaves the field hurt is not out. The wickets do not move, no ball category says
            // "retired hurt", and the injury is applied inside the over that has just ended, in a layer that has no
            // sound of its own. Both states are in hand here, so it is read off them: a batsman marked RETIRED_HURT
            // now and not before is the man who has just walked off. It is said after the ball's own line and before
            // the new man comes in, which is the order it happened in.
            val justRetiredHurt = after.currentInningsData.batsmanStats.firstOrNull { now ->
                now.dismissalType == DismissalType.RETIRED_HURT &&
                    before.currentInningsData.batsmanStats.none { was ->
                        was.playerId == now.playerId && was.dismissalType == DismissalType.RETIRED_HURT
                    }
            }
            if (justRetiredHurt != null) sound.enqueueCommentary(CommentaryCategory.RETIRED_HURT)
            if (newBatter) {
                sound.enqueueCommentary(CommentaryCategory.NEW_BATTER, facts)
                chatter(ChatterMoment.NEW_BATTER)
            }
            if (onFreeHit) sound.enqueueCommentary(CommentaryCategory.FREE_HIT, facts)
            hatTrick?.let { sound.enqueueCommentary(it, facts) }
            bowlerWicketMilestone?.let { sound.enqueueCommentary(it, facts) }
            backToBack?.let { sound.enqueueCommentary(it, facts) }
            tripleBoundary?.let { sound.enqueueCommentary(it, facts) }
            milestone?.let { sound.enqueueCommentary(it, facts) }
            teamMilestoneCategory?.let { sound.enqueueCommentary(it, facts) }
            partnershipMilestone?.let { sound.enqueueCommentary(it, facts) }
            if (isOverComplete) {
                sound.enqueueCommentary(CommentaryCategory.OVER_COMPLETE, facts)
                // Patch 420: the end-of-over sting, beside the line rather than in the queue.
                sound.playOverSting()
                // Patch 504: the end of an over is a chatter moment now, and whether it speaks is ChatterDirector's answer.
                chatter(ChatterMoment.OVER_END)
            }
            overSummary?.let { sound.enqueueCommentary(it, facts) }
            if (overSummary == CommentaryCategory.TIGHT_OVER) chatter(ChatterMoment.TIGHT_OVER)
            overMoment?.let { sound.enqueueCommentary(it, facts) }
            if (overMoment != null) chatter(ChatterMoment.CHASE)
            // Patch 460: the man who will bowl the next over, last, because he is about what comes next rather than about the ball just bowled. And the batting
            // side's last review, which is a pause in play rather than a ball, so it comes after everything the ball itself had to say.
            if (newBowler) {
                sound.enqueueCommentary(CommentaryCategory.NEW_BOWLER, facts)
                chatter(ChatterMoment.BOWLER_CHANGE)
            }
            if (noReviews) sound.enqueueCommentary(CommentaryCategory.NO_REVIEWS, facts)
        }
    }

    /**
     * The one extra thing worth saying at the end of this over, if any: the innings changing gear,
     * a chase getting away from the side batting second, or a finish coming down to the last few
     * balls. Each is rare by design, so this never stacks a second line onto an ordinary over.
     */
    private fun overMomentFor(before: MatchState, after: MatchState): CommentaryCategory? {
        val limit = after.oversLimit
        val overs = after.score.overs
        if (after.currentInnings >= 2 && after.target != null) {
            val need = after.target - after.score.runs
            val ballsLeft = (limit - overs) * 6 - after.score.balls
            if (!closeFinishSpoken && ballsLeft in 1..6 && need in 1..8) {
                closeFinishSpoken = true
                return CommentaryCategory.CLOSE_FINISH
            }
            // Only on the over the required rate crosses ten, not on every over it stays there.
            val ballsBefore = (limit - before.score.overs) * 6 - before.score.balls
            val needBefore = after.target - before.score.runs
            val rateAfter = if (ballsLeft > 0) need * 6.0 / ballsLeft else 0.0
            val rateBefore = if (ballsBefore > 0) needBefore * 6.0 / ballsBefore else 0.0
            if (ballsLeft > 6 && rateBefore < 10.0 && rateAfter >= 10.0) {
                return CommentaryCategory.CHASE_PRESSURE
            }
        }
        val powerplayEnd = when (after.format) {
            com.cricketsim.logic.MatchFormat.T20 -> 6
            com.cricketsim.logic.MatchFormat.ODI -> 10
            com.cricketsim.logic.MatchFormat.T10 -> 6
            else -> 0
        }
        if (powerplayEnd > 0 && overs == powerplayEnd) return CommentaryCategory.POWERPLAY_END
        val deathStart = when (after.format) {
            com.cricketsim.logic.MatchFormat.T20 -> 16
            com.cricketsim.logic.MatchFormat.ODI -> 40
            com.cricketsim.logic.MatchFormat.T10 -> 7
            else -> 0
        }
        if (deathStart > 0 && overs == deathStart) return CommentaryCategory.DEATH_OVERS
        return null
    }

    fun onRainStarted() {
        sound.startRainAmbience()
        chatter(ChatterMoment.RAIN)
        sound.enqueueCommentary(CommentaryCategory.RAIN_START)
    }

    /**
     * Play resumes. A second-innings interruption revises the chase target
     * immediately, so its DLS commentary belongs here; a first-innings one
     * is announced at the innings break, once the final score is known.
     */
    fun onRainResumed(secondInningsInterruption: Boolean) {
        sound.stopRainAmbience()
        sound.enqueueCommentary(CommentaryCategory.RAIN_STOP)
        if (secondInningsInterruption) sound.enqueueCommentary(CommentaryCategory.DLS_REVISED)
    }

    /**
     * A drinks break begins: the sound of a drink, then the commentators remark on it. Both are
     * held back a moment so they don't run over the last ball's own sounds and commentary.
     */
    fun onDrinksStarted() {
        chatter(ChatterMoment.DRINKS)
        sound.schedule(1200L) { sound.playDrinksBreak() }
        sound.schedule(2600L) { sound.enqueueCommentary(CommentaryCategory.DRINKS_START) }
    }

    /** The drinks break is over and play is about to restart. */
    fun onDrinksEnded() {
        sound.enqueueCommentary(CommentaryCategory.DRINKS_END)
    }

    /** The scores are level: the crowd erupts, then the commentators announce a Super Over. */
    fun onSuperOverAnnounced() {
        chatter(ChatterMoment.SUPER_OVER)
        sound.swellCrowd(2600)
        sound.schedule(1500L) { sound.enqueueCommentary(CommentaryCategory.SUPER_OVER_ANNOUNCE) }
    }

    /** The Super Over's first ball is about to be bowled. */
    fun onSuperOverStarted() {
        sound.swellCrowd(2200)
        sound.enqueueCommentary(CommentaryCategory.SUPER_OVER_START)
    }

    /** `switched` is the state after MatchStateMachine.switchInnings. */
    fun onInningsBreak(switched: MatchState) {
        if (switched.dlsRevised) sound.enqueueCommentary(CommentaryCategory.DLS_REVISED)
        val test = switched.test
        if (test == null) {
            sound.enqueueCommentary(CommentaryCategory.INNINGS_BREAK)
            // Patch 460: and the reply beginning, which is the second innings and only when there is a target to chase. It is queued behind the innings-break
            // line rather than instead of it: one is the innings ending and the other is the chase starting, and a real box says both.
            if (switched.currentInnings == 2 && switched.target != null) {
                sound.enqueueCommentary(CommentaryCategory.CHASE_ON)
            }
        } else if (test.followOn && switched.currentInnings == 3) {
            // A Test's own innings-end and declaration lines were queued when the innings ended; the generic "chase" lines do not fit.
            sound.enqueueCommentary(CommentaryCategory.TEST_FOLLOW_ON)
        }
        resetTrackers()
        // Patch 504: a new innings is a new match to the ear: the chatter count and the floor start again, and the
        // innings break itself is a moment.
        ChatterDirector.newInnings()
        chatter(ChatterMoment.INNINGS_BREAK)
        sound.setCrowdTension(tensionFor(switched))
    }

    // ---- Five-day Test (logic/TestMatch.kt): the commentary queues behind the last ball's own lines. ----

    /** Lunch or tea (a session ends) or stumps (the day ends). */
    fun onTestBreakStarted(stumps: Boolean) {
        // Patch 504: lunch, tea or stumps is the longest pause a Test has, and the one place a captain has time to talk.
        chatter(ChatterMoment.TEST_BREAK)
        sound.enqueueCommentary(if (stumps) CommentaryCategory.TEST_DAY_END else CommentaryCategory.TEST_SESSION_END)
    }

    /** Play is about to resume: a new session, or a new day. */
    fun onTestPlayResumes(newDay: Boolean) {
        sound.enqueueCommentary(if (newDay) CommentaryCategory.TEST_DAY_START else CommentaryCategory.TEST_SESSION_START)
    }

    /** The new ball is taken; held back a moment so the spoken line comes first. */
    fun onTestNewBall() {
        sound.schedule(2600L) { sound.enqueueCommentary(CommentaryCategory.TEST_NEW_BALL) }
    }

    fun onTestDeclaration() {
        sound.enqueueCommentary(CommentaryCategory.TEST_DECLARATION)
    }

    fun onTestInningsEnded() {
        sound.enqueueCommentary(CommentaryCategory.TEST_INNINGS_END)
    }

    /**
     * Says `text` once the commentary has finished, so a long announcement and a commentary clip never run over each other
     * (gives up waiting after about 20 seconds).
     */
    fun speakWhenQuiet(text: String, waited: Int = 0, speak: (String) -> Unit) {
        sound.schedule(500L) {
            if (sound.isCommentaryBusy() && waited < 40) speakWhenQuiet(text, waited + 1, speak) else speak(text)
        }
    }

    /**
     * The end of a match: what is said, what is heard, and whether the ground stays. The commentary carries on over the result screen.
     * A drawn Test has its own lines. Patch 660 changed two things here: the win line is only said when he won, and the end of a match no
     * longer stops the crowd at all - it goes with the screen.
     */
    fun onMatchEnded(drawn: Boolean = false, state: MatchState? = null) {
        chatter(ChatterMoment.MATCH_END)
        // Patch 660: who won decides what he hears. The win line used to be queued for every finished match, so a loss was told "that's
        // the winning moment". It is now said only when HIS team won. A drawn Test keeps its own line, and a match with no result says
        // nothing: winnerId is null for a tie, an abandoned match and one the rain cut short, and none of those is a win.
        val won = state != null && state.winnerId != null && state.winnerId == state.userTeam.id
        // Patch 661: a loss is the other half of that: somebody won and it was not him. A draw and a match with no result are neither,
        // so neither gets the loss sound.
        val lost = state != null && !drawn && state.winnerId != null && state.winnerId != state.userTeam.id
        when {
            drawn -> sound.enqueueCommentary(CommentaryCategory.TEST_DRAW)
            // Patch 661: only a state that says he won earns the win line. A caller that hands over no state now says nothing at all:
            // there is one caller today (MatchScreen) and it always passes the state, so nothing that exists changes, and a future
            // caller without one is silent rather than told it has won.
            state != null && won -> sound.enqueueCommentary(CommentaryCategory.MATCH_WIN)
        }
        // Patch 460: the Player of the Match, queued behind the result so the result is never talked over. The award is the game's own (PlayerAwards), the same one
        // the tournament uses and the same one the result screen already announces by voice, so nothing new is decided here and no scoring rule changes; the lines
        // carry no name, because no clip in the library can say one. A match nobody batted in has no award and says nothing.
        if (state != null && PlayerAwards.playerOfTheMatch(state) != null) {
            sound.enqueueCommentary(CommentaryCategory.PLAYER_OF_MATCH)
        }
        // Patch 660: THE GROUND STAYS, WHICHEVER WAY THE MATCH WENT. The crowd used to be stopped at the instant the match ended, which he heard
        // as the ground being cut off while he was still reading the result. It now carries on under the win or the loss and under whatever he
        // reads next - the result, the scorecard - and it leaves when he leaves the match screen (onMatchScreenLeft, below). The menu music
        // stays away while it runs, because startMenuMusic does nothing while a crowd is sounding.
        if (won) sound.playMatchVictory() else if (lost) sound.playMatchLoss()
        // Nothing to keep if the crowd never started (a pack with no crowd recording, say): the old ending puts the menu music back.
        if (!sound.isCrowdSounding()) sound.stopCrowdAmbience()
    }

    /**
     * Patch 512: the commentary box reacts to a career sledge. The sledge page calls this a beat after his answer, so the two men in the box are
     * the ones who reply to it, in their own recorded voices. It is a moment rather than a ball, so it is queued exactly as the toss and the pitch
     * report are, and it obeys the AI-commentary setting like every other line: off means nothing is said, and a single-voice setting plays that
     * voice alone.
     */
    fun onSledgeReaction() {
        sound.enqueueCommentary(CommentaryCategory.SLEDGE_REACTION)
    }

    fun onMatchScreenLeft() {
        sound.stopCrowdAmbience()
        sound.stopRainAmbience()
        sound.stopCommentary()
        // Patch 462: the music goes with the screen, so a 13 s entrance cannot follow him into the scorecard.
        sound.stopMatchMusic()
    }
}
