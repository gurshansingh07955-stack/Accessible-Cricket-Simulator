package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 703: the plan for a match and the verdict on it - judged by the competition's own numbers, worth one point at most. */
class CoachPlanTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1
    )

    private fun season(): TournamentState {
        val c = coach()
        return CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!.first()
    }

    @Test
    fun thereAreThreePlansAndEachSaysWhatItIs() {
        assertEquals(3, CoachPlan.PLANS.size)
        CoachPlan.PLANS.forEach { p ->
            assertTrue(p.title.isNotEmpty())
            assertTrue(p.line.endsWith("."))
        }
        assertEquals(listOf(CoachPlan.ATTACK, CoachPlan.DRY, CoachPlan.SIMPLE), CoachPlan.PLANS.map { it.kind })
    }

    @Test
    fun aFreshCompetitionHasNoBaselineToJudgeAgainst() {
        assertNull(CoachPlan.baseline(season()))
    }

    @Test
    fun theBaselineIsTheAverageInningsOfWhatHasBeenPlayed() {
        val state = season()
        val r = FixtureResult(
            winnerId = state.userTeamId, summary = "won", firstBattingId = state.userTeamId,
            firstRuns = 180, firstWickets = 6, firstBalls = 120,
            secondRuns = 140, secondWickets = 10, secondBalls = 110
        )
        val played = state.copy(fixtures = state.fixtures.mapIndexed { i, f -> if (i == 0) f.copy(result = r) else f })
        assertEquals((180 + 140) / 2, CoachPlan.baseline(played))
    }

    @Test
    fun goingAfterTheWeakEndComesOffWhenTheRunsCome() {
        val v = CoachPlan.judge(CoachPlan.ATTACK, mine = 190, theirs = 150, won = true, baseline = 170)
        assertTrue(v.worked)
        assertEquals(1, v.board)
        assertEquals(1, v.reputation)
        assertTrue(v.line, v.line.contains("190"))
        assertTrue(v.line, v.line.contains("came off"))
    }

    @Test
    fun goingAfterTheWeakEndDoesNotComeOffWhenTheRunsDoNot() {
        val v = CoachPlan.judge(CoachPlan.ATTACK, mine = 130, theirs = 150, won = false, baseline = 170)
        assertFalse(v.worked)
        assertEquals(0, v.board)
        assertEquals(0, v.reputation)
        assertTrue(v.line, v.line.contains("did not come off"))
        assertTrue(v.line, v.line.contains("Nothing is taken from you"))
    }

    @Test
    fun dryingUpTheirDangerManComesOffWhenTheirInningsNeverGetsAway() {
        val v = CoachPlan.judge(CoachPlan.DRY, mine = 160, theirs = 120, won = true, baseline = 170)
        assertTrue(v.worked)
        assertTrue(v.line, v.line.contains("never got away"))
    }

    @Test
    fun keepingItSimpleIsJudgedOnTheShapeOfTheResult() {
        val narrow = CoachPlan.judge(CoachPlan.SIMPLE, mine = 150, theirs = 145, won = false, baseline = 170)
        assertTrue("a five run defeat is still the shape he asked for", narrow.worked)
        val collapse = CoachPlan.judge(CoachPlan.SIMPLE, mine = 90, theirs = 180, won = false, baseline = 170)
        assertFalse(collapse.worked)
        assertTrue(collapse.line, collapse.line.contains("came apart"))
    }

    @Test
    fun withNothingPlayedThePlanIsJudgedOnTheMatchItself() {
        val v = CoachPlan.judge(CoachPlan.ATTACK, mine = 175, theirs = 150, won = true, baseline = null)
        assertTrue(v.worked)
        assertTrue(v.line, v.line.contains("nothing else has been played"))
    }
}
