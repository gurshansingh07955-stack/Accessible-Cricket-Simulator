package com.cricketsim.persistence

import com.cricketsim.logic.SafeFiles
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Patch 309: one file that holds everything the game keeps on the phone, so a player can keep it, move it to a new phone,
 * or get it back after an uninstall.
 *
 * WHY. A career, a tournament in progress, the trophies and the statistics all live in the app's own storage, and an
 * uninstall takes every one of them. There is no auto-backup (allowBackup is false) and there was no export of any kind.
 *
 * WHAT GOES IN. Every store the game keeps as a file: the careers, the saved match, the saved tournaments and the
 * part-played match of each, the series, the trophies, the custom formats, today's challenges, the IPL auction, the full
 * statistics, the custom teams and players, and the player's own grounds. A file that cannot be read is still carried
 * across, as it is, rather than dropped.
 *
 * WHAT DOES NOT GO IN, on purpose: the player's settings and the other small preferences (they are not data he would
 * lose a career to), the audio the game unpacks into its storage (it comes back with the app), and the pictures: a career's
 * profile photo and a custom team's logo. A restored career whose picture is missing simply shows no picture.
 *
 * FORMAT. Plain JSON, one entry per file, so the copy can be opened and looked at:
 *
 *   {
 *     "format": "cricketsim-data",
 *     "formatVersion": 1,
 *     "app": "Accessible Cricket Simulator",
 *     "appVersion": "0.1.1 (2)",
 *     "exportedAt": "2026-12-12T03:20:00Z",
 *     "files": { "careers.json": [ ... ], "saved_match.json": { ... } },
 *     "unreadable": { "saved_tournament_x.json": "the file's text, as it was" }
 *   }
 *
 * The format has a version of its own. A copy from a NEWER version of the game is refused whole rather than half read:
 * a half-imported set of stores is worse than none. This class touches no Android API (the screen hands it a folder), so
 * it can be tested off the phone.
 */
object DataBundle {

    const val FORMAT = "cricketsim-data"

    /** The version of this wrapper. Raise it if the shape of the copy itself changes. */
    const val CURRENT_VERSION = 1

    /** A copy bigger than this is refused rather than loaded into memory. */
    const val MAX_BYTES = 32 * 1024 * 1024

    private val gson = Gson()
    private val pretty = GsonBuilder().setPrettyPrinting().create()

    /** A copy of the game's data, checked and ready to restore. */
    class Parsed(
        val version: Int,
        val exportedAt: String,
        val appVersion: String,
        /** File name to the text that goes into that file. */
        val files: Map<String, String>,
        /** A file that could not be read when the copy was made: its name, and its text exactly as it was. */
        val unreadable: Map<String, String>
    )

    /** What went back into the phone, so the player can be told. */
    class Restored(val written: Int, val keptAside: Int, val failed: List<String>)

    /** A copy that cannot be used. The message is written to be read aloud to the player as it is. */
    class BadCopy(message: String) : Exception(message)

    // ---- What counts as the game's data -------------------------------------------------------------

    /** The stores that have a fixed name. */
    private val EXACT = setOf(
        "careers.json",
        "saved_match.json",
        "saved_ipl_auction.json",
        "series.json",
        "trophies.json",
        "custom_formats.json",
        "challenges.json",
        "game_stats.json",
        "customisation.json",
        "custom_stadiums.json"
    )

    /** The stores that keep one file per tournament, series, custom tournament or challenge. */
    private val PREFIXES = listOf("saved_tournament_", "challenge_start_", "challenge_play_")

    /** True for a file that is one of the game's stores (never a backup, a temp file, a crash report or a picture). */
    fun isDataFile(name: String): Boolean {
        if (name.isEmpty() || name.length > 120) return false
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return false
        if (!name.endsWith(".json")) return false
        if (name in EXACT) return true
        if (PREFIXES.any { name.startsWith(it) }) return true
        // A tournament's part-played match: saved_wi50c_match.json, saved_tournament_match.json ...
        return name.startsWith("saved_") && name.endsWith("_match.json")
    }

    /** Every store file in this folder, by name, in a fixed order. */
    fun dataFiles(dir: File): List<File> {
        val all = try {
            dir.listFiles() ?: return emptyList()
        } catch (e: Exception) {
            return emptyList()
        }
        return all.filter { it.isFile && isDataFile(it.name) }.sortedBy { it.name }
    }

    private enum class Shape { ARRAY, OBJECT }

    /** The shape each store's file has, checked on import so a mixed-up copy is refused before anything is written. */
    private fun shapeOf(name: String): Shape = when (name) {
        "careers.json", "series.json", "trophies.json", "custom_formats.json", "custom_stadiums.json" -> Shape.ARRAY
        else -> Shape.OBJECT
    }

    // ---- Writing a copy -----------------------------------------------------------------------------

    /** The whole copy as text, ready to be written wherever the player chooses. */
    fun build(dir: File, appVersion: String, now: Long = System.currentTimeMillis()): String {
        val files = JsonObject()
        val unreadable = JsonObject()
        for (file in dataFiles(dir)) {
            val text = try {
                file.readText()
            } catch (e: Exception) {
                null
            }
            if (text == null || text.isBlank()) continue
            val json = try {
                JsonParser.parseString(text)
            } catch (e: Exception) {
                null
            }
            if (json == null) unreadable.addProperty(file.name, text) else files.add(file.name, json)
        }
        val root = JsonObject()
        root.addProperty("format", FORMAT)
        root.addProperty("formatVersion", CURRENT_VERSION)
        root.addProperty("app", "Accessible Cricket Simulator")
        root.addProperty("appVersion", appVersion)
        root.addProperty("exportedAt", stamp(now))
        root.add("files", files)
        root.add("unreadable", unreadable)
        return pretty.toJson(root)
    }

    /** The name suggested to the player for the file: cricket-sim-data-2026-12-12.json. */
    fun suggestedName(now: Long = System.currentTimeMillis()): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(now))
        return "cricket-sim-data-$day.json"
    }

    private fun stamp(now: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(now))

    // ---- Reading a copy back ------------------------------------------------------------------------

    /**
     * Checks a copy and turns it into the files it holds, without writing anything.
     * Throws [BadCopy] with a sentence the player can hear, for anything this version will not import.
     */
    fun parse(text: String): Parsed {
        if (text.isBlank()) throw BadCopy("That file is empty.")
        if (text.length > MAX_BYTES) throw BadCopy("That file is too big to be a copy of the game's data.")
        val root = try {
            JsonParser.parseString(text)
        } catch (e: Exception) {
            throw BadCopy("That file is not a copy of the game's data.")
        }
        if (!root.isJsonObject) throw BadCopy("That file is not a copy of the game's data.")
        val obj = root.asJsonObject
        val format = try {
            obj.get("format")?.takeIf { it.isJsonPrimitive }?.asString
        } catch (e: Exception) {
            null
        }
        if (format != FORMAT) throw BadCopy("That file is not a copy of the game's data.")

        val version = try {
            obj.get("formatVersion")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
        } catch (e: Exception) {
            0
        }
        if (version > CURRENT_VERSION) {
            throw BadCopy("That copy was made by a newer version of the game than this one. It is not imported, because this version would not understand everything in it. Update the game and try again.")
        }

        val files = LinkedHashMap<String, String>()
        val unreadable = LinkedHashMap<String, String>()
        val fileEntries = try {
            obj.getAsJsonObject("files")?.entrySet() ?: emptySet<Map.Entry<String, JsonElement>>()
        } catch (e: Exception) {
            throw BadCopy("That copy's list of files cannot be read.")
        }
        for (entry in fileEntries) {
            val name = entry.key
            // Anything that is not one of the game's own stores is ignored, so a mixed-up file cannot drop something odd into the app.
            if (!isDataFile(name)) continue
            val value = entry.value
            if (value == null || !value.isJsonObject && !value.isJsonArray) continue
            val wanted = shapeOf(name)
            if (wanted == Shape.ARRAY && !value.isJsonArray) throw BadCopy("That copy's $name is not in the shape this version of the game expects.")
            if (wanted == Shape.OBJECT && !value.isJsonObject) throw BadCopy("That copy's $name is not in the shape this version of the game expects.")
            files[name] = gson.toJson(value)
        }
        val rawEntries = try {
            obj.getAsJsonObject("unreadable")?.entrySet() ?: emptySet<Map.Entry<String, JsonElement>>()
        } catch (e: Exception) {
            emptySet<Map.Entry<String, JsonElement>>()
        }
        for (entry in rawEntries) {
            if (!isDataFile(entry.key)) continue
            val raw = try {
                entry.value?.takeIf { it.isJsonPrimitive }?.asString
            } catch (e: Exception) {
                null
            } ?: continue
            if (raw.isNotBlank()) unreadable[entry.key] = raw
        }
        if (files.isEmpty() && unreadable.isEmpty()) throw BadCopy("That copy holds none of the game's data.")

        val exportedAt = try {
            obj.get("exportedAt")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
        } catch (e: Exception) {
            ""
        }
        val appVersion = try {
            obj.get("appVersion")?.takeIf { it.isJsonPrimitive }?.asString ?: ""
        } catch (e: Exception) {
            ""
        }
        return Parsed(version, exportedAt, appVersion, files, unreadable)
    }

    // ---- Telling the player what is in a copy -------------------------------------------------------

    /** What the copy holds, in plain words: "3 careers", "2 tournaments in progress", "14 trophies". */
    fun summary(parsed: Parsed): List<String> {
        val lines = ArrayList<String>()
        fun count(name: String): Int {
            val text = parsed.files[name] ?: return 0
            return try {
                val json = JsonParser.parseString(text)
                if (json.isJsonArray) json.asJsonArray.size() else 0
            } catch (e: Exception) {
                0
            }
        }
        val careers = count("careers.json")
        if (careers > 0) lines.add(if (careers == 1) "1 career" else "$careers careers")
        val trophies = count("trophies.json")
        if (trophies > 0) lines.add(if (trophies == 1) "1 trophy" else "$trophies trophies")
        val series = count("series.json")
        if (series > 0) lines.add(if (series == 1) "1 saved series" else "$series saved series")
        val formats = count("custom_formats.json")
        if (formats > 0) lines.add(if (formats == 1) "1 custom format" else "$formats custom formats")
        val grounds = count("custom_stadiums.json")
        if (grounds > 0) lines.add(if (grounds == 1) "1 of your own grounds" else "$grounds of your own grounds")
        val tournaments = parsed.files.keys.count { it.startsWith("saved_tournament_") } +
            parsed.unreadable.keys.count { it.startsWith("saved_tournament_") }
        if (tournaments > 0) lines.add(if (tournaments == 1) "1 tournament in progress" else "$tournaments tournaments in progress")
        if ("saved_match.json" in parsed.files || "saved_match.json" in parsed.unreadable) lines.add("a match in progress")
        if ("game_stats.json" in parsed.files) lines.add("your full statistics")
        if ("customisation.json" in parsed.files) lines.add("your custom teams and players")
        if ("challenges.json" in parsed.files) lines.add("today's challenges")
        if ("saved_ipl_auction.json" in parsed.files) lines.add("an IPL auction in progress")
        if (parsed.unreadable.isNotEmpty()) {
            val n = parsed.unreadable.size
            lines.add(if (n == 1) "1 file that this game could not read, kept exactly as it is" else "$n files that this game could not read, kept exactly as they are")
        }
        if (lines.isEmpty()) lines.add("nothing yet")
        return lines
    }

    /** When the copy was made, in plain words: "12 December 2026, 8:50 in the morning", or "" when the file does not say. */
    fun madeOn(parsed: Parsed): String {
        val millis = try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(parsed.exportedAt)?.time
        } catch (e: Exception) {
            null
        } ?: return ""
        return SimpleDateFormat("d MMMM yyyy, HH:mm", Locale.US).format(Date(millis)) + " (UTC)"
    }

    // ---- Putting a copy back ------------------------------------------------------------------------

    /**
     * Writes every store in the copy back into the folder, replacing what is there.
     *
     * Nothing is deleted. A store the copy does not have is renamed with [SafeFiles.REPLACED_SUFFIX] and kept, and every
     * store that is replaced leaves its previous contents in its `.bak` file (SafeFiles), so an import made by mistake
     * can still be undone by hand.
     */
    fun restore(dir: File, parsed: Parsed): Restored {
        val stamp = System.currentTimeMillis()
        val incoming = parsed.files.keys + parsed.unreadable.keys
        var keptAside = 0
        for (file in dataFiles(dir)) {
            if (file.name in incoming) continue
            val aside = File(dir, file.name + SafeFiles.REPLACED_SUFFIX + stamp)
            if (file.renameTo(aside)) keptAside++
        }
        var written = 0
        val failed = ArrayList<String>()
        for ((name, text) in parsed.files) {
            if (SafeFiles.write(File(dir, name), text)) written++ else failed.add(name)
        }
        for ((name, text) in parsed.unreadable) {
            if (SafeFiles.write(File(dir, name), text)) written++ else failed.add(name)
        }
        return Restored(written, keptAside, failed)
    }
}
