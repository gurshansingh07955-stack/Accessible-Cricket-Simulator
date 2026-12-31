package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Patch 676: the coach's eleven, his order and his captain.
 *
 * The rules held down here are deliberately narrow, because the game's own Playing XI screen has narrow rules too: an eleven is
 * usable when it is eleven men from the squad and nothing else. Everything else - no keeper, one bowler - is the coach's judgement and
 * his to get wrong, so nothing in this file refuses it.
 */
class CoachSelectionTest {

    private val coach = CoachProfile(
        id = "coach-sel", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = CareerWorld.clubs("India", "Punjab").first()
    )
    private val clubs = CoachSeason.clubs(coach, Random(3L))
    private val team: Team = CoachSeason.clubTeam(coach.id, 0, clubs.first())

    @Test
    fun theAutoPickIsElevenMenFromTheSquadInBattingOrder() {
        val xi = CoachSelection.auto(team)
        assertEquals(11, xi.size)
        assertEquals(11, xi.distinct().size)
        assertTrue(xi.all { id -> team.players.any { it.id == id } })
        assertNull(CoachSelection.problem(team, xi))
        assertNotNull(CoachSelection.autoCaptain(team))
    }

    @Test
    fun anElevenIsRefusedOnlyWhenItCannotBeUsed() {
        val xi = CoachSelection.auto(team)
        assertEquals("Choose exactly 11 players. You have 10.", CoachSelection.problem(team, xi.drop(1)))
        assertEquals("Choose exactly 11 players. You have 12.", CoachSelection.problem(team, xi + team.players.first { it.id !in xi }.id))
        assertEquals("One player is in your eleven twice. Choose it again.", CoachSelection.problem(team, xi.dropLast(1) + xi.first()))
        // A man who is no longer in the squad (a rebuilt squad) cannot be picked.
        val stranger = team.players.first().copy(id = "someone-else")
        val withStranger = xi.dropLast(1) + stranger.id
        assertEquals("One of the chosen players is not in your squad any more. Choose your eleven again.", CoachSelection.problem(team, withStranger))
    }

    @Test
    fun aSideWithoutAKeeperIsAllowedBecauseItIsTheCoachsJudgement() {
        val outfielders = team.players.filter { it.role != PlayerRole.WICKETKEEPER }.take(11).map { it.id }
        assertEquals(11, outfielders.size)
        assertNull(CoachSelection.problem(team, outfielders))
        // ...but the line he hears says what he has done.
        assertTrue(CoachSelection.describe(team, outfielders, null).contains("Nobody in this eleven is a wicketkeeper."))
    }

    @Test
    fun theBattingOrderPutsTheBatsmenFirstAndTheBowlersLast() {
        val xi = CoachSelection.auto(team)
        val order = CoachSelection.battingOrder(team, xi)
        assertEquals(xi.size, order.size)
        assertEquals(order.toSet(), xi.toSet())
        val roles = CoachSelection.players(team, order).map { it.role }
        val lastBatsman = roles.indexOfLast { it == PlayerRole.BATSMAN || it == PlayerRole.WICKETKEEPER }
        val firstBowler = roles.indexOfFirst { it == PlayerRole.BOWLER }
        if (lastBatsman >= 0 && firstBowler >= 0) assertTrue(lastBatsman < firstBowler)
    }

    @Test
    fun movingAManUpTheOrderKeepsEveryMan() {
        val order = CoachSelection.battingOrder(team, CoachSelection.auto(team))
        val moved = CoachSelection.move(order, 3, 0)
        assertEquals(order.toSet(), moved.toSet())
        assertEquals(order[3], moved[0])
        // Out of range changes nothing at all.
        assertEquals(order, CoachSelection.move(order, -1, 2))
        assertEquals(order, CoachSelection.move(order, 2, 99))
    }

    @Test
    fun theLineAboutTheSideNamesTheKeeperAndTheCaptain() {
        val xi = CoachSelection.auto(team)
        val captain = CoachSelection.autoCaptain(team)
        val line = CoachSelection.describe(team, xi, captain)
        assertTrue(line.startsWith("11 players: "))
        assertTrue(line.contains("captains the side."))
        assertEquals("No eleven picked yet.", CoachSelection.describe(team, emptyList(), null))
    }
}
