package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 714: the staff - four jobs, three men each, a real effect and the line before he hires. */
class CoachStaffTest {

    private fun coach(budget: Int = CoachMarket.START_BUDGET) = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1, budget = budget
    )

    @Test
    fun thereAreFourJobsAndEveryManSaysWhatHeDoesAndWhatHeCosts() {
        assertEquals(4, CoachStaff.ROLES.size)
        val c = coach()
        CoachStaff.ROLES.forEach { role ->
            val men = CoachStaff.candidates(c, role.kind, Random(3))
            assertEquals(3, men.size)
            men.forEach { m ->
                assertTrue(m.line(), m.line().contains(CoachStaff.roleTitle(role.kind).lowercase()))
                assertTrue(m.line(), m.line().contains("costs ${m.cost}"))
                assertTrue(m.line(), m.line().contains(role.what))
            }
        }
    }

    @Test
    fun hiringSpendsTheMoneyAndPutsHimInPost() {
        val c = coach()
        val man = CoachStaff.candidates(c, CoachStaff.BATTING, Random(4)).first()
        val after = CoachStaff.hire(c, man)
        assertNotNull(after)
        assertEquals(c.budget - man.cost, after!!.budget)
        assertEquals(man.quality, CoachStaff.qualityOf(after, CoachStaff.BATTING))
        assertTrue(after.news!!.last().contains(man.name))
    }

    @Test
    fun aManHeCannotAffordSaysWhyRatherThanBeingHired() {
        val c = coach(budget = 5)
        val man = CoachStaff.candidates(c, CoachStaff.BOWLING, Random(5)).first()
        assertNotNull(CoachStaff.problem(c, man))
        assertNull(CoachStaff.hire(c, man))
    }

    @Test
    fun aSpecialistMakesAWeekWorthTwoPointsInsteadOfOne() {
        val c = coach()
        assertEquals(1, CoachStaff.weekValue(c, CoachTraining.BATTING))
        val hired = CoachStaff.hire(c, CoachStaff.candidates(c, CoachStaff.BATTING, Random(6)).first())!!
        assertEquals(2, CoachStaff.weekValue(hired, CoachTraining.BATTING))
        assertEquals("a batting coach does not make a bowling week better", 1, CoachStaff.weekValue(hired, CoachTraining.BOWLING))
    }

    @Test
    fun theAssistantKeepsTheRoomOffTheFloor() {
        val c = coach()
        assertEquals(CoachMorale.LOW, CoachStaff.moraleFloor(c))
        val hired = CoachStaff.hire(c, CoachStaff.candidates(c, CoachStaff.ASSISTANT, Random(7)).first())!!
        assertEquals(CoachStaff.ASSISTANT_FLOOR, CoachStaff.moraleFloor(hired))
    }

    @Test
    fun releasingAManLeavesTheJobEmptyAndKeepsTheMoneySpent() {
        val c = coach()
        val man = CoachStaff.candidates(c, CoachStaff.FIELDING, Random(8)).first()
        val hired = CoachStaff.hire(c, man)!!
        val after = CoachStaff.release(hired, CoachStaff.FIELDING)
        assertNotNull(after)
        assertEquals(0, CoachStaff.qualityOf(after!!, CoachStaff.FIELDING))
        assertEquals(hired.budget, after.budget)
        assertNull(CoachStaff.release(after, CoachStaff.FIELDING))
    }

    @Test
    fun theSummarySaysWhoIsInPostOrThatNobodyIs() {
        val c = coach()
        assertTrue(CoachStaff.summary(c).contains("no staff yet"))
        val hired = CoachStaff.hire(c, CoachStaff.candidates(c, CoachStaff.BOWLING, Random(9)).first())!!
        assertTrue(CoachStaff.summary(hired).contains("bowling coach is in post"))
    }
}
