package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 715: the auction - real men, real prices, and the coach either wins the lot or hears who did. */
class CoachAuctionTest {

    private fun coach(budget: Int = CoachMarket.START_BUDGET) = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1, budget = budget
    )

    private fun squad(): Team {
        val c = coach()
        val states = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!
        return states.first().teams.first { it.id == states.first().userTeamId }
    }

    private fun players(): List<Player> {
        val c = coach()
        val clubs = CoachSeason.clubs(c, Random(9))
        return CoachSeason.clubTeam(c.id, 1, clubs[1]).players
    }

    @Test
    fun theLotsAreTheBestMenFirstWithAStartingPriceUnderTheirWorth() {
        val lots = CoachAuction.lots(players(), "Ludhiana Lions", Random(2))
        assertTrue(lots.isNotEmpty())
        assertTrue(lots.first().startingPrice > 0)
        lots.forEach { assertTrue(it.startingPrice < CoachMarket.feeOf(it.player) + 1) }
    }

    @Test
    fun heWinsTheLotWhenHeGoesOverTheTop() {
        val lot = CoachAuction.lots(players(), "Them", Random(3)).first()
        val rivals = listOf(CoachAuction.Rival("Rivals", 40))
        val r = CoachAuction.run(lot, rivals, bid = 300, budget = 300, random = Random(4))
        assertTrue(r.wonByCoach)
        assertTrue(r.line, r.line.contains("You win"))
        assertTrue(r.price >= lot.startingPrice)
    }

    @Test
    fun heLosesTheLotWhenAClubGoesHigher() {
        val lot = CoachAuction.lots(players(), "Them", Random(5)).first()
        val rivals = listOf(CoachAuction.Rival("Rivals", 200))
        val r = CoachAuction.run(lot, rivals, bid = 10, budget = 300, random = Random(6))
        assertFalse(r.wonByCoach)
        assertEquals("Rivals", r.soldTo)
        assertTrue(r.line, r.line.contains("Rivals"))
    }

    @Test
    fun passingOnALotSaysWhoTookHim() {
        val lot = CoachAuction.lots(players(), "Them", Random(7)).first()
        val r = CoachAuction.run(lot, listOf(CoachAuction.Rival("Rivals", 60)), bid = 0, budget = 300, random = Random(8))
        assertFalse(r.wonByCoach)
        assertTrue(r.line, r.line.contains("stayed out of it") || r.line.contains("goes to"))
    }

    @Test
    fun aLotNobodyWantsGoesUnsold() {
        val lot = CoachAuction.lots(players(), "Them", Random(9)).first().copy(startingPrice = 999)
        val r = CoachAuction.run(lot, listOf(CoachAuction.Rival("Rivals", 10)), bid = 0, budget = 300, random = Random(10))
        assertNull(r.soldTo)
        assertTrue(r.line, r.line.contains("unsold"))
    }

    @Test
    fun theSameSeedRunsTheSameAuction() {
        val lot = CoachAuction.lots(players(), "Them", Random(11)).first()
        val rivals = CoachAuction.rivals(listOf("A", "B", "C"), Random(12))
        val a = CoachAuction.run(lot, rivals, bid = 100, budget = 300, random = Random(13))
        val b = CoachAuction.run(lot, rivals, bid = 100, budget = 300, random = Random(13))
        assertEquals(a.soldTo, b.soldTo)
        assertEquals(a.price, b.price)
    }

    @Test
    fun winningTheLotSpendsThePriceAndAddsTheMan() {
        val c = coach()
        val team = squad()
        val lot = CoachAuction.lots(players(), "Them", Random(14)).first()
        val r = CoachAuction.run(lot, listOf(CoachAuction.Rival("Rivals", 20)), bid = 300, budget = 300, random = Random(15))
        assertTrue(r.wonByCoach)
        val done = CoachAuction.sign(r, c, team)
        assertNotNull(done)
        assertEquals(c.budget - r.price, done!!.first.budget)
        assertTrue(done.second.players.any { it.id == lot.player.id })
    }

    @Test
    fun heCannotSignAManHeDidNotWin() {
        val lot = CoachAuction.lots(players(), "Them", Random(16)).first()
        val r = CoachAuction.run(lot, listOf(CoachAuction.Rival("Rivals", 200)), bid = 5, budget = 300, random = Random(17))
        assertNull(CoachAuction.sign(r, coach(), squad()))
    }
}
