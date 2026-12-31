package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 680: the coach's aggression - the four levels, the composition, the per-player precedence, and the two places it reaches the engine.
 *
 * The rule this holds down is the one that protects every other kind of match: with no level set, at Normal, or in a match that is not a
 * coach's, the number the engine gets is exactly the number it computed for itself. The coach's call only ever changes his own side.
 */
class CoachTacticsTest {

    private val teams = CricketData.getAllTeams().filter { it.players.size >= 11 }
    private val home = CricketData.autoSelectPlayingXI(teams[0])
    private val away = CricketData.autoSelectPlayingXI(teams[1])

    /** A real match, with the home side batting: createNewMatch puts the toss winner in to bat. */
    private fun match(coachMode: Boolean, aggression: String? = null, batting: Map<String, String>? = null, bowling: Map<String, String>? = null, field: Map<String, String>? = null): MatchState {
        val stadium = StadiumData.getAllStadiums().first()
        val a = CricketData.buildMatchSquad(teams[0], home.players.map { it.id }, home.captainId, home.viceCaptainId, home.wicketkeeperId)
        val b = CricketData.buildMatchSquad(teams[1], away.players.map { it.id }, away.captainId, away.viceCaptainId, away.wicketkeeperId)
        return MatchStateMachine.createNewMatch(
            MatchFormat.T20, stadium.pitchType, a, b, a.id, TossDecision.BAT, stadium.id,
            WeatherSystem.generateWeatherForStadium(stadium)
        ).copy(
            coachMode = coachMode, coachAggression = aggression,
            coachBattingAggression = batting, coachBowlingAggression = bowling, coachFieldAggression = field
        )
    }

    @Test
    fun theFourLevelsHaveFourDifferentFirstLettersAndThePlannedBiases() {
        assertEquals(listOf("Defensive", "Normal", "Positive", "All out"), CoachTactics.LEVELS.map { it.label })
        assertEquals(4, CoachTactics.LEVELS.map { it.label.first() }.toSet().size)
        assertEquals(-0.8, CoachTactics.biasOf(CoachTactics.DEFENSIVE)!!, 0.0001)
        assertEquals(0.0, CoachTactics.biasOf(CoachTactics.NORMAL)!!, 0.0001)
        assertEquals(0.5, CoachTactics.biasOf(CoachTactics.POSITIVE)!!, 0.0001)
        assertEquals(1.0, CoachTactics.biasOf(CoachTactics.ALL_OUT)!!, 0.0001)
        assertNull(CoachTactics.biasOf(null))
        assertNull(CoachTactics.biasOf("Something else"))
    }

    @Test
    fun withNoLevelOrAtNormalTheEngineKeepsItsOwnNumber() {
        assertEquals(0.42, CoachTactics.compose(null, 0.42), 0.0001)
        assertEquals(0.42, CoachTactics.compose(CoachTactics.NORMAL, 0.42), 0.0001)
        // ...and a level is 0.75 of his call and 0.25 of the engine's.
        assertEquals(0.75 * 1.0 + 0.25 * 0.0, CoachTactics.compose(CoachTactics.ALL_OUT, 0.0), 0.0001)
        assertEquals(0.75 * -0.8 + 0.25 * 0.4, CoachTactics.compose(CoachTactics.DEFENSIVE, 0.4), 0.0001)
        // Never outside the engine's own range.
        assertEquals(1.0, CoachTactics.compose(CoachTactics.ALL_OUT, 1.0), 0.0001)
        assertEquals(0.75 * -0.8 + 0.25 * -1.0, CoachTactics.compose(CoachTactics.DEFENSIVE, -1.0), 0.0001)
    }

    @Test
    fun theCoachOnlyChangesHisOwnSide() {
        val coach = match(coachMode = true, aggression = CoachTactics.ALL_OUT)
        // His side is the user's side, and it is batting here.
        assertEquals(coach.userTeam.id, coach.battingTeam.id)
        assertTrue(CoachTactics.battingBiasFor(coach, 0.0) > 0.7)
        // The opponent's batting is untouched: it is not the user's side.
        val opponentBatting = coach.copy(battingTeam = coach.bowlingTeam, bowlingTeam = coach.battingTeam)
        assertEquals(0.0, CoachTactics.battingBiasFor(opponentBatting, 0.0), 0.0001)
        // And nothing at all happens in a match that is not a coach's.
        val ordinary = match(coachMode = false, aggression = CoachTactics.ALL_OUT)
        assertEquals(0.0, CoachTactics.battingBiasFor(ordinary, 0.0), 0.0001)
    }

    @Test
    fun aPlayersOwnLevelBeatsTheTeams() {
        val state = match(coachMode = true, aggression = CoachTactics.DEFENSIVE)
        val striker = state.currentBatsmen.first
        val bowler = state.currentBowler
        assertEquals(CoachTactics.DEFENSIVE, CoachTactics.battingLevel(state))
        assertEquals(CoachTactics.DEFENSIVE, CoachTactics.bowlingLevel(state))
        val withOverrides = state.copy(
            coachBattingAggression = mapOf(striker.id to CoachTactics.ALL_OUT),
            coachBowlingAggression = mapOf(bowler.id to CoachTactics.POSITIVE)
        )
        assertEquals(CoachTactics.ALL_OUT, CoachTactics.battingLevel(withOverrides))
        assertEquals(CoachTactics.POSITIVE, CoachTactics.bowlingLevel(withOverrides))
    }

    @Test
    fun aFieldersOwnLevelMovesHisReachAndTheRiskThatComesWithIt() {
        val state = match(coachMode = true, aggression = CoachTactics.POSITIVE)
        val fielder = state.bowlingTeam.players.first()
        assertEquals(4, CoachTactics.reachBonus(CoachTactics.POSITIVE))
        assertEquals(8, CoachTactics.reachBonus(CoachTactics.ALL_OUT))
        assertEquals(-4, CoachTactics.reachBonus(CoachTactics.DEFENSIVE))
        assertEquals(0, CoachTactics.reachBonus(null))
        // The coach's side is bowling here (his side is the user's, and it is batting, so this is the opponent's field: untouched).
        assertEquals(60, CoachTactics.fieldingRatingFor(state, fielder.id, 60))
        val hisField = state.copy(battingTeam = state.bowlingTeam, bowlingTeam = state.battingTeam)
        assertEquals(64, CoachTactics.fieldingRatingFor(hisField, fielder.id, 60))
        val allOut = hisField.copy(coachFieldAggression = mapOf(fielder.id to CoachTactics.ALL_OUT))
        assertEquals(68, CoachTactics.fieldingRatingFor(allOut, fielder.id, 60))
        // A rating never runs past the game's own ceiling.
        assertEquals(99, CoachTactics.fieldingRatingFor(allOut, fielder.id, 95))
        // The risk: nothing at Normal or Defensive, three per cent at Positive, six at All out.
        assertEquals(0.0, CoachTactics.groundRisk(CoachTactics.DEFENSIVE), 0.0001)
        assertEquals(0.0, CoachTactics.groundRisk(CoachTactics.NORMAL), 0.0001)
        assertEquals(0.03, CoachTactics.groundRisk(CoachTactics.POSITIVE), 0.0001)
        assertEquals(0.06, CoachTactics.groundRisk(CoachTactics.ALL_OUT), 0.0001)
    }

    @Test
    fun theLineSaysWhatIsInForceAndWhoHasHisOwn() {
        val state = match(coachMode = true)
        assertTrue(CoachTactics.describe(state).startsWith("You have not set an aggression"))
        val withTeam = state.copy(coachAggression = CoachTactics.POSITIVE)
        assertTrue(CoachTactics.describe(withTeam).contains("Your side is on positive."))
        val striker = state.currentBatsmen.first
        val withPlayer = withTeam.copy(coachBattingAggression = mapOf(striker.id to CoachTactics.ALL_OUT))
        assertTrue(CoachTactics.describe(withPlayer).contains("is on all out."))
    }
}
