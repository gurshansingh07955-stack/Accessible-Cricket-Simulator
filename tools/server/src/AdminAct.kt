package com.cricketsim.server

import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets

/** What the app sends for an admin action that changes something. Every field is optional, so a missing one is a clean error. */
class AdminActBody(
    val userId: Long? = null,
    val banned: Boolean? = null,
    val admin: Boolean? = null,
    val powers: String? = null,
    val word: String? = null,
    val reason: String? = null,
    val matchId: String? = null,
    val on: Boolean? = null,
    val message: String? = null,
    val minutes: Int? = null,
    val confirm: String? = null
)

/**
 * Patch 377: maintenance, kept in the database and nowhere else.
 *
 * It used to be a boolean in this process. That was right while there was one server and wrong the moment there are two: a
 * switch that only the instance which received the request knows about is not a switch. It is one row in the maintenance
 * table now, so any server pointed at that database answers identically.
 *
 * The row carries a deadline. Turning it on sets it, an hour unless the admin says otherwise, and when the deadline passes
 * the server serves everyone again on its own. That keeps the property the in-memory version was chosen for, that a
 * forgotten switch cannot lock players out for good, without tying it to one process. Turning it off clears it at once.
 *
 * While it is on, every /api request except the admin's own answers 503 with the message, which is the sentence the app
 * already reads out. Live matches are not ended by it; they stop moving until it ends.
 */
object Maintenance {
    /** What one turn-on lasts when the admin does not say. */
    const val DEFAULT_MINUTES = 60

    /** The shortest and longest one turn-on can last, so a slipped finger cannot stop the game for a week. */
    const val MIN_MINUTES = 5
    const val MAX_MINUTES = 1440

    private const val DEFAULT_MESSAGE = "The server is being updated. Try again in a few minutes."

    /** The row as it stands, with a deadline that has passed already treated as off. */
    class State(val on: Boolean, val message: String, val untilMs: Long, val minutesLeft: Int)

    fun state(): State = try {
        Db.use { c ->
            c.createStatement().use { st ->
                st.executeQuery("select on_flag, message, until_ms from maintenance where id = 1").use { rs ->
                    if (!rs.next()) {
                        State(false, "", 0L, 0)
                    } else {
                        val flagged = rs.getBoolean(1)
                        val until = rs.getLong(3)
                        val now = System.currentTimeMillis()
                        val live = flagged && (until <= 0L || until > now)
                        val left = if (until <= now) 0 else ((until - now) / 60_000L).toInt()
                        State(live, rs.getString(2) ?: "", until, left)
                    }
                }
            }
        }
    } catch (e: Exception) {
        // A database that cannot answer is not a reason to stop the whole game for everybody.
        State(false, "", 0L, 0)
    }

    fun isOn(): Boolean = state().on

    /** The row as the admin screens read it. */
    fun json(): Map<String, Any?> {
        val s = state()
        // Patch 382: the length of a turn-on is answered here, where the default lives, so the phone never names it. A
        // number written into the phone is a number that has to be changed in two places, and one of them is the one
        // nobody remembers.
        return mapOf(
            "on" to s.on,
            "message" to s.message,
            "minutesLeft" to s.minutesLeft,
            "untilMs" to s.untilMs,
            "defaultMinutes" to DEFAULT_MINUTES
        )
    }

    /** Turn it on, or push the deadline out when it is already on. False if the database would not take it. */
    fun turnOn(words: String, minutes: Int, by: Long): Boolean = try {
        val span = minutes.coerceIn(MIN_MINUTES, MAX_MINUTES)
        val text = words.ifBlank { DEFAULT_MESSAGE }.take(200)
        val until = System.currentTimeMillis() + span * 60_000L
        Db.use { c ->
            c.prepareStatement("update maintenance set on_flag = true, message = ?, until_ms = ?, by_user = ? where id = 1").use { st ->
                st.setString(1, text)
                st.setLong(2, until)
                st.setLong(3, by)
                st.executeUpdate()
            }
        }
        true
    } catch (e: Exception) {
        false
    }

    fun turnOff(): Boolean = try {
        Db.use { c ->
            c.prepareStatement("update maintenance set on_flag = false, until_ms = 0 where id = 1").use { st ->
                st.executeUpdate()
            }
        }
        true
    } catch (e: Exception) {
        false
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

    /**
     * POST /api/admin/role {userId, admin, confirm, powers}. Patch 377: what an account is allowed to do.
     *
     * Making someone an admin, changing what an admin may do, and taking it away again are one action, because they are one
     * decision made on one screen. It needs the make_admin power, and the account's own name typed, the same shape as
     * blocking. Nobody can touch the owner through it: the owner's powers are not editable and the owner cannot be removed.
     *
     * An admin cannot hand on a power he does not hold himself, and cannot give away make_admin at all. The owner can grant
     * anything. This is the one place where a mistake hands somebody else the server, so the check is on the row and never
     * on anything the phone sent.
     */
    fun role(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        if (body == null) { deny(ex, 400, "bad_body", "That request had nothing in it."); return }
        val targetId = body.userId
        if (targetId == null) { deny(ex, 400, "bad_user", "Which account?"); return }
        val target = usernameOf(targetId)
        if (target == null) { deny(ex, 404, "no_such_account", "There is no account with that number."); return }
        if (Admin.isOwner(targetId)) {
            deny(ex, 400, "is_owner", "That is the owner's own account. It cannot be changed from here.")
            return
        }
        if (!same(body.confirm, target)) {
            deny(ex, 400, "not_confirmed", "Type the account's name to confirm this: " + target)
            return
        }
        val makeAdmin = body.admin ?: true
        if (!makeAdmin) {
            if (!Admin.isAdmin(targetId)) { deny(ex, 400, "not_admin", target + " is not an admin."); return }
            val count = Admin.adminCount()
            if (count < 0) { deny(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment."); return }
            if (count <= 1) { deny(ex, 400, "last_admin", "That is the last admin. Make another one first."); return }
            try {
                Db.use { c ->
                    c.prepareStatement("update users set is_admin = false, admin_powers = '' where id = ?").use { st ->
                        st.setLong(1, targetId)
                        st.executeUpdate()
                    }
                }
            } catch (e: Exception) {
                deny(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
                return
            }
            Admin.audit(me.id, "remove_admin", target, "no longer an admin")
            reply(ex, 200, mapOf("ok" to true, "message" to target + " is no longer an admin."))
            return
        }
        // What is being asked for, and what this caller is allowed to hand on.
        var asked = Powers.parse(body.powers)
        if (!Admin.isOwner(me.id)) {
            val mine = Admin.powersOf(me.id)
            asked = asked.filter { it in mine && it != Powers.MAKE_ADMIN }.toSet()
        }
        val stored = Powers.write(asked)
        try {
            Db.use { c ->
                c.prepareStatement("update users set is_admin = true, admin_powers = ? where id = ?").use { st ->
                    st.setString(1, stored)
                    st.setLong(2, targetId)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        val said = if (asked.isEmpty()) "no powers" else Powers.ALL.filter { it in asked }.joinToString(", ") { Powers.words(it) }
        Admin.audit(me.id, "set_admin", target, said)
        reply(
            ex, 200,
            mapOf(
                "ok" to true,
                "message" to target + " is an admin. He can " + (if (asked.isEmpty()) "do nothing in this section yet." else said + ".")
            )
        )
    }

    /**
     * POST /api/admin/owner {userId, confirm, word}. Patch 377: handing the server over.
     *
     * Owner only, and it needs two things typed: the account's own name and the word OWNER. The target must already be an
     * admin. The old owner stays an admin with every power except this one, so the account that built the server can still
     * run it, but cannot take it back.
     */
    fun handOver(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        if (body == null) { deny(ex, 400, "bad_body", "That request had nothing in it."); return }
        val targetId = body.userId
        if (targetId == null) { deny(ex, 400, "bad_user", "Which account?"); return }
        if (targetId == me.id) { deny(ex, 400, "not_yourself", "That is your own account. Handing over means giving it to somebody else."); return }
        val target = usernameOf(targetId)
        if (target == null) { deny(ex, 404, "no_such_account", "There is no account with that number."); return }
        if (!same(body.confirm, target)) {
            deny(ex, 400, "not_confirmed", "Type the account's name to confirm this: " + target)
            return
        }
        if (!same(body.word, "OWNER")) {
            deny(ex, 400, "not_confirmed", "Type the word OWNER to confirm this. The owner cannot take the server back afterwards.")
            return
        }
        if (!Admin.isAdmin(targetId)) {
            deny(ex, 400, "not_admin", "Make " + target + " an admin first, then hand the server over.")
            return
        }
        try {
            Db.use { c ->
                c.prepareStatement("update users set is_admin_owner = false, admin_powers = ? where id = ?").use { st ->
                    st.setString(1, Powers.write(Powers.ALL.toSet()))
                    st.setLong(2, me.id)
                    st.executeUpdate()
                }
                c.prepareStatement("update users set is_admin = true, is_admin_owner = true where id = ?").use { st ->
                    st.setLong(1, targetId)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        Admin.audit(me.id, "handover", target, "ownership moved from " + me.username)
        reply(
            ex, 200,
            mapOf("ok" to true, "message" to target + " is now the owner of the server. This account is an admin with every power except that one.")
        )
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

    /**
     * POST /api/admin/maintenance {on, message, confirm, minutes}. Patch 377: the switch is a row in the database now.
     *
     * Turning it on needs the word MAINTENANCE typed and lasts an hour unless the admin asks for something else; it ends on
     * its own at that deadline, so a forgotten switch cannot stop the game for good. Turning it on while it is already on
     * pushes the deadline out, which is the renew, and needs nothing typed because nothing gets worse. Turning it off needs
     * nothing either, because restoring service must never be the hard part.
     */
    fun maintenance(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        if (body == null) { deny(ex, 400, "bad_body", "That request had nothing in it."); return }
        val want = body.on ?: true
        val minutes = (body.minutes ?: Maintenance.DEFAULT_MINUTES).coerceIn(Maintenance.MIN_MINUTES, Maintenance.MAX_MINUTES)
        if (want) {
            val already = Maintenance.isOn()
            if (!already && !same(body.confirm, "MAINTENANCE")) {
                deny(ex, 400, "not_confirmed", "Type MAINTENANCE to confirm this. Everyone using the server will be stopped until the time is up or you turn it off.")
                return
            }
            val words = (body.message ?: "").trim().take(200)
            if (!Maintenance.turnOn(words, minutes, me.id)) {
                deny(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
                return
            }
            Admin.audit(me.id, if (already) "maintenance_renewed" else "maintenance_on", "", words)
            reply(
                ex, 200,
                mapOf(
                    "ok" to true,
                    "on" to true,
                    "message" to "The server is in maintenance for " + minutes + " minutes, then it serves everyone again on its own. Live matches are frozen, not ended."
                )
            )
            return
        }
        if (!Maintenance.isOn()) { deny(ex, 400, "already_off", "The server is not in maintenance."); return }
        if (!Maintenance.turnOff()) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        Admin.audit(me.id, "maintenance_off", "", "")
        reply(ex, 200, mapOf("ok" to true, "on" to false, "message" to "The server is serving everyone again."))
    }
}
