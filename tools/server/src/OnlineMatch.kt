package com.cricketsim.server

import com.cricketsim.logic.Anthems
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
import com.cricketsim.logic.DrinksBreak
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
import com.cricketsim.logic.MomentEntries
import com.cricketsim.logic.PendingDismissal
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.SixDistance
import com.cricketsim.logic.Player
import com.cricketsim.logic.PlayerAwards
import com.cricketsim.logic.ResolvedBowlingDecision
import com.cricketsim.logic.SlipGullyVariant
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.StaminaSystem
import com.cricketsim.logic.SuperOver
import com.cricketsim.logic.SuperOverNomination
import com.cricketsim.logic.RunChance
import com.cricketsim.logic.RunDecisions
import com.cricketsim.logic.RunVerdict
import com.cricketsim.logic.SwingType
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossDecision
import com.cricketsim.logic.UmpireDecisions
import com.cricketsim.logic.WeatherSnapshot
import com.cricketsim.logic.WeatherSystem
import com.cricketsim.logic.WinProbability
import com.cricketsim.ui.match.MatchSimulation
import com.cricketsim.logic.BallLines
import kotlin.random.Random

/** Where a match is: who must act next. */
enum class Phase { LOBBY, TOSS, BOWLER, DELIVERY, SHOT, TAP, FIELDING, APPEAL, REVIEW, FIELD_REVIEW, HOLD, PICK, SUPER_OVER, RUN, FINISHED }

/**
 * A moment the match stops for (patch 215), the way an ordinary match stops for a milestone pop-up and for the innings break: [kind] says which ("milestone" or "innings"),
 * [title] and [lines] are the words shown and spoken, and [extra] carries the facts a phone needs to word the rest of the screen (the target, for the innings break).
 */
class PendingHold(val kind: String, val title: String, val lines: List<String>, val extra: Map<String, Any?> = emptyMap())

/**
 * Patch 234: a pick the batting side owes, the way an ordinary match makes him pick. [kind] is "openers" (who faces the first ball and who is at the other end) or "batsman"
 * (who comes in after a wicket), [seat] is the player who owes it, and [dismissal] is the wicket being replaced, so the screen can say how the last batter went.
 */
class PendingPick(val kind: String, val seat: Seat, var member: Member?, val dismissal: PendingDismissal? = null)

/**
 * Patch 531: somebody watching a match. A name, an account and when their phone last asked, and nothing else: a watcher has no [Seat] in the match, which is
 * what makes it impossible for one to act on it.
 */
class Watcher(val userId: Long, val username: String) {
    @Volatile var lastSeenMs: Long = System.currentTimeMillis()
}

/**
 * Patch 538: one person on a side. A side is a group of people, one of them its captain, and each person controls some of the side's eleven players:
 * whoever controls the striker bats that ball, whoever controls the bowler bowls that over, whoever controls the fielder takes that chance, whoever
 * controls the keeper keeps. A player nobody controls is played by the computer, which is what career mode already does with a team-mate offline.
 *
 * A side of one person - every match there was before teams - has a single member who controls all eleven, so nothing about those matches changes.
 */
class Member(val userId: Long, val username: String) {
    /** The side's captain: he names the parts, picks the bowler and the openers, sets the field and answers the appeals and reviews. */
    @Volatile var captain: Boolean = false
    // How this person fields (audio/GameSettings.kt FieldingMode), whether he takes his own runs, and his own level. Each person has his own, which is what a
    // side of mixed abilities needs and what a match between two people already had.
    @Volatile var fieldingMode: String = "AUTOMATIC"
    @Volatile var runningMode: String = "AUTO"
    @Volatile var difficulty: Difficulty = Difficulty.MEDIUM
    @Volatile var lastSeenMs: Long = System.currentTimeMillis()
    var consecutiveTimeouts: Int = 0
    /** The players of this side's eleven this person controls, by player id. */
    val owns: MutableSet<String> = HashSet()
    /**
     * Patch 538: his players are being played by the computer. Set when he misses three of his own turns in a row or leaves, and cleared when he comes back.
     * One person going quiet must never cost his side the match, and he must be able to take his players back.
     */
    @Volatile var away: Boolean = false
    /** True when he left on purpose rather than going quiet. He can still come back. */
    @Volatile var left: Boolean = false

    // How honest this person's timing reports look (see OnlineMatch.finishTap and Matches.flagIfSuspicious), per person rather than per side.
    var taps: Int = 0
    var perfectTaps: Int = 0
    var timingSamples: Int = 0
    var timingSum: Double = 0.0
    var timingSumSq: Double = 0.0
    var timingAbsSum: Double = 0.0
    var implausibleTaps: Int = 0
    var bowls: Int = 0
    var perfectBowls: Int = 0

    /** False while his players are with the computer, which is what every check for "is there a person here" asks. */
    val active: Boolean get() = !away

    fun ownsPlayer(playerId: String?): Boolean = playerId != null && owns.contains(playerId)
}

/**
 * One of the two sides of an online match: a group of people (or the computer, for practice).
 *
 * Patch 662: a side also arrives with what its captain picked for it before the match was made - the eleven it plays, and the ground he asked to host it. Both
 * are his own choice from the ordinary pre-match screens, and both are kept here so the match is made from them rather than from a guess. A side that picked
 * nothing (a computer, or a phone on an older build) leaves both null and gets the automatic eleven and no ground of its own.
 */
class Seat(
    val userId: Long,
    val username: String,
    val team: Team,
    val bot: Boolean,
    val chosenXI: CricketData.AutoXIResult? = null,
    val chosenStadium: Stadium? = null
) {
    /** The side as it plays: the roster team cut down to its best eleven. Set when the match is made. */
    lateinit var matchTeam: Team
    var rating: Int = 1000

    /**
     * Patch 538: the people on this side, the captain first. Always at least one: a side of one person is every match there was before teams, and its
     * single member controls all eleven players.
     */
    val members = ArrayList<Member>()

    init {
        members.add(Member(userId, username).also { it.captain = true })
    }

    /** The side's captain, whoever that is now. */
    val captain: Member get() = members.first()

    fun member(userId: Long): Member? = members.firstOrNull { it.userId == userId }

    /**
     * Patch 538: the person who answers for the side right now. The captain while he is here, and the next person by the order he joined when the captain
     * has gone quiet or left, so a side never loses its toss, its bowler choices or its reviews to one bad connection.
     */
    fun actingCaptain(): Member? = members.firstOrNull { it.active }

    /** The person who controls a player of this side, or null when the computer plays him. */
    fun ownerOf(playerId: String?): Member? {
        if (playerId == null) return null
        for (m in members) if (m.active && m.ownsPlayer(playerId)) return m
        return null
    }

    /** Patch 538: the captain controls all eleven, which is the shape a side has before anybody else joins it. */
    fun giveCaptainTheWholeSide() {
        val ids = matchTeam.players.map { it.id }
        captain.owns.clear()
        captain.owns.addAll(ids)
    }

    @Volatile var lastSeenMs: Long = System.currentTimeMillis()

    // The side's own settings, kept where they were so every existing caller reads them the same way. They belong to the captain; each person's own are set
    // through his Member (patch 538).
    var fieldingMode: String
        get() = captain.fieldingMode
        set(value) { captain.fieldingMode = value }
    var runningMode: String
        get() = captain.runningMode
        set(value) { captain.runningMode = value }
    var difficulty: Difficulty
        get() = captain.difficulty
        set(value) { captain.difficulty = value }
    var consecutiveTimeouts: Int
        get() = captain.consecutiveTimeouts
        set(value) { captain.consecutiveTimeouts = value }
    var taps: Int
        get() = captain.taps
        set(value) { captain.taps = value }
    var perfectTaps: Int
        get() = captain.perfectTaps
        set(value) { captain.perfectTaps = value }
    var timingSamples: Int
        get() = captain.timingSamples
        set(value) { captain.timingSamples = value }
    var timingSum: Double
        get() = captain.timingSum
        set(value) { captain.timingSum = value }
    var timingSumSq: Double
        get() = captain.timingSumSq
        set(value) { captain.timingSumSq = value }
    var timingAbsSum: Double
        get() = captain.timingAbsSum
        set(value) { captain.timingAbsSum = value }
    var implausibleTaps: Int
        get() = captain.implausibleTaps
        set(value) { captain.implausibleTaps = value }
    var bowls: Int
        get() = captain.bowls
        set(value) { captain.bowls = value }
    var perfectBowls: Int
        get() = captain.perfectBowls
        set(value) { captain.perfectBowls = value }
}

/** The answer to a player's action. */
class ActionResult(val ok: Boolean, val error: String = "", val message: String = "", val data: Map<String, Any?> = emptyMap())

/** What a phone sends to the match calls. Every field is optional so a missing one is a clean error. */
class MatchBody(
    val format: String? = null,
    val teamId: String? = null,
    val opponentTeamId: String? = null,
    // Patch 263: the difficulty the person set on his own phone, sent with a practice match. Missing or unknown means MEDIUM, which is what every practice match played before this.
    val difficulty: String? = null,
    val username: String? = null,
    val challengeId: String? = null,
    val id: String? = null,
    val decision: String? = null,
    val call: String? = null,
    val bowlerId: String? = null,
    // Patch 234: the batting side's openers and the batter in after a wicket.
    val strikerId: String? = null,
    val nonStrikerId: String? = null,
    val batsmanId: String? = null,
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
    val outcome: String? = null,
    // Patch 222: the three batters, in batting order, and the one bowler a side names for a Super Over.
    val batterIds: List<String>? = null,
    // Patch 224: the run verdict the phone reports (the runs he took, whether the last run was a run out, and the overthrow runs), and this player's running setting.
    // Patch 493: the four verdict fields are no longer read. The phone sends only what the batter decided ("attempt": true is going for the next run, false is
    // staying) and the server makes the throw itself; a body that carries the old verdict instead is a phone on an older build, and it is refused rather than believed.
    val runs: Int? = null,
    val overthrows: Int? = null,
    val runOut: Boolean? = null,
    val fielder: String? = null,
    val attempt: Boolean? = null,
    // Patch 493: how he answers a run (Settings > Running between the wickets), because the server words the next prompt and the two settings are worded differently.
    val byButtons: Boolean? = null,
    val runningMode: String? = null,
    // Patch 519: a chat message. Trimmed, and 300 characters at most; anything else is refused with the reason.
    val text: String? = null,
    // Patch 539: the lobby. The players a captain gives to one of his people, or a named part, and the room a chat or a report is in.
    val players: List<String>? = null,
    val preset: String? = null,
    val room: String? = null,
    /**
     * Patch 662: what this player picked for himself on the ordinary pre-match screens before his match was made - his playing eleven and the three jobs the
     * ordinary screen asks for, and the ground he wants to host the match. Every one of them is optional: a phone on an older build sends none, and it gets
     * exactly what it got before, the side's automatic eleven and a ground the server draws itself.
     *
     * Patch 663: the eleven travels as the players' names, not as their ids. A player's id is a fresh UUID made when a process builds the squads, so the ids this
     * phone holds have never been seen by the server; patch 662 sent them and every ordinary eleven was refused. See MatchApi.readXI.
     */
    val xiNames: List<String>? = null,
    val captainName: String? = null,
    val viceCaptainName: String? = null,
    val wicketkeeperName: String? = null,
    val stadiumId: String? = null
)

/**
 * Patch 519: one line of the chat between the two players.
 *
 * Text lines carry words. A voice line (patch 520) carries its recording in memory until the other phone has fetched it, and then carries nothing: the
 * server deletes a voice message the moment it has been delivered, which is what he asked for on 9 December. Nothing here is written to the database, so a
 * chat lives exactly as long as the match it belongs to.
 */
class ChatLine(
    val id: Long,
    val fromUserId: Long,
    val fromName: String,
    val text: String,
    val seconds: Int,
    val voice: Boolean,
    val atMs: Long,
    // Patch 531: a line the room says about itself ("Asha is now watching.") rather than one a person wrote. Only the watchers' room has these.
    val system: Boolean = false,
    // Patch 543: which room the line was said in. "all" is the match's own room, heard by everybody; "side:<captain>" is one side's room, heard by that side
    // and by nobody on the other. The key is the side, not a person, so a captain handing over does not open a new room.
    val room: String = "all"
) {
    /** Patch 520: the recording and its type. Null once the other phone has taken it. */
    @Volatile var audio: ByteArray? = null
    @Volatile var audioType: String = ""
}

private class PendingShot(val footwork: FootworkType, val shot: NamedShot, val intent: IntentDirection?)

/**
 * An appeal waiting on a person (patch 203): the fielding side is asked whether it appeals, and the umpire's answer was worked out when the ball was played, the way an
 * ordinary match works it out (UmpireDecisions).
 */
private class PendingAppeal(
    val before: MatchState,
    val result: BallResult,
    val seat: Seat,
    // Patch 538: the person who owes the answer, so a side of several people asks the right one and a timeout is charged to him.
    var member: Member?,
    val umpireOut: Boolean,
    val kind: DismissalType,
    val bowlerName: String,
    val batterName: String,
    val caughtBehind: Boolean,
    // Patch 494: the answer once the side that has to give one has given it, or null while the clock is still running. The umpire's answer is not sent to
    // that phone until this is set, so the phone cannot know whether the umpire gave it out before it decides whether to appeal.
    var answered: Boolean? = null
)

/**
 * A not out waiting on the fielding side (patch 205): the second review an ordinary match has, with the third umpire's answer worked out once when it is offered.
 */
private class PendingFieldReview(
    val before: MatchState,
    val result: BallResult,
    val notOut: BallResult,
    val seat: Seat,
    // Patch 538: the person who owes the answer (the fielding side's captain), so a timeout is charged to him.
    var member: Member?,
    val kind: UmpireDecisions.ReviewKind,
    val verdict: DrsVerdict,
    val reviewsLeft: Int,
    val truthOut: Boolean,
    val tier: BowlingQualityTier?,
    // Patch 290: the same as the batting side's review: the answer, once it has been given, and the phase that plays it out on both phones.
    var answered: Boolean? = null,
    // Patch 355: the phones that have said they have played it out, exactly as the batting side's review does now.
    val played: MutableSet<Long> = HashSet()
)

/**
 * A ball waiting on a person's hands (patch 204): a catch, a stumping, a run out or a ball to stop, the same chances an ordinary match offers its own player when manual
 * fielding is on (ManualFielding.kt and FullFielding.kt).
 */
private class PendingFielding(
    val before: MatchState,
    val result: BallResult,
    val seat: Seat,
    // Patch 538: the person who controls the fielder the chance came to, so a side of several people asks the right one.
    var member: Member?,
    val chance: CatchChance
)

/**
 * A ball worth runs, waiting on the batter (patch 224): what the ball is worth, and the facts the ordinary run page reads out.
 *
 * Patch 493: the page is the server's now. It used to be one answer for the whole ball - the phone rolled the throw, worked out the overthrows and decided whether
 * the batter was out, and the server only checked the claim - so a modified phone could take a run out it never got or wave away one it did. The page is now a
 * sequence of answers and the server makes every throw (runAttempt): [runs] and [overthrows] are the server's own count, [overLeft] is what a wild throw has left
 * on offer, [thrown] is the throw that made them, and [said] is the line the phone says next. [over] with [verdict] is a page that has said its last line and is
 * only waiting for the phone to say it has played it (runPlayed).
 */
private class PendingRun(
    val before: MatchState,
    val result: BallResult,
    val seat: Seat,
    // Patch 538: the person who controls the batter at the striker's end (or, when the computer is batting, the man at the other end).
    var member: Member?,
    val chance: RunChance,
    // The runs he has completed and the overthrow runs he has taken, both the server's count.
    var runs: Int = 0,
    var overthrows: Int = 0,
    // The overthrow runs still on offer from the last wild throw, and the throw itself (for the words of an overthrow and the fielder named on a run out).
    var overLeft: Int = 0,
    var thrown: RunDecisions.ThrowResult? = null,
    var where: String = "",
    // The next line to say, how many answers the page has had, and how he answers a run, which the line's wording depends on.
    var said: String = "",
    var step: Int = 0,
    var byButtons: Boolean = false,
    // The page has said its last line: [verdict] is what the ball becomes, and it is applied when the phone says it has played the page out.
    var over: Boolean = false,
    var verdict: RunVerdict? = null
)

/**
 * A dismissal waiting on a person (patch 203): the batting side is asked whether it reviews, and the third umpire's report is worked out when the answer comes, so the match
 * only ever takes one step from what both sides can see.
 */
private class PendingReview(
    val before: MatchState,
    val result: BallResult,
    val seat: Seat,
    // Patch 538: the person who owes the answer (the batting side's captain), so a timeout is charged to him.
    var member: Member?,
    val drsCase: DrsCase,
    val reviewsLeft: Int,
    val nextBatsmanNeeded: Boolean,
    // The third umpire's answer, worked out once when the review is offered. The phone is shown this very report and the server applies this very report, so what he is
    // shown and what the match does cannot disagree.
    val report: DrsReport,
    // Patch 290: the answer once somebody has given one, or null while the clock is still running. The review phase stays up for the report's own length after the
    // answer, so both phones play the third umpire's answer to its end, and the ball is applied when that time is up.
    var answered: Boolean? = null,
    // Patch 352: the phones that have said they have played the report out. A clock cannot know how long the third umpire's voice takes on a phone reading it
    // with TalkBack, so the phones say when they are done and the clock is only the backstop for one that never says anything.
    val played: MutableSet<Long> = HashSet()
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
    val stadium: Stadium,
    /**
     * Patch 263: the level the computer plays at, which is the difficulty the person set on his own phone. A match between two people has no single setting to apply, so it
     * stays at MEDIUM, which the engine treats as level.
     */
    val matchDifficulty: Difficulty = Difficulty.MEDIUM,
    /**
     * Patch 319: where every random draw this match makes comes from. A match built with a seeded generator can be
     * played again draw for draw, which is what turns a sweep failure into something that can be replayed instead of
     * a story about one run out of forty eight. Every existing caller keeps the shared generator by leaving it out.
     */
    private val rng: Random = Random.Default,
    /**
     * Patch 539: a match between friends starts in the lobby, where each captain asks his own people to play and hands out the parts, and starts when both
     * captains say so. A practice match and a random one start at the toss as they always did, because there is nobody to invite.
     */
    private val teamLobby: Boolean = false,
    /**
     * Patch 662: whose ground this match is on. The two players each pick a ground and the server tosses a coin between them when the match is made; this is the
     * name of the player whose ground came up, or null when neither picked one and the server drew the ground itself. It lives on the match rather than on a
     * phone so both phones read the same answer, exactly as they read the same toss.
     */
    val stadiumHostName: String? = null
) {
    companion object {
        const val OBSERVER_ID = "online_observer"
        const val TOSS_MS = 30_000L
        // Patch 229: the time both players have to read the pitch report before the toss starts without them. Reading a report with TalkBack is not a thirty-second job, so
        // the toss has its own clock and this one is only a guard against an abandoned match.
        const val PITCH_MS = 240_000L
        const val BOWLER_MS = 20_000L
        // Patch 205: two minutes, not forty-five seconds. Players who work by ear with TalkBack cannot bowl in seconds.
        const val DELIVERY_MS = 120_000L
        const val SHOT_MS = 120_000L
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
        // Patch 307: read from the ordinary match's own decision window instead of copying the number. It is the same length and it starts at the same
        // moment: the phase is entered when the offer is put to the batting side, which is when the ordinary match starts its own window.
        const val REVIEW_MS = DrsSystem.USER_DECISION_WINDOW_MS

        /** How long a fielding chance waits (patch 204): the chance's own buzzes, the phone's voice before them, and slack for the way there and back. */
        const val FIELDING_MIN_MS = 15_000L
        const val FIELDING_MAX_MS = 30_000L
        const val FIELDING_SLACK_MS = 12_000L

        /**
         * How long the innings break and a milestone pop-up wait for both players (patch 215). Two minutes, because it is something to read rather than something to answer,
         * and a player who never carries on must not leave the other one stuck: the match carries on by itself when the time is up.
         */
        const val HOLD_MS = 120_000L
        // Patch 290: how long both phones have to play a review out. The review phase now stays up for the report's own timeline after the answer, so the side that is
        // not deciding gets the whole thing instead of losing it the moment the other side answers. This is the floor, for a review with nothing to step through.
        // Patch 307: how long the verdict itself stays up after the checks have played, so the person can hear it and press Continue. The checks
        // are the ordinary match's own REVIEW_DURATION_MS, below.
        const val REVIEW_VERDICT_MS = 6_000L
        const val REVIEW_PLAYBACK_MS = 6_000L
        // Patch 290: the ceiling, so a long report cannot hold the match longer than this.
        const val REVIEW_PLAYBACK_MAX_MS = 18_000L

        /**
         * Patch 352: how long the review waits for the phones to say they have played the report out, when none of them says anything. The report is about
         * twenty five seconds of the third umpire's voice with the sounds between his lines, and the verdict is read after it, so a phone that is playing it
         * needs most of that. This is the backstop for a phone that has gone: long enough not to cut a review short, short enough that one dead phone cannot
         * hold the other player's match.
         */
        const val REVIEW_PLAY_BACKSTOP_MS = 60_000L

        /**
         * Patch 355: the same backstop for the fielding side's review of a not out. It was the last wait in the match still ended by a clock that knew nothing
         * about the report the phone plays, and it is the same report, so it gets the same rule: the phones say when they have played it, and this is only what
         * happens when one of them never says anything.
         */
        const val FIELD_REVIEW_BACKSTOP_MS = 60_000L

        /**
         * Patch 352: how long after a review has ended a phone may still say it played it. Two people finishing at the same second is not a fault: the first
         * report can end the review while the second is on its way. Without this the second phone would be told "There is no review to answer." on its match
         * screen, for doing exactly the right thing. A report with no review open and none just ended is still refused.
         */
        const val REVIEW_REPORT_GRACE_MS = 10_000L
        // Patch 290: a fielding review's screen has no steps to measure, so it plays for its own fixed run.
        const val FIELD_PLAYBACK_MS = 10_000L
        // Patch 230: the national anthems play through between the toss and the first ball, so their hold is longer than a pop-up's.
        const val ANTHEM_MS = 180_000L
        // Patch 234: how long the batting side has to pick his openers or the batter in. An ordinary match never times this out; this is the guard for a player who has gone.
        const val PICK_MS = 90_000L

        /**
         * Patch 519: how much chat a match keeps, how much of it rides in the view, how long one message may be, and how fast one player may send.
         *
         * A message is a word between two people during a match, not a forum. Sixty lines is more than an hour of play, eight of them ride in the view that
         * goes out about once a second so a message is heard as it arrives, and a second and a half between messages is faster than anybody types with a
         * screen reader. Keeping the view small matters on a free server: every line in it is sent to both phones on every change.
         */
        const val MAX_CHAT_LINES = 60
        /**
         * Patch 531: the people watching. Ten to a match and eighty on the server at once (his call on 21 December, raised from six and forty); the held-question
         * budget and the arithmetic behind all of it are in WatchApi, where they are used. Ninety seconds without a question means a phone has gone, and it is
         * dropped from the room without a line.
         */
        /** Patch 539: the most people one side can hold, which is the eleven who play, and how long a lobby waits before the match starts anyway. */
        const val MAX_TEAM_SIZE = 11
        const val LOBBY_MS = 600_000L
        const val MAX_WATCHERS_PER_MATCH = 10
        const val WATCHER_QUIET_MS = 90_000L
        const val CHAT_TAIL = 8
        const val MAX_CHAT_TEXT = 300
        const val CHAT_GAP_MS = 1_500L

        /**
         * Patch 520: a voice message. Half a minute at the recorder's own bitrate is about 240 KB, so 320 KB is a ceiling with room in it, and a recording
         * over it is refused rather than kept.
         *
         * A recording is kept for three minutes after it arrives and then it is gone, whether or not anybody played it. That is the rule he set on
         * 19 December when he asked for voice messages to be replayable: the panel can play one again while it is there, and nothing is kept beyond the
         * three minutes. Only four are ever held at once, so a player who has gone quiet cannot fill a free box's memory with sixty of them; past four,
         * the oldest one still waiting is dropped. The match itself is the thing that must not fall over.
         */
        const val MAX_CHAT_AUDIO = 320_000
        const val MAX_CHAT_SECONDS = 30
        const val MAX_HELD_VOICE = 4
        const val CHAT_VOICE_KEEP_MS = 180_000L

        /**
         * Patch 536: the two rooms a chat can be in. They number their messages separately, so a report names the room as
         * well as the message: an id alone would be ambiguous, and the wrong line copied into a report is exactly the kind
         * of quiet mistake this feature must not make.
         */
        const val ROOM_PLAYERS = "players"
        const val ROOM_WATCHERS = "watchers"

        /**
         * How long a side has to name its Super Over team (patch 222). An ordinary match never times this out, so this is the one number with no offline answer to copy: it is
         * generous, because it is five short pages (three batters, then the bowler), and a side that runs out of time gets its captain's choice, which is the same rule the
         * computer's side uses (SuperOver.aiNomination). Nothing is decided for it that the ordinary match would not decide.
         */
        const val SUPER_OVER_NOMINATE_MS = 90_000L

        /**
         * How long the run page has (patch 224, raised by patch 353). An ordinary match gives each decision five seconds and lets the page run on, and the page ends itself
         * when a decision times out, so this clock is not what limits him: it is the guard for a phone that has stopped answering. Forty seconds was not enough for the
         * speech the page actually says. Its opening line is about forty words, and each run after it is "One run completed" with where the ball and the fielder are and the
         * next ask: at TalkBack speed that is eighteen seconds before the first five-second decision and twelve between the others, so three decisions come to about eighty
         * seconds before the way there and back. One hundred and twenty is the same figure the delivery and the shot were raised to for the same reason, so a person working
         * by ear gets one answer everywhere. While it is open the match's own turn clock is not running, because he is no longer on the shot clock. If it runs out with no
         * verdict the ball is counted as no run, which is exactly what an ordinary match does with no answer.
         */
        const val RUN_PAGE_MS = 120_000L

        /**
         * Patch 493: how long the run page's last line waits for the phone to say it has played it (runPlayed). The ball behind the page used to be counted the
         * moment the throw was made, so the next screen spoke over "the batter is run out". It is the same rule a review follows (patch 352): the length of the
         * line belongs to the phone, and this clock is only the backstop for one that has gone. Twenty five seconds is longer than the longest line the page ends
         * on and short enough that a dead phone cannot hold the other player's match.
         */
        const val RUN_PLAY_BACKSTOP_MS = 25_000L

        /**
         * Patch 494: how long the umpire's answer waits for the phone to say it has played it (appealPlayed). It is one short line in the umpire's recorded voice
         * - "Out!" or "Not out. The appeal is turned down." - so ten seconds is generous, and it is only what happens when a phone says nothing at all. A phone on
         * an older build never says it, so this clock is also how long such a phone waits on the appeal screen: kept short for that reason.
         */
        const val APPEAL_PLAY_BACKSTOP_MS = 10_000L

        /** How far a reported tap may differ from the server's own clock before the server uses its own (patch 196). */
        const val TAP_TOLERANCE_MS = 300.0

        /**
         * Patch 662: the side as it plays. It is the eleven this player picked on the ordinary pre-match screen when he picked one, and the automatic eleven
         * otherwise - which is every match there was before this patch, and every side whose phone sent nothing.
         */
        private fun squadOf(seat: Seat): Team {
            val xi = seat.chosenXI ?: CricketData.autoSelectPlayingXI(seat.team)
            return CricketData.buildMatchSquad(seat.team, xi.players.map { it.id }, xi.captainId, xi.viceCaptainId, xi.wicketkeeperId)
        }
    }

    private val lock = Any()
    // Patch 263: the level this match's engine maths uses for the person's side. It was the constant Difficulty.MEDIUM, so every practice match played at medium.
    private val DIFFICULTY: Difficulty = matchDifficulty
    // Patch 275: true when both seats are people. Only then is there a per-player level to apply; a practice match keeps patch 263's behaviour,
    // where the person's seat is the engine's user and the single match level is applied to his side.
    private val perPlayerDifficulty: Boolean = !seatA.bot && !seatB.bot

    /**
     * Patch 275: the level a ball is played at. In a match between two people it is the striker's own, so his setting governs his own innings.
     * Patch 538: and in a side of several people it is the level of whoever controls the striker.
     */
    private fun levelFor(s: MatchState): Difficulty =
        if (perPlayerDifficulty) (strikerOwner(s)?.difficulty ?: battingSeat(s).difficulty) else DIFFICULTY

    /** Patch 275: this player's own difficulty, the same shape as the running and fielding settings he already sends. */
    fun setDifficulty(seat: Seat, name: String?, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val level = when (name?.trim()?.uppercase()) {
            "EASY" -> Difficulty.EASY
            "HARD" -> Difficulty.HARD
            "HARDEST" -> Difficulty.HARDEST
            "MEDIUM" -> Difficulty.MEDIUM
            else -> return@synchronized bad("bad_difficulty", "That difficulty is not known.")
        }
        (seat.member(by) ?: seat.captain).difficulty = level
        good()
    }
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
        else -> if (rng.nextBoolean()) seatA else seatB
    }
    /**
     * Patch 229: the weather this match is played in, rolled when the match is made rather than at the toss, because the pitch report comes before the toss and has to describe
     * the weather the match will really be played in (logic/PitchReport.kt reads it, as an ordinary match's report does). begin() uses this same snapshot.
     */
    private val weather: WeatherSnapshot = WeatherSystem.generateWeatherForStadium(stadium, rng = rng)

    /** Patch 229: the players who have read the pitch report. The toss does not start until both have, or their reading time is up. */
    private val pitchReady = HashSet<Long>()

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
    // Patch 229: the first clock is the pitch report's, not the toss's.
    var deadlineMs: Long = System.currentTimeMillis() + PITCH_MS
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
    /** Patch 234: the openers or the batter in that the batting side still owes. */
    private var pendingPick: PendingPick? = null
    /** Patch 235: what the bowling side's own delivery was, in an ordinary match's words, and whose delivery it was, so it is only ever shown to him. */
    private var lastDeliveryForBowler: List<String> = emptyList()
    private var lastDeliveryBy: Long = -1
    private var pendingReview: PendingReview? = null
    // Patch 352: when the last review ended, for a report that arrives a moment after the other phone's ended it (see reviewPlayed).
    @Volatile private var reviewEndedAtMs: Long = 0L
    private var pendingFielding: PendingFielding? = null
    // Patch 224: the ball the batter is deciding runs on.
    private var pendingRun: PendingRun? = null
    // Patch 493: when the last run page ended, for a phone saying it has played it a moment after the page was already gone (see runPlayed).
    @Volatile private var runEndedAtMs: Long = 0L
    // Patch 494: the same for the appeal's own line, for the same reason (see appealPlayed).
    @Volatile private var appealEndedAtMs: Long = 0L
    // Patch 225: the early or late note for this player's own swing, which belongs to exactly the ball it was made on.
    private var pendingSwingNote: String = ""
    private var pendingFieldReview: PendingFieldReview? = null
    // Patch 355: when the last fielding review ended, for a report that arrives a moment after the other phone's ended it.
    @Volatile private var fieldReviewEndedAtMs: Long = 0L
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
    // Patch 222: the Super Over teams the two sides have named, by user id, for the round being asked. Cleared when the round starts.
    private val superOverNominations = HashMap<Long, SuperOverNomination>()
    // Patch 519: the chat, in memory with the match and gone when the match is.
    private val chat = ArrayList<ChatLine>()
    private var chatSeq = 0L
    private val lastChatAt = HashMap<Long, Long>()

    init {
        seatA.matchTeam = squadOf(seatA)
        seatB.matchTeam = squadOf(seatB)
        // Patch 539: a match between friends opens in the lobby, with its own clock so an abandoned one cannot sit there for ever.
        if (teamLobby) {
            phase = Phase.LOBBY
            deadlineMs = System.currentTimeMillis() + LOBBY_MS
        }
        // Patch 538: before anybody else joins a side, its captain controls all eleven of its players, which is the whole of every match there was before teams.
        if (!seatA.bot) seatA.giveCaptainTheWholeSide()
        if (!seatB.bot) seatB.giveCaptainTheWholeSide()
    }

    private inline fun <T> engine(block: () -> T): T = synchronized(ENGINE_LOCK) { block() }

    private fun good(data: Map<String, Any?> = emptyMap()) = ActionResult(true, data = data)
    private fun bad(error: String, message: String) = ActionResult(false, error, message)

    fun seatOfUser(userId: Long): Seat? = when {
        !seatA.bot && seatA.member(userId) != null -> seatA
        !seatB.bot && seatB.member(userId) != null -> seatB
        else -> null
    }

    /** Patch 538: the person behind a phone, or null when that account is not on either side of this match. */
    fun memberOfUser(userId: Long): Member? = seatOfUser(userId)?.member(userId)

    fun other(seat: Seat): Seat = if (seat === seatA) seatB else seatA
    fun touch(seat: Seat) { seat.lastSeenMs = System.currentTimeMillis() }

    /** Patch 538: a phone has asked, so its person and his side are both marked as here. */
    fun touch(seat: Seat, by: Long) {
        val now = System.currentTimeMillis()
        seat.lastSeenMs = now
        seat.member(by)?.lastSeenMs = now
    }

    /**
     * Patch 237: the thing a waiting phone sleeps on. A phone asks what the match is doing and, when nothing has moved since its own number, the server keeps the question
     * open for a few seconds instead of answering "nothing" at once; the view moving is what wakes it, so the answer goes out the moment a ball, a chance, an appeal or a
     * timeout happens rather than at the next tick of the phone's clock.
     */
    private val changeLock = java.util.concurrent.locks.ReentrantLock()
    private val changeSignal = changeLock.newCondition()

    /**
     * Patch 237: the view has changed. Every place that used to move [seq] now comes through here, so the number and the wake-up can never drift apart.
     */
    private fun bump() {
        seq++
        changeLock.lock()
        try {
            changeSignal.signalAll()
            // Patch 531: a ball also moves the watchers, so their question goes out with the players' rather than at the next tick of their own clock.
            watchSeq++
            watchSignal.signalAll()
        } finally {
            changeLock.unlock()
        }
    }

    // ------------------------------------------------------------ watching (patch 531)

    /**
     * Patch 531: the people watching this match.
     *
     * A watcher has no [Seat], and that is the whole of the safety. Every action on a match resolves the caller to a seat (seatOfUser), so there is no action a
     * watcher could send that this server would take, and no permission check to get wrong. Nothing about a watcher reaches a player either: they are not in
     * view(), not in the chat, and not in any answer a player's phone asks for.
     *
     * The room has its own number and its own change signal, so a line said in it wakes the watchers and nobody else; a ball moves both. The room's own chat and
     * its recordings are kept exactly as the players' are (MAX_CHAT_LINES, MAX_HELD_VOICE, CHAT_VOICE_KEEP_MS), because they are the same kind of thing.
     */
    private val watchers = ArrayList<Watcher>()
    private val watchChat = ArrayList<ChatLine>()
    private var watchChatSeq = 0L
    private val watchChatAt = HashMap<Long, Long>()
    @Volatile var watchSeq: Long = 0L
        private set
    private val watchSignal = changeLock.newCondition()

    /** Patch 531: the watchers' own change signal, taken the same way as the players' (see bump). */
    private fun watchBump() {
        changeLock.lock()
        try {
            watchSeq++
            watchSignal.signalAll()
        } finally {
            changeLock.unlock()
        }
    }

    /** Patch 531: the watchers' side of awaitChange, on the watchers' own number. */
    fun awaitWatchChange(since: Long, waitMs: Long) {
        if (waitMs <= 0L) return
        val deadline = System.currentTimeMillis() + waitMs
        changeLock.lock()
        try {
            while (watchSeq == since) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0L) return
                try {
                    watchSignal.await(minOf(left, 1000L), java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    return
                }
            }
        } finally {
            changeLock.unlock()
        }
    }

    /** Patch 531: how many are watching, for the per-match cap and for the server-wide count. */
    fun watcherCount(): Int = synchronized(lock) { watchers.size }

    fun watcherNames(): List<String> = synchronized(lock) { watchers.map { it.username } }

    fun isWatching(userId: Long): Boolean = synchronized(lock) { watchers.any { it.userId == userId } }

    /** Patch 531: a watcher's phone has asked, so it is still in the room. */
    fun watchingSeen(userId: Long) {
        synchronized(lock) { watchers.firstOrNull { it.userId == userId }?.lastSeenMs = System.currentTimeMillis() }
    }

    /**
     * Patch 531: somebody starts watching. The room is told, so the other watchers know who is there, and the watchers' phones are woken for the line.
     *
     * Refused: a match that has finished, a player of this match (there is nothing to watch), and a seventh watcher on one match. Everything else - friendship,
     * blocking, the forty on the server - is decided in WatchApi, where the person asking is known by name.
     */
    fun addWatcher(userId: Long, username: String): ActionResult = synchronized(lock) {
        if (phase == Phase.FINISHED) return@synchronized bad("match_over", "That match has finished.")
        if (seatOfUser(userId) != null) return@synchronized bad("your_own_match", "You are playing in this match, so there is nothing to watch.")
        val already = watchers.firstOrNull { it.userId == userId }
        if (already != null) {
            already.lastSeenMs = System.currentTimeMillis()
            return@synchronized good(mapOf("already" to true))
        }
        if (watchers.size >= MAX_WATCHERS_PER_MATCH) {
            return@synchronized bad(
                "watch_full",
                "There are already " + MAX_WATCHERS_PER_MATCH + " people watching this match. Try again in a few minutes."
            )
        }
        watchers.add(Watcher(userId, username))
        addWatchLine(ChatLine(++watchChatSeq, 0L, "", username + " is now watching.", 0, false, System.currentTimeMillis(), true))
        good()
    }

    /** Patch 531: somebody stops watching by hand, so the room is told. A phone that simply goes quiet is dropped without a line (pruneWatchers). */
    fun removeWatcher(userId: Long, sayIt: Boolean): Boolean = synchronized(lock) {
        val gone = watchers.firstOrNull { it.userId == userId } ?: return@synchronized false
        watchers.remove(gone)
        if (sayIt) {
            addWatchLine(ChatLine(++watchChatSeq, 0L, "", gone.username + " stopped watching.", 0, false, System.currentTimeMillis(), true))
        } else {
            watchBump()
        }
        true
    }

    /**
     * Patch 531: a watcher whose phone has not asked for ninety seconds is no longer watching. A phone that is put down, backgrounded or loses its line must not
     * hold a place in the room for ever, and must not chatter the room by coming and going.
     */
    fun pruneWatchers(now: Long) {
        synchronized(lock) {
            if (watchers.isEmpty()) return@synchronized
            val quiet = watchers.filter { now - it.lastSeenMs > WATCHER_QUIET_MS }
            if (quiet.isNotEmpty()) {
                watchers.removeAll(quiet)
                watchBump()
            }
        }
    }

    private fun addWatchLine(line: ChatLine) {
        watchChat.add(line)
        while (watchChat.size > MAX_CHAT_LINES) watchChat.removeAt(0)
        watchBump()
    }

    /** Patch 531: the newest lines of the room, which ride in the watcher's view so a message is heard as it arrives. */
    private fun watchChatTail(userId: Long): List<Map<String, Any?>> = watchChat.takeLast(CHAT_TAIL).map { chatJsonFor(it, userId) }

    /** Patch 531: everything said in the room that the match still holds, oldest first, for the chat page. */
    fun watchChatAll(userId: Long): Map<String, Any?> = synchronized(lock) {
        mapOf("ok" to true, "chat" to watchChat.map { chatJsonFor(it, userId) })
    }

    /** Patch 531: a line in the room. Only a watcher may say one, and the same pace and length limits the players have apply. */
    fun sayToWatchers(userId: Long, name: String, text: String): ActionResult = synchronized(lock) {
        if (watchers.none { it.userId == userId }) return@synchronized bad("not_watching", "You are not watching this match.")
        val clean = text.trim()
        if (clean.isEmpty()) return@synchronized bad("bad_chat", "There is nothing in that message.")
        if (clean.length > MAX_CHAT_TEXT) return@synchronized bad("bad_chat", "A message can be " + MAX_CHAT_TEXT + " characters at most.")
        val now = System.currentTimeMillis()
        if (now - (watchChatAt[userId] ?: 0L) < CHAT_GAP_MS) return@synchronized bad("too_soon", "Give it a second before the next message.")
        watchChatAt[userId] = now
        addWatchLine(ChatLine(++watchChatSeq, userId, name, clean, 0, false, now))
        good(mapOf("chatId" to watchChatSeq))
    }

    /** Patch 531: a voice message to the room, kept on the same clock and under the same limits as the players' own (patch 520). */
    fun sayVoiceToWatchers(userId: Long, name: String, bytes: ByteArray, type: String, seconds: Int): ActionResult = synchronized(lock) {
        if (watchers.none { it.userId == userId }) return@synchronized bad("not_watching", "You are not watching this match.")
        if (bytes.isEmpty()) return@synchronized bad("no_audio", "There was no recording in that.")
        if (bytes.size > MAX_CHAT_AUDIO) return@synchronized bad("too_big", "That recording is too long. Keep it under half a minute.")
        val now = System.currentTimeMillis()
        if (now - (watchChatAt[userId] ?: 0L) < CHAT_GAP_MS) return@synchronized bad("too_soon", "Give it a second before the next message.")
        watchChatAt[userId] = now
        pruneWatchVoice(now)
        while (watchChat.count { it.audio != null } >= MAX_HELD_VOICE) {
            val oldest = watchChat.firstOrNull { it.audio != null } ?: break
            oldest.audio = null
        }
        val line = ChatLine(++watchChatSeq, userId, name, "", seconds.coerceIn(1, MAX_CHAT_SECONDS), true, now)
        line.audio = bytes
        line.audioType = type
        addWatchLine(line)
        good(mapOf("chatId" to line.id))
    }

    private fun pruneWatchVoice(now: Long) {
        for (line in watchChat) {
            if (line.audio != null && now - line.atMs > CHAT_VOICE_KEEP_MS) line.audio = null
        }
    }

    /** Patch 531: a recording from the room, for as long as its three minutes last. */
    fun takeWatchAudio(userId: Long, id: Long): Pair<ByteArray, String>? = synchronized(lock) {
        if (watchers.none { it.userId == userId }) return@synchronized null
        pruneWatchVoice(System.currentTimeMillis())
        val line = watchChat.firstOrNull { it.id == id } ?: return@synchronized null
        if (line.fromUserId == userId) return@synchronized null
        val bytes = line.audio ?: return@synchronized null
        Pair(bytes, line.audioType)
    }

    /**
     * Patch 237: sleep until the view moves past [since], or until [waitMs] runs out. The caller reads the view itself afterwards and answers either way, so a lost wake-up
     * can only make a phone ask again - it can never leave it waiting for an answer that will not come. The wait is taken in one second slices, so even a signal that never
     * arrives is noticed within a second.
     */
    fun awaitChange(since: Long, waitMs: Long) {
        if (waitMs <= 0L) return
        val deadline = System.currentTimeMillis() + waitMs
        changeLock.lock()
        try {
            while (seq == since) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0L) return
                try {
                    changeSignal.await(minOf(left, 1000L), java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    // A pool thread serves the next request, so the flag is left cleared rather than carried on to it.
                    return
                }
            }
        } finally {
            changeLock.unlock()
        }
    }

    private fun battingSeat(s: MatchState): Seat = if (s.battingTeam.id == seatA.matchTeam.id) seatA else seatB
    private fun bowlingSeat(s: MatchState): Seat = other(battingSeat(s))

    // ------------------------------------------------------------ who acts (patch 538)
    //
    // Every wait in the match belongs to one person now, not to a side. These four questions are asked everywhere a phase used to ask "is this seat the
    // batting seat" or "is this seat a computer", and a side of one person answers them exactly as it did before.

    /** The person who controls the striker, or null when the computer plays him. */
    private fun strikerOwner(s: MatchState): Member? = if (battingSeat(s).bot) null else battingSeat(s).ownerOf(s.currentBatsmen.first.id)

    /** The person who controls the man at the other end. */
    private fun nonStrikerOwner(s: MatchState): Member? = if (battingSeat(s).bot) null else battingSeat(s).ownerOf(s.currentBatsmen.second.id)

    /** The person who controls the bowler. */
    private fun bowlerOwner(s: MatchState): Member? = if (bowlingSeat(s).bot) null else bowlingSeat(s).ownerOf(s.currentBowler.id)

    /** The batting side's captain, who picks the openers and the man in and answers a review. */
    private fun battingCaptain(s: MatchState): Member? = if (battingSeat(s).bot) null else battingSeat(s).actingCaptain()

    /** The bowling side's captain, who picks the bowler, sets the field and answers an appeal. */
    private fun bowlingCaptain(s: MatchState): Member? = if (bowlingSeat(s).bot) null else bowlingSeat(s).actingCaptain()

    /** The person who owes the run page: the striker, or the man at the other end when the computer is batting. */
    private fun runPageOwner(s: MatchState): Member? = strikerOwner(s) ?: nonStrikerOwner(s)

    /**
     * Patch 538: the phones a review waits for. The two captains, because a report that every phone in a side of eleven must finish would let one phone in a
     * pocket hold twenty one people's match for a minute. Every phone still plays the report; the match waits for the people who answer for the sides.
     */
    private fun reviewPhones(): List<Member> =
        listOf(seatA, seatB).filter { !it.bot }.mapNotNull { it.actingCaptain() }.distinctBy { it.userId }

    /** Every person on both sides who is here, for a hold that everybody has to read. */
    private fun everyPerson(): List<Member> =
        listOf(seatA, seatB).filter { !it.bot }.flatMap { it.members }.filter { it.active }

    private fun enter(next: Phase, waitMs: Long) {
        phase = next
        deadlineMs = System.currentTimeMillis() + waitMs
        bump()
    }

    /**
     * Called once after the match is made (patch 201). Nothing is decided yet: the caller calls the coin. A computer never calls today (a person is always in the match),
     * but if it did, the server would call for it at once rather than wait on it.
     */
    fun start() {
        synchronized(lock) {
            // Patch 229: nothing is called until the pitch report has been read, because the report comes before the toss.
            // Patch 354: a computer caller still needs the other seat to flip, and callTheCoin flips at once when that seat is a computer too.
            if (tossCallerSeat.bot && pitchRead()) callTheCoin(randomSide())
        }
    }

    /** Patch 229: both sides have read the pitch report, or a computer has nothing to read. Patch 538: every person on both sides. */
    private fun pitchRead(): Boolean = listOf(seatA, seatB).all { it.bot || it.members.all { m -> pitchReady.contains(m.userId) } }

    /**
     * Patch 229: this player has read the pitch report. The toss gets its own thirty seconds once both have read it, or when the reading time runs out, and a computer calls
     * for itself then.
     */
    fun pitchReportRead(seat: Seat, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        seat.member(by)?.consecutiveTimeouts = 0
        pitchReady.add(by)
        if (pitchRead() && phase == Phase.TOSS && tossCoin == null) {
            enter(Phase.TOSS, TOSS_MS)
            if (tossCallerSeat.bot) callTheCoin(randomSide())
        }
        good()
    }

    private fun begin(bat: Boolean) {
        val winner = tossWinnerSeat ?: tossCallerSeat
        tossBat = bat
        val a = seatA.matchTeam
        val b = seatB.matchTeam
        // Patch 229: the weather rolled when the match was made, the same one the pitch report described.
        val decision = if (bat) TossDecision.BAT else TossDecision.BOWL
        val created = engine {
            MatchStateMachine.createNewMatch(format, stadium.pitchType, a, b, winner.matchTeam.id, decision, stadium.id, weather, userSelects = false)
        }
        // Patch 263: in a practice match the person's seat is the engine's user, because the engine's difficulty is written relative to the user (logic/MatchEngine.kt:
        // "harder difficulty = higher wicket chance, lower run chance, for the user whichever side he is on"). Without this the engine would apply the level to both sides
        // in the same direction, which is not a difficulty at all. A match between two people keeps neither seat as the user, as before, because there is no single setting
        // to apply, and the engine then plays both sides level.
        val humanSeat = if (seatA.bot && !seatB.bot) seatB else if (seatB.bot && !seatA.bot) seatA else null
        val started = created.copy(
            userTeam = humanSeat?.matchTeam ?: created.userTeam.copy(id = OBSERVER_ID),
            // Patch 430: which sides have a person in them. One in a practice match, two in a match between two people, and the engine reads it instead of
            // asking whether a side is the user team - a question an online match between two people can never answer yes to.
            choosingTeamIds = listOf(seatA, seatB).filter { !it.bot }.map { it.matchTeam.id }.toSet(),
            // Patch 496: the opener and bowler questions are never this screen's. An online match asks them itself, through pendingPick, so the flags that
            // make the ordinary match screen prompt are asked for as off here rather than put right afterwards.
            noRain = true
        )
        state = started
        // Patch 234: the side batting first picks its own openers, as an ordinary match asks (ui/match/SelectionScreens.kt OpenerSelectionScreen).
        val firstBat = battingSeat(started)
        // Patch 538: the side's captain picks the openers, whoever controls the batters.
        val firstPicker = battingCaptain(started)
        if (firstPicker != null) pendingPick = PendingPick("openers", firstBat, firstPicker)
        // Patch 230: the national anthems come between the toss and the first ball, as they do in an ordinary match (ui/match/AnthemScreen.kt), for either side that has one.
        // They are held for both players, and the match's own clock does not start until they have played.
        if (engine { Anthems.hasAny(seatA.matchTeam, seatB.matchTeam) }) {
            queueHold(PendingHold(kind = "anthems", title = "The national anthems.", lines = emptyList()))
        }
        settle()
    }

    /** Does everything that needs no person, then stops at the next thing a person must do. */
    private fun settle() {
        // Patch 538: a side that has just lost its last person ends the match, and nothing may be played after that.
        if (phase == Phase.FINISHED) return
        var guard = 0
        while (guard++ < 80) {
            val cur = state ?: return
            // Patch 215: something is waiting to be read (a milestone, the innings break). Nothing else happens until both players have carried on.
            if (holdQueue.isNotEmpty()) {
                // Patch 230: the anthems are held for longer than a pop-up, because they play through.
                // Patch 281: a review's playback is on a short clock of its own. The anthems still play through, and everything else still waits to be read.
                enter(Phase.HOLD, when (holdQueue.firstOrNull()?.kind) {
                    "anthems" -> ANTHEM_MS
                    "review" -> REVIEW_PLAYBACK_MS
                    else -> HOLD_MS
                })
                return
            }
            // Patch 234: the batting side owes a pick (his openers, or the batter in after a wicket). Nothing else happens until he makes it or his time runs out.
            if (pendingPick != null) {
                if (phase != Phase.PICK) enter(Phase.PICK, PICK_MS)
                return
            }
            // Patch 203: a ball is waiting on a person. Nothing else happens until he answers or his time runs out.
            // Patch 340: the run page is one of those waits, and it was the only one missing from this list. It is also the
            // only one where the ball has not been counted yet, so walking past it costs the batter the ball he played: the
            // match moves on to the next delivery, his verdict arrives into a phase that has gone, and the server answers
            // "There is no run to answer." Every other wait was already here.
            if (pendingAppeal != null || pendingReview != null || pendingFielding != null || pendingFieldReview != null ||
                pendingRun != null
            ) return
            // Patch 222: a tie has started a Super Over, and each side names its three batters and one bowler before it can be played. Nothing else happens until both have,
            // which is the moment an ordinary match sits on its nomination pages.
            if (cur.superOverNominating) {
                val asked = listOf(seatA, seatB).filter { !it.bot }
                if (!asked.all { superOverNominations.containsKey(it.userId) }) {
                    enter(Phase.SUPER_OVER, SUPER_OVER_NOMINATE_MS)
                    return
                }
                state = startSuperOver(cur)
                lastBall = ""
                recent.clear()
                continue
            }
            if (cur.matchStatus == MatchStatus.COMPLETED) {
                finishNow(false)
                return
            }
            if (cur.drinksBreak != null) {
                // Patch 228: the drinks break, which an ordinary match stops for and shows until it is dismissed (ui/match/MatchFlowScreens.kt DrinksBreakScreen, and the words
                // come from logic/DrinksBreak.kt itself, so both sides read the ordinary match's own sentences). This used to throw the break away, so online players never saw
                // one. It is held for both sides now, like the innings break, and the state's own drinksBreak is cleared so the same break is not raised twice.
                val drinksNow = cur.drinksBreak
                state = cur.copy(drinksBreak = null)
                if (drinksNow != null) {
                    queueHold(PendingHold(kind = "drinks", title = DrinksBreak.TITLE, lines = DrinksBreak.lines(drinksNow)))
                }
                continue
            }
            if (cur.activeRainDelay != null) {
                state = MatchStateMachine.resumeFromRainDelay(cur)
                continue
            }
            if (cur.pendingDismissal != null) {
                val batSeat = battingSeat(cur)
                // Patch 282: nobody left to come in. The last wicket ends the innings; it is not a pick. This used to ask the batting side for a batter who does not
                // exist, and the phone drew no screen for an empty list, so the match sat on the match screen with a dead Next ball until the pick's own clock ran out
                // ninety seconds later. Cleared here, so the innings-over check below runs at once, the way an ordinary match ends an innings.
                val available = MatchStateMachine.getAvailableBatsmen(cur)
                if (available.isEmpty()) {
                    state = cur.copy(pendingDismissal = null)
                    continue
                }
                // Patch 234: the batting side picks the batter in, as an ordinary match makes him (ui/match/SelectionScreens.kt NewBatsmanScreen). A computer picks for itself.
                // Patch 538: the side's captain picks, whoever controls the batters.
                val picker = battingCaptain(cur)
                if (picker != null) {
                    pendingPick = PendingPick("batsman", batSeat, picker, cur.pendingDismissal)
                    enter(Phase.PICK, PICK_MS)
                    return
                }
                val next = available.firstOrNull()
                state = if (next != null) engine { MatchSimulation.completeWicketReplacement(cur, next, stadium, rng) } else cur.copy(pendingDismissal = null)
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
                    // Patch 234: the side batting next picks its own openers, after the innings break, as an ordinary match asks.
                    val nextBat = battingSeat(next)
                    val nextPicker = battingCaptain(next)
                    if (nextPicker != null) pendingPick = PendingPick("openers", nextBat, nextPicker)
                } else if (engine { SuperOver.isTieAtEnd(cur) }) {
                    // Patch 222: a level match goes on to a Super Over, exactly as an ordinary match does (logic/SuperOver.kt). This pass sets the round up; the next pass
                    // through this loop finds superOverNominating and asks both sides for their team.
                    state = engine { SuperOver.begin(cur) }
                    superOverNominations.clear()
                    lastBall = ""
                    recent.clear()
                } else if (cur.superOverRound > 0) {
                    // Patch 222: a Super Over that has been decided records its winner, the round and its figures, as an ordinary match's finalise does.
                    state = engine { SuperOver.finalise(cur) } ?: cur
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
                    // Patch 231: the engine asks for the next bowler at the end of an over (needsBowlerSelection), so an online over asks then too, exactly when an ordinary
                    // match puts its "Select your next bowler" screen up.
                    // Patch 538: the bowling side's captain chooses, and the delivery itself belongs to whoever controls the bowler.
                    if (bowlingCaptain(cur) != null && (MatchStateMachine.canChangeBowler(cur) || cur.needsBowlerSelection)) {
                        enter(Phase.BOWLER, BOWLER_MS)
                        return
                    }
                    bowlerConfirmedOver = overKey
                }
                if (bowlerOwner(cur) == null) {
                    pendingBowling = engine { MatchSimulation.generateBowlingDecision(cur, rng) }
                    continue
                }
                enter(Phase.DELIVERY, DELIVERY_MS)
                return
            }
            if (pendingShot == null) {
                // Patch 538: the ball is the striker's owner's; when nobody controls the striker the computer plays it.
                if (strikerOwner(cur) == null) {
                    playBall(null)
                    continue
                }
                enter(Phase.SHOT, SHOT_MS)
                return
            }
            return // waiting for the tap (its deadline was set when the timer started)
        }
        // Patch 304: the loop ran out of its guard while the match could still be played and nothing was waiting on a phone. It used to fall out here
        // and leave whatever phase it found, which is how a review ended up behind a phase with nothing pending. Hand the match back at once rather
        // than waiting for the next tick to notice.
        handTheMatchBack()
    }

    private fun playBall(batting: BattingDecision?) {
        val cur = state ?: return
        val bowling = pendingBowling ?: return
        val result = engine {
            MatchSimulation.simulateOneBall(cur, stadium, levelFor(cur), presetBowlingDecision = bowling, presetBattingDecision = batting, difficultyAppliesToBatter = perPlayerDifficulty, rng = rng)
        }
        pendingBowling = null
        pendingShot = null
        // Patch 235: what the bowling side's own delivery was, in an ordinary match's words (ui/match/PitchingScreen.kt ResultStep: the quality, the actual length, the swing,
        // and the no-ball lines). An ordinary match shows that on a page before the ball is bowled; online the ball is gone the moment the delivery is sent, so it is kept here
        // and said to him after the ball, which is the same information in the only place it can be.
        lastDeliveryForBowler = deliveryFeedback(bowling)
        lastDeliveryBy = bowlingSeat(cur).userId
        // Patch 203: the ball is played but NOT applied yet. The fielding side appeals, the umpire answers, and a dismissal that can be reviewed waits for the batting side's
        // review, exactly as in an ordinary match (AppealScreens.kt and DrsScreens.kt). Nothing is committed until those answers are in, so an overturned ball never has to be undone.
        askFieldingChance(cur, result)
    }

    /** Applies a ball that has been decided: the score, the commentary, the last ball's own facts and the phone's view sequence. */
    /**
     * Patch 224: every played ball that has been answered reaches the match through here. When it is worth runs and the batting side takes its own runs, the ordinary run page
     * comes first and the ball is not counted until the verdict is in; otherwise it is counted now, exactly as before.
     */
    private fun finishBall(before: MatchState, result: BallResult) {
        val batSeat = battingSeat(before)
        // Patch 538: the page belongs to whoever controls the striker. When the computer is batting, it belongs to whoever controls the man at the other end,
        // worded as the non-striker's page ("Your partner called. Go or send him back?"), which is exactly the page an ordinary match gives him at that end.
        val striker = strikerOwner(before)
        val partner = if (striker == null) nonStrikerOwner(before) else null
        val runner = striker ?: partner
        val chance = if (runner == null || runner.runningMode != "MANUAL") {
            null
        } else {
            engine { RunDecisions.build(before, result, partnerCall = partner != null) }
        }
        if (chance != null) {
            pendingRun = PendingRun(before, result, batSeat, runner, chance)
            enter(Phase.RUN, RUN_PAGE_MS)
            return
        }
        commitBallNow(before, result)
    }

    private fun commitBallNow(before: MatchState, result: BallResult) {
        state = result.state
        // Patch 225: the ball's line is the ordinary match's own line (logic/BallLines.kt): what it was worth, the quality of the delivery, the shot played, the timing, the
        // early or late note and the length of a six. Until this, an online match had no timing in it at all, because the server could not reach the phone's wording.
        val swingNote = pendingSwingNote
        pendingSwingNote = ""
        val sixMetres = SixDistance.metres(
            result.outcome, result.battingDecision, result.bowlingDecision.speedKmh, stadium, before.currentBatsmen.first.battingRating
        )
        lastBall = BallLines.summary(
            result.outcome, result.battingDecision, swingNote, sixMetres,
            freeHitNext = before.format != MatchFormat.TEST
        )
        // Patch 630: the entries that are not balls, built by the engine's own logic/MomentEntries.kt, so an online match says
        // the same things an ordinary match says and in the same order: the change of bowler above the ball, the over and the
        // milestones below it. The window is twelve, the same twelve the ordinary screen keeps since patch 627.
        val moments = MomentEntries.forBall(before, result.state, result.outcome)
        recent.addAll(moments.before)
        recent.add(lastBall)
        recent.addAll(moments.after)
        while (recent.size > 12) recent.removeAt(0)
        ballsPlayed++
        lastBallInfo = ballInfo(before, result.state, result.outcome)
        // Patch 215: the milestones of this ball (a fifty, a century, three wickets, a hat-trick), worded by the ordinary match's own logic/Milestones.kt and shown as an
        // ordinary match shows them: the pop-up comes first, and the match waits until it has been read.
        for (m in Milestones.detect(before, result.state)) {
            queueHold(PendingHold(kind = "milestone", title = m.title, lines = m.lines))
        }
        bump()
    }


    // ------------------------------------------------------------ appeals and reviews (patch 203)

    // ------------------------------------------------------------ manual fielding (patch 204)

    /**
     * A ball that can be caught, stumped, run out or stopped goes to the fielding player first, when his own setting says he fields for himself. This is the ordinary match's
     * order exactly (MatchScreen.advanceOneBall): the chance is offered before any appeal, and the ball carries on from whatever his hands made of it.
     */
    private fun askFieldingChance(before: MatchState, result: BallResult) {
        val bowlSeat = bowlingSeat(before)
        if (bowlSeat.bot) {
            askAboutBall(before, result)
            return
        }
        // Patch 538: the chance belongs to whoever controls the fielder it came to. Both shapes are built first, because the chance is what names him; a
        // fielder nobody controls is the computer's, exactly as an unclaimed player is played by the computer everywhere else.
        val catch = engine { ManualCatch.build(before, result) }
        val full = if (catch == null) engine { FullFielding.build(before, result) } else null
        if (catch == null && full == null) {
            askAboutBall(before, result)
            return
        }
        val chance = catch ?: full ?: return
        val fielder = bowlSeat.ownerOf(chance.fielderId)
        val mode = fielder?.fieldingMode ?: "AUTOMATIC"
        // Half manual takes catches; a stumping, a run out or a stop is the full manual setting's business, as it is offline.
        val asks = fielder != null && mode != "AUTOMATIC" && (catch != null || mode == "FULL_MANUAL")
        if (!asks) {
            askAboutBall(before, result)
            return
        }
        pendingFielding = PendingFielding(before, result, bowlSeat, fielder, chance)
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
                    MatchSimulation.simulateOneBall(before, stadium, levelFor(before), result.bowlingDecision, result.battingDecision, outcomeOverride = changed, difficultyAppliesToBatter = perPlayerDifficulty)
                }
            }
        }
        askAboutBall(before, ball)
    }

    /** Automatic fielding's own drop (CatchDrops): the same ball, no wicket. */
    private fun autoDropped(before: MatchState, result: BallResult): BallResult {
        val dropped = engine { CatchDrops.autoDrop(before, result) } ?: return result
        return engine {
            MatchSimulation.simulateOneBall(before, stadium, levelFor(before), result.bowlingDecision, result.battingDecision, outcomeOverride = dropped, difficultyAppliesToBatter = perPlayerDifficulty)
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
            val umpireOut = engine { UmpireDecisions.umpireGivesOut(out, rng = rng) }
            // Patch 538: the side's captain answers an appeal, as the side's single person did before teams.
            val asker = bowlingCaptain(before)
            if (asker != null) {
                pendingAppeal = PendingAppeal(before, result, bowlSeat, asker, umpireOut, dismissal, before.currentBowler.name, batterNameOf(before, out), caughtBehind)
                enter(Phase.APPEAL, APPEAL_MS)
                return
            }
            // A computer's side appeals a wicket, and the umpire's answer follows at once.
            afterAppeal(before, result, umpireOut, appealed = true)
            return
        }
        // A ball that hit the pad and was not a wicket: the fielding side may still appeal (not on a wide or a no ball). A computer's side appeals now and then.
        if (out.padHit && !out.isWide && !out.isNoBall) {
            val umpireOut = engine { UmpireDecisions.umpireGivesOut(out, rng = rng) }
            val padAsker = bowlingCaptain(before)
            if (padAsker != null) {
                pendingAppeal = PendingAppeal(before, result, bowlSeat, padAsker, umpireOut, DismissalType.LBW, before.currentBowler.name, batterNameOf(before, out), false)
                enter(Phase.APPEAL, APPEAL_MS)
                return
            }
            if (engine { UmpireDecisions.aiAppealsPadHit(rng = rng) }) {
                afterAppeal(before, result, umpireOut, appealed = true)
                return
            }
        }
        finishBall(before, result)
    }

    /** The appeal is answered, or nobody answered it: the umpire's answer is applied, and an out answer may still be reviewed by the batting side. */
    private fun afterAppeal(before: MatchState, result: BallResult, umpireOut: Boolean, appealed: Boolean) {
        pendingAppeal = null
        appealEndedAtMs = System.currentTimeMillis()
        val gameSaysOut = result.outcome.isWicket
        if (!appealed) {
            if (gameSaysOut) {
                // No appeal: not out, and play goes on with the same ball, without the wicket.
                val notOut = engine { MatchSimulation.overturnDismissal(before, result, stadium, levelFor(before), "Not out. There was no appeal, so play goes on.") }
                finishBall(before, notOut)
            } else {
                finishBall(before, result)
            }
            return
        }
        if (!umpireOut) {
            // The umpire turned the appeal down: not out.
            val notOut = if (gameSaysOut) {
                engine { MatchSimulation.overturnDismissal(before, result, stadium, levelFor(before), "Not out. The umpire turned down the appeal.") }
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
            engine { MatchSimulation.forceLbw(before, result, stadium, levelFor(before), batter) }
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
            finishBall(before, notOut)
            return
        }
        val kind = engine { UmpireDecisions.reviewKindOf(result.outcome) } ?: UmpireDecisions.ReviewKind.LBW
        val tier = result.outcome.bowlingQualityTier
        val verdict = engine { UmpireDecisions.fieldingReviewVerdict(kind, truthOut, tier, rng = rng) }
        val asker = bowlingCaptain(before)
        if (asker == null) {
            // A computer's side weighs it with the engine's own rule (UmpireDecisions.aiFieldingReviewChance).
            val striker = before.currentBatsmen.first
            val runs = before.currentInningsData.batsmanStats.firstOrNull { it.playerId == striker.id }?.runs ?: 0
            val chance = engine { UmpireDecisions.aiFieldingReviewChance(truthOut, runs, striker.battingRating, before, left) }
            val wants = chance > rng.nextDouble()
            // Patch 290: the same for a fielding review the computer takes: through the review phase, answered already, played on both phones.
            if (!wants) {
                applyFieldReview(before, result, notOut, false, verdict)
                return
            }
            pendingFieldReview = PendingFieldReview(before, result, notOut, bowlSeat, asker, kind, verdict, left, truthOut, tier, answered = true)
            // Patch 355: the person still watches it, so his phone says when it has played it out.
            enter(Phase.FIELD_REVIEW, FIELD_REVIEW_BACKSTOP_MS)
            return
        }
        pendingFieldReview = PendingFieldReview(before, result, notOut, bowlSeat, asker, kind, verdict, left, truthOut, tier)
        enter(Phase.FIELD_REVIEW, REVIEW_MS)
    }

    // Patch 290: the fielding review's verdict no longer needs words from the server. Both phones show the ordinary fielding review screen, which says the verdict
    // itself in its own words, and the phase now lasts long enough for it to finish.
    /** The field review is answered, or nobody answered it: the third umpire's answer decides, and a lost review is counted. */
    private fun applyFieldReview(before: MatchState, result: BallResult, notOut: BallResult, requested: Boolean, verdict: DrsVerdict) {
        pendingFieldReview = null
        // Patch 355: when it ended, so a phone finishing a moment later is not told there was nothing to answer.
        fieldReviewEndedAtMs = System.currentTimeMillis()
        if (!requested) {
            finishBall(before, notOut)
            return
        }
        when (verdict) {
            // Overturned: the wicket the game had decided stands after all.
            DrsVerdict.OVERTURNED -> finishBall(before, result)
            DrsVerdict.UMPIRES_CALL -> finishBall(before, notOut)
            // Not out stands, and the review is lost.
            DrsVerdict.STANDS -> finishBall(before, notOut.copy(state = notOut.state.copy(drsFieldingReviewsUsed = notOut.state.drsFieldingReviewsUsed + 1)))
        }
        // Patch 304: same as the review above, for the fielding review: the phase is handed on by the answer that ends it.
        if (phase == Phase.FIELD_REVIEW && pendingFieldReview == null) handTheMatchBack()
    }

    /** A dismissal that can be reviewed is held back: the batting side is asked, and the third umpire's answer decides what the ball was. */
    private fun askReview(before: MatchState, result: BallResult) {
        val dismissal = result.outcome.dismissalType
        val caughtBehind = engine { UmpireDecisions.isCaughtBehind(result.outcome) }
        if (!result.outcome.isWicket || dismissal == null || !(engine { DrsSystem.isReviewable(dismissal) } || caughtBehind)) {
            finishBall(before, result)
            return
        }
        val reviewsLeft = engine { DrsSystem.reviewsRemaining(before) }
        if (reviewsLeft <= 0) {
            finishBall(before, result)
            return
        }
        val drsCase = drsCaseFor(before, result, dismissal)
        val report = engine { DrsSystem.resolve(drsCase, rng = rng) }
        val nextBatsmanNeeded = !engine { MatchSimulation.isInningsOver(result.state) }
        val batSeat = battingSeat(before)
        val asker = battingCaptain(before)
        if (asker == null) {
            // The computer's own rule decides, the way a team-mate's review is decided in career mode (UmpireDecisions.aiBatterWantsReview).
            val wants = engine { UmpireDecisions.aiBatterWantsReview(drsCase, reviewsLeft, rng = rng) }
            // Patch 290: a review the computer takes is still a review, and an ordinary match plays it out where he can watch it. So it runs through the same review
            // phase as one he takes, already answered, and both phones play the report out. A review the computer turns down is no review at all.
            if (!wants) {
                afterReview(before, result, drsCase, report, false)
                return
            }
            pendingReview = PendingReview(before, result, batSeat, asker, drsCase, reviewsLeft, nextBatsmanNeeded, report, answered = true)
            // Patch 352: the person still watches the computer's review, so the same rule holds: his phone says when it has played it.
            enter(Phase.REVIEW, REVIEW_PLAY_BACKSTOP_MS)
            return
        }
        pendingReview = PendingReview(before, result, batSeat, asker, drsCase, reviewsLeft, nextBatsmanNeeded, report)
        enter(Phase.REVIEW, REVIEW_MS)
    }

    /** Patch 290: how long both phones need to play a report out: its own timeline, plus a moment for the verdict to land. */
    private fun playbackMs(report: DrsReport): Long =
        ((report.steps.maxOfOrNull { it.atMs } ?: 0L) + 1_500L).coerceIn(REVIEW_PLAYBACK_MS, REVIEW_PLAYBACK_MAX_MS)

    /**
     * Patch 418: a review's answer as both phones read it. "waiting" while the side that is deciding still has its window open, then "yes" or "no".
     * The watching phone needs the first of those as much as the other two: without it, a phone with no answer to give cannot tell "nobody has
     * decided yet" from "the server does not say", and the two it used to guess between were wrong half the time.
     */
    private fun answerState(answered: Boolean?): String = when (answered) {
        null -> "waiting"
        true -> "yes"
        false -> "no"
    }

    /** The review is answered, or nobody answered it: the third umpire's report decides, and a lost review is counted. */
    private fun afterReview(before: MatchState, result: BallResult, drsCase: DrsCase, report: DrsReport, requested: Boolean) {
        pendingReview = null
        // Patch 352: when the review ended, so a phone that finishes a moment later is not told there was nothing to answer.
        reviewEndedAtMs = System.currentTimeMillis()
        if (!requested) {
            finishBall(before, result)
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
                val notOut = engine { MatchSimulation.overturnDismissal(before, result, stadium, levelFor(before), commentary, noBall = report.noBall) }
                finishBall(before, notOut)
            }
            // Umpire's call: the wicket stands, and the review is kept.
            DrsVerdict.UMPIRES_CALL -> finishBall(before, result)
            // Out stands outright, and the review is lost.
            DrsVerdict.STANDS -> finishBall(before, result.copy(state = result.state.copy(drsReviewsUsed = result.state.drsReviewsUsed + 1)))
        }
        // Patch 304: the review is over, so REVIEW is no longer the phase this match is in. Leaving it there and relying on the caller's settle() to
        // overwrite it is what put a finished ball behind a phase with nothing pending. The resolution hands the match on itself, and if finishBall
        // has already moved to another phase (a person's run page) the check sees that and does nothing.
        if (phase == Phase.REVIEW && pendingReview == null) handTheMatchBack()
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
        // Patch 282: the shot and the bowler's style, so the phone picks its commentary line from the
        // same facts as an ordinary match instead of from the category alone.
        outcome.shot?.let { info["shot"] = it.name }
        info["bowlerSpin"] = outcome.bowlerSpin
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
    fun callCoin(seat: Seat, call: CoinSide, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (phase != Phase.TOSS) return@synchronized bad("not_now", "The toss is already decided.")
        if (tossCoin != null) return@synchronized bad("not_now", "The coin has already been called.")
        if (seat !== tossCallerSeat) return@synchronized bad("not_your_turn", "The other captain is calling the coin.")
        // Patch 538: the toss is the captain's, as it is for a side of one person.
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain calls the coin.")
        me.consecutiveTimeouts = 0
        // Patch 354: the call is recorded, and the coin is not flipped yet. An ordinary match has two people at the toss: one captain calls heads or
        // tails and the other flips the coin. The flip is the other seat's action now (flipCoin), and the call decides who won once it lands.
        callTheCoin(call)
        good()
    }

    /**
     * Patch 354: the other captain flips the coin. The call is in, the coin has not landed, and this is the seat that did not call. When the other seat is a
     * computer it flips at once, which is exactly what an ordinary match's computer captain does, so a match against the computer reads as it always did.
     */
    fun flipCoin(seat: Seat, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (phase != Phase.TOSS) return@synchronized bad("not_now", "The toss is already decided.")
        val call = tossCall ?: return@synchronized bad("not_now", "The coin has not been called yet.")
        if (tossCoin != null) return@synchronized bad("not_now", "The coin has already been flipped.")
        if (seat === tossCallerSeat) return@synchronized bad("not_your_turn", "The other captain flips the coin.")
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain flips the coin.")
        me.consecutiveTimeouts = 0
        flip(call)
        good()
    }

    private fun randomSide(): CoinSide = if (rng.nextBoolean()) CoinSide.HEADS else CoinSide.TAILS

    /**
     * Patch 354: the call is made. The other captain flips it, or a computer flips it at once, and the toss clock is re-armed for the flip so a flipper who
     * walks away cannot hang the match.
     */
    private fun callTheCoin(call: CoinSide) {
        if (tossCall != null || tossCoin != null) return
        tossCall = call
        enter(Phase.TOSS, TOSS_MS)
        if (other(tossCallerSeat).bot) flip(call)
    }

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

    fun chooseToss(seat: Seat, bat: Boolean, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (phase != Phase.TOSS) return@synchronized bad("not_now", "The toss is already decided.")
        val winner = tossWinnerSeat ?: return@synchronized bad("not_now", "The coin has not been called yet.")
        if (seat !== winner) return@synchronized bad("not_your_turn", "Only the player who won the toss chooses.")
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain chooses.")
        me.consecutiveTimeouts = 0
        begin(bat)
        good()
    }

    /** Patch 234: the batting side's own openers, picked the way an ordinary match makes him pick them (ui/match/SelectionScreens.kt OpenerSelectionScreen). */
    fun pickOpeners(seat: Seat, strikerId: String?, nonStrikerId: String?, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val cur = state
        val pick = pendingPick
        if (phase != Phase.PICK || cur == null || pick == null || pick.kind != "openers") {
            return@synchronized bad("not_now", "It is not time to choose the openers.")
        }
        if (pick.seat !== seat) return@synchronized bad("not_your_turn", "You are not the batting side.")
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (pick.member?.userId != by) return@synchronized bad("not_your_turn", "Your captain picks the openers.")
        val team = cur.battingTeam.players
        val striker = team.firstOrNull { it.id == strikerId } ?: return@synchronized bad("bad_batsman", "That batter is not in this team.")
        val nonStriker = team.firstOrNull { it.id == nonStrikerId && it.id != striker.id }
            ?: return@synchronized bad("bad_batsman", "Choose two different batters.")
        state = engine { MatchStateMachine.setOpeners(cur, striker, nonStriker) }
        pendingPick = null
        me.consecutiveTimeouts = 0
        settle()
        good()
    }

    /** Patch 234: the batter coming in after a wicket, chosen from the same list an ordinary match offers. */
    fun pickBatsman(seat: Seat, batsmanId: String?, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val cur = state
        val pick = pendingPick
        if (phase != Phase.PICK || cur == null || pick == null || pick.kind != "batsman") {
            return@synchronized bad("not_now", "It is not time to choose the next batter.")
        }
        if (pick.seat !== seat) return@synchronized bad("not_your_turn", "You are not the batting side.")
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (pick.member?.userId != by) return@synchronized bad("not_your_turn", "Your captain picks the batter in.")
        val chosen = MatchStateMachine.getAvailableBatsmen(cur).firstOrNull { it.id == batsmanId }
            ?: return@synchronized bad("bad_batsman", "That batter cannot come in now.")
        state = engine { MatchSimulation.completeWicketReplacement(cur, chosen, stadium, rng) }
        pendingPick = null
        me.consecutiveTimeouts = 0
        settle()
        good()
    }

    fun chooseBowler(seat: Seat, bowlerId: String?, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val cur = state
        if (cur == null) return@synchronized bad("not_now", "It is not time to choose a bowler.")
        if (seat !== bowlingSeat(cur)) return@synchronized bad("not_your_turn", "You are not the bowling side.")
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain chooses the bowler.")
        // Patch 232: an ordinary match lets the bowling side change the bowler again until the over's first ball (MatchStateMachine.canChangeBowler), so this does too.
        val changing = phase == Phase.DELIVERY && engine { MatchStateMachine.canChangeBowler(cur) }
        if (phase != Phase.BOWLER && !changing) return@synchronized bad("not_now", "It is not time to choose a bowler.")
        var updated = cur
        if (!bowlerId.isNullOrBlank() && bowlerId != cur.currentBowler.id) {
            // Patch 231: checked against the same list the screen offers, which is the ordinary match's own list.
            val chosen = engine { MatchSimulation.bowlerChoices(cur) }.firstOrNull { it.id == bowlerId }
                ?: return@synchronized bad("bad_bowler", "That bowler cannot bowl this over.")
            updated = engine { MatchStateMachine.changeBowlerBeforeFirstBall(cur, chosen) }
        }
        state = updated
        bowlerConfirmedOver = updated.currentInnings * 1000 + updated.score.overs
        me.consecutiveTimeouts = 0
        settle()
        good()
    }

    private inline fun <reified E : Enum<E>> enumOf(name: String?): E? =
        if (name == null) null else enumValues<E>().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** Turns the bowler's raw choices into the delivery, with the same functions the app uses. The random parts (a misjudged length, an overstep) are rolled here, by the server. */
    private fun resolveBowling(seat: Seat, me: Member, bowler: Player, b: MatchBody): ResolvedBowlingDecision? {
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
        val quality = BowlingSystem.computeBowlingQuality(fraction, maxFraction, speed, range, bowler.bowlingRating, me.difficulty, rng = rng)
        val target = BowlingSystem.classifyLength(fraction)
        val resolved = BowlingSystem.resolveActualLength(target, quality.tier, rng = rng)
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
            calledNoBall = resolved.forcedNoBall || BowlingSystem.rollOverstep(quality.tier, me.difficulty, rng = rng)
        )
    }

    fun bowl(seat: Seat, b: MatchBody, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val cur = state
        if (phase != Phase.DELIVERY || cur == null) return@synchronized bad("not_now", "It is not time to bowl.")
        if (seat !== bowlingSeat(cur)) return@synchronized bad("not_your_turn", "You are not bowling.")
        // Patch 538: the over belongs to whoever controls the bowler.
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (!me.ownsPlayer(cur.currentBowler.id)) return@synchronized bad("not_your_turn", "You do not control the bowler.")
        val decision = resolveBowling(seat, me, cur.currentBowler, b)
            ?: return@synchronized bad("bad_delivery", "That delivery is not allowed. Check the angle, line, variation, speed and length.")
        pendingBowling = decision
        me.consecutiveTimeouts = 0
        me.bowls++
        if (decision.qualityTier == BowlingQualityTier.PERFECT) me.perfectBowls++
        settle()
        good()
    }

    fun shot(seat: Seat, b: MatchBody, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val cur = state
        val bowling = pendingBowling
        if (phase != Phase.SHOT || cur == null || bowling == null) return@synchronized bad("not_now", "It is not time to choose a shot.")
        if (seat !== battingSeat(cur)) return@synchronized bad("not_your_turn", "You are not batting.")
        // Patch 538: the ball belongs to whoever controls the striker.
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (!me.ownsPlayer(cur.currentBatsmen.first.id)) return@synchronized bad("not_your_turn", "You do not control the striker.")
        val footwork = enumOf<FootworkType>(b.footwork) ?: return@synchronized bad("bad_shot", "Choose front foot or back foot.")
        val chosenShot = enumOf<NamedShot>(b.shot) ?: return@synchronized bad("bad_shot", "That shot is not known.")
        var intent: IntentDirection? = null
        if (!b.intent.isNullOrBlank()) {
            intent = enumOf<IntentDirection>(b.intent) ?: return@synchronized bad("bad_shot", "That direction is not known.")
        }
        me.consecutiveTimeouts = 0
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
        bump()
        good(mapOf("leadInMs" to leadInMs, "intervalMs" to intervalMs, "pulses" to PULSES))
    }

    fun tap(seat: Seat, signedErrorMs: Double?, missed: Boolean, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val cur = state
        val chosen = pendingShot
        if (phase != Phase.TAP || cur == null || chosen == null) return@synchronized bad("not_now", "There is no swing to time right now.")
        if (seat !== battingSeat(cur)) return@synchronized bad("not_your_turn", "You are not batting.")
        val me = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (!me.ownsPlayer(cur.currentBatsmen.first.id)) return@synchronized bad("not_your_turn", "You do not control the striker.")
        me.consecutiveTimeouts = 0
        finishTap(seat, me, chosen, signedErrorMs, missed)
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
    private fun finishTap(seat: Seat, who: Member?, chosen: PendingShot, signedErrorMs: Double?, missed: Boolean) {
        // Patch 538: the timing record is this person's, so the honesty check judges the hand that made the taps and not the whole side.
        val me = who ?: seat.captain
        val expected = leadInMs + (PULSES - 1) * intervalMs
        val elapsed = (System.currentTimeMillis() - timerSentAtMs).toDouble()
        val actual: Double
        if (missed || signedErrorMs == null) {
            actual = expected + intervalMs * 2
        } else {
            val claimed = expected + signedErrorMs
            val network = elapsed - claimed
            if (claimed < 0.0 || Math.abs(network) > TAP_TOLERANCE_MS) {
                me.implausibleTaps++
                actual = elapsed.coerceAtLeast(0.0)
            } else {
                actual = claimed
                me.timingSamples++
                me.timingSum += network
                me.timingAbsSum += Math.abs(network)
                me.timingSumSq += network * network
            }
        }
        val timing = BattingSystem.computeTimingTier(actual, expected, intervalMs)
        me.taps++
        if (timing.tier == BowlingQualityTier.PERFECT) me.perfectTaps++
        // Patch 225: the ordinary match's early or late note for his own swing ("You swung early."), from the same timing the ball is played with (ui/match/BattingScreen.kt).
        pendingSwingNote = when {
            chosen.shot == NamedShot.LEAVE -> ""
            timing.tier == BowlingQualityTier.PERFECT -> ""
            actual - expected < 0 -> "You swung early."
            else -> "You swung late."
        }
        playBall(BattingDecision(chosen.footwork, chosen.shot, chosen.intent, timing.tier, timing.deltaFraction))
    }

    // ------------------------------------------------------------ deadlines, leaving, the end

    /**
     * Patch 538: a turn missed. The clock is charged to the person it was waiting on, and three in a row hands HIS players to the computer rather than losing
     * the match for everybody else on his side. That is the whole difference teams make to the timeout rule, and it is the difference between one bad connection
     * costing one man his players and costing ten other people their match.
     */
    private fun penalize(seat: Seat, who: Member?) {
        if (seat.bot || who == null) return
        who.consecutiveTimeouts++
        if (who.consecutiveTimeouts >= FORFEIT_AFTER_TIMEOUTS) handOver(seat, who, "missed three turns in a row")
    }

    /** Patch 538: this person's players are the computer's from now on, and any question he was holding moves to whoever answers for the side. */
    private fun handOver(seat: Seat, who: Member, why: String) {
        if (who.away) return
        who.away = true
        addChat(ChatLine(++chatSeq, 0L, "", who.username + " " + why + ", so the computer plays his players.", 0, false, System.currentTimeMillis(), true))
        val next = seat.actingCaptain()
        pendingAppeal?.let { if (it.member?.userId == who.userId && next != null) it.member = next }
        pendingReview?.let { if (it.member?.userId == who.userId && next != null) it.member = next }
        pendingFieldReview?.let { if (it.member?.userId == who.userId && next != null) it.member = next }
        pendingFielding?.let { if (it.member?.userId == who.userId && next != null) it.member = next }
        pendingRun?.let { if (it.member?.userId == who.userId && next != null) it.member = next }
        pendingPick?.let { if (it.member?.userId == who.userId && next != null) it.member = next }
        // The side is only lost when nobody on it is left. A side of one person is lost exactly as it was before teams, and with the words it always used.
        if (seat.members.none { it.active }) {
            forfeitLocked(seat, if (seat.members.size == 1) "was away for too long" else "has nobody left")
            return
        }
        settle()
    }

    /** Called about once a second: acts for a player who has run out of time. */
    fun tick(now: Long) {
        synchronized(lock) {
            if (phase == Phase.FINISHED || now < deadlineMs) return@synchronized
            // Patch 304: a phase whose pending item has already been cleared is not waiting for anybody, and the switch below does nothing for it.
            // That is how a finished ball ended up behind a phase that refuses every action. Hand it back before anything else reads the phase.
            if (phaseIsHoldingNothing()) {
                handTheMatchBack()
                return@synchronized
            }
            val cur = state
            when (phase) {
                // Patch 539: a lobby nobody started runs out of time and the match starts anyway, so a captain who walked away cannot hold the other side.
                Phase.LOBBY -> beginFromLobby()
                // Patch 215: nobody carried on in time, so the match carries on by itself rather than leaving both players stuck.
                Phase.HOLD -> endHold()
                // Patch 234: the batting side let the clock run out, so the side is made up the way the engine would have made it up by itself.
                Phase.PICK -> {
                    val pick = pendingPick
                    pendingPick = null
                    if (cur != null && pick != null && pick.kind == "batsman") {
                        val next = MatchStateMachine.getAvailableBatsmen(cur).firstOrNull()
                        state = if (next != null) engine { MatchSimulation.completeWicketReplacement(cur, next, stadium, rng) } else cur.copy(pendingDismissal = null)
                    }
                    settle()
                }
                Phase.TOSS -> {
                    // Patch 229: the reading time for the pitch report ran out. Give the toss its own clock instead of calling for the player who is still reading, and let a
                    // computer call for itself.
                    if (!pitchRead()) {
                        listOf(seatA, seatB).forEach { pitchReady.add(it.userId) }
                        enter(Phase.TOSS, TOSS_MS)
                        if (tossCallerSeat.bot) flip(randomSide())
                        return@synchronized
                    }
                    // The caller let the clock run out: the server calls for him so the match can start. Once the coin is down, a winner who waits is batting first.
                    if (tossCoin == null) flip(randomSide()) else begin(true)
                }
                Phase.BOWLER -> {
                    if (cur != null) bowlerConfirmedOver = cur.currentInnings * 1000 + cur.score.overs
                    settle()
                }
                Phase.DELIVERY -> {
                    if (cur != null) {
                        penalize(bowlingSeat(cur), bowlerOwner(cur))
                        if (phase != Phase.FINISHED) {
                            pendingBowling = engine { MatchSimulation.generateBowlingDecision(cur, rng) }
                            settle()
                        }
                    }
                }
                Phase.SHOT -> {
                    if (cur != null) {
                        penalize(battingSeat(cur), strikerOwner(cur))
                        if (phase != Phase.FINISHED) {
                            playBall(null)
                            settle()
                        }
                    }
                }
                Phase.TAP -> {
                    val chosen = pendingShot
                    if (cur != null && chosen != null) {
                        penalize(battingSeat(cur), strikerOwner(cur))
                        if (phase != Phase.FINISHED) {
                            finishTap(battingSeat(cur), strikerOwner(cur), chosen, null, true)
                            settle()
                        }
                    }
                }
                Phase.FIELDING -> {
                    val q = pendingFielding
                    if (q != null) {
                        penalize(q.seat, q.member)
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
                        // Patch 290: the same as the batting side's review: an answer that has been playing out, or nobody's answer at all.
                        val answered = q.answered
                        if (answered == null) penalize(q.seat, q.member)
                        if (phase != Phase.FINISHED) {
                            applyFieldReview(q.before, q.result, q.notOut, requested = answered == true, verdict = q.verdict)
                            settle()
                        }
                    }
                }
                Phase.APPEAL -> {
                    val q = pendingAppeal
                    if (q != null) {
                        // Patch 494: an answer that has been given has been played out (or its phone has gone, and the clock is the backstop); an appeal nobody
                        // answered is no appeal.
                        val answered = q.answered
                        if (answered == null) penalize(q.seat, q.member)
                        if (phase != Phase.FINISHED) {
                            afterAppeal(q.before, q.result, q.umpireOut, appealed = answered == true)
                            settle()
                        }
                    }
                }
                Phase.REVIEW -> {
                    val q = pendingReview
                    if (q != null) {
                        // Patch 290: the clock is up. Either the answer was given and has been playing out on both phones, or nobody answered and there is no review.
                        val answered = q.answered
                        if (answered == null) penalize(q.seat, q.member)
                        if (phase != Phase.FINISHED) {
                            afterReview(q.before, q.result, q.drsCase, q.report, requested = answered == true)
                            settle()
                        }
                    }
                }
                // Patch 224: nobody answered the run page in time. An ordinary match counts that as no run, so this does too, and the ball is counted as it was played.
                // Patch 493: and the runs he had already completed on the page stand, because an ordinary match keeps them too: only the decision he did not answer is
                // a no. A page that had already said its last line but was never said to have been played is counted with the verdict the throw gave it.
                Phase.RUN -> {
                    val q = pendingRun
                    if (q != null) {
                        val verdict = q.verdict
                        applyRunAnswer(q, verdict ?: RunVerdict(q.runs, false, q.overthrows))
                        settle()
                    }
                }
                // Patch 222: a side that did not name its team in time gets its captain's choice, the same rule the computer's side uses, and the round goes on.
                Phase.SUPER_OVER -> {
                    val s = state
                    if (s != null) {
                        val waiting = listOf(seatA, seatB).firstOrNull { !it.bot && !superOverNominations.containsKey(it.userId) }
                        if (waiting != null) {
                            penalize(waiting, waiting.actingCaptain())
                            if (phase != Phase.FINISHED) {
                                superOverNominations[waiting.userId] = engine { SuperOver.aiNomination(waiting.matchTeam, s.superOverUsedIds) }
                                settle()
                            }
                        } else {
                            settle()
                        }
                    }
                }
                Phase.FINISHED -> {}
            }
        }
    }

    /** The fielding side's answer to an appeal (patch 203): whether it appeals at all. */
    fun appeal(seat: Seat, appealed: Boolean, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingAppeal
        if (phase != Phase.APPEAL || q == null) return@synchronized bad("not_now", "There is no appeal to answer.")
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side answers this appeal.")
        if (q.member?.userId != by) return@synchronized bad("not_your_turn", "Your captain answers the appeal.")
        // Patch 494: an answer already given is not an error: the phone may say so again while it plays the umpire's line out.
        if (q.answered != null) return@synchronized good()
        seat.member(by)?.consecutiveTimeouts = 0
        q.answered = appealed
        if (!appealed) {
            // No appeal: the umpire has nothing to say that the phone has not already said, so the ball is applied now, exactly as before.
            afterAppeal(q.before, q.result, q.umpireOut, appealed = false)
            settle()
            return@synchronized good()
        }
        // Patch 494: the umpire's answer goes out with this answer, and the phase stays up until the phone says it has played the line out (appealPlayed),
        // because the line belongs to the phone's voice. The clock below is the backstop for a phone that never says anything.
        deadlineMs = System.currentTimeMillis() + APPEAL_PLAY_BACKSTOP_MS
        bump()
        good()
    }

    /**
     * Patch 494: the phone saying it has played the umpire's answer out, which is when the appeal is applied. The same rule the reviews follow (patch 352):
     * the length of the line belongs to the phone, and the clock is only what happens when one never says anything.
     */
    fun appealPlayed(seat: Seat, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingAppeal
        if (phase != Phase.APPEAL || q == null) {
            val justEnded = System.currentTimeMillis() - appealEndedAtMs < REVIEW_REPORT_GRACE_MS
            return@synchronized if (justEnded) good() else bad("not_now", "There is no appeal to answer.")
        }
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side answers this appeal.")
        if (q.answered != true) return@synchronized good()
        afterAppeal(q.before, q.result, q.umpireOut, appealed = true)
        settle()
        good()
    }

    /** This player's fielding setting (patch 204), the same three an ordinary match has. Either side may set its own. */
    fun setFielding(seat: Seat, mode: String?, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val m = (mode ?: "").trim().uppercase()
        if (m != "AUTOMATIC" && m != "HALF_MANUAL" && m != "FULL_MANUAL") {
            return@synchronized bad("bad_mode", "That fielding setting is not one of the three.")
        }
        // Patch 538: each person fields the chances that come to his own players, so the setting is his.
        (seat.member(by) ?: seat.captain).fieldingMode = m
        good(mapOf("fieldingMode" to m))
    }

    /** The fielding side's answer to a chance (patch 204): his hands, or the computer's. */
    fun fieldingAnswer(seat: Seat, outcome: CatchOutcome, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingFielding
        if (phase != Phase.FIELDING || q == null) return@synchronized bad("not_now", "There is no fielding chance to answer.")
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side is fielding.")
        if (q.member?.userId != by) return@synchronized bad("not_your_turn", "That chance is not yours to take.")
        seat.member(by)?.consecutiveTimeouts = 0
        applyFieldingAnswer(q.before, q.result, q.chance, outcome)
        settle()
        good()
    }

    /** The fielding side's answer to a review of a not out (patch 205). */
    fun fieldReview(seat: Seat, requested: Boolean, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingFieldReview
        // Patch 356: "no review of a not out to answer" does not parse. The fielding side's review is a not-out review; say so.
        if (phase != Phase.FIELD_REVIEW || q == null) {
            // Patch 534: the same grace as the batting side's review above, for the same reason.
            val justEnded = System.currentTimeMillis() - fieldReviewEndedAtMs < REVIEW_REPORT_GRACE_MS
            return@synchronized if (justEnded) good() else bad("not_now", "There is no not-out review to answer.")
        }
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side is reviewing.")
        if (q.member?.userId != by) return@synchronized bad("not_your_turn", "Your captain answers the review.")
        // Patch 290: an answer already given is not an error, and the answer is recorded rather than applied, so the fielding review plays out on both phones the
        // same way the batting side's does.
        if (q.answered != null) return@synchronized good()
        seat.member(by)?.consecutiveTimeouts = 0
        q.answered = requested
        // Patch 534: a fielding review the fielding side turns down has nothing to play either, so it ends on the answer instead of waiting for a report that says
        // a screen with nothing on it has finished. Same cause and same fix as the batting side's review.
        if (!requested) {
            applyFieldReview(q.before, q.result, q.notOut, requested = false, verdict = q.verdict)
            settle()
            return@synchronized good()
        }
        // Patch 355: a backstop now, not the thing that ends it. The phone says when it has played the report (fieldReviewPlayed).
        deadlineMs = System.currentTimeMillis() + FIELD_REVIEW_BACKSTOP_MS
        bump()
        good()
    }

    /** The batting side's answer to a review (patch 203): whether it asks for the third umpire at all. */
    fun review(seat: Seat, requested: Boolean, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingReview
        if (phase != Phase.REVIEW || q == null) {
            // Patch 534: an answer that lands a moment after the review ended is not a fault, and it is not the player's either: the phone that turns a review down
            // says so and says it has finished in the same breath, and the two can arrive in either order. Same grace a late report already gets.
            val justEnded = System.currentTimeMillis() - reviewEndedAtMs < REVIEW_REPORT_GRACE_MS
            return@synchronized if (justEnded) good() else bad("not_now", "There is no review to answer.")
        }
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side is reviewing.")
        if (q.member?.userId != by) return@synchronized bad("not_your_turn", "Your captain answers the review.")
        // Patch 290: an answer already given is not an error. The review is still playing out on both phones and the phone may say so again.
        if (q.answered != null) return@synchronized good()
        seat.member(by)?.consecutiveTimeouts = 0
        // Patch 290: the answer is recorded, not applied. The review phase stays up for the report's own length, so both phones play the third umpire's answer to its
        // end, and the ball is applied when that time is up (tick). The hold is gone: it was the wrong container for this, because it took the match's turn away and
        // its words were spoken over the ball's own line.
        q.answered = requested
        // Patch 534: a review nobody asked for has nothing to play on either phone, so it ends here, on the answer itself. It used to wait for the declining phone to
        // say it had played the report out (reviewPlayed), and that report was about nothing: the phone that turned the review down has finished the moment it answers,
        // so the only thing the wait could ever produce was the sixty-second backstop - a minute in which neither side can do anything at all. That is the stall he
        // reported after a wicket, going straight on to the next batsman. A review that WAS asked for still waits for the phones: that is patch 352's rule, and the
        // reason it exists.
        if (!requested) {
            afterReview(q.before, q.result, q.drsCase, q.report, requested = false)
            settle()
            return@synchronized good()
        }
        // Patch 307: an answer now arrives the moment the person answers, so what is left to play is the ordinary match's own ten seconds of checks
        // plus a moment for the verdict. It used to be the report's own length clamped to six seconds, which is shorter than the checks the phone then
        // plays, so the phase ended while the phone was still in the middle of them.
        // Patch 352: and it is a backstop now rather than the thing that ends the review. The phones say when they have played it (reviewPlayed) and the
        // match moves on then; this clock is what happens if one of them never says anything. Sixteen seconds was shorter than the report the phone plays.
        deadlineMs = System.currentTimeMillis() + REVIEW_PLAY_BACKSTOP_MS
        bump()
        good()
    }

    /**
     * Patch 355: a phone saying it has played the fielding side's review out. The same rule as the batting side's, for the same reason: the length of the
     * report belongs to the phone, and a clock guessed at it and cut the screen off while the third umpire was still speaking.
     */
    fun fieldReviewPlayed(seat: Seat, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingFieldReview
        if (phase != Phase.FIELD_REVIEW || q == null) {
            val justEnded = System.currentTimeMillis() - fieldReviewEndedAtMs < REVIEW_REPORT_GRACE_MS
            return@synchronized if (justEnded) good() else bad("not_now", "There is no not-out review to answer.")
        }
        q.played.add(by)
        // Patch 538: the phones the match waits for are the two captains', not every phone on a side of eleven.
        val people = reviewPhones()
        val done = when (q.answered) {
            false -> q.member?.userId in q.played
            true -> people.all { it.userId in q.played }
            null -> false
        }
        if (done) {
            applyFieldReview(q.before, q.result, q.notOut, requested = q.answered == true, verdict = q.verdict)
            settle()
        }
        good()
    }

    /**
     * Patch 352: a phone saying it has played the review out. The review is the one wait in the match whose length belongs to the phone: the third umpire's
     * voice, the sounds between his lines, and then the verdict. A clock guessed at it and cut the review short on the phone that was still playing it, which
     * is what he heard as a review that would not play. So the phones say when they are done.
     *
     * A review nobody asked for has nothing to play: it ends as soon as the side that turned it down has finished, and the other phone is not made to sit
     * through a report for a review that was never taken. A review that was asked for waits until every phone with a person behind it has said so. The clock
     * above is the backstop, and a report that arrives just after the end is accepted, because that is the other phone finishing at the same moment.
     */
    fun reviewPlayed(seat: Seat, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingReview
        if (phase != Phase.REVIEW || q == null) {
            val justEnded = System.currentTimeMillis() - reviewEndedAtMs < REVIEW_REPORT_GRACE_MS
            return@synchronized if (justEnded) good() else bad("not_now", "There is no review to answer.")
        }
        q.played.add(by)
        // Patch 538: the phones the match waits for are the two captains', not every phone on a side of eleven.
        val people = reviewPhones()
        val done = when (q.answered) {
            false -> q.member?.userId in q.played
            true -> people.all { it.userId in q.played }
            null -> false
        }
        if (done) {
            afterReview(q.before, q.result, q.drsCase, q.report, requested = q.answered == true)
            settle()
        }
        good()
    }

    // ------------------------------------------------------------ the moments the match stops for (patch 215)

    private fun queueHold(hold: PendingHold) { holdQueue.addLast(hold) }

    // Patch 304: whether a phase is sitting there waiting for something that has already been cleared. Each phase listed here exists only to
    // wait for one pending item, so if that item is gone the phase is a left-over and not a wait. This is the same failure patch 285 and 290
    // closed for a hold with an empty queue. The review phase never got the same treatment, and a finished ball behind a phase with nothing
    // pending ignores every action a phone sends, which is a match that cannot be played on.
    private fun phaseIsHoldingNothing(): Boolean = when (phase) {
        Phase.APPEAL -> pendingAppeal == null
        Phase.REVIEW -> pendingReview == null
        Phase.FIELDING -> pendingFielding == null
        Phase.FIELD_REVIEW -> pendingFieldReview == null
        Phase.RUN -> pendingRun == null
        Phase.PICK -> pendingPick == null
        Phase.TAP -> pendingShot == null
        else -> false
    }

    private var handingBack = false

    /**
     * Patch 304: hands the match back when it is resting in a phase that is waiting for nothing. The body is patch 290's own recovery, lifted out of
     * endHold so the hold phase and the review phase cannot drift apart: whoever is still owed an action a phone can offer is asked for it with a whole
     * window, and if nobody is owed one the match plays itself on. The flag stops the settle() call inside from coming straight back here, so the
     * recovery happens once and the tick's own guard picks the match up again if it is still left behind.
     */
    private fun handTheMatchBack() {
        if (handingBack) return
        handingBack = true
        try {
            val cur = state
            when {
                cur == null -> Unit
                // Patch 426: a wicket still waiting for its new batsman comes first. A pause - a milestone, a drinks break, a review played out - can end between a
                // wicket and the next ball, and this function then handed the match straight to the human bowler, so the batting side's pick was never offered and the
                // next ball was bowled with ten men. Only a match between two people can reach it, because the line below only fires when the bowling seat is a person,
                // which is why neither the computer-opponent suite nor a practice match ever showed it. settle() sets the pick and enters its phase itself.
                cur.pendingDismissal != null && battingCaptain(cur) != null -> settle()
                pendingBowling != null && strikerOwner(cur) != null -> enter(Phase.SHOT, SHOT_MS)
                bowlerOwner(cur) != null -> enter(Phase.DELIVERY, DELIVERY_MS)
                pendingBowling != null -> {
                    playBall(null)
                    settle()
                }
                else -> settle()
            }
        } finally {
            handingBack = false
        }
    }

    /** The next thing waiting to be read, or the match carries on exactly where it stopped. */
    private fun endHold() {
        holdQueue.removeFirstOrNull()
        holdDone.clear()
        settle()
        // Patch 285: a hold must always hand the match back. settle() sets the next phase from the state, but it deliberately leaves the phase alone when a person
        // still owes the ball, so a hold that ended with an action owed could leave the match resting in HOLD with nothing left in the queue: the phone draws no
        // screen for a hold that is not there, and every action it sends is refused, which is a match that cannot be played on. If that is where we have ended up,
        // the person who owes the action is asked for it again with a whole window, which is the only form a pause can take here: there is one deadline for the
        // match and every phase change writes it, so a window cannot be held aside and given back part-used.
        // Patch 304: the recovery is handTheMatchBack() now, shared with the review phase, so a hold and a review that end with nothing
        // waiting are handed back the same way instead of each carrying its own copy of the rule.
        if (phase == Phase.HOLD && holdQueue.isEmpty()) handTheMatchBack()
    }

    private fun everyoneHasReadIt(): Boolean = listOf(seatA, seatB).all { it.bot || it.members.all { m -> !m.active || holdDone.contains(m.userId) } }

    /** This player has read the innings break or the milestone. The match carries on once both sides have, or when their time is up. */
    fun continueAfterHold(seat: Seat, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (phase != Phase.HOLD) return@synchronized bad("not_now", "There is nothing to carry on from.")
        seat.member(by)?.consecutiveTimeouts = 0
        holdDone.add(by)
        if (everyoneHasReadIt()) endHold()
        good()
    }

    /** Patch 222: one side's Super Over team. Only the sides' own eligible players are accepted, so no phone can name a player the ordinary match would not allow. */
    fun nominate(seat: Seat, b: MatchBody, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val cur = state
        if (phase != Phase.SUPER_OVER || cur == null || !cur.superOverNominating) {
            return@synchronized bad("not_now", "The Super Over team is not being chosen now.")
        }
        // Patch 538: the captain names the Super Over team, as the side's single person did before teams.
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Your captain names the Super Over team.")
        val ids = b.batterIds?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val bowlerId = b.bowlerId?.trim() ?: ""
        val batters = ids.distinct()
        val allowedBatters = engine { SuperOver.eligibleBattersFor(seat.matchTeam, cur.superOverUsedIds) }.map { it.id }.toSet()
        val allowedBowlers = engine { SuperOver.eligibleBowlersFor(seat.matchTeam, cur.superOverUsedIds) }.map { it.id }.toSet()
        if (batters.size != SuperOver.BATTERS) return@synchronized bad("bad_team", "Name three batters, in batting order.")
        if (!batters.all { it in allowedBatters }) return@synchronized bad("bad_team", "One of those batters cannot play this Super Over.")
        if (bowlerId !in allowedBowlers) return@synchronized bad("bad_team", "That bowler cannot bowl this Super Over.")
        seat.member(by)?.consecutiveTimeouts = 0
        superOverNominations[seat.userId] = SuperOverNomination(batters, bowlerId)
        settle()
        good()
    }

    /** The two named sides, both in hand: the Super Over starts, with the side that batted second in the match batting first, as an ordinary match starts it. */
    private fun startSuperOver(cur: MatchState): MatchState {
        val first = if (cur.superOverFirstBattingId == seatA.matchTeam.id) seatA else seatB
        val second = other(first)
        val namedFirst = superOverNominations[first.userId]
            ?: engine { SuperOver.aiNomination(first.matchTeam, cur.superOverUsedIds) }
        val namedSecond = superOverNominations[second.userId]
            ?: engine { SuperOver.aiNomination(second.matchTeam, cur.superOverUsedIds) }
        superOverNominations.clear()
        return engine { SuperOver.nominateBoth(cur, first.matchTeam, second.matchTeam, namedFirst, namedSecond) }
    }

    /** Patch 224: whether this player takes his own runs, the same setting an ordinary match has. Either side may set its own. */
    fun setRunning(seat: Seat, mode: String?, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val m = (mode ?: "").trim().uppercase()
        if (m != "MANUAL" && m != "AUTO") return@synchronized bad("bad_mode", "That running setting is not one of the two.")
        // Patch 538: each person takes his own runs.
        (seat.member(by) ?: seat.captain).runningMode = m
        good(mapOf("runningMode" to m))
    }

    /**
     * Patch 493: the batter's answer on the run page - he goes for the next run, or he stays - and nothing else.
     *
     * The phone used to send the whole verdict (the runs he took, the overthrow runs and whether the last run was a run out) and the server could only check the
     * claim against what the engine allows. A modified phone could take a run out the throw never made, or wave away the one it did, and the server had no way to
     * tell. Now the phone says only what he decided and the server makes the throw itself, with the match's own generator (RunDecisions.resolveAttempt), so the
     * throw, the overthrows and the run out are the server's and no phone can produce one.
     *
     * One answer moves the page one step. A page that ends is not counted yet: it says its last line and waits for the phone to say it has played it (runPlayed).
     */
    fun runAttempt(seat: Seat, attempt: Boolean, byButtons: Boolean, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingRun
        if (phase != Phase.RUN || q == null) return@synchronized bad("not_now", "There is no run to answer.")
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side is batting.")
        if (q.member?.userId != by) return@synchronized bad("not_your_turn", "The runs are not yours to decide.")
        // A page whose last line is being played out takes no more answers, and one that arrives late is not an error: nothing it says can change the ball now.
        if (q.over) return@synchronized good()
        seat.member(by)?.consecutiveTimeouts = 0
        q.byButtons = byButtons
        q.step++
        if (!attempt) {
            // He stays. An ordinary match's "no" ends the page at once and says nothing more, and the runs he has already completed stand.
            applyRunAnswer(q, RunVerdict(q.runs, false, q.overthrows))
            settle()
            return@synchronized good()
        }
        // An overthrow run is a ball loose in the field: there is nothing to throw at the stumps, so the run is his.
        if (q.overLeft > 0) {
            q.overthrows++
            q.overLeft--
            if (q.overLeft == 0) {
                endRunPage(q, RunDecisions.overthrowEnd(q.chance, q.overthrows, q.thrown), RunVerdict(q.runs, false, q.overthrows))
            } else {
                q.said = RunDecisions.overthrowPrompt(q.chance, q.runs, q.overthrows, q.overLeft, q.where, q.thrown, q.byButtons)
                enter(Phase.RUN, RUN_PAGE_MS)
            }
            return@synchronized good()
        }
        // The throw, made here: who is throwing, whether he hits the stumps, whether it goes astray, and the run out if it is one.
        val thrown = engine { RunDecisions.resolveAttempt(q.chance, q.runs, rng) }
        q.thrown = thrown
        if (thrown.out) {
            // The run he went for never made it. The runs he had already completed stand, and the fielder is the one the throw named.
            endRunPage(q, thrown.line, RunVerdict(q.runs, true, q.overthrows, thrown.fielder, thrown.line))
            return@synchronized good()
        }
        val n = q.runs + 1
        if (thrown.overthrows > 0) {
            // The run he was taking is completed and the ball is loose: the extra runs are his to take, one answer at a time.
            q.runs = n
            q.where = engine { RunDecisions.overthrowWhere(q.chance, thrown, rng) }
            q.overLeft = thrown.overthrows.coerceIn(1, RunDecisions.MAX_OVERTHROW_RUNS)
            q.said = RunDecisions.overthrowPrompt(q.chance, q.runs, 0, q.overLeft, q.where, thrown, q.byButtons)
            enter(Phase.RUN, RUN_PAGE_MS)
            return@synchronized good()
        }
        q.runs = n
        // The last run he may take ends the page, as it does in an ordinary match.
        val last = n >= engine { RunDecisions.maxRunsFor(q.chance) }
        val said = RunDecisions.afterRun(q.chance, n, last, q.byButtons, thrown.line)
        if (last) {
            endRunPage(q, said, RunVerdict(n, false, q.overthrows))
        } else {
            q.said = said
            enter(Phase.RUN, RUN_PAGE_MS)
        }
        good()
    }

    /**
     * Patch 493: the page has said its last line, and the ball is not counted yet. The phone plays that line out and then says so (runPlayed), because the line
     * belongs to the phone's voice: counting the ball here is what made the next screen talk over "the batter is run out". The clock is the backstop for a phone
     * that never says anything, the same rule the reviews follow (patch 352).
     */
    private fun endRunPage(q: PendingRun, said: String, verdict: RunVerdict) {
        q.said = said
        q.verdict = verdict
        q.over = true
        deadlineMs = System.currentTimeMillis() + RUN_PLAY_BACKSTOP_MS
        bump()
    }

    /**
     * Patch 493: the phone saying it has played the run page out, which is the moment the ball behind the page is counted. A page that has already been counted
     * when the word arrives is not an error, because the other phone and the clock can both be a moment behind.
     */
    fun runPlayed(seat: Seat, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val q = pendingRun
        if (phase != Phase.RUN || q == null) {
            val justEnded = System.currentTimeMillis() - runEndedAtMs < REVIEW_REPORT_GRACE_MS
            return@synchronized if (justEnded) good() else bad("not_now", "There is no run to answer.")
        }
        if (seat !== q.seat) return@synchronized bad("not_your_turn", "The other side is batting.")
        if (q.member?.userId != by) return@synchronized bad("not_your_turn", "The runs are not yours to decide.")
        val verdict = q.verdict
        if (!q.over || verdict == null) return@synchronized good()
        applyRunAnswer(q, verdict)
        settle()
        good()
    }

    /** The verdict is in: the ball becomes what he took from it, through the engine's own function, and only then is it counted. */
    private fun applyRunAnswer(q: PendingRun, verdict: RunVerdict) {
        pendingRun = null
        runEndedAtMs = System.currentTimeMillis()
        val changed = engine { RunDecisions.finalOutcome(q.before, q.chance, q.result.outcome, verdict) }
        val ball = if (changed == null) {
            q.result
        } else {
            engine {
                MatchSimulation.simulateOneBall(q.before, stadium, levelFor(q.before), q.result.bowlingDecision, q.result.battingDecision, outcomeOverride = changed, difficultyAppliesToBatter = perPlayerDifficulty)
            }
        }
        commitBallNow(q.before, ball)
    }

    private fun runChanceJson(c: RunChance): Map<String, Any?> = mapOf(
        "potential" to c.potential, "dangerous" to c.dangerous, "partnerCall" to c.partnerCall,
        "strikerName" to c.strikerName, "fielderName" to c.fielderName, "fielderPosition" to c.fielderPosition,
        "depth" to c.depth.name, "fielderRating" to c.fielderRating, "wherePhrase" to c.wherePhrase,
        "kind" to c.kind, "noBall" to c.noBall, "keeperName" to c.keeperName, "relayName" to c.relayName
    )

    /**
     * Patch 538: leaving. One person leaving a side of several hands his players to the computer and the match carries on, because ten other people are
     * playing it; the side is lost when the last person on it has gone, which is exactly what a side of one person has always done.
     */
    fun forfeit(seat: Seat, by: Long = seat.userId): ActionResult = synchronized(lock) {
        if (phase == Phase.FINISHED) return@synchronized bad("not_now", "The match is over.")
        val who = seat.member(by)
        if (who == null) return@synchronized bad("not_in_match", "You are not in this match.")
        who.left = true
        if (seat.members.size == 1) {
            forfeitLocked(seat, "left the match")
            return@synchronized good()
        }
        handOver(seat, who, "left")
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
            // Patch 222: a Super Over decides a level match, and its own words say so ("Match tied. India won the Super Over.").
            val text = if (s != null) engine { SuperOver.resultText(s) ?: MatchSimulation.matchResultText(s) } else null
            resultText = text ?: "The match is over."
        }
        phase = Phase.FINISHED
        finishedAtMs = System.currentTimeMillis()
        bump()
        Matches.recordResult(this)
    }

    // ------------------------------------------------------------ what a player sees

    /** Patch 235: the bowling side's own delivery, in the ordinary match's own words (ui/match/PitchingScreen.kt ResultStep), with the line and the speed it also wants. */
    private fun deliveryFeedback(d: ResolvedBowlingDecision): List<String> {
        val out = ArrayList<String>()
        out.add(BowlingSystem.qualityTierLabel(d.qualityTier) + ".")
        out.add("Actual length: " + BowlingSystem.lengthLabel(d.actualLength) + ".")
        BowlingSystem.LINE_OPTIONS.firstOrNull { it.value == d.line }?.label?.let { out.add("Line: $it.") }
        when (d.swingType) {
            SwingType.IN_SWING -> out.add("Swing: Inswing.")
            SwingType.OUT_SWING -> out.add("Swing: Outswing.")
            SwingType.NONE -> Unit
        }
        out.add("Speed: ${d.speedKmh} km/h.")
        if (d.forcedNoBall) {
            out.add("That's a beamer, automatic no ball.")
        } else if (d.calledNoBall) {
            out.add("No ball! You overstepped the crease.")
        }
        return out
    }

    private fun deliverySummary(d: ResolvedBowlingDecision): String {
        val length = BowlingSystem.lengthLabel(d.actualLength)
        val line = BowlingSystem.LINE_OPTIONS.firstOrNull { it.value == d.line }?.label
        val variation = BowlingSystem.getVariationOptions(d.bowlingStyle).firstOrNull { it.value == d.variation }?.label
        val angle = BowlingSystem.ANGLE_OPTIONS.firstOrNull { it.value == d.angle }?.label
        return listOfNotNull(length, line, variation, angle, "${d.speedKmh} km/h").joinToString(", ")
    }

    /** Patch 273: the ball number, so a refused action can be traced in the server's log without building a whole view. */
    fun ballNumber(): Int = ballsPlayed

    /**
     * Patch 365: the admin ends a match that is stuck. Both players see it finished with no result, no rating change and no
     * row in the match history, and the scheduler drops it the way it drops any finished match, fifteen minutes later, so
     * their phones have time to see it end rather than vanish.
     */
    fun endByAdmin(): Boolean = synchronized(lock) {
        if (phase == Phase.FINISHED) return@synchronized false
        phase = Phase.FINISHED
        finishedAtMs = System.currentTimeMillis()
        bump()
        true
    }

    /**
     * Patch 332: the scorecard of the innings in progress, for the invariant tests. A read-only copy of the data the
     * match already keeps; nothing can be changed through it.
     */
    fun inningsCard(): InningsData? = synchronized(lock) { state?.currentInningsData }

    /**
     * Patch 336: the innings card together with the deliveries that produced it, taken in one look so they cannot come
     * from different innings. Read-only.
     */
    fun inningsRecord(): Pair<InningsData, List<BallOutcome>>? = synchronized(lock) {
        val s = state ?: return@synchronized null
        s.currentInningsData to s.ballByBall
    }

    // ------------------------------------------------------------ the lobby (patch 539)
    //
    // A side is a group before it is a side. The captain asks his friends, each of them joins, he hands out the parts, and the match starts when both captains
    // have said so. Everything here happens before the toss, so nothing in it can touch a ball.

    /** Who has been asked to join which side, by account, until he answers. */
    private val invited = HashMap<Long, Long>()
    /** The sides whose captain has said the match can start. */
    private val lobbyReady = HashSet<Long>()

    /** Patch 539: how many phones this match has, which is what the server's own limit counts now that a match is not always two people. */
    fun phoneCount(): Int = (if (seatA.bot) 0 else seatA.members.size) + (if (seatB.bot) 0 else seatB.members.size)

    /** Patch 539: the captain asks somebody to play on his side. The friendship is checked where the database is (MatchApi), so this only says the shape is right. */
    fun invite(seat: Seat, by: Long, userId: Long, username: String): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (phase != Phase.LOBBY) return@synchronized bad("not_now", "This match has already started.")
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain asks people to play.")
        if (seat.members.size >= MAX_TEAM_SIZE) return@synchronized bad("side_full", "Your side already has eleven people.")
        if (seatOfUser(userId) != null) return@synchronized bad("already_here", username + " is already in this match.")
        if (invited.containsKey(userId)) return@synchronized bad("already_asked", username + " has already been asked.")
        invited[userId] = seat.userId
        good(mapOf("invited" to username))
    }

    /** Patch 539: the person who was asked joins the side that asked him. */
    fun joinLobby(userId: Long, username: String): ActionResult = synchronized(lock) {
        if (phase != Phase.LOBBY) return@synchronized bad("not_now", "This match has already started.")
        val captainId = invited[userId] ?: return@synchronized bad("not_invited", "You have not been asked to play in this match.")
        val seat = listOf(seatA, seatB).firstOrNull { !it.bot && it.userId == captainId }
            ?: return@synchronized bad("not_invited", "That side is not there any more.")
        if (seat.members.size >= MAX_TEAM_SIZE) return@synchronized bad("side_full", "That side already has eleven people.")
        // Patch 539: a phone joining takes a place on the server like any other, and the free box's limit counts phones.
        if (Matches.livePhoneCount() >= Matches.MAX_LIVE_PHONES) {
            return@synchronized bad("server_full", "The server is full. A place frees up the moment a match ends.")
        }
        invited.remove(userId)
        seat.members.add(Member(userId, username))
        fixCaptainFlag(seat)
        addChat(ChatLine(++chatSeq, 0L, "", username + " joined " + seat.captain.username + "'s side.", 0, false, System.currentTimeMillis(), true))
        bump()
        good()
    }

    /** Patch 539: somebody leaves before the match starts. The last person on a side takes the match with him, because there is no match left to play. */
    fun leaveLobby(seat: Seat, by: Long): ActionResult = synchronized(lock) {
        if (phase != Phase.LOBBY) return@synchronized bad("not_now", "The match has started. Leave the match instead.")
        val who = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        if (seat.members.size == 1) {
            abandon(who.username + " left before the match started.")
            return@synchronized good()
        }
        seat.members.remove(who)
        fixCaptainFlag(seat)
        // Whatever he controlled goes to the captain, so no player is left to nobody.
        seat.captain.owns.addAll(who.owns)
        who.owns.clear()
        addChat(ChatLine(++chatSeq, 0L, "", who.username + " left " + seat.captain.username + "'s side.", 0, false, System.currentTimeMillis(), true))
        bump()
        good()
    }

    /** Patch 539: the captain removes somebody from his side. */
    fun kick(seat: Seat, by: Long, username: String): ActionResult = synchronized(lock) {
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain removes somebody.")
        val who = seat.members.firstOrNull { it.username.equals(username.trim(), ignoreCase = true) }
            ?: return@synchronized bad("no_such_person", "Nobody on your side is called " + username + ".")
        if (who.userId == by) return@synchronized bad("that_is_you", "You cannot remove yourself. Leave the match instead.")
        seat.members.remove(who)
        fixCaptainFlag(seat)
        seat.captain.owns.addAll(who.owns)
        who.owns.clear()
        invited.remove(who.userId)
        addChat(ChatLine(++chatSeq, 0L, "", who.username + " was removed from " + seat.captain.username + "'s side.", 0, false, System.currentTimeMillis(), true))
        bump()
        good()
    }

    /**
     * Patch 539: the captain gives one of his people a set of players. A part is a set of the eleven: whoever controls the striker bats that ball, whoever
     * controls the bowler bowls that over. It can be changed between balls and not while a ball is being played, so nobody can take over a catch that is
     * already in the air.
     */
    fun setPart(seat: Seat, by: Long, username: String?, players: List<String>?, preset: String?): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain gives out the parts.")
        if (ballInPlay()) return@synchronized bad("not_now", "The parts can only be changed between balls.")
        val who = if (username.isNullOrBlank()) {
            seat.captain
        } else {
            seat.members.firstOrNull { it.username.equals(username.trim(), ignoreCase = true) }
                ?: return@synchronized bad("no_such_person", "Nobody on your side is called " + username + ".")
        }
        val xi = seat.matchTeam.players
        val ids = when {
            !preset.isNullOrBlank() -> when (preset.trim().lowercase()) {
                "all" -> xi.map { it.id }
                "none" -> emptyList()
                "batting" -> xi.filter { it.role.name != "BOWLER" }.map { it.id }
                "bowling" -> xi.filter { it.role.name == "BOWLER" }.map { it.id }
                else -> return@synchronized bad("bad_part", "That part is not one of them.")
            }
            players != null -> players.map { it.trim() }.filter { it.isNotEmpty() }
            else -> return@synchronized bad("bad_part", "Say which players.")
        }
        if (ids.any { id -> xi.none { it.id == id } }) return@synchronized bad("bad_part", "One of those players is not in your eleven.")
        for (m in seat.members) if (m !== who) m.owns.removeAll(ids.toSet())
        who.owns.clear()
        who.owns.addAll(ids)
        bump()
        good(mapOf("players" to who.owns.toList(), "person" to who.username))
    }

    /** Patch 539: the captain says his side is ready. The match starts when both captains have. */
    fun startLobby(seat: Seat, by: Long): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (phase != Phase.LOBBY) return@synchronized bad("not_now", "This match has already started.")
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain starts the match.")
        lobbyReady.add(seat.userId)
        if (listOf(seatA, seatB).all { it.bot || lobbyReady.contains(it.userId) }) beginFromLobby() else bump()
        good()
    }

    /** Patch 539: somebody who was handed to the computer takes his players back. */
    fun back(seat: Seat, by: Long): ActionResult = synchronized(lock) {
        val who = seat.member(by) ?: return@synchronized bad("not_in_match", "You are not in this match.")
        who.away = false
        who.left = false
        who.consecutiveTimeouts = 0
        bump()
        good()
    }

    /** Patch 539: the first member is the captain. Kept right after anybody joins or leaves. */
    private fun fixCaptainFlag(seat: Seat) {
        seat.members.forEachIndexed { i, m -> m.captain = i == 0 }
    }

    /**
     * Patch 539: the lobby is over. Every player nobody took is the captain's, so no player of the eleven is left with nobody, and the toss begins: the pitch
     * report first, exactly as it does for a match that starts at the toss.
     */
    private fun beginFromLobby() {
        if (phase != Phase.LOBBY) return
        for (s in listOf(seatA, seatB)) {
            if (s.bot) continue
            val claimed = s.members.flatMap { it.owns }.toSet()
            val spare = s.matchTeam.players.map { it.id }.filter { it !in claimed }
            s.captain.owns.addAll(spare)
        }
        enter(Phase.TOSS, PITCH_MS)
        start()
    }

    /** Patch 539: the match ends before it began, with no result and no rating: a lobby somebody walked out of is not a match. */
    private fun abandon(reason: String) {
        if (phase == Phase.FINISHED) return
        resultText = reason
        phase = Phase.FINISHED
        finishedAtMs = System.currentTimeMillis()
        bump()
    }

    // ------------------------------------------------------------ the chat (patch 519)

    /**
     * Patch 519: a message from one player to the other.
     *
     * Both players are in the match, so there is no addressing: a message goes to the other seat. It is refused in words when there is nothing in it, when it
     * is longer than a message may be, when it comes faster than the gap allows, and in a practice match, where the other side is the computer and there is
     * nobody to talk to.
     */
    fun say(seat: Seat, b: MatchBody, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (other(seat).bot) return@synchronized bad("nobody_to_talk_to", "This is a practice match, so there is nobody to talk to.")
        val text = (b.text ?: "").trim()
        if (text.isEmpty()) return@synchronized bad("bad_chat", "There is nothing in that message.")
        if (text.length > MAX_CHAT_TEXT) return@synchronized bad("bad_chat", "A message can be " + MAX_CHAT_TEXT + " characters at most.")
        val now = System.currentTimeMillis()
        if (now - (lastChatAt[by] ?: 0L) < CHAT_GAP_MS) return@synchronized bad("too_soon", "Give it a second before the next message.")
        // Patch 543: the message goes to the room it was meant for. A line said to your own side is never put in the match's room.
        val (room, refusal) = roomFor(seat, b.room)
        if (room == null) return@synchronized (refusal ?: bad("bad_chat", "That message cannot be sent."))
        lastChatAt[by] = now
        addChat(ChatLine(++chatSeq, by, seat.member(by)?.username ?: seat.username, text, 0, false, now, false, room))
        good(mapOf("chatId" to chatSeq))
    }

    /**
     * Patch 520: a voice message. The bytes come in as the body of the request (MatchApi.chatVoice), the way a notice's recording does, because a recording
     * is not JSON and should not be made into it.
     *
     * It is held in memory for three minutes after it arrives and then it is gone (pruneVoice), so the panel can play it again while it is there and nothing
     * is kept beyond that. He asked for it to be replayable on 19 December, which is what moved this from "deleted the moment it is handed over" to a clock;
     * the clock is the promise, not a licence to keep it longer.
     */
    // Patch 543: the room comes in on the query string, because the body is the recording itself.
    fun sayVoice(seat: Seat, bytes: ByteArray, type: String, seconds: Int, room: String? = null, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        if (other(seat).bot) return@synchronized bad("nobody_to_talk_to", "This is a practice match, so there is nobody to talk to.")
        if (bytes.isEmpty()) return@synchronized bad("no_audio", "There was no recording in that.")
        if (bytes.size > MAX_CHAT_AUDIO) return@synchronized bad("too_big", "That recording is too long. Keep it under half a minute.")
        val now = System.currentTimeMillis()
        if (now - (lastChatAt[by] ?: 0L) < CHAT_GAP_MS) return@synchronized bad("too_soon", "Give it a second before the next message.")
        // Patch 543: a voice message goes to the same room a written one would.
        val (to, refusal) = roomFor(seat, room)
        if (to == null) return@synchronized (refusal ?: bad("bad_chat", "That message cannot be sent."))
        lastChatAt[by] = now
        pruneVoice(now)
        while (chat.count { it.audio != null } >= MAX_HELD_VOICE) {
            val oldest = chat.firstOrNull { it.audio != null } ?: break
            oldest.audio = null
        }
        val line = ChatLine(++chatSeq, by, seat.member(by)?.username ?: seat.username, "", seconds.coerceIn(1, MAX_CHAT_SECONDS), true, now, false, to)
        line.audio = bytes
        line.audioType = type
        addChat(line)
        good(mapOf("chatId" to line.id))
    }

    /**
     * Patch 520: the other player's recording, for as long as the three minutes last. It can be taken more than once in that time, which is what makes the
     * panel's Play it work on a message that has already been heard. Null when the message is not there, is this player's own, or its three minutes are up.
     */
    fun takeChatAudio(seat: Seat, id: Long, by: Long = seat.userId): Pair<ByteArray, String>? = synchronized(lock) {
        touch(seat, by)
        pruneVoice(System.currentTimeMillis())
        val line = chat.firstOrNull { it.id == id } ?: return@synchronized null
        if (line.fromUserId == by) return@synchronized null
        // Patch 543: a recording said to one side is not handed to the other.
        if (!heardBy(line, seat)) return@synchronized null
        val bytes = line.audio ?: return@synchronized null
        Pair(bytes, line.audioType)
    }

    /** Patch 520: three minutes after it arrived, a recording is deleted. Called whenever one is added and whenever one is asked for. */
    private fun pruneVoice(now: Long) {
        for (line in chat) {
            if (line.audio != null && now - line.atMs > CHAT_VOICE_KEEP_MS) line.audio = null
        }
    }

    /** Patch 543: the room a side's own messages live in. */
    private fun sideRoom(seat: Seat): String = "side:" + seat.captain.userId

    /** Patch 543: whether this phone may hear a line. A side room is heard by its own side, and the other side never receives it at all. */
    private fun heardBy(line: ChatLine, seat: Seat): Boolean = line.room == "all" || line.room == sideRoom(seat)

    /**
     * Patch 543: which room a message goes to, or a refusal when "my side" would mean nobody hears it. A person on his own on his side is told so rather than
     * having the message quietly go to the other side, which would be the opposite of what he asked for.
     */
    private fun roomFor(seat: Seat, asked: String?): Pair<String?, ActionResult?> =
        if (asked != "side") Pair("all", null)
        else if (seat.members.size < 2) Pair(null, bad("nobody_on_side", "You are on your own on this side, so there is nobody on it to hear you."))
        else Pair(sideRoom(seat), null)

    /**
     * Patch 616: the people a line said in this room would reach, other than the person saying it. The audience rather than the room, because a block is a fact
     * about two people: the line is dropped where it is written instead of being filtered out of every phone that reads the room.
     */
    fun audienceOf(seat: Seat, room: String?, by: Long): List<Long> = synchronized(lock) {
        val to = roomFor(seat, room).first ?: return@synchronized emptyList<Long>()
        val people = if (to == "all") seat.members.map { it.userId } + other(seat).members.map { it.userId }
                     else seat.members.map { it.userId }
        people.filter { it > 0L && it != by }.distinct()
    }

    /** Patch 616: the same for the watchers' room: everybody watching except the person saying it. */
    fun watcherAudience(by: Long): List<Long> = synchronized(lock) {
        watchers.map { it.userId }.filter { it > 0L && it != by }.distinct()
    }

    private fun addChat(line: ChatLine) {
        chat.add(line)
        while (chat.size > MAX_CHAT_LINES) chat.removeAt(0)
        bump()
    }

    /** Patch 519: the newest lines, which ride in the view so the other player's message is heard as it arrives. */
    private fun chatTail(seat: Seat, me: Member): List<Map<String, Any?>> =
        chat.filter { heardBy(it, seat) }.takeLast(CHAT_TAIL).map { chatJsonFor(it, me.userId) }

    /** Patch 519: the whole conversation this match still holds, for the chat page. */
    fun chatAll(seat: Seat, me: Member = seat.captain): Map<String, Any?> = synchronized(lock) {
        touch(seat, me.userId)
        mapOf("ok" to true, "chat" to chat.filter { heardBy(it, seat) }.map { chatJsonFor(it, me.userId) })
    }

    /**
     * Patch 536: one line of a chat, by its own number, so a report can copy it.
     *
     * The caller says which room: the players' chat and the watchers' room number their lines separately, so an id alone
     * would be ambiguous. A line the room says about itself ("Asha is now watching.") is never returned, because there is
     * nobody behind it to report.
     */
    fun chatLineById(room: String, id: Long): ChatLine? = synchronized(lock) {
        if (room == ROOM_WATCHERS) {
            watchChat.firstOrNull { it.id == id && it.fromUserId != 0L && !it.system }
        } else {
            chat.firstOrNull { it.id == id && !it.system }
        }
    }

    /**
     * Patch 536: the last line a named person said in the watchers' room, so a watcher can report the person rather than
     * one message. Found among the room's lines rather than among the people in it, so somebody who has left the room can
     * still be reported for what he said while he was there.
     */
    fun watcherLineBySender(name: String): ChatLine? = synchronized(lock) {
        watchChat.lastOrNull { !it.system && it.fromUserId != 0L && it.fromName.equals(name.trim(), ignoreCase = true) }
    }

    /** Patch 531: one line as any person's phone reads it, player or watcher. "system" is the room talking about itself. */
    private fun chatJsonFor(line: ChatLine, userId: Long): Map<String, Any?> = mapOf(
        "id" to line.id,
        "from" to line.fromName,
        "text" to line.text,
        "seconds" to line.seconds,
        "voice" to line.voice,
        "mine" to (line.fromUserId == userId),
        "system" to line.system,
        // Patch 543: a line said to your own side only. The other side never receives it, so this only ever reaches the side it was said in.
        "side" to (line.room != "all")
    )

    /**
     * Patch 531: what somebody watching sees.
     *
     * It is built from the match, not by handing a player's view to a third person, and it carries only what is public: the two sides and the people playing
     * them, the score, the overs, the target, the two batters and the bowler with their figures, the last ball and the ball's own outcome (so the watcher's phone
     * plays the same commentary and the same sounds a player's does, through the same code), the toss, the innings break and milestone pop-ups, the umpires'
     * questions with the answer the deciding side is given, the Super Over, and the result.
     *
     * What it never carries is anything that belongs to a player: no prompt, no yourTurn, no delivery the bowler alone sees, no fielding chance, no run page, no
     * pick, no Super Over nomination, and no hidden review truth.
     */
    fun watchView(watcherName: String, userId: Long): Map<String, Any?> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val v = LinkedHashMap<String, Any?>()
        v["ok"] = true
        v["matchId"] = id
        v["watching"] = true
        v["phase"] = phase.name.lowercase()
        v["ballNo"] = ballsPlayed
        v["seq"] = watchSeq
        v["format"] = formatKey
        v["rated"] = rated
        v["stadium"] = stadium.name
        v["stadiumId"] = stadium.id
        v["you"] = watcherName
        // Whose match it is: the two sides, the team each is playing as, and the person on it. A watcher needs this before anything else.
        v["sides"] = listOf(seatA, seatB).map {
            mapOf("team" to it.team.name, "player" to (if (it.bot) "the computer" else it.username))
        }
        v["watchers"] = watchers.map { it.username }
        v["secondsLeft"] = if (phase == Phase.FINISHED) 0L else maxOf(0L, (deadlineMs - now + 999L) / 1000L)
        // The toss, as a player's phone is told it, minus the two flags that are about a side being yours.
        v["tossCaller"] = tossCallerSeat.username
        v["youCall"] = false
        tossCall?.let { v["tossCall"] = if (it == CoinSide.HEADS) "heads" else "tails" }
        tossCoin?.let { v["tossCoin"] = if (it == CoinSide.HEADS) "heads" else "tails" }
        tossWinnerSeat?.let {
            v["tossWinner"] = it.username
            v["youWonToss"] = false
        }
        if (tossBat != null) v["tossChoice"] = if (tossBat == true) "bat" else "bowl"
        var note = ""
        val s = state
        if (s == null) {
            note = when {
                tossCoin != null -> (tossWinnerSeat?.username ?: "The winner") + " won the toss and is choosing to bat or bowl."
                tossCall != null -> "The coin is in the air."
                else -> tossCallerSeat.username + " is calling the coin."
            }
        } else {
            v["innings"] = s.currentInnings
            v["score"] = mapOf("runs" to s.score.runs, "wickets" to s.score.wickets, "overs" to s.score.overs, "balls" to s.score.balls)
            v["oversLimit"] = s.oversLimit
            v["target"] = s.target
            v["battingTeam"] = s.battingTeam.name
            v["bowlingTeam"] = s.bowlingTeam.name
            v["striker"] = s.currentBatsmen.first.name
            v["strikerId"] = s.currentBatsmen.first.id
            v["nonStriker"] = s.currentBatsmen.second.name
            v["nonStrikerId"] = s.currentBatsmen.second.id
            v["bowler"] = mapOf(
                "id" to s.currentBowler.id, "name" to s.currentBowler.name,
                "style" to s.currentBowler.bowlingStyle.name, "rating" to s.currentBowler.bowlingRating
            )
            v["freeHit"] = s.freeHit
            v["lastBall"] = lastBall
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
            WinProbability.percentForBatting(s)?.let { v["winProbability"] = it }
            WinProbability.projectedScore(s)?.let { v["projectedScore"] = it }
            // The ball itself, so the watcher's phone plays the commentary line and the sounds a player's phone plays for the same ball (OnlineMatchAudio).
            lastBallInfo?.let { v["ball"] = it }
            v["recent"] = recent.takeLast(12)
            if (s.superOverRound > 0) {
                v["superOverRound"] = s.superOverRound
                if (s.superOverResults.isNotEmpty()) {
                    v["superOverResults"] = s.superOverResults.map {
                        mapOf(
                            "round" to it.round,
                            "firstBattingTeam" to it.firstBattingTeamName, "firstRuns" to it.firstRuns, "firstWickets" to it.firstWickets,
                            "secondBattingTeam" to it.secondBattingTeamName, "secondRuns" to it.secondRuns, "secondWickets" to it.secondWickets
                        )
                    }
                }
            }
            note = when (phase) {
                Phase.PICK -> battingSeat(s).username + " is choosing " + (if (pendingPick?.kind == "openers") "the openers" else "the next batter") + "."
                Phase.BOWLER -> bowlingSeat(s).username + " is choosing the bowler for over " + (s.score.overs + 1) + "."
                Phase.DELIVERY -> s.currentBowler.name + " is running in to " + s.currentBatsmen.first.name + "."
                Phase.SHOT, Phase.TAP -> s.currentBatsmen.first.name + " is facing " + s.currentBowler.name + "."
                Phase.RUN -> s.currentBatsmen.first.name + " is deciding whether to run."
                Phase.FIELDING -> "The ball has gone up."
                Phase.APPEAL -> "The fielding side is appealing."
                Phase.REVIEW, Phase.FIELD_REVIEW -> "The third umpire is looking at it."
                Phase.SUPER_OVER -> "The match is tied. Both sides are naming their Super Over players."
                Phase.HOLD -> holdQueue.firstOrNull()?.title ?: ""
                Phase.FINISHED -> resultText
                else -> ""
            }
        }
        v["note"] = note
        // The umpires' questions as the side that is only watching is given them: the public half and the answer, because a watcher has none to give.
        pendingAppeal?.let { q ->
            v["appeal"] = mapOf(
                "kind" to q.kind.name, "bowlerName" to q.bowlerName, "batterName" to q.batterName,
                "caughtBehind" to q.caughtBehind, "youAppeal" to false, "umpireOut" to q.umpireOut
            )
        }
        pendingFieldReview?.let { q ->
            v["fieldReview"] = mapOf(
                "kind" to q.kind.name, "batterName" to q.before.currentBatsmen.first.name, "bowlerName" to q.before.currentBowler.name,
                "teamName" to q.before.bowlingTeam.name, "reviewsRemaining" to q.reviewsLeft, "youReviewing" to false,
                "answered" to answerState(q.answered), "verdict" to q.verdict.name
            )
        }
        pendingReview?.let { q ->
            val rv = LinkedHashMap<String, Any?>()
            rv["kind"] = q.drsCase.dismissalType.name
            rv["batterName"] = q.drsCase.batterName
            rv["bowlerName"] = q.drsCase.bowlerName
            rv["caughtBehind"] = q.drsCase.caughtBehind
            rv["reviewsRemaining"] = q.reviewsLeft
            rv["youReview"] = false
            rv["answered"] = answerState(q.answered)
            rv["reviewingTeam"] = q.seat.matchTeam.name
            rv["verdict"] = q.report.verdict.name
            rv["noBall"] = q.report.noBall
            rv["headline"] = q.report.headline
            rv["explanation"] = q.report.explanation
            rv["steps"] = q.report.steps.map { st -> mapOf("atMs" to st.atMs, "title" to st.title, "detail" to st.detail, "spoken" to st.spoken) }
            v["review"] = rv
        }
        // The moment the match is stopped for (an innings break, a milestone, the drinks), the same words both players read.
        holdQueue.firstOrNull()?.let { hold ->
            val hv = LinkedHashMap<String, Any?>()
            hv["kind"] = hold.kind
            hv["title"] = hold.title
            hv["lines"] = hold.lines
            hv.putAll(hold.extra)
            v["hold"] = hv
        }
        if (phase == Phase.FINISHED) {
            val result = LinkedHashMap<String, Any?>()
            result["text"] = resultText
            result["winner"] = winnerSeat?.username
            result["youWon"] = false
            result["tie"] = (winnerSeat == null)
            result["forfeit"] = forfeited
            val st = state
            val award = if (st != null) PlayerAwards.playerOfTheMatch(st) else null
            if (award != null) result["playerOfTheMatch"] = mapOf("name" to award.name, "teamName" to award.teamName, "summary" to award.summary)
            v["result"] = result
        }
        v["chat"] = watchChatTail(userId)
        v
    }

    /** Patch 538: the view for the captain of a side, which is what a side of one person has and what every caller before teams asks for. */
    fun view(seat: Seat): Map<String, Any?> = view(seat, seat.captain)

    /**
     * Patch 538: the view for one person of a side. It is the same view, except for whose turn it is: a side of eleven people has eleven phones asking, and
     * each is told whether the ball, the over, the chance, the appeal or the choice is his. Everything else - the score, the batters, the bowler, the last
     * ball, the chat - is the side's and is the same on every phone of that side.
     */
    fun view(seat: Seat, me: Member): Map<String, Any?> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val opp = other(seat)
        val iAmCaptain = seat.actingCaptain()?.userId == me.userId
        fun mine(m: Member?): Boolean = m != null && m.userId == me.userId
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
        v["you"] = me.username
        v["opponent"] = opp.username
        v["opponentIsComputer"] = opp.bot
        v["yourTeam"] = seat.team.name
        v["opponentTeam"] = opp.team.name
        v["stadium"] = stadium.name
        // Patch 229: the ground's id, the weather this match was given and both teams' ids, so the phone can show the ordinary match's pitch report before the toss from the
        // same ground and the same weather the match is actually played in (ui/setup/PitchReportScreen.kt, logic/PitchReport.kt), and the anthems between the toss and the
        // first ball (ui/match/AnthemScreen.kt). Without the weather the phone would roll its own and report a pitch the match does not have.
        v["stadiumId"] = stadium.id
        // Patch 662: whose ground came up, so a player can see whose choice won the coin instead of having to guess.
        stadiumHostName?.let { v["stadiumHost"] = it }
        v["yourTeamId"] = seat.matchTeam.id
        v["opponentTeamId"] = opp.matchTeam.id
        v["matchWeather"] = mapOf(
            "condition" to weather.condition.name,
            "temperatureC" to weather.temperatureC,
            "humidityPercent" to weather.humidityPercent,
            "windKph" to weather.windKph,
            "rainChancePercent" to weather.rainChancePercent,
            "isDayNight" to weather.isDayNight,
            "timeOfDay" to weather.timeOfDay?.name
        )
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
        if (phase == Phase.LOBBY) {
            // Patch 539: the lobby. The captain has something to do; everybody else is waiting for him.
            yourTurn = iAmCaptain
            prompt = if (iAmCaptain) {
                "Your side. Ask your friends to play, give out the parts, then start the match."
            } else {
                "Waiting for your captain to start the match."
            }
            v["lobby"] = mapOf(
                "ready" to lobbyReady.contains(seat.userId),
                "otherReady" to (opp.bot || lobbyReady.contains(opp.userId)),
                "yourReady" to (seat.bot || lobbyReady.contains(seat.userId))
            )
        } else if (s == null) {
            val winner = tossWinnerSeat
            if (tossCoin == null) {
                // Patch 354: two steps with two people, as an ordinary match has them. One captain calls heads or tails, then the other flips the coin.
                val flipper = other(tossCallerSeat)
                if (tossCall == null) {
                    // Patch 538: the toss is the captains', so a side of several people hears its captain's name rather than the side's.
                    yourTurn = phase == Phase.TOSS && tossCallerSeat === seat && iAmCaptain
                    prompt = if (yourTurn) "You call the coin. Heads or tails?" else "${tossCallerSeat.actingCaptain()?.username ?: tossCallerSeat.username} is calling the coin."
                } else {
                    val called = if (tossCall == CoinSide.HEADS) "heads" else "tails"
                    yourTurn = phase == Phase.TOSS && flipper === seat && iAmCaptain
                    prompt = if (yourTurn) "You flip the coin. ${tossCallerSeat.username} called $called."
                    else "${flipper.actingCaptain()?.username ?: flipper.username} is flipping the coin."
                }
            } else {
                yourTurn = phase == Phase.TOSS && winner === seat && iAmCaptain
                prompt = if (yourTurn) "You won the toss. Choose to bat or to bowl first."
                else "${winner?.actingCaptain()?.username ?: winner?.username ?: other(seat).username} won the toss and is choosing."
            }
        } else {
            val batting = battingSeat(s) === seat
            val bowlSeat = bowlingSeat(s)
            v["role"] = if (batting) "batting" else "bowling"
            v["innings"] = s.currentInnings
            v["score"] = mapOf("runs" to s.score.runs, "wickets" to s.score.wickets, "overs" to s.score.overs, "balls" to s.score.balls)
            v["oversLimit"] = s.oversLimit
            v["target"] = s.target
            // Patch 222: the Super Over, worded by the phone from the ordinary match's own lines (logic/SuperOver.kt).
            if (s.superOverRound > 0) {
                v["superOverRound"] = s.superOverRound
                if (s.superOverResults.isNotEmpty()) {
                    v["superOverResults"] = s.superOverResults.map {
                        mapOf(
                            "round" to it.round,
                            "firstBattingTeam" to it.firstBattingTeamName, "firstRuns" to it.firstRuns, "firstWickets" to it.firstWickets,
                            "secondBattingTeam" to it.secondBattingTeamName, "secondRuns" to it.secondRuns, "secondWickets" to it.secondWickets
                        )
                    }
                }
            }
            v["battingTeam"] = s.battingTeam.name
            v["bowlingTeam"] = s.bowlingTeam.name
            v["striker"] = s.currentBatsmen.first.name
            v["strikerId"] = s.currentBatsmen.first.id
            v["nonStriker"] = s.currentBatsmen.second.name
            // Patch 426: the striker's id was here and the non-striker's was not, so a phone could not tell which of the two batsmen on its screen was which
            // man after a pick. Additive: nothing that reads "nonStriker" changes.
            v["nonStrikerId"] = s.currentBatsmen.second.id
            v["bowler"] = mapOf(
                "id" to s.currentBowler.id, "name" to s.currentBowler.name,
                "style" to s.currentBowler.bowlingStyle.name, "rating" to s.currentBowler.bowlingRating
            )
            v["freeHit"] = s.freeHit
            // Patch 226: the ordinary match's own warning about an illegal field, which it shows on the match screen until the field is fixed ("Your field is illegal. ...
            // Every delivery will be a no-ball until it is fixed."). Only the fielding side sees it, as offline only the bowling user does.
            if (!batting) {
                val powerplay = engine { FieldingSystem.isRestrictedBall(s, s.score.overs * 6 + s.score.balls) }
                if (!engine { FieldingSystem.isFieldLegal(s.fieldPlacements, powerplay) }) {
                    engine { FieldingSystem.getIllegalFieldReason(s.fieldPlacements, powerplay) }?.let { v["fieldIllegal"] = it }
                }
            }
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
            v["recent"] = recent.takeLast(12)
            // Patch 235: the bowling side's own delivery, said to him after the ball, in an ordinary match's words.
            if (!batting && lastDeliveryForBowler.isNotEmpty() && lastDeliveryBy == seat.userId) {
                v["yourDelivery"] = lastDeliveryForBowler
            }
            // Patch 231/232: the ordinary match's bowler list and figures (ui/match/SelectionScreens.kt BowlerSelectionScreen, filled from MatchSimulation.bowlerChoices), sent
            // for the screen an over opens on and again for the optional change an ordinary match offers until the over's first ball (MatchStateMachine.canChangeBowler).
            if (!batting && (phase == Phase.BOWLER || engine { MatchStateMachine.canChangeBowler(s) })) {
                val choices = engine { MatchSimulation.bowlerChoices(s) }
                // Patch 428: the reason a bowler is not on the list, so the list is never a silent omission. The ordinary match says the same sentences.
                v["bowlerNotes"] = engine { MatchSimulation.bowlerNotes(s) }
                v["bowlerOptions"] = choices.map { p ->
                    val st = s.currentInningsData.bowlerStats.firstOrNull { it.playerId == p.id }
                    mapOf(
                        "id" to p.id, "name" to p.name, "role" to p.role.name, "style" to p.bowlingStyle.name,
                        "battingRating" to p.battingRating, "bowlingRating" to p.bowlingRating, "fieldingRating" to p.fieldingRating,
                        "staminaPercent" to StaminaSystem.percent(StaminaSystem.bowlerStamina(s, p)),
                        "overs" to (st?.overs ?: 0), "balls" to (st?.balls ?: 0), "maidens" to (st?.maidens ?: 0),
                        "runsConceded" to (st?.runsConceded ?: 0), "wickets" to (st?.wickets ?: 0), "economy" to (st?.economy ?: 0.0),
                        "wides" to (st?.wides ?: 0), "noBalls" to (st?.noBalls ?: 0)
                    )
                }
                v["bowlerTitle"] = if (s.currentInningsData.totalBalls == 0 && s.currentInningsData.totalOvers == 0) {
                    "Select your opening bowler"
                } else {
                    "Select your next bowler"
                }
                v["maxOversPerBowler"] = MatchStateMachine.maxOversFor(s)
                v["canChangeBowler"] = engine { MatchStateMachine.canChangeBowler(s) }
            }
            when (phase) {
                Phase.PICK -> {
                    // Patch 234: the batting side's own pick, on the ordinary match's own screens: his openers at the start of an innings, or the batter in after a wicket.
                    // Patch 538: the side's captain makes it.
                    val pick = pendingPick
                    yourTurn = mine(pick?.member)
                    if (yourTurn && pick != null) {
                        val who = if (pick.kind == "openers") s.battingTeam.players else MatchStateMachine.getAvailableBatsmen(s)
                        val pv = LinkedHashMap<String, Any?>()
                        pv["kind"] = pick.kind
                        pv["players"] = who.map { p ->
                            mapOf(
                                "id" to p.id, "name" to p.name, "role" to p.role.name, "style" to p.bowlingStyle.name,
                                "battingRating" to p.battingRating, "bowlingRating" to p.bowlingRating, "fieldingRating" to p.fieldingRating
                            )
                        }
                        pick.dismissal?.let { d ->
                            pv["dismissal"] = mapOf(
                                "playerId" to d.playerId, "playerName" to d.playerName, "runs" to d.runs, "ballsFaced" to d.ballsFaced,
                                "type" to d.dismissalType.name, "dismissedBy" to d.dismissedBy, "caughtBy" to d.caughtBy, "caughtAt" to d.caughtAt
                            )
                        }
                        v["pick"] = pv
                        prompt = ""
                    } else {
                        prompt = "${pick?.member?.username ?: battingSeat(s).username} is choosing ${if (pick?.kind == "openers") "his openers" else "the next batter"}."
                    }
                }
                Phase.BOWLER -> {
                    // Patch 538: the bowling side's captain chooses the bowler; the man who bowls it is whoever controls him.
                    yourTurn = bowlingCaptain(s)?.userId == me.userId
                    if (yourTurn) {
                        // Patch 231: the ordinary match's own list and figures (ui/match/SelectionScreens.kt BowlerSelectionScreen, filled from MatchSimulation.bowlerChoices),
                        // so the online over opens on the same screen with the same rows instead of a row of buttons in the middle of the match screen.
                        val choices = engine { MatchSimulation.bowlerChoices(s) }
                        v["bowlerNotes"] = engine { MatchSimulation.bowlerNotes(s) }
                        v["bowlerOptions"] = choices.map { p ->
                            val st = s.currentInningsData.bowlerStats.firstOrNull { it.playerId == p.id }
                            mapOf(
                                "id" to p.id, "name" to p.name, "role" to p.role.name, "style" to p.bowlingStyle.name,
                                "battingRating" to p.battingRating, "bowlingRating" to p.bowlingRating, "fieldingRating" to p.fieldingRating,
                                "staminaPercent" to StaminaSystem.percent(StaminaSystem.bowlerStamina(s, p)),
                                "overs" to (st?.overs ?: 0), "balls" to (st?.balls ?: 0), "maidens" to (st?.maidens ?: 0),
                                "runsConceded" to (st?.runsConceded ?: 0), "wickets" to (st?.wickets ?: 0), "economy" to (st?.economy ?: 0.0),
                                "wides" to (st?.wides ?: 0), "noBalls" to (st?.noBalls ?: 0)
                            )
                        }
                        prompt = "Over ${s.score.overs + 1}. Choose who bowls it."
                    } else {
                        prompt = "${bowlingCaptain(s)?.username ?: bowlSeat.username} is choosing the bowler for over ${s.score.overs + 1}."
                    }
                }
                Phase.DELIVERY -> {
                    // Patch 538: the over belongs to whoever controls the bowler.
                    yourTurn = bowlerOwner(s)?.userId == me.userId
                    if (yourTurn) {
                        v["variations"] = BowlingSystem.getVariationOptions(s.currentBowler.bowlingStyle).map {
                            mapOf("value" to it.value.name, "label" to it.label, "minSpeed" to it.speedRangeKmh.min, "maxSpeed" to it.speedRangeKmh.max)
                        }
                        prompt = "Your turn to bowl, ${s.currentBowler.name}."
                    } else {
                        prompt = "Waiting for ${bowlerOwner(s)?.username ?: bowlSeat.username} to bowl."
                    }
                }
                Phase.SHOT, Phase.TAP -> {
                    // Patch 538: the ball belongs to whoever controls the striker.
                    yourTurn = strikerOwner(s)?.userId == me.userId
                    val d = pendingBowling
                    if (d != null && yourTurn) {
                        v["delivery"] = mapOf(
                            "summary" to deliverySummary(d), "line" to d.line.name, "length" to BowlingSystem.lengthLabel(d.actualLength), "actualLength" to (d.actualLength as Enum<*>).name,
                            "variation" to d.variation.name, "angle" to d.angle.name, "speedKmh" to d.speedKmh, "swing" to d.swingType.name,
                            "noBall" to (d.calledNoBall || d.forcedNoBall), "freeHit" to s.freeHit
                        )
                    }
                    if (phase == Phase.TAP && yourTurn) {
                        v["timer"] = mapOf("leadInMs" to leadInMs, "intervalMs" to intervalMs, "pulses" to PULSES)
                    }
                    prompt = if (!yourTurn) {
                        "Waiting for ${strikerOwner(s)?.username ?: battingSeat(s).username} to play."
                    } else if (phase == Phase.SHOT) {
                        "${if (d != null) "Delivery: " + deliverySummary(d) + ". " else ""}Choose your shot."
                    } else {
                        "Tap on the fifth buzz."
                    }
                }
                Phase.FIELD_REVIEW -> {
                    val q = pendingFieldReview
                    if (q != null) {
                        yourTurn = mine(q.member)
                        // Patch 280: both phones watch this review. The third umpire's verdict and the facts the screen reads are the public part of it, so the
                        // side that is not deciding is given the same screen instead of an empty one. Only the hidden truth, whether he was really out, stays
                        // with the side that is deciding, and the screen does not use it at all when it already has the server's verdict.
                        val fr = LinkedHashMap<String, Any?>()
                        fr["kind"] = q.kind.name
                        fr["batterName"] = q.before.currentBatsmen.first.name
                        fr["bowlerName"] = q.before.currentBowler.name
                        fr["teamName"] = q.before.bowlingTeam.name
                        fr["reviewsRemaining"] = q.reviewsLeft
                        fr["qualityTier"] = q.tier?.name
                        fr["youReviewing"] = yourTurn
                        // Patch 494: the verdict, and the hidden truth behind it, are withheld from the side that has to decide until it has decided. Whether the
                        // batter was really out is the whole answer to "should I review", and it used to be sent with the question.
                        if (q.answered != null || !yourTurn) {
                            fr["verdict"] = q.verdict.name
                            if (yourTurn) fr["truthOut"] = q.truthOut
                        }
                        // Patch 418: the answer, for the phone that is only watching. It has nothing to roll and no answer to give, so it waits for
                        // this and then plays exactly what the deciding phone plays. "waiting" until somebody has answered, then "yes" or "no".
                        fr["answered"] = answerState(q.answered)
                        v["fieldReview"] = fr
                        prompt = when {
                            q.answered != null -> ""
                            yourTurn -> "The umpire says not out. Review it, or let it go?"
                            else -> "${q.member?.username ?: q.seat.username} is deciding whether to review." 
                        }
                    }
                }
                Phase.FIELDING -> {
                    val q = pendingFielding
                    if (q != null) {
                        // Patch 538: the chance goes to whoever controls the fielder it came to, and nobody else is asked for it.
                        yourTurn = mine(q.member)
                        if (yourTurn) v["fielding"] = chanceJson(q.chance)
                        prompt = if (yourTurn) {
                            "${q.chance.fielderName} goes for it. Take it."
                        } else {
                            "${q.member?.username ?: q.seat.username} is fielding."
                        }
                    }
                }
                Phase.APPEAL -> {
                    val q = pendingAppeal
                    if (q != null) {
                        yourTurn = mine(q.member)
                        // Patch 281: an appeal is watched by both sides, as it is in an ordinary match, where the batting side sits on this screen while the fielding
                        // side decides whether to appeal. So the umpire's answer goes to both phones here too, and only the asking side is given the choice.
                        val appealView = LinkedHashMap<String, Any?>()
                        appealView["kind"] = q.kind.name
                        appealView["bowlerName"] = q.bowlerName
                        appealView["batterName"] = q.batterName
                        appealView["caughtBehind"] = q.caughtBehind
                        appealView["youAppeal"] = yourTurn
                        // Patch 494: the umpire's answer is withheld from the side that has to decide whether to appeal until it has decided. It used to be sent
                        // with the question, so a phone could read it before answering and appeal only when the umpire was going to give it out. The side that is
                        // only watching still gets it at once: it has no answer to give and its screen is the same screen.
                        if (q.answered != null || !yourTurn) appealView["umpireOut"] = q.umpireOut
                        v["appeal"] = appealView
                        prompt = if (yourTurn) {
                            "${q.bowlerName} to ${q.batterName}. Appeal, or let it go."
                        } else {
                            "${q.member?.username ?: q.seat.username} is appealing."
                        }
                    }
                }
                Phase.REVIEW -> {
                    val q = pendingReview
                    if (q != null) {
                        yourTurn = mine(q.member)
                        val reviewView = LinkedHashMap<String, Any?>()
                        reviewView["kind"] = q.drsCase.dismissalType.name
                        reviewView["batterName"] = q.drsCase.batterName
                        reviewView["bowlerName"] = q.drsCase.bowlerName
                        reviewView["caughtBehind"] = q.drsCase.caughtBehind
                        reviewView["reviewsRemaining"] = q.reviewsLeft
                        reviewView["timingTier"] = q.drsCase.timingTier.name
                        reviewView["nextBatsmanNeeded"] = q.nextBatsmanNeeded
                        reviewView["youReview"] = yourTurn
                        // Patch 418: the same as the fielding side's review. The watching phone used to roll its own answer here - a coin flip against a
                        // review it had no facts for - so it announced "No review." over a review that was really happening and never played the report.
                        reviewView["answered"] = answerState(q.answered)
                        // Patch 280: the side that is deciding, so the phone that is only watching names that side and not its own.
                        reviewView["reviewingTeam"] = q.seat.matchTeam.name
                        // Patch 280: the third umpire's answer goes to both phones, not only to the side that is deciding. The whole point of a review is that both
                        // sides watch it, and an online opponent used to sit on a match screen with nothing on it while it played out. Nothing is given away: the side
                        // that is not deciding has no answer to give.
                        // Patch 494: the side that IS deciding is given it only once it has answered. It used to be sent with the question, so a phone could read the
                        // third umpire's verdict before deciding whether to ask for the review. The watching phone still gets it at once, and its screen is the same screen.
                        if (q.answered != null || !yourTurn) {
                            reviewView["verdict"] = q.report.verdict.name
                            reviewView["noBall"] = q.report.noBall
                            reviewView["headline"] = q.report.headline
                            reviewView["explanation"] = q.report.explanation
                            reviewView["steps"] = q.report.steps.map { st ->
                                mapOf("atMs" to st.atMs, "title" to st.title, "detail" to st.detail, "spoken" to st.spoken)
                            }
                        }
                        v["review"] = reviewView
                        prompt = when {
                            q.answered != null -> ""
                            yourTurn -> "${q.drsCase.batterName} is given out. Review, or let it go?"
                            else -> "${q.member?.username ?: q.seat.username} is deciding whether to review." 
                        }
                    }
                }
                // Patch 224: the ball is worth runs and he is deciding them. The chance goes only to the batter; the other side is told it is waiting, with the clock.
                // Patch 493: and the page's step goes with it - the line to say, whether the page is over, and the server's own count of the runs and overthrows -
                // because the phone no longer works any of it out for itself.
                Phase.RUN -> {
                    val q = pendingRun
                    if (q != null) {
                        yourTurn = mine(q.member)
                        if (yourTurn) {
                            v["run"] = runChanceJson(q.chance)
                            v["runStep"] = mapOf(
                                "n" to q.step, "said" to q.said, "over" to q.over,
                                "runs" to q.runs, "overthrows" to q.overthrows, "overLeft" to q.overLeft
                            )
                        }
                        // Patch 359: the batter never hears this (the run page speaks for itself, patch 351), so it is written for the side that is waiting.
                        prompt = if (yourTurn) "Run, or stay?" else "${q.member?.username ?: q.seat.username} is deciding whether to run."
                    }
                }
                // Patch 222: naming the Super Over side. Each side sees its own eligible players and nothing of the other side's choice, which is what an ordinary match shows him.
                Phase.SUPER_OVER -> {
                    // Patch 538: every phone sees the Super Over page, but naming the team is the captain's.
                    yourTurn = iAmCaptain
                    val firstSeat = if (s.superOverFirstBattingId == seatA.matchTeam.id) seatA else seatB
                    v["superOver"] = mapOf(
                        "round" to s.superOverRound,
                        "announce" to SuperOver.tieAnnouncement(s),
                        "intro" to SuperOver.introLines(s),
                        "firstBatting" to (if (firstSeat === seat) "your side" else firstSeat.username),
                        "batters" to engine { SuperOver.eligibleBattersFor(seat.matchTeam, s.superOverUsedIds) }.map {
                            mapOf("id" to it.id, "name" to it.name, "battingRating" to it.battingRating, "bowlingRating" to it.bowlingRating)
                        },
                        "bowlers" to engine { SuperOver.eligibleBowlersFor(seat.matchTeam, s.superOverUsedIds) }.map {
                            mapOf(
                                "id" to it.id, "name" to it.name, "bowlingRating" to it.bowlingRating,
                                "bowlingStyle" to it.bowlingStyle.name
                            )
                        },
                        "chosen" to superOverNominations.containsKey(seat.userId)
                    )
                    prompt = "Super Over. Name three batters in batting order, and one bowler."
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
            // Patch 538: a hold is read by every person on both sides, so it stays up until each of them has carried on.
            yourTurn = !holdDone.contains(me.userId)
            prompt = hold.title + " " + hold.lines.joinToString(" ")
        }
        // Patch 519: the newest few lines of the chat, so the other player's message is said as it arrives rather than when the chat is opened. The whole
        // conversation is fetched once, when the chat page opens (GET /api/match/chat), so this stays small.
        v["chat"] = chatTail(seat, me)
        // Patch 543: whether this phone has a side to speak to. One person on his own has no side room, and the phone does not offer one.
        v["sideChat"] = seat.members.size > 1
        // Patch 533: the players can see who is watching, which is his call of 21 December and the reverse of what patch 531 shipped. The count is what the ping is
        // followed by, and the names are the menu's own entry; both are read out by the phone rather than shown as a list on the screen.
        v["watching"] = watchers.size
        v["watchers"] = watchers.map { it.username }
        // Patch 538: who is on each side, which player each of them controls, and whether this phone is the captain's. The phone says this out; it is what
        // makes a side of several people a team rather than a crowd.
        v["youAreCaptain"] = iAmCaptain
        v["yourSide"] = seat.members.map { m ->
            mapOf(
                "name" to m.username, "you" to (m.userId == me.userId), "captain" to (seat.actingCaptain()?.userId == m.userId),
                "away" to m.away, "left" to m.left, "players" to m.owns.toList()
            )
        }
        v["otherSide"] = opp.members.map { m ->
            mapOf("name" to m.username, "captain" to (opp.actingCaptain()?.userId == m.userId), "away" to m.away)
        }
        v["yourTurn"] = yourTurn
        v["prompt"] = prompt
        v
    }

    /**
     * Patch 492: whether a ball has been bowled and is not yet counted. The field is frozen for these phases, because a ball is played out against whatever field is set
     * at the moment the batter plays it, so a field changed in between is a ball played against a field the batter was never told about.
     */
    private fun ballInPlay(): Boolean = when (phase) {
        Phase.SHOT, Phase.TAP, Phase.RUN, Phase.FIELDING, Phase.APPEAL, Phase.REVIEW, Phase.FIELD_REVIEW -> true
        else -> false
    }

    /**
     * The field is the bowling side's own (patch 203). A person sets it the way an ordinary match lets its captain set it, with the same screen and the same checks, and the
     * server keeps what he sends with MatchStateMachine.setFieldPlacements. The engine's own rule then applies: an illegal arrangement is accepted, and every delivery is a
     * no-ball until it is fixed (FieldingSystem.isFieldLegal / getIllegalFieldReason), which is exactly what the ordinary match does.
     */
    fun setField(seat: Seat, b: MatchBody, by: Long = seat.userId): ActionResult = synchronized(lock) {
        touch(seat, by)
        val cur = state ?: return@synchronized bad("not_now", "The match has not started.")
        if (phase == Phase.FINISHED) return@synchronized bad("not_now", "The match is over.")
        // Patch 492: the field can only be set between balls. The bowling side's menu offers the field page in every phase, so a field could be sent after the
        // delivery and before the batter played, and the ball would then be played against a field he had never been told about; and it could be sent while an
        // appeal, a review, a run or a fielding chance was being settled, which is a ball that has already been played. A refusal is spoken on the field page.
        if (ballInPlay()) {
            return@synchronized bad("not_now", "The field can only be set between balls. It cannot be changed while a ball is being played.")
        }
        if (seat !== bowlingSeat(cur)) return@synchronized bad("not_your_turn", "You are not the fielding side.")
        // Patch 538: the field is the captain's, as it is for a side of one person.
        if (seat.actingCaptain()?.userId != by) return@synchronized bad("not_your_turn", "Only the captain sets the field.")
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
        bump()
        good(
            mapOf(
                "legal" to legal,
                "reason" to reason,
                "message" to if (legal) {
                    "Field set. This arrangement is legal."
                } else {
                    // Patch 359: "no ball", as the rest of the game says it.
                    "Field set, but it is illegal. ${reason.orEmpty()} Every delivery will be a no ball until it is fixed."
                }
            )
        )
    }

    // ------------------------------------------------------------ the scorecard and Match info (patch 201)

    /**
     * The scorecard, for the online match's own Scorecard page: both innings so far with the batting and bowling figures the engine already keeps, the extras and the fall
     * of wickets. Plain data only; the phone words it with the same code an ordinary match's scorecard uses, so both read the same.
     */
    fun card(seat: Seat?): Map<String, Any?> = synchronized(lock) {
        // Patch 531: a watcher is nobody's side, so the page is built from the match rather than from a seat.
        seat?.let { touch(it) }
        val v = LinkedHashMap<String, Any?>()
        v["ok"] = true
        v["matchId"] = id
        v["you"] = seat?.username ?: "a watcher"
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
            // Patch 222: the Super Over's rounds, so the phone's scorecard text can carry the section an ordinary one carries (ScorecardText's SUPER OVER section).
            if (s.superOverRound > 0) {
                v["superOverRound"] = s.superOverRound
                v["superOverResults"] = s.superOverResults.map {
                    mapOf(
                        "round" to it.round,
                        "firstBattingTeam" to it.firstBattingTeamName, "firstRuns" to it.firstRuns, "firstWickets" to it.firstWickets,
                        "secondBattingTeam" to it.secondBattingTeamName, "secondRuns" to it.secondRuns, "secondWickets" to it.secondWickets
                    )
                }
            }
        }
        v["innings"] = innings
        v
    }

    /**
     * Match info, for the online match's own Match info page: the two sides and their elevens, the ground and its pitch, the toss and the weather this match was given.
     * The weather is the engine's own snapshot, so it is a real fact about the match; rain is off in an online match (see begin), and the view says so rather than
     * showing a chance of rain that can never happen.
     */
    fun info(seat: Seat?): Map<String, Any?> = synchronized(lock) {
        // Patch 531: the same page for a watcher, built from the match rather than from a seat.
        seat?.let { touch(it) }
        val v = LinkedHashMap<String, Any?>()
        v["ok"] = true
        v["matchId"] = id
        v["you"] = seat?.username ?: "a watcher"
        v["format"] = formatKey
        // Patch 531: a watcher has no opponent, so the page never says "your opponent" to one; it names both sides and the people playing them.
        if (seat != null) v["opponentIsComputer"] = other(seat).bot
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
            "climate" to stadium.climate.description,
            // Patch 662: whose ground this is, said on Match info where the ground is, or nothing when the server drew the ground itself.
            "host" to stadiumHostName
        )
        v["teams"] = if (seat != null) {
            listOf(teamJson(seat), teamJson(other(seat)))
        } else {
            listOf(teamJsonOf(seatA.matchTeam, seatA.username, seatA.bot), teamJsonOf(seatB.matchTeam, seatB.username, seatB.bot))
        }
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
        v["youCall"] = seat != null && tossCallerSeat === seat
        tossCall?.let { v["tossCall"] = if (it == CoinSide.HEADS) "heads" else "tails" }
        tossCoin?.let { v["tossCoin"] = if (it == CoinSide.HEADS) "heads" else "tails" }
        tossWinnerSeat?.let {
            v["tossWinner"] = it.username
            v["youWonToss"] = seat != null && it === seat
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
    private fun teamJson(seat: Seat): Map<String, Any?> = teamJsonOf(seat.matchTeam, seat.username, seat.bot)

    /** Patch 531: one side of the match, from the facts rather than from a seat, so a watcher's Match info is the page a player's is. */
    private fun teamJsonOf(t: Team, who: String, computer: Boolean): Map<String, Any?> {
        val players = t.players.map { p -> mapOf("id" to p.id, "name" to p.name, "role" to p.role.name) }
        val v = LinkedHashMap<String, Any?>()
        v["name"] = t.name
        v["player"] = who
        v["computer"] = computer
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
