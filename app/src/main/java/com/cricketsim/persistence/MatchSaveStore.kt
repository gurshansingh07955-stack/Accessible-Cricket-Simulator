package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.logic.BowlingLength
import com.cricketsim.logic.DeliveryLength
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.MatchState
import com.cricketsim.logic.MisExecutedLength
import com.cricketsim.logic.Player
import com.cricketsim.logic.SafeFiles
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.TossResult
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.reflect.Type

/**
 * Everything needed to put a match back exactly as it was: the whole
 * MatchState (which already contains both teams' XIs, the score, both
 * innings' statistics, the field, weather, rain state and every pending
 * pick), plus what the match SCREEN keeps itself — the stadium and toss it
 * was created with, the recent commentary, and whether the innings-break
 * screen is still to be shown.
 *
 * Deliberately NOT saved: which sub-screen was open (a delivery in
 * progress, the field screen, the scorecard). A resumed match always opens
 * on its ordinary screen, at the state after the last completed action.
 * The audio director's running tallies (back-to-back boundaries, the
 * bowler's wicket streak) also start fresh, so a hat-trick or a run of
 * fours straddling a resume goes uncommented; that is the only audible
 * difference.
 */
data class MatchSnapshot(
    val version: Int,
    val stadium: Stadium,
    val toss: TossResult,
    val state: MatchState,
    val recentCommentary: List<String>,
    val showInningsBreak: Boolean,
    val breakLastBall: String,
    /** When the app was installed or updated: a match saved by another build is not resumed (see MatchSaveStore). Old saves read 0. */
    val buildStamp: Long = 0L
)

/**
 * The replacement for the web's saveMatch / loadMatch / clearMatch /
 * hasActiveMatch (helpers/matchState.tsx), which are backed by browser
 * localStorage. The pure state transitions in MatchStateMachine needed no
 * change; this just writes and reads their result.
 *
 * FORMAT. The snapshot is JSON in one file in the app's private storage
 * (`saved_match.json`), produced by Gson's reflection over the existing data
 * classes, so the logic layer did not need annotating or touching. Two
 * things reflection can't do on its own are handled: DeliveryLength (a
 * sealed interface implemented by two enums, held by BallOutcome) gets an
 * explicit adapter, and a `version` number guards the shape.
 *
 * SAFETY.
 * - Writes go to a temp file that is then renamed over the real one, so a
 *   crash or a kill mid-save leaves the previous good save intact rather
 *   than a half-written file.
 * - A missing, unreadable, corrupt or old-version save is simply "no
 *   saved match" — loading never throws and never crashes the app. The
 *   web's loadMatch has a block of backfill code for old saves missing
 *   newer fields; this does not migrate, it discards, which is safe for a
 *   game where a match lasts an hour: bump CURRENT_VERSION whenever any
 *   data class in MatchState's tree changes shape.
 * - Save, load and clear share one lock, so a load right after a leave
 *   can't read a save that is half way through being replaced.
 *
 * WHY REFLECTION IS A RISK. Gson builds Kotlin data classes without
 * running their constructors, so a field missing from the JSON would be
 * null in a non-null Kotlin property. That can't happen for a file this
 * class wrote itself under the same version, and load() checks the critical
 * pieces anyway. It is untested, like everything else written recently.
 */
// `fileName` lets a second slot exist (the tournament keeps its own half-played match) without touching the first.
class MatchSaveStore(context: Context, fileName: String = "saved_match.json") {

    private val file = File(context.applicationContext.filesDir, fileName)
    private val lock = Mutex()

    /**
     * The time this build of the app was installed or last updated, kept in every save for information. It is no longer used to throw old matches away (they are repaired and resumed:
     * see SnapshotRepair and CrashGuard).
     */
    private val buildStamp: Long = runCatching {
        val app = context.applicationContext
        app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    private val gson: Gson = GsonBuilder()
        // A hierarchy adapter, because the enums that implement
        // DeliveryLength would otherwise be written as bare names, losing
        // which of the two enums they belong to.
        .registerTypeHierarchyAdapter(DeliveryLength::class.java, DeliveryLengthAdapter())
        .create()

    suspend fun save(snapshot: MatchSnapshot) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                // Patch 309: SafeFiles writes the temp file and renames it over the real one, as before, and also keeps the
                // save from before as saved_match.json.bak. A match rewrites this file after every ball, so that copy is
                // refreshed at most every BACKUP_EVERY_MILLIS rather than on every save. A file that could not be read is
                // never written over.
                SafeFiles.write(file, gson.toJson(snapshot.copy(buildStamp = buildStamp)), BACKUP_EVERY_MILLIS)
            }
        }
    }

    /**
     * Patch 413: what a load found.
     *
     * "There is no saved match" and "there is a saved match this build cannot read" are two different things to tell a
     * player, and until now both came out as a null snapshot. The first is nothing to do with them. The second is a match
     * they had, and it is gone. Which one it is can only be decided here, beside the file and the checks that decide it,
     * so every screen that asks about a saved match asks the same question and gets the same answer.
     */
    sealed interface SaveLookup {
        /** A saved match that can be resumed. */
        data class Found(val snapshot: MatchSnapshot) : SaveLookup
        /** Nothing is saved on this phone. */
        object None : SaveLookup
        /** Something is saved and this build could not use it: unreadable, incomplete, or from a version it cannot read. */
        object Unreadable : SaveLookup
    }

    /** What is saved, and whether it can be used. Never throws. */
    suspend fun lookup(): SaveLookup = withContext(Dispatchers.IO) {
        lock.withLock {
            val backup = SafeFiles.backupOf(file)
            if (!file.exists() && !backup.exists()) {
                SaveLookup.None
            } else if (crashedWhileResumed()) {
                // The game crashed while this saved match was open after being resumed: it is discarded so that the crash cannot repeat (CrashGuard).
                discardFiles()
                // Patch 413: deliberately None and not Unreadable. The files are gone because this build threw them away on
                // purpose, so there is nothing for the player to be told about beyond what the crash itself said.
                SaveLookup.None
            } else {
                // Patch 309: the file itself, then the copy kept from an earlier save. A file that cannot be read is marked
                // there, so a later save keeps it beside the real one instead of writing over it; it is no longer deleted.
                val snapshot = read(file) ?: read(backup)
                if (snapshot != null && isUsable(snapshot)) SaveLookup.Found(snapshot) else SaveLookup.Unreadable
            }
        }
    }

    /** The saved match, or null if there isn't a usable one. Never throws. */
    suspend fun load(): MatchSnapshot? = when (val found = lookup()) {
        is SaveLookup.Found -> found.snapshot
        else -> null
    }

    /**
     * One saved match read from [from]. A match saved by an older build lacks the lists and maps added since: they are filled
     * in before it is read, so an update does not make it unreadable (SnapshotRepair).
     */
    private fun read(from: File): MatchSnapshot? = try {
        if (!from.exists()) {
            null
        } else {
            val tree = JsonParser.parseString(from.readText())
            SnapshotRepair.fill(tree, MatchSnapshot::class.java)
            gson.fromJson(tree, MatchSnapshot::class.java)
        }
    } catch (e: Exception) {
        // The real file holds something this version cannot read: it must not be written over (SafeFiles).
        if (from == file) SafeFiles.markDamaged(file)
        null
    }

    private val marker = File(context.applicationContext.filesDir, fileName + ".resuming")

    /** Called when a resumed match opens: if the game crashes while it is open, the next load discards this save (CrashGuard). */
    fun markResume() {
        runCatching { marker.writeText(System.currentTimeMillis().toString()) }
    }

    /** Called when the resumed match's screen is left normally. */
    fun clearResumeMarker() {
        runCatching { marker.delete() }
    }

    private fun crashedWhileResumed(): Boolean {
        if (!marker.exists()) return false
        val crashed = CrashGuard.crashedSince(file.parentFile, marker.lastModified())
        // No crash: the game was only closed or killed while the match was open, so the save is kept.
        if (!crashed) runCatching { marker.delete() }
        return crashed
    }

    private fun discardFiles() {
        runCatching { file.delete() }
        runCatching { File(file.parentFile, file.name + ".part").delete() }
        // Patch 309: the copy kept from an earlier save goes too, or the match that crashes the game on resume would come back from it.
        runCatching { SafeFiles.backupOf(file).delete() }
        runCatching { marker.delete() }
    }

    suspend fun clear() {
        withContext(Dispatchers.IO) {
            lock.withLock {
                runCatching { file.delete() }
                runCatching { File(file.parentFile, file.name + ".part").delete() }
                runCatching { File(file.parentFile, file.name + ".tmp").delete() }
                // Patch 309: the copy kept from an earlier save goes too, or a finished match would come back from it.
                runCatching { SafeFiles.backupOf(file).delete() }
            }
        }
    }

    companion object {
        /** Bump whenever any class in MatchState's tree changes shape; older saves are then discarded. */
        const val CURRENT_VERSION = 1

        /**
         * Patch 417: whether a saved match can be resumed.
         *
         * It used to be a private check inside the store, and the only thing it asked about the two batsmen was that the
         * two teams had players. A save whose batter came back as an object with no name and no id passed that, and the
         * match resumed with two batters the game could not name: for a player who hears everything, an unnameable batter
         * is not a degraded match, it is a broken one. It is a refusal now, and the Resume row says "Your saved match
         * could not be restored." - the wording patch 413 gave it.
         *
         * It lives on the companion so the test calls the real check rather than a copy of it: a test that mirrors the
         * logic it is testing stops testing it the moment somebody edits one of the two.
         */
        fun isUsable(snapshot: MatchSnapshot): Boolean {
            // Read the pieces as Any? so the compiler can't reason that a non-null Kotlin type is "always" non-null:
            // reflection can leave one null.
            val state: Any? = snapshot.state
            val stadium: Any? = snapshot.stadium
            val toss: Any? = snapshot.toss
            val commentary: Any? = snapshot.recentCommentary
            if (snapshot.version != CURRENT_VERSION) return false
            if (state == null || stadium == null || toss == null || commentary == null) return false
            // Patch 417: the two batters have to be players the game can name and identify.
            if (!isANamedPlayer(snapshot.state.striker) || !isANamedPlayer(snapshot.state.nonStriker)) return false
            return snapshot.state.battingTeam.players.isNotEmpty() && snapshot.state.bowlingTeam.players.isNotEmpty()
        }

        /**
         * Patch 417: a batter the game can name and identify. Gson builds these classes without running their constructors,
         * so a field the JSON did not have is null even in a type that says it cannot be - which is exactly the state a
         * pair of maps leaves behind.
         */
        private fun isANamedPlayer(player: Any?): Boolean {
            val batsman = player as? Player ?: return false
            val id: String? = batsman.id
            val name: String? = batsman.name
            return !id.isNullOrBlank() && !name.isNullOrBlank()
        }

        /**
         * Patch 309: how often the copy of the save before this one is refreshed, in milliseconds. This file is rewritten after
         * every ball, and copying a whole match on every one of them would double what a long Test writes to the phone for no
         * gain: ten minutes is a real point to come back to, and it is never more than one refresh behind.
         */
        const val BACKUP_EVERY_MILLIS = 10 * 60 * 1000L
    }
}

/**
 * A spoken description of a saved match for the Resume button, so a screen-
 * reader user knows what they are resuming before they commit to it.
 */
fun MatchSnapshot.summary(): String {
    val formatName = when (state.format) {
        MatchFormat.T20 -> "T20"
        MatchFormat.ODI -> "One Day International"
        MatchFormat.T10 -> "T10"
        MatchFormat.FIVE_OVERS -> "Five-over match"
        MatchFormat.ONE_OVER -> "One-over match"
        MatchFormat.TEST -> "Test match"
    }
    val innings = if (state.currentInnings == 1) "first innings" else "second innings"
    val score = "${state.battingTeam.name} ${state.score.runs} for ${state.score.wickets} after ${state.score.overs}.${state.score.balls} overs"
    return "${state.userTeam.name} versus ${state.opponentTeam.name}, ${state.rules?.let { r -> if (r.overs == com.cricketsim.logic.MatchEngine.getFormatOvers(state.format)) formatName else "${r.overs}-over match" } ?: formatName}, $innings, $score."
}

/** Writes a DeliveryLength as {kind, name} so it can be read back as the right one of its two enums. */
private class DeliveryLengthAdapter : JsonSerializer<DeliveryLength>, JsonDeserializer<DeliveryLength> {

    override fun serialize(src: DeliveryLength, typeOfSrc: Type, context: JsonSerializationContext): JsonElement {
        val json = JsonObject()
        when (src) {
            is BowlingLength -> {
                json.addProperty("kind", "bowling")
                json.addProperty("name", src.name)
            }
            is MisExecutedLength -> {
                json.addProperty("kind", "misexecuted")
                json.addProperty("name", src.name)
            }
            else -> throw IllegalArgumentException("Unknown DeliveryLength: $src")
        }
        return json
    }

    override fun deserialize(json: JsonElement, typeOfT: Type, context: JsonDeserializationContext): DeliveryLength {
        val obj = json.asJsonObject
        val name = obj.get("name").asString
        return when (obj.get("kind").asString) {
            "bowling" -> BowlingLength.valueOf(name)
            "misexecuted" -> MisExecutedLength.valueOf(name)
            else -> throw JsonParseException("Unknown DeliveryLength kind")
        }
    }
}
