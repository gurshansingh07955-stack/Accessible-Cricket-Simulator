package com.cricketsim.server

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
 * Plays whole matches with the engine, ball by ball, with the same functions the app uses (the same code as tools/engine_smoke/Smoke.kt, which proved it runs with no Android).
 * `live` = the live engine (MatchEngine.simulateBall, as when a person plays); not live = the quick ball model the computer uses against itself.
 * Callers must hold ENGINE_LOCK.
 */
object EngineRunner {
    private const val OBSERVER_ID = "online_observer"

    private val teams: List<Team> by lazy { CricketData.getAllTeams().filter { it.players.size >= 11 } }
    private val stadium: Stadium by lazy { StadiumData.getAllStadiums().first() }

    private fun squadOf(team: Team): Team {
        val xi = CricketData.autoSelectPlayingXI(team)
        return CricketData.buildMatchSquad(team, xi.players.map { it.id }, xi.captainId, xi.viceCaptainId, xi.wicketkeeperId)
    }

    fun playMatch(first: Team, second: Team, live: Boolean, rnd: Random): MatchState {
        val a = squadOf(first)
        val b = squadOf(second)
        val weather = WeatherSystem.generateWeatherForStadium(stadium)
        val start = MatchStateMachine.createNewMatch(MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather)
        // Neither side is "the user": every choice is the computer's.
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

    fun playOne(index: Int, live: Boolean): Map<String, Any> {
        check(teams.size >= 2) { "fewer than two teams with 11 players" }
        val a = teams[index % teams.size]
        val b = teams[(index + 1) % teams.size]
        val t0 = System.nanoTime()
        val s = playMatch(a, b, live, Random(1000 + index))
        val ms = (System.nanoTime() - t0) / 1_000_000
        return mapOf(
            "engine" to (if (live) "live engine" else "quick model"),
            "match" to "${a.name} v ${b.name}",
            "target" to (s.target ?: 0),
            "secondInnings" to "${s.score.runs}/${s.score.wickets}",
            "result" to (MatchSimulation.matchResultText(s) ?: ""),
            "ms" to ms
        )
    }
}
