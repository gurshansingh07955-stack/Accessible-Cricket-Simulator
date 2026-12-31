package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Patch 674: a coach's season, and the seam that lets it be built without touching career mode.
 *
 * What is held down here:
 *  - a season really is three competitions, each with every club playing every other once, on grounds of the coach's country, and
 *    the coach's own club is the side whose matches he is shown;
 *  - no club's squad has a player of the user's in it, because a coach is not in the side he picks;
 *  - the files a season is saved in are named per season and per competition, so two seasons can never overwrite each other;
 *  - and the career path is exactly what it was: the seam added to CareerGenerator (an optional user) still puts a career's player
 *    into his own club's squad and nowhere else, and a career's season still builds with the career's own ids.
 */
class CoachSeasonTest {

    private val coach = CoachProfile(
        id = "coach-abc",
        firstName = "Gurshan",
        lastName = "Singh",
        age = 38,
        country = "India",
        state = "Punjab",
        club = CareerWorld.clubs("India", "Punjab").first(),
        level = CoachWorld.CLUB,
        createdAt = 1L,
        season = 1
    )

    private fun clubs(seed: Long = 7L) = CoachSeason.clubs(coach, Random(seed))

    @Test
    fun aSeasonIsThreeCompetitionsWithTheCoachsOwnClub() {
        val clubs = clubs()
        assertTrue("Punjab has at least two clubs", clubs.size >= 2)
        val season = CoachSeason.newSeason(coach, clubs)
        assertNotNull(season)
        assertEquals(listOf("t20", "odi", "3day"), season!!.map { CoachSeason.keyOf(it) })
        assertEquals(listOf("coach_coach-abc_t20", "coach_coach-abc_odi", "coach_coach-abc_3day"), season.map { it.tournamentId })
        val myClub = CoachSeason.clubId(coach.id, CoachSeason.coachClubIndex(coach, clubs))
        season.forEach { state ->
            assertTrue(CoachSeason.isCoachSeason(state))
            assertEquals(myClub, state.userTeamId)
            assertEquals("Punjab has a competition named after the state", true, state.name.startsWith("Punjab "))
        }
    }

    @Test
    fun everyClubPlaysEveryOtherOnceInEachCompetition() {
        val clubs = clubs()
        val season = CoachSeason.newSeason(coach, clubs)!!
        val n = clubs.size
        season.forEach { state ->
            assertEquals(n, state.teams.size)
            assertEquals(n * (n - 1) / 2, state.fixtures.size)
            // Every fixture names two real clubs, in order, numbered from one, and has a ground.
            state.fixtures.forEachIndexed { i, f ->
                assertEquals(i + 1, f.number)
                assertTrue(state.teams.any { it.id == f.homeId })
                assertTrue(state.teams.any { it.id == f.awayId })
                assertTrue(f.stadiumId.isNotBlank())
                assertEquals(CplData.LEAGUE, f.stage)
            }
            // No pairing appears twice.
            val pairs = state.fixtures.map { setOf(it.homeId, it.awayId) }
            assertEquals(pairs.size, pairs.toSet().size)
        }
    }

    @Test
    fun aCoachIsNotInAnySquadHePicks() {
        val clubs = clubs()
        assertEquals(CareerWorld.clubs("India", "Punjab").size, clubs.size)
        clubs.forEach { club ->
            assertTrue("a club has a full squad", club.players.size >= 11)
            assertFalse("a coach is never a player in his own squads", club.players.any { it.isUser })
        }
    }

    @Test
    fun theSeasonFilesAreNamedPerSeasonAndCompetition() {
        assertEquals("coach_season_c1_s1_t20.json", CoachSeason.seasonFile("c1", 1, "t20"))
        assertEquals("coach_season_c1_s2_odi.json", CoachSeason.seasonFile("c1", 2, "odi"))
        // A season below one is read as the first, never as season zero.
        assertEquals("coach_season_c1_s1_3day.json", CoachSeason.seasonFile("c1", 0, "3day"))
    }

    @Test
    fun theRulesOfACompetitionAreFoundByItsKey() {
        val season = CoachSeason.newSeason(coach, clubs())!!
        val t20 = season.first { CoachSeason.keyOf(it) == "t20" }
        val odi = season.first { CoachSeason.keyOf(it) == "odi" }
        assertEquals(20, CoachSeason.rulesFor(t20.tournamentId)?.overs)
        assertEquals(50, CoachSeason.rulesFor(odi.tournamentId)?.overs)
        assertNotNull(CoachSeason.rulesFor(season.first { CoachSeason.keyOf(it) == "3day" }.tournamentId))
    }

    @Test
    fun theRecordCountsOnlyTheMatchesHisClubHasPlayed() {
        val clubs = clubs()
        val season = CoachSeason.newSeason(coach, clubs)!!
        val t20 = season.first { CoachSeason.keyOf(it) == "t20" }
        // Nothing played yet: every competition is on nothing, and the table still names every club.
        assertEquals(CoachSeason.Record(0, 0, 0, 0), CoachSeason.recordOf(t20))
        assertEquals(0, CoachSeason.recordOfSeason(season).played)
        assertEquals(clubs.size, CoachSeason.tableLines(t20).size)
        assertTrue(CoachSeason.tableLines(t20).first().contains("0 played"))

        // Two of his matches, one won and one lost, and one match between two other clubs that is not his record.
        val mine = t20.userTeamId
        val hisFixtures = t20.fixtures.filter { it.homeId == mine || it.awayId == mine }
        val others = t20.fixtures.filter { it.homeId != mine && it.awayId != mine }
        val played = t20.copy(
            fixtures = t20.fixtures.map { f ->
                when (f) {
                    hisFixtures[0] -> f.copy(result = resultFor(f, mine))
                    hisFixtures[1] -> f.copy(result = resultFor(f, f.homeId!!.takeIf { it != mine } ?: f.awayId!!))
                    others[0] -> f.copy(result = resultFor(f, f.homeId!!))
                    else -> f
                }
            }
        )
        assertEquals(CoachSeason.Record(2, 1, 1, 0), CoachSeason.recordOf(played))
        assertEquals("2 played, 1 won, 1 lost, none drawn.", CoachSeason.recordOf(played).line())
        // The table now counts every played fixture: his club has played the two of his, and the clubs in the other one have played one.
        assertTrue(CoachSeason.tableLines(played).any { it.contains("2 played") })
    }

    private fun resultFor(f: TournamentFixture, winnerId: String) = FixtureResult(
        winnerId = winnerId,
        summary = "Test result.",
        firstBattingId = f.homeId ?: winnerId,
        firstRuns = 150, firstWickets = 6, firstBalls = 120,
        secondRuns = 140, secondWickets = 8, secondBalls = 120
    )

    @Test
    fun theOtherClubsPlayWhileHeTakesHisOwnMatch() {
        val season = CoachSeason.newSeason(coach, clubs())!!
        val t20 = season.first { CoachSeason.keyOf(it) == "t20" }
        val advanced = CoachSeason.advance(t20, kotlin.random.Random(5))
        // His own fixtures are his to play: nothing is simulated for him.
        advanced.fixtures
            .filter { it.homeId == t20.userTeamId || it.awayId == t20.userTeamId }
            .forEach { assertNull(it.result) }
        // Every other fixture has been played, with a result and a scorecard.
        val others = advanced.fixtures.filter { it.homeId != t20.userTeamId && it.awayId != t20.userTeamId }
        assertTrue("Punjab has clubs other than his", others.isNotEmpty())
        others.forEach {
            assertNotNull(it.result)
            assertNotNull(it.scorecard)
        }
        // And the table has moved for the other clubs while his own row stays on nothing.
        val lines = CoachSeason.tableLines(advanced)
        assertTrue(lines.size >= 2)
        assertTrue(lines.count { it.contains("0 played") } == 1)
        assertEquals(0, CoachSeason.recordOf(advanced).played)
    }

    @Test
    fun aCareerStillHasItsPlayerInItsOwnClub() {
        val random = Random(11L)
        val me = CareerPlayer(
            name = "Test Player", role = "Batsman", battingHand = "Right-handed", bowlingHand = "", bowlingStyle = "",
            batting = 55, bowling = 10, fielding = 45, isUser = true
        )
        val careerClubs = CareerGenerator.generateClubs("India", "Punjab", CareerWorld.clubs("India", "Punjab")[1], me, random)
        val career = CareerProfile(
            id = "career-1",
            firstName = "Test",
            lastName = "Player",
            age = 19,
            gender = "Male",
            jersey = 7,
            country = "India",
            state = "Punjab",
            domesticTeams = listOf("Punjab"),
            club = CareerWorld.clubs("India", "Punjab")[1],
            createdAt = 1L,
            role = "Batsman",
            battingHand = "Right-handed",
            difficulty = "Medium",
            batting = 55,
            bowling = 10,
            fielding = 45,
            clubTeams = careerClubs,
            startYear = CareerSeason.FIRST_SEASON_YEAR
        )
        // The seam: passing a player still puts him in his club, and only there.
        assertEquals(1, careerClubs.sumOf { c -> c.players.count { it.isUser } })
        assertEquals("Test Player", career.myClub?.players?.first { it.isUser }?.name)
        // And a career's own season is still built with the career's ids and the career's club as his side.
        val season = CareerSeason.newSeason(career)
        assertNotNull(season)
        assertEquals(3, season!!.size)
        season.forEach { state ->
            assertTrue(state.tournamentId.startsWith("career_career-1_"))
            assertEquals(CareerSeason.userClubId(career), state.userTeamId)
            assertTrue("the career player is in one of the season's teams", state.teams.any { t -> t.players.any { p -> p.name == "Test Player" } })
        }
    }
}
