package com.cricketsim.persistence

import com.google.gson.JsonObject
import java.lang.reflect.Type

/**
 * Patch 309: makes a career saved by an older version of the game readable by this one.
 *
 * A career is the one thing in the game that is a player's own time, and until now `careers.json` had no version number
 * and no repair path at all, unlike a saved match (see SnapshotRepair). This is that missing piece:
 *
 *  - [version] is the shape the career was written in. A career saved before this existed reads 0; every career saved
 *    from now on is stamped [CURRENT_VERSION] by CareerStore.
 *  - [repair] is run on the JSON of each career BEFORE it is read, and does what can be done without knowing what
 *    changed: it fills in a list or a map the saved career does not have (the usual case when a later version adds
 *    one, and the one that would otherwise crash a screen that reads it), and it copies a field across when a later
 *    version renamed it (see [RENAMES]).
 *
 * WHAT IT CANNOT DO, stated plainly: a renamed or changed field only survives if it is listed in [RENAMES]; a field that
 * changed its TYPE (a number that became a text, say) cannot be repaired and the career is read as best it can be. That
 * is why CareerStore also never writes over a file it could not read (SafeFiles), so a repair that cannot work costs the
 * player nothing.
 *
 * The class is passed in rather than named here, so this file stays plain: it can be tested off the phone.
 */
object CareerRepair {

    /** The shape of a career this version writes. Raise it when a change needs a repair step. */
    const val CURRENT_VERSION = 1

    /**
     * Fields a later version renamed: the name in an older saved career, then the name this version reads.
     * Nothing has been renamed yet (every field added since part one was made nullable or given a default, and the
     * school fields kept their saved names through @SerializedName). It is here so that the next rename is one line
     * rather than another lost career.
     */
    private val RENAMES: Map<String, String> = emptyMap()

    /** The shape a saved career was written in; 0 for a career saved before the number existed. */
    fun version(json: JsonObject): Int {
        return try {
            val value = json.get("schemaVersion")
            if (value != null && value.isJsonPrimitive) value.asInt else 0
        } catch (e: Exception) {
            0
        }
    }

    /** Prepares one saved career's JSON for this version: renames first, then the lists and maps it is missing. */
    fun repair(json: JsonObject, type: Type) {
        for ((old, new) in RENAMES) {
            val value = json.get(old) ?: continue
            if (!json.has(new)) json.add(new, value)
        }
        SnapshotRepair.fill(json, type)
    }
}
