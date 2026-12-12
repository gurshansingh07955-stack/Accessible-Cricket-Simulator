package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.CplData
import com.cricketsim.logic.SafeFiles
import com.cricketsim.logic.TournamentState
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The saved CPL tournament: one JSON file in the app's private storage, written to a temp file and
 * renamed over the real one so a crash mid-save leaves the last good save. A missing, unreadable or
 * old-version file simply counts as "no saved tournament"; loading never throws.
 *
 * Same approach as MatchSaveStore. Bump CplData.SAVE_VERSION if a saved class changes shape in a
 * way a default value cannot cover.
 *
 * Patch 309: the write and the read go through [SafeFiles], so the previous file is kept as `<name>.bak` before every save
 * (a tournament's save is a whole season's work), and a file that cannot be read is read from that copy rather than coming
 * back as "no saved tournament".
 */
class TournamentSaveStore(context: Context, fileName: String = "saved_tournament_cpl2026.json") {

    private val file = File(context.applicationContext.filesDir, fileName)
    private val lock = Mutex()
    private val gson = Gson()

    suspend fun load(): TournamentState? = withContext(Dispatchers.IO) {
        lock.withLock {
            val state = SafeFiles.load<TournamentState?>(file, null) { text ->
                gson.fromJson(text, TournamentState::class.java)
            }
            state?.takeIf { it.version == CplData.SAVE_VERSION && it.teams.isNotEmpty() && it.fixtures.isNotEmpty() }
        }
    }

    suspend fun save(state: TournamentState) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                SafeFiles.write(file, gson.toJson(state))
            }
        }
    }

    /** Removes the saved tournament, and the copy kept from the save before it (so a finished tournament cannot come back). */
    suspend fun delete() {
        withContext(Dispatchers.IO) {
            lock.withLock {
                try {
                    file.delete()
                    SafeFiles.backupOf(file).delete()
                } catch (e: Exception) {
                    // Nothing more to do.
                }
            }
        }
    }
}
