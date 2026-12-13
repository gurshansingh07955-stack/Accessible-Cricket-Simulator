package com.cricketsim.server

import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets

/** What the app sends for an admin action that changes something. Every field is optional, so a missing one is a clean error. */
class AdminActBody(
    val userId: Long? = null,
    val banned: Boolean? = null,
    val reason: String? = null,
    val matchId: String? = null,
    val on: Boolean? = null,
    val message: String? = null,
    val confirm: String? = null
)

/**
 * Patch 365: maintenance, and the one place it is kept.
 *
 * It lives in memory and nowhere else, on purpose. A switch that survived a restart could leave the game refusing everyone
 * after a crash, with no way back in but a database console; this way the worst a mistake can do is last until the next
 * restart, and a restart is one button on the host.
 *
 * While it is on, every /api request except the admin's own answers 503 with [message], which is the sentence the app
 * already reads out. Live matches are not ended by it; they stop moving until it is turned off.
 */
object Maintenance {
    @Volatile var on: Boolean = false
        private set
    @Volatile var message: String = "The server is being updated. Try again in a few minutes."
        private set

    fun turnOn(words: String) {
        on = true
        message = words.ifBlank { "The server is being updated. Try again in a few minutes." }
    }

    fun turnOff() {
        on = false
    }
}

/**
 * Patch 365: the admin actions that change something. Four of them, and every one of them needs the caller to have typed
 * something that only makes sense if he was looking at that exact thing:
 *
 *  - blocking an account needs the account's own name typed, so the wrong row cannot be blocked by a slipped finger;
 *  - ending a match needs one of its two players' names typed, for the same reason;
 *  - clearing the queue needs the number of players waiting typed, which the screen reads out;
 *  - turning maintenance on needs the word MAINTENANCE. Turning it off needs nothing, because restoring service must never
 *    be the hard part.
 *
 * The typed word is checked here, on the server, not in the app: a screen can be got around, and this cannot.
 */
object AdminAct {

    private fun deny(ex: HttpExchange, code: Int, error: String, message: String) =
        reply(ex, code, mapOf("ok" to false, "error" to error, "message" to message))

    private fun readBody(ex: HttpExchange): AdminActBody? {
        val text = String(ex.requestBody.readNBytes(8192), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, AdminActBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    private fun same(a: String?, b: String): Boolean = (a ?: "").trim().equals(b.trim(), ignoreCase = true)

    private fun usernameOf(userId: Long): String? = try {
        Db.use { c ->
            c.prepareStatement("select username from users where id = ?").use { st ->
                st.setLong(1, userId)
                st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
            }
        }
    } catch (e: Exception) {
        null
    }

    /** POST /api/admin/ban {userId, banned, reason, confirm}. Refuses his own account, an unknown account and an empty reason. */
    fun ban(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        if (body == null) { deny(ex, 400, "bad_body", "That request had nothing in it."); return }
        val targetId = body.userId
        if (targetId == null) { deny(ex, 400, "bad_user", "Which account?"); return }
        if (targetId == me.id) { deny(ex, 400, "not_yourself", "That is your own account. It cannot be blocked."); return }
        val want = body.banned ?: true
        val reason = (body.reason ?: "").trim()
        if (reason.isEmpty()) { deny(ex, 400, "no_reason", "Say why, in a few words, before this is done."); return }
        val target = usernameOf(targetId)
        if (target == null) { deny(ex, 404, "no_such_account", "There is no account with that number."); return }
        if (!same(body.confirm, target)) {
            deny(ex, 400, "not_confirmed", "Type the account's name to confirm this: " + target)
            return
        }
        try {
            Db.use { c ->
                c.prepareStatement("update users set banned = ? where id = ?").use { st ->
                    st.setBoolean(1, want)
                    st.setLong(2, targetId)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        Admin.audit(me.id, if (want) "ban" else "unban", target, reason)
        reply(ex, 200, mapOf("ok" to true, "message" to if (want) target + " is blocked." else target + " can sign in again."))
    }

    /** POST /api/admin/match/end {matchId, confirm}. Refuses a match that is not running, and needs a player's name typed. */
    fun endMatch(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        if (body == null) { deny(ex, 400, "bad_body", "That request had nothing in it."); return }
        val id = (body.matchId ?: "").trim()
        if (id.isEmpty()) { deny(ex, 400, "bad_match", "Which match?"); return }
        val m = Matches.matchOf(id)
        if (m == null) { deny(ex, 404, "no_such_match", "That match is not on this server."); return }
        if (m.phase == Phase.FINISHED) { deny(ex, 400, "already_finished", "That match has already finished."); return }
        val names = listOf(m.seatA.username, m.seatB.username).filter { it.isNotBlank() }
        if (names.none { same(body.confirm, it) }) {
            deny(ex, 400, "not_confirmed", "Type one of the players' names to confirm this: " + names.joinToString(" and "))
            return
        }
        val ended = m.endByAdmin()
        if (!ended) { deny(ex, 400, "already_finished", "That match has already finished."); return }
        Admin.audit(me.id, "end_match", id, names.joinToString(" v "))
        reply(ex, 200, mapOf("ok" to true, "message" to "The match between " + names.joinToString(" and ") + " has been ended. No rating changes."))
    }

    /** POST /api/admin/queue/clear {confirm}. Needs the number of players waiting typed, and refuses when nobody is. */
    fun clearQueue(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        if (body == null) { deny(ex, 400, "bad_body", "That request had nothing in it."); return }
        val waiting = Matches.queueSize()
        if (waiting == 0) { deny(ex, 400, "queue_empty", "Nobody is waiting in the queue."); return }
        if (!same(body.confirm, waiting.toString())) {
            deny(ex, 400, "not_confirmed", "Type the number of players waiting to confirm this: " + waiting)
            return
        }
        val names = Matches.clearQueue()
        Admin.audit(me.id, "clear_queue", "", names.joinToString(", ").take(400))
        reply(ex, 200, mapOf("ok" to true, "cleared" to names.size, "message" to "The queue is empty. " + names.size + " player(s) were waiting."))
    }

    /** POST /api/admin/maintenance {on, message, confirm}. Turning it on needs the word MAINTENANCE; turning it off does not. */
    fun maintenance(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        if (body == null) { deny(ex, 400, "bad_body", "That request had nothing in it."); return }
        val want = body.on ?: true
        if (want) {
            if (Maintenance.on) { deny(ex, 400, "already_on", "The server is already in maintenance."); return }
            if (!same(body.confirm, "MAINTENANCE")) {
                deny(ex, 400, "not_confirmed", "Type MAINTENANCE to confirm this. Everyone using the server will be stopped until you turn it off.")
                return
            }
            val words = (body.message ?: "").trim().take(200)
            Maintenance.turnOn(words)
            Admin.audit(me.id, "maintenance_on", "", words)
            reply(ex, 200, mapOf("ok" to true, "on" to true, "message" to "The server is in maintenance. Live matches are frozen, not ended."))
            return
        }
        if (!Maintenance.on) { deny(ex, 400, "already_off", "The server is not in maintenance."); return }
        Maintenance.turnOff()
        Admin.audit(me.id, "maintenance_off", "", "")
        reply(ex, 200, mapOf("ok" to true, "on" to false, "message" to "The server is serving everyone again."))
    }
}
