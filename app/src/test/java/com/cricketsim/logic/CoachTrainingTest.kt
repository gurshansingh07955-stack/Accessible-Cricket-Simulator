package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 695: the week - one man, one skill, one point, with a cap and a line that says both numbers. */
class CoachTrainingTest {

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
    fun aWeekOnBattingMovesBattingAndNothingElse() {
        val team = squad()
        val man = team.players.first { it.battingRating < 99 }
        val week = CoachTraining.week(team, CoachTraining.Plan(man.id, CoachTraining.BATTING))
        val after = week.team.players.first { it.id == man.id }
        assertEquals(man.battingRating + 1, after.battingRating)
        assertEquals(man.bowlingRating, after.bowlingRating)
        assertEquals(man.fieldingRating, after.fieldingRating)
        assertTrue(week.changed)
    }

    @Test
    fun aWeekOnBowlingMovesBowlingAndNothingElse() {
        val team = squad()
        val man = team.players.first { it.bowlingRating < 99 }
        val after = CoachTraining.week(team, CoachTraining.Plan(man.id, CoachTraining.BOWLING)).team.players.first { it.id == man.id }
        assertEquals(man.bowlingRating + 1, after.bowlingRating)
        assertEquals(man.battingRating, after.battingRating)
    }

    @Test
    fun aWeekOnFieldingMovesFieldingAndNothingElse() {
        val team = squad()
        val man = team.players.first { it.fieldingRating < 99 }
        val after = CoachTraining.week(team, CoachTraining.Plan(man.id, CoachTraining.FIELDING)).team.players.first { it.id == man.id }
        assertEquals(man.fieldingRating + 1, after.fieldingRating)
        assertEquals(man.battingRating, after.battingRating)
        assertEquals(man.bowlingRating, after.bowlingRating)
    }

    @Test
    fun theLineSaysTheOldNumberAndTheNewOne() {
        val team = squad()
        val man = team.players.first { it.battingRating < 99 }
        val week = CoachTraining.week(team, CoachTraining.Plan(man.id, CoachTraining.BATTING))
        assertTrue(week.line, week.line.contains("${man.battingRating} to ${man.battingRating + 1}"))
        assertTrue(week.line, week.line.contains(man.name))
        assertTrue(week.line, week.line.contains("more this season"))
    }

    @Test
    fun theCapStopsTheSameManBeingDrilledAllSeason() {
        val team = squad()
        val man = team.players.first()
        val gains = mapOf(man.id to CoachTraining.MAX_GAIN_PER_SEASON)
        val week = CoachTraining.week(team, CoachTraining.Plan(man.id, CoachTraining.BATTING), gains)
        assertFalse(week.changed)
        assertEquals(CoachTraining.ratingOf(man, CoachTraining.BATTING), week.after)
        assertTrue(week.line, week.line.contains("already taken"))
    }

    @Test
    fun theLastPointSaysItIsTheLastOne() {
        val team = squad()
        val man = team.players.first { it.battingRating < 99 }
        val gains = mapOf(man.id to CoachTraining.MAX_GAIN_PER_SEASON - 1)
        val week = CoachTraining.week(team, CoachTraining.Plan(man.id, CoachTraining.BATTING), gains)
        assertTrue(week.changed)
        assertTrue(week.line, week.line.contains("last point of training this season"))
    }

    @Test
    fun aRatingNeverGoesPastTheTop() {
        val team = squad()
        val man = team.players.first().copy(battingRating = 99)
        val patched = team.copy(players = team.players.map { if (it.id == man.id) man else it })
        val week = CoachTraining.week(patched, CoachTraining.Plan(man.id, CoachTraining.BATTING))
        assertFalse(week.changed)
        assertEquals(99, week.after)
    }

    @Test
    fun aManWhoIsNotInTheSquadChangesNothing() {
        val team = squad()
        val week = CoachTraining.week(team, CoachTraining.Plan("nobody", CoachTraining.BATTING))
        assertFalse(week.changed)
        assertEquals(team.players, week.team.players)
    }

    @Test
    fun theWeekIsWrittenIntoEveryCompetition() {
        val c = coach()
        val states = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(9)))!!
        val team = states.first().teams.first { it.id == states.first().userTeamId }
        val man = team.players.first { it.battingRating < 99 }
        val week = CoachTraining.week(team, CoachTraining.Plan(man.id, CoachTraining.BATTING))
        val updated = CoachTraining.applyToSeason(states, week.team)
        updated.forEach { state ->
            val his = state.teams.first { it.id == state.userTeamId }
            assertEquals(man.battingRating + 1, his.players.first { it.id == man.id }.battingRating)
        }
    }
}
