package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.Team

/**
 * The Playing XI a team used in its last match (patch 178), kept so the Playing XI screen can offer "Play with your last match's Playing XI" next to Auto-pick. It is
 * saved when an XI is confirmed (every match that goes through the Playing XI screen: a normal match, a tournament, a career match), one entry per team id, in the app's
 * own preferences. Eleven player ids, then the captain, the vice-captain and the wicketkeeper, separated by "|".
 */
object LastXIStore {
    private const val PREFS = "last_playing_xi"
    private const val SEP = "|"
    private const val XI_SIZE = 11

    class Saved(val playerIds: List<String>, val captainId: String, val viceCaptainId: String, val wicketkeeperId: String) {
        /** True only if all eleven are still in this squad (a tournament squad or a career team can differ) and the three roles are in the XI. */
        fun isValidFor(team: Team): Boolean {
            val squad = team.players.map { it.id }.toSet()
            return playerIds.size == XI_SIZE && playerIds.toSet().size == XI_SIZE && playerIds.all { it in squad } &&
                captainId in playerIds && viceCaptainId in playerIds && wicketkeeperId in playerIds && captainId != viceCaptainId
        }
    }

    fun save(context: Context, teamId: String, playerIds: List<String>, captainId: String, viceCaptainId: String, wicketkeeperId: String) {
        try {
            val raw = (playerIds + listOf(captainId, viceCaptainId, wicketkeeperId)).joinToString(SEP)
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(teamId, raw).apply()
        } catch (e: Exception) {
            // Remembering the XI is a convenience; it must never stop a match from starting.
        }
    }

    /**
     * Patch 185: the last XI exactly as it will be played, or null if Continue should not use it (not chosen, changed since, or a career captain who is not in it). The captain and
     * vice-captain are the ones to use (a career captain stays captain). Plain code with no smart casts on purpose: the same test written inline in the Playing XI screen's
     * Continue lambda was miscompiled and crashed with "Saved cannot be cast to Void".
     */
    fun untouched(
        last: Saved?,
        using: Boolean,
        selected: Set<String>,
        lastIds: Set<String>?,
        captain: String?,
        vice: String?,
        fixedCaptainId: String?
    ): Saved? {
        if (last == null || !using || captain == null || vice == null) return null
        if (lastIds == null || selected != lastIds) return null
        if (fixedCaptainId != null && !last.playerIds.contains(fixedCaptainId)) return null
        return Saved(last.playerIds, captain, vice, last.wicketkeeperId)
    }

    fun load(context: Context, teamId: String): Saved? {
        return try {
            val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(teamId, null)
            val parts = raw?.split(SEP)
            if (parts == null || parts.size != XI_SIZE + 3) null else Saved(parts.take(XI_SIZE), parts[XI_SIZE], parts[XI_SIZE + 1], parts[XI_SIZE + 2])
        } catch (e: Exception) {
            null
        }
    }
}
