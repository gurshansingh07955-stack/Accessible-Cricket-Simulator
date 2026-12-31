package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 717: retentions and the right to match - every price said before it is paid. */
class CoachLeagueRulesTest {

    private fun coach(budget: Int = CoachMarket.START_BUDGET) = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1, budget = budget
    )

    private fun squad(): Team {
        val c = coach()
        val states = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!
        return states.first().teams.first { it.id == states.first().userTeamId }
    }

    @Test
    fun keepingAManCostsHisFeePlusAFifth() {
        val p = squad().players.first()
        assertEquals(CoachMarket.feeOf(p) + CoachMarket.feeOf(p) * 20 / 100, CoachLeagueRules.retentionPrice(p))
    }

    @Test
    fun heCanKeepThreeAndNoMore() {
        val c = coach()
        val team = squad()
        val men = team.players.take(4)
        var kept = emptyList<String>()
        var coach = c
        men.take(3).forEach { p ->
            val done = CoachLeagueRules.retain(coach, kept, p)
            assertNotNull(done)
            coach = done!!.first
            kept = done.second
        }
        assertEquals(3, kept.size)
        assertNotNull(CoachLeagueRules.retainProblem(coach, kept, men[3]))
        assertNull(CoachLeagueRules.retain(coach, kept, men[3]))
    }

    @Test
    fun heCannotKeepAManHeCannotAfford() {
        val c = coach(budget = 1)
        val p = squad().players.first()
        assertTrue(CoachLeagueRules.retainProblem(c, emptyList(), p)!!.contains("you cannot keep him"))
        assertNull(CoachLeagueRules.retain(c, emptyList(), p))
    }

    @Test
    fun keepingTheSameManTwiceIsRefused() {
        val c = coach()
        val p = squad().players.first()
        assertTrue(CoachLeagueRules.retainProblem(c, listOf(p.id), p)!!.contains("already kept"))
    }

    @Test
    fun theMatchLineSaysThePriceAndWhatWouldBeLeft() {
        val p = squad().players.first()
        val line = CoachLeagueRules.matchLine(p, 120, 300)
        assertTrue(line, line.contains("120"))
        assertTrue(line, line.contains("180"))
        assertTrue(line, line.contains("he goes"))
    }

    @Test
    fun matchingMeansMatchingAndHeCannotMatchWhatHeCannotAfford() {
        val c = coach(budget = 50)
        assertNotNull(CoachLeagueRules.matchProblem(c, 120))
        assertNull(CoachLeagueRules.match(c, squad(), squad().players.first(), 120))
        val rich = coach(budget = 300)
        val team = squad()
        val p = team.players.first()
        val done = CoachLeagueRules.match(rich, team, p, 120)
        assertNotNull(done)
        assertEquals(180, done!!.first.budget)
    }

    @Test
    fun aMatchedManComesBackIntoTheSquad() {
        val c = coach()
        val team = squad()
        val p = team.players.first()
        val done = CoachLeagueRules.match(c, team, p, 100)!!
        assertTrue(done.second.players.any { it.id == p.id })
        assertEquals(team.players.size + 1, done.second.players.size)
    }
}
