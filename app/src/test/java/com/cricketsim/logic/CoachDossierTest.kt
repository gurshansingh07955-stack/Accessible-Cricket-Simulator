package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 701: the dossier - their record, their danger, and the end to attack, all read from the season. */
class CoachDossierTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1
    )

    private fun season(): TournamentState {
        val c = coach()
        return CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!.first()
    }

    @Test
    fun aSideThatHasNotPlayedIsDescribedAsSuch() {
        val state = season()
        val them = state.teams.first { it.id != state.userTeamId }
        val d = CoachDossier.of(state, them.id)
        assertTrue(d.spoken(), d.spoken().contains("have not played a match in this competition yet"))
    }

    @Test
    fun theDangerIsTheirBestBatterAndTheirBestBowler() {
        val state = season()
        val them = state.teams.first { it.id != state.userTeamId }
        val d = CoachDossier.of(state, them.id)
        val bestBat = them.players.maxByOrNull { it.battingRating }!!
        val bestBall = them.players.maxByOrNull { it.bowlingRating }!!
        assertEquals(bestBat.name, d.dangerBatName)
        assertEquals(bestBat.battingRating, d.dangerBatRating)
        assertEquals(bestBall.name, d.dangerBallName)
        assertEquals(bestBall.bowlingRating, d.dangerBallRating)
        assertTrue(d.spoken(), d.spoken().contains(bestBat.name))
        assertTrue(d.spoken(), d.spoken().contains(bestBall.name))
    }

    @Test
    fun theEndToAttackIsTheirWeakestBowler() {
        val state = season()
        val them = state.teams.first { it.id != state.userTeamId }
        val d = CoachDossier.of(state, them.id)
        val bowlers = them.players.filter { it.role == PlayerRole.BOWLER || it.role == PlayerRole.ALL_ROUNDER }
        val weakest = (if (bowlers.isEmpty()) them.players else bowlers).minByOrNull { it.bowlingRating }!!
        assertEquals(weakest.name, d.weakLinkName)
        assertTrue(d.spoken(), d.spoken().contains("end to attack is ${weakest.name}"))
    }

    @Test
    fun aSideThatIsNotInTheCompetitionSaysSoRatherThanGuessing() {
        val state = season()
        val d = CoachDossier.of(state, "nobody")
        assertTrue(d.spoken(), d.spoken().contains("not in this competition"))
        assertNull(d.dangerBatName)
    }

    @Test
    fun theRecordIsCountedFromMatchesThatActuallyHaveAResult() {
        val state = season()
        val them = state.teams.first { it.id != state.userTeamId }
        val d = CoachDossier.of(state, them.id)
        // Nothing has been played in a fresh season, so no result can be claimed.
        assertTrue(d.spoken(), d.spoken().contains("played 0") || d.spoken().contains("have not played a match"))
    }

    @Test
    fun theDossierForTheNextFixtureNamesTheSideHePlaysNext() {
        val state = season()
        val d = CoachDossier.forNext(state)
        assertNotNull(d)
        val next = CoachSeason.nextFixture(state)!!
        val themId = if (next.homeId == state.userTeamId) next.awayId else next.homeId
        val themName = state.teams.first { it.id == themId }.name
        assertTrue(d!!.spoken(), d.spoken().contains(themName))
    }

    @Test
    fun aCompetitionWithNoFixturesLeftHasNoDossier() {
        val state = season()
        val finished = state.copy(fixtures = state.fixtures.map { it.copy(result = null, homeId = null, awayId = null) })
        assertNull(CoachDossier.forNext(finished))
    }
}
