package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Patch 301: the categoriser the AI voice duo reads, pinned.
 *
 * categorizeBallOutcome decides what the two voices say about a ball. The cases that matter for a
 * person listening: a six is a six, a dot ball is never announced as runs, a wicket is told by how
 * it fell (an edge caught behind is not the same ball as one caught in the deep), and a no ball is
 * a no ball.
 */
class CommentaryCategoryTest {

    private fun ball(
        runs: Int = 0,
        wicket: Boolean = false,
        wide: Boolean = false,
        noBall: Boolean = false,
        extraRuns: Int = 0,
        dismissal: DismissalType? = null,
        edge: Boolean? = null
    ) = BallOutcome(
        runs = runs,
        isWicket = wicket,
        isWide = wide,
        isNoBall = noBall,
        extraRuns = extraRuns,
        batsmanId = "striker",
        bowlerId = "bowler",
        commentary = "",
        dismissalType = dismissal,
        isEdge = edge
    )

    @Test
    fun aCleanSixIsTheSix() {
        assertEquals(CommentaryCategory.SIX_CLEAN, CommentaryLibrary.categorizeBallOutcome(ball(runs = 6)))
    }

    @Test
    fun aSkiedSixIsAnEdgedSix() {
        assertEquals(CommentaryCategory.SIX_EDGE, CommentaryLibrary.categorizeBallOutcome(ball(runs = 6, edge = true)))
    }

    @Test
    fun aCleanFourIsTheFour() {
        assertEquals(CommentaryCategory.FOUR_CLEAN, CommentaryLibrary.categorizeBallOutcome(ball(runs = 4)))
    }

    @Test
    fun anEdgedFourIsAnEdgedFour() {
        assertEquals(CommentaryCategory.FOUR_EDGE, CommentaryLibrary.categorizeBallOutcome(ball(runs = 4, edge = true)))
    }

    @Test
    fun aDotBallIsNeverAnnouncedAsRuns() {
        val dot = CommentaryLibrary.categorizeBallOutcome(ball())
        assertEquals(CommentaryCategory.DOT, dot)
        for (loud in listOf(
            CommentaryCategory.SIX_CLEAN,
            CommentaryCategory.SIX_EDGE,
            CommentaryCategory.FOUR_CLEAN,
            CommentaryCategory.FOUR_EDGE
        )) {
            assertNotEquals("a dot ball must not be announced as $loud", loud, dot)
        }
    }

    @Test
    fun aWicketIsCategorisedByHowItFell() {
        val cases = listOf(
            DismissalType.BOWLED to CommentaryCategory.WICKET_BOWLED,
            DismissalType.LBW to CommentaryCategory.WICKET_LBW,
            DismissalType.RUN_OUT to CommentaryCategory.WICKET_RUN_OUT,
            DismissalType.STUMPED to CommentaryCategory.WICKET_STUMPED,
            DismissalType.CAUGHT_AND_BOWLED to CommentaryCategory.WICKET_CAUGHT_AND_BOWLED
        )
        for ((how, expected) in cases) {
            assertEquals(
                "$how",
                expected,
                CommentaryLibrary.categorizeBallOutcome(ball(wicket = true, dismissal = how))
            )
        }
        // A catch is told differently depending on whether it came off the edge or out of the middle.
        assertEquals(
            CommentaryCategory.WICKET_CAUGHT_EDGE,
            CommentaryLibrary.categorizeBallOutcome(ball(wicket = true, dismissal = DismissalType.CAUGHT, edge = true))
        )
        assertEquals(
            CommentaryCategory.WICKET_CAUGHT_OUTFIELD,
            CommentaryLibrary.categorizeBallOutcome(ball(wicket = true, dismissal = DismissalType.CAUGHT, edge = false))
        )
    }

    @Test
    fun aWideIsAWide() {
        assertEquals(CommentaryCategory.WIDE, CommentaryLibrary.categorizeBallOutcome(ball(wide = true, extraRuns = 1)))
    }

    @Test
    fun aSixOffANoBallIsToldAsBoth() {
        // Patch 302. The no ball stays the headline, because the umpire's call is the news. What
        // changed is that the shot is not lost: categorizeBall carries both, and the duo plays the
        // six and then the no ball, which is what the text commentary has always printed for this
        // ball ("No ball! Starc oversteps. Six! ...").
        val call = CommentaryLibrary.categorizeBall(ball(runs = 6, noBall = true, extraRuns = 1))
        assertEquals(CommentaryCategory.NO_BALL, call.headline)
        assertEquals(CommentaryCategory.SIX_CLEAN, call.also)
        // The single-category answer is unchanged, so every caller that only wants the headline keeps
        // exactly what it had.
        assertEquals(
            CommentaryCategory.NO_BALL,
            CommentaryLibrary.categorizeBallOutcome(ball(runs = 6, noBall = true, extraRuns = 1))
        )
    }

    @Test
    fun aFourOffANoBallIsToldAsBoth() {
        val call = CommentaryLibrary.categorizeBall(ball(runs = 4, noBall = true, extraRuns = 1))
        assertEquals(CommentaryCategory.NO_BALL, call.headline)
        assertEquals(CommentaryCategory.FOUR_CLEAN, call.also)
    }

    @Test
    fun aNoBallNobodyScoredOffHasNoSecondThing() {
        val call = CommentaryLibrary.categorizeBall(ball(noBall = true, extraRuns = 1))
        assertEquals(CommentaryCategory.NO_BALL, call.headline)
        assertNull(call.also)
    }

    @Test
    fun aPlainBallHasNoSecondThing() {
        val call = CommentaryLibrary.categorizeBall(ball(runs = 6))
        assertEquals(CommentaryCategory.SIX_CLEAN, call.headline)
        assertNull(call.also)
    }
}
