package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 709: the field plan for one of their batters - judged on that man, and moving no rating at all. */
class CoachFieldPlanTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1
    )

    private fun opponents(): Team {
        val c = coach()
        val state = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!.first()
        return state.teams.first { it.id != state.userTeamId }
    }

    @Test
    fun thereAreThreeSettingsAndEachSaysWhatItIs() {
        assertEquals(3, CoachFieldPlan.SETTINGS.size)
        CoachFieldPlan.SETTINGS.forEach { assertTrue(it.line.endsWith(".")) }
    }

    @Test
    fun theTargetsAreTheirBattersBestFirst() {
        val them = opponents()
        val targets = CoachFieldPlan.targets(them)
        assertEquals(them.players.size, targets.size)
        assertEquals(them.players.maxByOrNull { it.battingRating }!!.id, targets.first().id)
    }

    @Test
    fun goingAtHimHeldWhenHeScoredUnderHisAverage() {
        val v = CoachFieldPlan.judge(CoachFieldPlan.AT_HIM, "X", runs = 12, average = 40)
        assertTrue(v.held)
        assertTrue(v.line, v.line.contains("The plan held him."))
        assertTrue(v.line, v.line.contains("12"))
    }

    @Test
    fun goingAtHimDidNotHoldWhenHeScoredMore() {
        val v = CoachFieldPlan.judge(CoachFieldPlan.AT_HIM, "X", runs = 70, average = 40)
        assertFalse(v.held)
        assertTrue(v.line, v.line.contains("did not hold him"))
    }

    @Test
    fun pushingHimBackAllowsFifteenMoreRunsBeforeItCountsAsAFailure() {
        assertTrue(CoachFieldPlan.judge(CoachFieldPlan.BACK, "X", runs = 50, average = 40).held)
        assertFalse(CoachFieldPlan.judge(CoachFieldPlan.BACK, "X", runs = 60, average = 40).held)
    }

    @Test
    fun aBatterWithNoAverageIsJudgedOnAPlainThirty() {
        assertTrue(CoachFieldPlan.judge(CoachFieldPlan.TIGHT, "X", runs = 20, average = null).held)
        assertFalse(CoachFieldPlan.judge(CoachFieldPlan.TIGHT, "X", runs = 40, average = null).held)
    }

    @Test
    fun everyVerdictIsAWholeSentenceWithTheNumberInIt() {
        listOf(CoachFieldPlan.AT_HIM, CoachFieldPlan.TIGHT, CoachFieldPlan.BACK).forEach { kind ->
            val v = CoachFieldPlan.judge(kind, "X", runs = 27, average = 35)
            assertTrue(v.line, v.line.endsWith("."))
            assertTrue(v.line, v.line.contains("27"))
            assertTrue(v.line, v.line.contains("35"))
        }
    }
}
