package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 716: relationships - moved by what he actually does, worth one point either way, and always said out loud. */
class CoachRelationsTest {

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
    fun everyoneStartsNotKnowingHim() {
        assertEquals(CoachRelations.START, CoachRelations.trustOf(coach(), "anyone"))
    }

    @Test
    fun aWeekWithAManLiftsHimAndBeingLeftOutDropsHim() {
        val c = coach()
        val man = squad().players.first().id
        assertEquals(CoachRelations.START + 2, CoachRelations.trustOf(CoachRelations.trained(c, man), man))
        assertEquals(CoachRelations.START - 1, CoachRelations.trustOf(CoachRelations.leftOut(c, listOf(man)), man))
    }

    @Test
    fun trustIsWorthOnePointEitherWayAndNothingInBetween() {
        assertEquals(0, CoachRelations.effect(50))
        assertEquals(1, CoachRelations.effect(70))
        assertEquals(-1, CoachRelations.effect(30))
        assertEquals(0, CoachRelations.effect(31))
    }

    @Test
    fun aManWhoIsWithHimPlaysAPointAboveHisRatings() {
        val team = squad()
        val man = team.players.first()
        val c = coach().copy(trust = mapOf(man.id to 80))
        val lifted = CoachRelations.apply(team, c).players.first { it.id == man.id }
        assertEquals((man.battingRating + 1).coerceAtMost(99), lifted.battingRating)
        assertEquals((man.fieldingRating + 1).coerceAtMost(99), lifted.fieldingRating)
    }

    @Test
    fun aManWhoHasLostFaithPlaysAPointUnderThem() {
        val team = squad()
        val man = team.players.first()
        val c = coach().copy(trust = mapOf(man.id to 10))
        val dropped = CoachRelations.apply(team, c).players.first { it.id == man.id }
        assertEquals((man.battingRating - 1).coerceAtLeast(10), dropped.battingRating)
    }

    @Test
    fun aWonMatchLiftsTheWholeSquad() {
        val team = squad()
        val c = CoachRelations.afterMatch(coach(), team, won = true)
        team.players.forEach { assertEquals(CoachRelations.START + 1, CoachRelations.trustOf(c, it.id)) }
        val lost = CoachRelations.afterMatch(coach(), team, won = false)
        team.players.forEach { assertEquals(CoachRelations.START, CoachRelations.trustOf(lost, it.id)) }
    }

    @Test
    fun trustNeverGoesPastTheEnds() {
        val man = "p1"
        var c = coach()
        repeat(40) { c = CoachRelations.trained(c, man) }
        assertEquals(100, CoachRelations.trustOf(c, man))
        var d = coach()
        repeat(60) { d = CoachRelations.leftOut(d, listOf(man)) }
        assertEquals(0, CoachRelations.trustOf(d, man))
    }

    @Test
    fun theLineSaysTheNumberAndWhatItIsWorth() {
        assertTrue(CoachRelations.line("X", 80).contains("trust is 80"))
        assertTrue(CoachRelations.line("X", 80).contains("a point above"))
        assertTrue(CoachRelations.line("X", 10).contains("lost faith"))
        assertTrue(CoachRelations.line("X", 50).contains("does not know you yet"))
    }

    @Test
    fun aNeutralSquadHasNothingToSay() {
        assertTrue(CoachRelations.summary(coach(), squad()).contains("strong feeling"))
    }
}
