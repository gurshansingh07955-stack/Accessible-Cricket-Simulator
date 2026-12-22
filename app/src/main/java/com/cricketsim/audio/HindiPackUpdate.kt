package com.cricketsim.audio

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Patch 534: finding, fetching and installing a new Hindi pack.
 *
 * WHAT IT TALKS TO. Two fixed addresses, both outside the game server: a small manifest and the pack it points at. The
 * game server is a free box that sleeps when idle and has no persistent disk, so it is the wrong place to keep a file
 * that has to be there every time; GitHub serves both for nothing, and the manifest can be replaced without a new build.
 *
 * WHY A MANIFEST AT ALL. The app must be able to answer "is there anything newer than what I have" without downloading
 * seven megabytes to find out. The manifest is a few hundred bytes: a version, a size, a sha256 and a URL. The version is
 * compared with the one recorded when the pack was installed (HindiPack.installedVersion), never with the APK's own
 * version and never with a file date, which is the rule that keeps a new APK from re-downloading a pack it already has.
 *
 * WHAT IT DOES NOT DO. It never decides on its own to download: [offer] answers "nothing newer" and the screen asks the
 * player. It also never touches the working pack until [HindiPack.install] has verified the bytes, so a dropped connection
 * costs a wasted download and nothing else.
 */
object HindiPackUpdate {

    /**
     * The manifest. A plain file on the project's Pages site, beside the privacy page, so it can be replaced by editing
     * one file in the repository. It must look like:
     *
     *   { "version": 1, "bytes": 7745890, "sha256": "...64 hex...",
     *     "url": "https://github.com/.../releases/download/hindi-pack-1/hindi_1.bin" }
     */
    const val MANIFEST_URL = "https://gurshansingh07955-stack.github.io/Accessible-Cricket-Simulator/hindi-pack.json"

    /** One manifest, read. */
    data class Offer(val version: Int, val bytes: Long, val sha256: String, val url: String)

    /**
     * The clip the installer looks for to prove a pack is readable. It is in every build of the set, so a pack that does
     * not hold it is not the pack the manifest described.
     */
    private const val PROVE_CLIP = "dot_1_excited.opus"

    private const val MANIFEST_LIMIT = 64 * 1024
    private const val CONNECT_MS = 20_000
    private const val READ_MS = 60_000

    /**
     * The pack the manifest offers, or null when there is nothing to do: no manifest, a manifest that does not parse, a
     * version that is not newer than the installed one, or a URL that is not https. A caller shows the player nothing in
     * that case, because "there is nothing newer" is the ordinary answer and not a failure.
     */
    suspend fun offer(context: Context, manifestUrl: String = MANIFEST_URL): Offer? = withContext(Dispatchers.IO) {
        val text = try {
            readSmall(manifestUrl)
        } catch (e: Exception) {
            return@withContext null
        }
        val obj = try {
            JSONObject(text)
        } catch (e: Exception) {
            return@withContext null
        }
        val version = obj.optInt("version", 0)
        val bytes = obj.optLong("bytes", 0L)
        val sha = obj.optString("sha256", "")
        val url = obj.optString("url", "")
        if (version <= 0 || sha.length != 64 || !url.startsWith("https://")) return@withContext null
        val installed = HindiPack.installedVersion(context)
        val sameBytes = HindiPack.packFile(context) != null && sha.equals(HindiPack.installedSha(context), ignoreCase = true)
        if (version <= installed && sameBytes) return@withContext null
        if (version < installed) return@withContext null
        Offer(version, bytes, sha, url)
    }

    /**
     * Downloads and installs one offer. Answers null on success, or a short reason the screen can say out loud.
     *
     * The stream is handed straight to [HindiPack.install], which writes it to a .part file, hashes it as it goes,
     * refuses a wrong sha, proves the index and one clip, and only then moves it into place. Nothing is buffered here:
     * a seven megabyte body in a ByteArray is exactly the allocation that has already killed this app once.
     */
    suspend fun install(context: Context, offer: Offer, onPercent: ((Int) -> Unit)? = null): String? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val c = URL(offer.url).openConnection() as HttpURLConnection
            connection = c
            c.requestMethod = "GET"
            c.connectTimeout = CONNECT_MS
            c.readTimeout = READ_MS
            c.instanceFollowRedirects = true
            c.setRequestProperty("Accept", "application/octet-stream")
            val status = c.responseCode
            if (status !in 200..299) return@withContext "The download address answered " + status + "."
            val declared = c.contentLengthLong
            if (offer.bytes > 0 && declared > 0 && declared != offer.bytes) {
                return@withContext "The file on the server is not the size the manifest promised."
            }
            val total = if (offer.bytes > 0) offer.bytes else declared
            val counting = CountingStream(c.inputStream, total, onPercent)
            val reason = HindiPack.install(context, counting, offer.version, offer.sha256, PROVE_CLIP)
            counting.closeQuietly()
            reason
        } catch (e: Exception) {
            "The download did not finish: " + (e.message ?: e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }

    /** Reads a small text file from an absolute URL, refusing anything larger than [MANIFEST_LIMIT]. */
    private fun readSmall(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "GET"
            c.connectTimeout = CONNECT_MS
            c.readTimeout = READ_MS
            c.instanceFollowRedirects = true
            if (c.responseCode !in 200..299) throw IllegalStateException("status " + c.responseCode)
            val out = StringBuilder()
            c.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                while (true) {
                    val read = reader.read(buffer)
                    if (read <= 0) break
                    out.append(buffer, 0, read)
                    if (out.length > MANIFEST_LIMIT) throw IllegalStateException("the manifest is too large")
                }
            }
            return out.toString()
        } finally {
            c.disconnect()
        }
    }

    /**
     * Counts the bytes as they pass, so the screen can say "40 per cent" without the download being held anywhere. It
     * speaks at every tenth of the file, because a blind player does not need a number per kilobyte.
     */
    private class CountingStream(
        input: InputStream,
        private val total: Long,
        private val onPercent: ((Int) -> Unit)?
    ) : FilterInputStream(input) {
        private var seen = 0L
        private var lastSaid = -1

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) count(1)
            return b
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read > 0) count(read)
            return read
        }

        private fun count(n: Int) {
            seen += n
            val callback = onPercent ?: return
            if (total <= 0) return
            val percent = ((seen * 100) / total).toInt().coerceIn(0, 100)
            if (percent != lastSaid && percent % 10 == 0) {
                lastSaid = percent
                callback(percent)
            }
        }

        fun closeQuietly() {
            runCatching { close() }
        }
    }
}
