package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 669: stamina coming back at a drinks break and at a Test session break, pinned to what he asked for.
 *
 * He asked for "some percentage" at a drinks break and 25 to 30 per cent between Test sessions. The two things that would go
 * wrong quietly are a break that pays out before it is due (which would make every match read fresher than it is) and a break
 * that pays a man who was not on the field when it came. Both are measured here on the number the player actually sees.
 */
class StaminaRecoveryTest {

    private val stadium = NetPractice.netStadium()

    private fun state(format: MatchFormat): MatchState {
        val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
        val a = teams[0]
        val b = teams[1]
        val weather = WeatherSnapshot(WeatherCondition.CLEAR, 27, 45, 8, 0, false)
        return MatchStateMachine.createNewMatch(format, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id, weather)
    }

    /** The innings with [n] more legal balls, all bowled by one man to one batsman, the score moving with them. */
    private fun withBalls(s: MatchState, n: Int, bowlerId: String, batsmanId: String): MatchState {
        var out = s
        repeat(n) {
            val total = out.score.overs * 6 + out.score.balls + 1
            out = out.copy(
                score = out.score.copy(overs = total / 6, balls = total % 6),
                ballByBall = out.ballByBall + BallOutcome(0, false, false, false, 0, batsmanId, bowlerId, "")
            )
        }
        return out
    }

    private fun t20(balls: Int): MatchState {
        val s = state(MatchFormat.T20)
        return withBalls(s, balls, s.currentBowler.id, s.striker.id)
    }

    /** The same innings in a format that has no drinks break at all (a T10 has none), for a comparison with no other change. */
    private fun t10(balls: Int): MatchState {
        val s = state(MatchFormat.T10)
        return withBalls(s, balls, s.currentBowler.id, s.striker.id)
    }

    @Test
    fun aBreakPaysNothingBeforeItIsDue() {
        // Twenty-four balls is short of the drinks break in a T20 (after ten overs), so the two formats must read the same.
        assertEquals(
            StaminaSystem.bowlerStamina(t20(24)),
            StaminaSystem.bowlerStamina(t10(24)),
            1e-9
        )
    }

    @Test
    fun aDrinksBreakGivesBackTwelvePoints() {
        // At ten overs a T20 has had its drinks break and a T10 has not: the difference is the recovery, on the scale he sees.
        val withBreak = StaminaSystem.percent(StaminaSystem.bowlerStamina(t20(60)))
        val without = StaminaSystem.percent(StaminaSystem.bowlerStamina(t10(60)))
        assertTrue(
            "a drinks break must give back about ${StaminaSystem.DRINKS_RECOVERY_POINTS} points, and it gave ${withBreak - without}",
            withBreak - without in 10..14
        )
    }

    /** A Test innings in which one man bowls the last [spell] balls and a team-mate bowled the 120 before them. */
    private fun testSpell(spell: Int): Pair<MatchState, Player> {
        val s = state(MatchFormat.TEST)
        val bowler = s.currentBowler
        val other = s.bowlingTeam.players.first { it.id != bowler.id && it.bowlingRating > 0 }
        val out = withBalls(withBalls(s, 120, other.id, s.striker.id), spell, bowler.id, s.striker.id)
        return out to bowler
    }

    @Test
    fun aTestSessionBreakGivesBackBetweenTwentyFiveAndThirtyPoints() {
        // A Test's first session is thirty overs: at 180 balls lunch has come, at 179 it has not. Both innings have had the
        // drinks break in the middle of the session, and the man measured was not on yet for that one, so the difference is the
        // session break alone, less the one extra ball he bowled.
        val (before, early) = testSpell(59)
        val (after, late) = testSpell(60)
        val gained = StaminaSystem.percent(StaminaSystem.bowlerStamina(after, late)) -
            StaminaSystem.percent(StaminaSystem.bowlerStamina(before, early))
        assertTrue("a session break must give back twenty-five to thirty points, and it gave $gained", gained in 24..30)
    }

    @Test
    fun aBreakPaysNothingToAManWhoWasNotOnTheFieldYet() {
        // The man with the ball has bowled every ball, so he was there for the break; a team-mate who has not bowled at all
        // must still read full, and a man whose first ball comes after the break must not be handed it.
        val s = t20(60)
        val resting = s.bowlingTeam.players.first { p -> s.ballByBall.none { it.bowlerId == p.id } }
        assertEquals(StaminaSystem.FULL, StaminaSystem.bowlerStamina(s, resting), 1e-9)
        // His first ball comes at the 61st ball of the innings, after the break: he must not be handed the recovery, so one
        // ball's work still shows. Handed it, he would read full.
        val late = withBalls(s, 1, resting.id, s.striker.id)
        val level = StaminaSystem.bowlerStamina(late, resting)
        assertTrue("a man whose first ball came after the break reads $level, and must not be topped up", level < 1.0 && level > 0.99)
    }

    @Test
    fun theBreakSaysWhatItGivesBack() {
        val s = t20(60)
        val started = DrinksBreak.startIfDue(s)
        val drinks = started.drinksBreak
        assertNotNull("ten overs is a drinks break in a T20", drinks)
        val lines = DrinksBreak.lines(drinks!!)
        assertTrue("the break screen must say what stamina came back", lines.any { it.contains("stamina", ignoreCase = true) })
        assertTrue("and how much", lines.any { it.contains("${StaminaSystem.DRINKS_RECOVERY_POINTS} per cent") })
        assertTrue("the spoken line carries it too", DrinksBreak.spokenLine(drinks).contains("stamina", ignoreCase = true))
    }

    @Test
    fun theSessionBreakPopUpSaysWhatItGivesBack() {
        val atBreak = TestMatch.beginBreak(testSpell(60).first)
        val lines = TestMatch.screenLines(atBreak)
        assertTrue("the session pop-up must say what stamina came back", lines.any { it.contains("stamina", ignoreCase = true) })
        assertTrue("and how much", lines.any { it.contains("${StaminaSystem.SESSION_RECOVERY_POINTS} per cent") })
    }

    @Test
    fun nothingEverReadsOutsideTheScale() {
        for (format in listOf(MatchFormat.T20, MatchFormat.ODI, MatchFormat.TEST)) {
            val s0 = state(format)
            var s = s0
            repeat(240) { n ->
                s = withBalls(s, 1, s0.currentBowler.id, s0.striker.id)
                val level = StaminaSystem.percent(StaminaSystem.bowlerStamina(s, s0.currentBowler))
                assertTrue("$format reads $level after ${n + 1} balls", level in 0..100)
            }
        }
    }
}
