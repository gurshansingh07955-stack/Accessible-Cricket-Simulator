package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 713: the market - real players, a fee read off the man, a budget that cannot be overspent, and a trial that tells the truth. */
class CoachMarketTest {

    private fun coach(budget: Int = CoachMarket.START_BUDGET) = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1, budget = budget
    )

    private fun squad(): Team {
        val c = coach()
        val states = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!
        return states.first().teams.first { it.id == states.first().userTeamId }
    }

    @Test
    fun theScoutBringsBackRealPlayersFromOtherClubs() {
        val c = coach()
        val clubs = CoachSeason.clubs(c, Random(7))
        val found = CoachMarket.scout(c, squad(), clubs, count = 5, random = Random(2))
        assertTrue(found.isNotEmpty())
        found.forEach { p ->
            assertTrue(p.club != c.club)
            assertTrue(p.fee > 0)
            assertTrue(p.line().contains(p.player.name))
        }
        assertEquals(found.size, found.map { it.player.id }.toSet().size)
    }

    @Test
    fun theFeeIsReadOffTheCricketer() {
        val good = Player(id = "a", teamId = "t", name = "A", role = PlayerRole.BATSMAN, battingRating = 90, bowlingRating = 20, fieldingRating = 70, bowlingStyle = BowlingStyle.PACE)
        val squad = Player(id = "b", teamId = "t", name = "B", role = PlayerRole.BOWLER, battingRating = 20, bowlingRating = 40, fieldingRating = 40, bowlingStyle = BowlingStyle.PACE)
        assertTrue(CoachMarket.feeOf(good) > CoachMarket.feeOf(squad))
    }

    @Test
    fun aManHeCannotAffordSaysWhyRatherThanBeingSigned() {
        val c = coach(budget = 5)
        val clubs = CoachSeason.clubs(c, Random(7))
        val man = CoachMarket.scout(c, squad(), clubs, count = 3, random = Random(1)).first()
        assertNotNull(CoachMarket.problem(c, man))
        assertTrue(CoachMarket.problem(c, man)!!.contains("you cannot sign him"))
        assertNull(CoachMarket.sign(c, squad(), man))
    }

    @Test
    fun signingSpendsTheFeeAndAddsTheMan() {
        val c = coach()
        val team = squad()
        val man = CoachMarket.scout(c, team, CoachSeason.clubs(c, Random(7)), count = 3, random = Random(3)).first()
        val done = CoachMarket.sign(c, team, man)
        assertNotNull(done)
        assertEquals(c.budget - man.fee, done!!.first.budget)
        assertEquals(team.players.size + 1, done.second.players.size)
        assertTrue(done.second.players.any { it.id == man.player.id })
        assertTrue(done.first.news!!.last().contains(man.player.name))
    }

    @Test
    fun lettingAManGoBringsSomeOfItBackAndNeverLeavesHimShort() {
        val c = coach()
        val team = squad()
        val man = team.players.first()
        val done = CoachMarket.drop(c, team, man.id)
        assertNotNull(done)
        assertEquals(team.players.size - 1, done!!.second.players.size)
        assertTrue(done.first.budget > c.budget)
        val short = team.copy(players = team.players.take(CoachMarket.MIN_SQUAD))
        assertNotNull(CoachMarket.dropProblem(short, short.players.first().id))
        assertNull(CoachMarket.drop(c, short, short.players.first().id))
    }

    @Test
    fun aTrialCostsALittleAndSaysTheTruthAboutTheMan() {
        val c = coach()
        val team = squad()
        val man = CoachMarket.scout(c, team, CoachSeason.clubs(c, Random(7)), count = 3, random = Random(5)).first()
        val done = CoachMarket.trial(c, man)
        assertNotNull(done)
        assertEquals(c.budget - CoachMarket.TRIAL_COST, done!!.first.budget)
        assertTrue(done.second.contains(man.player.name))
        assertTrue(done.second.contains("strong part"))
        assertTrue(done.second.contains("weakest part"))
    }

    @Test
    fun aTrialHeCannotAffordIsNotOffered() {
        val c = coach(budget = 1)
        val team = squad()
        val man = CoachMarket.scout(coach(), team, CoachSeason.clubs(coach(), Random(7)), count = 3, random = Random(6)).first()
        assertNull(CoachMarket.trial(c, man))
    }
}
