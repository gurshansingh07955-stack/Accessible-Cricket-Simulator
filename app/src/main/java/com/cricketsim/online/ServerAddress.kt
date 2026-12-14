package com.cricketsim.online

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Patch 361: where the game server is, without a new APK when it moves.
 *
 * The address ships in the APK as a last resort. This reads a one line file in the game's own repository, and if it
 * holds an address that passes the checks below it is used from then on and remembered on the phone, so a restart
 * with no network still knows it.
 *
 * Three rules, and they are the whole design:
 *  - A bad value must do nothing. Anything that is not one plain https address is ignored, and the address already in
 *    use stays. A typo cannot break online play.
 *  - Nothing waits for the network. The address the phone already has is put in use at once and the check runs behind
 *    it, so no screen is ever slower for this.
 *  - Who hears about it depends on who they are. [inUseLine] says which server is in use, and only the owner and admins are
 *    told it (patch 405): a player has no use for the address and nothing to do with it, so a player hears nothing, not
 *    even when the built-in address has taken over. The fallback itself is unchanged and still happens silently.
 *
 * The file is not on the game server, deliberately: the whole point is that the server may move, so the place that
 * says where it is cannot live there. It is in the repository he already owns and already edits.
 */
object ServerAddress {

    /** The fixed place the address is read from. */
    const val FILE_URL = "https://raw.githubusercontent.com/gurshansingh07955-stack/Accessible-Cricket-Simulator/main/tools/server.txt"

    private const val PREFS = "server_address"
    private const val KEY_LAST_GOOD = "last_good"
    // Patch 405: whether the last account signed in on this phone was the owner or an admin.
    private const val KEY_OPERATOR = "last_account_was_operator"
    private const val MAX_LENGTH = 200
    private const val TIMEOUT_MS = 4000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The address this phone last read from the file, or null if it has never had a good one. */
    fun stored(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return parse(prefs.getString(KEY_LAST_GOOD, null))
    }

    /**
     * Patch 405: records whether the account that just signed in on this phone is the owner or an admin.
     *
     * It is written from the server's own answer about that account, and it is overwritten every time somebody signs in,
     * so a phone that changes hands stops counting as an operator's the moment a normal account signs in on it.
     */
    fun rememberOperator(context: Context, isOperator: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_OPERATOR, isOperator).apply()
    }

    /** Patch 405: whether the last account signed in on this phone was the owner or an admin. */
    fun lastAccountWasOperator(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_OPERATOR, false)

    /**
     * One plain https address, or null. Everything else is refused: a second line, a space anywhere in it, plain http
     * (Android blocks it, so it would fail in a way he could not see), no host, a fragment, or anything long enough to
     * be a mistake rather than an address.
     */
    fun parse(body: String?): String? {
        val line = body?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: return null
        if (line.length > MAX_LENGTH) return null
        if (line.any { it.isWhitespace() }) return null
        if (!line.startsWith("https://", ignoreCase = true)) return null
        val uri = try { URI(line) } catch (e: Exception) { return null }
        if (uri.scheme?.lowercase() != "https") return null
        val host = uri.host ?: return null
        if (host.isBlank() || !host.contains('.')) return null
        if (uri.fragment != null) return null
        return line.trimEnd('/')
    }

    /** Puts the address this phone already has in use, at once, with no network. */
    fun useWhatWeHave(context: Context) {
        val saved = stored(context)
        if (saved != null) OnlineConfig.use(saved, fromTheFile = true) else OnlineConfig.use(OnlineConfig.BAKED_URL, fromTheFile = false)
    }

    /** Puts the address this phone already has in use and checks the file behind it. Returns at once. */
    fun start(context: Context) {
        useWhatWeHave(context)
        val app = context.applicationContext
        scope.launch { refresh(app) }
    }

    /** One check of the file. A failure of any kind leaves the address in use exactly as it was. */
    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        val found = parse(read(FILE_URL)) ?: return@withContext
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_GOOD, found).apply()
        OnlineConfig.use(found, fromTheFile = true)
    }

    private fun read(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "GET"
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("Accept", "text/plain")
            // The file is a few bytes. Anything that is not a plain success answer is not it.
            if (c.responseCode !in 200..299) null else c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** What the online screens say about the server, in words a player can act on. */
    fun inUseLine(): String {
        val host = runCatching { URI(OnlineConfig.baseUrl).host }.getOrNull() ?: OnlineConfig.baseUrl
        return when {
            OnlineConfig.fellBack -> "The server address in the game's file could not be reached, so the built-in one is in use: $host."
            OnlineConfig.fromFile -> "Using the server address from the game's file: $host."
            else -> "Using the built-in server address: $host."
        }
    }

    /**
     * Patch 405: the address line for the owner and admins, and nothing at all for anyone else.
     *
     * [canSee] is the server's own answer about the signed-in account, so this decides what is said and never what is done:
     * a player's game still falls back to the built-in address when the file's one does not answer, it just says nothing
     * about it. The owner is always flagged as an admin on the server side as well, so one answer covers both.
     */
    fun inUseLineFor(canSee: Boolean): String? = if (canSee) inUseLine() else null

    /**
     * Patch 405: the line on the welcome screen, where there is no account yet to ask the server about.
     *
     * It says something in exactly one case: this phone's last account was the owner or an admin, and the address from the
     * game's file could not be reached, so the built-in one is in use. That is the moment the line earns its place, because
     * a sign-in that keeps failing is what sends somebody looking, and the answer is right there. Everybody else hears
     * nothing, including an ordinary player on a phone that used to be somebody else's.
     */
    fun signInLine(context: Context): String? =
        if (lastAccountWasOperator(context) && OnlineConfig.fellBack) inUseLine() else null
}
