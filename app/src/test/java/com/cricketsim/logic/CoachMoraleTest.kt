package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 705: morale - moved by results and by one word, worth at most one point of fielding, and always said out loud. */
class CoachMoraleTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1
    )

    private fun squad(): Team {
        val c = coach()
        val states = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!
        return states.first().teams.first { it.id == states.first().userTeamId }
    }

    @Test
    fun aWinLiftsAndALossDropsOnePoint() {
        assertEquals(1, CoachMorale.afterMatch(0, won = true))
        assertEquals(-1, CoachMorale.afterMatch(0, won = false))
        assertEquals(10, CoachMorale.afterMatch(10, won = true))
        assertEquals(-10, CoachMorale.afterMatch(-10, won = false))
    }

    @Test
    fun moraleIsWorthOnePointOfFieldingOnlyAtTheExtremes() {
        assertEquals(0, CoachMorale.effect(0))
        assertEquals(0, CoachMorale.effect(4))
        assertEquals(1, CoachMorale.effect(5))
        assertEquals(1, CoachMorale.effect(10))
        assertEquals(-1, CoachMorale.effect(-5))
        assertEquals(0, CoachMorale.effect(-4))
    }

    @Test
    fun aRoomThatIsUpFieldsOnePointBetterAndNeverMore() {
        val team = squad()
        val lifted = CoachMorale.apply(team, 8)
        lifted.players.forEach { p ->
            assertEquals((team.players.first { it.id == p.id }.fieldingRating + 1).coerceAtMost(99), p.fieldingRating)
        }
    }

    @Test
    fun aRoomThatIsDownFieldsOnePointWorse() {
        val team = squad()
        val dropped = CoachMorale.apply(team, -8)
        dropped.players.forEach { p ->
            assertEquals((team.players.first { it.id == p.id }.fieldingRating - 1).coerceAtLeast(10), p.fieldingRating)
        }
    }

    @Test
    fun aSteadyRoomChangesNothingAtAll() {
        val team = squad()
        assertEquals(team, CoachMorale.apply(team, 2))
    }

    @Test
    fun theLineSaysTheNumberAndWhatItIsWorth() {
        assertTrue(CoachMorale.line(6), CoachMorale.line(6).contains("morale is 6"))
        assertTrue(CoachMorale.line(6), CoachMorale.line(6).contains("worth one point of fielding"))
        assertTrue(CoachMorale.line(-6), CoachMorale.line(-6).contains("costing you one point of fielding"))
        assertTrue(CoachMorale.line(1), CoachMorale.line(1).contains("worth nothing on the field yet"))
    }

    @Test
    fun backingThemSaysWhatItWillDoBeforeItIsChosen() {
        val (after, line) = CoachMorale.talk(CoachMorale.BACK, 3)
        assertEquals(4, after)
        assertTrue(line, line.contains("from 3 to 4"))
    }

    @Test
    fun theTruthLiftsARoomThatIsDownAndLeavesOneThatIsUp() {
        assertEquals(-2, CoachMorale.talk(CoachMorale.HONEST, -3).first)
        assertEquals(3, CoachMorale.talk(CoachMorale.HONEST, 3).first)
    }

    @Test
    fun sayingNothingLeavesTheNumberAlone() {
        assertEquals(2, CoachMorale.talk(CoachMorale.NOTHING, 2).first)
        assertTrue(CoachMorale.talk(CoachMorale.NOTHING, 2).second.contains("stays at 2"))
    }
}
