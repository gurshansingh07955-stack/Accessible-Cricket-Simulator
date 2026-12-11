package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Patch 301: the bad-shot rule (patch 297) pinned at every level, so a later change to the
 * probabilities cannot quietly switch it off, move its ceilings, or let it leak back to Hard and
 * Hardest.
 *
 * The rule: when the computer batter plays a BAD or VERY BAD shot (his timing tier) against a GOOD,
 * IDEAL or PERFECT ball, the wicket chance for that ball is raised (never lowered) to a target of
 * ceiling x shotScale x ballScale. Ceiling is 0.70 for an attacking shot and 0.60 for a defensive
 * one. Shot scale is 1.0 for a very bad shot and 0.35 for a merely bad one. Ball scale is 1.0 for a
 * perfect ball, 0.65 for an ideal one and 0.40 for a good one. Anything else returns 0.0.
 */
class BadShotRuleTest {

    private val attack = NamedShot.STRAIGHT_DRIVE
    private val defence = NamedShot.FORWARD_DEFENSE

    private fun decision(shot: NamedShot, tier: BowlingQualityTier) = BattingDecision(
        footwork = FootworkType.FRONT_FOOT,
        shot = shot,
        intent = null,
        timingTier = tier,
        timingDeltaFraction = 0.0
    )

    private fun target(
        level: Difficulty,
        shot: NamedShot,
        shotTier: BowlingQualityTier,
        ballTier: BowlingQualityTier
    ) = MatchEngine.badShotWicketTarget(level, decision(shot, shotTier), ballTier)

    @Test
    fun easyAndMediumPayTheFullCeiling() {
        for (level in listOf(Difficulty.EASY, Difficulty.MEDIUM)) {
            assertEquals(
                "$level: a very bad attacking shot at a perfect ball",
                0.70, target(level, attack, BowlingQualityTier.VERY_BAD, BowlingQualityTier.PERFECT), TOLERANCE
            )
            assertEquals(
                "$level: a very bad defensive shot at a perfect ball",
                0.60, target(level, defence, BowlingQualityTier.VERY_BAD, BowlingQualityTier.PERFECT), TOLERANCE
            )
        }
    }

    @Test
    fun everyLevelPaysItNotOnlyTheEasyTwo() {
        // Patch 297 removed the EASY/MEDIUM gate. Before it, Hard and Hardest returned 0.0 here, so a
        // computer batter could survive a very bad shot against a perfect ball on the two hardest levels.
        for (level in listOf(Difficulty.EASY, Difficulty.MEDIUM, Difficulty.HARD, Difficulty.HARDEST)) {
            assertEquals(
                "$level: a very bad attacking shot at a perfect ball",
                0.70, target(level, attack, BowlingQualityTier.VERY_BAD, BowlingQualityTier.PERFECT), TOLERANCE
            )
        }
    }

    @Test
    fun aMerelyBadShotIsScaledDownNotIgnored() {
        assertEquals(
            0.70 * 0.35,
            target(Difficulty.EASY, attack, BowlingQualityTier.BAD, BowlingQualityTier.PERFECT), TOLERANCE
        )
        assertEquals(
            0.60 * 0.35,
            target(Difficulty.EASY, defence, BowlingQualityTier.BAD, BowlingQualityTier.PERFECT), TOLERANCE
        )
    }

    @Test
    fun aLesserBallScalesTheTargetDown() {
        assertEquals(
            0.70 * 0.65,
            target(Difficulty.EASY, attack, BowlingQualityTier.VERY_BAD, BowlingQualityTier.IDEAL), TOLERANCE
        )
        assertEquals(
            0.70 * 0.40,
            target(Difficulty.EASY, attack, BowlingQualityTier.VERY_BAD, BowlingQualityTier.GOOD), TOLERANCE
        )
        // A bad or very bad ball from the user changes nothing: there is no shot bad enough to pay for it.
        assertEquals(
            0.0, target(Difficulty.EASY, attack, BowlingQualityTier.VERY_BAD, BowlingQualityTier.BAD), TOLERANCE
        )
        assertEquals(
            0.0, target(Difficulty.EASY, attack, BowlingQualityTier.VERY_BAD, BowlingQualityTier.VERY_BAD), TOLERANCE
        )
    }

    @Test
    fun aWellTimedShotIsNeverLifted() {
        for (tier in listOf(BowlingQualityTier.GOOD, BowlingQualityTier.IDEAL, BowlingQualityTier.PERFECT)) {
            assertEquals(
                "$tier shot at a perfect ball",
                0.0, target(Difficulty.EASY, attack, tier, BowlingQualityTier.PERFECT), TOLERANCE
            )
        }
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
