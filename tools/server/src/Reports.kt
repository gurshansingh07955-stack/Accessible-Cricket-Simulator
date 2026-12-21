package com.cricketsim.server

import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets
import java.sql.Timestamp

/** What a phone sends when somebody is reported: the match, the room, the message (or the person), and why. */
class ReportBody(
    val id: String? = null,
    val room: String? = null,
    val messageId: Long? = null,
    val username: String? = null,
    val reason: String? = null
)

/** What the admin's phone sends when a report has been dealt with, or put back. */
class ReportHandledBody(
    val id: Long? = null,
    val handled: Boolean? = null
)

/**
 * Patch 536: reporting somebody.
 *
 * Play wants a way to report another player once a game has chat, and blocking is not it: a block hides a person from you,
 * while a report has to reach the one account that can act on it. This is that way, and this is the whole of it - a fixed
 * reason, a row in the database, and a list the owner reads. There is no reply, no vote and no automatic ban, because each
 * of those is a way to hurt somebody with the button rather than a way to tell the owner something.
 *
 * WHY THE ROW CARRIES THE WORDS. Chat lives in the memory of the match and is deliberately kept nowhere else: nothing about
 * a chat is written to the database, and a voice message is deleted three minutes after it arrives (OnlineMatch). A report
 * that stored only a message id would point at nothing by the time the owner opened it, which is the one failure this
 * feature exists to avoid. So the server copies the line out of the match at the moment of reporting: the words of a text
 * message, or the sender, the length and the time of a voice one. The phone sends only an id, never the words, so a report
 * cannot put words in somebody's mouth.
 *
 * The row copies both names as well, and nothing here is a foreign key, for the same reason: a report is a record of what
 * happened, and deleting an account must not delete the record of what it was reported for.
 *
 *   POST /api/report  {id, room, messageId?} or {id, room, username?}, with {reason}   report a message, or a person
 *   GET  /api/admin/reports?handled=open|done|all&limit=..    newest first (an admin with the read power)
 *   POST /api/admin/reports/handled {id, handled}             mark one handled, or put it back (the read power)
 */
object Reports {
    /**
     * The reasons, exactly as the phone offers them. A fixed list, so a report is a choice rather than a second inbox to
     * moderate: five codes, and anything else is refused.
     */
    private val REASONS = listOf("abuse", "threats", "sexual", "spam", "other")

    /** One reason in the words a person hears, for the refusal that names them all. */
    private fun reasonWords(code: String): String = when (code) {
        "abuse" -> "insults or abuse"
        "threats" -> "threats or frightening words"
        "sexual" -> "sexual words or suggestions"
        "spam" -> "spam or advertising"
        else -> "something else"
    }

    private fun fail(ex: HttpExchange, code: Int, error: String, message: String) =
        reply(ex, code, mapOf("ok" to false, "error" to error, "message" to message))

    private fun readBody(ex: HttpExchange): ReportBody? {
        val text = String(ex.requestBody.readNBytes(4096), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, ReportBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    private fun readHandled(ex: HttpExchange): ReportHandledBody? {
        val text = String(ex.requestBody.readNBytes(4096), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, ReportHandledBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    /**
     * POST /api/report. The caller must be one of the two players, or one of the people watching, and the message must be
     * one that room still holds. Everything the row carries comes from the server's own copy of the match.
     */
    fun submit(ex: HttpExchange) {
        val me = Api.currentUser(ex)
        if (me == null) {
            fail(ex, 401, "not_signed_in", "You are not signed in.")
            return
        }
        if (!RateLimit.allow("report:${me.id}", 20, 3_600_000L)) {
            fail(ex, 429, "too_many_reports", "You have sent a lot of reports. Wait an hour and try again.")
            return
        }
        val b = readBody(ex)
        val reason = (b?.reason ?: "").trim().lowercase()
        if (reason !in REASONS) {
            fail(ex, 400, "bad_reason", "Say why you are reporting this: " + REASONS.joinToString(", ") { reasonWords(it) } + ".")
            return
        }
        val m = Matches.matchOf(b?.id)
        if (m == null) {
            fail(ex, 404, "no_match", "That match has finished, so the message is no longer there to report.")
            return
        }
        val room = (b?.room ?: "").trim().lowercase()
        if (room != OnlineMatch.ROOM_PLAYERS && room != OnlineMatch.ROOM_WATCHERS) {
            fail(ex, 400, "bad_room", "That report does not say where it happened.")
            return
        }
        // What the row will carry. A person report has no message and no words, and says so.
        var reportedId = 0L
        var reportedName = ""
        var messageId = 0L
        var kind = "person"
        var text = ""
        var seconds = 0
        var atMs = 0L
        fun copyFrom(line: ChatLine, withTheMessage: Boolean) {
            reportedId = line.fromUserId
            reportedName = line.fromName
            if (withTheMessage) {
                messageId = line.id
                kind = if (line.voice) "voice" else "text"
                text = line.text
                seconds = line.seconds
                atMs = line.atMs
            }
        }
        val wantedMessage = (b?.messageId ?: 0L).coerceAtLeast(0L)
        if (room == OnlineMatch.ROOM_PLAYERS) {
            val seat = m.seatOfUser(me.id)
            if (seat == null) {
                fail(ex, 403, "not_in_match", "You are not playing in this match.")
                return
            }
            if (wantedMessage > 0L) {
                val line = m.chatLineById(room, wantedMessage)
                if (line == null) {
                    fail(ex, 404, "no_message", "That message is not there any more.")
                    return
                }
                if (line.fromUserId == me.id) {
                    fail(ex, 400, "your_own_message", "That is your own message.")
                    return
                }
                copyFrom(line, true)
            } else {
                val opponent = m.other(seat)
                if (opponent.bot) {
                    fail(ex, 409, "nobody_to_report", "There is nobody to report in a match against the computer.")
                    return
                }
                reportedId = opponent.userId
                reportedName = opponent.username
            }
        } else {
            if (!m.isWatching(me.id)) {
                fail(ex, 403, "not_watching", "You are not watching this match.")
                return
            }
            if (wantedMessage > 0L) {
                val line = m.chatLineById(room, wantedMessage)
                if (line == null) {
                    fail(ex, 404, "no_message", "That message is not there any more.")
                    return
                }
                if (line.fromUserId == me.id) {
                    fail(ex, 400, "your_own_message", "That is your own message.")
                    return
                }
                copyFrom(line, true)
            } else {
                val name = (b?.username ?: "").trim()
                if (name.isEmpty()) {
                    fail(ex, 400, "who", "Say who you are reporting.")
                    return
                }
                val line = m.watcherLineBySender(name)
                if (line == null) {
                    fail(ex, 404, "no_message", "That person has not said anything in this room.")
                    return
                }
                if (line.fromUserId == me.id) {
                    fail(ex, 400, "your_own_message", "That is your own message.")
                    return
                }
                copyFrom(line, false)
            }
        }
        // The same report twice in an hour is one report: a double tap, or a second try after a slow answer, must not fill
        // the list with the same thing.
        val already = try {
            Db.use { c ->
                c.prepareStatement(
                    "select 1 from reports where reporter_id = ? and match_id = ? and room = ? and message_id = ? and reported_id = ? " +
                        "and created_at > now() - interval '1 hour' limit 1"
                ).use { st ->
                    st.setLong(1, me.id)
                    st.setString(2, m.id)
                    st.setString(3, room)
                    st.setLong(4, messageId)
                    st.setLong(5, reportedId)
                    st.executeQuery().use { rs -> rs.next() }
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        if (already) {
            reply(ex, 200, mapOf("ok" to true, "already" to true, "message" to "You have already reported this. The owner of the server has it."))
            return
        }
        try {
            Db.use { c ->
                c.prepareStatement(
                    "insert into reports (reporter_id, reporter_name, reported_id, reported_name, match_id, room, message_id, " +
                        "message_kind, message_text, message_seconds, message_at, reason) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                ).use { st ->
                    st.setLong(1, me.id)
                    st.setString(2, me.username)
                    st.setLong(3, reportedId)
                    st.setString(4, reportedName.take(60))
                    st.setString(5, m.id)
                    st.setString(6, room)
                    st.setLong(7, messageId)
                    st.setString(8, kind)
                    st.setString(9, text.take(600))
                    st.setInt(10, seconds)
                    if (atMs > 0L) st.setTimestamp(11, Timestamp(atMs)) else st.setNull(11, java.sql.Types.TIMESTAMP)
                    st.setString(12, reason)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The database is not reachable right now. Try again in a moment.")
            return
        }
        System.err.println("Report " + reason + " by " + me.username + " on " + reportedName + " in match " + m.id + " room " + room)
        reply(
            ex, 200,
            mapOf(
                "ok" to true,
                "message" to "Reported. The owner of the server reads it, with what was said copied into it, and can block the " +
                    "account. Nothing is sent to the person you reported."
            )
        )
    }

    /** GET /api/admin/reports: the reports, newest first, open ones by default. The caller's power was checked in AdminRead. */
    fun adminList(ex: HttpExchange, me: SessionUser) {
        val limit = (query(ex)["limit"]?.toIntOrNull() ?: 30).coerceIn(1, 100)
        val which = (query(ex)["handled"] ?: "open").trim().lowercase()
        val where = when (which) {
            "done" -> "where handled = true "
            "all" -> ""
            else -> "where handled = false "
        }
        val rows = ArrayList<Map<String, Any?>>()
        var failed = false
        try {
            Db.use { c ->
                c.prepareStatement(
                    "select id, reporter_name, reported_id, reported_name, match_id, room, message_id, message_kind, message_text, " +
                        "message_seconds, message_at, reason, handled, created_at from reports " + where +
                        "order by created_at desc, id desc limit ?"
                ).use { st ->
                    st.setInt(1, limit)
                    st.executeQuery().use { rs ->
                        while (rs.next()) {
                            rows.add(
                                mapOf<String, Any?>(
                                    "id" to rs.getLong(1),
                                    "reporter" to rs.getString(2),
                                    "reportedId" to rs.getLong(3),
                                    "reported" to rs.getString(4),
                                    "matchId" to rs.getString(5),
                                    "room" to rs.getString(6),
                                    "messageId" to rs.getLong(7),
                                    "kind" to rs.getString(8),
                                    "text" to rs.getString(9),
                                    "seconds" to rs.getInt(10),
                                    "messageAt" to rs.getTimestamp(11)?.toInstant()?.toString(),
                                    "reason" to rs.getString(12),
                                    "handled" to rs.getBoolean(13),
                                    "at" to rs.getTimestamp(14)?.toInstant()?.toString()
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            failed = true
        }
        Admin.audit(me.id, "reports", which, "limit " + limit)
        if (failed) {
            fail(ex, 503, "database_unavailable", "The database is not reachable right now.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "which" to which, "reports" to rows))
    }

    /** POST /api/admin/reports/handled: one report off the open list, or back on it. Written to the trail either way. */
    fun adminHandled(ex: HttpExchange, me: SessionUser) {
        val b = readHandled(ex)
        val id = b?.id ?: 0L
        val handled = b?.handled ?: true
        if (id <= 0L) {
            fail(ex, 400, "bad_report", "Which report?")
            return
        }
        val changed = try {
            Db.use { c ->
                if (handled) {
                    c.prepareStatement("update reports set handled = true, handled_by = ?, handled_at = now() where id = ?").use { st ->
                        st.setLong(1, me.id)
                        st.setLong(2, id)
                        st.executeUpdate()
                    }
                } else {
                    c.prepareStatement("update reports set handled = false, handled_by = 0, handled_at = null where id = ?").use { st ->
                        st.setLong(1, id)
                        st.executeUpdate()
                    }
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The database is not reachable right now.")
            return
        }
        if (changed == 0) {
            fail(ex, 404, "no_report", "That report is not there.")
            return
        }
        Admin.audit(me.id, "report_handled", id.toString(), if (handled) "handled" else "put back in the open list")
        reply(
            ex, 200,
            mapOf(
                "ok" to true,
                "handled" to handled,
                "message" to (if (handled) "Marked as handled. It is off the open list." else "Put back in the open list.")
            )
        )
    }
}
