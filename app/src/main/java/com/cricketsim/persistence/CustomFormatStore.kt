package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.CustomFormat
import com.cricketsim.logic.SafeFiles
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The player's custom match formats: one JSON file in the app's private storage, written to a temp file and
 * renamed over the real one (the same approach as TournamentSaveStore). A missing or unreadable file counts as
 * "no custom formats yet"; loading never throws.
 *
 * Patch 309: the write and the read go through [SafeFiles], so the previous file is kept as `custom_formats.json.bak`
 * before every save, and a file that cannot be read is read from that copy rather than coming back as "none yet".
 */
class CustomFormatStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "custom_formats.json")
    private val lock = Mutex()
    private val gson = Gson()

    suspend fun load(): List<CustomFormat> = withContext(Dispatchers.IO) {
        lock.withLock {
            SafeFiles.load<List<CustomFormat>>(file, emptyList()) { text ->
                gson.fromJson(text, Array<CustomFormat>::class.java)
                    ?.filter { it.name.isNotBlank() && it.overs >= CustomFormat.MIN_OVERS }
                    ?: emptyList()
            }
        }
    }

    suspend fun save(formats: List<CustomFormat>) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                SafeFiles.write(file, gson.toJson(formats.toTypedArray()))
            }
        }
    }
}
