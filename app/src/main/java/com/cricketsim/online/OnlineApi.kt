package com.cricketsim.online

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Online mode (patch 196): where the game server is. The server is free hosting that sleeps when idle; the first call
 * after a quiet time can take about 20 seconds.
 *
 * Patch 361: the address is no longer fixed in the APK alone. [BAKED_URL] is still the last resort, and [baseUrl] is
 * what every call uses. ServerAddress reads a one line file in the game's repository at each start and, if it holds an
 * address that passes its checks, sets [baseUrl] to it and remembers it on the phone. Nothing here waits for that.
 */
object OnlineConfig {
    /** The address that ships in the APK, used when nothing better has been read. */
    const val BAKED_URL = "https://cricket-hello.onrender.com"

    /** The address every call uses. Never empty: it starts as the baked one and only ever changes to another https address. */
    @Volatile var baseUrl: String = BAKED_URL
        private set

    /** True when [baseUrl] came from the game's file rather than from the APK. */
    @Volatile var fromFile: Boolean = false
        private set

    /** True when an address from the file could not be reached and the built-in one took over for this session. */
    @Volatile var fellBack: Boolean = false
        private set

    /** Put an address in use. A fresh start always passes the baked one first, which clears any fallback. */
    fun use(url: String, fromTheFile: Boolean) {
        baseUrl = url
        fromFile = fromTheFile
        if (!fromTheFile) fellBack = false
    }

    /** The file's address did not answer: the built-in one is used from here, and the hub says so in words. */
    fun fallBackToBaked() {
        baseUrl = BAKED_URL
        fellBack = true
    }
}

/** The answer to one call: [ok] is true only for a successful answer; otherwise [error] is a short code and [message] words the player can be told. */
class ApiResult(val ok: Boolean, val status: Int, val json: JsonObject?, val error: String, val message: String)

/** The answer to one download: the bytes, or words saying why there are none. */
class Downloaded(val ok: Boolean, val bytes: ByteArray?, val contentType: String, val message: String)

fun JsonObject.str(key: String): String? =
    if (has(key) && !get(key).isJsonNull) runCatching { get(key).asString }.getOrNull() else null

fun JsonObject.int(key: String): Int? =
    if (has(key) && !get(key).isJsonNull) runCatching { get(key).asInt }.getOrNull() else null

fun JsonObject.long(key: String): Long? =
    if (has(key) && !get(key).isJsonNull) runCatching { get(key).asLong }.getOrNull() else null

fun JsonObject.dbl(key: String): Double? =
    if (has(key) && !get(key).isJsonNull) runCatching { get(key).asDouble }.getOrNull() else null

fun JsonObject.bool(key: String): Boolean? =
    if (has(key) && !get(key).isJsonNull) runCatching { get(key).asBoolean }.getOrNull() else null

fun JsonObject.obj(key: String): JsonObject? =
    if (has(key) && get(key).isJsonObject) getAsJsonObject(key) else null

fun JsonObject.arr(key: String): JsonArray? =
    if (has(key) && get(key).isJsonArray) getAsJsonArray(key) else null

/** The objects of a JSON array (anything that is not an object is skipped). */
fun JsonArray?.objects(): List<JsonObject> =
    if (this == null) emptyList() else this.filter { it.isJsonObject }.map { it.asJsonObject }

/** Talks to the game server. One call at a time per coroutine; nothing is kept between calls except the sign-in token. */
object OnlineApi {
    private val gson = Gson()

    @Volatile var token: String? = null

    /** Tells the server to forget a token (the phone has already forgotten it). The answer does not matter. */
    suspend fun signOutRequest(oldToken: String) {
        call("POST", "/api/logout", emptyMap(), 15_000, oldToken)
    }

    suspend fun call(method: String, path: String, body: Map<String, Any?>? = null, timeoutMs: Int = 45_000, tokenOverride: String? = null): ApiResult = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val c = URL(OnlineConfig.baseUrl + path).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("Accept", "application/json")
            val t = tokenOverride ?: token
            if (t != null) c.setRequestProperty("Authorization", "Bearer $t")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(gson.toJson(body).toByteArray(Charsets.UTF_8)) }
            }
            val status = c.responseCode
            val stream = if (status in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json: JsonObject? = try { gson.fromJson(text, JsonObject::class.java) } catch (e: Exception) { null }
            val ok = status in 200..299 && json?.bool("ok") != false
            ApiResult(
                ok, status, json,
                json?.str("error") ?: (if (ok) "" else "http_$status"),
                // Patch 356: a status code is nothing a blind player can act on, and it is what he heard when a request was refused. The number is still
                // in the error name above ("http_$status") for the log; the words he hears say what he can do.
                json?.str("message") ?: (if (ok) "" else "The server could not take that. Try again in a moment.")
            )
        } catch (e: Exception) {
            // Patch 361: an address from the game's file that cannot be reached costs one attempt, not online play.
            // The built-in address is used from here for the rest of the session, and the hub says so in words. A
            // server that answers but refuses is a different matter and is left to the words it sent.
            if (OnlineConfig.fromFile && !OnlineConfig.fellBack) {
                OnlineConfig.fallBackToBaked()
                return@withContext call(method, path, body, timeoutMs, tokenOverride)
            }
            ApiResult(false, 0, null, "network", "Could not reach the server. Check your connection and try again.")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Patch 393: sends a recording as the body of a POST, rather than as JSON.
     *
     * Only a voice notice uses this, and it is deliberately separate from [call] instead of teaching that one to send bytes:
     * every other request in the game is a small piece of JSON, and a second way of building one is not worth the risk of
     * disturbing the one that works. The error handling is the same, including falling back to the built-in address once.
     */
    suspend fun upload(path: String, bytes: ByteArray, contentType: String, timeoutMs: Int = 90_000): ApiResult = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val c = URL(OnlineConfig.baseUrl + path).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "POST"
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.doOutput = true
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Content-Type", contentType)
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            val status = c.responseCode
            val stream = if (status in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json: JsonObject? = try { gson.fromJson(text, JsonObject::class.java) } catch (e: Exception) { null }
            val ok = status in 200..299 && json?.bool("ok") != false
            ApiResult(
                ok, status, json,
                json?.str("error") ?: (if (ok) "" else "http_$status"),
                json?.str("message") ?: (if (ok) "" else "The server could not take that. Try again in a moment.")
            )
        } catch (e: Exception) {
            if (OnlineConfig.fromFile && !OnlineConfig.fellBack) {
                OnlineConfig.fallBackToBaked()
                return@withContext upload(path, bytes, contentType, timeoutMs)
            }
            ApiResult(false, 0, null, "network", "Could not reach the server. Check your connection and try again.")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Patch 394: fetches bytes from the server rather than JSON.
     *
     * One thing uses it: a notice's recording, which is a small audio file rather than an answer. Kept apart from [call] for
     * the same reason as [upload], so the request that every other screen depends on is not disturbed. The same fallback to
     * the built-in address applies.
     */
    suspend fun download(path: String, timeoutMs: Int = 90_000): Downloaded = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val c = URL(OnlineConfig.baseUrl + path).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "GET"
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("Accept", "audio/*,application/octet-stream")
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            val status = c.responseCode
            if (status !in 200..299) {
                val text = c.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                val json: JsonObject? = try { gson.fromJson(text, JsonObject::class.java) } catch (e: Exception) { null }
                return@withContext Downloaded(
                    false, null, "",
                    json?.str("message") ?: "That recording is not there any more."
                )
            }
            val bytes = c.inputStream.use { it.readBytes() }
            Downloaded(true, bytes, c.contentType ?: "audio/mp4", "")
        } catch (e: Exception) {
            if (OnlineConfig.fromFile && !OnlineConfig.fellBack) {
                OnlineConfig.fallBackToBaked()
                return@withContext download(path, timeoutMs)
            }
            Downloaded(false, null, "", "Could not reach the server. Check your connection and try again.")
        } finally {
            conn?.disconnect()
        }
    }
}
