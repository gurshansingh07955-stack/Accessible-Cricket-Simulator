package com.cricketsim.logic

import kotlin.random.Random

/**
 * The Decision Review System (DRS). NEW to the Android game — not a port
 * of anything in the web app. Pure Kotlin, no Android dependencies, so
 * every rule here can be read and tested without Compose. The screen that
 * shows a review is DrsScreens.kt; the wiring around a ball is in
 * MatchScreen.kt; the "not out instead" replay of a ball is
 * MatchSimulation.overturnDismissal. See DRS_NOTES.md for the design.
 *
 * WHAT CAN BE REVIEWED. Only a dismissal of the BATTER, and only LBW,
 * run out and stumped — exactly the three the game's rules allow. Run out
 * and stumped are not in the game yet (DismissalType is currently just
 * BOWLED / CAUGHT / LBW), so reviewable types are matched BY NAME (see
 * isReviewable): the day DismissalType gains RUN_OUT and STUMPED, they are
 * reviewable with no change here, and each already has its own tracking
 * sequence below. Bowled and caught are never reviewable.
 *
 * REAL-CRICKET REVIEW COUNT (T20): two reviews per innings for the batting
 * side. A review is LOST only when the decision stands outright. It is KEPT
 * when the decision is overturned, and also when it stays "out" only
 * because of Umpire's Call (a marginal ball-tracking result, LBW only), as
 * in the real game. The count is `MatchState.drsReviewsUsed` and resets at
 * the start of each innings (MatchStateMachine.switchInnings).
 *
 * WHO DECIDES WHAT, AND HOW LONG THEY HAVE:
 * - The user, when their own batter is out, has USER_DECISION_WINDOW_MS
 *   (10 seconds) to ask for a review; if the time runs out the decision
 *   simply stands and no review is used.
 * - The AI takes a random 1.5 to just-under-5 seconds to decide whether to
 *   review (AI_DECISION_MIN_MS / AI_DECISION_LIMIT_MS), whether it ends up
 *   asking or not, so it feels like a real decision.
 * - Once a review is asked for, by either side, the review itself always
 *   takes REVIEW_DURATION_MS (10 seconds).
 *
 * SURVIVAL — THE BATTER'S TIMING, NOT THE BALL. The chance the dismissal
 * is overturned depends ONLY on how well the BATTER timed the shot
 * (BattingDecision.timingTier), never on the bowler's ball quality: see
 * survivalChance. The same table applies to the AI's batters, using the
 * timing tier the AI's own batting decision produced for that ball.
 */

/** How a review ended. Only OVERTURNED lets the batter continue. */
enum class DrsVerdict {
    /** The dismissal is reversed: the batter is not out. The review is kept. */
    OVERTURNED,

    /** Ball tracking is marginal, so the on-field "out" stands — but the review is KEPT. LBW only. */
    UMPIRES_CALL,

    /** The on-field "out" stands outright. The review is LOST. */
    STANDS
}

/**
 * One line of the review as it plays out. `atMs` is when it appears (from
 * the start of the 10-second review), `title` and `detail` are what is
 * shown, and `spoken` is a deliberately SHORT version for the screen
 * reader / voice: steps arrive 1.5 seconds apart, and speech that is
 * longer than a few words would fall behind the screen.
 */
data class DrsStep(val atMs: Long, val title: String, val detail: String, val spoken: String)

/** Everything the review needs to know about the ball that is being reviewed. */
data class DrsCase(
    val reviewingTeamName: String,
    val batterName: String,
    val bowlerName: String,
    val dismissalType: DismissalType,
    // The delivery, for the tracking details. Null only if unknown.
    val delivery: ResolvedBowlingDecision?,
    // The BATTER's timing tier on that shot — this alone drives survival.
    val timingTier: BowlingQualityTier,
    // Patch 142: how keen the computer is to review depends on the batter's score and rating and on the state of the match (UmpireDecisions).
    val batterRuns: Int = 0,
    val batterRating: Int = 50,
    val situation: Double = 0.0,
    // Patch 142: the dismissal is a catch behind the stumps (an edge to the keeper), reviewed by UltraEdge.
    val caughtBehind: Boolean = false
)

/** The full, already-decided result of a review, and the steps that reveal it. */
data class DrsReport(
    val verdict: DrsVerdict,
    val steps: List<DrsStep>,
    val headline: String,
    val explanation: String,
    // Patch 173: the third umpire found the bowler overstepped. The verdict is then OVERTURNED and the ball is a no ball (a free hit follows).
    val noBall: Boolean = false
)

object DrsSystem {

    /** How long the user has to ask for a review after their batter is given out. */
    const val USER_DECISION_WINDOW_MS = 10_000L

    /** The AI decides in at least this long... */
    const val AI_DECISION_MIN_MS = 1_500L

    /** ...and always strictly UNDER this (exclusive upper bound: 5 seconds). */
    const val AI_DECISION_LIMIT_MS = 5_000L

    /** Every review, whoever asks for it, plays out over exactly this long. */
    const val REVIEW_DURATION_MS = 10_000L

    // Seven steps 1.5 seconds apart: the last appears at 9.0s, so there is
    // a full second between it and the verdict at 10.0s.
    private const val STEP_INTERVAL_MS = 1_500L

    /**
     * Of the reviews that do NOT overturn the decision, the share that
     * come back as Umpire's Call (decision stands, review kept) instead of
     * a plain "decision stands" (review lost). LBW only. Set to 0.0 to
     * turn Umpire's Call off entirely.
     */
    const val UMPIRES_CALL_SHARE = 0.25

    /**
     * Patch 173: the chance, ultra rare, that the third umpire's no-ball check finds the front foot over the line. A no ball cannot be out LBW, caught or stumped, so
     * the batter is not out, the ball counts as a no ball (one run, not a legal ball) and the next ball is a free hit. A run out can stand on a no ball, so it is
     * never rolled for one. Set to 0.0 to make every reviewed delivery legal again.
     */
    const val NO_BALL_CHANCE = 0.015

    /**
     * Patch 176: the chance that a catch behind the stumps which a review would have upheld turns out NOT to be a clean catch: the edge is real, but the ball bounced before it
     * reached the keeper, touched the ground as he took it, or slipped out of his gloves. The decision is then overturned (not out). It applies to the batter's review of an out
     * and to the fielding side's review of a not out (where the not out then stands). Set to 0.0 to make every catch clean again.
     */
    const val NOT_CLEAN_CATCH_CHANCE = 0.12

    /** One way a catch behind the stumps can fail: what the screen shows, what the third umpire says (exactly one of UmpireLines.THIRD), and the explanation. */
    class CatchFault(val detail: String, val spoken: String, val explanation: String)

    val CATCH_FAULTS: List<CatchFault> = listOf(
        CatchFault(
            "The ball bounced before it reached the keeper.",
            "Checking the catch. The ball bounced before it reached the keeper.",
            "The ball bounced before the keeper took it, so it is not a catch."
        ),
        CatchFault(
            "The ball touched the ground as the keeper took it.",
            "Checking the catch. The ball touched the ground as the keeper took it.",
            "The ball touched the ground as the keeper took it, so it is not a fair catch."
        ),
        CatchFault(
            "The ball slipped out of the keeper's gloves and hit the ground.",
            "Checking the catch. The ball slipped out of the keeper's gloves and touched the ground.",
            "The keeper did not hold the ball, so it is not a catch."
        )
    )

    // AI appetite for a review: 0.15 plus the batter's survival chance
    // (so a well-timed shot feels more "hard done by"), capped, and
    // cut down when it is down to its last review.
    private const val AI_REQUEST_BASE = 0.15
    private const val AI_REQUEST_CAP = 0.9
    private const val AI_LAST_REVIEW_FACTOR = 0.7

    // --- What is reviewable ---

    private enum class Kind { LBW, RUN_OUT, STUMPED }

    // Matched by NAME so DismissalType.RUN_OUT / STUMPED work the moment
    // they are added to the enum, with no edit here. A few spellings are
    // accepted so the future entry names don't have to match exactly.
    private fun kindOf(type: DismissalType): Kind? = when (type.name.uppercase()) {
        "LBW" -> Kind.LBW
        "RUN_OUT", "RUNOUT" -> Kind.RUN_OUT
        "STUMPED", "STUMP_OUT", "STUMPING" -> Kind.STUMPED
        else -> null
    }

    /** True for LBW, run out and stumped — the only dismissals that can be reviewed. */
    fun isReviewable(type: DismissalType?): Boolean = type != null && kindOf(type) != null

    // --- Review count ---

    /** Reviews per innings for the batting side: 2 in T20 (and ODI), 3 in a Test, as in real cricket. */
    fun reviewsPerInnings(format: MatchFormat): Int = when (format) {
        MatchFormat.T20 -> 2
        MatchFormat.ODI -> 2
        MatchFormat.T10 -> 1
        MatchFormat.FIVE_OVERS -> 1
        MatchFormat.ONE_OVER -> 1
        MatchFormat.TEST -> 3
    }

    /** How many reviews the side currently batting has left this innings. */
    fun reviewsRemaining(state: MatchState): Int =
        ((state.rules?.drsReviews ?: reviewsPerInnings(state.format)) - state.drsReviewsUsed).coerceAtLeast(0)

    /** How many reviews the side currently FIELDING has left this innings (of a not out decision), patch 142: the same allowance as the batting side. */
    fun fieldingReviewsRemaining(state: MatchState): Int =
        ((state.rules?.drsReviews ?: reviewsPerInnings(state.format)) - state.drsFieldingReviewsUsed).coerceAtLeast(0)

    /** "2 reviews", or "unlimited reviews" when a custom tournament allows as many as the team likes. */
    fun reviewsText(n: Int): String =
        if (n >= CustomTournamentDef.UNLIMITED_REVIEWS / 2) "unlimited reviews" else if (n == 1) "1 review" else "$n reviews"

    // --- Survival, by the BATTER's timing ---

    /**
     * The chance a reviewed dismissal is overturned, from how well the
     * batter timed the shot: Perfect 70%, Ideal 60%, Good 50%, Bad 35%,
     * Very Bad 25%. Takes the BATTING timing tier (BattingDecision
     * .timingTier) — deliberately not the bowling quality tier, which
     * shares the same enum type but measures a different thing.
     */
    fun survivalChance(timingTier: BowlingQualityTier): Double = when (timingTier) {
        BowlingQualityTier.PERFECT -> 0.70
        BowlingQualityTier.IDEAL -> 0.60
        BowlingQualityTier.GOOD -> 0.50
        BowlingQualityTier.BAD -> 0.35
        BowlingQualityTier.VERY_BAD -> 0.25
    }

    /** A plain word for a timing tier, for spoken lines ("Your timing was perfect"). */
    fun timingWord(timingTier: BowlingQualityTier): String = when (timingTier) {
        BowlingQualityTier.PERFECT -> "perfect"
        BowlingQualityTier.IDEAL -> "ideal"
        BowlingQualityTier.GOOD -> "good"
        BowlingQualityTier.BAD -> "bad"
        BowlingQualityTier.VERY_BAD -> "very bad"
    }

    /** The spoken name of the dismissal under review (patch 142): a catch behind the stumps is "caught behind", not just "caught". */
    fun labelFor(drsCase: DrsCase): String = if (drsCase.caughtBehind) "caught behind" else dismissalLabel(drsCase.dismissalType)

    /** A short spoken name for a dismissal: "LBW", "run out", "stumped". */
    fun dismissalLabel(type: DismissalType): String = when (kindOf(type)) {
        Kind.LBW -> "LBW"
        Kind.RUN_OUT -> "run out"
        Kind.STUMPED -> "stumped"
        null -> type.name.lowercase().replace('_', ' ')
    }

    /** The commentary for a ball whose dismissal was reversed on review. */
    fun overturnedCommentary(type: DismissalType, batterName: String, caughtBehind: Boolean = false): String =
        "Not out! The ${if (caughtBehind) "caught behind" else dismissalLabel(type)} decision against $batterName is overturned on review."

    // --- The AI ---

    /** How likely the AI is to ask for a review, given its batter's timing and reviews left. */
    fun aiRequestChance(timingTier: BowlingQualityTier, reviewsRemaining: Int): Double {
        if (reviewsRemaining <= 0) return 0.0
        val base = (AI_REQUEST_BASE + survivalChance(timingTier)).coerceAtMost(AI_REQUEST_CAP)
        return if (reviewsRemaining == 1) base * AI_LAST_REVIEW_FACTOR else base
    }

    fun aiWantsReview(timingTier: BowlingQualityTier, reviewsRemaining: Int, rng: Random = Random.Default): Boolean =
        rng.nextDouble() < aiRequestChance(timingTier, reviewsRemaining)

    /** How long the AI takes to decide: 1.5s up to, but never reaching, 5s. */
    fun aiDecisionDelayMs(rng: Random = Random.Default): Long =
        rng.nextLong(AI_DECISION_MIN_MS, AI_DECISION_LIMIT_MS)

    // --- Rolling and describing a review ---

    /** The single dice roll: survive by timing, else Umpire's Call (LBW only) or the decision stands. */
    fun rollVerdict(type: DismissalType, timingTier: BowlingQualityTier, rng: Random = Random.Default): DrsVerdict {
        if (rng.nextDouble() < survivalChance(timingTier)) return DrsVerdict.OVERTURNED
        val umpiresCallPossible = kindOf(type) == Kind.LBW
        return if (umpiresCallPossible && rng.nextDouble() < UMPIRES_CALL_SHARE) DrsVerdict.UMPIRES_CALL else DrsVerdict.STANDS
    }

    fun headline(verdict: DrsVerdict): String = when (verdict) {
        DrsVerdict.OVERTURNED -> "Not out. Decision overturned."
        DrsVerdict.UMPIRES_CALL -> "Out. Umpire's call, the decision stands."
        DrsVerdict.STANDS -> "Out. The decision stands."
    }

    /**
     * Rolls the verdict AND builds the ten seconds of tracking that lead to
     * it, so what the screen reveals always agrees with the result. The
     * verdict is decided first, then the evidence is generated to match.
     */
    fun resolve(drsCase: DrsCase, rng: Random = Random.Default): DrsReport {
        // Patch 173: now and then the no-ball check finds an overstep.
        val noBallPossible = drsCase.caughtBehind || kindOf(drsCase.dismissalType) == Kind.LBW || kindOf(drsCase.dismissalType) == Kind.STUMPED
        if (noBallPossible && rng.nextDouble() < NO_BALL_CHANCE) return buildNoBall(drsCase)
        // A catch behind the stumps (patch 142): UltraEdge decides, there is no umpire's call.
        if (drsCase.caughtBehind) {
            val rolled = rollCaughtBehindVerdict(drsCase.timingTier, rng)
            // Patch 176: now and then the edge is real but the catch is not clean.
            val fault = if (rolled == DrsVerdict.STANDS && rng.nextDouble() < NOT_CLEAN_CATCH_CHANCE) rng.nextInt(CATCH_FAULTS.size) else -1
            return buildCaughtBehind(drsCase, if (fault >= 0) DrsVerdict.OVERTURNED else rolled, fault)
        }
        val verdict = rollVerdict(drsCase.dismissalType, drsCase.timingTier, rng)
        return when (kindOf(drsCase.dismissalType)) {
            Kind.LBW -> buildLbw(drsCase, verdict, rng)
            Kind.RUN_OUT -> buildRunOut(drsCase, verdict, rng)
            Kind.STUMPED -> buildStumped(drsCase, verdict, rng)
            null -> buildGeneric(drsCase, verdict)
        }
    }

    // ------------------------------------------------------------
    // Building blocks
    // ------------------------------------------------------------

    private class Line(val title: String, val detail: String, val spoken: String)

    private fun timeline(lines: List<Line>): List<DrsStep> =
        lines.mapIndexed { index, line -> DrsStep(index * STEP_INTERVAL_MS, line.title, line.detail, line.spoken) }

    private fun <T> weightedPick(items: List<Pair<T, Double>>, rng: Random): T {
        val total = items.sumOf { it.second }
        var roll = rng.nextDouble() * total
        for ((value, weight) in items) {
            roll -= weight
            if (roll <= 0.0) return value
        }
        return items.last().first
    }

    private fun describeDelivery(delivery: ResolvedBowlingDecision?): String {
        if (delivery == null) return "Delivery details are not available."
        val length = BowlingSystem.lengthLabel(delivery.actualLength).lowercase()
        val line = BowlingSystem.LINE_OPTIONS.firstOrNull { it.value == delivery.line }?.label ?: "unknown"
        return "${delivery.speedKmh} kilometres per hour, $length, $line line."
    }

    private fun requestLine(drsCase: DrsCase): Line {
        val label = labelFor(drsCase)
        return Line(
            "Review requested",
            "${drsCase.reviewingTeamName} have asked for a review of the $label decision against " +
                "${drsCase.batterName}. On-field decision: out. Delivery: ${describeDelivery(drsCase.delivery)}",
            "The decision has been referred to the third umpire."
        )
    }

    private fun noBallLine(): Line = Line(
        "No-ball check",
        "Front foot checked. It is a legal delivery.",
        "Checking for a no-ball. The front foot is behind the line. Legal delivery."
    )

    private fun finalLine(): Line = Line(
        "Third umpire",
        "All the evidence is in. The third umpire is confirming the decision.",
        "I have all the evidence. Here is the decision."
    )

    // ------------------------------------------------------------
    // LBW: UltraEdge, then ball tracking of pitching, impact, wickets
    // ------------------------------------------------------------

    private enum class LbwReason { BAT_INVOLVED, PITCHED_OUTSIDE_LEG, IMPACT_OUTSIDE_OFF, MISSING_STUMPS }

    // Why an overturned LBW was overturned. The delivered line tilts the
    // odds so the evidence doesn't contradict the ball: a leg-side line
    // is more likely to be shown pitching outside leg, an outside-off
    // line more likely to be shown with impact outside off.
    private fun pickLbwReason(delivery: ResolvedBowlingDecision?, rng: Random): LbwReason {
        val line = delivery?.line
        val legSide = line == BowlingLine.LEG_STUMP || line == BowlingLine.OUTSIDE_LEG
        return weightedPick(
            listOf(
                LbwReason.BAT_INVOLVED to 2.0,
                LbwReason.PITCHED_OUTSIDE_LEG to (if (legSide) 3.0 else 1.0),
                LbwReason.IMPACT_OUTSIDE_OFF to (if (line == BowlingLine.OUTSIDE_OFF) 3.0 else 1.0),
                LbwReason.MISSING_STUMPS to 2.0
            ),
            rng
        )
    }

    private fun buildLbw(drsCase: DrsCase, verdict: DrsVerdict, rng: Random): DrsReport {
        val reason = if (verdict == DrsVerdict.OVERTURNED) pickLbwReason(drsCase.delivery, rng) else null
        // Umpire's Call is either marginal IMPACT or marginal WICKETS, as on TV.
        val callOnImpact = verdict == DrsVerdict.UMPIRES_CALL && rng.nextBoolean()
        val callOnWickets = verdict == DrsVerdict.UMPIRES_CALL && !callOnImpact
        val batInvolved = reason == LbwReason.BAT_INVOLVED
        val pitchedOutsideOff = drsCase.delivery?.line == BowlingLine.OUTSIDE_OFF

        val notNeeded = "Not needed. The ball hit the bat first."

        val edge = if (batInvolved) {
            Line("UltraEdge", "A spike shows as the ball passes the bat. The bat is involved.", "Checking for an edge. There is a spike. The bat is involved.")
        } else {
            Line("UltraEdge", "No spike. No bat involved.", "Checking for an edge. No spike. No bat involved.")
        }

        val pitching = when {
            batInvolved -> Line("Ball tracking: pitching", notNeeded, "Ball tracking. Pitching: not needed.")
            reason == LbwReason.PITCHED_OUTSIDE_LEG ->
                Line("Ball tracking: pitching", "Outside leg stump. A ball pitching outside leg cannot be out LBW.", "Ball tracking. Pitching: outside leg.")
            pitchedOutsideOff ->
                Line("Ball tracking: pitching", "Outside off stump. That is allowed for LBW.", "Ball tracking. Pitching: outside off.")
            else -> Line("Ball tracking: pitching", "In line with the stumps.", "Ball tracking. Pitching: in line.")
        }

        val impact = when {
            batInvolved -> Line("Ball tracking: impact", notNeeded, "Impact: not needed.")
            reason == LbwReason.IMPACT_OUTSIDE_OFF ->
                Line("Ball tracking: impact", "Outside off stump, and the batter was playing a shot.", "Impact: outside off, and the batter was playing a shot.")
            callOnImpact ->
                Line("Ball tracking: impact", "Umpire's call. Only a small part of the ball is in line.", "Impact: umpire's call.")
            else -> Line("Ball tracking: impact", "In line with the stumps.", "Impact: in line.")
        }

        val wickets = when {
            batInvolved -> Line("Ball tracking: wickets", notNeeded, "Wickets: not needed.")
            reason == LbwReason.MISSING_STUMPS -> {
                val how = if (rng.nextBoolean()) "going over the top" else "sliding down the leg side"
                Line("Ball tracking: wickets", "Missing. The ball is $how.", "Wickets: missing.")
            }
            callOnWickets ->
                Line("Ball tracking: wickets", "Umpire's call. The ball is only clipping the stumps.", "Wickets: umpire's call.")
            else -> Line("Ball tracking: wickets", "Hitting the stumps.", "Wickets: hitting.")
        }

        val explanation = when (verdict) {
            DrsVerdict.OVERTURNED -> when (reason) {
                LbwReason.BAT_INVOLVED -> "The ball hit the bat before the pad."
                LbwReason.PITCHED_OUTSIDE_LEG -> "The ball pitched outside leg stump."
                LbwReason.IMPACT_OUTSIDE_OFF -> "The impact was outside off stump while playing a shot."
                LbwReason.MISSING_STUMPS -> "The ball was missing the stumps."
                null -> "The decision is reversed."
            }
            DrsVerdict.UMPIRES_CALL ->
                if (callOnImpact) "Impact was umpire's call, so the on-field decision stands."
                else "Wickets was umpire's call, so the on-field decision stands."
            DrsVerdict.STANDS -> "The impact was in line and the ball was hitting the stumps."
        }

        val steps = timeline(listOf(requestLine(drsCase), noBallLine(), edge, pitching, impact, wickets, finalLine()))
        return DrsReport(verdict, steps, headline(verdict), explanation)
    }

    // ------------------------------------------------------------
    // Run out: replay angles and where the bat is when the bails come off
    // (used automatically once DismissalType gets a RUN_OUT entry)
    // ------------------------------------------------------------

    private fun buildRunOut(drsCase: DrsCase, verdict: DrsVerdict, rng: Random): DrsReport {
        val overturned = verdict == DrsVerdict.OVERTURNED
        val centimetres = rng.nextInt(2, 15)
        val ground = if (overturned) {
            Line(
                "Batter's ground",
                "The bat is grounded behind the line, $centimetres centimetres in, when the bails come off.",
                "The bat is grounded behind the line. The batter is in."
            )
        } else {
            Line(
                "Batter's ground",
                "The bat is $centimetres centimetres short of the line when the bails come off.",
                "The bat is short of the line. The batter is out."
            )
        }
        val steps = timeline(
            listOf(
                requestLine(drsCase),
                noBallLine(),
                Line("Replay: side-on", "The fielder collects the ball and the bails are broken.", "Replay. Side-on view."),
                Line("Replay: front-on", "Checking where the bat and body are as the bails come off.", "Replay. Front-on view."),
                Line("Frame by frame", "Stepping through the replay one frame at a time.", "Checking frame by frame."),
                ground,
                finalLine()
            )
        )
        val explanation = if (overturned) "The batter's bat was grounded behind the line." else "The batter was short of the crease."
        return DrsReport(verdict, steps, headline(verdict), explanation)
    }

    // ------------------------------------------------------------
    // Stumped: keeper's position, edge check, and the batter's foot
    // (used automatically once DismissalType gets a STUMPED entry)
    // ------------------------------------------------------------

    private fun buildStumped(drsCase: DrsCase, verdict: DrsVerdict, rng: Random): DrsReport {
        val overturned = verdict == DrsVerdict.OVERTURNED
        // Two ways a stumping is reversed: the foot was actually grounded,
        // or the keeper took the ball in front of the stumps.
        val collectedInFront = overturned && rng.nextBoolean()
        val footBehind = overturned && !collectedInFront

        val gloves = if (collectedInFront) {
            Line("Keeper's gloves", "The keeper took the ball in front of the stumps. That is not a legal stumping.", "Checking the keeper. The ball was taken in front of the stumps.")
        } else {
            Line("Keeper's gloves", "The keeper collected the ball behind the stumps.", "Checking the keeper. The ball was collected behind the stumps.")
        }
        val foot = when {
            collectedInFront -> Line("Batter's foot", "Not needed. The keeper took the ball in front of the stumps.", "The foot: not needed.")
            footBehind -> Line("Batter's foot", "The foot is grounded behind the line when the bails come off.", "The foot is grounded behind the line. The batter is in.")
            else -> Line("Batter's foot", "The foot is in the air, out of the crease, when the bails come off.", "The foot is in the air. The batter is out.")
        }
        val steps = timeline(
            listOf(
                requestLine(drsCase),
                noBallLine(),
                gloves,
                Line("UltraEdge", "No spike. No bat involved.", "Checking for an edge. No spike. No bat involved."),
                foot,
                Line("Bails", "The keeper removes the bails with the ball in the glove.", "The bails are removed with the ball in the keeper's glove."),
                finalLine()
            )
        )
        val explanation = when {
            collectedInFront -> "The keeper took the ball in front of the stumps."
            footBehind -> "The batter's foot was grounded behind the line."
            else -> "The batter's foot was out of the crease."
        }
        return DrsReport(verdict, steps, headline(verdict), explanation)
    }

    /**
     * The batter's review of an OUT given for a catch behind the stumps (patch 142). The game decided it was an edge, so the review is rarely won: 8%, plus up
     * to 20% for a batter who timed the ball well (the keeper's catch was less clean). There is no Umpire's Call: the spike is there, or it is not.
     */
    private fun rollCaughtBehindVerdict(timingTier: BowlingQualityTier, rng: Random): DrsVerdict =
        if (rng.nextDouble() < 0.08 + survivalChance(timingTier) * 0.20) DrsVerdict.OVERTURNED else DrsVerdict.STANDS

    /** The steps of a caught-behind review: the no ball, UltraEdge, then the replay or the catch. Every spoken text is one of UmpireLines.THIRD. */
    private fun buildCaughtBehind(drsCase: DrsCase, verdict: DrsVerdict, fault: Int = -1): DrsReport {
        val overturned = verdict == DrsVerdict.OVERTURNED
        // With a fault (patch 176) the edge is real (the bat is involved) but the catch is not clean, so the decision is overturned all the same.
        val edge = if (overturned && fault < 0) {
            Line("UltraEdge", "No spike. The ball passed the bat without touching it.", "Checking for an edge. No spike. No bat involved.")
        } else {
            Line("UltraEdge", "There is a spike as the ball passes the bat. The bat is involved.", "Checking for an edge. There is a spike. The bat is involved.")
        }
        val last = if (fault >= 0) {
            Line("The catch", CATCH_FAULTS[fault].detail, CATCH_FAULTS[fault].spoken)
        } else if (overturned) {
            Line("Slow motion", "The slow-motion replay.", "Slow motion replay.")
        } else {
            Line("The catch", "The ball carried cleanly to the keeper.", "Checking the catch. The ball has carried cleanly to the keeper.")
        }
        val steps = timeline(listOf(requestLine(drsCase), noBallLine(), edge, last, finalLine()))
        val explanation = if (fault >= 0) CATCH_FAULTS[fault].explanation else if (overturned) "There was no edge: the ball missed the bat." else "The ball was shown to touch the bat, and the keeper held the catch."
        return DrsReport(verdict, steps, headline(verdict), explanation)
    }

    /** The rare review in which the no-ball check finds the front foot over the line (patch 173): the checks stop there and the decision is overturned. */
    private fun buildNoBall(drsCase: DrsCase): DrsReport {
        val steps = timeline(
            listOf(
                requestLine(drsCase),
                Line(
                    "No-ball check",
                    "Front foot checked. The front foot is over the line. It is a no ball.",
                    "Checking for a no-ball. The front foot is over the line. No ball!"
                ),
                finalLine()
            )
        )
        return DrsReport(
            DrsVerdict.OVERTURNED, steps, "Not out. It is a no ball.",
            "The bowler overstepped, so it is a no ball and the wicket cannot stand.", noBall = true
        )
    }

    /** The commentary for a ball that the review showed to be a no ball. */
    fun noBallCommentary(batterName: String): String =
        "No ball! The third umpire has found that the bowler overstepped, so $batterName is not out."

    // A reviewable dismissal type this file doesn't know by name yet: a
    // plain replay sequence, so a newly added type never breaks the flow.
    private fun buildGeneric(drsCase: DrsCase, verdict: DrsVerdict): DrsReport {
        val steps = timeline(
            listOf(
                requestLine(drsCase),
                noBallLine(),
                Line("Replay: first angle", "Checking the first camera angle.", "Replay. First angle."),
                Line("Replay: second angle", "Checking the second camera angle.", "Replay. Second angle."),
                Line("Slow motion", "Checking the slow-motion replay.", "Slow motion replay."),
                Line("Evidence check", "Weighing up all the evidence.", "Checking the evidence."),
                finalLine()
            )
        )
        val explanation = if (verdict == DrsVerdict.OVERTURNED) "The evidence does not support the decision." else "The evidence supports the decision."
        return DrsReport(verdict, steps, headline(verdict), explanation)
    }
}
