package com.cricketsim.server

import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets
import java.sql.SQLException

/** What a phone sends to register, log in or recover an account. Every field is optional so a missing one is a clean error, not a crash. */
class AuthBody(
    val username: String? = null,
    val password: String? = null,
    val recoveryCode: String? = null,
    val newPassword: String? = null,
    val device: String? = null,
    // Patch 383: the two things typed to delete an account. Every field is optional, so a missing one is a clean refusal.
    val confirm: String? = null,
    val word: String? = null
)

private class UserRecord(
    val id: Long,
    val username: String,
    val displayName: String,
    val passHash: String,
    val recoveryHash: String,
    val banned: Boolean
)

/** Who is signed in, found from the session token. */
class SessionUser(val id: Long, val username: String, val displayName: String)

/**
 * Accounts (patch 193): our own username and password, because Google sign-in needs a billing card. Every answer is JSON: {"ok":true,...} or {"ok":false,"error":"code","message":"words
 * the app can read out"}. The database has a place for a Google link (users.google_sub) so Google sign-in can be added later without losing accounts.
 *   POST /api/register          {username, password}                  -> token, user, recoveryCode (shown once: the player must write it down)
 *   POST /api/login             {username, password}                  -> token, user
 *   POST /api/recover           {username, recoveryCode, newPassword} -> token, user, a NEW recoveryCode (the old one stops working)
 *   POST /api/logout            (Authorization: Bearer <token>)       -> ok
 *   GET  /api/me                (Authorization: Bearer <token>)       -> user, and whether this account is the server's admin
 *   POST /api/admin/claim       {code}                                -> the admin flag on the signed-in account (patch 363)
 *   GET  /api/dbcheck                                                -> ok, how long a database round trip took
 *   GET  /api/ping                                                   -> ok and the server's own time, for a phone to time the trip (patch 518)
 */
object Api {
    private val USERNAME = Regex("^[A-Za-z][A-Za-z0-9_]{2,19}$")
    private val RESERVED = setOf("admin", "administrator", "moderator", "mod", "support", "system", "staff", "cricket", "official", "server", "root", "null", "undefined", "guest")
    private const val SESSION_DAYS = 90
    private const val WINDOW_10_MIN = 10 * 60_000L
    private const val WINDOW_15_MIN = 15 * 60_000L
    // Patch 517: for one short window the refusal from login says what the server actually received, so one phone's
    // problem can be found without another round of guessing. The window is a fixed instant that has already passed when
    // this ships, and after it the plain sentence is all that is ever sent: nothing has to be switched off, and nothing
    // can be left on. The window ran until 12:15 UTC on 19 December 2026. An environment variable can move the end of the
    // window if it ever has to be opened again; it cannot remove the need for an end.
    private const val LOGIN_ECHO_UNTIL_DEFAULT = "2026-12-19T12:15:00Z"
    private const val LOGIN_ECHO_WINDOW_CLOSED = "the window that ran until 12:15 UTC on 19 December 2026"

    /** True while the short window that lets a login refusal say what arrived is still open. */
    private fun loginEchoOpen(): Boolean {
        val until = System.getenv("LOGIN_ECHO_UNTIL")?.trim()
        val end = try {
            java.time.Instant.parse(if (until.isNullOrEmpty()) LOGIN_ECHO_UNTIL_DEFAULT else until)
        } catch (e: Exception) {
            return false
        }
        return java.time.Instant.now().isBefore(end)
    }

    /**
     * Patch 517: the words for a failed login. Outside the window they are the plain refusal, exactly as before.
     * Inside it they also say the name as it arrived, its length, the form that was looked up, whether an account was
     * found for it, the length of the password and how many of its characters are not plain ASCII, and the build the
     * server is running. The password itself is never included, in any form.
     */
    private fun wrongLoginWords(rawUsername: String, lookedUp: String, found: Boolean, password: String): String {
        val plain = "Wrong username or password."
        if (!loginEchoOpen()) return plain
        val sent = rawUsername.filter { it >= ' ' }.take(32)
        val nonAscii = password.count { it > '\u007f' }
        val info = buildInfo()
        val stamp = if (info.contains("from commit ")) info.substringAfter("from commit ").trim().take(8) else "unknown"
        return plain +
            " Sent " + (if (sent.isEmpty()) "nothing" else sent) +
            ", " + rawUsername.length + " characters" +
            ", looked up as " + (if (lookedUp.isEmpty()) "nothing" else lookedUp) +
            ", account found " + (if (found) "yes" else "no") +
            ", password " + password.length + " characters" +
            ", " + nonAscii + " of them not plain ASCII" +
            ", server " + stamp + "."
    }

    private fun fail(ex: HttpExchange, code: Int, error: String, message: String) {
        reply(ex, code, mapOf("ok" to false, "error" to error, "message" to message))
    }

    private fun clientIp(ex: HttpExchange): String {
        val forwarded = ex.requestHeaders.getFirst("X-Forwarded-For")?.substringBefore(",")?.trim()
        return if (!forwarded.isNullOrEmpty()) forwarded else ex.remoteAddress.address.hostAddress
    }

    private fun readBody(ex: HttpExchange): AuthBody? {
        val text = String(ex.requestBody.readNBytes(8192), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, AuthBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    fun handle(ex: HttpExchange) {
        val path = ex.requestURI.path
        val method = ex.requestMethod
        // Patch 518: the ping. It is answered here, before the database is touched, because a player's ping is the trip between his phone and the
        // match server and nothing else: making it wait on a database round trip would report the database's time as his line's. It needs no
        // account for the same reason - it answers with nothing but the time, and it is the one call whose whole purpose is to be cheap.
        if (path == "/api/ping") {
            reply(ex, 200, mapOf("ok" to true, "now" to System.currentTimeMillis()))
            return
        }
        if (!Db.configured()) {
            fail(ex, 503, "database_not_configured", "The server has no database yet.")
            return
        }
        try {
            Db.ensureReady()
        } catch (e: Exception) {
            Db.lastError = e.javaClass.simpleName + ": " + (e.message ?: "").take(200)
            fail(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        // Patch 365: while maintenance is on, everything except the admin's own calls is refused, in words.
        // Patch 377: the switch is a row in the database now, read on this request, so every server pointed at that
        // database agrees about it. A deadline that has passed counts as off.
        val maintenance = Maintenance.state()
        if (maintenance.on && path != "/api/admin/claim" && !path.startsWith("/api/admin/")) {
            // Patch 377: whoever can turn maintenance off must still be able to reach the app, or turning it on would lock
            // him out of the switch until the deadline. Everyone else is refused in words, exactly as before.
            val caller = currentUser(ex)
            val manager = caller != null && (Admin.isOwner(caller.id) || Admin.hasPower(caller.id, Powers.MAINTENANCE))
            if (!manager) {
                reply(ex, 503, mapOf("ok" to false, "error" to "maintenance", "message" to maintenance.message))
                return
            }
        }
        when {
            path == "/api/dbcheck" && method == "GET" -> if (adminAllowed(ex)) dbcheck(ex) else notFound(ex)
            path == "/api/register" && method == "POST" -> register(ex)
            path == "/api/login" && method == "POST" -> login(ex)
            path == "/api/recover" && method == "POST" -> recover(ex)
            path == "/api/logout" && method == "POST" -> logout(ex)
            path == "/api/me" && method == "GET" -> me(ex)
            path == "/api/account/delete" && method == "POST" -> deleteAccount(ex)
            // Patch 536: reporting somebody. Its own file (Reports.kt): the row it writes carries what was said, copied out
            // of the match at that moment, because chat is kept nowhere else and a report that pointed at nothing would be
            // worse than no report at all.
            path == "/api/report" && method == "POST" -> Reports.submit(ex)
            path.startsWith("/api/admin/") -> AdminRead.handle(ex)
            path.startsWith("/api/friends") || path.startsWith("/api/users/") || path == "/api/block" || path == "/api/unblock" || path == "/api/blocks" || path == "/api/events" -> Social.handle(ex)
            path.startsWith("/api/match") || path == "/api/leaderboard" || path == "/api/profile" -> MatchApi.handle(ex)
            // Patch 531: watching a friend's match. Its own file (WatchApi.kt), because a watcher is not a player and none of the match calls are theirs.
            path.startsWith("/api/watch") -> if (!WatchApi.handle(ex)) fail(ex, 404, "not_found", "Unknown request.")
            // Patch 392: the notices a player can read or listen to.
            path.startsWith("/api/notices") -> if (!Notices.handle(ex)) fail(ex, 404, "not_found", "Unknown request.")
            else -> fail(ex, 404, "not_found", "Unknown request.")
        }
    }

    private fun dbcheck(ex: HttpExchange) {
        val t0 = System.nanoTime()
        val users = Db.use { c ->
            c.createStatement().use { st -> st.executeQuery("select count(*) from users").use { rs -> rs.next(); rs.getLong(1) } }
        }
        reply(ex, 200, mapOf("ok" to true, "databaseMs" to (System.nanoTime() - t0) / 1_000_000, "accounts" to users))
    }

    private fun newSession(userId: Long, device: String?): String {
        val token = Passwords.newToken()
        Db.use { c ->
            c.prepareStatement("insert into sessions (token_hash, user_id, device) values (?, ?, ?)").use { st ->
                st.setString(1, Passwords.sha256Hex(token))
                st.setLong(2, userId)
                st.setString(3, (device ?: "").take(60))
                st.executeUpdate()
            }
        }
        return token
    }

    private fun userJson(id: Long, username: String, displayName: String): Map<String, Any> =
        mapOf("id" to id, "username" to username, "displayName" to displayName)

    private fun register(ex: HttpExchange) {
        if (!RateLimit.allow("auth:" + clientIp(ex), 30, WINDOW_10_MIN)) {
            fail(ex, 429, "too_many_requests", "Too many attempts. Wait a few minutes and try again.")
            return
        }
        val body = readBody(ex)
        val username = (body?.username ?: "").trim()
        // Patch 513: the password is trimmed before it is checked and before it is hashed. A paste can carry a trailing
        // space or a line break, and in a masked one-line field nobody can see it; the username was always trimmed, so the
        // two fields now behave alike. Nothing stored changes: the trim only decides what a NEW password is hashed from.
        val password = (body?.password ?: "").trim()
        if (!USERNAME.matches(username)) {
            fail(ex, 400, "bad_username", "The username must be 3 to 20 letters, numbers or underscores, and start with a letter.")
            return
        }
        if (username.lowercase() in RESERVED) {
            fail(ex, 400, "username_reserved", "That username is not available. Please choose another one.")
            return
        }
        if (password.length < 8 || password.length > 128) {
            fail(ex, 400, "bad_password", "The password must be 8 to 128 characters long.")
            return
        }
        if (password.equals(username, ignoreCase = true)) {
            fail(ex, 400, "bad_password", "The password must not be the same as the username.")
            return
        }
        val passHash = Passwords.hash(password)
        val recovery = Passwords.newRecoveryCode()
        val recoveryHash = Passwords.sha256Hex(Passwords.normalizeRecovery(recovery))
        val userId: Long = try {
            Db.use { c ->
                c.prepareStatement(
                    "insert into users (username, username_lower, display_name, pass_hash, recovery_hash) values (?, ?, ?, ?, ?) returning id"
                ).use { st ->
                    st.setString(1, username)
                    st.setString(2, username.lowercase())
                    st.setString(3, username)
                    st.setString(4, passHash)
                    st.setString(5, recoveryHash)
                    st.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
                }
            }
        } catch (e: SQLException) {
            if (e.sqlState == "23505") {
                fail(ex, 409, "username_taken", "That username is already taken.")
                return
            }
            throw e
        }
        val token = newSession(userId, body?.device)
        reply(ex, 200, mapOf("ok" to true, "token" to token, "user" to userJson(userId, username, username), "recoveryCode" to recovery))
    }

    private fun findUser(usernameLower: String): UserRecord? = Db.use { c ->
        c.prepareStatement("select id, username, display_name, pass_hash, recovery_hash, banned from users where username_lower = ?").use { st ->
            st.setString(1, usernameLower)
            st.executeQuery().use { rs ->
                if (rs.next()) {
                    UserRecord(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getBoolean(6))
                } else {
                    null
                }
            }
        }
    }

    private fun tooManyFailures(ex: HttpExchange, usernameLower: String): Boolean {
        if (RateLimit.count("fail:$usernameLower", WINDOW_15_MIN) >= 8) {
            fail(ex, 429, "too_many_requests", "Too many wrong tries for this account. Wait 15 minutes and try again.")
            return true
        }
        return false
    }

    private fun login(ex: HttpExchange) {
        if (!RateLimit.allow("auth:" + clientIp(ex), 30, WINDOW_10_MIN)) {
            fail(ex, 429, "too_many_requests", "Too many attempts. Wait a few minutes and try again.")
            return
        }
        val body = readBody(ex)
        // Patch 517: the name is kept exactly as it arrived as well as trimmed, because the difference between the two is
        // one of the things the refusal can now report. Nothing else about the login changes.
        val rawUsername = body?.username ?: ""
        val username = rawUsername.trim()
        val password = body?.password ?: ""
        val lower = username.lowercase()
        if (tooManyFailures(ex, lower)) return
        val record = findUser(lower)
        // A wrong username is checked against a dummy hash, so it takes as long as a wrong password and does not tell which usernames exist.
        // Patch 513: the password is checked exactly as it arrives, and only if that fails is its trimmed form tried once. A
        // paste can carry a trailing space or a line break that nobody can see in a masked field, and the username has
        // always been trimmed, so a password typed on one phone and pasted on another would otherwise never match. The
        // exact match stays first, so an account whose own password ends in a space still signs in exactly as it did
        // before, and no stored hash is rehashed or migrated. An empty trimmed form is not tried: it can only be
        // whitespace, and it cannot be a password.
        val storedHash = record?.passHash ?: Passwords.DUMMY_HASH
        val trimmedPassword = password.trim()
        val passwordOk = Passwords.verify(password, storedHash) ||
            (trimmedPassword != password && trimmedPassword.isNotEmpty() && Passwords.verify(trimmedPassword, storedHash))
        if (record == null || !passwordOk) {
            RateLimit.hit("fail:$lower", WINDOW_15_MIN)
            fail(ex, 401, "wrong_login", wrongLoginWords(rawUsername, lower, record != null, password))
            return
        }
        if (record.banned) {
            fail(ex, 403, "banned", "This account has been blocked.")
            return
        }
        RateLimit.clear("fail:$lower")
        val token = newSession(record.id, body?.device)
        reply(ex, 200, mapOf("ok" to true, "token" to token, "user" to userJson(record.id, record.username, record.displayName)))
    }

    private fun recover(ex: HttpExchange) {
        if (!RateLimit.allow("auth:" + clientIp(ex), 30, WINDOW_10_MIN)) {
            fail(ex, 429, "too_many_requests", "Too many attempts. Wait a few minutes and try again.")
            return
        }
        val body = readBody(ex)
        val username = (body?.username ?: "").trim()
        val lower = username.lowercase()
        // Patch 513: the same trim as register and login, so a reset from a pasted password sets the password the player will type.
        val newPassword = (body?.newPassword ?: "").trim()
        if (tooManyFailures(ex, lower)) return
        if (newPassword.length < 8 || newPassword.length > 128) {
            fail(ex, 400, "bad_password", "The new password must be 8 to 128 characters long.")
            return
        }
        val record = findUser(lower)
        val givenHash = Passwords.sha256Hex(Passwords.normalizeRecovery(body?.recoveryCode ?: ""))
        val codeOk = record != null && Passwords.constantTimeEquals(givenHash, record.recoveryHash)
        if (record == null || !codeOk) {
            RateLimit.hit("fail:$lower", WINDOW_15_MIN)
            fail(ex, 401, "wrong_recovery", "The username or the recovery code is wrong.")
            return
        }
        if (record.banned) {
            fail(ex, 403, "banned", "This account has been blocked.")
            return
        }
        val newHash = Passwords.hash(newPassword)
        val newCode = Passwords.newRecoveryCode()
        val newCodeHash = Passwords.sha256Hex(Passwords.normalizeRecovery(newCode))
        Db.use { c ->
            c.prepareStatement("update users set pass_hash = ?, recovery_hash = ? where id = ?").use { st ->
                st.setString(1, newHash)
                st.setString(2, newCodeHash)
                st.setLong(3, record.id)
                st.executeUpdate()
            }
            c.prepareStatement("delete from sessions where user_id = ?").use { st ->
                st.setLong(1, record.id)
                st.executeUpdate()
            }
        }
        RateLimit.clear("fail:$lower")
        sessionCache.clear()
        val token = newSession(record.id, body?.device)
        reply(
            ex, 200,
            mapOf("ok" to true, "token" to token, "user" to userJson(record.id, record.username, record.displayName), "recoveryCode" to newCode)
        )
    }

    private fun bearer(ex: HttpExchange): String? {
        val header = ex.requestHeaders.getFirst("Authorization") ?: return null
        return if (header.startsWith("Bearer ")) header.substring(7).trim().ifEmpty { null } else null
    }

    /** The signed-in player for this request, or null. Also remembers that the token was used (at most once an hour per session). */
    // Patch 195: a session found in the database is remembered for a minute, because a match asks "who is this?" on every call.
    private val sessionCache = java.util.concurrent.ConcurrentHashMap<String, Pair<SessionUser, Long>>()

    fun currentUser(ex: HttpExchange): SessionUser? {
        val token = bearer(ex) ?: return null
        val hash = Passwords.sha256Hex(token)
        val now = System.currentTimeMillis()
        val cached = sessionCache[hash]
        if (cached != null && now - cached.second < 60_000L) return cached.first
        val found = lookupSession(hash)
        if (found != null) sessionCache[hash] = Pair(found, now) else sessionCache.remove(hash)
        return found
    }

    private fun lookupSession(hash: String): SessionUser? {
        return Db.use { c ->
            val user = c.prepareStatement(
                "select u.id, u.username, u.display_name from sessions s join users u on u.id = s.user_id " +
                    "where s.token_hash = ? and u.banned = false and s.created_at > now() - interval '$SESSION_DAYS days'"
            ).use { st ->
                st.setString(1, hash)
                st.executeQuery().use { rs -> if (rs.next()) SessionUser(rs.getLong(1), rs.getString(2), rs.getString(3)) else null }
            }
            if (user != null) {
                c.prepareStatement("update sessions set last_used = now() where token_hash = ? and last_used < now() - interval '1 hour'").use { st ->
                    st.setString(1, hash)
                    st.executeUpdate()
                }
                // Patch 194: when he was last seen, for the friends list ("online" = seen in the last 2 minutes).
                c.prepareStatement("update users set last_seen = now() where id = ? and (last_seen is null or last_seen < now() - interval '30 seconds')").use { st ->
                    st.setLong(1, user.id)
                    st.executeUpdate()
                }
            }
            user
        }
    }

    private fun me(ex: HttpExchange) {
        val user = currentUser(ex)
        if (user == null) {
            fail(ex, 401, "not_signed_in", "You are not signed in.")
            return
        }
        // Patch 376: whether the server has an admin at all. The hub offers the way in only while this is false, so the
        // button disappears for every player the moment the code is used. It says nothing a stranger could use: the claim
        // still needs the code, and a second claim is still refused.
        reply(
            ex, 200,
            mapOf(
                "ok" to true,
                "user" to userJson(user.id, user.username, user.displayName),
                "isAdmin" to Admin.isAdmin(user.id),
                "adminExists" to Admin.anyAdminExists(),
                // Patch 377: whether this account is the owner, and which powers it holds. The phone uses them to offer
                // only what the server would allow; the server checks every one of them again on its own.
                "isOwner" to Admin.isOwner(user.id),
                "powers" to Admin.powersOf(user.id).toList()
            )
        )
    }

    /**
     * POST /api/account/delete {confirm, word}. Patch 383: an account can be deleted from inside the game.
     *
     * Play requires this: an app that lets people make an account has to let them remove it without asking anybody. It needs
     * the account's own name typed and the word DELETE, because there is no undo and nothing is kept to restore from.
     *
     * What goes: the account row, and with it every session (so every phone is signed out at once), every friendship, every
     * block, and every notification it raised or was sent, all of which are tied to that row in the database. Its cheat flags
     * go too, because they are notes about the account. A match it is playing right now is ended first, and the other player
     * is told, with no rating change either way.
     *
     * Patch 502: the notices go too, both the ones this account sent and the ones addressed to it. They are not tied to the
     * account row by a foreign key, so nothing else would have taken them: a notice left behind would keep a deleted admin's
     * name in front of every player, and one addressed to this account would have nobody left to read it.
     *
     * What stays: the record of finished matches, which belongs to the opponent as much as to him and is no longer attached
     * to any account, and the admin trail, which is the server's own record of what was done and is never deleted.
     */
    private fun deleteAccount(ex: HttpExchange) {
        val me = currentUser(ex)
        if (me == null) {
            fail(ex, 401, "not_signed_in", "You are not signed in.")
            return
        }
        val body = readBody(ex)
        if (body == null) {
            fail(ex, 400, "bad_body", "That request had nothing in it.")
            return
        }
        if (!me.username.equals((body.confirm ?: "").trim(), ignoreCase = true)) {
            fail(ex, 400, "not_confirmed", "Type your account's name to confirm this: " + me.username)
            return
        }
        if (!"DELETE".equals((body.word ?: "").trim(), ignoreCase = true)) {
            fail(ex, 400, "not_confirmed", "Type the word DELETE to confirm this. It cannot be undone.")
            return
        }
        // Any match this account is playing ends first, so nobody is left waiting for a phone that no longer exists.
        var ended = 0
        for (m in Matches.allMatches()) {
            if (m.phase == Phase.FINISHED) continue
            if (m.seatA.userId == me.id || m.seatB.userId == me.id) {
                if (m.endByAdmin()) ended++
            }
        }
        try {
            Db.use { c ->
                // Patch 502: the notices this account sent or was sent, with their recordings and the marks other people left
                // on them. Children first, and before the account row, because none of these columns is a foreign key.
                c.prepareStatement(
                    "delete from notice_audio where notice_id in " +
                        "(select id from notices where author_id = ? or (audience = 'one' and audience_user = ?))"
                ).use { st ->
                    st.setLong(1, me.id)
                    st.setLong(2, me.id)
                    st.executeUpdate()
                }
                c.prepareStatement(
                    "delete from notice_reads where user_id = ? or notice_id in " +
                        "(select id from notices where author_id = ? or (audience = 'one' and audience_user = ?))"
                ).use { st ->
                    st.setLong(1, me.id)
                    st.setLong(2, me.id)
                    st.setLong(3, me.id)
                    st.executeUpdate()
                }
                c.prepareStatement(
                    "delete from notices where author_id = ? or (audience = 'one' and audience_user = ?)"
                ).use { st ->
                    st.setLong(1, me.id)
                    st.setLong(2, me.id)
                    st.executeUpdate()
                }
                c.prepareStatement("delete from flags where user_id = ?").use { st ->
                    st.setLong(1, me.id)
                    st.executeUpdate()
                }
                c.prepareStatement("delete from users where id = ?").use { st ->
                    st.setLong(1, me.id)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        val token = bearer(ex)
        if (token != null) sessionCache.remove(Passwords.sha256Hex(token))
        reply(
            ex, 200,
            mapOf(
                "ok" to true,
                "message" to "The account is gone. " +
                    (if (ended > 0) "The match you were playing has ended, and the other player has been told. " else "") +
                    "Finished matches are kept without your name on them, and everything else about the account has been deleted."
            )
        )
    }

    private fun logout(ex: HttpExchange) {
        val token = bearer(ex)
        if (token != null) {
            sessionCache.remove(Passwords.sha256Hex(token))
            Db.use { c ->
                c.prepareStatement("delete from sessions where token_hash = ?").use { st ->
                    st.setString(1, Passwords.sha256Hex(token))
                    st.executeUpdate()
                }
            }
        }
        reply(ex, 200, mapOf("ok" to true))
    }
}
