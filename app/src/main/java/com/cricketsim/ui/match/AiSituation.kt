package com.cricketsim.ui.match

import com.cricketsim.logic.FieldingSystem
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.Player
import kotlin.math.abs

/**
 * How the AI reads the match, ported from pages/match.tsx's
 * computeBattingSituationalBias, computeBowlingSituationalBias and
 * selectAiNextBatsman (plus the over-by-over tally behind the batting
 * one). They live in the web's match.tsx rather than helpers/ — the
 * web keeps them out of battingSystem.tsx/bowlingSystem.tsx so those
 * stay decoupled from MatchState — which is why they weren't part of the
 * logic-layer port. Every consumer already accepts the number:
 * BattingSystem.generateAiBattingDecision (situationalAggressionBias),
 * BowlingSystem.generateAiBowlingDecision and
 * FieldingSystem.generateAiFieldPlacements (situationalBias) and
 * MatchStateMachine.changeBowler (situationalBias). Until now
 * MatchSimulation passed 0.0 to all of them, so the AI played a flat,
 * situation-blind game: it never pressed harder when behind, never
 * protected wickets in a collapse and never went for the death overs.
 *
 * All thresholds and coefficients below are exact matches to the web
 * source; read its doc comments for why each sits where it does (they
 * record real rebalancing passes).
 */
object AiSituation {

    /**
     * Runs conceded in each of the last three COMPLETED overs of this
     * innings (wides and no-balls count, same as the web's tally),
     * oldest first. The web keeps this in a ref that it updates as overs
     * finish; deriving it from the ball-by-ball history instead gives
     * the same numbers with no extra state to keep in sync — it resets
     * with each innings because `ballByBall` does.
     */
    fun recentOverRuns(state: MatchState): List<Int> {
        val overs = mutableListOf<Int>()
        var runsThisOver = 0
        var legalBalls = 0
        for (ball in state.ballByBall) {
            runsThisOver += ball.runs + ball.extraRuns
            if (!ball.isWide && !ball.isNoBall) {
                legalBalls++
                if (legalBalls == 6) {
                    overs.add(runsThisOver)
                    runsThisOver = 0
                    legalBalls = 0
                }
            }
        }
        return overs.takeLast(3)
    }

    /**
     * How the AI BATTING side should feel right now: -1 (pull back,
     * protect wickets) to +1 (must push on). Built around the three
     * phases of a limited-overs innings:
     * - Powerplay: counter-attack the fielding restrictions (0.5).
     * - Middle overs: build at a real tempo (0.3), and if the last 2-3
     *   overs have all fallen short of 7 an over, break out into the
     *   same full attack the death overs use.
     * - Death overs (last 20%, never in Tests): attack in full almost
     *   regardless (0.95; 0.55 with only one wicket left).
     * An early collapse (2+ down inside the first 35%) overrides the
     * baseline to rebuild first, and a chase's required run rate pushes
     * the other way. Bowler matchup goes on top: go after a weak
     * part-timer, respect a genuine strike bowler.
     */
    fun battingBias(state: MatchState, recentOverRuns: List<Int>): Double {
        if (state.test != null) return com.cricketsim.logic.TestMatch.battingBias(state)
        val totalOvers = state.oversLimit
        val oversDone = state.score.overs + state.score.balls / 6.0
        val wicketsDown = state.score.wickets
        val progress = if (totalOvers > 0) oversDone / totalOvers else 0.0
        val isPowerplayNow = FieldingSystem.isRestrictedBall(state, state.score.overs * 6 + state.score.balls)
        val isDeathOversNow = state.format != MatchFormat.TEST && totalOvers > 0 && progress >= 0.8
        // Used for BOTH the death overs and the "middle build has stalled"
        // break-out, so breaking out attacks exactly as hard as the death
        // overs do, not a watered-down version.
        val fullAttackBias = if (wicketsDown >= 9) 0.55 else 0.95

        // --- Phase baseline ---
        var bias: Double
        if (isDeathOversNow) {
            bias = fullAttackBias
        } else if (isPowerplayNow) {
            bias = 0.5
        } else {
            bias = 0.3
            val recentWindow = recentOverRuns.takeLast(3)
            val buildHasStalled = recentWindow.size >= 2 && recentWindow.all { it < 7 }
            if (buildHasStalled) bias = fullAttackBias
        }

        // --- Wicket preservation (skipped in the death overs) ---
        if (!isDeathOversNow) {
            if (progress < 0.35 && wicketsDown >= 2) {
                bias -= minOf(0.9, 0.35 + (wicketsDown - 1) * 0.2) // 2 -> -0.55, 3 -> -0.75, 4+ -> -0.9
            } else {
                val expectedWicketsByNow = progress * 7
                if (wicketsDown > expectedWicketsByNow + 1.5) {
                    bias -= minOf(0.4, (wicketsDown - expectedWicketsByNow) * 0.12)
                }
            }
        }

        // --- Chasing: required run rate pushes the other way ---
        val target = state.target
        if (state.currentInnings == 2 && target != null) {
            val runsNeeded = maxOf(0, target - state.score.runs)
            val ballsBowled = state.score.overs * 6 + state.score.balls
            val ballsRemaining = maxOf(1, totalOvers * 6 - ballsBowled)
            val requiredRunRate = runsNeeded / (ballsRemaining / 6.0)
            if (requiredRunRate > 8) {
                bias += minOf(0.9, (requiredRunRate - 8) * 0.1)
            } else if (requiredRunRate < 4 && wicketsDown <= 4) {
                bias -= 0.15 // no rush, protect wickets
            }
        }

        // --- Bowler targeting ---
        val bowlerRating = state.currentBowler.bowlingRating
        if (bowlerRating < 65) bias += 0.25 else if (bowlerRating > 88) bias -= 0.2

        return bias.coerceIn(-1.0, 1.0)
    }

    /**
     * How the AI BOWLING side should approach the match right now, from
     * ITS OWN perspective: -1 (contain, classic run-saving) to +1 (attack
     * for wickets). Reacts to the current batting side's situation
     * whether that side is the user or the AI. Also used to pick the
     * AI's field (attacking / balanced / containing) and its next bowler.
     */
    /**
     * Patch 563: the conditions, which until now only the toss looked at. A dusty pitch with spin in the side is worth
     * pressing on; a flat one is not; a small ground late in the innings is the time to spread rather than attack; and
     * cloud is the morning to give it to the quicks. It is a nudge, not a rule: the largest it can move the bias is
     * 0.25, which is less than one collapse or one hard chase moves it.
     */
    private fun conditionsNudge(state: MatchState): Double {
        val stadium = com.cricketsim.logic.StadiumData.getStadiumById(state.stadiumId)
        var nudge = 0.0
        val hasSpin = state.bowlingTeam.players.any {
            it.bowlingStyle == com.cricketsim.logic.BowlingStyle.SPIN &&
                (it.role == com.cricketsim.logic.PlayerRole.BOWLER || it.role == com.cricketsim.logic.PlayerRole.ALL_ROUNDER)
        }
        when (state.pitchType) {
            com.cricketsim.logic.PitchType.DUSTY -> if (hasSpin) nudge += 0.15
            com.cricketsim.logic.PitchType.GREEN, com.cricketsim.logic.PitchType.BOWLING -> nudge += 0.1
            com.cricketsim.logic.PitchType.BATTING -> nudge -= 0.1
            else -> Unit
        }
        if (stadium != null && stadium.boundarySize == com.cricketsim.logic.BoundarySize.SMALL && state.oversLimit > 0) {
            val progress = (state.score.overs + state.score.balls / 6.0) / state.oversLimit
            if (progress > 0.6) nudge -= 0.15
        }
        when (state.weather.condition) {
            com.cricketsim.logic.WeatherCondition.OVERCAST, com.cricketsim.logic.WeatherCondition.LIGHT_RAIN -> nudge += 0.1
            else -> Unit
        }
        return nudge
    }

    fun bowlingBias(state: MatchState): Double {
        if (state.test != null) {
            return (com.cricketsim.logic.TestMatch.bowlingBias(state) + conditionsNudge(state)).coerceIn(-1.0, 1.0)
        }
        val totalOvers = state.oversLimit
        val oversDone = state.score.overs + state.score.balls / 6.0
        val wicketsDown = state.score.wickets
        val progress = if (totalOvers > 0) oversDone / totalOvers else 0.0

        var bias = 0.0

        // Batting side already fragile: press home the advantage.
        if (progress < 0.35 && wicketsDown >= 3) {
            bias += minOf(0.6, 0.2 + (wicketsDown - 2) * 0.12)
        }

        val target = state.target
        if (state.currentInnings == 2 && target != null) {
            val runsNeeded = maxOf(0, target - state.score.runs)
            val ballsBowled = state.score.overs * 6 + state.score.balls
            val ballsRemaining = maxOf(1, totalOvers * 6 - ballsBowled)
            val requiredRunRate = runsNeeded / (ballsRemaining / 6.0)
            // A cruising chase can't be stopped by containing alone: attack.
            if (requiredRunRate < 5 && wicketsDown <= 5) {
                bias += 0.25
            } else if (requiredRunRate > 11) {
                // The batting side is forced to gamble anyway: containing
                // pressure makes that gamble riskier.
                bias -= 0.2
            }
        }

        // Classic containing phase (death overs), unless the tail is exposed.
        if (progress > 0.85 && 10 - wicketsDown >= 3) {
            bias -= 0.4
        }

        // Patch 563: and the ground and the sky, which the captain has been ignoring.
        bias += conditionsNudge(state)

        // Patch 565: and the man himself. A batter two balls into his innings is the one to attack: the field comes in
        // and the lengths go fuller, which is what a captain does the moment a wicket falls. A set batter is the middle
        // overs' ordinary balanced field, which is what the baseline already is, so nothing is added for him.
        val faced = state.currentInningsData.batsmanStats.firstOrNull { it.playerId == state.currentBatsmen.first.id }?.ballsFaced ?: 0
        if (faced < 12) bias += 0.15

        return bias.coerceIn(-1.0, 1.0)
    }

    /**
     * Picks the AI's next batsman from those yet to bat. Under real
     * pressure in EITHER direction (|bias| >= 0.3 — protecting a wobbling
     * innings or needing to accelerate) it sends in the best available
     * batsman; otherwise it follows the fixed squad order, like a real
     * side's established lineup.
     */
    /**
     * Patch 562: is the man on strike the one who should be giving it back? He is clearly the weaker batter - twelve
     * rating points or more below his partner - and his partner is set, twelve balls in. Then the single is worth more
     * to the side than anything he might hit.
     */
    fun farming(state: MatchState): Boolean {
        val striker = state.currentBatsmen.first
        val partner = state.currentBatsmen.second
        val partnerStats = state.currentInningsData.batsmanStats.firstOrNull { it.playerId == partner.id }
        return striker.battingRating + 12 <= partner.battingRating && (partnerStats?.ballsFaced ?: 0) >= 12
    }

    /** The parts of the ground that count as the leg side for a right-hander; the off side is everything else. */
    private val LEG_SIDE: Set<com.cricketsim.logic.FieldingSector> = setOf(
        com.cricketsim.logic.FieldingSector.MID_WICKET, com.cricketsim.logic.FieldingSector.SQUARE_LEG,
        com.cricketsim.logic.FieldingSector.FINE_LEG, com.cricketsim.logic.FieldingSector.LEG_SLIP,
        com.cricketsim.logic.FieldingSector.COW_CORNER, com.cricketsim.logic.FieldingSector.MID_ON
    )

    /**
     * Patch 560: what the bowler should know about the man in front of him. Nothing here is a new fact about cricket,
     * it is a reading of what the innings has already recorded: how long he has been in, and where his runs have come.
     */
    fun deliveryPlan(state: MatchState): com.cricketsim.logic.AiDeliveryPlan {
        val striker = state.currentBatsmen.first
        val stats = state.currentInningsData.batsmanStats.firstOrNull { it.playerId == striker.id }
        val areas = FieldingSystem.scoringAreas(state.ballByBall, striker.id)
        val leg = areas.filter { it.first in LEG_SIDE }.sumOf { it.second }
        val total = areas.sumOf { it.second }
        return com.cricketsim.logic.AiDeliveryPlan(
            batterRating = striker.battingRating,
            ballsFaced = stats?.ballsFaced ?: 0,
            legSideShare = if (total > 0) leg.toDouble() / total else 0.5,
            oversBowled = state.currentInningsData.bowlerStats.firstOrNull { it.playerId == state.currentBowler.id }?.overs ?: 0
        )
    }

    fun selectNextBatsman(available: List<Player>, situationalBias: Double): Player? {
        // `available` is in batting order (an XI is always kept in batting order), so the
        // default is simply the next man in. Under real pressure the AI promotes its best
        // remaining BATSMAN -- a specialist bowler is never "the best batsman" while any
        // other batter is still to come.
        if (abs(situationalBias) >= 0.3) {
            val specialists = available.filter { it.role != com.cricketsim.logic.PlayerRole.BOWLER }
            val best = specialists.ifEmpty { available }.maxByOrNull { it.battingRating }
            if (best != null) return best
        }
        return available.firstOrNull()
    }
}
