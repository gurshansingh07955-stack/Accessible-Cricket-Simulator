package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Patch 689: the jobs that come to him.
 *
 * Held down here: a delighted board brings the level above (and nothing above the national side), a sacking brings one way back and nothing
 * else, a reputation of forty brings a sideways move, and taking or turning down a job always moves him to a new season without touching his
 * record or his eleven of the season before.
 */
class CoachOffersTest {

    private val coach = CoachProfile(
        id = "coach-off", firstName = "A", lastName = "B", age = 45,
        country = "India", state = "Punjab", club = CareerWorld.clubs("India", "Punjab").first(),
        level = CoachWorld.CLUB, reputation = 10, boardConfidence = 60, season = 1
    )

    private fun outcome(confidence: Int = 60, reputation: Int = 10, sacked: Boolean = false, promoted: Boolean = false) =
        CoachProgress.Outcome(confidence, reputation, sacked, promoted, "The board's verdict.")

    @Test
    fun aDelightedBoardBringsTheLevelAbove() {
        val offers = CoachOffers.offers(coach, outcome(promoted = true), Random(1))
        assertEquals(1, offers.size)
        assertEquals(CoachWorld.STATE, offers.first().level)
        assertTrue(offers.first().line.startsWith("A step up:"))
    }

    @Test
    fun thereIsNoStepAboveTheNationalSide() {
        val national = coach.copy(level = CoachWorld.INTERNATIONAL, reputation = 90)
        val offers = CoachOffers.offers(national, outcome(promoted = true), Random(1))
        assertEquals(CoachWorld.INTERNATIONAL, offers.first().level)
        assertTrue(offers.first().line.contains("new contract"))
        assertNull(CoachWorld.next(CoachWorld.INTERNATIONAL))
    }

    @Test
    fun aSackingBringsOneWayBackAndNothingElse() {
        val sacked = outcome(confidence = 10, reputation = 80, sacked = true)
        val offers = CoachOffers.offers(coach.copy(level = CoachWorld.STATE), sacked, Random(1))
        assertEquals(1, offers.size)
        assertEquals(CoachWorld.CLUB, offers.first().level)
        assertTrue(offers.first().line.startsWith("A way back:"))
    }

    @Test
    fun aReputationOfFortyBringsASidewaysMove() {
        val quiet = CoachProgress.Outcome(60, 45, false, false, "The board is satisfied.")
        val offers = CoachOffers.offers(coach, quiet, Random(2))
        assertEquals(1, offers.size)
        assertTrue(offers.first().line.startsWith("A sideways move:"))
        assertTrue(offers.first().club != coach.club)
        // Under forty, nobody comes.
        assertEquals(0, CoachOffers.offers(coach.copy(reputation = 20), CoachProgress.Outcome(60, 20, false, false, "Fine."), Random(2)).size)
    }

    @Test
    fun takingAJobMovesHimOnAndKeepsHisRecord() {
        val withHonours = coach.copy(honours = listOf("Won the T20 league"), xi = listOf("a", "b"), captainId = "a")
        val offer = CoachOffers.Offer(CoachWorld.STATE, "Punjab", "Punjab", "A step up.")
        val accepted = CoachOffers.accept(withHonours, offer)
        assertEquals(CoachWorld.STATE, accepted.level)
        assertEquals("Punjab", accepted.club)
        assertEquals(2, accepted.season)
        assertTrue(accepted.honours!!.contains("Won the T20 league"))
        assertTrue(accepted.honours!!.any { it.contains("Took the job") })
        // The old eleven was picked from the old squad, so it is cleared rather than carried across.
        assertNull(accepted.xi)
        assertNull(accepted.captainId)
        // Turning everything down keeps him where he is and still starts a new season.
        val stayed = CoachOffers.decline(withHonours)
        assertEquals(coach.club, stayed.club)
        assertEquals(2, stayed.season)
        assertTrue(stayed.honours!!.any { it.contains("Turned every offer down") })
    }
}
