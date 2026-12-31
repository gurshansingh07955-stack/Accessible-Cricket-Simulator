package com.cricketsim.logic

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 707: the analyst - the season's own numbers, in sentences a person would say. */
class CoachAnalystTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1
    )

    private fun season(): TournamentState {
        val c = coach()
        return CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!.first()
    }

    @Test
    fun aFreshCompetitionSaysThereIsNothingToCount() {
        val report = CoachAnalyst.report(season())
        assertTrue(report.first(), report.first().contains("nothing to count"))
    }

    @Test
    fun theReportCountsPlayedAndWonFromMatchesWithResults() {
        val state = season()
        val r = FixtureResult(
            winnerId = state.userTeamId, summary = "won", firstBattingId = state.userTeamId,
            firstRuns = 180, firstWickets = 6, firstBalls = 120,
            secondRuns = 150, secondWickets = 10, secondBalls = 118
        )
        val mine = state.fixtures.indexOfFirst { it.homeId == state.userTeamId || it.awayId == state.userTeamId }
        val played = state.copy(fixtures = state.fixtures.mapIndexed { i, f -> if (i == mine) f.copy(result = r) else f })
        val report = CoachAnalyst.report(played)
        assertTrue(report.first(), report.first().contains("played 1 and won 1"))
    }

    @Test
    fun hisRunScorerAndWicketTakerAreNamed() {
        val state = season()
        val myTeam = state.teams.first { it.id == state.userTeamId }
        val bat = myTeam.players.first()
        val ball = myTeam.players.last()
        val stats = mapOf(
            bat.id to PlayerStats(playerId = bat.id, teamId = myTeam.id, name = bat.name, matches = 3, runs = 210, highScore = 88),
            ball.id to PlayerStats(playerId = ball.id, teamId = myTeam.id, name = ball.name, matches = 3, wickets = 9)
        )
        val report = CoachAnalyst.report(state.copy(playerStats = stats))
        val text = report.joinToString(" ")
        assertTrue(text, text.contains(bat.name))
        assertTrue(text, text.contains("210"))
        assertTrue(text, text.contains(ball.name))
        assertTrue(text, text.contains("9"))
    }

    @Test
    fun everyLineIsAWholeSentence() {
        val state = season()
        val myTeam = state.teams.first { it.id == state.userTeamId }
        val p = myTeam.players.first()
        val stats = mapOf(p.id to PlayerStats(playerId = p.id, teamId = myTeam.id, name = p.name, matches = 2, runs = 90, wickets = 1, impact = 30.0))
        CoachAnalyst.report(state.copy(playerStats = stats)).forEach { line ->
            assertTrue("not a sentence: $line", line.endsWith("."))
        }
    }

    @Test
    fun aFreshReportIsNeverEmpty() {
        assertTrue(CoachAnalyst.report(season()).isNotEmpty())
    }
}
