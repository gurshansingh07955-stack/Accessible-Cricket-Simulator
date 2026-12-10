package com.cricketsim.server

import com.cricketsim.logic.BallOutcome
import com.cricketsim.ui.match.BallResult
import com.cricketsim.logic.BattingDecision
import com.cricketsim.logic.BattingSystem
import com.cricketsim.logic.CatchChance
import com.cricketsim.logic.CatchDrops
import com.cricketsim.logic.CatchOutcome
import com.cricketsim.logic.BowlingAngle
import com.cricketsim.logic.BowlingLine
import com.cricketsim.logic.BowlingQualityTier
import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.BowlingVariation
import com.cricketsim.logic.CoinSide
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.DismissalType
import com.cricketsim.logic.DrsCase
import com.cricketsim.logic.DrsReport
import com.cricketsim.logic.DrsSystem
import com.cricketsim.logic.DrsVerdict
import com.cricketsim.logic.FieldingDepth
import com.cricketsim.logic.FieldingKind
import com.cricketsim.logic.FieldingSystem
import com.cricketsim.logic.FieldingSector
import com.cricketsim.logic.FootworkType
import com.cricketsim.logic.FullFielding
import com.cricketsim.logic.ManualCatch
import com.cricketsim.logic.FieldPlacement
import com.cricketsim.logic.InningsData
import com.cricketsim.logic.IntentDirection
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.MatchStateMachine
import com.cricketsim.logic.MatchStatus
import com.cricketsim.logic.Milestones
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerAwards
import com.cricketsim.logic.ResolvedBowlingDecision
import com.cricketsim.logic.SlipGullyVariant
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.SwingType
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossDecision
import com.cricketsim.logic.UmpireDecisions
import com.cricketsim.logic.WeatherSystem
import com.cricketsim.logic.WinProbability
import com.cricketsim.ui.match.MatchSimulation
import kotlin.random.Random

/** Where a match is: who must act next. */
enum class Phase { TOSS, BOWLER, DELIVERY, SHOT, TAP, FIELDING, APPEAL, REVIEW, FIELD_REVIEW, HOLD, FINISHED }

/**
 * A moment the match stops for (patch 215), the way an ordinary match stops for a milestone pop-up and for the innings break: [kind] says which ("milestone" or "innings"),
 * [title] and [lines] are the words shown and spoken, and [extra] carries the facts a phone needs to word the rest of the screen (the target, for the innings break).
 */
class PendingHold(val kind: String, val title: String, val lines: List<String>, val extra: Map<String, Any?> = emptyMap())

/** One of the two sides of an online match: a player (or the computer, for practice). */
class Seat(val userId: Long, val username: String, val team: Team, val bot: Boolean) {
    /** The side as it plays: the roster team cut down to its best eleven. Set when the match is made. */
    lateinit var matchTeam: Team
    var rating: Int = 1000

    // Patch 204: how this player fields, the same three settings an ordinary match has (audio/GameSettings.kt FieldingMode). A phone sends its own; a computer never
    // fields manually.
    @Volatile var fieldingMode: String = "AUTOMATIC"
    @Volatile var lastSeenMs: Long = System.currentTimeMillis()
    var consecutiveTimeouts: Int = 0

    // How honest the batter's timing reports look (see OnlineMatch.finishTap): taps, perfect taps, and the spread of (arrival time minus claimed tap time).
    var taps: Int = 0
    var perfectTaps: Int = 0
    var timingSamples: Int = 0
    var timingSum: Double = 0.0
    var timingSumSq: Double = 0.0
    var timingAbsSum: Double = 0.0
    var implausibleTaps: Int = 0

    // The bowler's side of the same watch: deliveries and how many were PERFECT (a gesture that is perfect nearly every ball is not a hand).
    var bowls: Int = 0
    var perfectBowls: Int = 0
}

/** The answer to a player's action. */
class ActionResult(val ok: Boolean, val error: String = "", val message: String = "", val data: Map<String, Any?> = emptyMap())

/** What a phone sends to the match calls. Every field is optional so a missing one is a clean error. */
class MatchBody(
    val format: String? = null,
    val teamId: String? = null,
    val opponentTeamId: String? = null,
    val username: String? = null,
    val challengeId: String? = null,
    val id: String? = null,
    val decision: String? = null,
    val call: String? = null,
    val bowlerId: String? = null,
    val angle: String? = null,
    val line: String? = null,
    val variation: String? = null,
    val speedKmh: Int? = null,
    val lengthFraction: Double? = null,
    val maxLengthFraction: Double? = null,
    val curveFraction: Double? = null,
    val swing: String? = null,
    val signedErrorMs: Double? = null,
    val footwork: String? = null,
    val shot: String? = null,
    val intent: String? = null,
    val screenReader: Boolean? = null,
    val tapMs: Double? = null,
    val missed: Boolean? = null,
    // Patch 203: the fielding side's answer to an appeal, the batting side's answer to a review, and the field it sets itself.
    val appealed: Boolean? = null,
    val review: Boolean? = null,
    val placements: List<Map<String, String>>? = null,
    // Patch 204: this player's fielding setting, and his answer to a fielding chance.
    val fieldingMode: String? = null,
    val outcome: String? = null
)

private class PendingShot(val footwork: FootworkType, val shot: NamedShot, val intent: IntentDirection?)

/**
 * An appeal waiting on a person (patch 203): the fielding side is asked whether it appeals, and the umpire's answer was worked out when the ball was played, the way an
 * ordinary match works it out (UmpireDecisions).
 */
private class PendingAppeal(
    val before: MatchState,
    val result: BallResult,
    val seat: Seat,
    val umpireOut: Boolean,
    val kind: DismissalType,
    val bowlerName: String,
    val batterName: String,
    val caughtBehind: Boolean
)

/**
 * A not out waiting on the fielding side (patch 205): the second review an ordinary match has, with the third umpire's answer worked out once when it is offered.
 */
private class PendingFieldReview(
    val before: MatchState,
    val result: BallResult,
    val notOut: BallResult,
    val seat: Seat,
    val kind: UmpireDecisions.ReviewKind,
    val verdict: DrsVerdict,
    val reviewsLeft: Int,
    val truthOut: Boolean,
    val tier: BowlingQualityTier?
)

/**
 * A ball waiting on a person's hands (patch 204): a catch, a stumping, a run out or a ball to stop, the same chances an ordinary match offers its own player when manual
 * fielding is on (ManualFielding.kt and FullFielding.kt).
 */
private class PendingFielding(
    val before: MatchState,
    val result: BallResult,
    val seat: Seat,
    val chance: CatchChance
)

/**
 * A dismissal waiting on a person (patch 203): the batting side is asked whether it reviews, and the third umpire's report is worked out when the answer comes, so the match
 * only ever takes one step from what both sides can see.
 */
private class PendingReview(
    val before: MatchState,
    val result: BallResult,
    val seat: Seat,
    val drsCase: DrsCase,
    val reviewsLeft: Int,
    val nextBatsmanNeeded: Boolean,
    // The third umpire's answer, worked out once when the review is offered. The phone is shown this very report and the server applies this very report, so what he is
    // shown and what the match does cannot disagree.
    val report: DrsReport
)

/**
 * One online match (patch 195). The SERVER owns the match: it holds the engine's MatchState and plays every ball with the same engine as the app. The two phones only send
 * choices; the server turns them into outcomes, so nobody can fake a result.
 *
 * Who acts when (Phase):
 *   TOSS      the toss winner chooses bat or bowl
 *   BOWLER    at the start of each over the bowling side may change its bowler (the computer's pick is the default)
 *   DELIVERY  the bowler sends his delivery (angle, line, variation, speed and the length gesture)
 *   SHOT      the batter sees the delivery and chooses footwork, shot and direction
 *   TAP       the batter taps on the fifth buzz; the server works out the timing
 * Every wait has a deadline. When it passes the server acts for the slow player (an AI delivery, an AI shot, a missed swing) and counts a timeout; three timeouts in a row lose the match.
 * A computer opponent (practice) is a Seat with bot = true: the server plays all its choices at once.
 *
 * Kept simple on purpose in this first version: both sides play an automatic best eleven, the field is the computer captain's, no rain, a tie stays a tie. The fielding side's
 * appeal and the batting side's review are asked of the player (patch 203), with a deadline each, and a computer's side answers both for itself. Everything runs under ENGINE_LOCK because the engine has a little global state.
 */
class OnlineMatch(
    val id: String,
    val formatKey: String,
    val format: MatchFormat,
    val seatA: Seat,
    val seatB: Seat,
    var rated: Boolean,
    val stadium: Stadium
) {
    companion object {
        const val OBSERVER_ID = "online_observer"
        const val TOSS_MS = 30_000L
        const val BOWLER_MS = 20_000L
        // Patch 205: two minutes, not forty-five seconds. Players who work by ear with TalkBack cannot bowl in seconds.
        const val DELIVERY_MS = 120_000L
        const val SHOT_MS = 30_000L
        const val PULSES = 5
        const val LEAD_IN_STANDARD = 550
        const val LEAD_IN_SCREEN_READER = 1400
        const val FORFEIT_AFTER_TIMEOUTS = 3

        /**
         * How long a player has to answer an appeal and to ask for a review (patch 203). The appeal uses the ordinary match's own window (AppealScreens.kt) and the review
         * the Decision Review System's (DrsSystem.USER_DECISION_WINDOW_MS). A player who lets either run out is treated exactly like a slow ball: a timeout, and three in a row
         * lose the match. The ball is then applied as it was played, without an appeal and without a review.
         */
        const val APPEAL_MS = 15_000L
        const val REVIEW_MS = 10_000L

        /** How long a fielding chance waits (patch 204): the chance's own buzzes, the phone's voice before them, and slack for the way there and back. */
        const val FIELDING_MIN_MS = 15_000L
        const val FIELDING_MAX_MS = 30_000L
        const val FIELDING_SLACK_MS = 12_000L

        /**
         * How long the innings break and a milestone pop-up wait for both players (patch 215). Two minutes, because it is something to read rather than something to answer,
         * and a player who never carries on must not leave the other one stuck: the match carries on by itself when the time is up.
         */
        const val HOLD_MS = 120_000L

        /** How far a reported tap may differ from the server's own clock before the server uses its own (patch 196). */
        const val TAP_TOLERANCE_MS = 300.0
        private val DIFFICULTY = Difficulty.MEDIUM

        private fun squadOf(team: Team): Team {
            val xi = CricketData.autoSelectPlayingXI(team)
            return CricketData.buildMatchSquad(team, xi.players.map { it.id }, xi.captainId, xi.viceCaptainId, xi.wicketkeeperId)
        }
    }

    private val lock = Any()
    val createdAtMs: Long = System.currentTimeMillis()

    /**
     * The coin (patch 201). The toss is called, not drawn. One seat calls heads or tails, the server flips the coin, and the call decides who won it: the caller when the
     * coin lands on his call, the other side when it does not. The caller is the person in the match; with two people one of them is picked at random and told he is
     * calling. A computer never calls, because a person is always in the match, but if one ever had to, seat A would.
     */
    val tossCallerSeat: Seat = when {
        !seatA.bot && seatB.bot -> seatA
        !seatB.bot && seatA.bot -> seatB
        seatA.bot && seatB.bot -> seatA
        else -> if (Random.nextBoolean()) seatA else seatB
    }
    @Volatile var tossCall: CoinSide? = null
        private set
    @Volatile var tossCoin: CoinSide? = null
        private set
    @Volatile var tossWinnerSeat: Seat? = null
        private set

    @Volatile var phase: Phase = Phase.TOSS
        private set
    @Volatile var seq: Long = 0L
        private set
    var deadlineMs: Long = System.currentTimeMillis() + TOSS_MS
        private set
    @Volatile var finishedAtMs: Long = 0L
        private set
    var resultText: String = ""
        private set
    var winnerSeat: Seat? = null
        private set
    var forfeited: Boolean = false
        private set
    val ratingDelta = HashMap<Long, Int>()
    var ratedNote: String = ""

    private var state: MatchState? = null
    private var tossBat: Boolean? = null
    private var pendingBowling: ResolvedBowlingDecision? = null
    private var pendingShot: PendingShot? = null
    // Patch 203: a ball that is waiting on a person, either the fielding side's appeal or the batting side's review.
    private var pendingAppeal: PendingAppeal? = null
    private var pendingReview: PendingReview? = null
    private var pendingFielding: PendingFielding? = null
    private var pendingFieldReview: PendingFieldReview? = null
    private var bowlerConfirmedOver: Int = -1
    private var timerSentAtMs: Long = 0L
    private var leadInMs: Int = LEAD_IN_STANDARD
    private var intervalMs: Double = 300.0
    private var lastBall: String = ""
    // Patch 199: the last ball's own outcome, sent with the view so the phone can play the sound of what kind of ball it was (a wide, a no ball, a duck, a fifty).
    private var lastBallInfo: Map<String, Any?>? = null
    private var ballsPlayed: Int = 0
    private val recent = ArrayList<String>()
    // Patch 215: the moments the match stops for, queued in the order they happened. The head of the queue is the one on screen; holdDone is who has said they have read it.
    private val holdQueue = ArrayDeque<PendingHold>()
    private val holdDone = HashSet<Long>()

    init {
        seatA.matchTeam = squadOf(seatA.team)
        seatB.matchTeam = squadOf(seatB.team)
    }

    private inline fun <T> engine(block: () -> T): T = synchronized(ENGINE_LOCK) { block() }

    private fun good(data: Map<String, Any?> = emptyMap()) = ActionResult(true, data = data)
    private fun bad(error: String, message: String) = ActionResult(false, error, message)

    fun seatOfUser(userId: Long): Seat? = when {
        !seatA.bot && seatA.userId == userId -> seatA
        !seatB.bot && seatB.userId == userId -> seatB
        else -> null
    }

    fun other(seat: Seat): Seat = if (seat === seatA) seatB else seatA
    fun touch(seat: Seat) { seat.lastSeenMs = System.currentTimeMillis() }

    private fun battingSeat(s: MatchState): Seat = if (s.battingTeam.id == seatA.matchTeam.id) seatA else seatB
    private fun bowlingSeat(s: MatchState): Seat = other(battingSeat(s))

    private fun enter(next: Phase, waitMs: Long) {
        phase = next
        deadlineMs = System.currentTimeMillis() + waitMs
        seq++
    }

    /**
     * Called once after the match is made (patch 201). Nothing is decided yet: the caller calls the coin. A computer never calls today (a person is always in the match),
     * but if it did, the server would call for it at once rather than wait on it.
     */
    fun start() {
        synchronized(lock) {
            if (tossCallerSeat.bot) flip(randomSide())
        }
    }

    private fun begin(bat: Boolean) {
        val winner = tossWinnerSeat ?: tossCallerSeat
        tossBat = bat
        val a = seatA.matchTeam
        val b = seatB.matchTeam
        val weather = WeatherSystem.generateWeatherForStadium(stadium)
        val decision = if (bat) TossDecision.BAT else TossDecision.BOWL
        val created = engine {
            MatchStateMachine.createNewMatch(format, stadium.pitchType, a, b, winner.matchTeam.id, decision, stadium.id, weather)
        }
        // Neither side is "the user": the engine makes the computer's own choices (openers, the next batter), and this class asks the people only what matters.
        state = created.copy(
            userTeam = created.userTeam.copy(id = OBSERVER_ID),
            needsOpenerSelection = false,
            needsBowlerSelection = false,
            noRain = true
        )
        settle()
    }

    /** Does everything that needs no person, then stops at the next thing a person must do. */
    private fun settle() {
        var guard = 0
        while (guard++ < 80) {
            val cur = state ?: return
            // Patch 215: something is waiting to be read (a milestone, the innings break). Nothing else happens until both players have carried on.
            if (holdQueue.isNotEmpty()) {
                enter(Phase.HOLD, HOLD_MS)
                return
            }
            // Patch 203: a ball is waiting on a person. Nothing else happens until he answers or his time runs out.
            if (pendingAppeal != null || pendingReview != null || pendingFielding != null || pendingFieldReview != null) return
            if (cur.matchStatus == MatchStatus.COMPLETED) {
                finishNow(false)
                return
            }
            if (cur.drinksBreak != null) {
                state = cur.copy(drinksBreak = null)
                continue
            }
            if (cur.activeRainDelay != null) {
                state = MatchStateMachine.resumeFromRainDelay(cur)
                continue
            }
            if (cur.pendingDismissal != null) {
                val next = MatchStateMachine.getAvailableBatsmen(cur).firstOrNull()
                state = if (next != null) engine { MatchSimulation.completeWicketReplacement(cur, next, stadium) } else cur.copy(pendingDismissal = null)
                continue
            }
            val innings = engine { MatchSimulation.isTargetReached(cur) || MatchSimulation.isInningsOver(cur) }
            if (innings) {
                if (cur.currentInnings == 1) {
                    val first = cur.currentInningsData
                    val next = engine { MatchStateMachine.switchInnings(cur) }
                    state = next
                    // Patch 215: the innings break, held until both players have read it, exactly as an ordinary match holds the match until the break is dismissed.
                    queueHold(
                        PendingHold(
                            kind = "innings",
                            title = "Innings break. Target is ${next.target ?: 0}.",
                            lines = listOf(
                                "${first.battingTeamName} scored ${first.totalRuns} for ${first.totalWickets} in " +
                                    "${first.totalOvers}.${first.totalBalls} overs."
                            ),
                            extra = mapOf("target" to (next.target ?: 0), "innings" to 2)
                        )
                    )
                } else {
                    state = engine { MatchSimulation.finishMatch(cur) }
                }
                continue
            }
            val bowlSeat = bowlingSeat(cur)
            val batSeat = battingSeat(cur)
            if (pendingBowling == null) {
                val overKey = cur.currentInnings * 1000 + cur.score.overs
                if (bowlerConfirmedOver != overKey) {
                    if (!bowlSeat.bot && MatchStateMachine.canChangeBowler(cur)) {
                        enter(Phase.BOWLER, BOWLER_MS)
                        return
                    }
                    bowlerConfirmedOver = overKey
                }
                if (bowlSeat.bot) {
                    pendingBowling = engine { MatchSimulation.generateBowlingDecision(cur) }
                    continue
                }
                enter(Phase.DELIVERY, DELIVERY_MS)
                return
            }
            if (pendingShot == null) {
                if (batSeat.bot) {
                    playBall(null)
                    continue
                }
                enter(Phase.SHOT, SHOT_MS)
                return
            }
            return // waiting for the tap (its deadline was set when the timer started)
        }
    }

    private fun playBall(batting: BattingDecision?) {
        val cur = state ?: return
        val bowling = pendingBowling ?: return
        val result = engine {
            MatchSimulation.simulateOneBall(cur, stadium, DIFFICULTY, presetBowlingDecision = bowling, presetBattingDecision = batting)
        }
        pendingBowling = null
        pendingShot = null
        // Patch 203: the ball is played but NOT applied yet. The fielding side appeals, the umpire answers, and a dismissal that can be reviewed waits for the batting side's
        // review, exactly as in an ordinary match (AppealScreens.kt and DrsScreens.kt). Nothing is committed until those answers are in, so an overturned ball never has to be undone.
        askFieldingChance(cur, result)
    }

    /** Applies a ball that has been decided: the score, the commentary, the last ball's own facts and the phone's view sequence. */
    private fun commitBall(before: MatchState, result: BallResult) {
        state = result.state
        lastBall = result.outcome.commentary
        recent.add(lastBall)
        if (recent.size > 12) recent.removeAt(0)
        ballsPlayed++
        lastBallInfo = ballInfo(before, result.state, result.outcome)
        // Patch 215: the milestones of this ball (a fifty, a century, three wickets, a hat-trick), worded by the ordinary match's own logic/Milestones.kt and shown as an
        // ordinary match shows them: the pop-up comes first, and the match waits until it has been read.
        for (m in Milestones.detect(before, result.state)) {
            queueHold(PendingHold(kind = "milestone", title = m.title, lines = m.lines))
        }
        seq++
    }

    // ------------------------------------------------------------ appeals and reviews (patch 203)

    // ------------------------------------------------------------ manual fielding (patch 204)

    /**
     * A ball that can be caught, stumped, run out or stopped goes to the fielding player first, when his own setting says he fields for himself. This is the ordinary match's
     * order exactly (MatchScreen.advanceOneBall): the chance is offered before any appeal, and the ball carries on from whatever his hands made of it.
     */
    private fun askFieldingChance(before: MatchState, result: BallResult) {
        val bowlSeat = bowlingSeat(before)
        if (bowlSeat.bot || bowlSeat.fieldingMode == "AUTOMATIC") {
            askAboutBall(before, result)
            return
        }
        val full = bowlSeat.fieldingMode == "FULL_MANUAL"
        val chance = engine { ManualCatch.build(before, result) }
            ?: (if (full) engine { FullFielding.build(before, result) } else null)
        if (chance == null) {
            askAboutBall(before, result)
            return
        }
        pendingFielding = PendingFielding(before, result, bowlSeat, chance)
        val need = (chance.pulses * chance.intervalMs).toLong() + FIELDING_SLACK_MS
        enter(Phase.FIELDING, need.coerceIn(FIELDING_MIN_MS, FIELDING_MAX_MS))
    }

    /** His hands have answered, or nobody answered: the ball becomes what his answer made of it, and then goes through the appeal and the review as usual. */
    private fun applyFieldingAnswer(before: MatchState, result: BallResult, chance: CatchChance, outcome: CatchOutcome) {
        pendingFielding = null
        val ball = if (outcome == CatchOutcome.COMPUTER) {
            if (chance.kind == FieldingKind.CATCH) autoDropped(before, result) else result
        } else {
            val changed = engine { FullFielding.outcomeFor(chance, outcome, before, result.outcome) }
            if (changed == null) {
                result
            } else {
                engine {
                    MatchSimulation.simulateOneBall(before, stadium, DIFFICULTY, result.bowlingDecision, result.battingDecision, outcomeOverride = changed)
                }
            }
        }
        askAboutBall(before, ball)
    }

    /** Automatic fielding's own drop (CatchDrops): the same ball, no wicket. */
    private fun autoDropped(before: MatchState, result: BallResult): BallResult {
        val dropped = engine { CatchDrops.autoDrop(before, result) } ?: return result
        return engine {
            MatchSimulation.simulateOneBall(before, stadium, DIFFICULTY, result.bowlingDecision, result.battingDecision, outcomeOverride = dropped)
        }
    }

    /** The chance as plain data, so the phone can show the ordinary catch screen with it. */
    private fun chanceJson(c: CatchChance): Map<String, Any?> = mapOf(
        "fielderId" to c.fielderId, "fielderName" to c.fielderName, "fielderRating" to c.fielderRating,
        "position" to c.position, "bowlerCatch" to c.bowlerCatch, "direction" to c.direction.name,
        "pulses" to c.pulses, "intervalMs" to c.intervalMs, "window" to c.window,
        "kind" to c.kind.name, "batterName" to c.batterName
    )

    /**
     * Every dismissal goes through the fielding side's appeal and the umpire's answer, and a ball that hit the pad may be appealed too, as in the app (UmpireDecisions). A
     * person is asked, with a deadline; a computer's side answers for itself with the engine's own rules. Nothing is applied to the match until the answer is in.
     */
    private fun askAboutBall(before: MatchState, result: BallResult) {
        val out = result.outcome
        val dismissal = out.dismissalType
        val bowlSeat = bowlingSeat(before)
        val caughtBehind = engine { UmpireDecisions.isCaughtBehind(out) }
        if (out.isWicket && dismissal != null) {
            val umpireOut = engine { UmpireDecisions.umpireGivesOut(out) }
            if (!bowlSeat.bot) {
                pendingAppeal = PendingAppeal(before, result, bowlSeat, umpireOut, dismissal, before.currentBowler.name, batterNameOf(before, out), caughtBehind)
                enter(Phase.APPEAL, APPEAL_MS)
                return
            }
            // A computer's side appeals a wicket, and the umpire's answer follows at once.
            afterAppeal(before, result, umpireOut, appealed = true)
            return
        }
        // A ball that hit the pad and was not a wicket: the fielding side may still appeal (not on a wide or a no ball). A computer's side appeals now and then.
        if (out.padHit && !out.isWide && !out.isNoBall) {
            val umpireOut = engine { UmpireDecisions.umpireGivesOut(out) }
            if (!bowlSeat.bot) {
                pendingAppeal = PendingAppeal(before, result, bowlSeat, umpireOut, DismissalType.LBW, before.currentBowler.name, batterNameOf(before, out), false)
                enter(Phase.APPEAL, APPEAL_MS)
                return
            }
            if (engine { UmpireDecisions.aiAppealsPadHit() }) {
                afterAppeal(before, result, umpireOut, appealed = true)
                return
            }
        }
        commitBall(before, result)
    }

    /** The appeal is answered, or nobody answered it: the umpire's answer is applied, and an out answer may still be reviewed by the batting side. */
    private fun afterAppeal(before: MatchState, result: BallResult, umpireOut: Boolean, appealed: Boolean) {
        pendingAppeal = null
        val gameSaysOut = result.outcome.isWicket
        if (!appealed) {
            if (gameSaysOut) {
                // No appeal: not out, and play goes on with the same ball, without the wicket.
                val notOut = engine { MatchSimulation.overturnDismissal(before, result, stadium, DIFFICULTY, "Not out. There was no appeal, so play goes on.") }
                commitBall(before, notOut)
            } else {
                commitBall(before, result)
            }
            return
        }
        if (!umpireOut) {
            // The umpire turned the appeal down: not out.
            val notOut = if (gameSaysOut) {
                engine { MatchSimulation.overturnDismissal(before, result, stadium, DIFFICULTY, "Not out. The umpire turned down the appeal.") }
            } else {
                result
            }
            // Patch 205: the fielding side may review the not out, as an ordinary match lets it.
            askFieldReview(before, result, notOut, gameSaysOut)
            return
        }
        // Given out. When the ball was not a wicket at all (a pad hit the umpire gave), it becomes the wicket the umpire saw.
        val outResult = if (gameSaysOut) {
            result
        } else {
            val batter = batterNameOf(before, result.outcome)
            engine { MatchSimulation.forceLbw(before, result, stadium, DIFFICULTY, batter) }
        }
        askReview(before, outResult)
    }

    /**
     * The fielding side's review of a not out (patch 205): the second review an ordinary match has. The side that appealed is asked, with the same ten seconds, and the
     * third umpire's answer is worked out once when the review is offered, so the side that decides and the match itself can never disagree.
     */
    private fun askFieldReview(before: MatchState, result: BallResult, notOut: BallResult, truthOut: Boolean) {
        val bowlSeat = bowlingSeat(before)
        val left = engine { DrsSystem.fieldingReviewsRemaining(before) }
        if (left <= 0) {
            commitBall(before, notOut)
            return
        }
        val kind = engine { UmpireDecisions.reviewKindOf(result.outcome) } ?: UmpireDecisions.ReviewKind.LBW
        val tier = result.outcome.bowlingQualityTier
        val verdict = engine { UmpireDecisions.fieldingReviewVerdict(kind, truthOut, tier) }
        if (bowlSeat.bot) {
            // A computer's side weighs it with the engine's own rule (UmpireDecisions.aiFieldingReviewChance).
            val striker = before.currentBatsmen.first
            val runs = before.currentInningsData.batsmanStats.firstOrNull { it.playerId == striker.id }?.runs ?: 0
            val chance = engine { UmpireDecisions.aiFieldingReviewChance(truthOut, runs, striker.battingRating, before, left) }
            applyFieldReview(before, result, notOut, chance > Random.nextDouble(), verdict)
            return
        }
        pendingFieldReview = PendingFieldReview(before, result, notOut, bowlSeat, kind, verdict, left, truthOut, tier)
        enter(Phase.FIELD_REVIEW, REVIEW_MS)
    }

    /** The field review is answered, or nobody answered it: the third umpire's answer decides, and a lost review is counted. */
    private fun applyFieldReview(before: MatchState, result: BallResult, notOut: BallResult, requested: Boolean, verdict: DrsVerdict) {
        pendingFieldReview = null
        if (!requested) {
            commitBall(before, notOut)
            return
        }
        when (verdict) {
            // Overturned: the wicket the game had decided stands after all.
            DrsVerdict.OVERTURNED -> commitBall(before, result)
            DrsVerdict.UMPIRES_CALL -> commitBall(before, notOut)
            // Not out stands, and the review is lost.
            DrsVerdict.STANDS -> commitBall(before, notOut.copy(state = notOut.state.copy(drsFieldingReviewsUsed = notOut.state.drsFieldingReviewsUsed + 1)))
        }
    }

    /** A dismissal that can be reviewed is held back: the batting side is asked, and the third umpire's answer decides what the ball was. */
    private fun askReview(before: MatchState, result: BallResult) {
        val dismissal = result.outcome.dismissalType
        val caughtBehind = engine { UmpireDecisions.isCaughtBehind(result.outcome) }
        if (!result.outcome.isWicket || dismissal == null || !(engine { DrsSystem.isReviewable(dismissal) } || caughtBehind)) {
            commitBall(before, result)
            return
        }
        val reviewsLeft = engine { DrsSystem.reviewsRemaining(before) }
        if (reviewsLeft <= 0) {
            commitBall(before, result)
            return
        }
        val drsCase = drsCaseFor(before, result, dismissal)
        val report = engine { DrsSystem.resolve(drsCase) }
        val nextBatsmanNeeded = !engine { MatchSimulation.isInningsOver(result.state) }
        val batSeat = battingSeat(before)
        if (batSeat.bot) {
            // The computer's own rule decides, the way a team-mate's review is decided in career mode (UmpireDecisions.aiBatterWantsReview).
            val wants = engine { UmpireDecisions.aiBatterWantsReview(drsCase, reviewsLeft) }
            afterReview(before, result, drsCase, report, wants)
            return
        }
        pendingReview = PendingReview(before, result, batSeat, drsCase, reviewsLeft, nextBatsmanNeeded, report)
        enter(Phase.REVIEW, REVIEW_MS)
    }

    /** The review is answered, or nobody answered it: the third umpire's report decides, and a lost review is counted. */
    private fun afterReview(before: MatchState, result: BallResult, drsCase: DrsCase, report: DrsReport, requested: Boolean) {
        pendingReview = null
        if (!requested) {
            commitBall(before, result)
            return
        }
        when (report.verdict) {
            // Not out: the same ball, without the wicket. The review is kept.
            DrsVerdict.OVERTURNED -> {
                val commentary = if (report.noBall) {
                    DrsSystem.noBallCommentary(drsCase.batterName)
                } else {
                    DrsSystem.overturnedCommentary(drsCase.dismissalType, drsCase.batterName, drsCase.caughtBehind)
                }
                val notOut = engine { MatchSimulation.overturnDismissal(before, result, stadium, DIFFICULTY, commentary, noBall = report.noBall) }
                commitBall(before, notOut)
            }
            // Umpire's call: the wicket stands, and the review is kept.
            DrsVerdict.UMPIRES_CALL -> commitBall(before, result)
            // Out stands outright, and the review is lost.
            DrsVerdict.STANDS -> commitBall(before, result.copy(state = result.state.copy(drsReviewsUsed = result.state.drsReviewsUsed + 1)))
        }
    }

    /** The case the third umpire looks at, built the way an ordinary match builds it (MatchScreen.kt). */
    private fun drsCaseFor(before: MatchState, result: BallResult, dismissal: DismissalType): DrsCase {
        val striker = before.currentBatsmen.first
        val batter = listOf(before.currentBatsmen.first, before.currentBatsmen.second).firstOrNull { it.id == result.outcome.outBatsmanId } ?: striker
        return DrsCase(
            reviewingTeamName = before.battingTeam.name,
            batterName = batter.name,
            bowlerName = before.currentBowler.name,
            dismissalType = dismissal,
            delivery = result.bowlingDecision,
            timingTier = result.battingDecision.timingTier,
            batterRuns = before.currentInningsData.batsmanStats.firstOrNull { it.playerId == striker.id }?.runs ?: 0,
            batterRating = striker.battingRating,
            situation = UmpireDecisions.situationPressure(before),
            caughtBehind = UmpireDecisions.isCaughtBehind(result.outcome)
        )
    }

    /** The batter who was given out: the striker, except on a run out, where the other batsman may be the one short of his ground. */
    private fun batterNameOf(before: MatchState, out: BallOutcome): String =
        listOf(before.currentBatsmen.first, before.currentBatsmen.second).firstOrNull { it.id == out.outBatsmanId }?.name
            ?: before.currentBatsmen.first.name

    /**
     * What the phone needs to play this ball's sound (patch 199): the outcome's own facts, the striker's and the partnership's totals after the ball, and who was out if
     * anybody was. Plain data, additive and small: a phone that does not know a field ignores it, and a phone that gets no ball at all (a server not yet redeployed) plays
     * only what a score can be sure of.
     */
    private fun ballInfo(before: MatchState, after: MatchState, outcome: BallOutcome): Map<String, Any?> {
        val strikerId = before.currentBatsmen.first.id
        val strikerRuns = after.currentInningsData.batsmanStats.firstOrNull { it.playerId == strikerId }?.runs
            ?: before.currentInningsData.batsmanStats.firstOrNull { it.playerId == strikerId }?.runs ?: 0
        val outBefore = before.currentInningsData.batsmanStats.filter { it.isOut }.map { it.playerId }.toSet()
        val justOut = after.currentInningsData.batsmanStats.firstOrNull { it.isOut && it.playerId !in outBefore }
        val bowlerId = before.currentBowler.id
        val info = LinkedHashMap<String, Any?>()
        info["ballNo"] = ballsPlayed
        info["runs"] = outcome.runs
        info["extraRuns"] = outcome.extraRuns
        info["isWicket"] = outcome.isWicket
        info["isWide"] = outcome.isWide
        info["isNoBall"] = outcome.isNoBall
        info["leftAlone"] = outcome.leftAlone
        info["isEdge"] = outcome.isEdge == true
        outcome.dismissalType?.let { info["dismissalType"] = it.name }
        info["byes"] = outcome.byes
        info["legByes"] = outcome.legByes
        info["strikerId"] = strikerId
        info["strikerRuns"] = strikerRuns
        info["partnershipRuns"] = after.currentInningsData.currentPartnership.totalRuns
        info["bowlerId"] = bowlerId
        info["bowlerWickets"] = after.currentInningsData.bowlerStats.firstOrNull { it.playerId == bowlerId }?.wickets ?: 0
        if (outcome.isWicket && justOut != null) {
            info["outRuns"] = justOut.runs
            info["outBalls"] = justOut.ballsFaced
        }
        return info
    }

    // ------------------------------------------------------------ the players' actions

    /**
     * The coin (patch 201). The caller calls heads or tails, the server flips the coin, and the call decides who won the toss: the caller when the coin lands on his call,
     * the other side when it does not. Nothing is drawn in advance, so the phone can show the call and then honestly say what the coin showed.
     */
    fun callCoin(seat: Seat, call: CoinSide): ActionResult = synchronized(lock) {
        touch(seat)
        if (phase != Phase.TOSS) return@synchronized bad("not_now", "The toss is already decided.")
        if (tossCoin != null) return@synchronized bad("not_now", "The coin has already been called.")
        if (seat !== tossCallerSeat) return@synchronized bad("not_your_turn", "The other captain is calling the coin.")
        seat.consecutiveTimeouts = 0
        flip(call)
        good()
    }

    private fun randomSide(): CoinSide = if (Random.nextBoolean()) CoinSide.HEADS else CoinSide.TAILS

    /** Flips the coin for a call: the winner is the caller or the other side, and the winner then chooses (a computer winner chooses at once). */
    private fun flip(call: CoinSide) {
        if (tossCoin != null) return
        val coin = randomSide()
        tossCall = call
        tossCoin = coin
        val winner = if (call == coin) tossCallerSeat else other(tossCallerSeat)
        tossWinnerSeat = winner
        // The winner has his own 30 seconds to choose, counted from the moment the coin landed.
        enter(Phase.TOSS, TOSS_MS)
        if (winner.bot) begin(true)
    }

    fun chooseToss(seat: Seat, bat: Boolean): ActionResult = synchronized(lock) {
        touch(seat)
        if (phase != Phase.TOSS) return@synchronized bad("not_now", "The toss is already decided.")
        val winner = tossWinnerSeat ?: return@synchronized bad("not_now", "The coin has not been called yet.")
        if (seat !== winner) return@synchronized bad("not_your_turn", "Only the player who won the toss chooses.")
        seat.consecutiveTimeouts = 0
        begin(bat)
        good()
    }

    fun chooseBowler(seat: Seat, bowlerId: String?): ActionResult = synchronized(lock) {
        touch(seat)
        val cur = state
        if (phase != Phase.BOWLER || cur == null) return@synchronized bad("not_now", "It is not time to choose a bowler.")
        if (seat !== bowlingSeat(cur)) return@synchronized bad("not_your_turn", "You are not the bowling side.")
        var updated = cur
        if (!bowlerId.isNullOrBlank() && bowlerId != cur.currentBowler.id) {
            val chosen = MatchStateMachine.getBowlerChangeOptions(cur).firstOrNull { it.id == bowlerId }
                ?: return@synchronized bad("bad_bowler", "That bowler cannot bowl this over.")
            updated = engine { MatchStateMachine.changeBowlerBeforeFirstBall(cur, chosen) }
        }
        state = updated
        bowlerConfirmedOver = updated.currentInnings * 1000 + updated.score.overs
        seat.consecutiveTimeouts = 0
        settle()
        good()
    }

    private inline fun <reified E : Enum<E>> enumOf(name: String?): E? =
        if (name == null) null else enumValues<E>().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** Turns the bowler's raw choices into the delivery, with the same functions the app uses. The random parts (a misjudged length, an overstep) are rolled here, by the server. */
    private fun resolveBowling(bowler: Player, b: MatchBody): ResolvedBowlingDecision? {
        val angle = enumOf<BowlingAngle>(b.angle) ?: return null
        val line = enumOf<BowlingLine>(b.line) ?: return null
        val variation = enumOf<BowlingVariation>(b.variation) ?: return null
        if (BowlingSystem.getVariationOptions(bowler.bowlingStyle).none { it.value == variation }) return null
        val range = BowlingSystem.getSpeedRangeForVariation(bowler.bowlingStyle, variation)
        val speed = (b.speedKmh ?: range.min).coerceIn(range.min, range.max)
        val fraction = (b.lengthFraction ?: return null).coerceIn(0.0, 1.0)
        val maxFraction = (b.maxLengthFraction ?: fraction).coerceIn(fraction, 1.0)
        // The swing comes from the bowler's curved drag on the phone (patch 196: the phone sends the swing it read; an older phone sent the curve itself).
        val swing = enumOf<SwingType>(b.swing) ?: BowlingSystem.classifySwing((b.curveFraction ?: 0.0).coerceIn(-1.0, 1.0))
        val quality = BowlingSystem.computeBowlingQuality(fraction, maxFraction, speed, range, bowler.bowlingRating)
        val target = BowlingSystem.classifyLength(fraction)
        val resolved = BowlingSystem.resolveActualLength(target, quality.tier)
        return ResolvedBowlingDecision(
            angle = angle,
            line = line,
            variation = variation,
            bowlingStyle = bowler.bowlingStyle,
            speedKmh = speed,
            intendedLength = target,
            actualLength = resolved.actualLength,
            swingType = swing,
            qualityScore = quality.finalScore,
            qualityTier = quality.tier,
            quality = quality,
            forcedNoBall = resolved.forcedNoBall,
            calledNoBall = resolved.forcedNoBall || BowlingSystem.rollOverstep(quality.tier)
        )
    }

    fun bowl(seat: Seat, b: MatchBody): ActionResult = synchronized(lock) {
        touch(seat)
        val cur = state
        if (phase != Phase.DELIVERY || cur == null) return@synchronized bad("not_now", "It is not time to bowl.")
        if (seat !== bowlingSeat(cur)) return@synchronized bad("not_your_turn", "You are not bowling.")
        val decision = resolveBowling(cur.currentBowler, b)
            ?: return@synchronized bad("bad_delivery", "That delivery is not allowed. Check the angle, line, variation, speed and length.")
        pendingBowling = decision
        seat.consecutiveTimeouts = 0
        seat.bowls++
        if (decision.qualityTier == BowlingQualityTier.PERFECT) seat.perfectBowls++
        settle()
        good()
    }

    fun shot(seat: Seat, b: MatchBody): ActionResult = synchronized(lock) {
        touch(seat)
        val cur = state
        val bowling = pendingBowling
        if (phase != Phase.SHOT || cur == null || bowling == null) return@synchronized bad("not_now", "It is not time to choose a shot.")
        if (seat !== battingSeat(cur)) return@synchronized bad("not_your_turn", "You are not batting.")
        val footwork = enumOf<FootworkType>(b.footwork) ?: return@synchronized bad("bad_shot", "Choose front foot or back foot.")
        val chosenShot = enumOf<NamedShot>(b.shot) ?: return@synchronized bad("bad_shot", "That shot is not known.")
        var intent: IntentDirection? = null
        if (!b.intent.isNullOrBlank()) {
            intent = enumOf<IntentDirection>(b.intent) ?: return@synchronized bad("bad_shot", "That direction is not known.")
        }
        seat.consecutiveTimeouts = 0
        if (chosenShot == NamedShot.LEAVE) {
            // Leaving needs no timing: the ball is simply let go.
            playBall(BattingDecision(footwork, NamedShot.LEAVE, null, BowlingQualityTier.GOOD, 0.0))
            settle()
            return@synchronized good()
        }
        pendingShot = PendingShot(footwork, chosenShot, intent)
        leadInMs = if (b.screenReader == true) LEAD_IN_SCREEN_READER else LEAD_IN_STANDARD
        intervalMs = BattingSystem.computeTimingIntervalMs(bowling.speedKmh)
        val now = System.currentTimeMillis()
        timerSentAtMs = now
        phase = Phase.TAP
        // The longest the swing can take: the lead-in, the five buzzes, the grace for no swing at all, and a margin for the network.
        deadlineMs = now + leadInMs + ((PULSES + 2) * intervalMs).toLong() + 3000L
        seq++
        good(mapOf("leadInMs" to leadInMs, "intervalMs" to intervalMs, "pulses" to PULSES))
    }

    fun tap(seat: Seat, signedErrorMs: Double?, missed: Boolean): ActionResult = synchronized(lock) {
        touch(seat)
        val cur = state
        val chosen = pendingShot
        if (phase != Phase.TAP || cur == null || chosen == null) return@synchronized bad("not_now", "There is no swing to time right now.")
        if (seat !== battingSeat(cur)) return@synchronized bad("not_your_turn", "You are not batting.")
        seat.consecutiveTimeouts = 0
        finishTap(seat, chosen, signedErrorMs, missed)
        settle()
        good()
    }

    /**
     * Works out the timing of the swing and plays the ball (the patch 196 way). The phone starts its buzz timer the moment it SENDS the shot, and reports the signed error of
     * its tap against the fifth buzz (negative = early). The server counts from the moment the shot ARRIVED. The two clocks therefore agree except for the difference between
     * the way there and the way back, which is small and balanced: if the phone's report and the server's own count differ by more than TAP_TOLERANCE_MS, the server uses its
     * own count. Over many balls a faked report shows as a large average difference; recordResult flags that. This bounds cheating on timing; it cannot make it impossible,
     * because only the phone knows exactly when the finger came down.
     */
    private fun finishTap(seat: Seat, chosen: PendingShot, signedErrorMs: Double?, missed: Boolean) {
        val expected = leadInMs + (PULSES - 1) * intervalMs
        val elapsed = (System.currentTimeMillis() - timerSentAtMs).toDouble()
        val actual: Double
        if (missed || signedErrorMs == null) {
            actual = expected + intervalMs * 2
        } else {
            val claimed = expected + signedErrorMs
            val network = elapsed - claimed
            if (claimed < 0.0 || Math.abs(network) > TAP_TOLERANCE_MS) {
                seat.implausibleTaps++
                actual = elapsed.coerceAtLeast(0.0)
            } else {
                actual = claimed
                seat.timingSamples++
                seat.timingSum += network
                seat.timingAbsSum += Math.abs(network)
                seat.timingSumSq += network * network
            }
        }
        val timing = BattingSystem.computeTimingTier(actual, expected, intervalMs)
        seat.taps++
        if (timing.tier == BowlingQualityTier.PERFECT) seat.perfectTaps++
        playBall(BattingDecision(chosen.footwork, chosen.shot, chosen.intent, timing.tier, timing.deltaFraction))
    }

    // ------------------------------------------------------------ deadlines, leaving, the end

    private fun penalize(seat: Seat) {
        if (seat.bot) return
        seat.consecutiveTimeouts++
        if (seat.consecutiveTimeouts >= FORFEIT_AFTER_TIMEOUTS) forfeitLocked(seat, "was away for too long")
    }

    /** Called about once a second: acts for a player who has run out of time. */
    fun tick(now: Long) {
        synchronized(lock) {
            if (phase == Phase.FINISHED || now < deadlineMs) return@synchronized
            val cur = state
            when (phase) {
                // Patch 215: nobody carried on in time, so the match carries on by itself rather than leaving both players stuck.
                Phase.HOLD -> endHold()
                Phase.TOSS -> {
                    // The caller let the clock run out: the server calls for him so the match can start. Once the coin is down, a winner who waits is batting first.
                    if (tossCoin == null) flip(randomSide()) else begin(true)
                }
                Phase.BOWLER -> {
                    if (cur != null) bowlerConfirmedOver = cur.currentInnings * 1000 + cur.score.overs
                    settle()
                }
                Phase.DELIVERY -> {
                    if (cur != null) {
                        penalize(bowlingSeat(cur))
                        if (phase != Phase.FINISHED) {
                            pendingBowling = engine { MatchSimulation.generateBowlingDecision(cur) }
                            settle()
                        }
                    }
                }
                Phase.SHOT -> {
                    if (cur != null) {
                        penalize(battingSeat(cur))
                        if (phase != Phase.FINISHED) {
                            playBall(null)
                            settle()
                        }
                    }
                }
                Phase.TAP -> {
                    val chosen = pendingShot
                    if (cur != null && chosen != null) {
                        penalize(battingSeat(cur))
                        if (phase != Phase.FINISHED) {
                            finishTap(battingSeat(cur), chosen, null, true)
                            settle()
                        }
                    }
                }
                Phase.FIELDING -> {
                    val q = pendingFielding
                    if (q != null) {
                        penalize(q.seat)
                        if (phase != Phase.FINISHED) {
                            // Nobody answered: the computer takes it, exactly as automatic fielding would.
                            applyFieldingAnswer(q.before, q.result, q.chance, CatchOutcome.COMPUTER)
                            settle()
                        }
                    }
                }
                Phase.FIELD_REVIEW -> {
                    val q = pendingFieldReview
                    if (q != null) {
                        penalize(q.seat)
                        if (phase != Phase.FINISHED) {
                            // Nobody answered: no review, so the not out stands.
                            applyFieldReview(q.before, q.result, q.notOut, requested = false, verdict = q.verdict)
                            settle()
                        }
                    }
                }
                Phase.APPEAL -> {
                    val q = pendingAppeal
                    if (q != null) {
                        penalize(q.seat)
                        if (phase != Phase.FINISHED) {
                            // Nobody answered: no appeal, so the ball is applied as it was played.
                            afterAppeal(q.before, q.result, q.umpireOut, appealed = false)
                            settle()
                        }
                    }
                }
                Phase.REVIEW -> {
                    val q = pendingReview
                    if (q != null) {
                        penalize(q.seat)
                        if (phase != Phase.FINISHED) {
                            // Nobody answered: no review, so the umpire's out stands.
                            afterReview(q.before, q.result, q.drsCase, q.report, requested = false)
                            settle()
                        }
                    }
                }
                Phase.FINISHED -> {}
            }
        }
    }

    /** The fielding side's answer to an appeal (patch 203): whether it appeals at all. */
    fun appeal(seat: Seat, appealed: Boolean): ActionResult = synchronized(lock) {
        touch(seat)
        val q = pendingAppeal
        if (phase != Phase.APPEAL || q == null) return@synchronized bad("not_now", "There is no appeal to answer.")
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side answers this appeal.")
        seat.consecutiveTimeouts = 0
        afterAppeal(q.before, q.result, q.umpireOut, appealed)
        settle()
        good()
    }

    /** This player's fielding setting (patch 204), the same three an ordinary match has. Either side may set its own. */
    fun setFielding(seat: Seat, mode: String?): ActionResult = synchronized(lock) {
        touch(seat)
        val m = (mode ?: "").trim().uppercase()
        if (m != "AUTOMATIC" && m != "HALF_MANUAL" && m != "FULL_MANUAL") {
            return@synchronized bad("bad_mode", "That fielding setting is not one of the three.")
        }
        seat.fieldingMode = m
        good(mapOf("fieldingMode" to m))
    }

    /** The fielding side's answer to a chance (patch 204): his hands, or the computer's. */
    fun fieldingAnswer(seat: Seat, outcome: CatchOutcome): ActionResult = synchronized(lock) {
        touch(seat)
        val q = pendingFielding
        if (phase != Phase.FIELDING || q == null) return@synchronized bad("not_now", "There is no fielding chance to answer.")
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side is fielding.")
        seat.consecutiveTimeouts = 0
        applyFieldingAnswer(q.before, q.result, q.chance, outcome)
        settle()
        good()
    }

    /** The fielding side's answer to a review of a not out (patch 205). */
    fun fieldReview(seat: Seat, requested: Boolean): ActionResult = synchronized(lock) {
        touch(seat)
        val q = pendingFieldReview
        if (phase != Phase.FIELD_REVIEW || q == null) return@synchronized bad("not_now", "There is no review of a not out to answer.")
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side is reviewing.")
        seat.consecutiveTimeouts = 0
        applyFieldReview(q.before, q.result, q.notOut, requested, q.verdict)
        settle()
        good()
    }

    /** The batting side's answer to a review (patch 203): whether it asks for the third umpire at all. */
    fun review(seat: Seat, requested: Boolean): ActionResult = synchronized(lock) {
        touch(seat)
        val q = pendingReview
        if (phase != Phase.REVIEW || q == null) return@synchronized bad("not_now", "There is no review to answer.")
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side is reviewing.")
        seat.consecutiveTimeouts = 0
        afterReview(q.before, q.result, q.drsCase, q.report, requested)
        settle()
        good()
    }

    // ------------------------------------------------------------ the moments the match stops for (patch 215)

    private fun queueHold(hold: PendingHold) { holdQueue.addLast(hold) }

    /** The next thing waiting to be read, or the match carries on exactly where it stopped. */
    private fun endHold() {
        holdQueue.removeFirstOrNull()
        holdDone.clear()
        settle()
    }

    private fun everyoneHasReadIt(): Boolean = listOf(seatA, seatB).all { it.bot || holdDone.contains(it.userId) }

    /** This player has read the innings break or the milestone. The match carries on once both sides have, or when their time is up. */
    fun continueAfterHold(seat: Seat): ActionResult = synchronized(lock) {
        touch(seat)
        if (phase != Phase.HOLD) return@synchronized bad("not_now", "There is nothing to carry on from.")
        seat.consecutiveTimeouts = 0
        holdDone.add(seat.userId)
        if (everyoneHasReadIt()) endHold()
        good()
    }

    fun forfeit(seat: Seat): ActionResult = synchronized(lock) {
        if (phase == Phase.FINISHED) return@synchronized bad("not_now", "The match is over.")
        forfeitLocked(seat, "left the match")
        good()
    }

    private fun forfeitLocked(seat: Seat, why: String) {
        if (phase == Phase.FINISHED) return
        val winner = other(seat)
        winnerSeat = winner
        forfeited = true
        resultText = "${seat.username} $why. ${winner.username} wins."
        finishNow(true)
    }

    private fun finishNow(isForfeit: Boolean) {
        if (phase == Phase.FINISHED) return
        if (!isForfeit) {
            val s = state
            val winnerTeamId = s?.winnerId
            winnerSeat = when (winnerTeamId) {
                seatA.matchTeam.id -> seatA
                seatB.matchTeam.id -> seatB
                else -> null
            }
            val text = if (s != null) engine { MatchSimulation.matchResultText(s) } else null
            resultText = text ?: "The match is over."
        }
        phase = Phase.FINISHED
        finishedAtMs = System.currentTimeMillis()
        seq++
        Matches.recordResult(this)
    }

    // ------------------------------------------------------------ what a player sees

    private fun deliverySummary(d: ResolvedBowlingDecision): String {
        val length = BowlingSystem.lengthLabel(d.actualLength)
        val line = BowlingSystem.LINE_OPTIONS.firstOrNull { it.value == d.line }?.label
        val variation = BowlingSystem.getVariationOptions(d.bowlingStyle).firstOrNull { it.value == d.variation }?.label
        val angle = BowlingSystem.ANGLE_OPTIONS.firstOrNull { it.value == d.angle }?.label
        return listOfNotNull(length, line, variation, angle, "${d.speedKmh} km/h").joinToString(", ")
    }

    fun view(seat: Seat): Map<String, Any?> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val opp = other(seat)
        val s = state
        val v = LinkedHashMap<String, Any?>()
        v["ok"] = true
        v["matchId"] = id
        v["phase"] = phase.name.lowercase()
        v["ballNo"] = ballsPlayed
        v["seq"] = seq
        v["format"] = formatKey
        v["rated"] = rated
        if (ratedNote.isNotEmpty()) v["ratedNote"] = ratedNote
        v["you"] = seat.username
        v["opponent"] = opp.username
        v["opponentIsComputer"] = opp.bot
        v["yourTeam"] = seat.team.name
        v["opponentTeam"] = opp.team.name
        v["stadium"] = stadium.name
        v["secondsLeft"] = if (phase == Phase.FINISHED) 0L else maxOf(0L, (deadlineMs - now + 999L) / 1000L)
        // Patch 201: the coin. Who is calling, his call, what the coin showed, and only then who won it.
        v["tossCaller"] = tossCallerSeat.username
        v["youCall"] = tossCallerSeat === seat
        tossCall?.let { v["tossCall"] = if (it == CoinSide.HEADS) "heads" else "tails" }
        tossCoin?.let { v["tossCoin"] = if (it == CoinSide.HEADS) "heads" else "tails" }
        tossWinnerSeat?.let {
            v["tossWinner"] = it.username
            v["youWonToss"] = it === seat
        }
        if (tossBat != null) v["tossChoice"] = if (tossBat == true) "bat" else "bowl"
        var prompt = ""
        var yourTurn = false
        if (s == null) {
            val winner = tossWinnerSeat
            if (tossCoin == null) {
                yourTurn = phase == Phase.TOSS && tossCallerSeat === seat
                prompt = if (yourTurn) "You call the coin. Heads or tails?" else "${tossCallerSeat.username} is calling the coin."
            } else {
                yourTurn = phase == Phase.TOSS && winner === seat
                prompt = if (yourTurn) "You won the toss. Choose to bat or to bowl first." else "${winner?.username ?: other(seat).username} won the toss and is choosing."
            }
        } else {
            val batting = battingSeat(s) === seat
            val bowlSeat = bowlingSeat(s)
            v["role"] = if (batting) "batting" else "bowling"
            v["innings"] = s.currentInnings
            v["score"] = mapOf("runs" to s.score.runs, "wickets" to s.score.wickets, "overs" to s.score.overs, "balls" to s.score.balls)
            v["oversLimit"] = s.oversLimit
            v["target"] = s.target
            v["battingTeam"] = s.battingTeam.name
            v["bowlingTeam"] = s.bowlingTeam.name
            v["striker"] = s.currentBatsmen.first.name
            v["strikerId"] = s.currentBatsmen.first.id
            v["nonStriker"] = s.currentBatsmen.second.name
            v["bowler"] = mapOf(
                "id" to s.currentBowler.id, "name" to s.currentBowler.name,
                "style" to s.currentBowler.bowlingStyle.name, "rating" to s.currentBowler.bowlingRating
            )
            v["freeHit"] = s.freeHit
            v["lastBall"] = lastBall
            // Patch 215: the figures the ordinary match's own lines carry (MatchLines.strikerLine, nonStrikerLine, bowlerLine): what each batter has made, and the bowler's
            // overs, runs and wickets. Without them an online match could only say the names.
            val strikerStats = s.currentInningsData.batsmanStats.firstOrNull { it.playerId == s.currentBatsmen.first.id }
            val nonStrikerStats = s.currentInningsData.batsmanStats.firstOrNull { it.playerId == s.currentBatsmen.second.id }
            val bowlerStats = s.currentInningsData.bowlerStats.firstOrNull { it.playerId == s.currentBowler.id }
            v["strikerRuns"] = strikerStats?.runs ?: 0
            v["strikerBalls"] = strikerStats?.ballsFaced ?: 0
            v["nonStrikerRuns"] = nonStrikerStats?.runs ?: 0
            v["nonStrikerBalls"] = nonStrikerStats?.ballsFaced ?: 0
            v["bowlerOvers"] = bowlerStats?.overs ?: 0
            v["bowlerBalls"] = bowlerStats?.balls ?: 0
            v["bowlerRuns"] = bowlerStats?.runsConceded ?: 0
            v["bowlerWickets"] = bowlerStats?.wickets ?: 0
            // Patch 215: the win probability and the projected score an ordinary match reads out in "Hear the situation" (MatchLines.winProbabilityLine, projectedScoreLine),
            // from the engine's own WinProbability.
            WinProbability.percentForBatting(s)?.let { v["winProbability"] = it }
            WinProbability.projectedScore(s)?.let { v["projectedScore"] = it }
            // Patch 199: the last ball itself, which the phone needs for the sounds a score cannot tell apart (a wide, a no ball, a duck, the kind of dismissal).
            lastBallInfo?.let { v["ball"] = it }
            v["recent"] = recent.takeLast(6)
            when (phase) {
                Phase.BOWLER -> {
                    yourTurn = !batting
                    if (yourTurn) {
                        v["bowlerOptions"] = MatchStateMachine.getBowlerChangeOptions(s).map { p ->
                            mapOf(
                                "id" to p.id, "name" to p.name, "style" to p.bowlingStyle.name, "rating" to p.bowlingRating,
                                "overs" to (s.currentInningsData.bowlerStats.firstOrNull { it.playerId == p.id }?.overs ?: 0)
                            )
                        }
                        prompt = "Over ${s.score.overs + 1}. ${s.currentBowler.name} is set to bowl. Keep him or choose another bowler."
                    } else {
                        prompt = "${bowlSeat.username} is choosing the bowler for over ${s.score.overs + 1}."
                    }
                }
                Phase.DELIVERY -> {
                    yourTurn = !batting
                    if (yourTurn) {
                        v["variations"] = BowlingSystem.getVariationOptions(s.currentBowler.bowlingStyle).map {
                            mapOf("value" to it.value.name, "label" to it.label, "minSpeed" to it.speedRangeKmh.min, "maxSpeed" to it.speedRangeKmh.max)
                        }
                        prompt = "Your turn to bowl, ${s.currentBowler.name}."
                    } else {
                        prompt = "Waiting for ${bowlSeat.username} to bowl."
                    }
                }
                Phase.SHOT, Phase.TAP -> {
                    yourTurn = batting
                    val d = pendingBowling
                    if (d != null && batting) {
                        v["delivery"] = mapOf(
                            "summary" to deliverySummary(d), "line" to d.line.name, "length" to BowlingSystem.lengthLabel(d.actualLength), "actualLength" to (d.actualLength as Enum<*>).name,
                            "variation" to d.variation.name, "angle" to d.angle.name, "speedKmh" to d.speedKmh, "swing" to d.swingType.name,
                            "noBall" to (d.calledNoBall || d.forcedNoBall), "freeHit" to s.freeHit
                        )
                    }
                    if (phase == Phase.TAP && batting) {
                        v["timer"] = mapOf("leadInMs" to leadInMs, "intervalMs" to intervalMs, "pulses" to PULSES)
                    }
                    prompt = if (!batting) {
                        "Waiting for ${battingSeat(s).username} to play."
                    } else if (phase == Phase.SHOT) {
                        "${if (d != null) "Delivery: " + deliverySummary(d) + ". " else ""}Choose your shot."
                    } else {
                        "Tap on the fifth buzz."
                    }
                }
                Phase.FIELD_REVIEW -> {
                    val q = pendingFieldReview
                    if (q != null) {
                        yourTurn = q.seat === seat
                        // The third umpire's answer and the facts the screen reads go only to the side that is deciding.
                        if (q.seat === seat) {
                            v["fieldReview"] = mapOf(
                                "kind" to q.kind.name,
                                "batterName" to q.before.currentBatsmen.first.name,
                                "bowlerName" to q.before.currentBowler.name,
                                "teamName" to q.before.bowlingTeam.name,
                                "reviewsRemaining" to q.reviewsLeft,
                                "truthOut" to q.truthOut,
                                "qualityTier" to q.tier?.name,
                                "verdict" to q.verdict.name
                            )
                        }
                        prompt = if (yourTurn) {
                            "The umpire says not out. Review it, or let it go?"
                        } else {
                            "${q.seat.username} is deciding whether to review."
                        }
                    }
                }
                Phase.FIELDING -> {
                    val q = pendingFielding
                    if (q != null) {
                        yourTurn = q.seat === seat
                        // The chance itself goes only to the side that has to take it: the batting side hears what happened once it has happened.
                        if (q.seat === seat) v["fielding"] = chanceJson(q.chance)
                        prompt = if (yourTurn) {
                            "${q.chance.fielderName} goes for it. Take it."
                        } else {
                            "${q.seat.username} is fielding."
                        }
                    }
                }
                Phase.APPEAL -> {
                    val q = pendingAppeal
                    if (q != null) {
                        yourTurn = q.seat === seat
                        // The umpire's answer goes only to the side that is asked: the other side hears it when the appeal has been made, not before.
                        val appealView = LinkedHashMap<String, Any?>()
                        appealView["kind"] = q.kind.name
                        appealView["bowlerName"] = q.bowlerName
                        appealView["batterName"] = q.batterName
                        appealView["caughtBehind"] = q.caughtBehind
                        appealView["youAppeal"] = (q.seat === seat)
                        if (q.seat === seat) appealView["umpireOut"] = q.umpireOut
                        v["appeal"] = appealView
                        prompt = if (yourTurn) {
                            "${q.bowlerName} to ${q.batterName}. Appeal, or let it go."
                        } else {
                            "${q.seat.username} is appealing."
                        }
                    }
                }
                Phase.REVIEW -> {
                    val q = pendingReview
                    if (q != null) {
                        yourTurn = q.seat === seat
                        val reviewView = LinkedHashMap<String, Any?>()
                        reviewView["kind"] = q.drsCase.dismissalType.name
                        reviewView["batterName"] = q.drsCase.batterName
                        reviewView["bowlerName"] = q.drsCase.bowlerName
                        reviewView["caughtBehind"] = q.drsCase.caughtBehind
                        reviewView["reviewsRemaining"] = q.reviewsLeft
                        reviewView["timingTier"] = q.drsCase.timingTier.name
                        reviewView["nextBatsmanNeeded"] = q.nextBatsmanNeeded
                        reviewView["youReview"] = (q.seat === seat)
                        // The third umpire's answer as it will be applied, so the phone shows this match's own report and nothing else. It goes only to the side that is
                        // deciding: the other side must not learn the verdict before the review has been asked for.
                        if (q.seat === seat) {
                            reviewView["verdict"] = q.report.verdict.name
                            reviewView["noBall"] = q.report.noBall
                            reviewView["headline"] = q.report.headline
                            reviewView["explanation"] = q.report.explanation
                            reviewView["steps"] = q.report.steps.map { st ->
                                mapOf("atMs" to st.atMs, "title" to st.title, "detail" to st.detail, "spoken" to st.spoken)
                            }
                        }
                        v["review"] = reviewView
                        prompt = if (yourTurn) {
                            "${q.drsCase.batterName} is given out. Review, or let it go?"
                        } else {
                            "${q.seat.username} is deciding whether to review."
                        }
                    }
                }
                else -> {}
            }
        }
        if (phase == Phase.FINISHED) {
            yourTurn = false
            prompt = resultText
            val result = LinkedHashMap<String, Any?>()
            result["text"] = resultText
            result["winner"] = winnerSeat?.username
            result["youWon"] = (winnerSeat === seat)
            result["tie"] = (winnerSeat == null)
            result["forfeit"] = forfeited
            result["ratingChange"] = (ratingDelta[seat.userId] ?: 0)
            // Patch 215: the Player of the match, the same award an ordinary match names after the result (logic/PlayerAwards.kt).
            val st = state
            val award = if (st != null) PlayerAwards.playerOfTheMatch(st) else null
            if (award != null) {
                result["playerOfTheMatch"] = mapOf("name" to award.name, "teamName" to award.teamName, "summary" to award.summary)
            }
            v["result"] = result
        }
        // Patch 215: the moment the match is stopped for, if any: what it is, its heading, and the lines to read. Both players see it, and both carry on.
        val hold = holdQueue.firstOrNull()
        if (hold != null) {
            val hv = LinkedHashMap<String, Any?>()
            hv["kind"] = hold.kind
            hv["title"] = hold.title
            hv["lines"] = hold.lines
            hv.putAll(hold.extra)
            v["hold"] = hv
            yourTurn = true
            prompt = hold.title + " " + hold.lines.joinToString(" ")
        }
        v["yourTurn"] = yourTurn
        v["prompt"] = prompt
        v
    }

    /**
     * The field is the bowling side's own (patch 203). A person sets it the way an ordinary match lets its captain set it, with the same screen and the same checks, and the
     * server keeps what he sends with MatchStateMachine.setFieldPlacements. The engine's own rule then applies: an illegal arrangement is accepted, and every delivery is a
     * no-ball until it is fixed (FieldingSystem.isFieldLegal / getIllegalFieldReason), which is exactly what the ordinary match does.
     */
    fun setField(seat: Seat, b: MatchBody): ActionResult = synchronized(lock) {
        touch(seat)
        val cur = state ?: return@synchronized bad("not_now", "The match has not started.")
        if (phase == Phase.FINISHED) return@synchronized bad("not_now", "The match is over.")
        if (seat !== bowlingSeat(cur)) return@synchronized bad("not_your_turn", "You are not the fielding side.")
        val asked = b.placements ?: return@synchronized bad("bad_field", "No field was sent.")
        if (asked.size != cur.fieldPlacements.size) return@synchronized bad("bad_field", "The field must hold ${cur.fieldPlacements.size} fielders.")
        val inSide = cur.bowlingTeam.players.map { it.id }.toSet()
        val placements = ArrayList<FieldPlacement>()
        for (row in asked) {
            val id = row["playerId"] ?: return@synchronized bad("bad_field", "A fielder has no id.")
            if (id !in inSide) return@synchronized bad("bad_field", "That fielder is not in the fielding side.")
            val sector = enumOf<FieldingSector>(row["sector"]) ?: return@synchronized bad("bad_field", "That position is not on the field.")
            val depth = enumOf<FieldingDepth>(row["depth"]) ?: return@synchronized bad("bad_field", "That depth is not on the field.")
            val variant = row["variant"]?.let { enumOf<SlipGullyVariant>(it) }
            placements.add(FieldPlacement(id, sector, depth, variant))
        }
        if (placements.map { it.playerId }.toSet().size != placements.size) return@synchronized bad("bad_field", "A fielder was placed twice.")
        val updated = engine { MatchStateMachine.setFieldPlacements(cur, placements) }
        state = updated
        val powerplay = engine { FieldingSystem.isRestrictedBall(updated, updated.score.overs * 6 + updated.score.balls) }
        val legal = engine { FieldingSystem.isFieldLegal(placements, powerplay) }
        val reason = if (legal) null else engine { FieldingSystem.getIllegalFieldReason(placements, powerplay) }
        seq++
        good(
            mapOf(
                "legal" to legal,
                "reason" to reason,
                "message" to if (legal) {
                    "Field set. This arrangement is legal."
                } else {
                    "Field set, but it is illegal. ${reason.orEmpty()} Every delivery will be a no-ball until it is fixed."
                }
            )
        )
    }

    // ------------------------------------------------------------ the scorecard and Match info (patch 201)

    /**
     * The scorecard, for the online match's own Scorecard page: both innings so far with the batting and bowling figures the engine already keeps, the extras and the fall
     * of wickets. Plain data only; the phone words it with the same code an ordinary match's scorecard uses, so both read the same.
     */
    fun card(seat: Seat): Map<String, Any?> = synchronized(lock) {
        touch(seat)
        val v = LinkedHashMap<String, Any?>()
        v["ok"] = true
        v["matchId"] = id
        v["you"] = seat.username
        v["roles"] = rolesMap()
        val s = state
        val innings = ArrayList<Map<String, Any?>>()
        if (s != null) {
            val first = s.firstInningsData
            if (first != null) {
                innings.add(inningsJson(first))
                if (s.currentInnings >= 2) innings.add(inningsJson(s.currentInningsData))
            } else {
                innings.add(inningsJson(s.currentInningsData))
            }
            v["currentInnings"] = s.currentInnings
            v["bowlerId"] = s.currentBowler.id
        }
        v["innings"] = innings
        v
    }

    /**
     * Match info, for the online match's own Match info page: the two sides and their elevens, the ground and its pitch, the toss and the weather this match was given.
     * The weather is the engine's own snapshot, so it is a real fact about the match; rain is off in an online match (see begin), and the view says so rather than
     * showing a chance of rain that can never happen.
     */
    fun info(seat: Seat): Map<String, Any?> = synchronized(lock) {
        touch(seat)
        val v = LinkedHashMap<String, Any?>()
        v["ok"] = true
        v["matchId"] = id
        v["you"] = seat.username
        v["format"] = formatKey
        v["opponentIsComputer"] = other(seat).bot
        v["rain"] = false
        v["stadium"] = mapOf(
            "name" to stadium.name,
            "city" to stadium.city,
            "country" to stadium.country,
            "pitch" to stadium.pitchType.name,
            "pitchDescription" to stadium.pitchDescription,
            "boundary" to stadium.boundarySize.name,
            "altitudeM" to stadium.altitudeM,
            "dewFactor" to stadium.dewFactor,
            "averageFirstInnings" to stadium.avgT20FirstInningsScore,
            "climate" to stadium.climate.description
        )
        v["teams"] = listOf(teamJson(seat), teamJson(other(seat)))
        v["roles"] = rolesMap()
        val s = state
        if (s != null) {
            // Patch 215: the referee and any home side, which an ordinary match's Match info shows and an online one had no way to know.
            s.referee?.let { v["referee"] = it }
            v["homeTeams"] = listOf(seatA.matchTeam, seatB.matchTeam).filter { it.id in stadium.homeTeamIds }.map { it.name }
            v["oversLimit"] = s.oversLimit
            v["innings"] = s.currentInnings
            v["target"] = s.target
            v["battingTeam"] = s.battingTeam.name
            v["bowlingTeam"] = s.bowlingTeam.name
            v["score"] = mapOf("runs" to s.score.runs, "wickets" to s.score.wickets, "overs" to s.score.overs, "balls" to s.score.balls)
            val w = s.weather
            v["weather"] = mapOf(
                "condition" to w.condition.name,
                "temperatureC" to w.temperatureC,
                "humidityPercent" to w.humidityPercent,
                "windKph" to w.windKph,
                "rainChancePercent" to w.rainChancePercent,
                "isDayNight" to w.isDayNight,
                "timeOfDay" to w.timeOfDay?.name
            )
        }
        // The toss, worded by the phone from the same facts the match screen uses.
        v["tossCaller"] = tossCallerSeat.username
        v["youCall"] = tossCallerSeat === seat
        tossCall?.let { v["tossCall"] = if (it == CoinSide.HEADS) "heads" else "tails" }
        tossCoin?.let { v["tossCoin"] = if (it == CoinSide.HEADS) "heads" else "tails" }
        tossWinnerSeat?.let {
            v["tossWinner"] = it.username
            v["youWonToss"] = it === seat
        }
        if (tossBat != null) v["tossChoice"] = if (tossBat == true) "bat" else "bowl"
        v
    }

    /** One innings of the scorecard as plain data (the same facts an ordinary match's scorecard reads). */
    private fun inningsJson(inn: InningsData): Map<String, Any?> {
        val batting = ArrayList<Map<String, Any?>>()
        for (b in inn.batsmanStats) {
            val row = LinkedHashMap<String, Any?>()
            row["id"] = b.playerId
            row["name"] = b.playerName
            row["runs"] = b.runs
            row["balls"] = b.ballsFaced
            row["fours"] = b.fours
            row["sixes"] = b.sixes
            row["strikeRate"] = b.strikeRate
            row["isOut"] = b.isOut
            row["batting"] = b.isCurrentlyBatting
            b.dismissalType?.let { row["dismissalType"] = it.name }
            b.dismissedBy?.let { row["dismissedBy"] = it }
            b.caughtBy?.let { row["caughtBy"] = it }
            b.caughtAt?.let { row["caughtAt"] = it }
            batting.add(row)
        }
        val bowling = ArrayList<Map<String, Any?>>()
        for (b in inn.bowlerStats) {
            val row = LinkedHashMap<String, Any?>()
            row["id"] = b.playerId
            row["name"] = b.playerName
            row["overs"] = b.overs
            row["balls"] = b.balls
            row["maidens"] = b.maidens
            row["runs"] = b.runsConceded
            row["wickets"] = b.wickets
            row["economy"] = b.economy
            row["wides"] = b.wides
            row["noBalls"] = b.noBalls
            bowling.add(row)
        }
        val wickets = ArrayList<Map<String, Any?>>()
        for (w in inn.fallOfWickets) {
            val row = LinkedHashMap<String, Any?>()
            row["wicketNumber"] = w.wicketNumber
            row["batsmanId"] = w.batsmanId
            row["batsmanName"] = w.batsmanName
            row["batsmanRuns"] = w.batsmanRuns
            row["batsmanBalls"] = w.batsmanBalls
            row["teamRuns"] = w.teamRuns
            row["overs"] = w.overs
            row["balls"] = w.balls
            row["dismissalType"] = w.dismissalType.name
            row["dismissedBy"] = w.dismissedBy
            w.caughtBy?.let { row["caughtBy"] = it }
            w.caughtAt?.let { row["caughtAt"] = it }
            wickets.add(row)
        }
        val v = LinkedHashMap<String, Any?>()
        v["battingTeam"] = inn.battingTeamName
        v["bowlingTeam"] = inn.bowlingTeamName
        v["runs"] = inn.totalRuns
        v["wickets"] = inn.totalWickets
        v["overs"] = inn.totalOvers
        v["balls"] = inn.totalBalls
        v["batting"] = batting
        v["bowling"] = bowling
        v["extras"] = mapOf(
            "wides" to inn.extras.wides, "noBalls" to inn.extras.noBalls, "total" to inn.extras.total,
            "byes" to inn.extras.byes, "legByes" to inn.extras.legByes
        )
        v["fallOfWickets"] = wickets
        // Patch 215: the partnerships, which an ordinary scorecard has its own section for (ScorecardLines.partnershipRows): the one in progress first, then the finished ones.
        v["partnerships"] = inn.partnerships.map { p ->
            mapOf(
                "batsman1Id" to p.batsman1Id, "batsman1Name" to p.batsman1Name, "batsman1Runs" to p.batsman1Runs,
                "batsman2Id" to p.batsman2Id, "batsman2Name" to p.batsman2Name, "batsman2Runs" to p.batsman2Runs,
                "totalRuns" to p.totalRuns, "balls" to p.balls, "extras" to p.extras
            )
        }
        val cp = inn.currentPartnership
        v["currentPartnership"] = mapOf(
            "batsman1Id" to cp.batsman1Id, "batsman1Name" to cp.batsman1Name, "batsman1Runs" to cp.batsman1Runs,
            "batsman2Id" to cp.batsman2Id, "batsman2Name" to cp.batsman2Name, "batsman2Runs" to cp.batsman2Runs,
            "totalRuns" to cp.totalRuns, "balls" to cp.balls, "extras" to cp.extras
        )
        return v
    }

    /**
     * The field (patch 202): the arrangement the engine's captain has set for the bowling side, worded exactly as the ordinary field screen words it
     * (FieldingSystem.getPositionLabel), with whether it is legal right now and whether the powerplay restriction is on. It is a view: the captain sets the field, and
     * online the captain is the computer, so nothing here can be changed from the phone.
     */
    fun field(seat: Seat): Map<String, Any?> = synchronized(lock) {
        touch(seat)
        val v = LinkedHashMap<String, Any?>()
        v["ok"] = true
        v["matchId"] = id
        v["you"] = seat.username
        val s = state
        if (s != null) {
            val names = HashMap<String, String>()
            for (p in s.bowlingTeam.players) names[p.id] = p.name
            val powerplay = FieldingSystem.isRestrictedBall(s, s.score.overs * 6 + s.score.balls)
            v["battingTeam"] = s.battingTeam.name
            v["bowlingTeam"] = s.bowlingTeam.name
            v["youAreFielding"] = bowlingSeat(s) === seat
            v["powerplay"] = powerplay
            v["legal"] = FieldingSystem.isFieldLegal(s.fieldPlacements, powerplay)
            v["deepFielders"] = FieldingSystem.countDeepFielders(s.fieldPlacements)
            FieldingSystem.getIllegalFieldReason(s.fieldPlacements, powerplay)?.let { v["illegalReason"] = it }
            v["fielders"] = s.fieldPlacements.map { p ->
                mapOf(
                    "id" to p.playerId, "name" to (names[p.playerId] ?: "Fielder"), "position" to FieldingSystem.getPositionLabel(p),
                    "sector" to p.sector.name, "depth" to p.depth.name, "variant" to p.variant?.name
                )
            }
            // Patch 203: the eleven that can be placed, so the phone can show the same field-setting screen an ordinary match shows.
            v["bowlingXI"] = s.bowlingTeam.players.map { p ->
                mapOf(
                    "id" to p.id, "teamId" to s.bowlingTeam.id, "name" to p.name, "role" to p.role.name,
                    "battingRating" to p.battingRating, "bowlingRating" to p.bowlingRating, "fieldingRating" to p.fieldingRating,
                    "bowlingStyle" to p.bowlingStyle.name
                )
            }
        }
        v
    }

    /** One side of the match: who is playing it, whether it is the computer, and the eleven on the field with its captain, vice-captain and wicketkeeper. */
    private fun teamJson(seat: Seat): Map<String, Any?> {
        val t = seat.matchTeam
        val players = t.players.map { p -> mapOf("id" to p.id, "name" to p.name, "role" to p.role.name) }
        val v = LinkedHashMap<String, Any?>()
        v["name"] = t.name
        v["player"] = seat.username
        v["computer"] = seat.bot
        v["captainId"] = t.captainId
        v["viceCaptainId"] = t.viceCaptainId
        v["wicketkeeperId"] = t.wicketkeeperId
        v["players"] = players
        return v
    }

    /** Who leads each side, by player id: "captain", "vice-captain", "wicketkeeper", or two of them joined with "and" (the scorecard tags names with these). */
    private fun rolesMap(): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (team in listOf(seatA.matchTeam, seatB.matchTeam)) {
            val jobs = LinkedHashMap<String, MutableList<String>>()
            team.captainId?.let { id -> jobs.getOrPut(id) { ArrayList() }.add("captain") }
            team.viceCaptainId?.let { id -> jobs.getOrPut(id) { ArrayList() }.add("vice-captain") }
            team.wicketkeeperId?.let { id -> jobs.getOrPut(id) { ArrayList() }.add("wicketkeeper") }
            for ((id, list) in jobs) map[id] = list.joinToString(" and ")
        }
        return map
    }
}
