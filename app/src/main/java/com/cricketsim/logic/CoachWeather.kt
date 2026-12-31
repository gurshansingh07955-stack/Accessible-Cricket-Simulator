package com.cricketsim.logic

import java.util.Random

/**
 * Patch 697: the weather of a fixture, rolled when the fixture is made and said in one line.
 *
 * WHY IT IS ROLLED AT THE FIXTURE AND NOT AT THE TOSS. A coach plans a week around the weather: whether the ground will be slow, whether the ball will
 * move, whether a spinner is worth his place. In this mode the season's fixtures are made once, so the weather for each of them is rolled then and kept
 * with the fixture. It is the same weather the match itself uses - the game's own [WeatherSystem], from the ground's own climate - so what the card says
 * and what the match plays out are the same weather rather than two different guesses.
 *
 * WHAT HE HEARS. One line, in the words a person would use: the sky, the temperature, the wind and the chance of rain. No codes, no numbers he has to
 * interpret.
 */
object CoachWeather {

    /** The weather for one fixture, rolled from the ground's climate. */
    fun forFixture(stadium: Stadium, random: Random = Random()): WeatherSnapshot =
        WeatherSystem.generateWeatherForStadium(stadium, null)

    /** The sky, in words. */
    fun sky(condition: WeatherCondition): String = when (condition) {
        WeatherCondition.CLEAR -> "Clear"
        WeatherCondition.PARTLY_CLOUDY -> "A little cloud"
        WeatherCondition.OVERCAST -> "Overcast"
        WeatherCondition.HUMID -> "Close and humid"
        WeatherCondition.LIGHT_RAIN -> "Light rain about"
    }

    /** The wind, in words a person uses. */
    fun wind(kph: Int): String = when {
        kph <= 5 -> "hardly any wind"
        kph <= 15 -> "a light breeze"
        kph <= 25 -> "a steady wind"
        else -> "a strong wind"
    }

    /** The chance of rain, in words. */
    fun rain(percent: Int): String = when {
        percent <= 5 -> "no real chance of rain"
        percent <= 25 -> "a small chance of rain"
        percent <= 50 -> "a real chance of rain"
        else -> "rain very likely"
    }

    /** One spoken line about the weather at a ground. */
    fun line(w: WeatherSnapshot): String =
        "${sky(w.condition)}, ${w.temperatureC} degrees, ${wind(w.windKph)}, and ${rain(w.rainChancePercent)}." +
            if (w.isDayNight) " It will be played under the lights." else ""

    /** The weather kept with a fixture, or null when the fixture was made before the weather was kept. */
    fun of(fixture: TournamentFixture): WeatherSnapshot? = fixture.weather
}
