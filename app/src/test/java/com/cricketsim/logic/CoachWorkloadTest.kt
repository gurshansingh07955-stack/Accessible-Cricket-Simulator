package com.cricketsim.logic

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 710: the workload book - who has bowled how much, counted from the season's own figures. */
class CoachWorkloadTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1
    )

    private fun season(): TournamentState {
        val c = coach()
        return CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!.first()
    }

    @Test
    fun aCompetitionWithNobodyPlayingHasNoLoadToCount() {
        assertTrue(CoachWorkload.report(season()).first().contains("no load to count"))
    }

    @Test
    fun theHeaviestLoadIsNamedFirst() {
        val state = season()
        val myTeam = state.teams.first { it.id == state.userTeamId }
        val a = myTeam.players[0]
        val b = myTeam.players[1]
        val stats = mapOf(
            a.id to PlayerStats(playerId = a.id, teamId = myTeam.id, name = a.name, matches = 4, ballsBowled = 96),
            b.id to PlayerStats(playerId = b.id, teamId = myTeam.id, name = b.name, matches = 4, ballsBowled = 60)
        )
        val report = CoachWorkload.report(state.copy(playerStats = stats))
        assertTrue(report.first(), report.first().contains(a.name))
        assertTrue(report.first(), report.first().contains("96"))
        val book = CoachWorkload.book(state.copy(playerStats = stats))
        assertTrue(book.first().balls >= book.last().balls)
    }

    @Test
    fun aManWhoHasNotBowledIsSaidToHaveNotBowled() {
        val state = season()
        val myTeam = state.teams.first { it.id == state.userTeamId }
        val a = myTeam.players[0]
        val stats = mapOf(a.id to PlayerStats(playerId = a.id, teamId = myTeam.id, name = a.name, matches = 2, ballsBowled = 0))
        val book = CoachWorkload.book(state.copy(playerStats = stats))
        assertTrue(book.first().line(), book.first().line().contains("has not bowled a ball"))
    }

    @Test
    fun theReportSaysWhoHasNotBeenUsed() {
        val state = season()
        val myTeam = state.teams.first { it.id == state.userTeamId }
        val a = myTeam.players[0]
        val b = myTeam.players[1]
        val stats = mapOf(
            a.id to PlayerStats(playerId = a.id, teamId = myTeam.id, name = a.name, matches = 3, ballsBowled = 60),
            b.id to PlayerStats(playerId = b.id, teamId = myTeam.id, name = b.name, matches = 3, ballsBowled = 0)
        )
        val report = CoachWorkload.report(state.copy(playerStats = stats))
        assertTrue(report.joinToString(" "), report.joinToString(" ").contains("${b.name} has not bowled at all"))
    }

    @Test
    fun everyLineIsAWholeSentence() {
        val state = season()
        val myTeam = state.teams.first { it.id == state.userTeamId }
        val stats = myTeam.players.take(3).associate {
            it.id to PlayerStats(playerId = it.id, teamId = myTeam.id, name = it.name, matches = 2, ballsBowled = 48)
        }
        CoachWorkload.report(state.copy(playerStats = stats)).forEach { assertTrue(it, it.endsWith(".")) }
    }
}
