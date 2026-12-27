package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.LastXI
import com.cricketsim.logic.Team

/**
 * The Playing XI a team used in its last match (patch 178), kept so the Playing XI screen can offer "Play with your last match's Playing XI" next to Auto-pick. It is
 * saved when an XI is confirmed (every match that goes through the Playing XI screen: a normal match, a tournament, a career match), one entry per team id, in the app's
 * own preferences. Eleven players, then the captain, the vice-captain and the wicketkeeper, separated by "|".
 *
 * Patch 664: the eleven is written down as the players' NAMES, not their ids, and read back onto whatever squad this start of the app holds - [LastXI] is the writing and
 * the reading itself, and it lives in the game's own logic because that is the half a test can hold. The ids were what broke this: a player's id is a fresh UUID made
 * when the app builds its squads, so an eleven saved before a restart named eleven players who no longer existed and the option was never offered again.
 *
 * This file is only the phone's side of it: where the line is kept, and the rule that remembering an eleven must never stop a match from starting.
 */
object LastXIStore {
    private const val PREFS = "last_playing_xi"
    private const val SEP = LastXI.SEP
    private const val XI_SIZE = LastXI.XI_SIZE

    /** Patch 664: saves the eleven this squad holds, as the names [LastXI] writes down. */
    fun save(context: Context, team: Team, playerIds: List<String>, captainId: String, viceCaptainId: String, wicketkeeperId: String) {
        try {
            val raw = LastXI.encode(team, playerIds, captainId, viceCaptainId, wicketkeeperId) ?: return
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(team.id, raw).apply()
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
        last: LastXI.Saved?,
        using: Boolean,
        selected: Set<String>,
        lastIds: Set<String>?,
        captain: String?,
        vice: String?,
        fixedCaptainId: String?
    ): LastXI.Saved? {
        if (last == null || !using || captain == null || vice == null) return null
        if (lastIds == null || selected != lastIds) return null
        if (fixedCaptainId != null && !last.playerIds.contains(fixedCaptainId)) return null
        return LastXI.Saved(last.playerIds, captain, vice, last.wicketkeeperId)
    }

    /**
     * Patch 664: the saved eleven for this squad, with the ids this start of the app gives those players. Null when there is none, or when the line cannot be read
     * exactly against this squad - in which case the screen does not offer the option at all, rather than offering an eleven nobody picked.
     */
    fun load(context: Context, team: Team): LastXI.Saved? {
        return try {
            val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(team.id, null)
            LastXI.decode(raw, team)
        } catch (e: Exception) {
            null
        }
    }
}
