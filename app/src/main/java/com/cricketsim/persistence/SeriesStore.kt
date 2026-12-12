package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.SafeFiles
import com.cricketsim.logic.SeriesDef
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The player's saved series (up to five): one JSON file in the app's private storage, written to a temp file and renamed over the real one
 * (the same approach as CustomFormatStore). A missing or unreadable file counts as "no series yet"; loading never throws.
 *
 * Patch 309: the write and the read go through [SafeFiles], so the previous file is kept as `series.json.bak` before every save, and a
 * file that cannot be read is read from that copy rather than coming back as "no series yet".
 */
class SeriesStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "series.json")
    private val lock = Mutex()
    private val gson = Gson()

    suspend fun load(): List<SeriesDef> = withContext(Dispatchers.IO) {
        lock.withLock {
            SafeFiles.load<List<SeriesDef>>(file, emptyList()) { text ->
                gson.fromJson(text, Array<SeriesDef>::class.java)
                    ?.filter { it.id.isNotBlank() && it.name.isNotBlank() && it.legs != null && it.teamKeys != null && it.stadiumIds != null }
                    ?: emptyList()
            }
        }
    }

    suspend fun save(series: List<SeriesDef>) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                SafeFiles.write(file, gson.toJson(series.toTypedArray()))
            }
        }
    }
}
