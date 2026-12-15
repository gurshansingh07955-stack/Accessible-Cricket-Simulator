package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 456: the commentary an online match was not playing, pinned.
 *
 * Online the server plays the match, so MatchAudioDirector cannot run and these moments were never said: a maiden over, the powerplay ending, the death overs starting,
 * the chase's rate passing ten, a finish coming down to the last few balls, a new batter, and the free hit. The clips for all of them were already in the pack, so a
 * person playing online heard an ordinary match's sound with these holes in it.
 *
 * Each case below is a situation the view the server sends can describe, and the answer is the family an ordinary match plays in the same situation.
 */
class OnlineMomentsTest {

    private fun score(overs: Int, balls: Int = 0, runs: Int) = OnlineScore(overs = overs, balls = balls, runs = runs)

    @Test
    fun aMaidenIsItsOwnMomentAndNotMerelyATightOver() {
        val moments = OnlineMoments()
        assertEquals(CommentaryCategory.MAIDEN_OVER, moments.overSummary(0))
    }

    @Test
    fun anOrdinaryOverSaysNothingAboutItsCost() {
        val moments = OnlineMoments()
        assertEquals(CommentaryCategory.TIGHT_OVER, moments.overSummary(4))
        assertNull(moments.overSummary(5))
        assertNull(moments.overSummary(12))
        assertEquals(CommentaryCategory.EXPENSIVE_OVER, moments.overSummary(13))
    }

    @Test
    fun thePowerplayEndsWhenTheOverThatEndsItEnds() {
        val moments = OnlineMoments()
        assertEquals(
            CommentaryCategory.POWERPLAY_END,
            moments.overMoment("T20", 1, null, 20, score(5, 0, 40), score(6, 0, 48))
        )
        assertEquals(
            CommentaryCategory.POWERPLAY_END,
            moments.overMoment("ODI", 1, null, 50, score(9, 0, 50), score(10, 0, 55))
        )
        assertEquals(
            CommentaryCategory.POWERPLAY_END,
            moments.overMoment("T10", 1, null, 10, score(5, 0, 60), score(6, 0, 70))
        )
    }

    @Test
    fun aTestHasNoPowerplayAndNoDeathOversToAnnounce() {
        val moments = OnlineMoments()
        assertNull(moments.overMoment("TEST", 1, null, 90, score(5, 0, 10), score(6, 0, 12)))
        assertNull(moments.overMoment("TEST", 1, null, 90, score(15, 0, 40), score(16, 0, 45)))
    }

    @Test
    fun theDeathOversAreAnnouncedWhenTheyStart() {
        val moments = OnlineMoments()
        assertEquals(
            CommentaryCategory.DEATH_OVERS,
            moments.overMoment("T20", 1, null, 20, score(15, 0, 120), score(16, 0, 128))
        )
        assertEquals(
            CommentaryCategory.DEATH_OVERS,
            moments.overMoment("ODI", 1, null, 50, score(39, 0, 210), score(40, 0, 216))
        )
    }

    @Test
    fun theChaseIsSaidToBeSlippingWhenTheRateCrossesTen() {
        val moments = OnlineMoments()
        // 90 needed off 60 balls is nine an over; a maiden leaves 90 off 54, which is ten, so this is the over it gets away.
        assertEquals(
            CommentaryCategory.CHASE_PRESSURE,
            moments.overMoment("T20", 2, 150, 20, score(10, 0, 60), score(11, 0, 60))
        )
        // The next over keeps the rate over ten, and is not said again: only the crossing is news.
        assertNull(moments.overMoment("T20", 2, 150, 20, score(11, 0, 60), score(12, 0, 70)))
    }

    @Test
    fun aCloseFinishIsSaidOnceAndOnlyNearTheEnd() {
        val moments = OnlineMoments()
        assertNull(moments.overMoment("T20", 2, 150, 20, score(17, 0, 120), score(18, 0, 130)))
        assertEquals(
            CommentaryCategory.CLOSE_FINISH,
            moments.overMoment("T20", 2, 150, 20, score(18, 0, 130), score(19, 0, 143))
        )
        // Six balls left, seven needed, and it has been said: it is not said again on the next over.
        assertNull(moments.overMoment("T20", 2, 150, 20, score(19, 0, 143), score(20, 0, 149)))
    }

    @Test
    fun theFlagsStartAgainWithTheSecondInnings() {
        val moments = OnlineMoments()
        assertEquals(
            CommentaryCategory.CLOSE_FINISH,
            moments.overMoment("T20", 2, 150, 20, score(18, 0, 130), score(19, 0, 143))
        )
        moments.reset()
        assertEquals(
            CommentaryCategory.CLOSE_FINISH,
            moments.overMoment("T20", 2, 150, 20, score(18, 0, 130), score(19, 0, 143))
        )
    }

    @Test
    fun theNewBatterIsTheManWhoHasNotFacedALegalBall() {
        val moments = OnlineMoments()
        assertTrue(moments.newBatter(seen = false, isWide = false, isNoBall = false))
        assertFalse(moments.newBatter(seen = true, isWide = false, isNoBall = false))
        // A wide or a no ball is not a ball faced, so he is still new when the next legal ball comes.
        assertFalse(moments.newBatter(seen = false, isWide = true, isNoBall = false))
        assertFalse(moments.newBatter(seen = false, isWide = false, isNoBall = true))
    }

    @Test
    fun theFreeHitIsTheBallAfterANoBall() {
        val moments = OnlineMoments()
        assertFalse(moments.freeHitOnThisBall(isNoBall = true, freeHitsApply = true))
        assertTrue(moments.freeHitOnThisBall(isNoBall = false, freeHitsApply = true))
        assertFalse(moments.freeHitOnThisBall(isNoBall = false, freeHitsApply = true))
    }

    @Test
    fun thereIsNoFreeHitInATest() {
        val moments = OnlineMoments()
        assertFalse(moments.freeHitOnThisBall(isNoBall = true, freeHitsApply = false))
        assertFalse(moments.freeHitOnThisBall(isNoBall = false, freeHitsApply = false))
    }
}
