package com.cricketsim.logic

import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.reflect.KMutableProperty1

/**
 * Ported from helpers/matchEngine.tsx (the Floot/React web app remains
 * the source of truth for gameplay design). Pure Kotlin, no Android
 * dependencies.
 *
 * Note: this file's web source ALSO re-declares its own copies of the
 * `MatchFormat` and `PitchType` type aliases (matchEngine.tsx is
 * actually their original home — PitchType.kt and MatchFormat.kt were
 * already split out from here in earlier sessions, ahead of this
 * file's own port, exactly as their doc comments say). Nothing new to
 * port for those two.
 *
 * MODELING NOTE — the web source's `StadiumEffects` interface here is
 * structurally IDENTICAL to WeatherSystem.kt's `StadiumMatchEffects`
 * (boundaryFactor/wicketCarryFactor/dewFactor). The web source
 * deliberately redeclares it locally rather than importing
 * StadiumMatchEffects from weatherSystem.tsx, specifically to avoid a
 * circular import (weatherSystem.tsx imports MatchFormat FROM this
 * file). Kotlin has no equivalent restriction — everything in this
 * package can reference everything else freely — so this port simply
 * reuses `StadiumMatchEffects` directly instead of redefining an
 * identical type.
 *
 * See the ⚠️ PARTIAL PORT warning in MatchState.kt: this file's
 * dependency on MatchState only touches a handful of fields, ported
 * ahead of the full match-state-machine port.
 */

enum class Difficulty { EASY, MEDIUM, HARD, HARDEST }

/** Which side of the coin the user called. */
enum class CoinSide { HEADS, TAILS }

data class TossResult(val winnerId: String, val decision: TossDecision)

object MatchEngine {

    private val FORMAT_OVERS: Map<MatchFormat, Int> = mapOf(
        MatchFormat.TEST to 90, // Per day/innings usually, but simplified for simulation
        MatchFormat.ODI to 50,
        MatchFormat.T20 to 20,
        MatchFormat.T10 to 10,
        MatchFormat.FIVE_OVERS to 5,
        MatchFormat.ONE_OVER to 1
    )

    /**
     * The format's standard overs-per-innings limit. Used to seed
     * MatchState.oversLimit when a match is created (the eventual
     * MatchState.kt) — oversLimit starts equal to this, but can be
     * permanently reduced by a rain interruption
     * (WeatherSystem.shouldTriggerRainInterruption), at which point
     * downstream code should read matchState.oversLimit instead of
     * recomputing this fixed value.
     */
    fun getFormatOvers(format: MatchFormat): Int = FORMAT_OVERS.getValue(format)
    /**
     * Master switch for the engine-balance fixes (false = the original rules, exactly).
     * Measurements: DIFFICULTY_NOTES.md and tools/difficulty_twin.js (a twin of this engine; run it with node).
     *
     * Before, in a T20 the computer batters made ~234 runs for ~3.5 wickets even against computer bowlers of
     * their own level, and the user's difficulty setting made it worse. What this changes, for the user
     * AND the computer alike:
     *  1. Difficulty is multiplicative. It used to be ADDED, which on Hard/Hardest pushed the wicket chance
     *     (user bowling) or the boundary chances (user batting) below zero, where they were floored at 0.1%:
     *     no wickets for the bowler, no boundaries for the batter.
     *  2. A good delivery fights back (BattingSystem.applyBallContest): the better the ball, the more of the
     *     batting bonuses are cancelled. A perfect shot against a perfect ball used to be a boundary 41% of the
     *     time; now it is about 14%.
     *  3. Defensive shots almost never reach the boundary, and a plainly wrong shot is punished a little less.
     *  4. The computer bowler's quality follows his rating (a 78 used to bowl 40% bad or very bad balls, now
     *     about 20%); the computer batter misjudges some deliveries and mistimes some shots.
     * Computer-v-computer matches in a tournament use AiBallModel and are untouched.
     */
    const val BALANCED_ENGINE = true

    /**
     * EVERY level, the USER bowling (patch 297; it was Easy and Medium only before that): a computer batter who plays a
     * BAD or VERY BAD shot (his timing tier) against a GOOD, IDEAL or PERFECT ball is much more likely to get out. The
     * chance of that ball being a wicket is raised (never lowered) to a share that is at most 70% for an attacking shot
     * and 60% for a defensive one, reached by a VERY BAD shot against a PERFECT ball and scaled down for a merely bad
     * shot or a lesser ball (see badShotWicketTarget). A bad or very bad ball from the user changes nothing. Easy and
     * Medium paid this before patch 297 and pay the same now; Hard and Hardest paid nothing before and pay it now.
     * Measured with tools/difficulty_twin.js (see DIFFICULTY_NOTES.md). Switch it off here.
     */
    const val BAD_SHOT_WICKETS = true
    private const val BAD_SHOT_CEILING_ATTACK = 0.70
    private const val BAD_SHOT_CEILING_DEFENCE = 0.60

    /** MORE CATCHES (all difficulties): the dismissal mix is caught 4 : bowled 2 : lbw 1 instead of 1 : 1 : 1. */
    const val MORE_CATCHES = true
    // Byes and leg byes (patch 128): runs off a legal ball that the batter did not hit. BYES_PER_MATCH is how many a match has on average, in any format;
    // they are made out of balls that would have been dots (BYE_DOT_SHARE is about what share of the balls those are). BYES_ENABLED false switches them off.
    const val BYES_ENABLED = true
    const val BYES_PER_MATCH = 1.5
    const val BYE_DOT_SHARE = 0.4
    // Patch 602: how often a wide that has beaten a batter who is out of his ground becomes a stumping instead of just
    // a wide. It can only happen on a ball where the game already says he left the crease, so this is a share of a
    // small set and not a share of every ball.
    const val WIDE_STUMPING_CHANCE = 0.25

    /** How strongly a well-placed deep fielder turns an aerial shot into a wicket (it was 1.6). */
    private const val CATCH_BOOST = 2.2

    internal fun badShotWicketTarget(difficulty: Difficulty, decision: BattingDecision, ballTier: BowlingQualityTier): Double {
        // Patch 297: paid at every level. Hard and Hardest used to be excluded here, which is why a computer batter could survive a very bad shot against a
        // perfect ball on the two hardest levels. The ceiling and both scales are unchanged; only the level gate is gone, so Easy and Medium pay exactly what
        // they paid before.
        if (!BAD_SHOT_WICKETS) return 0.0
        val shotScale = when (decision.timingTier) {
            BowlingQualityTier.VERY_BAD -> 1.0
            BowlingQualityTier.BAD -> 0.35
            else -> return 0.0
        }
        val ballScale = when (ballTier) {
            BowlingQualityTier.PERFECT -> 1.0
            BowlingQualityTier.IDEAL -> 0.65
            BowlingQualityTier.GOOD -> 0.4
            else -> return 0.0
        }
        val ceiling = if (BattingSystem.isDefensiveShot(decision.shot)) BAD_SHOT_CEILING_DEFENCE else BAD_SHOT_CEILING_ATTACK
        return ceiling * shotScale * ballScale
    }

    private fun dismissalMix(caught: Int, bowled: Int, lbw: Int): List<DismissalType> =
        List(caught) { DismissalType.CAUGHT } + List(bowled) { DismissalType.BOWLED } + List(lbw) { DismissalType.LBW }

    private fun difficultyWicketFactor(d: Difficulty): Double = when (d) {
        Difficulty.EASY -> 1.25
        Difficulty.MEDIUM -> 1.0
        Difficulty.HARD -> 0.8
        Difficulty.HARDEST -> 0.62
    }

    private fun difficultyBoundaryFactor(d: Difficulty): Double = when (d) {
        Difficulty.EASY -> 0.9
        Difficulty.MEDIUM -> 1.0
        Difficulty.HARD -> 1.12
        Difficulty.HARDEST -> 1.25
    }

    private fun bumpProb(probs: OutcomeProbs, key: KMutableProperty1<OutcomeProbs, Double>, factor: Double) {
        key.set(probs, maxOf(0.001, key.get(probs) * factor))
    }

    private fun applyStadiumEffectsToProbabilities(probs: OutcomeProbs, effects: StadiumMatchEffects) {
        val combinedBoundaryFactor = effects.boundaryFactor * effects.dewFactor
        bumpProb(probs, OutcomeProbs::four, combinedBoundaryFactor)
        bumpProb(probs, OutcomeProbs::six, combinedBoundaryFactor)
        bumpProb(probs, OutcomeProbs::wicket, effects.wicketCarryFactor)
    }

    /** Simulates the toss between two teams. */
    fun simulateToss(userTeam: Team, opponentTeam: Team, userChoice: CoinSide): TossResult {
        val coinFlip = if (Random.nextDouble() < 0.5) CoinSide.HEADS else CoinSide.TAILS
        val userWon = userChoice == coinFlip
        val winner = if (userWon) userTeam else opponentTeam

        // AI Decision Logic
        var decision = TossDecision.BAT
        if (!userWon) {
            // Simple AI: Randomly choose for now, or bias towards batting on batting pitches
            decision = if (Random.nextDouble() > 0.5) TossDecision.BAT else TossDecision.BOWL
        }

        return TossResult(
            winnerId = winner.id,
            // If user won, this will be overwritten by UI selection later, but default to bat
            decision = if (userWon) TossDecision.BAT else decision
        )
    }

    /**
     * Calculates the probability of a specific outcome based on ratings
     * and conditions. This is a simplified probability engine.
     */
    private fun getOutcomeProbabilities(batsman: Player, bowler: Player, pitchType: PitchType, difficulty: Difficulty): OutcomeProbs {
        // Base probabilities (sum to 1.0)
        // 0, 1, 2, 3, 4, 6, W, WD, NB
        // wide/noBall lowered from 0.04/0.04 -- see BowlingSystem.kt's
        // applyLine/applyQualityTier doc comments for the matching
        // reduction to their multipliers, which stack multiplicatively
        // on top of this base rate. This is the single shared base
        // table both the user's and the AI's bowling run through, so
        // the reduction applies identically to both sides.
        val probs = OutcomeProbs(
            dot = 0.35, one = 0.25, two = 0.1, three = 0.02, four = 0.1,
            six = 0.05, wicket = 0.05, wide = 0.02, noBall = 0.018
        )

        // Adjust based on ratings
        val batSkill = batsman.battingRating / 100.0
        val bowlSkill = bowler.bowlingRating / 100.0
        val skillDiff = batSkill - bowlSkill // Positive means batsman is better

        // Modify probs based on skill difference
        probs.dot -= skillDiff * 0.1
        probs.four += skillDiff * 0.05
        probs.six += skillDiff * 0.03
        probs.wicket -= skillDiff * 0.05

        // Adjust based on Pitch
        when (pitchType) {
            PitchType.BATTING -> {
                probs.four += 0.05
                probs.six += 0.03
                probs.wicket -= 0.02
            }
            PitchType.BOWLING, PitchType.GREEN -> {
                probs.wicket += 0.04
                probs.dot += 0.05
                probs.four -= 0.03
            }
            PitchType.DUSTY -> {
                // Spin friendly
                probs.wicket += 0.03
                probs.dot += 0.03
            }
            PitchType.BALANCED -> {}
        }

        // Adjust based on Difficulty (if user is batting)
        // If user is bowling, we invert the difficulty effect?
        // For simplicity, let's assume difficulty makes the OPPONENT play better/harder to beat.
        // But here we need context of who is batting.
        // We will handle difficulty adjustment in the main simulate function by passing a modifier.

        // Normalize probabilities to ensure no negative values
        probs.dot = maxOf(probs.dot, 0.01)
        probs.one = maxOf(probs.one, 0.01)
        probs.two = maxOf(probs.two, 0.01)
        probs.three = maxOf(probs.three, 0.01)
        probs.four = maxOf(probs.four, 0.01)
        probs.six = maxOf(probs.six, 0.01)
        probs.wicket = maxOf(probs.wicket, 0.01)
        probs.wide = maxOf(probs.wide, 0.01)
        probs.noBall = maxOf(probs.noBall, 0.01)

        return probs
    }

    /**
     * Applies the bowling side's field placement to the shared outcome
     * probabilities, based on where this specific shot is headed
     * (BattingSystem.getShotDirection) and whether — and how well — the
     * fielding side has a fielder standing in that exact spot. This is
     * what makes field placement a genuine tactical layer instead of
     * only gating no-ball legality.
     *
     * - An AERIAL shot into a sector with a DEEP fielder converts some
     *   of what would have been a boundary into a caught dismissal
     *   instead — how much depends on that fielder's own
     *   fieldingRating, so a placed part-time bowler drops far more
     *   chances than a specialist would.
     * - A GROUNDED shot into a sector with a SHORT/close fielder gets
     *   cut off before it reaches the rope — fewer fours, fewer easy
     *   singles and twos, more dot balls.
     * - A GROUNDED shot into a sector where only a DEEP fielder is
     *   standing still gets a boundary save at the rope, just later and
     *   less reliably, and can't produce a catch (the ball never left
     *   the ground).
     * - No fielder at all in the required spot is exactly what "finding
     *   the gap" means in real cricket — a modest boost on top of
     *   whatever this shot's outcome already was, rewarding a batter
     *   (human or AI) who picks a shot the current field doesn't cover,
     *   symmetrically for whichever side is batting.
     *
     * Returns whether this ball had a genuine "well-placed fielder
     * could catch this" opportunity, so a wicket that actually gets
     * rolled can be attributed to the field rather than a random
     * bowled/lbw/caught pick — see the dismissalType resolution in
     * simulateBall.
     */
    private fun applyFieldPlacementToProbabilities(
        probs: OutcomeProbs,
        decision: BattingDecision,
        fieldPlacements: List<FieldPlacement>,
        fieldingTeamPlayers: List<Player>,
        // Patch 680: a coach's own side can set how hard each man goes at the ball, which moves that man's reach here. Every other match
        // passes a state with no coach flags and gets exactly the rating it always did.
        matchState: MatchState
    ): Boolean {
        val direction = BattingSystem.getShotDirection(decision.shot, decision.intent) ?: return false

        fun ratingOf(playerId: String): Int =
            CoachTactics.fieldingRatingFor(matchState, playerId, fieldingTeamPlayers.find { it.id == playerId }?.fieldingRating ?: 60)

        val shortOrCloseFielder = fieldPlacements.find {
            it.sector == direction.sector && (it.depth == FieldingDepth.SHORT || it.depth == FieldingDepth.CLOSE)
        }
        val deepFielder = fieldPlacements.find { it.sector == direction.sector && it.depth == FieldingDepth.DEEP }

        if (direction.isAerial) {
            if (deepFielder != null) {
                val quality = ratingOf(deepFielder.playerId) / 100.0
                bumpProb(probs, OutcomeProbs::six, 1 - 0.55 * quality)
                bumpProb(probs, OutcomeProbs::four, 1 - 0.3 * quality)
                bumpProb(probs, OutcomeProbs::wicket, 1 + CATCH_BOOST * quality)
                return true
            }
            // Cleared everyone in that direction — a genuine gap in the
            // outfield. A short/close fielder is irrelevant to a shot
            // that's clearing the infield entirely, so deliberately no
            // effect from one here.
            bumpProb(probs, OutcomeProbs::six, 1.2)
            bumpProb(probs, OutcomeProbs::four, 1.1)
            return false
        }

        if (shortOrCloseFielder != null) {
            val quality = ratingOf(shortOrCloseFielder.playerId) / 100.0
            bumpProb(probs, OutcomeProbs::four, 1 - 0.5 * quality)
            bumpProb(probs, OutcomeProbs::one, 1 - 0.25 * quality)
            bumpProb(probs, OutcomeProbs::two, 1 - 0.35 * quality)
            bumpProb(probs, OutcomeProbs::three, 1 - 0.45 * quality)
            bumpProb(probs, OutcomeProbs::dot, 1 + 0.5 * quality)
            // Patch 680: a fielder told to go hard at it buys his reach with the odd ball that gets past him. Nothing at Normal or with
            // no level set, so every other match's numbers are exactly what they were.
            val risk = CoachTactics.groundRiskFor(matchState, shortOrCloseFielder.playerId)
            if (risk > 0) {
                bumpProb(probs, OutcomeProbs::four, 1 + risk)
                bumpProb(probs, OutcomeProbs::dot, 1 - risk)
            }
            return false
        }
        if (deepFielder != null) {
            val quality = ratingOf(deepFielder.playerId) / 100.0
            bumpProb(probs, OutcomeProbs::four, 1 - 0.4 * quality)
            bumpProb(probs, OutcomeProbs::three, 1.15)
            return false
        }
        // A clean gap along the ground.
        bumpProb(probs, OutcomeProbs::four, 1.15)
        bumpProb(probs, OutcomeProbs::dot, 0.9)
        return false
    }

    /**
     * Simulates a single ball. bowlingDecision is always required now:
     * for user-controlled bowling it's the ResolvedBowlingDecision
     * produced by the line/variation/speed/pitcher-gesture flow, and
     * for AI-controlled bowling (the user is batting) it's
     * BowlingSystem.generateAiBowlingDecision()'s output. battingDecision
     * is only ever present when the USER is batting for a real
     * gesture-driven turn — though as of BattingSystem.kt's port,
     * AI batting produces the exact same BattingDecision shape via
     * generateAiBattingDecision(), so callers should pass that too once
     * the eventual MatchState.kt/pages/match.tsx-equivalent wires it up.
     * Both decisions' layers are applied to the same shared OutcomeProbs
     * object; there is no separate probability model per source.
     */
    fun simulateBall(
        matchState: MatchState,
        difficulty: Difficulty,
        pitchType: PitchType,
        bowlingDecision: ResolvedBowlingDecision,
        battingDecision: BattingDecision? = null,
        // True when the bowling side's current fielding arrangement
        // breaks the powerplay/overall deep-fielder cap. An illegal
        // field is called by the umpire before the delivery even
        // happens, so — like the beamer no-ball below — this
        // short-circuits the normal outcome sampling entirely rather
        // than being folded into the probabilities.
        illegalField: Boolean = false,
        // Ground/weather modifiers for the stadium this match is being
        // played at — see WeatherSystem.getStadiumMatchEffects(). Kept
        // nullable (rather than required) so any older saved match
        // state missing a stadium selection still simulates fine with
        // no ground effects applied.
        stadiumEffects: StadiumMatchEffects? = null,
        // Patch 275: the batter is the "user" for the difficulty modifier. A match between two people has no user side at all, so the
        // engine played both innings level and the level set on the phone did nothing. With this true the level is the striker's own, applied
        // exactly the way the user's own batting has it applied in an ordinary match. Default false: every ordinary match and every AI ball is
        // unchanged, and practice keeps patch 263's behaviour, where the person's seat is already the user.
        difficultyAppliesToBatter: Boolean = false,
        // Patch 301: the random source for this ball. Defaulted to the shared generator, so every existing caller draws exactly what it drew
        // before. A caller that passes its own seeded Random gets the same ball back for the same seed, which is what the JVM tests assert.
        // Every draw inside this function now comes from here; none of them reaches the global generator any more.
        rng: Random = Random.Default
    ): BallOutcome {
        val batsman = matchState.currentBatsmen.first // Striker
        val bowler = matchState.currentBowler

        // A no-ball is decided BEFORE the ball is played -- an illegal field, a beamer, or an
        // overstep rolled when the delivery was made (BowlingSystem.rollOverstep) -- and the
        // batter still PLAYS it: whatever he hits is scored in addition to the one extra.
        // Patch 491: the rest of this comment had gone stale twice. It said the game has no run
        // outs, and that a no-ball is never a wicket; patch 487 made a run out possible on a
        // no-ball and on a free hit, so that one dismissal can now happen here and every other
        // is still blocked while he is protected. A no-ball is still never also a wide.
        val noBallCalled = illegalField || bowlingDecision.forcedNoBall || bowlingDecision.calledNoBall
        // Patch 592: a no-ball for height says what it was, and it is read off the length the ball actually was rather
        // than a new field on the decision - the beamer is a badly missed yorker, anything else that went full and high
        // is over the waist, and a long hop is over the batter's head.
        val noBallText: String? = when {
            illegalField -> "No ball! The umpire has spotted too many fielders in the deep — illegal field."
            bowlingDecision.forcedNoBall -> when {
                bowlingDecision.actualLength == com.cricketsim.logic.MisExecutedLength.LONG_HOP ->
                    "No ball! That one has gone over his head."
                bowlingDecision.intendedLength == BowlingLength.YORKER ->
                    "No ball! That's a beamer, way too full and dangerously high from ${bowler.name}."
                else -> "No ball! That's a full toss above the waist."
            }
            bowlingDecision.calledNoBall -> "No ball! ${bowler.name} oversteps."
            else -> null
        }
        // The previous delivery was a no-ball: this one is a FREE HIT, with the same protection.
        val freeHit = matchState.freeHit
        val protectedFromDismissal = noBallCalled || freeHit

        // Determine if user is batting or bowling to apply difficulty correctly
        val isUserBatting = matchState.battingTeam.id == matchState.userTeam.id

        // Harder difficulty = higher wicket chance/lower run chance for
        // the user (whichever side they're on); easier = the opposite.
        // The modifier's VALUE doesn't depend on which side the user is
        // on — only how it gets APPLIED below does.
        val difficultyModifier = when (difficulty) {
            Difficulty.EASY -> 0.1 // Bonus to user
            Difficulty.MEDIUM -> 0.0
            Difficulty.HARD -> -0.1 // Penalty to user
            Difficulty.HARDEST -> -0.2
        }

        val probs = getOutcomeProbabilities(batsman, bowler, pitchType, difficulty)

        // Ground/weather modifiers apply unconditionally (both user and
        // AI batting, independent of the fielding/batting-decision
        // layers below) — a small boundary or a heavy-dew night chase
        // is a property of the GROUND and the CONDITIONS, not of how
        // any one shot was played.
        if (stadiumEffects != null) {
            applyStadiumEffectsToProbabilities(probs, stadiumEffects)
        }
        // The time of day the player chose (patch 166): a small, realistic nudge (WeatherSystem.getTimeOfDayEffects). Nothing when no time was chosen.
        val timeEffects = if (matchState.test != null) {
            // A Test has sessions (morning, afternoon, evening, or afternoon, evening, night) and days (patch 167).
            WeatherSystem.getTestSessionEffects(
                matchState.weather.timeOfDay, TestMatch.sessionIndex(matchState), TestMatch.dayIndex(matchState),
                bowlingDecision.bowlingStyle == BowlingStyle.SPIN
            )
        } else {
            WeatherSystem.getTimeOfDayEffects(
                matchState.weather.timeOfDay, matchState.currentInnings, matchState.score.overs, matchState.oversLimit,
                false, bowlingDecision.bowlingStyle == BowlingStyle.SPIN,
                maxOf(0.0, ((stadiumEffects?.dewFactor ?: 1.0) - 1.0) / 0.18)
            )
        }
        bumpProb(probs, OutcomeProbs::wicket, timeEffects.wicket)
        bumpProb(probs, OutcomeProbs::four, timeEffects.boundary)
        bumpProb(probs, OutcomeProbs::six, timeEffects.boundary)

        // Apply difficulty modifier.
        // If modifier is positive (User advantage): Increase runs, decrease wickets.
        // If modifier is negative (User disadvantage): Decrease runs, increase wickets.
        if (isUserBatting || difficultyAppliesToBatter) {
            if (BALANCED_ENGINE) {
                // The same scale as the user-bowling side below, inverted: what makes the bowler's job
                // harder makes the batter's job harder by the same factor. Never reaches zero.
                probs.wicket /= difficultyWicketFactor(difficulty)
                probs.four /= difficultyBoundaryFactor(difficulty)
                probs.six /= difficultyBoundaryFactor(difficulty)
            } else {
                probs.four += difficultyModifier * 0.5
                probs.six += difficultyModifier * 0.3
                probs.wicket -= difficultyModifier * 0.3
            }
        } else {
            // User is bowling. Positive modifier means user advantage ->
            // opponent (batsman) scores less, gets out more.
            if (BALANCED_ENGINE) {
                // Multiplicative, so no level can push the wicket chance to zero (the old additive
                // version floored it at 0.1% on Hardest). Measured: roughly 7.5 / 6.6 / 5.7 / 4.7
                // wickets a T20 innings for an average bowler on Easy / Medium / Hard / Hardest.
                val wicketFactor = when (difficulty) {
                    Difficulty.EASY -> 1.25
                    Difficulty.MEDIUM -> 1.0
                    Difficulty.HARD -> 0.8
                    Difficulty.HARDEST -> 0.62
                }
                val boundaryFactor = when (difficulty) {
                    Difficulty.EASY -> 0.9
                    Difficulty.MEDIUM -> 1.0
                    Difficulty.HARD -> 1.12
                    Difficulty.HARDEST -> 1.25
                }
                probs.wicket *= wicketFactor
                probs.four *= boundaryFactor
                probs.six *= boundaryFactor
            } else {
                probs.four -= difficultyModifier * 0.5
                probs.six -= difficultyModifier * 0.3
                probs.wicket += difficultyModifier * 0.3
            }
        }

        // Layer the bowling decision (line, actual length, variation,
        // swing, execution quality) on top of everything else — always
        // present now, whether it came from the user's gesture or the
        // AI generator.
        BowlingSystem.applyBowlingDecisionToProbabilities(probs, bowlingDecision)

        // Layer the batting decision (footwork match, shot-choice
        // compatibility, intent direction, timing) on top — present for
        // BOTH user and AI batting, since generateAiBattingDecision()
        // produces the exact same BattingDecision shape a real gesture
        // would.
        var fieldingCatchOpportunity = false
        var badShotWicket = false
        // A leave plays no shot, so none of the shot adjustments apply to it.
        if (battingDecision != null && battingDecision.shot != NamedShot.LEAVE) {
            BattingSystem.applyBattingDecisionToProbabilities(
                probs, battingDecision, bowlingDecision.actualLength, bowlingDecision.bowlingStyle,
                bowlingDecision.qualityTier
            )
            // Field placement layered on last — see
            // applyFieldPlacementToProbabilities' doc comment. Uses
            // whichever side is currently bowling's fielders and field,
            // so this applies symmetrically whether the user or the AI
            // is fielding.
            fieldingCatchOpportunity = applyFieldPlacementToProbabilities(
                probs, battingDecision, matchState.fieldPlacements, matchState.bowlingTeam.players, matchState
            )
        }

        // The no-ball itself was decided up front, so it is not an outcome to sample; a
        // delivery already called a no-ball cannot also be a wide; and a ball that cannot
        // get the batter out (a no-ball, or a free hit) has no wicket chance at all. Knowing
        // that, the batter swings: free hits are hit harder.
        probs.noBall = 0.0
        if (noBallCalled) probs.wide = 0.0
        if (protectedFromDismissal) probs.wicket = 0.0
        if (freeHit) {
            probs.four *= 1.5
            probs.six *= 1.8
            probs.dot *= 0.7
        }

        // Every level (patch 297), the user bowling: a bad or very bad shot against a good ball is very likely a wicket.
        if (!isUserBatting && battingDecision != null && battingDecision.shot != NamedShot.LEAVE && !protectedFromDismissal) {
            val target = badShotWicketTarget(difficulty, battingDecision, bowlingDecision.qualityTier)
            if (target > 0.0) {
                val others = probs.dot + probs.one + probs.two + probs.three + probs.four + probs.six + probs.wide
                val needed = target / (1.0 - target) * others
                if (probs.wicket < needed) {
                    probs.wicket = needed
                    badShotWicket = true
                }
            }
        }

        // Normalize again and sample. LinkedHashMap preserves this
        // exact insertion order, matching the web source's
        // Object.entries(probs) iteration order (dot, one, two, three,
        // four, six, wicket, wide, noBall) — the base OutcomeProbs
        // literal's own key order in getOutcomeProbabilities.
        // A five-day Test: Test tempo, and a pitch that wears over the days (logic/TestMatch.kt has the dials).
        if (matchState.test != null) {
            val wear = TestMatch.wearFactor(matchState)
            val spin = bowlingDecision.bowlingStyle == BowlingStyle.SPIN
            probs.wicket *= TestMatch.SCALE_WICKET * (1.0 + 0.35 * wear + (if (spin) 0.35 * wear else 0.0))
            probs.four *= TestMatch.SCALE_FOUR * (1.0 - 0.12 * wear)
            probs.six *= TestMatch.SCALE_SIX
            probs.dot *= TestMatch.SCALE_DOT * (1.0 + 0.12 * wear)
            probs.two *= TestMatch.SCALE_TWO
            probs.three *= TestMatch.SCALE_THREE
            // The ball in use: a fresh one helps the pace bowlers for 20 overs.
            if (!spin) {
                probs.wicket *= if (TestMatch.ballAge(matchState) < TestMatch.NEW_BALL_BOOST_BALLS) TestMatch.NEW_BALL_WICKET else TestMatch.OLD_BALL_WICKET
            }
        }
        val probsByKey = linkedMapOf(
            "dot" to probs.dot, "one" to probs.one, "two" to probs.two, "three" to probs.three,
            "four" to probs.four, "six" to probs.six, "wicket" to probs.wicket,
            "wide" to probs.wide
        )
        val totalProb = probsByKey.values.sum()
        val rand = rng.nextDouble() * totalProb
        var cumulative = 0.0
        var outcomeType = "dot"
        for ((key, value) in probsByKey) {
            cumulative += value
            if (rand <= cumulative) {
                outcomeType = key
                break
            }
        }

        // A mis-executed length that ballooned into a batsman-friendly
        // full toss / long hop makes an edge far less likely — the ball
        // basically has no lateral movement or pace variation for the
        // bat to mistime against.
        val isMishitLength = bowlingDecision.actualLength == MisExecutedLength.FULL_TOSS ||
            bowlingDecision.actualLength == MisExecutedLength.LOW_FULL_TOSS ||
            bowlingDecision.actualLength == MisExecutedLength.LONG_HOP

        var runs = 0
        var isWicket = false
        var isWide = false
        var isNoBall = false
        var extraRuns = 0
        var dismissalType: DismissalType? = null
        var isEdge: Boolean? = null

        // Leave: no timing and no shot. The ball goes through to the keeper unless it would have
        // hit the stumps (then bowled, or LBW if it was on the pads). A wide stays a wide, and a
        // no-ball or free hit protects him as usual.
        var leftAlone = false
        var leaveDismissal: DismissalType? = null
        if (battingDecision?.shot == NamedShot.LEAVE) {
            leftAlone = true
            if (outcomeType != "wide") {
                if (!protectedFromDismissal && rng.nextDouble() < leaveHitsStumpsChance(bowlingDecision)) {
                    outcomeType = "wicket"
                    leaveDismissal = leaveDismissalType(bowlingDecision.line, rng)
                } else {
                    outcomeType = "dot"
                }
            }
        }

        when (outcomeType) {
            "one" -> runs = 1
            "two" -> runs = 2
            "three" -> runs = 3
            "four" -> {
                runs = 4
                // Decide once whether this boundary was a clean shot or
                // an edge. Every downstream description (on-screen
                // text, screen-reader announcement, AI voice
                // commentary) reads this same flag.
                isEdge = rng.nextDouble() < (if (isMishitLength) 0.08 else 0.3)
            }
            "six" -> {
                runs = 6
                isEdge = rng.nextDouble() < (if (isMishitLength) 0.05 else 0.2)
            }
            "wicket" -> {
                isWicket = true
                // Decide the dismissal type once here. The eventual
                // MatchState.recordWicketFall()/scorecard/stats consume
                // this exact value, and generateCommentary below picks
                // its phrase from the matching pool, so the text, the
                // AI voice clip, and the recorded dismissal can never
                // disagree.
                //
                // A wicket that came from
                // applyFieldPlacementToProbabilities' wicket boost (an
                // aerial shot into a well-placed deep fielder) should
                // actually BE a caught dismissal, not a random bowled/
                // lbw/caught pick — otherwise the commentary would
                // describe a clean-bowled delivery on a ball the field
                // placement is what actually got the batter out.
                // Weighted rather than forced, since the base
                // (non-fielding) wicket chance the ball already carried
                // could still have been a genuine bowled/lbw on its own
                // merits.
                // More catches (MORE_CATCHES): the mix used to be 1 : 1 : 1 (3 : 1 : 1 with a placed deep fielder), so only about
                // a third of the wickets were catches. Now about 57% (80% with a placed fielder, 67% for a mistimed bad shot).
                val dismissalTypes = (when {
                    fieldingCatchOpportunity -> if (MORE_CATCHES) dismissalMix(8, 1, 1) else dismissalMix(3, 1, 1)
                    badShotWicket && MORE_CATCHES -> dismissalMix(6, 2, 1)
                    MORE_CATCHES -> dismissalMix(4, 2, 1)
                    else -> dismissalMix(1, 1, 1)
                }).toMutableList()
                // A stumping is only possible when the batter has stepped out of the crease
                // (the swipe-right "step out / advance" intent). Spin brings the keeper up to the stumps.
                if (battingDecision?.intent == IntentDirection.RIGHT) {
                    val stumpingWeight = if (bowlingDecision.bowlingStyle == BowlingStyle.SPIN) 5 else 3
                    repeat(stumpingWeight) { dismissalTypes.add(DismissalType.STUMPED) }
                }
                // A ball outside off stump or outside leg stump cannot bowl the batter, and cannot be lbw: if he is out
                // to it, it is caught (or stumped when he has stepped out).
                if (bowlingDecision.line == BowlingLine.OUTSIDE_OFF || bowlingDecision.line == BowlingLine.OUTSIDE_LEG) {
                    dismissalTypes.removeAll { it == DismissalType.BOWLED || it == DismissalType.LBW }
                    if (dismissalTypes.isEmpty()) dismissalTypes.add(DismissalType.CAUGHT)
                }
                var pickedKind = dismissalTypes[(rng.nextDouble() * dismissalTypes.size).toInt().coerceAtMost(dismissalTypes.size - 1)]
                // Caught and bowled is rare: roughly one match in five or six.
                if (pickedKind == DismissalType.CAUGHT && rng.nextDouble() < caughtAndBowledChance(matchState.format)) {
                    pickedKind = DismissalType.CAUGHT_AND_BOWLED
                }
                dismissalType = pickedKind
                if (leaveDismissal != null) dismissalType = leaveDismissal
                if (dismissalType == DismissalType.CAUGHT) {
                    // Edge caught behind/in the slips vs. mistimed and
                    // caught in the outfield — again decided once and
                    // reused everywhere. A fielding-assisted catch is
                    // specifically the latter: a skied shot taken by a
                    // fielder standing in the right spot, not an edge.
                    isEdge = if (fieldingCatchOpportunity) false else rng.nextDouble() < 0.5
                }
            }
            "wide" -> {
                isWide = true
                // Patch 601: how far the wide went, so the ball reports itself and a line can be written from it.
                //
                // One is the keeper taking it. Two or three is it getting past him and being run down. Five is the
                // boundary - the wide plus four. Every one of those runs is a WIDE and not a bye: the laws do not turn a
                // run off a wide into a bye, so they all stay in extraRuns and byes stays zero. A line can tell a five
                // from an ordinary wide by extraRuns == 5, and a two or a three by extraRuns, without guessing.
                val far = rng.nextDouble()
                extraRuns = when {
                    far < 0.70 -> 1
                    far < 0.90 -> 2
                    far < 0.97 -> 3
                    else -> 5
                }
            }
            "noBall" -> {
                isNoBall = true
                extraRuns = 1
                // Free hit logic could be added here
            }
            else -> runs = 0 // dot
        }

        if (noBallCalled) {
            isNoBall = true
            extraRuns = 1
        }

        // Patch 602: a wide that beats a batter who is out of his ground is a stumping, and the keeper is the man who
        // does it. It is still a wide - the run and the re-bowl both stand - and a no-ball or a free hit still protects
        // him, because a stumping is not a run out. The step-out is the game's own existing signal for a batter out of
        // his crease, the same one a stumping off a normal ball reads.
        var stumpedOffAWide = false
        if (isWide && !protectedFromDismissal && battingDecision?.intent == IntentDirection.RIGHT &&
            rng.nextDouble() < WIDE_STUMPING_CHANCE
        ) {
            stumpedOffAWide = true
        }

        // A run out: only on a ball that is being run for (1 to 3), and at most MAX_RUN_OUTS_PER_INNINGS in an innings.
        // Patch 487: a no-ball and a free hit protect the batter from being bowled, caught, stumped or given out lbw. They do
        // not protect him from being run out, which is the one dismissal that can happen on either, so the protection is no
        // longer asked about here. This is the only place a run out is made, so nothing else opens up with it.
        var outBatterId: String? = null
        var outFielderName: String? = null
        var outFielderPosition: String? = null
        var outBatterName: String? = null
        // Patch 602: the stumping off a wide decided just above, applied here where the ball's own dismissal fields are.
        // It is the striker who is out, and the block just below names the keeper who did it.
        if (stumpedOffAWide) {
            isWicket = true
            dismissalType = DismissalType.STUMPED
            outBatterId = batsman.id
            outBatterName = batsman.name
        }
        // A stumping is the keeper's work (patch 206): name him, so the scorecard, the announcement and the spoken line all say who did it instead of "the keeper".
        if (isWicket && dismissalType == DismissalType.STUMPED) {
            val keeper = matchState.bowlingTeam.players.firstOrNull { it.id == matchState.bowlingTeam.wicketkeeperId }
                ?: matchState.bowlingTeam.players.firstOrNull { it.role == PlayerRole.WICKETKEEPER }
            outFielderName = keeper?.name
            outFielderPosition = "behind the stumps"
        }
        if (!isWicket && !isWide && runs in 1..3) {
            val runOutsSoFar = matchState.ballByBall.count { it.dismissalType == DismissalType.RUN_OUT }
            if (runOutsSoFar < MAX_RUN_OUTS_PER_INNINGS && rng.nextDouble() < runOutChance(minOf(matchState.oversLimit, 90), runs)) {
                isWicket = true
                dismissalType = DismissalType.RUN_OUT
                isEdge = null
                // Going for the last run is what ran him out, so that run does not count.
                runs -= 1
                val out = if (rng.nextBoolean()) matchState.currentBatsmen.first else matchState.currentBatsmen.second
                outBatterId = out.id
                outBatterName = out.name
                outFielderName = matchState.bowlingTeam.players.filter { it.id != bowler.id }.randomOrNull(rng)?.name ?: bowler.name
            }
        }

        // Patch 562: the tailender farming the strike refuses the second run. He takes the single and keeps his
        // partner at the other end, which is what a number eleven does with a set batsman. The runs, the batter's
        // figures, the spoken line and the score all say one, because the decision is taken here and not in the
        // commentary.
        if (battingDecision?.farmStrike == true && runs == 2 && !isWicket && !isWide && !isNoBall) runs = 1

        // BYES AND LEG BYES (patch 128): a ball the batter did not score off (a leave, a miss, a block that went astray) that the keeper does not stop, or that
        // hits his body, and they run: 1 run most often, 2 often, 3 very rarely. About BYES_PER_MATCH of them in a match, whatever the format. Not off the bat, so
        // not the batter's runs and not charged to the bowler; extraRuns carries them, so the team's score and the partnership count them.
        var byes = 0
        var legByes = 0
        // (Patch 129: also on a no-ball, where the penalty run stays the bowler's and the byes are not, and in a Super Over.)
        if (BYES_ENABLED && outcomeType == "dot" && !isWicket && !isWide) {
            val ballsInMatch = if (matchState.format == MatchFormat.TEST) 1500.0 else 2.0 * 6.0 * minOf(matchState.oversLimit, 90)
            val perBall = (BYES_PER_MATCH / ballsInMatch).coerceIn(0.0008, 0.02)
            if (rng.nextDouble() < perBall / BYE_DOT_SHARE) {
                val roll = rng.nextDouble()
                val taken = when {
                    roll < 0.03 -> 3
                    roll < 0.33 -> 2
                    else -> 1
                }
                val legSide = bowlingDecision.line == BowlingLine.LEG_STUMP || bowlingDecision.line == BowlingLine.OUTSIDE_LEG
                val legBye = !leftAlone && rng.nextDouble() < (if (legSide) 0.65 else 0.4)
                if (legBye) legByes = taken else byes = taken
                extraRuns += taken
            }
        }

        // Who took the catch, worked out from where the ball went (not at random). Caught and bowled
        // is the bowler himself. (Run-outs name their fielder above.)
        if (isWicket && dismissalType == DismissalType.CAUGHT_AND_BOWLED) {
            outFielderName = bowler.name
        } else if (isWicket && dismissalType == DismissalType.CAUGHT) {
            val taken = resolveCatcher(matchState, bowler, battingDecision, isEdge, rng)
            outFielderName = taken?.name
            outFielderPosition = taken?.position
        }

        // PAD HIT (patch 142): the ball hit the batter's pad or body, so the fielding side may appeal: an LBW the game decided, leg byes, and now and then a dot ball
        // on the stumps' line. It changes nothing about the ball; it only lets the appeal screen come up (UmpireDecisions).
        val padHit = !isNoBall && !isWide && (
            (isWicket && dismissalType == DismissalType.LBW) || legByes > 0 ||
                (outcomeType == "dot" && !isWicket && byes == 0 && !leftAlone &&
                    bowlingDecision.line != BowlingLine.OUTSIDE_OFF && bowlingDecision.line != BowlingLine.OUTSIDE_LEG &&
                    rng.nextDouble() < UmpireDecisions.PAD_HIT_DOT_CHANCE)
            )
        // Patch 595: worked out once. This used to be asked twice, for the name and then for the position.
        val chaser = BallCommentary.chaserFor(matchState, battingDecision)
        val result = BallOutcome(
            runs = runs, isWicket = isWicket, isWide = isWide, isNoBall = isNoBall, extraRuns = extraRuns,
            batsmanId = batsman.id, bowlerId = bowler.id, commentary = "",
            dismissalType = dismissalType, isEdge = isEdge,
            bowlingQualityTier = bowlingDecision.qualityTier, bowlingActualLength = bowlingDecision.actualLength,
            outBatsmanId = outBatterId, fielderName = outFielderName, fielderPosition = outFielderPosition, leftAlone = leftAlone,
            byes = byes, legByes = legByes, padHit = padHit,
            speedKmh = bowlingDecision.speedKmh, bowlingLine = bowlingDecision.line, bowlingVariation = bowlingDecision.variation,
            bowlingSwing = bowlingDecision.swingType,
            shot = battingDecision?.shot, shotIntent = battingDecision?.intent, shotTiming = battingDecision?.takeIf { it.timed }?.timingTier,
            shotSector = battingDecision?.let { BattingSystem.getShotDirection(it.shot, it.intent)?.sector },
            shotAerial = battingDecision?.let { BattingSystem.getShotDirection(it.shot, it.intent)?.isAerial } ?: false,
            chaserName = chaser?.name,
            chaserPosition = chaser?.position,
            chaserSector = chaser?.sector,
            strikerName = batsman.name,
            bowlerSpin = bowlingDecision.bowlingStyle == BowlingStyle.SPIN,
            // Patch 594: the ball's place in the innings. A wide or a no ball does not advance score.balls, so it takes the
            // number of the delivery that follows it, which is how Cricbuzz numbers one.
            overNumber = matchState.score.overs,
            ballInOver = matchState.score.balls + 1
        )
        // Patch 631: where this ball leaves the match (shape E of the text commentary design). Built here because an outcome is
        // one ball and the score is not on it: the score, the figures and the stand belong to the match the ball was bowled in,
        // and nothing downstream can rebuild them from the ball. Carried on the ball itself, so the phone and the server word it
        // from the same facts without either of them working anything out again. The state it is read off is the engine's own
        // pure applyBallOutcome, so the numbers are the scoreboard's, not a second guess at them.
        val ball = result.copy(ballContext = BallContext.of(matchState, result))
        val prefix = BallCommentary.numberPrefix(ball)
        val playText = if (leftAlone && !isWicket && !isWide && byes + legByes == 0) {
            BallCommentary.generate(ball, batsman.name, bowler.name) ?: (prefix + leaveText(batsman.name))
        } else {
            generateCommentary(ball, outBatterName ?: batsman.name, bowler.name)
        }
        // A no-ball is announced first; if the batter also hit it, what he did follows. Patch 594: the number stays at the
        // front of the entry, where Cricbuzz has it, so the no-ball sentence goes after it rather than before it.
        val commentary = when {
            noBallText == null -> playText
            runs == 0 && byes + legByes == 0 -> prefix + noBallText
            else -> prefix + noBallText + " " + playText.removePrefix(prefix)
        }
        return ball.copy(commentary = commentary)
    }

    private class CatchTaken(val name: String, val position: String?)

    /**
     * Works out who holds a catch from where the ball actually went, instead of picking a fielder
     * at random:
     * - An edge goes behind the bat: to a slip or gully (a leg slip for a leg-side edge) if the
     *   field has one, otherwise to the wicketkeeper, who takes most of them anyway.
     * - A shot struck in the air goes to the fielder standing in that part of the ground: the deep
     *   fielder first (the catch the field-placement odds are built on), else a short or close one.
     * - If nobody stands in that part, the nearest fielder round the ground takes it.
     * The bowler and the keeper are never in the placed field, so they are handled separately.
     */
    private fun resolveCatcher(
        matchState: MatchState,
        bowler: Player,
        decision: BattingDecision?,
        isEdge: Boolean?,
        // Patch 301: same seam as simulateBall, so who takes the catch is part of the seeded ball.
        rng: Random = Random.Default
    ): CatchTaken? {
        val team = matchState.bowlingTeam
        val keeperId = team.wicketkeeperId ?: team.players.find { it.role == PlayerRole.WICKETKEEPER }?.id
        val keeper = team.players.find { it.id == keeperId && it.id != bowler.id }
        val placed = matchState.fieldPlacements.filter { it.playerId != bowler.id && it.playerId != keeperId }
        fun taken(p: FieldPlacement): CatchTaken? =
            team.players.find { it.id == p.playerId }?.let {
                CatchTaken(it.name, "at " + FieldingSystem.getPositionLabel(p).lowercase())
            }
        val direction = decision?.let { BattingSystem.getShotDirection(it.shot, it.intent) }
        val legSide = setOf(
            FieldingSector.LEG_SLIP, FieldingSector.SQUARE_LEG, FieldingSector.MID_WICKET,
            FieldingSector.COW_CORNER, FieldingSector.MID_ON, FieldingSector.FINE_LEG
        )

        if (isEdge == true) {
            val onLegSide = direction != null && direction.sector in legSide
            val cordonSector = if (onLegSide) FieldingSector.LEG_SLIP else FieldingSector.SLIP_GULLY
            val cordon = placed.filter { it.sector == cordonSector }
            if (cordon.isNotEmpty() && (keeper == null || rng.nextDouble() < 0.5)) {
                taken(cordon.random(rng))?.let { return it }
            }
            if (keeper != null) return CatchTaken(keeper.name, "behind the stumps")
        }

        if (direction != null) {
            val inSector = placed.filter { it.sector == direction.sector }
            val here = if (direction.isAerial) {
                inSector.firstOrNull { it.depth == FieldingDepth.DEEP } ?: inSector.firstOrNull { it.depth != FieldingDepth.DEEP }
            } else {
                inSector.firstOrNull { it.depth != FieldingDepth.DEEP } ?: inSector.firstOrNull()
            }
            val pick = here ?: placed.minByOrNull {
                FieldingSystem.sectorGapDegrees(it.sector, direction.sector) +
                    (if (direction.isAerial && it.depth == FieldingDepth.CLOSE) 40.0 else 0.0)
            }
            if (pick != null) taken(pick)?.let { return it }
        }

        placed.randomOrNull(rng)?.let { p -> taken(p)?.let { return it } }
        return keeper?.let { CatchTaken(it.name, "behind the stumps") }
    }

    private fun randomIndex(size: Int): Int = (Random.nextDouble() * size).toInt().coerceAtMost(size - 1)

    /** How likely a ball that is left alone would have hit the stumps, from its line, length and how well it was bowled. */
    private fun leaveHitsStumpsChance(decision: ResolvedBowlingDecision): Double {
        val lineChance = when (decision.line) {
            BowlingLine.OUTSIDE_OFF -> 0.0 // outside off stump: a ball that is left cannot hit the stumps
            BowlingLine.OFF_STUMP -> 0.40
            BowlingLine.MIDDLE_STUMP -> 0.65
            BowlingLine.LEG_STUMP -> 0.50
            BowlingLine.OUTSIDE_LEG -> 0.0 // outside leg stump: likewise
        }
        val lengthFactor = when (decision.actualLength) {
            BowlingLength.YORKER, BowlingLength.FULL, BowlingLength.HALF_VOLLEY -> 1.15
            MisExecutedLength.FULL_TOSS, MisExecutedLength.LOW_FULL_TOSS -> 1.15
            BowlingLength.GOOD_LENGTH -> 0.9
            BowlingLength.BACK_OF_LENGTH -> 0.55
            BowlingLength.SHORT, MisExecutedLength.LONG_HOP -> 0.2
            BowlingLength.BOUNCER -> 0.05
            else -> 0.8
        }
        val qualityFactor = when (decision.qualityTier) {
            BowlingQualityTier.PERFECT -> 1.3
            BowlingQualityTier.IDEAL -> 1.15
            BowlingQualityTier.GOOD -> 1.0
            BowlingQualityTier.BAD -> 0.8
            BowlingQualityTier.VERY_BAD -> 0.6
        }
        return (lineChance * lengthFactor * qualityFactor).coerceIn(0.0, 0.9)
    }

    /** A ball left alone that hits the stumps is bowled, unless it was on the pads, when it can be LBW. */
    private fun leaveDismissalType(line: BowlingLine, rng: Random = Random.Default): DismissalType {
        val lbwShare = when (line) {
            BowlingLine.OFF_STUMP -> 0.12
            BowlingLine.MIDDLE_STUMP -> 0.40
            BowlingLine.LEG_STUMP -> 0.35
            else -> 0.0
        }
        return if (rng.nextDouble() < lbwShare) DismissalType.LBW else DismissalType.BOWLED
    }

    private fun leaveText(batsmanName: String): String {
        val phrases = listOf(
            "$batsmanName leaves it alone and the keeper gathers it cleanly.",
            "No shot offered by $batsmanName, it goes straight through to the keeper.",
            "$batsmanName shoulders arms and lets it go."
        )
        return phrases[randomIndex(phrases.size)]
    }

    /** Run outs are "once or twice an innings": never more than this many. */
    private const val MAX_RUN_OUTS_PER_INNINGS = 2

    /**
     * The chance that a ball being run for (1, 2 or 3) ends in a run out. Scaled so that an
     * innings of any length averages about one run out (the cap above keeps it to two):
     * roughly 1.3 divided by the number of balls in an innings that are run for.
     */
    private fun runOutChance(oversLimit: Int, runs: Int): Double {
        val ballsRunFor = (oversLimit * 6 * 0.45).coerceAtLeast(6.0)
        val weight = when (runs) {
            1 -> 0.8
            2 -> 1.3
            else -> 1.8
        }
        return (1.3 / ballsRunFor * weight).coerceAtMost(0.05)
    }

    /**
     * The share of caught dismissals that are caught and bowled. Worked out from how many catches
     * a match of that length produces, so it happens about once in five or six matches.
     */
    private fun caughtAndBowledChance(format: MatchFormat): Double = when (format) {
        MatchFormat.T20 -> 0.03
        MatchFormat.ODI -> 0.02
        MatchFormat.TEST -> 0.02
        MatchFormat.T10 -> 0.04
        MatchFormat.FIVE_OVERS -> 0.06
        MatchFormat.ONE_OVER -> 0.08
    }

    /**
     * Generates commentary string based on outcome. Every phrase pool
     * here corresponds 1:1 with a commentary-library category used for
     * the AI voice duo (the eventual CommentaryLibrary.kt), keyed off
     * the same outcome fields (dismissalType, isEdge) so the text and
     * the AI voice never describe the ball differently.
     */
    fun generateCommentary(outcome: BallOutcome, batsmanName: String, bowlerName: String): String {
        // Cricbuzz style (patch 158): the delivery, the shot really played and where it went. An older ball without those facts falls through to the old lines.
        BallCommentary.generate(outcome, batsmanName, bowlerName)?.let { return it }
        val actualLength = outcome.bowlingActualLength
        val lengthPrefix = if (
            actualLength != null &&
            (actualLength == MisExecutedLength.FULL_TOSS || actualLength == MisExecutedLength.LOW_FULL_TOSS || actualLength == MisExecutedLength.LONG_HOP)
        ) {
            "${BowlingSystem.lengthLabel(actualLength)}! "
        } else {
            ""
        }

        if (outcome.isWicket) {
            if (outcome.dismissalType == DismissalType.RUN_OUT) {
                val phrases = listOf(
                    "Run out! A terrible mix-up and $batsmanName is short of the crease!",
                    "Direct hit! $batsmanName is well short, a brilliant run out."
                )
                return phrases[randomIndex(phrases.size)]
            }
            if (outcome.dismissalType == DismissalType.STUMPED) {
                val phrases = listOf(
                    "Stumped! $batsmanName is out of the crease and the keeper whips off the bails!",
                    "Beaten in the flight and stumped, $batsmanName has to go."
                )
                return phrases[randomIndex(phrases.size)]
            }
            if (outcome.dismissalType == DismissalType.CAUGHT_AND_BOWLED) {
                val phrases = listOf(
                    "Caught and bowled! $bowlerName takes a sharp catch off his own bowling, $batsmanName is out!",
                    "Straight back to the bowler and he holds on! $batsmanName is caught and bowled."
                )
                return phrases[randomIndex(phrases.size)]
            }
            if (outcome.dismissalType == DismissalType.BOWLED) {
                val phrases = listOf(
                    "OUT! $batsmanName has to go, bowled by $bowlerName!",
                    "Clean bowled! $bowlerName shatters the stumps!"
                )
                return phrases[randomIndex(phrases.size)]
            }
            if (outcome.dismissalType == DismissalType.LBW) {
                val phrases = listOf(
                    "LBW! Huge appeal and the finger goes up! $batsmanName is gone.",
                    "OUT! Trapped right in front, $batsmanName given out LBW."
                )
                return phrases[randomIndex(phrases.size)]
            }
            // caught: say who took it
            val taker = outcome.fielderName
            val caughtSuffix = if (taker == null) "" else " Caught by $taker" + (outcome.fielderPosition?.let { " $it" } ?: "") + "."
            if (outcome.isEdge == true) {
                val phrases = listOf(
                    "Edged and caught! $batsmanName has to depart after that thin edge.",
                    "There's the edge, and it's safely taken! $batsmanName is out."
                )
                return phrases[randomIndex(phrases.size)] + caughtSuffix
            }
            val phrases = listOf(
                "Caught! $batsmanName mistimes it and is caught in the deep.",
                "Skied it! Well taken by the fielder, $batsmanName has to go."
            )
            return phrases[randomIndex(phrases.size)] + caughtSuffix
        }

        // Byes and leg byes (patch 128): runs that did not come off the bat.
        if (outcome.byes > 0) {
            val w = when (outcome.byes) { 1 -> "a bye"; 2 -> "two byes"; else -> "three byes" }
            val phrases = listOf(
                "The ball beats the bat and the keeper, and they run $w.",
                "Missed by $batsmanName and the keeper cannot gather it cleanly: $w.",
                "Gets past everyone! That is $w to the total."
            )
            return phrases[randomIndex(phrases.size)]
        }
        if (outcome.legByes > 0) {
            val w = when (outcome.legByes) { 1 -> "a leg bye"; 2 -> "two leg byes"; else -> "three leg byes" }
            val phrases = listOf(
                "Off the pads and away! They run $w.",
                "It strikes $batsmanName on the body and runs away: $w.",
                "No bat on that one, it deflects off the pad and they take $w."
            )
            return phrases[randomIndex(phrases.size)]
        }

        if (outcome.runs == 6) {
            if (outcome.isEdge == true) {
                val phrases = listOf(
                    "Top edge! But that's sailed all the way for six!",
                    "Mistimed it completely, but it's still gone the distance for six!"
                )
                return lengthPrefix + phrases[randomIndex(phrases.size)]
            }
            val phrases = listOf(
                "SIX! $batsmanName smashes it out of the park!",
                "Huge hit! That's gone all the way for six!",
                "What a shot! $batsmanName clears the boundary with ease."
            )
            return lengthPrefix + phrases[randomIndex(phrases.size)]
        }

        if (outcome.runs == 4) {
            if (outcome.isEdge == true) {
                val phrases = listOf(
                    "Edged but safe! Runs away for four.",
                    "Thick outside edge, but that races away for four runs."
                )
                return lengthPrefix + phrases[randomIndex(phrases.size)]
            }
            val phrases = listOf(
                "FOUR! Beautiful cover drive by $batsmanName.",
                "Cracked away to the boundary for four!",
                "Pulled away powerfully by $batsmanName for four runs."
            )
            return lengthPrefix + phrases[randomIndex(phrases.size)]
        }

        if (outcome.runs == 1) return "$batsmanName pushes it into the gap for a single."
        if (outcome.runs == 2) return "Good running between the wickets, they come back for two."
        if (outcome.runs == 3) return "Great fielding in the deep, keeps it to three."
        if (outcome.runs == 5) return "Five runs! A mix-up in the field lets them steal an extra one."
        if (outcome.isWide) return "Wide ball signaled by the umpire."
        if (outcome.isNoBall) return "No ball! $bowlerName oversteps."

        val dotPhrases = listOf(
            "No run. Solid defense by $batsmanName.",
            "Beaten! Lovely delivery from $bowlerName.",
            "Straight to the fielder, no run.",
            "Dot ball."
        )
        return dotPhrases[randomIndex(dotPhrases.size)]
    }

    /**
     * Calculates win probability for the batting team. Very simplified
     * heuristic.
     */
    fun calculateWinProbability(matchState: MatchState): Int {
        if (matchState.currentInnings == 1 || matchState.target == null) return 50 // Start of match, or no target to chase yet

        val target = matchState.target ?: 0
        val currentRuns = matchState.score.runs
        val runsNeeded = target - currentRuns
        val wicketsLeft = (matchState.battingTeam.players.size - 1) - matchState.score.wickets

        val maxOvers = matchState.oversLimit
        val ballsBowled = matchState.score.overs * 6 + matchState.score.balls
        val ballsRemaining = if (matchState.test != null) TestMatch.ballsLeft(matchState) else maxOvers * 6 - ballsBowled

        if (runsNeeded <= 0) return 100
        if (ballsRemaining <= 0 && runsNeeded > 0) return 0
        if (wicketsLeft <= 0) return 0

        val rrr = runsNeeded / (ballsRemaining / 6.0) // Required Run Rate

        // Heuristic:
        // RRR < 6: High chance (>80%)
        // RRR 6-8: Good chance (60-80%)
        // RRR 8-10: Competitive (40-60%)
        // RRR 10-12: Tough (20-40%)
        // RRR > 12: Very tough (<20%)
        var prob = when {
            rrr < 6 -> 85.0
            rrr < 8 -> 70.0
            rrr < 10 -> 50.0
            rrr < 12 -> 30.0
            else -> 10.0
        }

        // Adjust for wickets in hand. If wickets are low, probability drops drastically.
        if (wicketsLeft < 3) prob *= 0.3
        else if (wicketsLeft < 5) prob *= 0.6

        return prob.roundToInt().coerceIn(0, 100)
    }
}
