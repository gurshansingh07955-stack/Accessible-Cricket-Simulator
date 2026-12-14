package com.cricketsim.audio

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.os.ParcelFileDescriptor
import android.media.MediaDataSource
import com.cricketsim.BuildConfig
import com.cricketsim.R
import com.cricketsim.persistence.CrashGuard
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Reads the app's bundled audio out of ONE opaque, encrypted resource
 * (R.raw.audio_pack) instead of shipping separately named, directly
 * playable files. tools/fetch_audio.sh builds that resource: it downloads
 * every recording and commentary clip, concatenates them behind a small
 * JSON index (name -> offset/length, prefixed with its own 4-byte
 * big-endian length), and encrypts the whole thing with AES-256-CBC using
 * the key/IV below (no salt, no key-derivation function — deliberately
 * the simplest possible scheme, with no room for the two sides to derive
 * different bytes, matched exactly by that script's own
 * `openssl enc -aes-256-cbc -K ... -iv ... -nosalt`).
 *
 * MEMORY (patch 162). The pack is about 80 MB. It used to be read whole into memory, decrypted into a second 80 MB array and copied into a
 * third (about 240 MB at the peak, 80 MB kept for good), which is more than the app's heap on a 32-bit phone with little memory: the game
 * died a few seconds after opening (an OutOfMemoryError, which the old `catch (e: Exception)` did not catch). Now NOTHING big is ever held:
 *  1. Normally a clip is read in place, straight out of the APK, and only its own few blocks are decrypted. AES-CBC allows this: a block is
 *     decrypted from the ciphertext block before it, so any clip can be read without touching the rest. That needs the resource stored
 *     uncompressed in the APK (app/build.gradle.kts: androidResources.noCompress "bin").
 *  2. If the resource cannot be opened that way (it is stored compressed), the pack is decrypted ONCE, as a stream, into a file in the app's
 *     own storage (pack_<install time>.dec) and clips are read from that file. The stream is never held in memory either.
 * Either way, [bytesFor] returns just one clip's bytes, and any failure (including running out of memory) is "this clip is not bundled", which
 * every caller already treats as a normal case (a synthesized sound or a download).
 *
 * ⚠️ HONEST LIMITS — read this before assuming this "secures" the audio:
 * - This stops a CASUAL `unzip app.apk`, `adb pull`, or a generic
 *   APK-asset-scraping tool from handing someone a folder of playable MP3
 *   files, which is what shipping them individually named (as this
 *   project briefly did — see PORTING_NOTES.md) would otherwise do.
 * - It does NOT stop a MOTIVATED person. The key must ship inside the app
 *   to decrypt on-device, so anyone who decompiles the APK (a routine,
 *   well-tooled process) can recover it. This is a real limit of ANY
 *   on-device asset protection, on any platform — not a flaw specific to
 *   this implementation.
 * - Because this project's repository is PUBLIC on GitHub, the default key
 *   below is also sitting in plain text in tools/fetch_audio.sh's own
 *   history: anyone can read it there without ever touching the APK.
 *   Packing still removes the "just unzip it" case, but does not provide
 *   real secrecy while the key ships this way.
 * - The genuinely stronger option: move KEY_HEX/IV_HEX out of the
 *   repository into a GitHub Actions secret used only at CI time (never
 *   committed), and pass the matching values into the Android build as
 *   `-PaudioPackKeyHex=... -PaudioPackIvHex=...` — already wired up in
 *   app/build.gradle.kts, which reads exactly those two Gradle properties
 *   into BuildConfig.AUDIO_PACK_KEY_HEX / AUDIO_PACK_IV_HEX and only falls
 *   back to the committed constants when they are not supplied. Doing
 *   that closes the "read it straight off GitHub" hole; APK decompilation
 *   remains the residual, unavoidable risk either way.
 */
object AudioPack {

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
        ((Character.digit(hex[i * 2], 16) shl 4) + Character.digit(hex[i * 2 + 1], 16)).toByte()
    }

    private val secretKey by lazy { SecretKeySpec(hexToBytes(BuildConfig.AUDIO_PACK_KEY_HEX), "AES") }
    private val ivBytes by lazy { hexToBytes(BuildConfig.AUDIO_PACK_IV_HEX) }
    private val ivSpec by lazy { IvParameterSpec(ivBytes) }

    /** Where the decrypted bytes of the pack can be read from, by position (the position in the decrypted data, header and index included). */
    private abstract class Source {
        abstract fun read(start: Long, length: Int): ByteArray
    }

    /** Reads straight out of the encrypted resource inside the APK, decrypting only the blocks a read needs. */
    private class EncryptedSource(afd: AssetFileDescriptor, private val key: SecretKeySpec, private val iv: ByteArray) : Source() {
        // Patch 412: this reader owns its descriptor instead of borrowing the one the AssetFileDescriptor holds.
        //
        // It used to keep the AssetFileDescriptor itself in a field, and read the descriptor out of it in three property
        // initialisers and nowhere else. A private field read only while the object is being built is exactly what a shrinker
        // removes, and once it went, nothing held the AssetFileDescriptor: Android closes the descriptor in that object's
        // finaliser, and from the next collection every read through the channel below threw. The index had already been read
        // by then, so the pack looked healthy while every clip after it failed. A duplicate is ours, it is closed by us, and
        // no shrinker decision can reach it.
        private val own: ParcelFileDescriptor = afd.parcelFileDescriptor.dup()
        private val channel: FileChannel = FileInputStream(own.fileDescriptor).channel
        private val base: Long = afd.startOffset
        // The length of the resource inside the APK (guarded in case a file descriptor does not know it).
        private val total: Long = if (afd.length >= 0) afd.length else Long.MAX_VALUE

        /** Patch 412: what the problem report shows if a read ever fails again: which descriptor, and whether it is still open. */
        fun state(): String = "descriptor " + own.fd + ", open=" + channel.isOpen

        override fun read(start: Long, length: Int): ByteArray {
            if (length == 0) return ByteArray(0)
            val firstBlock = start / 16
            val lastBlock = (start + length - 1) / 16
            // The block before the first one wanted is its IV (the real IV for block 0).
            val readFromBlock = if (firstBlock == 0L) 0L else firstBlock - 1
            val readBytes = ((lastBlock - readFromBlock + 1) * 16).toInt()
            if (readFromBlock * 16 + readBytes > total) throw IllegalArgumentException("read past the end of the pack")
            val buffer = ByteBuffer.allocate(readBytes)
            var position = base + readFromBlock * 16
            while (buffer.hasRemaining()) {
                val n = channel.read(buffer, position)
                if (n <= 0) throw java.io.EOFException()
                position += n
            }
            val data = buffer.array()
            val blockIv: ByteArray
            val cipherStart: Int
            if (firstBlock == 0L) {
                blockIv = iv
                cipherStart = 0
            } else {
                blockIv = data.copyOfRange(0, 16)
                cipherStart = 16
            }
            val cipher = Cipher.getInstance("AES/CBC/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(blockIv))
            val plain = cipher.doFinal(data, cipherStart, data.size - cipherStart)
            val skip = (start - firstBlock * 16).toInt()
            return plain.copyOfRange(skip, skip + length)
        }
    }

    /** Reads from the decrypted copy of the pack kept in the app's own storage (the fallback). */
    private class PlainSource(private val file: RandomAccessFile) : Source() {
        @Synchronized
        override fun read(start: Long, length: Int): ByteArray {
            file.seek(start)
            val out = ByteArray(length)
            file.readFully(out)
            return out
        }
    }

    // `index` maps a name (e.g. "crowd_ambience.mp3", "dot_1_excited.mp3",
    // matching RecordedAsset.fileName / a commentary clip's own file name)
    // to its [offset, length] within the payload, which starts at `payloadStart`.
    // Everything stays empty, rather than throwing, if the resource is missing,
    // the key doesn't match, or the pack is corrupt — every caller already treats
    // "this asset isn't bundled" as a normal case and falls back to a synthesized
    // sound or a network download, so a failure here must never crash the app.
    @Volatile private var source: Source? = null
    @Volatile private var payloadStart: Long = 0L
    @Volatile private var index: Map<String, IntArray> = emptyMap()
    @Volatile private var attempted = false
    // Patch 407: what happened when the pack was opened, kept so the problem report can say it in one line. A release
    // build reads no commentary at all offline while a debug build reads it, and nothing in the code names which step
    // fails; these three values turn that from inference into a fact the next time the app is installed.
    @Volatile private var failure: String? = null
    @Volatile private var lastResId = 0
    @Volatile private var lastIndexLength = -1L
    // Patch 408: why opening it failed, in the words of the failure itself. The two ways in both swallow their exception and
    // return null, so without this the report could only say "could not be opened or decrypted", which names no step.
    @Volatile private var openFailure: String? = null

    /** One line about a way in that failed: which way, and what the failure called itself. */
    private fun noteOpenFailure(where: String, e: Throwable) {
        val line = where + ": " + e.javaClass.name + ": " + (e.message ?: "no message")
        val was = openFailure
        openFailure = if (was == null) line else was + " | " + line
    }

    /** Normal case: the resource is stored uncompressed in the APK, so it can be read in place. */
    private fun openInPlace(app: Context, resId: Int): Source? = try {
        val source = EncryptedSource(app.resources.openRawResourceFd(resId), secretKey, ivBytes)
        // Patch 412: the descriptor this reader owns, written down once, so a future report can show a closed one rather
        // than a bare exception that names nothing.
        CrashGuard.recordAudioNote(app, "pack opened, " + source.state())
        source
    } catch (e: Throwable) {
        // Patch 408: the most likely release-only failure lives here, and it used to say nothing at all.
        noteOpenFailure("opening it in place", e)
        null
    }

    /** Fallback: decrypt the pack once, as a stream, into a file in the app's storage, and read clips from that. */
    private fun openViaCacheFile(app: Context, resId: Int): Source? {
        return try {
            val dir = File(app.filesDir, "audio")
            dir.mkdirs()
            val stamp = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            val decrypted = File(dir, "pack_$stamp.dec")
            if (!decrypted.exists()) {
                dir.listFiles()?.filter { it.name.startsWith("pack_") }?.forEach { it.delete() }
                val temp = File(dir, "pack_$stamp.part")
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, secretKey, ivSpec)
                app.resources.openRawResource(resId).use { raw ->
                    CipherInputStream(raw, cipher).use { plain ->
                        FileOutputStream(temp).use { out -> plain.copyTo(out, 64 * 1024) }
                    }
                }
                if (!temp.renameTo(decrypted)) throw IllegalStateException("the decrypted copy could not be renamed into place")
            }
            PlainSource(RandomAccessFile(decrypted, "r"))
        } catch (e: Throwable) {
            noteOpenFailure("decrypting it to the app's own storage", e)
            null
        }
    }

    /**
     * Patch 375: the pack's own resource id, named in code.
     *
     * Until now the pack was only ever looked up by name, through getIdentifier("audio_pack", "raw", ...), which neither
     * R8 nor the resource shrinker can see as a use of the resource. res/raw/keep.xml was the only thing standing between
     * the pack and the shrinker, and it did not stand: the first signed release APK came out well under 80 MB with no pack
     * in it, and every sound fell back to the synthesised stand-in. A plain reference to R.raw.audio_pack is a use the
     * shrinker can see, so the pack is kept whatever happens to the keep rule. The name lookup stays as the fallback, so a
     * build that names the resource differently still finds it.
     */
    private fun audioPackResourceId(app: Context): Int {
        val named = R.raw.audio_pack
        if (named != 0) return named
        return app.resources.getIdentifier("audio_pack", "raw", app.packageName)
    }

    private fun ensureLoaded(context: Context) {
        if (attempted) return
        synchronized(this) {
            if (attempted) return
            attempted = true
            // Patch 315: every way this can fail is recorded, because a pack that does not load is the difference
            // between the bundled crowd and commentary and the synthesised stand-in, and until now every reason for
            // it was swallowed here. Nothing that is played changes: the index is still left empty on every failure,
            // so every lookup still misses exactly as it did before.
            var resIdTried = 0
            var indexLengthSeen = -1L
            try {
                val app = context.applicationContext
                resIdTried = audioPackResourceId(app)
                if (resIdTried == 0) {
                    recordPackFailure(context, "the pack is not in this build: the resource id was 0", resIdTried, indexLengthSeen)
                    return
                }
                val opened = openInPlace(app, resIdTried) ?: openViaCacheFile(app, resIdTried)
                if (opened == null) {
                    // Patch 408: both ways in, and what each one said when it failed.
                    recordPackFailure(
                        context,
                        "the pack could not be opened or decrypted (" + (openFailure ?: "neither way in said why") + ")",
                        resIdTried, indexLengthSeen
                    )
                    return
                }
                indexLengthSeen = ByteBuffer.wrap(opened.read(0, 4)).int.toLong()
                val indexLength = indexLengthSeen.toInt()
                // A wrong key or a corrupt pack decrypts to nonsense: no usable index.
                if (indexLength <= 0 || indexLength > 64 * 1024 * 1024) {
                    recordPackFailure(context, "the index length was not usable", resIdTried, indexLengthSeen)
                    return
                }
                val obj = JSONObject(String(opened.read(4, indexLength), Charsets.UTF_8))
                val map = HashMap<String, IntArray>()
                obj.keys().forEach { key ->
                    val entry = obj.getJSONObject(key)
                    map[key] = intArrayOf(entry.getInt("offset"), entry.getInt("length"))
                }
                index = map
                payloadStart = 4L + indexLength
                source = opened
            } catch (e: Throwable) {
                // Missing resource, wrong key, a corrupt pack, or no memory: leave the
                // index empty, so every lookup below simply misses.
                // Patch 315: and say which of those it was, in the report Settings shows.
                recordPackFailure(context, e.javaClass.name + ": " + (e.message ?: "no message"), resIdTried, indexLengthSeen)
            }
        }
    }

    /**
     * Patch 315: one line about a pack that would not load, put where Settings > Problem report can show and share it.
     * It must never throw: it is called from the middle of a failure that has already happened.
     */
    private fun recordPackFailure(context: Context, why: String, resId: Int, indexLength: Long) {
        // Patch 407: kept in memory as well as written to the report file, so the crash report can carry it even if the
        // file could not be written. This is the only place a failure is recorded, so it cannot miss one.
        failure = why
        lastResId = resId
        lastIndexLength = indexLength
        runCatching {
            CrashGuard.recordAudioPack(
                context,
                "Audio pack did not load. Reason: " + why + ". Resource id: " + resId + ". Index length: " + indexLength + "."
            )
        }
    }

    /**
     * The decrypted bytes for one bundled file, by its exact name (a
     * recording's own file name, e.g. "crowd_ambience.mp3"; a commentary
     * clip's file name, e.g. "dot_1_excited.mp3"). Null if the pack isn't
     * usable, or simply doesn't contain that name (the 30 clips never
     * generated on the web app, in particular).
     */
    // Patch 410: only the newest read failure is worth writing again and again; a sound played on every ball would
    // otherwise write the same line to storage hundreds of times a match.
    @Volatile private var lastReadFailure: String? = null

    private fun noteReadFailure(context: Context, name: String, e: Throwable, state: String? = null) {
        val line = name + ": " + e.javaClass.name + ": " + (e.message ?: "no message") + (if (state != null) " (" + state + ")" else "")
        if (line == lastReadFailure) return
        lastReadFailure = line
        CrashGuard.recordAudioNote(context, "could not read " + line)
    }

    fun bytesFor(context: Context, name: String): ByteArray? {
        ensureLoaded(context)
        val src = source ?: return null
        val (offset, length) = index[name] ?: return null
        if (offset < 0 || length < 0) return null
        return try {
            src.read(payloadStart + offset, length)
        } catch (e: Throwable) {
            // Patch 410: a read that fails inside a pack that loaded leaves no trace anywhere, and it is the one thing
            // that would make a sound fall back to the network while the report says the pack is fine.
            noteReadFailure(context, name, e, (src as? EncryptedSource)?.state())
            null
        }
    }

    /**
     * Patch 404: one plain sentence saying which audio this app is carrying, for the problem report.
     *
     * It used to be a line in Settings, and it was noise there: a player has no use for a fingerprint. Whoever reads a problem
     * report does, because it is the one line that tells a stale pack from a fixed one, which is the question that took a day
     * to answer by hand when the game was playing old voices.
     *
     * The clip count comes from the pack that is actually loaded; the fingerprint and the date are stamped into the build from
     * the pack file and from the line tools/fetch_audio.sh writes when it builds one.
     */
    fun stampForReport(): String {
        val clips = index.size
        val sha = BuildConfig.AUDIO_PACK_SHA
        val built = BuildConfig.AUDIO_PACK_BUILT
        // Deliberately does NOT open the pack. Opening it can mean decrypting 80 MB to the phone's storage, and this is read
        // while a screen is being drawn or a crash is being written: the count is only known once the game has loaded the pack
        // for its own reasons, and saying so plainly is better than guessing at one.
        // Patch 407: the same line now says whether the pack was actually read, and if it was not, why not. Two facts that used
        // to be separate questions, in the one place a problem is read: which pack this build carries, and whether this phone
        // could open it.
        val state = when {
            clips > 0 -> "It was read, " + clips + " clips."
            attempted -> "It was not read, because " + (failure ?: "no reason was recorded") +
                ". Resource id " + lastResId + ", index length " + lastIndexLength + "."
            else -> "It had not been read yet when this report was written."
        }
        // Patch 413: the part that means something comes first and the fingerprint last, so the line can be heard once and
        // understood, and the one piece of hex in it sits at the end where it can be ignored.
        return "Audio pack. " + state + " Built on " + built + ". Fingerprint " + sha + "."
    }

    /**
     * Patch 413: the same line, after actually trying to open the pack.
     *
     * The line above deliberately does not open the pack: it is read while a screen is drawn or a crash is written, and
     * opening can mean decrypting 80 MB. So a player who has not played yet, or whose pack failed before anything asked
     * for a sound, was told "It had not been read yet" and had no way to get past that sentence. This is the way: the
     * button in Settings calls this, the pack is opened for real, and the answer is a fact rather than a promise.
     *
     * Call it off the main thread. It can decrypt the whole pack the first time, and that on the main thread freezes
     * TalkBack. Opening is once-only (ensureLoaded), so this costs nothing after the first call.
     */
    fun checkNow(context: Context): String {
        runCatching { ensureLoaded(context) }
        return stampForReport()
    }
}

/**
 * Lets MediaPlayer stream straight from a decrypted in-memory buffer, so a
 * looping bed or a commentary clip never needs a plaintext temp file on
 * disk at all — only SoundPool's one-shots do (see SoundEngine.kt), because
 * SoundPool has no in-memory-buffer API of its own.
 */
class ByteArrayMediaDataSource(private val data: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= data.size) return -1
        val length = minOf(size, (data.size - position).toInt())
        System.arraycopy(data, position.toInt(), buffer, offset, length)
        return length
    }

    override fun getSize(): Long = data.size.toLong()

    override fun close() {}
}
