package com.cricketsim.audio

import android.content.Context
import com.cricketsim.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Patch 532: the Hindi commentary, as a second pack beside the bundled English one.
 *
 * WHY A SECOND PACK AT ALL. The English pack ships inside the APK and is about 100 MB. The Hindi set is the same 665
 * clips again, near 7.5 MB at 24 kHz mono Opus, and putting it in the APK would make every download bigger for every
 * player, including the ones who never switch the commentary to Hindi. So it is downloaded once, kept on the phone, and
 * read exactly like the bundled pack: same container, same clip names, a different key.
 *
 * WHERE IT LIVES, AND WHY NOT filesDir/audio. [AudioPack]'s fallback decrypts the bundled pack into filesDir/audio and,
 * before it writes, deletes every file in that directory whose name begins with "pack_". A Hindi pack stored there under
 * a "pack_" name would be deleted by an unrelated decrypt of the English pack, and nothing would say why. So this pack
 * has its own directory, filesDir/packs/hindi, and nothing in it is ever named pack_*. No existing code lists that
 * directory, which is the point.
 *
 * ITS OWN VERSION, NOT THE APK'S. [AudioPack]'s decrypted copy is named after the APK's lastUpdateTime, so every update
 * of the app throws it away. That is right for a pack that ships inside the APK and wrong for a downloaded one: a new
 * APK must not cause a re-download, and a new pack must be taken even when the APK has not changed. So the version is a
 * number this pack carries inside itself, recorded in preferences when it is installed, and compared only with the
 * version the download manifest offers. Nothing here reads lastUpdateTime or BuildConfig.VERSION_CODE.
 *
 * THE KEY IS A SPEED BUMP, NOT SECRECY, and the same is true of the bundled pack's key. It is checked into a public
 * repository, so anyone who reads the code can open either pack. What it does buy is that the audio is not lying around
 * as playable files for a casual unzip or an adb pull, and separate keys mean one pack can be re-keyed without touching
 * the other. It is not protection and must not be described as any.
 */
object HindiPack {

    /** Where the pack lives, relative to the app's own files directory. Never filesDir/audio: see the doc comment. */
    const val DIRECTORY = "packs/hindi"

    private const val PREFS = "hindi_pack"
    private const val KEY_VERSION = "version"
    private const val KEY_SHA = "sha"
    private const val CHUNK = 64 * 1024
    private const val INDEX_LIMIT = 64 * 1024 * 1024
    private const val RESERVED = arrayOf("pack", "version", "built", "sha")

    @Volatile private var loaded = false
    @Volatile private var index: Map<String, IntArray> = emptyMap()
    @Volatile private var payloadStart: Long = 0L
    @Volatile private var file: RandomAccessFile? = null
    @Volatile private var failure: String? = null

    fun dir(context: Context): File = File(context.applicationContext.filesDir, DIRECTORY)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The version installed, or 0 when there is none. Compared only with the manifest's version. */
    fun installedVersion(context: Context): Int = prefs(context).getInt(KEY_VERSION, 0)

    /** The sha256 of the installed pack, as recorded at install time. Empty when there is none. */
    fun installedSha(context: Context): String = prefs(context).getString(KEY_SHA, "") ?: ""

    /** One line for the problem report: which pack is in use, and what went wrong if nothing is. */
    fun stampForReport(context: Context): String {
        ensureLoaded(context)
        val v = installedVersion(context)
        if (v == 0) return "Hindi pack: none installed."
        val why = failure
        return if (why == null) "Hindi pack: version " + v + ", sha " + installedSha(context).take(16) + ", " + index.size + " clips."
        else "Hindi pack: version " + v + " installed but not readable: " + why
    }

    /** The encrypted pack in use: the file named for the installed version, or the newest one present. */
    fun packFile(context: Context): File? {
        val d = dir(context)
        val named = File(d, "hindi_" + installedVersion(context) + ".bin")
        if (named.isFile && named.length() > 0L) return named
        return d.listFiles()
            ?.filter { it.isFile && it.name.startsWith("hindi_") && it.name.endsWith(".bin") && it.length() > 0L }
            ?.maxByOrNull { it.name }
    }

    private fun decryptedFile(context: Context, version: Int): File = File(dir(context), "hindi_" + version + ".dec")

    private fun secretKey(): SecretKeySpec {
        val hex = BuildConfig.HINDI_PACK_KEY_HEX
        return SecretKeySpec(hexToBytes(hex), "AES")
    }

    private fun ivSpec(): IvParameterSpec = IvParameterSpec(hexToBytes(BuildConfig.HINDI_PACK_IV_HEX))

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        val out = ByteArray(clean.length / 2)
        var i = 0
        while (i < out.size) {
            out[i] = ((Character.digit(clean[i * 2], 16) shl 4) + Character.digit(clean[i * 2 + 1], 16)).toByte()
            i++
        }
        return out
    }

    /** Reads the 4-byte index length and the JSON index out of a decrypted pack. Throws if it is not one. */
    private fun openIndex(plain: File): Pair<Map<String, IntArray>, Long> {
        RandomAccessFile(plain, "r").use { raf ->
            val head = ByteArray(4)
            raf.readFully(head)
            val indexLength = ByteBuffer.wrap(head).int
            if (indexLength <= 0 || indexLength > INDEX_LIMIT) {
                throw IllegalStateException("the index length was not usable: " + indexLength)
            }
            val bytes = ByteArray(indexLength)
            raf.readFully(bytes)
            val obj = JSONObject(String(bytes, Charsets.UTF_8))
            val map = HashMap<String, IntArray>()
            obj.keys().forEach { key ->
                if (RESERVED.contains(key)) return@forEach
                val entry = obj.getJSONObject(key)
                map[key] = intArrayOf(entry.getInt("offset"), entry.getInt("length"))
            }
            return Pair(map, 4L + indexLength)
        }
    }

    /** Decrypts the pack to its own .dec file once, then keeps an index and an open reader for the rest of the session. */
    @Synchronized
    private fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val pack = packFile(context)
        if (pack == null) {
            failure = "no Hindi pack is installed"
            return
        }
        val version = installedVersion(context)
        val plain = decryptedFile(context, version)
        try {
            if (!plain.isFile || plain.length() == 0L) {
                dir(context).mkdirs()
                val temp = File(dir(context), plain.name + ".part")
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, secretKey(), ivSpec())
                pack.inputStream().use { raw ->
                    CipherInputStream(raw, cipher).use { stream ->
                        FileOutputStream(temp).use { out -> stream.copyTo(out, CHUNK) }
                    }
                }
                if (!temp.renameTo(plain)) {
                    temp.delete()
                    failure = "the decrypted copy could not be renamed into place"
                    return
                }
            }
            val (map, start) = openIndex(plain)
            index = map
            payloadStart = start
            file = RandomAccessFile(plain, "r")
        } catch (e: Throwable) {
            failure = e.javaClass.name + ": " + (e.message ?: "no message")
        }
    }

    /**
     * The bytes of one Hindi clip by its exact name, or null when there is no pack, the pack does not hold that name, or
     * the read fails. Every caller already treats null as "use the English pack", so a broken Hindi pack must never
     * throw: it degrades to the commentary the player already had.
     */
    /**
     * Patch 536: the same clip under the other container's name.
     *
     * The engine asks for a commentary clip by the name in the library, and those names end in .mp3 because that is what
     * the bundled English pack holds. The Hindi set ships Ogg Opus, so its files are <id>.opus. Without this the exact
     * name never matches, every lookup answers null, and the whole Hindi set is invisible while the app quietly plays
     * English: the failure would look like "the Hindi pack did nothing" rather than like a bug. So a lookup that misses
     * on the exact name tries the same id with .opus before giving up.
     */
    private fun otherContainerName(name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        return base + ".opus"
    }

    @Synchronized
    fun bytesFor(context: Context, name: String): ByteArray? {
        ensureLoaded(context)
        val reader = file ?: return null
        val entry = index[name] ?: index[otherContainerName(name)] ?: return null
        val offset = entry[0]
        val length = entry[1]
        if (offset < 0 || length <= 0) return null
        return try {
            val out = ByteArray(length)
            reader.seek(payloadStart + offset)
            reader.readFully(out)
            out
        } catch (e: Throwable) {
            failure = "could not read " + name + ": " + e.javaClass.name + ": " + (e.message ?: "no message")
            null
        }
    }

    /**
     * Installs a downloaded pack, and answers null on success or a short reason on failure.
     *
     * The order matters and is the whole point: the bytes land in incoming/, the sha256 is computed while they are being
     * written, a wrong sha deletes the file, and the pack is not moved into place until its index has been read and one
     * named clip has been found in it. A download that fails halfway leaves the pack that was already working untouched.
     */
    fun install(context: Context, input: InputStream, version: Int, expectedSha: String, proveClip: String?): String? {
        if (version <= 0) return "the pack version was not usable"
        val d = dir(context)
        if (!d.isDirectory && !d.mkdirs()) return "the pack directory could not be made"
        val incoming = File(d, "incoming")
        if (!incoming.isDirectory && !incoming.mkdirs()) return "the incoming directory could not be made"
        val part = File(incoming, "hindi_" + version + ".bin.part")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            FileOutputStream(part).use { out ->
                val buffer = ByteArray(CHUNK)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
            }
        } catch (e: Throwable) {
            part.delete()
            return "the download could not be written: " + (e.message ?: e.javaClass.name)
        }
        if (part.length() == 0L) {
            part.delete()
            return "the download was empty"
        }
        val sha = digest.digest().joinToString("") { String.format("%02x", it) }
        if (expectedSha.isNotEmpty() && !sha.equals(expectedSha, ignoreCase = true)) {
            part.delete()
            return "the file that arrived is not the pack that was promised"
        }
        // The same pack is already installed and the bytes are identical: nothing to do, and nothing to risk.
        if (version == installedVersion(context) && sha.equals(installedSha(context), ignoreCase = true) && packFile(context) != null) {
            part.delete()
            return null
        }
        // Prove it opens before it is allowed near the working pack: decrypt to a scratch file, read the index, and look
        // for the clip the caller named. A pack that fails here is deleted and the old one stays.
        val scratch = File(incoming, "proof_" + version + ".dec")
        try {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), ivSpec())
            part.inputStream().use { raw ->
                CipherInputStream(raw, cipher).use { stream ->
                    FileOutputStream(scratch).use { out -> stream.copyTo(out, CHUNK) }
                }
            }
            val (map, _) = openIndex(scratch)
            if (map.isEmpty()) throw IllegalStateException("the pack holds no clips")
            if (proveClip != null && !map.containsKey(proveClip)) {
                throw IllegalStateException("the pack does not hold " + proveClip)
            }
        } catch (e: Throwable) {
            scratch.delete()
            part.delete()
            return "the pack that arrived could not be read: " + (e.message ?: e.javaClass.name)
        }
        // Into place, then the record, then the old copies go. If the rename fails nothing has changed.
        val target = File(d, "hindi_" + version + ".bin")
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) {
            scratch.delete()
            part.delete()
            return "the pack could not be moved into place"
        }
        prefs(context).edit().putInt(KEY_VERSION, version).putString(KEY_SHA, sha).apply()
        // The reader is stale now: the next read opens the new pack.
        synchronized(this) {
            runCatching { file?.close() }
            file = null
            index = emptyMap()
            payloadStart = 0L
            loaded = false
            failure = null
        }
        dir(context).listFiles()?.forEach { old ->
            if (old.isFile && old.name != target.name && (old.name.startsWith("hindi_") || old.name.startsWith("proof_"))) {
                old.delete()
            }
        }
        scratch.delete()
        return null
    }

    /** Removes the pack and forgets it, for the Settings switch that turns the Hindi commentary off for good. */
    fun clear(context: Context) {
        synchronized(this) {
            runCatching { file?.close() }
            file = null
            index = emptyMap()
            payloadStart = 0L
            loaded = false
            failure = null
        }
        prefs(context).edit().remove(KEY_VERSION).remove(KEY_SHA).apply()
        dir(context).listFiles()?.forEach { it.delete() }
    }
}
