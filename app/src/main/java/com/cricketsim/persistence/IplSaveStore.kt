package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.IplAuctionState
import com.cricketsim.logic.IplData
import com.cricketsim.logic.SafeFiles
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The saved IPL auction: one JSON file, written to a temp file and renamed over the real one, so a
 * crash mid-save leaves the last good save. A missing, unreadable or old-version file simply counts
 * as "no saved auction"; loading never throws. Same approach as TournamentSaveStore.
 *
 * Patch 309: the write and the read go through [SafeFiles], so the previous file is kept as `saved_ipl_auction.json.bak`
 * before every save, and a file that cannot be read is read from that copy rather than coming back as "no saved auction".
 */
class IplSaveStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "saved_ipl_auction.json")
    private val lock = Mutex()
    private val gson = Gson()

    suspend fun load(): IplAuctionState? = withContext(Dispatchers.IO) {
        lock.withLock {
            val state = SafeFiles.load<IplAuctionState?>(file, null) { text ->
                gson.fromJson(text, IplAuctionState::class.java)
            }
            state?.takeIf { it.version == IplData.SAVE_VERSION && it.players.isNotEmpty() && it.sets.isNotEmpty() }
        }
    }

    suspend fun save(state: IplAuctionState) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                SafeFiles.write(file, gson.toJson(state))
            }
        }
    }

    /** Removes the saved auction, and the copy kept from the save before it (so a finished auction cannot come back). */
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
