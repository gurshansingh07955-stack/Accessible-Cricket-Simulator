package com.cricketsim.logic

/**
 * Patch 567: stamina, read from the innings rather than stored on it.
 *
 * A bowler's stamina is worked out from what has already happened in this innings - the balls he has bowled in one
 * unbroken spell, and the balls he has bowled in the innings - so there is no new field on MatchState, no save version
 * to move and nothing that can drift out of step with the scorecard. Rest is the same read: a man who has not bowled
 * for two overs has a spell of zero again, because the count stops at the first ball somebody else bowled. That is
 * what a rest between spells is.
 *
 * Two things cost him: the spell (effort, and pace more than spin) and the innings workload behind it. Heat adds to
 * both, and a Test day more than a one-day match. The floor means a tired bowler is a worse bowler, not a man who
 * cannot bowl.
 *
 * What it changes is execution, not intent: a tired man still aims at the same line and length, he hits it less often.
 * The cost is taken off the execution score in BowlingSystem.generateAiBowlingDecision.
 */
object StaminaSystem {

    const val FULL = 1.0

    /** A bowler at the end of a long day is worse, not useless. */
    const val FLOOR = 0.55

    /** Per ball of an unbroken spell. Pace costs about twice what spin does. */
    private const val PACE_SPELL_DRAIN = 0.0040
    private const val SPIN_SPELL_DRAIN = 0.0020

    /** Per ball bowled in the innings, however the spell was broken up. */
    private const val WORKLOAD_DRAIN = 0.0010

    /** At or above this temperature the heat takes its cut. */
    private const val HEAT_FROM_C = 30
    private const val HEAT_MULTIPLIER = 1.30

    /** A day in the field in a Test costs more than a one-day match does. */
    private const val TEST_MULTIPLIER = 1.15

    /** The balls he has bowled without a break, counted back from the end of the innings. */
    fun spellBalls(state: MatchState, bowlerId: String): Int {
        var n = 0
        for (i in state.ballByBall.indices.reversed()) {
            if (state.ballByBall[i].bowlerId != bowlerId) break
            n++
        }
        return n
    }

    fun inningsBalls(state: MatchState, bowlerId: String): Int =
        state.ballByBall.count { it.bowlerId == bowlerId }

    /** 1.0 fresh, down to [FLOOR] at the end of a long spell on a hot day. */
    fun bowlerStamina(state: MatchState, bowler: Player = state.currentBowler): Double {
        val spell = spellBalls(state, bowler.id)
        val innings = inningsBalls(state, bowler.id)
        val perBall = if (bowler.bowlingStyle == BowlingStyle.PACE) PACE_SPELL_DRAIN else SPIN_SPELL_DRAIN
        val heat = if (state.weather.temperatureC >= HEAT_FROM_C) HEAT_MULTIPLIER else 1.0
        val longForm = if (state.format == MatchFormat.TEST) TEST_MULTIPLIER else 1.0
        val drain = (spell * perBall + innings * WORKLOAD_DRAIN) * heat * longForm
        return (FULL - drain).coerceIn(FLOOR, FULL)
    }

    /** Per ball faced. Standing there costs less than running the twos and threes. */
    private const val BAT_DRAIN_PER_BALL = 0.0022
    private const val BAT_RUNNING_DRAIN = 0.0015

    /** Balls this batter has faced in the innings in progress. */
    fun ballsFaced(state: MatchState, batterId: String): Int =
        state.ballByBall.count { it.batsmanId == batterId }

    /** Balls he had to run for: the twos and threes, which are the ones that empty the tank. */
    fun ballsRun(state: MatchState, batterId: String): Int =
        state.ballByBall.count { it.batsmanId == batterId && it.runs in 2..3 }

    /** 1.0 fresh, down to [FLOOR] deep into a long innings. */
    fun batterStamina(state: MatchState, batter: Player = state.currentBatsmen.first): Double {
        val faced = ballsFaced(state, batter.id)
        val run = ballsRun(state, batter.id)
        val heat = if (state.weather.temperatureC >= HEAT_FROM_C) HEAT_MULTIPLIER else 1.0
        val longForm = if (state.format == MatchFormat.TEST) TEST_MULTIPLIER else 1.0
        val drain = (faced * BAT_DRAIN_PER_BALL + run * BAT_RUNNING_DRAIN) * heat * longForm
        return (FULL - drain).coerceIn(FLOOR, FULL)
    }

    /** Balls he has bowled in the last [window] balls of the innings, whoever else bowled in between. */
    fun recentBalls(state: MatchState, bowlerId: String, window: Int = 90): Int =
        state.ballByBall.takeLast(window).count { it.bowlerId == bowlerId }

    /**
     * Patch 591: the same tiredness read the way a captain sees it rather than the way the next ball does.
     *
     * The delivery read starts a man's spell again the moment somebody else bowls, which is right for the ball in his
     * hand - he has his breath back. A captain is judging a man's day, not his current over: a bowler who has sent down
     * thirty of the last thirty-six balls is tired even if the over before this one was somebody else's. So the spell
     * term here is his balls in the last fifteen overs rather than his unbroken run.
     */
    fun captainStamina(state: MatchState, bowler: Player): Double {
        val recent = recentBalls(state, bowler.id)
        val innings = inningsBalls(state, bowler.id)
        val perBall = if (bowler.bowlingStyle == BowlingStyle.PACE) PACE_SPELL_DRAIN else SPIN_SPELL_DRAIN
        val heat = if (state.weather.temperatureC >= HEAT_FROM_C) HEAT_MULTIPLIER else 1.0
        val longForm = if (state.format == MatchFormat.TEST) TEST_MULTIPLIER else 1.0
        val drain = (recent * perBall + innings * WORKLOAD_DRAIN) * heat * longForm
        return (FULL - drain).coerceIn(FLOOR, FULL)
    }

    /** What tiredness costs a shot: points off the timing score, so a tired man mistimes more of what he plays. */
    fun battingCost(stamina: Double): Double = (FULL - stamina).coerceAtLeast(0.0) * 20.0

    /**
     * Patch 589: the scale the player sees. 100 is fresh and 0 is the floor, so the numbers the game speaks are the
     * numbers he was promised: 40 is where a bowler starts to look tired, 25 is where it is obvious, 0 is the bottom.
     * The internal floor stays where it is - this is a display of the range a bowler actually has, not a claim that he
     * can bowl himself to nothing.
     */
    fun percent(stamina: Double): Int =
        ((((stamina - FLOOR) / (FULL - FLOOR)) * 100.0) + 0.5).toInt().coerceIn(0, 100)

    /** The internal level that reads as forty per cent on that scale. Nothing above it is tired. */
    val TIRED_AT: Double = FLOOR + (FULL - FLOOR) * 0.40

    /** 0 while he is above forty per cent, rising to 1 at the floor. */
    private fun tiredness(stamina: Double): Double =
        ((TIRED_AT - stamina) / (TIRED_AT - FLOOR)).coerceIn(0.0, 1.0)

    /**
     * How much pace a man loses at the bottom: ten per cent of his speed, before the level's scale is applied. Patch 589
     * halved this from twenty because the loss now starts at forty per cent instead of the first ball, so the same total
     * arrived in a quarter of the range and read as a collapse rather than as tiredness.
     */
    private const val PACE_LOSS = 0.10

    /**
     * Patch 570: a tired man bowls slower. At the floor he has lost about a tenth of his pace on Medium, more on the
     * harder levels and less on Easy, and the loss is capped at a fifth so he is never reduced to a trundler.
     *
     * This is the one part of tiredness the player is told rather than left to work out, because it is printed: the
     * kilometres an hour in the reveal are the real speed of the ball, and the timing beat is computed from that same
     * number, so a slower ball gives the batter more time in his hands. Nothing was added to say it.
     */
    fun paceFactor(stamina: Double, difficulty: Difficulty? = null): Double {
        val scale = when (difficulty) {
            Difficulty.EASY -> 0.75
            Difficulty.HARD -> 1.15
            Difficulty.HARDEST -> 1.3
            else -> 1.0
        }
        // Patch 589: nothing comes off his pace until he is below forty per cent, and from there it comes off in a line
        // to the floor. A man at seventy per cent bowls exactly what he bowled at a hundred.
        val loss = tiredness(stamina) * PACE_LOSS * scale
        return (1.0 - loss).coerceIn(0.80, 1.0)
    }

    /**
     * What tiredness costs a delivery: points off the execution score, so the ball lands where he aimed less often, and
     * a wider spread on it, so the misses are bigger. Returned as (points, spread).
     */
    fun executionCost(stamina: Double): Pair<Double, Double> {
        // Patch 589: the loose ball follows the pace. Above forty per cent he bowls as well as he ever did; below it the
        // ball he intended arrives less often, and by the floor he is a visibly tired bowler rather than a broken one.
        val tired = tiredness(stamina)
        return (tired * 9.0) to (tired * 6.0)
    }
}
