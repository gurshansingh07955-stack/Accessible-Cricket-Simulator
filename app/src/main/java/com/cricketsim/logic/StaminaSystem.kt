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
 *
 * Patch 669: THE BREAKS GIVE SOMETHING BACK. A drinks break gives every man about twelve points of the stamina scale back and a
 * Test session break about twenty-seven (see [rests], [DRINKS_RECOVERY_POINTS], [SESSION_RECOVERY_POINTS]), so a bowler comes
 * back after lunch fresher than he left the field. Still no new field on MatchState: the breaks are read from the innings the
 * same way the drain is - a drinks break is due at the format's own over, and a Test's lunch, tea and stumps are on its clock
 * (TestMatch.breakAt) - so a match saved before this patch reads back with the recovery it would have had.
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
        val perBall = if (bowler.bowlingStyle == BowlingStyle.PACE) PACE_SPELL_DRAIN else SPIN_SPELL_DRAIN
        return walked(state, bowler.id, bowler = true, perBall = perBall, runningBall = false, captainView = false)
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
    fun batterStamina(state: MatchState, batter: Player = state.currentBatsmen.first): Double =
        walked(state, batter.id, bowler = false, perBall = BAT_DRAIN_PER_BALL, runningBall = true, captainView = false)

    /** Balls he has bowled in the last [window] balls of the innings, whoever else bowled in between. */
    fun recentBalls(state: MatchState, bowlerId: String, window: Int = 90): Int =
        state.ballByBall.takeLast(window).count { it.bowlerId == bowlerId }

    // -----------------------------------------------------------------------------------------------------------------
    // Patch 669: the breaks in an innings, and what they give back.
    // -----------------------------------------------------------------------------------------------------------------

    /** What a drinks break gives back, in points of the scale [percent] shows. */
    const val DRINKS_RECOVERY_POINTS = 12

    /** What a Test session break gives back. He asked for 25 to 30 per cent; this is the middle of that. */
    const val SESSION_RECOVERY_POINTS = 27

    /** The captain's window: his balls in the last fifteen overs, as [recentBalls] has it. */
    private const val RECENT_BALLS = 90

    /** One point of the scale [percent] shows, in the units the drain is counted in. */
    private fun points(value: Int): Double = value * (FULL - FLOOR) / 100.0

    /** One break in the innings: how many legal balls of it had been bowled when it was taken, and what it gave back. */
    data class Rest(val afterBalls: Int, val points: Double)

    /** Legal balls bowled in the innings being played (wides and no balls are not balls of the innings). */
    fun inningsLegalBalls(state: MatchState): Int = state.ballByBall.count { !it.isWide && !it.isNoBall }

    /**
     * The breaks this innings has had, in the order they came.
     *
     * A one-day match has one drinks break, at the format's own over (DrinksBreak.intervalFor: 10 in a T20, 25 in an ODI). A
     * Test has a session break on its clock at every lunch, tea and stumps (TestMatch.breakAt) and a drinks break in the
     * middle of each session (where TestMatch.drinksDue puts it). Balls lost to rain use up the clock without being bowled, so
     * they are taken off the clock to find the ball of this innings the break fell after; a rain stoppage in an earlier innings
     * makes that estimate a little rough, and nothing else here depends on it.
     */
    fun rests(state: MatchState): List<Rest> {
        val balls = inningsLegalBalls(state)
        val out = ArrayList<Rest>()
        val test = state.test
        if (test != null && state.format == MatchFormat.TEST) {
            val bowled = TestMatch.matchBalls(state)
            val before = bowled - balls
            val lost = test.lostBalls
            var k = 1
            while (k <= 90) {
                val clock = TestMatch.breakAt(state, k)
                if (clock > bowled + lost) break
                val here = clock - lost - before
                if (here in 1..balls) out.add(Rest(here, points(SESSION_RECOVERY_POINTS)))
                k++
            }
            k = 0
            while (k <= 90) {
                val start = TestMatch.breakAt(state, k)
                if (start > bowled + lost) break
                val size = TestMatch.breakAt(state, k + 1) - start
                if (size >= 48) {
                    val here = start + size / 2 - lost - before
                    if (here in 1..balls) out.add(Rest(here, points(DRINKS_RECOVERY_POINTS)))
                }
                k++
            }
        } else {
            val interval = DrinksBreak.intervalFor(state.format)
            if (interval != null && balls >= interval * 6) out.add(Rest(interval * 6, points(DRINKS_RECOVERY_POINTS)))
        }
        out.sortBy { it.afterBalls }
        return out
    }

    /** Legal balls bowled before this player's first ball of the innings; -1 if he has not had one. */
    private fun firstBallLegal(state: MatchState, id: String, bowler: Boolean): Int {
        var legal = 0
        for (b in state.ballByBall) {
            val his = if (bowler) b.bowlerId == id else b.batsmanId == id
            if (his) return legal
            if (!b.isWide && !b.isNoBall) legal++
        }
        return -1
    }

    /**
     * The stamina read itself, walked through the innings ball by ball so the breaks can be taken in the order they happened: each
     * one gives back what it gives back, but only to a man who was already on the field when it came. Nothing else about the man
     * changes - the spell he is in the middle of is still the same spell, because a drinks break or a lunch is a rest, not the
     * end of an over - so a break can only ever lift the number, never wipe his day's work. With no breaks this is exactly the
     * old arithmetic: the spell at the end of the innings times [perBall], his balls in the innings times [WORKLOAD_DRAIN],
     * clamped at the floor and at full.
     */
    private fun walked(
        state: MatchState,
        id: String,
        bowler: Boolean,
        perBall: Double,
        runningBall: Boolean,
        captainView: Boolean
    ): Double {
        val heat = if (state.weather.temperatureC >= HEAT_FROM_C) HEAT_MULTIPLIER else 1.0
        val longForm = if (state.format == MatchFormat.TEST) TEST_MULTIPLIER else 1.0
        val scale = heat * longForm
        val balls = state.ballByBall
        val rests = rests(state)
        val first = firstBallLegal(state, id, bowler)
        var next = 0
        var legal = 0
        var spell = 0
        var hisBalls = 0
        var ran = 0
        var givenBack = 0.0
        // A break counts once the innings has reached the ball it came after, and only for a man who had already bowled or
        // batted by then. The second call after the loop is the break that falls on the innings' last ball.
        fun payRests() {
            while (next < rests.size && rests[next].afterBalls <= legal) {
                if (first in 0 until rests[next].afterBalls) givenBack += rests[next].points
                next++
            }
        }
        for (i in balls.indices) {
            payRests()
            val b = balls[i]
            val his = if (bowler) b.bowlerId == id else b.batsmanId == id
            if (his) {
                hisBalls++
                if (!captainView || i >= balls.size - RECENT_BALLS) spell++
                if (runningBall && b.runs in 2..3) ran++
            }
            if (!b.isWide && !b.isNoBall) legal++
        }
        payRests()
        val spellRate = if (bowler) perBall else 0.0
        val workload = if (bowler) WORKLOAD_DRAIN else BAT_DRAIN_PER_BALL
        val drain = (spell * spellRate + hisBalls * workload + ran * BAT_RUNNING_DRAIN) * scale
        // What the day's work leaves, on the scale the player sees, and then what the breaks gave back on top of it. The
        // recovery is added to the READ number, not to the raw drain, because the floor is where tiredness stops being
        // visible: a man who has bowled himself to the bottom of the scale is at nought, and a lunch that lifted him from
        // nought to twenty-seven is exactly what he asked for. Adding it to the drain instead would be swallowed whole by
        // the floor and a break would do nothing at all for the man who needs it most.
        val tired = (FULL - drain).coerceIn(FLOOR, FULL)
        return (tired + givenBack).coerceIn(FLOOR, FULL)
    }

    /**
     * What the break screen says about stamina, in one line: the break's own size, and where the man with the ball stands now.
     */
    fun breakLine(state: MatchState, session: Boolean): String {
        val bowler = state.currentBowler
        val level = percent(bowlerStamina(state, bowler))
        val back = if (session) SESSION_RECOVERY_POINTS else DRINKS_RECOVERY_POINTS
        val what = if (session) "A session break gives every bowler" else "A drinks break gives every bowler"
        return "$what about $back per cent of his stamina back. ${bowler.name} is on $level per cent."
    }

    /**
     * Patch 591: the same tiredness read the way a captain sees it rather than the way the next ball does.
     *
     * The delivery read starts a man's spell again the moment somebody else bowls, which is right for the ball in his
     * hand - he has his breath back. A captain is judging a man's day, not his current over: a bowler who has sent down
     * thirty of the last thirty-six balls is tired even if the over before this one was somebody else's. So the spell
     * term here is his balls in the last fifteen overs rather than his unbroken run.
     */
    fun captainStamina(state: MatchState, bowler: Player): Double {
        val perBall = if (bowler.bowlingStyle == BowlingStyle.PACE) PACE_SPELL_DRAIN else SPIN_SPELL_DRAIN
        return walked(state, bowler.id, bowler = true, perBall = perBall, runningBall = false, captainView = true)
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
