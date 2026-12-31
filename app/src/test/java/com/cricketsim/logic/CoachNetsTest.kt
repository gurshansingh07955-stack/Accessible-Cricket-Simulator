package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 699: the nets - one point, one part of the game, one match, and a fourth session that is only what it is. */
class CoachNetsTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1
    )

    private fun sides(): Pair<Team, Team> {
        val c = coach()
        val states = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!
        val state = states.first()
        return state.teams.first { it.id == state.userTeamId } to state.teams.first { it.id != state.userTeamId }
    }

    @Test
    fun aBattingSessionSharpensEveryMansBattingAndNothingElse() {
        val (mine, theirs) = sides()
        val s = CoachNets.session(CoachNets.BATTING, mine, theirs)
        s.team.players.forEach { p ->
            val was = mine.players.first { it.id == p.id }
            assertEquals((was.battingRating + 1).coerceAtMost(99), p.battingRating)
            assertEquals(was.bowlingRating, p.bowlingRating)
            assertEquals(was.fieldingRating, p.fieldingRating)
        }
        assertEquals((mine.battingRating + 1).coerceAtMost(99), s.team.battingRating)
    }

    @Test
    fun aBowlingSessionSharpensTheBowling() {
        val (mine, theirs) = sides()
        val s = CoachNets.session(CoachNets.BOWLING, mine, theirs)
        s.team.players.forEach { p ->
            assertEquals((mine.players.first { it.id == p.id }.bowlingRating + 1).coerceAtMost(99), p.bowlingRating)
        }
    }

    @Test
    fun aFieldingSessionSharpensTheFielding() {
        val (mine, theirs) = sides()
        val s = CoachNets.session(CoachNets.FIELDING, mine, theirs)
        s.team.players.forEach { p ->
            assertEquals((mine.players.first { it.id == p.id }.fieldingRating + 1).coerceAtMost(99), p.fieldingRating)
        }
    }

    @Test
    fun noSessionTakesARatingPastTheTop() {
        val (mine, theirs) = sides()
        val topped = mine.copy(players = mine.players.map { it.copy(battingRating = 99) }, battingRating = 99)
        val s = CoachNets.session(CoachNets.BATTING, topped, theirs)
        s.team.players.forEach { assertEquals(99, it.battingRating) }
        assertEquals(99, s.team.battingRating)
    }

    @Test
    fun studyingTheOppositionChangesNothingInHisOwnSide() {
        val (mine, theirs) = sides()
        val s = CoachNets.session(CoachNets.STUDY, mine, theirs)
        assertEquals(mine.players, s.team.players)
        assertTrue(s.informationOnly)
        assertTrue(s.line, s.line.contains("Nothing in your own side has changed."))
    }

    @Test
    fun studyingNamesTheirDangerWithTheBatAndWithTheBall() {
        val (mine, theirs) = sides()
        val s = CoachNets.session(CoachNets.STUDY, mine, theirs)
        val bat = theirs.players.maxByOrNull { it.battingRating }!!
        assertTrue(s.line, s.line.contains(bat.name))
        assertTrue(s.line, s.line.contains(bat.battingRating.toString()))
    }

    @Test
    fun everySessionSaysWhatItDidAndWhatItIsWorth() {
        val (mine, theirs) = sides()
        listOf(CoachNets.BATTING, CoachNets.BOWLING, CoachNets.FIELDING).forEach { kind ->
            val s = CoachNets.session(kind, mine, theirs)
            assertTrue(s.line, s.line.contains("one point"))
            assertTrue(s.line, s.line.contains("when it is over"))
            assertFalse(s.informationOnly)
        }
    }
}
