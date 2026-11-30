package com.cricketsim.logic

/**
 * The weather of the match about to be played (patch 134). The pitch report shown before the toss rolls it for the ground ([forReport]); the match then takes the SAME
 * weather ([take]), so what the commentators said before the toss is what the match gets. A match with no pitch report before it (or one whose report is more than
 * three hours old, or for another ground) rolls its own, as it always did.
 *
 * TIME OF DAY (patch 165): the screen that asks "When is the match played?" sets [chosenTime]; the weather is then rolled for that time (morning cooler and more
 * humid, afternoon hotter and drier, evening a day-night match under lights), both for the pitch report and for the match. The match clears it when it takes the weather,
 * and Home clears it too, so a choice for a match that was never played cannot reach a later one. A match with no choice (career mode, challenges) is rolled as it always was.
 */
object MatchWeatherCache {
    private var stadiumId: String? = null
    private var weather: WeatherSnapshot? = null
    private var shownAt = 0L
    private const val MAX_AGE_MS = 3 * 60 * 60 * 1000L

    /** The time of day the player chose for the next match, or null. */
    @Volatile
    var chosenTime: MatchTime? = null

    /** Rolls the weather for this ground from its climate and keeps it for the match. */
    @Synchronized
    fun forReport(stadium: Stadium): WeatherSnapshot {
        val rolled = WeatherSystem.generateWeatherForStadium(stadium, chosenTime)
        stadiumId = stadium.id
        weather = rolled
        shownAt = System.currentTimeMillis()
        return rolled
    }

    /** The weather rolled for this ground's pitch report, without taking it (null if there is none): the computer's captain reads it at the toss. */
    @Synchronized
    fun peek(stadium: Stadium): WeatherSnapshot? = if (stadiumId == stadium.id) weather else null

    /** The weather shown on the pitch report for this ground, once (it is forgotten after), or a new roll. */
    @Synchronized
    fun take(stadium: Stadium): WeatherSnapshot {
        val kept = weather
        val time = chosenTime
        // A pitch report rolled before the time was chosen (or for another time) is not the weather of this match.
        val fresh = kept != null && stadiumId == stadium.id && System.currentTimeMillis() - shownAt < MAX_AGE_MS && (time == null || kept.timeOfDay == time)
        stadiumId = null
        weather = null
        chosenTime = null
        return if (fresh && kept != null) kept else WeatherSystem.generateWeatherForStadium(stadium, time)
    }
}
