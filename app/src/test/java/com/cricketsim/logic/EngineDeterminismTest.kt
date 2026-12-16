package com.cricketsim.logic

import com.cricketsim.ui.match.MatchSimulation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Patch 301: the ball engine takes an optional random source (rng), defaulted to the shared one so
 * every existing caller behaves exactly as before. This proves the seam is real: the same seed
 * gives the same ball, drawn after drawn, and no draw inside the ball escapes to the global
 * generator.
 *
 * Everything here is plain JVM. No phone, no emulator, no server: the same functions the app calls
 * when a person bowls.
 */
class EngineDeterminismTest {

    private fun squadOf(team: Team): Team {
        val xi = CricketData.autoSelectPlayingXI(team)
        return CricketData.buildMatchSquad(team, xi.players.map { it.id }, xi.captainId, xi.viceCaptainId, xi.wicketkeeperId)
    }

    /** A T20 first ball with the user's side batting, built the same way the engine check builds one. */
    private fun firstBall(): Pair<MatchState, ResolvedBowlingDecision> {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        val stadium = StadiumData.getAllStadiums().first()
        val a = squadOf(teams[0])
        val b = squadOf(teams[1])
        val weather = WeatherSystem.generateWeatherForStadium(stadium)
        val start = MatchStateMachine.createNewMatch(
            MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather
        )
        val base = start.copy(userTeam = a, needsOpenerSelection = false, needsBowlerSelection = false)
        val delivery = MatchSimulation.prepareAiDelivery(base)
        return delivery.state to delivery.bowling
    }

    private fun ballAt(state: MatchState, bowling: ResolvedBowlingDecision, seed: Int) = MatchEngine.simulateBall(
        matchState = state,
        difficulty = Difficulty.MEDIUM,
        pitchType = state.pitchType,
        bowlingDecision = bowling,
        rng = Random(seed)
    )

    @Test
    fun theSameSeedGivesTheSameBallEveryTime() {
        val (state, bowling) = firstBall()
        // Patch 491: forty DIFFERENT seeds, not one seed drawn forty times. Repeating a single seed proved the same ball forty
        // times over; what needs proving is that every seed is repeatable.
        for (draw in 0 until 40) {
            val seed = SEED + draw
            val first = ballAt(state, bowling, seed)
            val second = ballAt(state, bowling, seed)
            val where = "seed $seed"
            assertEquals("$where: runs", first.runs, second.runs)
            assertEquals("$where: wicket", first.isWicket, second.isWicket)
            assertEquals("$where: wide", first.isWide, second.isWide)
            assertEquals("$where: no ball", first.isNoBall, second.isNoBall)
            assertEquals("$where: extras", first.extraRuns, second.extraRuns)
            assertEquals("$where: dismissal", first.dismissalType, second.dismissalType)
            assertEquals("$where: edge", first.isEdge, second.isEdge)
            assertEquals("$where: byes", first.byes, second.byes)
            assertEquals("$where: leg byes", first.legByes, second.legByes)
        }
    }

    @Test
    fun anySeedStillProducesALegalBall() {
        val (state, bowling) = firstBall()
        for (seed in 0 until 60) {
            val outcome = ballAt(state, bowling, seed)
            assertTrue("seed $seed: runs off the bat ${outcome.runs}", outcome.runs in 0..6)
            assertTrue("seed $seed: extras ${outcome.extraRuns}", outcome.extraRuns >= 0)
            val striker = state.currentBatsmen.first.id
            // MatchState.currentBatsmen is a Pair<Player, Player>, not a list: second is the man at the other end.
            val nonStriker = state.currentBatsmen.second.id
            assertTrue(
                "seed $seed: the ball is credited to one of the two men in, not to nobody",
                outcome.batsmanId == striker || outcome.batsmanId == nonStriker
            )
            assertTrue("seed $seed: bowler", outcome.bowlerId == state.currentBowler.id)
        }
    }

    private companion object {
        const val SEED = 20261211
    }
}
