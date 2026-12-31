package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.CoachSeason
import com.cricketsim.logic.TournamentState

/**
 * Patch 674: a coach's season on the phone - one file per competition, under the coach's own names.
 *
 * WHY ONE FILE PER COMPETITION. It is what career mode does (CareerSeason.seasonFile), for the same reason: a season is three
 * competitions running side by side, each one grows as it is played, and writing the whole season on every ball of one of them
 * would put a career's worth of data through one file for no gain. Each file goes through [TournamentSaveStore], so it gets
 * SafeFiles with it: a `.bak` of the previous copy, a fallback to that copy when the file cannot be read, and never a write over a
 * file this version could not read.
 *
 * The names are "coach_season_<coach id>_s<season>_<key>.json", which cannot collide with a career's ("career_season_...") or with
 * the normal Resume match slot. Nothing here reads or writes anything of career mode's.
 */
class CoachSeasonStore(context: Context, private val coachId: String) {

    private val appContext = context.applicationContext

    private fun store(season: Int, key: String) = TournamentSaveStore(appContext, CoachSeason.seasonFile(coachId, season, key))

    /** The competitions of a season that are on the phone, in the order the season lists them (T20, 50-over, 3-day). */
    suspend fun load(season: Int): List<TournamentState> =
        CoachSeason.COMPETITIONS.mapNotNull { comp -> store(season, comp.key).load() }

    /** Saves every competition of the season that is there. */
    suspend fun save(season: Int, states: List<TournamentState>) {
        for (state in states) {
            val key = CoachSeason.keyOf(state)
            if (CoachSeason.COMPETITIONS.none { it.key == key }) continue
            store(season, key).save(state)
        }
    }

    /** Removes the season's files, and the copy kept from the save before each one. */
    suspend fun delete(season: Int) {
        for (comp in CoachSeason.COMPETITIONS) store(season, comp.key).delete()
    }
}
