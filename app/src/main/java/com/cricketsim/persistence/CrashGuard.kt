package com.cricketsim.persistence

import android.content.Context
import com.cricketsim.audio.AudioPack
import java.io.File

/**
 * Stops a crash from repeating. When the game crashes it writes a small flag file (and then crashes as it would have). A match that was resumed marks itself while it is open
 * (MatchSaveStore.markResume, cleared when the match screen is left normally); the next time that saved match is loaded, if a crash happened after it was marked, the saved match is
 * discarded instead of being resumed again, so a match that crashes the game on resume cannot lock the player out of the game. A match whose screen was only closed by the system (no crash)
 * is kept. Installed once, from MainActivity.
 */
object CrashGuard {

    private const val FLAG = "crash_flag"
    private const val REPORT = "last_crash.txt"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val dir = context.applicationContext.filesDir
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { File(dir, FLAG).writeText(System.currentTimeMillis().toString()) }
            val report = runCatching { writeReport(context.applicationContext, thread, error) }.getOrNull() ?: error.toString()
            // Patch 163: open the window that offers to copy or share the report, then end this process. If the window cannot be opened (the crash happened
            // while the game was in the background), the game ends as it always did, and the report is still there in Settings > Problem report.
            val shown = runCatching { showCrashWindow(context.applicationContext, report) }.getOrDefault(false)
            if (shown) {
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(10)
            } else {
                previous?.uncaughtException(thread, error)
            }
        }
    }

    /** True if the game crashed at or after [time] (milliseconds since 1970). */
    fun crashedSince(dir: File?, time: Long): Boolean {
        val flag = File(dir, FLAG)
        return flag.exists() && flag.lastModified() >= time
    }

    /** Patch 162: a readable report of the crash (the device, its memory and the error), kept in last_crash.txt so Settings can share it. */
    private fun writeReport(app: Context, thread: Thread, error: Throwable): String {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val runtime = Runtime.getRuntime()
        val trace = java.io.StringWriter().also { error.printStackTrace(java.io.PrintWriter(it)) }.toString()
        val text = buildString {
            append("Accessible Cricket Simulator crash report\n")
            append("Time: ").append(java.util.Date()).append('\n')
            // Patch 421: the build identifies itself, above the device, so a report says which build it came from without
            // anyone having to remember. The values are this build's own, out of BuildConfig, not a label copied from a file.
            append("Build: ").append(com.cricketsim.BuildInfo.line()).append('\n')
            append("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})\n")
            append("Processor types: ${android.os.Build.SUPPORTED_ABIS.joinToString()}\n")
            append("Memory: app limit ${am?.memoryClass} MB, large heap limit ${am?.largeMemoryClass} MB, heap maximum ${runtime.maxMemory() / 1048576} MB, in use ${(runtime.totalMemory() - runtime.freeMemory()) / 1048576} MB\n")
            // Patch 404: which sounds this build carries, in the report rather than in a menu. A stale pack used to be
            // invisible: the game played old voices and nothing anywhere said so. This is the line that says so, and it sits
            // where somebody reads when something is wrong. If it cannot be read the report still goes out: a missing line
            // must never cost the report itself.
            val sounds = runCatching { AudioPack.stampForReport() }.getOrNull()
            if (sounds != null) append("Sounds: ").append(sounds).append('\n')
            append("Thread: ${thread.name}\n\n")
            append(trace)
        }
        File(app.filesDir, REPORT).writeText(text)
        return text
    }

    /** Opens the crash window (its own process) with the report. */
    private fun showCrashWindow(app: Context, report: String): Boolean {
        val intent = android.content.Intent(app, com.cricketsim.CrashReportActivity::class.java)
            .putExtra(com.cricketsim.CrashReportActivity.EXTRA_REPORT, report.take(200_000))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        app.startActivity(intent)
        return true
    }

    private const val AUDIO_REPORT = "audio_pack_report.txt"

    /**
     * Patch 315: the reason the bundled audio pack did not load, kept in its own file so Settings can show and share it.
     * Never throws: it is called while something else has already gone wrong.
     */
    fun recordAudioPack(context: Context, line: String) {
        runCatching {
            val text = "Accessible Cricket Simulator audio pack report\n" +
                "Time: " + java.util.Date() + "\n" + line + "\n"
            File(context.applicationContext.filesDir, AUDIO_REPORT).writeText(text)
        }
    }

    /**
     * Patch 410: one line about something the audio engine could not do, kept in the same file Settings already shows as the
     * audio pack report.
     *
     * The pack can load and still leave a sound silent: a clip that cannot be read out of it falls back to the network, and
     * offline that is silence with nothing written down anywhere. The last twelve lines are kept, so a repeated failure
     * cannot fill the phone, and a newer failure pushes an older one out. Never throws.
     */
    fun recordAudioNote(context: Context, line: String) {
        runCatching {
            val file = File(context.applicationContext.filesDir, AUDIO_REPORT)
            val header = "Accessible Cricket Simulator audio pack report\nTime: " + java.util.Date() + "\n"
            val existing = if (file.exists()) file.readText() else header
            val kept = existing.lines().filter { it.isNotBlank() }.toMutableList()
            if (kept.isEmpty()) kept.add(header.trim())
            kept.add("Audio: " + line)
            file.writeText(kept.takeLast(12).joinToString("\n") + "\n")
        }
    }

    /** Patch 315: that report, or null if the pack loaded or was never tried. */
    fun audioPackReport(context: Context): String? =
        runCatching { File(context.applicationContext.filesDir, AUDIO_REPORT).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clearAudioPackReport(context: Context) {
        runCatching { File(context.applicationContext.filesDir, AUDIO_REPORT).delete() }
    }

    /** The report of the last crash, or null if there is none. */
    fun report(context: Context): String? =
        runCatching { File(context.applicationContext.filesDir, REPORT).takeIf { it.exists() }?.readText() }.getOrNull()

    fun clearReport(context: Context) {
        runCatching { File(context.applicationContext.filesDir, REPORT).delete() }
    }
}
