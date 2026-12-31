package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 693: the turn of a season - the same club, an older squad, and a new set of fixtures. */
class CoachRolloverTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 2
    )

    private fun previous(coach: CoachProfile): List<TournamentState> {
        val states = CoachSeason.newSeason(coach.copy(season = 1), CoachSeason.clubs(coach, Random(4)))
        assertNotNull(states)
        return states!!
    }

    @Test
    fun noSeasonToCarryOverMeansNoRollover() {
        assertNull(CoachRollover.nextSeason(coach(), emptyList(), Random(1)))
    }

    @Test
    fun theNewSeasonHasTheSameShapeAsAnyOtherSeason() {
        val c = coach()
        val made = CoachRollover.nextSeason(c, previous(c), Random(2))
        assertNotNull(made)
        assertEquals(3, made!!.states.size)
        made.states.forEach { s ->
            assertTrue(s.teams.any { it.id == s.userTeamId })
            assertTrue(s.fixtures.isNotEmpty())
        }
    }

    @Test
    fun hisClubKeepsTheSameIdAndNameInEveryCompetition() {
        val c = coach()
        val made = CoachRollover.nextSeason(c, previous(c), Random(3))!!
        val ids = made.states.map { s -> s.teams.first { it.id == s.userTeamId }.id }.toSet()
        assertEquals(1, ids.size)
        val names = made.states.map { s -> s.teams.first { it.id == s.userTeamId }.name }.toSet()
        assertEquals(1, names.size)
    }

    @Test
    fun theSquadIsAYearOlderRatherThanTheSameMenForEver() {
        val c = coach()
        val before = previous(c)
        val hisBefore = before.first().teams.first { it.id == before.first().userTeamId }
        val made = CoachRollover.nextSeason(c, before, Random(5))!!
        val hisAfter = made.states.first().teams.first { it.id == made.states.first().userTeamId }
        assertEquals("the squad size should stay the same", hisBefore.players.size, hisAfter.players.size)
        // Season two is one step of ageing: at least one rating has to have moved, or nothing has evolved.
        val moved = hisAfter.players.count { p ->
            val was = hisBefore.players.firstOrNull { it.id == p.id } ?: return@count false
            p.battingRating != was.battingRating || p.bowlingRating != was.bowlingRating || p.fieldingRating != was.fieldingRating
        }
        assertTrue("no rating moved between seasons", moved > 0 || hisAfter.players.map { it.id } != hisBefore.players.map { it.id })
    }

    private fun squadOf(c: CoachProfile): Team {
        val states = CoachSeason.newSeason(c.copy(season = 1), CoachSeason.clubs(c, Random(4)))!!
        return states.first().teams.first { it.id == states.first().userTeamId }
    }

    @Test
    fun theLineSaysWhatHappenedWithTheNumbersInIt() {
        val before = squadOf(coach())
        val risen = before.players[0].copy(battingRating = before.players[0].battingRating + 5)
        val slipped = before.players[1].copy(bowlingRating = before.players[1].bowlingRating - 5)
        val newcomer = before.players.last().copy(id = "new_man", name = "New Man")
        val rest = before.players.drop(2).dropLast(1)
        val after = before.copy(players = listOf(risen, slipped) + rest + newcomer)
        val line = CoachRollover.changeLine(before, after)
        assertTrue(line, line.contains("one new player has come in"))
        assertTrue(line, line.contains("one has left the game"))
        assertTrue(line, line.contains("one has improved"))
        assertTrue(line, line.contains("one has slipped"))
    }

    @Test
    fun anUnchangedSquadSaysSoPlainly() {
        val team = squadOf(coach())
        assertEquals(
            "A new season: the same squad, a year older. Your squad page lists every man and his ratings.",
            CoachRollover.changeLine(team, team)
        )
    }
}
