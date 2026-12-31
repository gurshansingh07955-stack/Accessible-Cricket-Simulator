package com.cricketsim.ui.match

import com.cricketsim.logic.BallOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 670: the ends change on the runs the batsmen RAN, and a wide's penalty is not one of them.
 *
 * He reported that two wides do not rotate the strike. They do not, in the engine: every wide was excluded from the rotation
 * altogether. The law is the one that applies to every other ball - the batsmen change ends when they run an odd number of
 * runs, and the wide's own penalty is not a run they ran. These are the four values a wide can have in this engine
 * (MatchEngine: one the keeper takes, two or three it got past him and was run down, five the boundary), beside the balls
 * that were already right, so the two can never drift apart again.
 */
class WideStrikeTest {

    private fun ball(
        runs: Int = 0,
        wide: Boolean = false,
        noBall: Boolean = false,
        extraRuns: Int = 0,
        byes: Int = 0,
        legByes: Int = 0
    ): BallOutcome = BallOutcome(
        runs = runs,
        isWicket = false,
        isWide = wide,
        isNoBall = noBall,
        extraRuns = extraRuns,
        batsmanId = "striker",
        bowlerId = "bowler",
        commentary = "",
        byes = byes,
        legByes = legByes
    )

    @Test
    fun aWideTheKeeperTakesDoesNotChangeTheEnds() {
        assertFalse(MatchSimulation.changesEnds(ball(wide = true, extraRuns = 1)))
    }

    @Test
    fun aWideTheyRunOneOffChangesTheEnds() {
        // Two to the score: the penalty and the run they ran. This is the one he reported.
        assertTrue(MatchSimulation.changesEnds(ball(wide = true, extraRuns = 2)))
        assertEquals(1, MatchSimulation.runsRun(ball(wide = true, extraRuns = 2)))
    }

    @Test
    fun aWideTheyRunTwoOffDoesNotChangeTheEnds() {
        assertFalse(MatchSimulation.changesEnds(ball(wide = true, extraRuns = 3)))
    }

    @Test
    fun aWideThatReachesTheBoundaryDoesNotChangeTheEnds() {
        // Five: the penalty and four awarded, not run. The batsmen come back to the ends they were on.
        assertFalse(MatchSimulation.changesEnds(ball(wide = true, extraRuns = 5)))
    }

    @Test
    fun theRunsOffTheBatStillChangeTheEndsExactlyAsBefore() {
        assertFalse(MatchSimulation.changesEnds(ball(runs = 0)))
        assertTrue(MatchSimulation.changesEnds(ball(runs = 1)))
        assertFalse(MatchSimulation.changesEnds(ball(runs = 2)))
        assertTrue(MatchSimulation.changesEnds(ball(runs = 3)))
        assertFalse(MatchSimulation.changesEnds(ball(runs = 4)))
        assertFalse(MatchSimulation.changesEnds(ball(runs = 6)))
    }

    @Test
    fun byesAndLegByesAreRunsRun() {
        assertTrue(MatchSimulation.changesEnds(ball(byes = 1)))
        assertFalse(MatchSimulation.changesEnds(ball(byes = 2)))
        assertTrue(MatchSimulation.changesEnds(ball(legByes = 1)))
        assertTrue(MatchSimulation.changesEnds(ball(runs = 2, byes = 1)))
    }

    @Test
    fun aNoBallIsStillTheRunsOffTheBat() {
        // The no ball's own penalty is not a run they ran either, and it was already right: one run off the bat changes the
        // ends, two do not.
        assertTrue(MatchSimulation.changesEnds(ball(runs = 1, noBall = true, extraRuns = 1)))
        assertFalse(MatchSimulation.changesEnds(ball(runs = 2, noBall = true, extraRuns = 1)))
    }
}
