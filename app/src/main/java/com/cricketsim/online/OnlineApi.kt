package com.cricketsim.online

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
/**
 * Patch 514: [waking] is true when the answer did not come from the game server at all, which is what a server that is
 * still starting up looks like from here. It is the one thing [OnlineApi.call] needs in order to wait and try again
 * rather than hand the player an error.
 */
class ApiResult(val ok: Boolean, val status: Int, val json: JsonObject?, val error: String, val message: String, val waking: Boolean = false)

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

    /**
     * Patch 514: a server that is starting up is not a failure.
     *
     * The free server sleeps when nobody has used it, and the first person to knock after a quiet spell waits for it to
     * come back. While it is coming back, the platform in front of it answers with its own page rather than with anything
     * this game's server wrote: that page is not JSON, so [notFromServer] sees it for what it is. Before this, that answer
     * reached the player as "The server could not take that. Try again in a moment.", and trying again in a moment was
     * exactly what it needed - but he had to work that out for himself, and the app looked broken until he did.
     *
     * Now the wait is the app's job. The words are said once, the same call is tried again a few times, and the whole
     * thing is bounded by [WAKE_TOTAL_MS], so a server that is really down still ends in an honest refusal instead of a
     * screen that never answers.
     */
    private const val WAKE_TOTAL_MS = 60_000L
    private const val WAKE_FIRST_WAIT_MS = 3_000L
    private const val WAKE_MAX_WAIT_MS = 10_000L
    private const val WAKE_ATTEMPT_TIMEOUT_MS = 20_000
    private const val WAKE_SAY_AGAIN_MS = 45_000L
    private const val WAKE_WORDS = "The server is waking up. Waiting for it."

    /**
     * Patch 514: set once by the online screens, so a wait can be said out loud. A plain object like this one has no way
     * to speak by itself; the online flow has the one GameServices that does, and hands it in when it starts.
     */
    @Volatile var say: ((String) -> Unit)? = null

    /** Patch 514: when [say] last spoke, so a screen that polls does not say the same sentence every few seconds. */
    @Volatile private var saidAt: Long = 0L

    /**
     * Patch 514: true when the answer did not come from the game server.
     *
     * Every refusal the server itself sends carries a message, so a 5xx with no JSON in it came from the platform in
     * front of the server rather than from the game, and that is what a server that is still starting looks like.
     */
    private fun notFromServer(status: Int, json: JsonObject?): Boolean = json == null && status >= 500

    /**
     * Patch 514: the other shape of the same thing - a connection that could not be made, or an answer that never came.
     * A name that does not resolve is not this: that is the phone's own connection, and it is reported as it always was.
     */
    private fun notAnswering(e: Exception): Boolean =
        e is java.net.SocketTimeoutException || e is java.net.SocketException || e is java.io.EOFException

    /** Patch 514: says the wait once, and not again for [WAKE_SAY_AGAIN_MS], on the main thread, where announcements belong. */
    private suspend fun sayWaking() {
        val speaker = say ?: return
        val now = System.currentTimeMillis()
        if (now - saidAt < WAKE_SAY_AGAIN_MS) return
        saidAt = now
        runCatching { withContext(Dispatchers.Main) { speaker(WAKE_WORDS) } }
    }

    /**
     * Patch 514: every JSON call goes through here, and here is where a server that is starting up is waited for.
     *
     * The first attempt is exactly what it always was. Only an answer that did not come from the server at all, or no
     * answer at all, is tried again; anything the server itself says - a wrong password, a username already taken, a
     * refusal of any kind - is handed straight back and never repeated, because a second try would only say it again.
     */
    suspend fun call(method: String, path: String, body: Map<String, Any?>? = null, timeoutMs: Int = 45_000, tokenOverride: String? = null): ApiResult {
        var result = callOnce(method, path, body, timeoutMs, tokenOverride)
        if (!result.waking) return result
        sayWaking()
        val giveUpAt = System.currentTimeMillis() + WAKE_TOTAL_MS
        var wait = WAKE_FIRST_WAIT_MS
        while (true) {
            val left = giveUpAt - System.currentTimeMillis()
            if (left < 1_000L) {
                return ApiResult(false, result.status, null, result.error, "The server is not answering yet. Try again in a moment.")
            }
            delay(minOf(wait, left))
            result = callOnce(method, path, body, minOf(timeoutMs, WAKE_ATTEMPT_TIMEOUT_MS), tokenOverride)
            if (!result.waking) return result
            wait = minOf(wait * 2, WAKE_MAX_WAIT_MS)
        }
    }

    /** Patch 514: one attempt, unchanged from before except that it now says whether the answer came from the server. */
    private suspend fun callOnce(method: String, path: String, body: Map<String, Any?>? = null, timeoutMs: Int = 45_000, tokenOverride: String? = null): ApiResult = withContext(Dispatchers.IO) {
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
                json?.str("message") ?: (if (ok) "" else "The server could not take that. Try again in a moment."),
                // Patch 514: whether this answer came from the game server or from the platform in front of it.
                waking = notFromServer(status, json)
            )
        } catch (e: Exception) {
            // Patch 361: an address from the game's file that cannot be reached costs one attempt, not online play.
            // The built-in address is used from here for the rest of the session, and the hub says so in words. A
            // server that answers but refuses is a different matter and is left to the words it sent.
            if (OnlineConfig.fromFile && !OnlineConfig.fellBack) {
                OnlineConfig.fallBackToBaked()
                return@withContext callOnce(method, path, body, timeoutMs, tokenOverride)
            }
            // Patch 514: a server that is starting up can also refuse the connection or say nothing at all, and that is
            // waited for the same way as its platform's page. A phone with no connection at all is not: that is reported
            // here, at once, in the words it always used.
            ApiResult(false, 0, null, "network", "Could not reach the server. Check your connection and try again.", waking = notAnswering(e))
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

    /**
     * Patch 518: one timed call, for the ping. The phone's own clock around a request to the match server, in whole milliseconds.
     *
     * It is deliberately not [call]. A ping is a measurement, so it must not wait for a sleeping server (that wait would be measured as the line), it
     * must not be retried by the shared wake logic (the retry would be measured too), and it must not speak. One attempt, timed, and null when the
     * attempt did not come back at all.
     */
    suspend fun pingOnce(timeoutMs: Int): Int? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val c = URL(OnlineConfig.baseUrl + "/api/ping").openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "GET"
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("Accept", "application/json")
            token?.let { c.setRequestProperty("Authorization", "Bearer " + it) }
            val started = System.nanoTime()
            val status = c.responseCode
            c.inputStream?.use { it.readBytes() }
            val ms = ((System.nanoTime() - started) / 1_000_000L).toInt()
            if (status in 200..299) ms else null
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
