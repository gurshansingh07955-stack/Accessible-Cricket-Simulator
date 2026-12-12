package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.CareerProfile
import com.cricketsim.logic.CareerWorld
import com.cricketsim.logic.SafeFiles
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The saved careers of My Player: one JSON file in the app's private storage (at most [CareerWorld.MAX_CAREERS]), written to a
 * temp file and renamed over the real one, like the other stores.
 *
 * PATCH 309. A career is the one thing in the game that is a player's own time, and this store used to be the one place that
 * could lose it silently: a missing or unreadable file counted as "no careers yet", and the next save then replaced a file
 * that still held the careers with an empty one. Four things changed:
 *  - the write and the read go through [SafeFiles], so every save leaves the previous file as `careers.json.bak`, a file that
 *    cannot be read falls back to that copy instead of to nothing, and a file that could not be read is never written over
 *    (it is kept beside the real one, under a name ending in .damaged-).
 *  - each career is read on its own, so one career this version cannot read no longer takes the other four with it.
 *  - each career carries a [CareerRepair.CURRENT_VERSION] shape number, and [CareerRepair] fills in what a later version added
 *    before the career is read, the way a saved match is repaired (SnapshotRepair). A career saved by a newer version of the
 *    game is read, but the file it came from is never written over.
 *  - a file that holds careers but gives none back is treated as unreadable, not as "no careers yet".
 */
class CareerStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "careers.json")
    private val lock = Mutex()
    private val gson = Gson()

    /**
     * True when the file on the phone held careers this version could not read (they are kept on the phone, see [SafeFiles]).
     * The career screen says so rather than showing "no saved careers yet" as if nothing had ever been there.
     */
    fun damaged(): Boolean = SafeFiles.isDamaged(file)

    suspend fun load(): List<CareerProfile> = withContext(Dispatchers.IO) {
        lock.withLock { read() }
    }

    private fun read(): List<CareerProfile> = SafeFiles.load<List<CareerProfile>>(file, emptyList()) { text -> parse(text) }

    /**
     * The careers in the file, or null when the file holds something this version cannot use (which makes [SafeFiles.load]
     * try the previous copy, and keeps this file from being written over).
     */
    private fun parse(text: String): List<CareerProfile>? {
        val root = JsonParser.parseString(text)
        if (!root.isJsonArray) return null
        val array = root.asJsonArray
        val found = ArrayList<CareerProfile>(array.size())
        var fromNewerVersion = false
        for (element in array) {
            if (!element.isJsonObject) continue
            val json = element.asJsonObject
            if (CareerRepair.version(json) > CareerRepair.CURRENT_VERSION) fromNewerVersion = true
            CareerRepair.repair(json, CareerProfile::class.java)
            val career = try {
                gson.fromJson(json, CareerProfile::class.java)
            } catch (e: Exception) {
                null
            } ?: continue
            if (career.firstName.isNotBlank() && career.id.isNotBlank()) found.add(career)
        }
        // Careers were there and none could be read: that is not "no careers yet", it is a file this version does not understand.
        if (array.size() > 0 && found.isEmpty()) return null
        if (fromNewerVersion) SafeFiles.markDamaged(file)
        return found.take(CareerWorld.MAX_CAREERS)
    }

    suspend fun save(careers: List<CareerProfile>) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                val stamped = careers.take(CareerWorld.MAX_CAREERS).map { it.copy(schemaVersion = CareerRepair.CURRENT_VERSION) }
                SafeFiles.write(file, gson.toJson(stamped.toTypedArray()))
            }
        }
    }
}
