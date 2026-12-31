package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Patch 684: the coach's career - the numbers a result moves, what the board wants, and what it makes of a season.
 *
 * The two rules that matter here: a single result never decides anything (the numbers are small and clamped), and a sacking is a change of
 * level, never the loss of a save - which is why endOfSeason returns what happens rather than writing anything.
 */
class CoachProgressTest {

    private val coach = CoachProfile(
        id = "coach-prog", firstName = "A", lastName = "B", age = 45,
        country = "India", state = "Punjab", club = CareerWorld.clubs("India", "Punjab").first(),
        reputation = 20, boardConfidence = 50
    )
    private val season = CoachSeason.newSeason(coach, CoachSeason.clubs(coach, Random(9L)))!!

    @Test
    fun aResultMovesTheNumbersALittleAndNeverOutsideTheRange() {
        assertEquals(56 to 22, CoachProgress.afterMatch(50, 20, CoachProgress.MatchResult.WIN))
        assertEquals(51 to 20, CoachProgress.afterMatch(50, 20, CoachProgress.MatchResult.DRAW))
        assertEquals(44 to 19, CoachProgress.afterMatch(50, 20, CoachProgress.MatchResult.LOSS))
        // Clamped: a hundred stays a hundred, and nothing goes below nothing.
        assertEquals(100 to 100, CoachProgress.afterMatch(100, 100, CoachProgress.MatchResult.WIN))
        assertEquals(0 to 0, CoachProgress.afterMatch(0, 0, CoachProgress.MatchResult.LOSS))
        assertEquals(65 to 32, CoachProgress.afterTrophy(50, 20))
    }

    @Test
    fun theBoardWantsTheTopHalfOfEveryCompetition() {
        val objectives = CoachProgress.objectives(season)
        assertEquals(3, objectives.size)
        assertTrue(objectives.all { it.startsWith("Finish in the top half of the ") })
        assertTrue(objectives.first().contains("t20"))
    }

    @Test
    fun nothingIsJudgedUntilSomethingHasBeenPlayed() {
        val verdict = CoachProgress.verdict(season)
        assertEquals(0, verdict.total)
        assertTrue(verdict.line.contains("nothing to judge"))
        // And a season with nothing played changes no number and sacks nobody.
        val outcome = CoachProgress.endOfSeason(coach, season)
        assertEquals(coach.boardConfidence, outcome.confidence)
        assertEquals(coach.reputation, outcome.reputation)
        assertFalse(outcome.sacked)
        assertFalse(outcome.promoted)
    }

    @Test
    fun aPlayedSeasonIsJudgedByTheTableAndEndsInAContractAWarningOrTheDoor() {
        val t20 = season.first { CoachSeason.keyOf(it) == "t20" }
        val played = CoachSeason.advance(t20, kotlin.random.Random(4))
        val place = CoachProgress.placeIn(played)
        assertTrue("his club is in its own table", place >= 1)
        assertEquals(place <= (played.teams.size + 1) / 2, CoachProgress.objectiveMet(played))

        // A season where he finished top of every table: the board is delighted and the level above is interested.
        val winning = season.map { CoachSeason.advance(it, kotlin.random.Random(1)) }
        val verdict = CoachProgress.verdict(winning)
        assertTrue(verdict.total > 0)
        val outcome = CoachProgress.endOfSeason(coach.copy(boardConfidence = 90, reputation = 60), winning)
        if (verdict.allMet) assertTrue(outcome.promoted || outcome.line.contains("A new contract"))
        assertFalse(outcome.line.isBlank())
    }

    @Test
    fun aSackingChangesTheLevelAndNothingElse() {
        val losing = coach.copy(boardConfidence = 20, reputation = 5)
        val t20 = season.first { CoachSeason.keyOf(it) == "t20" }
        val played = CoachSeason.advance(t20, kotlin.random.Random(2))
        val outcome = CoachProgress.endOfSeason(losing, listOf(played))
        // Whatever the verdict, the numbers are inside the range and the save is never touched by this call.
        assertTrue(outcome.confidence in 0..100)
        assertTrue(outcome.reputation in 0..100)
        if (outcome.sacked) assertTrue(outcome.line.contains("your save carries on"))
        // A sack at club level stays at club level; above it, it drops one level.
        assertEquals(CoachWorld.CLUB, CoachProgress.levelAfterSack(CoachWorld.CLUB))
        assertEquals(CoachWorld.CLUB, CoachProgress.levelAfterSack(CoachWorld.STATE))
        assertEquals(CoachWorld.STATE, CoachProgress.levelAfterSack(CoachWorld.INTERNATIONAL))
    }

    @Test
    fun aResultIsReadOffTheFixtureHisClubPlayed() {
        val t20 = season.first { CoachSeason.keyOf(it) == "t20" }
        val mine = t20.userTeamId
        val his = t20.fixtures.first { it.homeId == mine || it.awayId == mine }
        assertEquals(null, CoachProgress.resultOf(t20))
        val won = t20.copy(fixtures = t20.fixtures.map { f ->
            if (f.id == his.id) f.copy(result = FixtureResult(mine, "Won.", his.homeId ?: mine, 160, 5, 120, 140, 9, 120)) else f
        })
        assertEquals(CoachProgress.MatchResult.WIN, CoachProgress.resultOf(won))
        val lost = t20.copy(fixtures = t20.fixtures.map { f ->
            val other = if (his.homeId == mine) his.awayId else his.homeId
            if (f.id == his.id) f.copy(result = FixtureResult(other, "Lost.", his.homeId ?: mine, 140, 9, 120, 160, 5, 120)) else f
        })
        assertEquals(CoachProgress.MatchResult.LOSS, CoachProgress.resultOf(lost))
    }
}
