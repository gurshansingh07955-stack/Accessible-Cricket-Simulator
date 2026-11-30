package com.cricketsim.logic

/**
 * The time of day a match is played at (patch 165), chosen before the Playing XI of a quick match, a series match or a tournament match (not in career mode,
 * not in challenges). It is kept on the match's weather ([WeatherSnapshot.timeOfDay]).
 *
 *  - MORNING   a day match: cooler and more humid, no dew.
 *  - AFTERNOON a day match: hotter and drier, no dew.
 *  - EVENING   a day-night match under lights: the side batting second gets the dew ([WeatherSystem.getStadiumMatchEffects]).
 * A Test offers only two: MORNING (a day Test) and EVENING (a day-night Test).
 */
enum class MatchTime { MORNING, AFTERNOON, EVENING }
