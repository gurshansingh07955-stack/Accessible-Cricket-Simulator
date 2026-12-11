package com.cricketsim.server

import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.StadiumData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The online phase machine, driven directly: no HTTP, no phones, no Android, no database.
 *
 * These are the invariants every stuck match of the last few days broke. A match that never leaves a phase, a hold that never hands the
 * match back, an innings that waits for a batsman who does not exist: all of them show up here as a phase that stops moving, and the
 * failure names the phase instead of costing a player his match and costing us a day of guessing.
 *
 * The computer is played against itself, which is the only way to run the machine without a phone: both seats are bots, so the server
 * makes every choice and the match can be driven from a clock alone, exactly as the server's own ticker drives it.
 */
class OnlinePhaseTest {

    /** Two computer seats, the first two teams in the game, the first ground: the server plays both sides itself. */
    private fun botMatch(): OnlineMatch {
        val teams = CricketData.getAllTeams()
        require(teams.size >= 2) { "the game needs at least two teams for this test" }
        val home = Seat(1L, "Home", teams[0], bot = true)
        val away = Seat(2L, "Away", teams[1], bot = true)
        val stadium = StadiumData.getAllStadiums().first()
        return OnlineMatch("test-match", "T20", MatchFormat.T20, home, away, false, stadium, Difficulty.MEDIUM)
    }

    /**
     * The longest any single phase can legitimately last. The longest clock in OnlineMatch is the pitch report at 240 seconds, so a
     * phase that holds for longer than this is a stuck match rather than a slow one.
     */
    private val longestPhaseSeconds = 250

    /**
     * Runs the match on a clock that moves a second at a time, the way the server's ticker does, and fails the moment a phase holds for
     * longer than any phase can, or the ball count goes backwards. Returns the number of ticks it took to finish.
     */
    private fun playOut(m: OnlineMatch, maxTicks: Int = 20000): Int {
        m.start()
        var lastPhase = m.phase.name
        var heldFor = 0
        var lastBall = m.ballNumber()
        for (i in 1..maxTicks) {
            m.tick(System.currentTimeMillis() + i * 1000L)
            val phase = m.phase.name
            if (phase == lastPhase) heldFor++ else { heldFor = 0; lastPhase = phase }
            assertTrue(
                "the match sat in phase " + phase + " for " + (heldFor + 1) + " seconds without moving",
                heldFor < longestPhaseSeconds
            )
            val ball = m.ballNumber()
            assertTrue("the ball count went backwards, " + lastBall + " to " + ball, ball >= lastBall)
            lastBall = ball
            if (phase == "FINISHED") return i
        }
        throw AssertionError("the match did not finish in " + maxTicks + " ticks; it is in phase " + m.phase.name)
    }

    @Test
    fun theComputerPlaysAMatchToTheEnd() {
        val m = botMatch()
        val ticks = playOut(m)
        assertTrue("the match finished without a single tick", ticks > 0)
        assertEquals("FINISHED", m.phase.name)
    }

    @Test
    fun aFinishedMatchStillHasItsScore() {
        val m = botMatch()
        playOut(m)
        val view = m.view(m.seatA)
        assertEquals("finished", view["phase"])
        assertTrue("the finished view carries no score", view["score"] != null)
    }
}
