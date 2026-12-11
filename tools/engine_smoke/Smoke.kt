import com.cricketsim.logic.AiBallModel
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.MatchStateMachine
import com.cricketsim.logic.MatchStatus
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.StadiumData
import com.cricketsim.logic.Team
import com.cricketsim.logic.TossDecision
import com.cricketsim.logic.WeatherSystem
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
private fun wicketsAt(balls: Int, difficulty: Difficulty, stadium: Stadium): Int {
    val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
    val a = squadOf(teams[0])
    val b = squadOf(teams[1])
    val weather = WeatherSystem.generateWeatherForStadium(stadium)
    val start = MatchStateMachine.createNewMatch(MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather)
    val base = start.copy(userTeam = a, needsOpenerSelection = false, needsBowlerSelection = false)
    val delivery = MatchSimulation.prepareAiDelivery(base)
    var wickets = 0
    repeat(balls) {
        val result = MatchSimulation.simulateOneBall(
            state = delivery.state,
            stadium = stadium,
            difficulty = difficulty,
            presetBowlingDecision = delivery.bowling
        )
        if (result.outcome.isWicket) wickets++
    }
    return wickets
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
        val easy = wicketsAt(2000, Difficulty.EASY, stadium)
        val hard = wicketsAt(2000, Difficulty.HARD, stadium)
        println("Difficulty check: $easy wickets in 2000 balls on EASY, $hard on HARD.")
        check(kotlin.math.abs(easy - hard) >= 30) {
            "the difficulty setting changed nothing: $easy wickets on EASY against $hard on HARD in 2000 balls"
        }
    } catch (e: Throwable) {
        e.printStackTrace(System.out)
        failed = true
    }
    println(if (failed) "SMOKE RESULT: FAILED" else "SMOKE RESULT: OK")
    if (failed) System.exit(1)
}
