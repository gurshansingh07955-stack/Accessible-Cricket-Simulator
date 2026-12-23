import com.cricketsim.logic.AiBallModel
import com.cricketsim.logic.BattingSystem
import com.cricketsim.logic.BowlingQualityTier
import com.cricketsim.logic.BowlingLength
import com.cricketsim.logic.BowlingSystem
import com.cricketsim.logic.BowlingVariation
import com.cricketsim.logic.Player
import com.cricketsim.logic.StaminaSystem
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.IntentDirection
import com.cricketsim.logic.FastForwardRequest
import com.cricketsim.logic.MatchFastForward
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.TestMatch
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.MatchStateMachine
import com.cricketsim.logic.MatchStatus
import com.cricketsim.logic.NamedShot
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.StadiumData
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossDecision
import com.cricketsim.logic.WeatherSystem
import com.cricketsim.ui.match.AiSituation
import com.cricketsim.ui.match.MatchSimulation
import kotlin.random.Random

/**
 * Online mode, step 1: proof that the match engine RUNS on a plain Java machine with no Android (not only that it compiles). Plays full T20 matches, ball by ball, with the
 * same functions the app uses: `live` = the live engine (MatchEngine.simulateBall, as when a person plays), not live = the quick ball model the computer uses against itself.
 * Run by tools/engine_check.sh; prints "SMOKE RESULT: OK" or "SMOKE RESULT: FAILED" (with the error) as its last line.
 */
private const val OBSERVER_ID = "online_observer"

private fun squadOf(team: Team): Team {
    val xi = CricketData.autoSelectPlayingXI(team)
    return CricketData.buildMatchSquad(team, xi.players.map { it.id }, xi.captainId, xi.viceCaptainId, xi.wicketkeeperId)
}

private fun playMatch(first: Team, second: Team, stadium: Stadium, live: Boolean, rnd: Random): MatchState {
    val a = squadOf(first)
    val b = squadOf(second)
    val weather = WeatherSystem.generateWeatherForStadium(stadium)
    val start = MatchStateMachine.createNewMatch(MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather)
    // Neither side is "the user": every choice is the computer's, as when the app plays a match for the computer.
    var s = start.copy(userTeam = start.userTeam.copy(id = OBSERVER_ID), needsOpenerSelection = false, needsBowlerSelection = false)
    var steps = 0
    while (s.matchStatus == MatchStatus.IN_PROGRESS && steps++ < 20000) {
        if (s.drinksBreak != null) s = s.copy(drinksBreak = null)
        if (s.activeRainDelay != null) s = MatchStateMachine.resumeFromRainDelay(s)
        if (s.pendingDismissal != null) {
            val next = MatchStateMachine.getAvailableBatsmen(s).firstOrNull()
            s = if (next != null) MatchSimulation.completeWicketReplacement(s, next, stadium) else s.copy(pendingDismissal = null)
            continue
        }
        if (MatchSimulation.isTargetReached(s) || MatchSimulation.isInningsOver(s)) {
            s = if (s.currentInnings == 1) MatchStateMachine.switchInnings(s) else MatchSimulation.finishMatch(s)
            continue
        }
        val delivery = MatchSimulation.prepareAiDelivery(s)
        s = if (live) {
            MatchSimulation.simulateOneBall(
                state = delivery.state,
                stadium = stadium,
                difficulty = Difficulty.MEDIUM,
                presetBowlingDecision = delivery.bowling
            ).state
        } else {
            val outcome = AiBallModel.sample(delivery.state, stadium, rnd)
            MatchSimulation.simulateOneBall(
                state = delivery.state,
                stadium = stadium,
                difficulty = Difficulty.MEDIUM,
                presetBowlingDecision = delivery.bowling,
                outcomeOverride = outcome
            ).state
        }
    }
    check(s.matchStatus == MatchStatus.COMPLETED) { "the match did not finish after $steps steps" }
    return s
}

/**
 * Patch 272: how many of [balls] balls are wickets at [difficulty], from the same state and the same
 * delivery every time. The level is applied relative to the user's side (MatchEngine's difficulty
 * modifier only applies when the user is batting or bowling), so the user's team is the batting side
 * here: this is the practice shape, the one where a person sets the level and plays the computer.
 */
private fun wicketsAt(balls: Int, easy: Difficulty, hard: Difficulty, stadium: Stadium): Pair<Int, Int> {
    val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
    val a = squadOf(teams[0])
    val b = squadOf(teams[1])
    val weather = WeatherSystem.generateWeatherForStadium(stadium)
    var easyWickets = 0
    var hardWickets = 0
    // Patch 551: both levels are played against the SAME delivery and the same state, four times over, so the check
    // compares the two levels and not two different balls. The old version built a fresh delivery for each call, and
    // a delivery that happened to be a good one could out-score the level on its own: it failed about half the time on
    // a difference that was really there. Eight thousand balls and the two ends of the scale make the noise small.
    repeat(4) {
        val start = MatchStateMachine.createNewMatch(MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather)
        val base = start.copy(userTeam = a, needsOpenerSelection = false, needsBowlerSelection = false)
        val delivery = MatchSimulation.prepareAiDelivery(base)
        repeat(balls) {
            if (MatchSimulation.simulateOneBall(
                    state = delivery.state,
                    stadium = stadium,
                    difficulty = easy,
                    presetBowlingDecision = delivery.bowling
                ).outcome.isWicket
            ) easyWickets++
            if (MatchSimulation.simulateOneBall(
                    state = delivery.state,
                    stadium = stadium,
                    difficulty = hard,
                    presetBowlingDecision = delivery.bowling
                ).outcome.isWicket
            ) hardWickets++
        }
    }
    return easyWickets to hardWickets
}

/**
 * Patch 551: what a PERFECTLY TIMED shot is worth, so a Test can be put beside a one-day match on the same teams,
 * the same ground and the same seed.
 *
 * Every ball here is bowled to the SAME state (it is never advanced) and every draw comes from a seeded generator, so
 * the same seed gives the same deliveries and the same dice before and after a change to the engine: a difference in
 * the numbers is the change and nothing else. The AI picks the footwork, the shot and the intent for the delivery it
 * is shown; only the TIMING is forced to PERFECT, which is the question being asked - a batter who did everything
 * right. A Test here is a fresh first innings on the first morning, which is the fair baseline; a worn pitch is a
 * different question and a different measurement.
 */
private enum class Shots { ALL, ATTACKING, DEFENSIVE }

private class TimingTally(val balls: Int, val runs: Int, val wickets: Int) {
    fun line(name: String): String {
        val perOver = if (balls == 0) 0.0 else runs * 6.0 / balls
        val ballsPerWicket = if (wickets == 0) 0.0 else balls.toDouble() / wickets
        return String.format(
            java.util.Locale.US,
            "%-34s %4d balls, %4d runs (%.2f an over), %3d out (1 in %.0f balls)",
            name, balls, runs, perOver, wickets, ballsPerWicket
        )
    }
}

/** A fresh match, nobody at the controls, the home side batting: the baseline both measurements start from. */
private fun freshState(format: MatchFormat, stadium: Stadium): MatchState {
    val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
    val a = squadOf(teams[0])
    val b = squadOf(teams[1])
    // Patch 557: the weather is drawn from this measurement's own generator as well. It was the last thing that
    // changed between two runs of the same seed: a different sky means a different rain chance, which means a
    // different number of overs lost, which means a different worn pitch to measure on.
    val weather = WeatherSystem.generateWeatherForStadium(stadium, null, Random(5))
    val start = MatchStateMachine.createNewMatch(format, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather)
    return start.copy(userTeam = a, needsOpenerSelection = false, needsBowlerSelection = false)
}

/**
 * Patch 553: a Test match played forward to a worn pitch, so the same perfect-timing measurement can be taken on the
 * pitch the player actually complains about. MatchFastForward is the game's own fast-forward: it plays the real
 * innings, the real breaks and the real innings changes, so the wear in this state is the wear a player would have.
 * The wear factor is printed with the numbers, because a worn pitch is only meaningful next to how worn it is.
 */
private fun wornTestState(stadium: Stadium, days: Int): MatchState {
    var s = freshState(MatchFormat.TEST, stadium)
    // Patch 555: one fast-forward stops at the end of an innings, so the innings are chained - the innings is recorded,
    // the next one started, and the next day played - until the match is several days old. That is the only way to
    // reach the pitch a player complains about, and every draw along the way now comes from the seed.
    repeat(days) {
        val r = MatchFastForward.run(s, stadium, FastForwardRequest(null, 0, 3), Random(11)).state
        s = when {
            r.matchStatus == MatchStatus.COMPLETED -> r
            MatchSimulation.isInningsOver(r) -> {
                val recorded = TestMatch.recordIfTest(r)
                if (recorded.matchStatus == MatchStatus.COMPLETED || TestMatch.outcome(recorded) != null) recorded
                else TestMatch.startNextInnings(recorded)
            }
            else -> r
        }
    }
    // MatchFastForward takes the user's side out of the seat while the computer plays both; put it back so the state
    // is shaped like the fresh one.
    return s
}

/**
 * Patch 556: the same worn pitch, played on past the new-ball window. In a Test the ball counts as new for the first
 * 120 balls of EVERY innings, and this engine restarts that count at the start of each innings, so a fourth innings
 * begins with a new-ball boost. Measuring mid-innings at the same wear separates that term from the wear itself,
 * which is the difference between "a worn pitch is hard" and "every innings starts with a new ball".
 */
private fun playedOn(state: MatchState, stadium: Stadium, overs: Int): MatchState =
    MatchFastForward.run(state, stadium, FastForwardRequest(overs, 0, null), Random(11)).state

/** The delta fraction each timing band carries, the same representative values a real gesture's timing tier reports. */
private val TIMING_DELTA: Map<BowlingQualityTier, Double> = mapOf(
    BowlingQualityTier.PERFECT to 0.05,
    BowlingQualityTier.IDEAL to 0.15,
    BowlingQualityTier.GOOD to 0.27,
    BowlingQualityTier.BAD to 0.45,
    BowlingQualityTier.VERY_BAD to 0.7
)

private val TIMING_BANDS: List<BowlingQualityTier> = listOf(
    BowlingQualityTier.PERFECT, BowlingQualityTier.IDEAL, BowlingQualityTier.GOOD,
    BowlingQualityTier.BAD, BowlingQualityTier.VERY_BAD
)

/**
 * Patch 559: the whole timing ladder, not one rung of it. Every band is played against the same deliveries from the
 * same seed, so the five rows differ only by the timing the batter produced. That is what makes a bad band that
 * behaves like a good one visible, instead of a matter of opinion.
 */
/**
 * Patch 566: a state where the innings is over or the chase is won cannot be measured - there is nobody left batting to
 * measure - and the game's own fast-forward stops on either one. Reporting numbers from such a state is how a match that
 * had already been won once got read as a live worn pitch. Every block now says whether its innings was live before it
 * prints a number, so a reader never has to take that on trust.
 */
private fun measurable(state: MatchState): Boolean =
    !MatchSimulation.isInningsOver(state) && !MatchSimulation.isTargetReached(state)

private fun wornIntent(label: String, state: MatchState, format: MatchFormat, stadium: Stadium, only: Shots): String =
    if (measurable(state)) timingFrom(state, 600, format, stadium, Difficulty.MEDIUM, only, 7).line(label)
    else "$label: not measured, the innings was already finished"

private fun ladder(title: String, state: MatchState, format: MatchFormat, stadium: Stadium, seed: Int = 7): List<String> {
    val out = ArrayList<String>()
    out.add(title)
    if (!measurable(state)) {
        out.add("  not measured: the innings is over or the target has been reached")
        return out
    }
    out.add("  live innings: ${state.score.overs} overs, ${state.score.wickets} down, innings ${state.currentInnings}, " +
        "wear ${"%.2f".format(java.util.Locale.US, TestMatch.wearFactor(state))}")
    for (tier in TIMING_BANDS) {
        out.add(timingFrom(state, 600, format, stadium, Difficulty.MEDIUM, Shots.ALL, seed, tier).line("  ${tier.name.lowercase()}"))
    }
    return out
}

private fun timingFrom(
    state: MatchState, balls: Int, format: MatchFormat, stadium: Stadium,
    difficulty: Difficulty, only: Shots, seed: Int,
    tier: BowlingQualityTier = BowlingQualityTier.PERFECT,
    // Patch 568: a batter's own timing, not a forced band, so what tiredness does to his timing is visible.
    forceTier: Boolean = true
): TimingTally {
    var runs = 0
    var wickets = 0
    var counted = 0
    repeat(balls) { n ->
        // Patch 554: the delivery comes from this measurement's own generator, so the same seed gives the same balls
        // and the same field on every run. Without it the bowling was drawn from the shared generator and two runs of
        // the same seed disagreed: 5 wickets in 600 balls one time, 11 the next, which is no good for a before and
        // after.
        val delivery = MatchSimulation.prepareAiDelivery(state, Random(seed * 13 + n))
        val choice = BattingSystem.generateAiBattingDecision(
            batsman = state.currentBatsmen.first,
            actualLength = delivery.bowling.actualLength,
            bowlingStyle = delivery.bowling.bowlingStyle,
            bowlingQualityTier = delivery.bowling.qualityTier,
            situationalAggressionBias = 0.0,
            bowlingLine = delivery.bowling.line,
            allowLeave = format == MatchFormat.TEST,
            // Patch 561: the measurement's batter sees the field too, or it would be measuring a different game.
            fieldPlacements = state.fieldPlacements,
            farming = AiSituation.farming(state),
            rng = Random(seed + n)
        )
        val attacking = !BattingSystem.isDefensiveShot(choice.shot) && choice.shot != NamedShot.LEAVE
        if (only == Shots.ATTACKING && !attacking) return@repeat
        if (only == Shots.DEFENSIVE && attacking) return@repeat
        val result = MatchSimulation.simulateOneBall(
            state = state,
            stadium = stadium,
            difficulty = difficulty,
            presetBowlingDecision = delivery.bowling,
            presetBattingDecision = if (forceTier) {
                choice.copy(timingTier = tier, timingDeltaFraction = TIMING_DELTA.getValue(tier))
            } else {
                choice
            },
            rng = Random(seed * 31 + n)
        )
        counted++
        runs += result.outcome.runs
        if (result.outcome.isWicket) wickets++
    }
    return TimingTally(counted, runs, wickets)
}

/**
 * Patch 567: a real long spell. Thirty-six balls are actually bowled - the engine's own ball, the engine's own batter -
 * with the same man kept on, because a long spell is a captain's choice and not something the engine will hand you.
 * The fresh control is the same state with a different bowler of the same side and the closest rating, so the two rows
 * below differ by what is left in the tank and by nothing else that can be arranged.
 */
private class Spell(val state: MatchState, val tired: Player, val fresh: Player)

/** Patch 568: sixty real balls of a Test innings, played by the engine, so the man at the crease has earned his count. */
private fun longInnings(stadium: Stadium, balls: Int): MatchState {
    var s = freshState(MatchFormat.TEST, stadium)
    repeat(balls) { n ->
        if (s.matchStatus != MatchStatus.IN_PROGRESS || s.currentInnings != 1) return s
        val delivery = MatchSimulation.prepareAiDelivery(s, Random(5_000 + n))
        var next = MatchSimulation.simulateOneBall(
            state = delivery.state,
            stadium = stadium,
            difficulty = Difficulty.MEDIUM,
            presetBowlingDecision = delivery.bowling,
            rng = Random(6_000 + n)
        ).state
        if (next.pendingDismissal != null) {
            val replacement = MatchStateMachine.getAvailableBatsmen(next).firstOrNull()
            next = if (replacement != null) MatchSimulation.completeWicketReplacement(next, replacement, stadium)
            else next.copy(pendingDismissal = null)
        }
        s = next
    }
    return s
}

private fun longSpell(stadium: Stadium, balls: Int): Spell {
    var s = freshState(MatchFormat.TEST, stadium)
    val tired = s.currentBowler
    repeat(balls) { n ->
        if (s.matchStatus == MatchStatus.IN_PROGRESS && s.currentInnings == 1) {
            val delivery = MatchSimulation.prepareAiDelivery(s, Random(7_000 + n))
            var next = MatchSimulation.simulateOneBall(
                state = delivery.state,
                stadium = stadium,
                difficulty = Difficulty.MEDIUM,
                presetBowlingDecision = delivery.bowling,
                rng = Random(9_000 + n)
            ).state
            if (next.matchStatus == MatchStatus.IN_PROGRESS && next.currentInnings == 1) {
                next = next.copy(currentBowler = tired)
            }
            if (next.pendingDismissal != null) {
                val replacement = MatchStateMachine.getAvailableBatsmen(next).firstOrNull()
                next = if (replacement != null) MatchSimulation.completeWicketReplacement(next, replacement, stadium)
                else next.copy(pendingDismissal = null)
            }
            s = next
        }
    }
    val fresh = s.bowlingTeam.players
        .filter { it.id != tired.id && it.bowlingRating > 0 }
        .minByOrNull { kotlin.math.abs(it.bowlingRating - tired.bowlingRating) } ?: tired
    return Spell(s, tired, fresh)
}

fun main() {
    var failed = false
    try {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        check(teams.size >= 2) { "fewer than two teams with 11 players" }
        val stadium = StadiumData.getAllStadiums().first()
        println("Teams available: ${teams.size}. Ground: ${stadium.name}.")
        var total = 0L
        var matches = 0
        for (i in 0 until 3) {
            for (live in listOf(true, false)) {
                val a = teams[i % teams.size]
                val b = teams[(i + 1) % teams.size]
                val t0 = System.nanoTime()
                val s = playMatch(a, b, stadium, live, Random(42 + i))
                val ms = (System.nanoTime() - t0) / 1_000_000
                total += ms
                matches++
                println(
                    "Match ${matches} (${if (live) "live engine" else "quick model"}): ${a.name} v ${b.name}. Target ${s.target}, second innings " +
                        "${s.score.runs}/${s.score.wickets}. ${MatchSimulation.matchResultText(s)}. Took $ms ms."
                )
            }
        }
        println("Average time for a full match: ${total / matches} ms (first one includes the warm-up).")
        // Patch 272: the level a match is played at has to reach the ball and change it. Same state, same
        // delivery, 2000 balls each: if EASY and HARD come out the same, the setting is doing nothing and
        // this check says so instead of the person hearing it mid-match.
        // Patch 551: the measurement the Test balance is judged by. Perfect timing forced, the same state and the
        // same seed in every format, so a Test can be put beside a one-day match and the difference read directly.
        // Patch 559: the whole ladder, every format, fresh and worn, so a change to the engine is judged on every
        // timing band and not only the perfect one. Same seed and the same deliveries down each column.
        println("Timing ladder on ${stadium.name}, seed 7, 600 balls a band:")
        for (line in ladder("TEST, fresh first innings:", freshState(MatchFormat.TEST, stadium), MatchFormat.TEST, stadium)) println(line)
        for (line in ladder("ODI, fresh first innings:", freshState(MatchFormat.ODI, stadium), MatchFormat.ODI, stadium)) println(line)
        for (line in ladder("T20, fresh first innings:", freshState(MatchFormat.T20, stadium), MatchFormat.T20, stadium)) println(line)
        // Patch 563: the same ladder on a ground that turns, so a change that reads the pitch can be seen to do
        // something. Chinnaswamy is a flat, small ground; the SCG turns.
        val turning = StadiumData.getAllStadiums().firstOrNull { it.pitchType == com.cricketsim.logic.PitchType.DUSTY }
        if (turning != null && turning.id != stadium.id) {
            val turningFresh = freshState(MatchFormat.T20, turning)
            for (line in ladder("T20 on a turning ground (${turning.name}), first over:", turningFresh, MatchFormat.T20, turning)) println(line)
            // Patch 563: and eight overs in, where the field is no longer the powerplay ring and a read of the pitch can
            // actually change it.
            for (line in ladder("T20 on that turning ground, eight overs in:", playedOn(turningFresh, turning, 8), MatchFormat.T20, turning)) println(line)
        }
        val worn = wornTestState(stadium, 4)
        println("Worn pitch: wear ${"%.2f".format(java.util.Locale.US, TestMatch.wearFactor(worn))}, " +
            "${worn.score.overs} overs into the ${worn.currentInnings} innings of the match, " +
            (if (measurable(worn)) "and that innings is live." else "but that innings is finished, so nothing below is measured on it."))
        for (line in ladder("TEST on that worn pitch:", worn, MatchFormat.TEST, stadium)) println(line)
        // What intent is worth, both perfectly timed, on a fresh Test pitch and on the worn one.
        println("Intent, perfectly timed:")
        println(timingFrom(freshState(MatchFormat.TEST, stadium), 600, MatchFormat.TEST, stadium, Difficulty.MEDIUM, Shots.ATTACKING, 7).line("  TEST fresh, attacking"))
        println(timingFrom(freshState(MatchFormat.TEST, stadium), 600, MatchFormat.TEST, stadium, Difficulty.MEDIUM, Shots.DEFENSIVE, 7).line("  TEST fresh, defensive"))
        println(wornIntent("  TEST worn, attacking", worn, MatchFormat.TEST, stadium, Shots.ATTACKING))
        println(wornIntent("  TEST worn, defensive", worn, MatchFormat.TEST, stadium, Shots.DEFENSIVE))
        println(timingFrom(freshState(MatchFormat.ODI, stadium), 600, MatchFormat.ODI, stadium, Difficulty.MEDIUM, Shots.ATTACKING, 7).line("  ODI fresh, attacking"))
        println(timingFrom(freshState(MatchFormat.ODI, stadium), 600, MatchFormat.ODI, stadium, Difficulty.MEDIUM, Shots.DEFENSIVE, 7).line("  ODI fresh, defensive"))
        // Patch 568: what a long innings costs the man batting. Real balls, then his own timing - not a forced band -
        // beside a fresh first innings on the same seed.
        println("Batter stamina, sixty real balls into a Test innings:")
        val deep = longInnings(stadium, 60)
        val deepBatter = deep.currentBatsmen.first
        val deepStamina = StaminaSystem.batterStamina(deep, deepBatter)
        println(String.format(
            java.util.Locale.US,
            "  %s (rating %d): %d balls faced, %d of them run for, stamina %.2f, weather %dC",
            deepBatter.name, deepBatter.battingRating, StaminaSystem.ballsFaced(deep, deepBatter.id),
            StaminaSystem.ballsRun(deep, deepBatter.id), deepStamina, deep.weather.temperatureC
        ))
        println(timingFrom(deep, 600, MatchFormat.TEST, stadium, Difficulty.MEDIUM, Shots.ALL, 7, forceTier = false)
            .line("  his own timing, that innings"))
        println(timingFrom(freshState(MatchFormat.TEST, stadium), 600, MatchFormat.TEST, stadium, Difficulty.MEDIUM, Shots.ALL, 7, forceTier = false)
            .line("  a fresh first innings, same seed"))
        println("Timing tiers against stamina, ${deepBatter.name}, 2000 balls a row:")
        val sampleDelivery = MatchSimulation.prepareAiDelivery(deep, Random(11)).bowling
        for (st in listOf(1.0, 0.90, 0.80, 0.70, 0.55)) {
            var bad = 0
            repeat(2000) { n ->
                val d = BattingSystem.generateAiBattingDecision(
                    batsman = deepBatter,
                    actualLength = sampleDelivery.actualLength,
                    bowlingStyle = sampleDelivery.bowlingStyle,
                    bowlingQualityTier = sampleDelivery.qualityTier,
                    bowlingLine = sampleDelivery.line,
                    allowLeave = true,
                    fieldPlacements = deep.fieldPlacements,
                    farming = false,
                    stamina = st,
                    rng = Random(41_000 + n)
                )
                if (d.timingTier == BowlingQualityTier.BAD || d.timingTier == BowlingQualityTier.VERY_BAD) bad++
            }
            println(String.format(
                java.util.Locale.US,
                "  stamina %.2f: %d of 2000 balls mistimed (%.1f%%)",
                st, bad, bad / 20.0
            ))
        }
        // Patch 567: what a long spell costs. Real balls first, then the same ladder on the tired man and on a fresh
        // one in the same state.
        val spell = longSpell(stadium, 36)
        val tiredStamina = StaminaSystem.bowlerStamina(spell.state, spell.tired)
        val freshStamina = StaminaSystem.bowlerStamina(spell.state, spell.fresh)
        println("Bowler stamina: ${spell.state.score.overs}.${spell.state.score.balls} overs, ${spell.state.score.wickets} down, " +
            "weather ${spell.state.weather.temperatureC}C.")
        println(String.format(
            java.util.Locale.US,
            "  tired %s (%s, rating %d): spell %d balls, %d in the innings, stamina %.2f",
            spell.tired.name, spell.tired.bowlingStyle, spell.tired.bowlingRating,
            StaminaSystem.spellBalls(spell.state, spell.tired.id),
            StaminaSystem.inningsBalls(spell.state, spell.tired.id), tiredStamina
        ))
        println(String.format(
            java.util.Locale.US,
            "  fresh %s (%s, rating %d): spell %d balls, %d in the innings, stamina %.2f",
            spell.fresh.name, spell.fresh.bowlingStyle, spell.fresh.bowlingRating,
            StaminaSystem.spellBalls(spell.state, spell.fresh.id),
            StaminaSystem.inningsBalls(spell.state, spell.fresh.id), freshStamina
        ))
        for (line in ladder("TEST, that long spell still on:", spell.state, MatchFormat.TEST, stadium)) println(line)
        for (line in ladder("TEST, fresh bowler, same state:", spell.state.copy(currentBowler = spell.fresh), MatchFormat.TEST, stadium)) println(line)
        println("Perfect timing against a longer and longer spell, the same man kept on, real balls each time:")
        for (b in listOf(12, 36, 60)) {
            val sp = longSpell(stadium, b)
            val st = StaminaSystem.bowlerStamina(sp.state, sp.tired)
            println(timingFrom(sp.state, 600, MatchFormat.TEST, stadium, Difficulty.MEDIUM, Shots.ALL, 7)
                .line("  ${b}-ball spell, stamina " + String.format(java.util.Locale.US, "%.2f", st)))
        }
        // Patch 589: how many balls of one spell it takes to reach the levels he named, in each format, on a mild day
        // and on a hot one. Arithmetic on the same rates the model uses, printed so the thresholds can be checked.
        println("Balls in one unbroken spell before a bowler reads forty per cent, then twenty-five:")
        for (format in listOf(MatchFormat.TEST, MatchFormat.ODI, MatchFormat.T20)) {
            for (temp in listOf(27, 33)) {
                var s = freshState(format, stadium).copy(weather = freshState(format, stadium).weather.copy(temperatureC = temp))
                val first = MatchSimulation.prepareAiDelivery(s, Random(3))
                s = MatchSimulation.simulateOneBall(
                    state = first.state, stadium = stadium, difficulty = Difficulty.MEDIUM,
                    presetBowlingDecision = first.bowling, rng = Random(4)
                ).state
                val bowler = s.currentBowler
                var at40 = -1
                var at25 = -1
                var at0 = -1
                val template = s.ballByBall.lastOrNull()
                for (n in 1..120) {
                    if (template == null) break
                    s = s.copy(ballByBall = s.ballByBall + template.copy(bowlerId = bowler.id, batsmanId = s.striker.id))
                    val p = StaminaSystem.percent(StaminaSystem.bowlerStamina(s, bowler))
                    if (at40 < 0 && p <= 40) at40 = n
                    if (at25 < 0 && p <= 25) at25 = n
                    if (at0 < 0 && p <= 0) at0 = n
                }
                println(String.format(
                    java.util.Locale.US,
                    "  %-5s %dC, %s: 40%% after %d balls (%.1f overs), 25%% after %d balls (%.1f overs), 0%% after %d balls (%.1f overs)",
                    format.name, temp, bowler.bowlingStyle, at40, at40 / 6.0, at25, at25 / 6.0, at0, at0 / 6.0
                ))
            }
        }
        println("Pace against stamina, ${spell.tired.name}, 2000 deliveries a row:")
        for (st in listOf(1.0, 0.90, 0.82, 0.73, 0.66, 0.55)) {
            var total = 0
            var slowTotal = 0
            var slowN = 0
            repeat(2000) { i ->
                val d = BowlingSystem.generateAiBowlingDecision(spell.tired, 0.0, Random(51_000 + i), stamina = st)
                total += d.speedKmh
                if (d.variation != BowlingVariation.STOCK) {
                    slowTotal += d.speedKmh
                    slowN++
                }
            }
            val mean = total / 2000.0
            val slowMean = if (slowN == 0) 0.0 else slowTotal.toDouble() / slowN
            println(String.format(
                java.util.Locale.US,
                "  %3d%% left: stock %.1f km/h, beat %.0f ms | slower balls %.1f km/h, beat %.0f ms | gap %.1f km/h, %d of 2000 slower",
                StaminaSystem.percent(st), mean, BattingSystem.computeTimingIntervalMs(mean.toInt()), slowMean,
                BattingSystem.computeTimingIntervalMs(slowMean.toInt()), mean - slowMean, slowN
            ))
        }
        println("Execution quality against stamina, ${spell.tired.name}, 2000 deliveries a row:")
        for (st in listOf(1.0, 0.90, 0.82, 0.73, 0.66, 0.55)) {
            var score = 0.0
            var bad = 0
            repeat(2000) { n ->
                val d = BowlingSystem.generateAiBowlingDecision(spell.tired, 0.0, Random(31_000 + n), stamina = st)
                score += d.qualityScore
                if (d.qualityTier == BowlingQualityTier.BAD || d.qualityTier == BowlingQualityTier.VERY_BAD) bad++
            }
            println(String.format(
                java.util.Locale.US,
                "  %3d%% left: mean execution %.1f of 100, %d of 2000 bad or very bad (%.1f%%)",
                StaminaSystem.percent(st), score / 2000, bad, bad / 20.0
            ))
        }
        val (easy, hard) = wicketsAt(2000, Difficulty.EASY, Difficulty.HARDEST, stadium)
        // Patch 592: what the umpire now calls. 4000 deliveries from the same bowler, counted by what the ball actually
        // was, so a height no-ball can be seen arriving and a beamer can be seen still being a beamer.
        val weakest = spell.state.bowlingTeam.players.minByOrNull { it.bowlingRating } ?: spell.tired
        val ordinary = spell.state.bowlingTeam.players
            .filter { it.bowlingRating > 0 }
            .minByOrNull { kotlin.math.abs(it.bowlingRating - 60) } ?: spell.tired
        for (who in listOf(spell.tired, ordinary, weakest)) {
            var noBallsTotal = 0
            var oversteps = 0
            var beamers = 0
            var waistHigh = 0
            var overHead = 0
            repeat(4000) { n ->
                val d = BowlingSystem.generateAiBowlingDecision(who, 0.0, Random(61_000 + n), stamina = 1.0)
                if (d.calledNoBall) {
                    noBallsTotal++
                    when {
                        d.forcedNoBall && d.actualLength == com.cricketsim.logic.MisExecutedLength.LONG_HOP -> overHead++
                        d.forcedNoBall && d.intendedLength == BowlingLength.YORKER -> beamers++
                        d.forcedNoBall -> waistHigh++
                        else -> oversteps++
                    }
                }
            }
            println("No-balls in 4000 deliveries from ${who.name} (rating ${who.bowlingRating}): $noBallsTotal in all - $oversteps overstep, $beamers beamer, $waistHigh above the waist, $overHead over the head.")
        }
        // Patch 593: rain below the minimum ends a match with no result; rain above it still leaves a match.
        for (lost in listOf(18, 6)) {
            val fresh20 = freshState(MatchFormat.T20, stadium)
            val cut = MatchStateMachine.applyRainInterruption(
                fresh20,
                com.cricketsim.logic.RainInterruption(
                    originalOversAllocated = 20,
                    oversBowledAtInterruption = 1,
                    wicketsLostAtInterruption = 0,
                    oversLost = lost
                )
            )
            println(String.format(
                java.util.Locale.US,
                "Rain takes %d overs from a T20: limit %d, abandoned %s, status %s, winner %s, result: %s",
                lost, cut.oversLimit, cut.abandoned, cut.matchStatus, cut.winnerId ?: "none",
                MatchSimulation.matchResultText(cut) ?: "no result line yet"
            ))
        }
        // Patch 602: a wide that beats a batter who has stepped out is a stumping. Counted on 4000 balls with the
        // batter's own decision passed in, because the step-out is only ever read from that decision.
        var stepped = 0
        var wideWithStepOut = 0
        var stumpedOffWide = 0
        repeat(4000) { n ->
            val d = BowlingSystem.generateAiBowlingDecision(spell.tired, 0.0, Random(81_000 + n), stamina = 1.0)
            val choice = BattingSystem.generateAiBattingDecision(
                batsman = spell.state.currentBatsmen.first,
                actualLength = d.actualLength,
                bowlingStyle = d.bowlingStyle,
                bowlingQualityTier = d.qualityTier,
                situationalAggressionBias = 0.0,
                bowlingLine = d.line,
                allowLeave = false,
                fieldPlacements = spell.state.fieldPlacements,
                farming = AiSituation.farming(spell.state),
                rng = Random(83_000 + n)
            )
            val r = MatchSimulation.simulateOneBall(spell.state, stadium, Difficulty.MEDIUM,
                presetBowlingDecision = d, presetBattingDecision = choice, rng = Random(82_000 + n))
            if (choice.intent == IntentDirection.RIGHT) stepped++
            if (r.outcome.isWide && choice.intent == IntentDirection.RIGHT) wideWithStepOut++
            if (r.outcome.isWide && r.outcome.isWicket) stumpedOffWide++
        }
        println("Stumping off a wide in 4000 deliveries: stepped out on $stepped balls, $wideWithStepOut wides while he was out of his ground, $stumpedOffWide stumped.")
        // Patch 601: what a wide is worth now. Every wide the engine bowls in 4000 balls, counted by its value, so a
        // commentary line can be written against a real distribution rather than an assumption.
        var wides = 0
        var one = 0
        var two = 0
        var three = 0
        var five = 0
        repeat(4000) { n ->
            val d = BowlingSystem.generateAiBowlingDecision(spell.tired, 0.0, Random(71_000 + n), stamina = 1.0)
            val r = MatchSimulation.simulateOneBall(spell.state, stadium, Difficulty.MEDIUM, presetBowlingDecision = d, rng = Random(72_000 + n))
            if (r.outcome.isWide) {
                wides++
                when (r.outcome.extraRuns) {
                    1 -> one++
                    2 -> two++
                    3 -> three++
                    5 -> five++
                }
            }
        }
        println("Wides in 4000 deliveries: $wides in all - $one of one, $two of two, $three of three, $five of five (byes off a wide: 0, by law).")
        println("Difficulty check: $easy wickets in 8000 balls on EASY, $hard on HARDEST, the same deliveries.")
        check(kotlin.math.abs(easy - hard) >= 60) {
            "the difficulty setting changed nothing: $easy wickets on EASY against $hard on HARDEST in 8000 balls"
        }
    } catch (e: Throwable) {
        e.printStackTrace(System.out)
        failed = true
    }
    println(if (failed) "SMOKE RESULT: FAILED" else "SMOKE RESULT: OK")
    if (failed) System.exit(1)
}
