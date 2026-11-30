package com.cricketsim.logic

import kotlin.random.Random

/**
 * How one ball turns out when NOBODY is controlling either side (tournament matches the user
 * does not play). The live match screen's engine (MatchEngine.simulateBall) is built around a
 * human player's gestures: its "AI batter" times the ball better than its "AI bowler" bowls it,
 * which is fine when a person is bowling or batting against it, but between two AI sides it
 * produced 230-260 runs an innings, a hundred nearly every match and bowlers who never took
 * wickets. This model replaces ONLY the dice for AI-v-AI balls; everything after the dice (the
 * scorecard, strike rotation, bowler changes, fields, rain and DLS, Super Overs) still runs
 * through the normal match code, because the ball is handed back through
 * MatchSimulation.simulateOneBall's `outcomeOverride`.
 *
 * WHAT DECIDES A BALL (all of it is real match context, none of it is a free dice roll):
 *  - the BATTER's rating against the BOWLER's rating (a star against a part-timer scores faster
 *    and is out less; a number eleven against a front-line bowler is the reverse);
 *  - how SET the batter is (new batters are vulnerable, settled ones score freer), and a small
 *    pull-back after a big score so hundreds stay rare;
 *  - the PHASE of the innings (powerplay: boundaries; middle: strike rotation; death: big hitting
 *    and wickets);
 *  - the PITCH (flat, green, dusty: spinners get more from a dusty one) and the GROUND
 *    (boundary size, dew in a night chase, altitude), straight from WeatherSystem's
 *    stadium effects;
 *  - the CHASE: a steep required rate means risks (more boundaries and more wickets), a
 *    comfortable one means caution.
 *
 * CALIBRATION. The numbers below were tuned against a simulation of whole innings until an
 * average side makes about 150 on a balanced pitch (about 135 green, 145 dusty, 165 flat),
 * loses about six wickets, makes a hundred roughly once in fifteen matches, and a chasing side
 * wins a little over half the time. Change them together and re-check those figures.
 */
object AiBallModel {

    // Base chances for one delivery on a balanced pitch between evenly matched players.
    private const val WIDE = 0.026
    private const val NO_BALL = 0.007
    private const val DOT = 0.36
    private const val ONE = 0.325
    private const val TWO = 0.075
    private const val THREE = 0.006
    private const val FOUR = 0.10
    private const val SIX = 0.056
    private const val WICKET = 0.043

    // How strongly the batter-minus-bowler rating gap moves boundaries, dots and wickets.
    private const val SKILL_BOUNDARY = 1.0
    private const val SKILL_DOT = 0.5
    private const val SKILL_WICKET = 1.5

    private const val RUN_OUT_CHANCE = 0.012

    // A T10 innings (10 overs or fewer) is hitting from the first ball: more boundaries and wickets, fewer dots.
    // Measured with tools/t10_twin.js: about 100 runs and 4 to 5 wickets an innings, as in the real Abu Dhabi T10.
    private const val T10_BOUNDARY = 1.7
    private const val T10_WICKET = 1.7
    private const val T10_DOT = 0.78
    private const val T10_RUNS = 1.05
    private const val MAX_RUN_OUTS = 2

    // A 50-over innings (limit of 40 overs or more): the powerplay is the first 10 overs, the death the last 10,
    // and every ball is worth less than in a T20 (fewer boundaries and wickets, more dots). Measured with a node
    // model of this method: about 295 runs and 7 to 8 wickets a side (the same model gives 165 for the T20 that
    // plays about 150 here). Turn these four to change ODI scoring: ODI_BOUNDARY and ODI_RUNS for runs,
    // ODI_WICKET for wickets, ODI_DOT for how quiet the middle overs are.
    private const val ODI_BOUNDARY = 0.62
    private const val ODI_WICKET = 0.60
    private const val ODI_DOT = 1.30
    private const val ODI_RUNS = 0.98

    // A first-class match (the Ranji Trophy): Test tempo. Measured on a node copy of `sample` (mid-rated sides, no fielders, no ground effects):
    // about 290 runs an innings in 90 overs at 3 an over, all out. Turn these to change the pace.
    private const val TEST_BOUNDARY = 0.42
    private const val TEST_SIX = 0.30
    private const val TEST_WICKET = 0.48
    private const val TEST_DOT = 2.2
    private const val TEST_RUNS = 0.74

    fun sample(state: MatchState, stadium: Stadium, random: Random): BallOutcome {
        val striker = state.currentBatsmen.first
        val bowler = state.currentBowler
        val balls = state.score.overs * 6 + state.score.balls
        val limit = maxOf(1, state.oversLimit)
        val stats = state.currentInningsData.batsmanStats.firstOrNull { it.playerId == striker.id }
        val faced = stats?.ballsFaced ?: 0
        val batterScore = stats?.runs ?: 0
        val spin = bowler.bowlingStyle == BowlingStyle.SPIN
        val freeHit = state.freeHit
        val effects = WeatherSystem.getStadiumMatchEffects(stadium, state.currentInnings == 2 && state.weather.isDayNight)

        // Rating gap: positive favours the batter.
        val edge = (striker.battingRating - bowler.bowlingRating) / 100.0
        var fBoundary = (1 + SKILL_BOUNDARY * edge).coerceIn(0.6, 1.7)
        var fDot = (1 - SKILL_DOT * edge).coerceIn(0.7, 1.3)
        var fWicket = (1 - SKILL_WICKET * edge).coerceIn(0.45, 1.9)
        var fRuns = 1.0

        // How set the batter is, and a pull-back once he is well past fifty.
        fWicket *= when {
            batterScore >= 75 -> 1.9
            batterScore >= 45 -> 1.3
            else -> 1.0
        }
        fWicket *= when {
            faced < 6 -> 1.35
            faced < 15 -> 1.1
            faced < 30 -> 0.9
            else -> 0.75
        }
        fBoundary *= when {
            faced < 6 -> 0.8
            faced >= 20 -> 1.12
            else -> 1.0
        }

        // Phase of the innings.
        val fraction = balls.toDouble() / (limit * 6)
        // The Big Bash: a four-over powerplay, and the Power Surge the batting side usually takes (overs 15 and 16).
        val bigBash = state.surge != null && limit >= 15
        val test = state.test != null
        val odi = limit >= 40 && !test
        val powerplayEnd = if (bigBash || odi) 0.2 else 0.3
        val middleEnd = if (odi) 0.8 else 0.75
        val inSurge = bigBash && balls >= 84 && balls < 96
        if (!test) when {
            fraction < powerplayEnd || inSurge -> { fBoundary *= 1.15; fDot *= 0.95 }
            fraction < middleEnd -> { fBoundary *= 0.85; fRuns *= 1.08; fWicket *= 0.95 }
            else -> { fBoundary *= 1.4; fWicket *= 1.3; fDot *= 0.85 }
        }

        // The short format: every ball is attacked.
        if (limit <= 10) {
            fBoundary *= T10_BOUNDARY
            fWicket *= T10_WICKET
            fDot *= T10_DOT
            fRuns *= T10_RUNS
        }

        // The 50-over game: the same dice, played over five times as many balls.
        if (odi) {
            fBoundary *= ODI_BOUNDARY
            fWicket *= ODI_WICKET
            fDot *= ODI_DOT
            fRuns *= ODI_RUNS
        }

        // A first-class match: Test tempo, a pitch that wears over the days and the age of the ball (logic/TestMatch.kt).
        if (test) {
            val wear = TestMatch.wearFactor(state)
            val ballFactor = if (spin) 1.0 else if (TestMatch.ballAge(state) < TestMatch.NEW_BALL_BOOST_BALLS) TestMatch.NEW_BALL_WICKET else TestMatch.OLD_BALL_WICKET
            fBoundary *= TEST_BOUNDARY * (1.0 - 0.12 * wear)
            fWicket *= TEST_WICKET * (1.0 + 0.35 * wear + (if (spin) 0.35 * wear else 0.0)) * ballFactor
            fDot *= TEST_DOT * (1.0 + 0.12 * wear)
            fRuns *= TEST_RUNS
        }

        // The pitch.
        when (state.pitchType) {
            PitchType.BATTING -> { fBoundary *= 1.1; fWicket *= 0.9 }
            PitchType.GREEN, PitchType.BOWLING -> { fBoundary *= 0.92; fWicket *= 1.15; fDot *= 1.05 }
            PitchType.DUSTY -> if (spin) { fWicket *= 1.15; fDot *= 1.05; fBoundary *= 0.95 } else fBoundary *= 0.97
            PitchType.BALANCED -> {}
        }

        // The ground and the conditions (boundary size, dew in a night chase, altitude).
        fBoundary *= effects.boundaryFactor * effects.dewFactor
        fWicket *= effects.wicketCarryFactor
        // The time of day the player chose (patch 166), for the matches the computer plays for him ("Simulate match" and the like); nothing when none was chosen.
        val timeEffects = if (test) {
            WeatherSystem.getTestSessionEffects(state.weather.timeOfDay, TestMatch.sessionIndex(state), TestMatch.dayIndex(state), spin)
        } else {
            WeatherSystem.getTimeOfDayEffects(
                state.weather.timeOfDay, state.currentInnings, state.score.overs, limit, false, spin,
                maxOf(0.0, (effects.dewFactor - 1.0) / 0.18)
            )
        }
        fBoundary *= timeEffects.boundary
        fWicket *= timeEffects.wicket

        // The chase.
        val target = state.target
        if (!test && state.currentInnings == 2 && target != null) {
            val need = target - state.score.runs
            val ballsLeft = maxOf(1, limit * 6 - balls)
            val required = need * 6.0 / ballsLeft
            when {
                required > 12 -> { fBoundary *= 1.25; fWicket *= 1.25 }
                required > 9.5 -> { fBoundary *= 1.12; fWicket *= 1.1 }
                required < 6 -> { fBoundary *= 0.9; fWicket *= 0.85 }
            }
        }
        // The fourth innings of a first-class match: go for it when the runs are within reach, block for the draw when they are not.
        if (test && state.currentInnings == TestMatch.inningsCount(state) && target != null) {
            val need = target - state.score.runs
            val ballsLeft = maxOf(1, TestMatch.ballsLeft(state))
            val required = need * 6.0 / ballsLeft
            when {
                required > 7.0 -> { fBoundary *= 0.6; fWicket *= 0.6; fRuns *= 0.8; fDot *= 1.3 }
                required > 4.2 -> { fBoundary *= 1.25; fWicket *= 1.25 }
                required < 2.2 -> { fBoundary *= 0.9; fWicket *= 0.85 }
            }
        }

        val sixScale = if (test) TEST_SIX else 1.0
        val wicketChance = if (freeHit) 0.0 else WICKET * fWicket
        val weights = doubleArrayOf(
            DOT * fDot, ONE * fRuns, TWO * fRuns, THREE * fRuns, FOUR * fBoundary, SIX * fBoundary * sixScale, wicketChance
        )

        // Extras first: a wide, or a no-ball (which the batter still plays, and which makes the next a free hit).
        val extra = random.nextDouble()
        if (extra < WIDE) {
            return BallOutcome(
                runs = 0, isWicket = false, isWide = true, isNoBall = false, extraRuns = 1,
                batsmanId = striker.id, bowlerId = bowler.id, commentary = ""
            )
        }
        val noBall = extra < WIDE + NO_BALL
        val protectedBall = noBall || freeHit
        if (protectedBall) weights[6] = 0.0

        val total = weights.sum()
        var roll = random.nextDouble() * total
        var index = 0
        for (i in weights.indices) {
            roll -= weights[i]
            if (roll <= 0) { index = i; break }
            index = i
        }
        val runs = when (index) { 1 -> 1; 2 -> 2; 3 -> 3; 4 -> 4; 5 -> 6; else -> 0 }

        if (index == 6) return wicketBall(state, striker, bowler, spin, random)

        var isEdge: Boolean? = null
        if (index == 4) isEdge = random.nextDouble() < 0.3
        if (index == 5) isEdge = random.nextDouble() < 0.2

        // A run out: only while running (1 to 3), never on a no-ball or free hit, and not more than twice an innings.
        if (!protectedBall && runs in 1..3 && random.nextDouble() < RUN_OUT_CHANCE) {
            val runOutsSoFar = state.ballByBall.count { it.dismissalType == DismissalType.RUN_OUT }
            if (runOutsSoFar < MAX_RUN_OUTS) {
                val out = if (random.nextBoolean()) state.currentBatsmen.first else state.currentBatsmen.second
                val fielder = state.bowlingTeam.players.filter { it.id != bowler.id }.randomOrNull(random)?.name ?: bowler.name
                return BallOutcome(
                    runs = runs - 1, isWicket = true, isWide = false, isNoBall = false, extraRuns = 0,
                    batsmanId = striker.id, bowlerId = bowler.id, commentary = "",
                    dismissalType = DismissalType.RUN_OUT, isEdge = null,
                    outBatsmanId = out.id, fielderName = fielder
                )
            }
        }

        // Byes and leg byes (patch 128): about MatchEngine.BYES_PER_MATCH a match, made out of balls that would have been dots.
        if (MatchEngine.BYES_ENABLED && index == 0 && !noBall) {
            val matchBalls = if (test) 1500.0 else 2.0 * 6.0 * minOf(state.oversLimit, 90)
            val perDot = (MatchEngine.BYES_PER_MATCH / matchBalls).coerceIn(0.0008, 0.02) / MatchEngine.BYE_DOT_SHARE
            if (random.nextDouble() < perDot) {
                val r = random.nextDouble()
                val taken = when {
                    r < 0.03 -> 3
                    r < 0.33 -> 2
                    else -> 1
                }
                val leg = random.nextDouble() < 0.5
                return BallOutcome(
                    runs = 0, isWicket = false, isWide = false, isNoBall = false, extraRuns = taken,
                    batsmanId = striker.id, bowlerId = bowler.id, commentary = "",
                    byes = if (leg) 0 else taken, legByes = if (leg) taken else 0
                )
            }
        }

        return BallOutcome(
            runs = runs, isWicket = false, isWide = false, isNoBall = noBall, extraRuns = if (noBall) 1 else 0,
            batsmanId = striker.id, bowlerId = bowler.id, commentary = "", isEdge = isEdge
        )
    }

    private fun pickDismissal(spin: Boolean, random: Random): DismissalType {
        val table = if (spin) {
            listOf(
                DismissalType.BOWLED to 22, DismissalType.LBW to 14, DismissalType.CAUGHT to 50,
                DismissalType.CAUGHT_AND_BOWLED to 6, DismissalType.STUMPED to 8
            )
        } else {
            listOf(
                DismissalType.BOWLED to 27, DismissalType.LBW to 13, DismissalType.CAUGHT to 54,
                DismissalType.CAUGHT_AND_BOWLED to 5, DismissalType.STUMPED to 1
            )
        }
        var roll = random.nextInt(table.sumOf { it.second })
        for ((type, weight) in table) {
            roll -= weight
            if (roll < 0) return type
        }
        return DismissalType.BOWLED
    }

    private fun wicketBall(state: MatchState, striker: Player, bowler: Player, spin: Boolean, random: Random): BallOutcome {
        val type = pickDismissal(spin, random)
        var isEdge: Boolean? = null
        var fielderName: String? = null
        var fielderPosition: String? = null
        if (type == DismissalType.CAUGHT) {
            isEdge = random.nextDouble() < 0.45
            val taken = catcher(state, bowler, isEdge, random)
            fielderName = taken?.first
            fielderPosition = taken?.second
        } else if (type == DismissalType.CAUGHT_AND_BOWLED) {
            fielderName = bowler.name
        }
        return BallOutcome(
            runs = 0, isWicket = true, isWide = false, isNoBall = false, extraRuns = 0,
            batsmanId = striker.id, bowlerId = bowler.id, commentary = "",
            dismissalType = type, isEdge = isEdge, fielderName = fielderName, fielderPosition = fielderPosition
        )
    }

    /**
     * Who takes a catch, and where. An edge goes behind: the keeper, or a slip or gully when the
     * field has one. A ball struck in the air goes to a fielder in the deep (else any fielder).
     */
    private fun catcher(state: MatchState, bowler: Player, isEdge: Boolean, random: Random): Pair<String, String>? {
        val team = state.bowlingTeam
        val keeperId = team.wicketkeeperId ?: team.players.find { it.role == PlayerRole.WICKETKEEPER }?.id
        val keeper = team.players.find { it.id == keeperId && it.id != bowler.id }
        val placed = state.fieldPlacements.filter { it.playerId != bowler.id && it.playerId != keeperId }
        fun taken(p: FieldPlacement): Pair<String, String>? =
            team.players.find { it.id == p.playerId }?.let { it.name to "at " + FieldingSystem.getPositionLabel(p).lowercase() }

        if (isEdge) {
            val cordon = placed.filter { it.sector == FieldingSector.SLIP_GULLY || it.sector == FieldingSector.LEG_SLIP }
            if (keeper != null && (cordon.isEmpty() || random.nextDouble() < 0.6)) return keeper.name to "behind the stumps"
            cordon.randomOrNull(random)?.let { p -> taken(p)?.let { return it } }
        } else {
            val deep = placed.filter { it.depth == FieldingDepth.DEEP }
            (if (deep.isNotEmpty()) deep else placed).randomOrNull(random)?.let { p -> taken(p)?.let { return it } }
        }
        return keeper?.let { it.name to "behind the stumps" }
    }
}
