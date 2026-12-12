package com.cricketsim.logic

import java.io.File
import java.util.Collections

/**
 * Patch 309: how a store on the phone writes its file, and what it does when a file cannot be read.
 *
 * THE PROBLEM THIS EXISTS FOR. Every store used to write its file to a temp file and rename it over the real one, which
 * protects the file from being HALF written. It did not protect the file from being written over with nothing: every
 * load catches its own errors and returns "nothing saved yet", and the next save then replaces a file that still held
 * the player's data with an empty one. A career of a hundred matches could go that way, silently, in one update.
 *
 * WHAT IT DOES INSTEAD.
 *  - [load] reads the file, and when the file holds something the game cannot read it falls back to the previous copy
 *    ([backupOf], written by [write] before each save) instead of pretending there was nothing. A file that could not be
 *    read is also MARKED, and a marked file is never written over: [write] moves it aside under a name ending in
 *    [KEPT_SUFFIX] first, so its bytes are still on the phone if anyone needs them.
 *  - [write] copies the file as it is now to `<name>.bak` before replacing it, so one save always leaves the previous
 *    good copy behind. A store that rewrites itself very often (the saved match, after every ball) can pass
 *    [backupEveryMillis] so the copy is refreshed at most that often instead of on every single save.
 *
 * This is plain java.io on purpose: the same file has to work in the game and in the server build, which compiles
 * logic/ only (see tools/build_server.sh), and it is testable off the phone.
 */
object SafeFiles {

    /** The previous good copy of a file: `careers.json` keeps `careers.json.bak`. */
    const val BACKUP_SUFFIX = ".bak"

    /** A file the game could not read, kept beside the real one instead of being written over: `careers.json.damaged-<time>`. */
    const val KEPT_SUFFIX = ".damaged-"

    /** Files the same name can have been marked in this run of the app. Keyed by absolute path. */
    private val marked: MutableSet<String> = Collections.synchronizedSet(HashSet<String>())

    private fun key(file: File): String = try {
        file.absolutePath
    } catch (e: Exception) {
        file.name
    }

    fun backupOf(file: File): File = File(file.parentFile, file.name + BACKUP_SUFFIX)

    /** True when a load found something in this file that it could not read. */
    fun isDamaged(file: File): Boolean = marked.contains(key(file))

    /**
     * Remembers that this file holds something the game could not read, so [write] keeps it instead of replacing it.
     * Called by [load] itself; a store only calls it directly for a file it understood but must not rewrite (a career
     * saved by a newer version of the game, whose fields this version would drop).
     */
    fun markDamaged(file: File) {
        marked.add(key(file))
    }

    /**
     * The file's value, read with [parse], or [empty] when there is nothing usable.
     *
     * [parse] returns null when the text is not something this version understands (a JSON error, or a shape that
     * cannot be used). In that case the previous copy is tried, and the real file is marked so that it is never
     * written over: a failed load must not be followed by a save that replaces a file which still held data.
     */
    private fun readOrNull(file: File): String? = try {
        if (file.exists()) file.readText() else null
    } catch (e: Exception) {
        null
    }

    private fun <T> parseOrNull(text: String, parse: (String) -> T?): T? = try {
        parse(text)
    } catch (e: Exception) {
        null
    }

    fun <T> load(file: File, empty: T, parse: (String) -> T?): T {
        val primary = readOrNull(file)
        if (primary != null && primary.isNotBlank()) {
            val value = parseOrNull(primary, parse)
            if (value != null) return value
            markDamaged(file)
        }
        val backup = readOrNull(backupOf(file))
        if (backup != null && backup.isNotBlank()) {
            val value = parseOrNull(backup, parse)
            if (value != null) return value
        }
        return empty
    }

    /**
     * Writes [text] as the file's new contents, the same way every store has always written (a temp file renamed over
     * the real one, so a kill mid-save cannot leave half a file).
     *
     * Before that, the file as it is now is copied to its [BACKUP_SUFFIX] copy, unless [backupEveryMillis] is above
     * zero and the copy is already that fresh. A file that [load] marked is not replaced: it is renamed to a name
     * ending in [KEPT_SUFFIX] and kept, and the new text is written to the real name.
     *
     * Returns true when the new text is on disk; false when it is not, in which case the file as it was is untouched.
     */
    fun write(file: File, text: String, backupEveryMillis: Long = 0L): Boolean {
        try {
            if (file.exists() && isDamaged(file)) {
                val kept = File(file.parentFile, file.name + KEPT_SUFFIX + System.currentTimeMillis())
                // If it cannot be kept, it is not written over either.
                if (!file.renameTo(kept)) return false
                marked.remove(key(file))
            }
            if (file.exists() && file.length() > 0L) {
                val backup = backupOf(file)
                val refresh = backupEveryMillis <= 0L || !backup.exists() ||
                    System.currentTimeMillis() - backup.lastModified() >= backupEveryMillis
                if (refresh) {
                    try {
                        file.copyTo(backup, overwrite = true)
                    } catch (e: Exception) {
                        // A copy that fails only means the older copy stays: the save itself still goes ahead.
                    }
                }
            }
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(text)
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) return false
            }
            return true
        } catch (e: Exception) {
            return false
        }
    }

    /**
     * The files in this folder that were kept aside instead of being written over, oldest first: a file the game could
     * not read ([KEPT_SUFFIX]) or one that an import replaced ([REPLACED_SUFFIX]). Settings > Your data shows them, so
     * a player can be told his data was kept rather than silently lost.
     */
    fun keptAside(dir: File): List<File> {
        val files = try {
            dir.listFiles() ?: return emptyList()
        } catch (e: Exception) {
            return emptyList()
        }
        return files.filter { it.isFile && (it.name.contains(KEPT_SUFFIX) || it.name.contains(REPLACED_SUFFIX)) }
            .sortedBy { it.name }
    }

    /** A data file an import replaced, kept beside the real one: `careers.json.replaced-<time>`. */
    const val REPLACED_SUFFIX = ".replaced-"
}
