package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Patch 668: fielding practice, pinned to the four things that would go wrong quietly.
 *
 * A drill that deals the wrong chance (a stumping in a catches session) teaches the wrong swipe. A mixed drill that repeats
 * itself is not practice. A window that does not match the match's own makes practice easier or harder than the game, which is
 * the one thing practice must not do. And a chance with no swipe to aim at (no buzzes, no gap) cannot be timed at all.
 */
class FieldingPracticeTest {

    private val fielder = FieldingPractice.fielders().first()
    private val keeper = FieldingPractice.keeperFor(fielder)

    @Test
    fun aSingleChanceDrillAlwaysDealsThatChance() {
        for (i in 1..40) {
            val random = Random(i)
            assertEquals(FieldingKind.CATCH, FieldingPractice.chance(FieldingDrill.CATCHES, fielder, keeper, null, random).kind)
            assertEquals(FieldingKind.RUN_OUT, FieldingPractice.chance(FieldingDrill.RUN_OUTS, fielder, keeper, null, random).kind)
            assertEquals(FieldingKind.STUMPING, FieldingPractice.chance(FieldingDrill.STUMPINGS, fielder, keeper, null, random).kind)
        }
    }

    @Test
    fun aMixedDrillDealsAllThreeAndNeverTheSameTwiceRunning() {
        val seen = HashSet<FieldingKind>()
        var previous: FieldingKind? = null
        for (i in 1..300) {
            val next = FieldingPractice.chance(FieldingDrill.MIXED, fielder, keeper, previous, Random(i))
            seen.add(next.kind)
            if (previous != null) assertNotEquals("a mixed drill repeated a chance straight away", previous, next.kind)
            previous = next.kind
        }
        assertEquals("a mixed drill must deal all three chances", 3, seen.size)
    }

    @Test
    fun theWindowIsTheMatchWindow() {
        // ManualCatch's own window: 0.30 + 0.004 x rating, kept inside 0.35 to 0.72.
        for (player in FieldingPractice.fielders()) {
            val expected = (0.30 + 0.004 * player.fieldingRating).coerceIn(0.35, 0.72)
            assertEquals(expected, FieldingPractice.windowOf(player), 0.0001)
        }
        val better = FieldingPractice.windowOf(fielder)
        val worse = FieldingPractice.windowOf(fielder.copy(fieldingRating = 40))
        assertTrue("a better fielder must forgive more", better >= worse)
    }

    @Test
    fun everyChanceCanBeTimed() {
        for (i in 1..60) {
            val c = FieldingPractice.chance(FieldingDrill.MIXED, fielder, keeper, null, Random(i))
            assertTrue("a chance needs buzzes to swipe on", c.pulses >= 3)
            assertTrue("the gap between buzzes must be positive", c.intervalMs > 0.0)
            assertTrue("the window must be usable", c.window > 0.0)
            assertTrue("a chance needs the man who fields it", c.fielderName.isNotEmpty())
        }
    }

    @Test
    fun theCoachSaysTheSwipeAndTheHabit() {
        val catch = FieldingPractice.chance(FieldingDrill.CATCHES, fielder, keeper, null, Random(3))
        val taken = FieldingPractice.feedback(catch, taken = true, reason = "Caught.")
        assertTrue("a taken chance is called taken", taken.first().contains("Taken", ignoreCase = true))
        assertTrue("the coach says which swipe it wanted", taken.last().contains(catch.direction.swipe, ignoreCase = true))

        var tally = FieldingPractice.Tally()
        repeat(3) { tally = FieldingPractice.record(tally, catch, taken = false, reason = "Too early.") }
        assertEquals(3, tally.chances)
        assertEquals(3, tally.catches)
        assertEquals(0, tally.catchesTaken)
        assertEquals(3, tally.early)
        val summary = FieldingPractice.summaryLines(tally, fielder.name).joinToString(" ")
        assertTrue("the summary names the early habit", summary.contains("early", ignoreCase = true))
    }

    @Test
    fun aSkippedChanceIsCountedOnlyAsSkipped() {
        val tally = FieldingPractice.skip(FieldingPractice.Tally())
        assertEquals(0, tally.chances)
        assertEquals(1, tally.skipped)
        assertTrue(FieldingPractice.tallyLine(tally) == "No chances yet.")
    }
}
