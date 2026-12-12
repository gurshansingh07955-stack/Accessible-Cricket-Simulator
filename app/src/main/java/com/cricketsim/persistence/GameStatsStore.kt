package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.GameStatistics
import com.cricketsim.logic.GameStats
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.SafeFiles
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The game's full statistics (patch 141): one JSON file in the app's private storage, written to a temp file and renamed over the real one, like the other
 * stores. A missing or unreadable file counts as "no statistics yet". [record] adds one finished match (logic/GameStats.kt decides whether it counts).
 *
 * Patch 309: the write and the read go through [SafeFiles], so the previous file is kept as `game_stats.json.bak` before every save, and a file that cannot
 * be read is read from that copy rather than coming back as "no statistics yet".
 */
class GameStatsStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "game_stats.json")
    private val lock = Mutex()
    private val gson = Gson()

    private fun read(): GameStats = SafeFiles.load<GameStats>(file, GameStats()) { text ->
        gson.fromJson(text, GameStats::class.java)
    }

    private fun write(stats: GameStats) {
        SafeFiles.write(file, gson.toJson(stats))
    }

    suspend fun load(): GameStats = withContext(Dispatchers.IO) { lock.withLock { read() } }

    /** Adds a finished match. A Career match, a simulated one, or one already added leaves the statistics as they are. */
    suspend fun record(finished: MatchState) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                val old = read()
                val updated = GameStatistics.record(old, finished)
                if (updated !== old) write(updated)
            }
        }
    }
}
