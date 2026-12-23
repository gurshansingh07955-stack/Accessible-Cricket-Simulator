package com.cricketsim.logic

import com.cricketsim.ui.match.MatchSimulation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Patch 631: the number in a ball's line is the scoreboard's number.
 *
 * Shape E says where the ball left the match inside the line itself, and the whole point of building it where the ball is made
 * (MatchEngine.simulateBall, through logic/BallContext.kt) is that the line can never disagree with the score it is read beside.
 * A second guess at the score is the bug the shape would otherwise introduce, so this proves the context against the match:
 * every ball played here is a real ball from the real engine, and every number in its context is checked against the state it
 * was played from and the score the engine's own applyBallOutcome makes of it.
 *
 * Plain JVM, no phone and no server, in the shape of EngineDeterminismTest.
 */
class BallContextTest {

    private fun squadOf(team: Team): Team {
        val xi = CricketData.autoSelectPlayingXI(team)
        return CricketData.buildMatchSquad(team, xi.players.map { it.id }, xi.captainId, xi.viceCaptainId, xi.wicketkeeperId)
    }

    /** A T20 first ball, built the way the engine check builds one. */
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
    fun everyBallCarriesTheScoreItLeaves() {
        val (state, bowling) = firstBall()
        val striker = state.currentBatsmen.first
        val strikerBefore = state.currentInningsData.batsmanStats.firstOrNull { it.playerId == striker.id }
        for (seed in 0 until 60) {
            val o = ballAt(state, bowling, seed)
            val where = "seed $seed"
            val c = o.ballContext ?: throw AssertionError("$where: the ball carries no context")
            assertEquals("$where: the side batting", state.battingTeam.name, c.battingTeamName)
            assertEquals("$where: the score after the ball", state.score.runs + o.runs + o.extraRuns, c.scoreRuns)
            assertEquals("$where: the wickets after the ball", state.score.wickets + if (o.isWicket) 1 else 0, c.scoreWickets)
            assertEquals("$where: the score before it", state.score.runs, c.scoreBefore)
            assertEquals("$where: the striker's runs", (strikerBefore?.runs ?: 0) + o.runs, c.strikerRuns)
            // A wide is not a ball faced; a no-ball is (MatchStats.updateInningsDataForBall's own rule).
            assertEquals(
                "$where: the striker's balls",
                (strikerBefore?.ballsFaced ?: 0) + if (o.isWide) 0 else 1,
                c.strikerBalls
            )
            // The stand counts everything the side scored while the two were together, and a wicket ends it.
            assertEquals(
                "$where: the stand",
                state.currentInningsData.currentPartnership.totalRuns + if (o.isWicket) o.extraRuns else o.runs + o.extraRuns,
                c.standRuns
            )
            // A run out is not the bowler's wicket (MatchStats.updateInningsDataForBall's own rule).
            val bowlerBefore = state.currentInningsData.bowlerStats.firstOrNull { it.playerId == o.bowlerId }
            assertEquals(
                "$where: the bowler's wickets",
                (bowlerBefore?.wickets ?: 0) + if (o.isWicket && o.dismissalType != DismissalType.RUN_OUT) 1 else 0,
                c.bowlerWickets
            )
        }
    }

    @Test
    fun theLastBallOfTheOverKnowsItIsTheLastBall() {
        val (state, bowling) = firstBall()
        // The sixth legal ball of an over, so the over entry will follow this ball and carry the score itself.
        val sixth = state.copy(score = state.score.copy(balls = 5))
        for (seed in 0 until 20) {
            val o = ballAt(sixth, bowling, seed)
            val c = o.ballContext ?: throw AssertionError("seed $seed: the ball carries no context")
            val legal = !o.isWide && !o.isNoBall
            assertEquals("seed $seed: the over ends on this ball", legal, c.overEnds)
        }
    }

    @Test
    fun aWicketLineSaysWhatTheManMade() {
        val (state, bowling) = firstBall()
        var wickets = 0
        for (seed in 0 until 400) {
            val o = ballAt(state, bowling, seed)
            if (!o.isWicket) continue
            wickets++
            val c = o.ballContext ?: throw AssertionError("seed $seed: the wicket ball carries no context")
            val out = c.outName ?: throw AssertionError("seed $seed: a wicket with nobody out")
            val entry = BallCommentary.generate(o, state.currentBatsmen.first.name, state.currentBowler.name)
                ?: throw AssertionError("seed $seed: no entry for a wicket")
            assertTrue("seed $seed: the entry does not name the man out: $entry", entry.contains(out))
            if (c.outRuns == 0) {
                assertTrue("seed $seed: a duck is not said: $entry", entry.contains("$out goes for a duck."))
            } else {
                assertTrue(
                    "seed $seed: the entry does not carry his figures: $entry",
                    entry.contains("$out goes for ${c.outRuns} off ${c.outBalls} ball")
                )
            }
        }
        assertTrue("no wicket in 400 balls, so the wicket line was never tried", wickets > 0)
    }
}
