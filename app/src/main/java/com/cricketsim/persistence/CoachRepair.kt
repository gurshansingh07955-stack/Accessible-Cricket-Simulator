package com.cricketsim.persistence

import com.google.gson.JsonObject
import java.lang.reflect.Type

/**
 * Patch 671: makes a coach saved by an older version of the game readable by this one.
 *
 * The same piece career mode got in patch 309, from its first patch rather than after a scare. A coach is a player's time too - a
 * season is hours of watching - so `coaches.json` is versioned from the day it exists:
 *
 *  - [version] is the shape the coach was written in. A coach saved before the number existed reads 0; every coach saved from now on is
 *    stamped [CURRENT_VERSION] by [CoachStore].
 *  - [repair] runs on the JSON of each coach BEFORE it is read. It fills in a list or a map the saved coach does not have, which is the
 *    usual change when a later version adds one, and copies a field across when a later version renamed it ([RENAMES]).
 *
 * WHAT IT CANNOT DO, stated plainly: a renamed field only survives if it is listed in [RENAMES], and a field that changed its type
 * cannot be repaired at all. That is why [CoachStore] also never writes over a file it could not read, so a repair that cannot work
 * costs a coach nothing but the one read.
 *
 * The class is passed in rather than named here, so this file stays plain and can be tested off the phone.
 */
object CoachRepair {

    /** The shape of a coach this version writes. Raise it when a change needs a repair step. */
    const val CURRENT_VERSION = 1

    /** Fields a later version renamed: the name in an older saved coach, then the name this version reads. Empty for now. */
    private val RENAMES: Map<String, String> = emptyMap()

    /** The shape a saved coach was written in; 0 for a coach saved before the number existed. */
    fun version(json: JsonObject): Int {
        return try {
            val value = json.get("schemaVersion")
            if (value != null && value.isJsonPrimitive) value.asInt else 0
        } catch (e: Exception) {
            0
        }
    }

    /** Prepares one saved coach's JSON for this version: renames first, then the lists and maps it is missing. */
    fun repair(json: JsonObject, type: Type) {
        for ((old, new) in RENAMES) {
            val value = json.get(old) ?: continue
            if (!json.has(new)) json.add(new, value)
        }
        SnapshotRepair.fill(json, type)
    }
}
