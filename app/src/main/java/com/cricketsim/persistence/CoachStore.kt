package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.CoachProfile
import com.cricketsim.logic.CoachWorld
import com.cricketsim.logic.SafeFiles
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Patch 671: the saved coaches of Coach mode, in their own file.
 *
 * WHY A FILE OF ITS OWN. `careers.json` is the one file in the game that holds a player's own time, and Coach mode is not allowed to be
 * a risk to it: this store writes `coaches.json`, and nothing here reads, writes or repairs a career. A bug in coach mode can then cost
 * a coach, and never a career.
 *
 * WHAT IT COPIES FROM CareerStore, and why each part matters:
 *  - the write and the read go through [SafeFiles], so every save leaves the previous file as `coaches.json.bak`, a file that cannot be
 *    read falls back to that copy instead of to nothing, and a file that could not be read is never written over (it is kept beside the
 *    real one, under a name ending in `.damaged-`).
 *  - each coach is read on its own, so one coach this version cannot read does not take the others with it.
 *  - every coach carries a [CoachRepair.CURRENT_VERSION] shape number and [CoachRepair] fills in what a later version added before the
 *    coach is read; a coach saved by a NEWER version of the game is read, but the file it came from is never written over.
 *  - a file that holds coaches but gives none back counts as unreadable, not as "no coaches yet".
 */
class CoachStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "coaches.json")
    private val lock = Mutex()
    private val gson = Gson()

    /** True when the file on the phone held coaches this version could not read; they are kept on the phone (see [SafeFiles]). */
    fun damaged(): Boolean = SafeFiles.isDamaged(file)

    suspend fun load(): List<CoachProfile> = withContext(Dispatchers.IO) {
        lock.withLock { read() }
    }

    private fun read(): List<CoachProfile> = SafeFiles.load<List<CoachProfile>>(file, emptyList()) { text -> parse(text) }

    /**
     * The coaches in the file, or null when the file holds something this version cannot use (which makes [SafeFiles.load] try the
     * previous copy, and keeps this file from being written over).
     */
    private fun parse(text: String): List<CoachProfile>? {
        val root = JsonParser.parseString(text)
        if (!root.isJsonArray) return null
        val array = root.asJsonArray
        val found = ArrayList<CoachProfile>(array.size())
        var fromNewerVersion = false
        for (element in array) {
            if (!element.isJsonObject) continue
            val json = element.asJsonObject
            if (CoachRepair.version(json) > CoachRepair.CURRENT_VERSION) fromNewerVersion = true
            CoachRepair.repair(json, CoachProfile::class.java)
            val coach = try {
                gson.fromJson(json, CoachProfile::class.java)
            } catch (e: Exception) {
                null
            } ?: continue
            if (coach.firstName.isNotBlank() && coach.id.isNotBlank()) found.add(coach)
        }
        // Coaches were there and none could be read: that is not "no coaches yet", it is a file this version does not understand.
        if (array.size() > 0 && found.isEmpty()) return null
        if (fromNewerVersion) SafeFiles.markDamaged(file)
        return found.take(CoachWorld.MAX_COACHES)
    }

    suspend fun save(coaches: List<CoachProfile>) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                val stamped = coaches.take(CoachWorld.MAX_COACHES).map { it.copy(schemaVersion = CoachRepair.CURRENT_VERSION) }
                SafeFiles.write(file, gson.toJson(stamped.toTypedArray()))
            }
        }
    }
}
