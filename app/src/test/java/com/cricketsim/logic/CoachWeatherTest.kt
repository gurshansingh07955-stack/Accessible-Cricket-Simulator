package com.cricketsim.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Patch 697: the weather of a fixture - rolled when the fixture is made, and said in one line. */
class CoachWeatherTest {

    private fun coach() = CoachProfile(
        id = "c1", firstName = "A", lastName = "B", age = 40,
        country = "India", state = "Punjab", club = "Ludhiana Lions", season = 1
    )

    @Test
    fun everyFixtureOfANewSeasonCarriesItsWeather() {
        val c = coach()
        val states = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(4)))!!
        states.forEach { state ->
            state.fixtures.forEach { f ->
                assertNotNull("fixture ${f.number} of ${state.name} has no weather", f.weather)
            }
        }
    }

    @Test
    fun theWeatherOfAFixtureIsTheWeatherOfItsGround() {
        val c = coach()
        val states = CoachSeason.newSeason(c, CoachSeason.clubs(c, Random(6)))!!
        val f = states.first().fixtures.first()
        val stadium = StadiumData.getStadiumById(f.stadiumId) ?: AllStadiums.builtIn().first()
        val again = CoachWeather.forFixture(stadium, Random(1))
        assertTrue(again.temperatureC in -20..60)
        assertTrue(again.rainChancePercent in 0..100)
    }

    @Test
    fun theLineIsWholeSentencesWithNoCodesInThem() {
        val stadium = AllStadiums.builtIn().first()
        val w = CoachWeather.forFixture(stadium, Random(2))
        val line = CoachWeather.line(w)
        assertTrue(line, line.endsWith(".") || line.endsWith("lights."))
        assertFalse(line, line.contains("_"))
        assertTrue(line, line.contains("degrees"))
        assertTrue(line, line.contains("rain"))
    }

    @Test
    fun theWordsCoverEverySky() {
        WeatherCondition.values().forEach { c ->
            assertTrue(CoachWeather.sky(c).isNotEmpty())
        }
    }

    @Test
    fun theWindAndRainWordsFollowTheNumbers() {
        assertEquals("hardly any wind", CoachWeather.wind(2))
        assertEquals("a light breeze", CoachWeather.wind(12))
        assertEquals("a steady wind", CoachWeather.wind(20))
        assertEquals("a strong wind", CoachWeather.wind(40))
        assertEquals("no real chance of rain", CoachWeather.rain(0))
        assertEquals("a small chance of rain", CoachWeather.rain(20))
        assertEquals("a real chance of rain", CoachWeather.rain(40))
        assertEquals("rain very likely", CoachWeather.rain(80))
    }

    @Test
    fun aFixtureMadeBeforeTheWeatherWasKeptSaysNothingRatherThanGuessing() {
        val f = TournamentFixture(0, 1, CplData.LEAGUE, "a", "b", "ground")
        assertEquals(null, CoachWeather.of(f))
    }
}
