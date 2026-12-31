package com.cricketsim.logic

import com.cricketsim.persistence.CoachRepair
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Patch 671: the coach's profile and its repair.
 *
 * The first patch of Coach mode has no screens that can be played with by ear, so what is held down here is what the later patches
 * will build on: the levels a coach moves through (and that their first letters are all different, which is how a TalkBack user
 * jumps a list), the lines the coach's own page speaks, and the one rule that protects a saved coach - a coach saved by an older
 * version is filled in rather than refused, and the shape number is never read as something it is not.
 */
class CoachTest {

    private val coach = CoachProfile(
        id = "coach-1",
        firstName = "Gurshan",
        lastName = "Singh",
        age = 34,
        country = "India",
        state = "Punjab",
        club = "Ludhiana District Cricket Club",
        level = CoachWorld.CLUB,
        createdAt = 1000L,
        season = 1
    )

    @Test
    fun aCoachStartsAtClubLevel() {
        val made = CoachProfile(
            id = "coach-2", firstName = "A", lastName = "B", age = 30,
            country = "India", state = "Punjab", club = "Mohali District Cricket Club"
        )
        assertEquals(CoachWorld.CLUB, made.level)
        assertTrue(made.isClub)
        assertTrue(!made.isState && !made.isInternational)
        // Season 0 (a coach saved before the season existed) is read as the first season, never as season zero.
        assertEquals(1, made.seasonNumber)
    }

    @Test
    fun theLevelsGoUpOneAtATimeAndStopAtTheTop() {
        assertEquals(listOf("Club", "State", "International"), CoachWorld.LEVELS.map { it.label })
        // Four distinct first letters is the rule the aggression levels follow too; here C, S and I must not collide.
        assertEquals(3, CoachWorld.LEVELS.map { it.label.first() }.toSet().size)
        assertEquals(CoachWorld.STATE, CoachWorld.next(CoachWorld.CLUB))
        assertEquals(CoachWorld.INTERNATIONAL, CoachWorld.next(CoachWorld.STATE))
        assertNull(CoachWorld.next(CoachWorld.INTERNATIONAL))
        assertNull(CoachWorld.next("Not a level"))
    }

    @Test
    fun theCoachSaysWhoHeIsAndWhereHeWorks() {
        assertEquals("Gurshan Singh", coach.fullName)
        assertEquals("Gurshan Singh, age 34. Coach of Ludhiana District Cricket Club, Punjab, India.", coach.describe())
        assertEquals("You coach Ludhiana District Cricket Club at club level. Season 1.", coach.levelLine())
        // A state coach is named by his state's first domestic team where the game has one.
        val state = coach.copy(level = CoachWorld.STATE)
        assertTrue(state.levelLine().contains("Punjab"))
        assertTrue(state.levelLine().contains("Season 1"))
        val national = coach.copy(level = CoachWorld.INTERNATIONAL)
        assertEquals("You coach the India national side. Season 1.", national.levelLine())
    }

    @Test
    fun aNewCoachIsUnknownAndTheBoardIsNeutral() {
        assertEquals(0, coach.reputation)
        assertEquals(50, coach.boardConfidence)
        assertTrue(coach.standingLine().contains("Nobody outside your own club knows you yet."))
        assertTrue(coach.standingLine().contains("The board is watching the season."))
        // No objectives have been set yet, and asking for them is never null.
        assertEquals(emptyList<String>(), coach.objectiveLines())
        assertEquals(listOf("Win the league"), coach.copy(objectives = listOf("Win the league", " ")).objectiveLines())
    }

    @Test
    fun theShapeNumberIsReadAndNeverInvented() {
        assertEquals(0, CoachRepair.version(JsonParser.parseString("{}").asJsonObject))
        assertEquals(7, CoachRepair.version(JsonParser.parseString("{\"schemaVersion\":7}").asJsonObject))
        assertEquals(0, CoachRepair.version(JsonParser.parseString("{\"schemaVersion\":\"not a number\"}").asJsonObject))
    }

    @Test
    fun anOlderSavedCoachIsFilledInRatherThanRefused() {
        // A coach saved before the objectives, honours and news existed: the lists are added empty, and what was there is untouched.
        val json = JsonParser.parseString(
            "{\"id\":\"c1\",\"firstName\":\"A\",\"lastName\":\"B\",\"age\":40,\"country\":\"India\",\"state\":\"Punjab\"," +
                "\"club\":\"Mohali District Cricket Club\",\"level\":\"Club\",\"createdAt\":5}"
        ).asJsonObject
        CoachRepair.repair(json, CoachProfile::class.java)
        assertTrue(json.get("objectives").isJsonArray)
        assertTrue(json.get("honours").isJsonArray)
        assertTrue(json.get("news").isJsonArray)
        assertEquals("A", json.get("firstName").asString)
        // And the repaired JSON reads back as a coach, with the level it was saved at.
        val read = Gson().fromJson(json, CoachProfile::class.java)
        assertEquals("Mohali District Cricket Club", read.club)
        assertEquals(CoachWorld.CLUB, read.level)
        assertEquals(emptyList<String>(), read.objectiveLines())
    }
}
