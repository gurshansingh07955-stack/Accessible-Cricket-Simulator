package com.cricketsim.server

import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets

/** What the app sends about a notice: to create one, or to act on one it was shown. */
class NoticeBody(
    val id: Long? = null,
    val kind: String? = null,
    val body: String? = null,
    val audience: String? = null,
    val to: String? = null,
    val confirm: String? = null,
    val seconds: Int? = null
)

/**
 * Patch 392: notices, the channel the admin uses to tell players something.
 *
 * A notice is one row that many people see, which is the opposite of the events table: an event belongs to one person and
 * is thrown away after a fortnight. So notices live in their own table, with the author's name written into the row at the
 * time of sending, so a deleted account does not turn an old notice anonymous.
 *
 * TWO TABLES, ONE CHANNEL. notices holds what was sent. notice_reads holds one row per person per notice: when they read it,
 * and whether they have hidden it from their own list. Hiding is theirs alone and does not touch the notice, so the admin's
 * list of what was sent and the record of who has read it are unaffected.
 *
 * THE AUDIO IS IN THE DATABASE, not on the disk. A file on the server's disk disappears the next time it is deployed, and a
 * second server pointed at the same database would not have it; a megabyte in a bytea column is both durable and identical
 * from every instance. A voice notice is capped at sixty seconds and one and a half megabytes, and the server refuses
 * anything bigger rather than storing it.
 *
 * kind is "notice" today. It is "gift" when the coins or whatever else arrive, carrying its payload in the same row, so the
 * channel does not have to be rebuilt for them.
 */
object Notices {
    /** How long a notice lasts before it goes, with its recording. */
    const val KEEP_DAYS = 90

    private fun fail(ex: HttpExchange, code: Int, error: String, message: String) =
        reply(ex, code, mapOf("ok" to false, "error" to error, "message" to message))

    private fun same(a: String?, b: String): Boolean = (a ?: "").trim().equals(b.trim(), ignoreCase = true)

    private const val MAX_BODY = 2000
    private const val MAX_SECONDS = 60
    private const val MAX_AUDIO = 1_500_000

    private fun readBody(ex: HttpExchange): NoticeBody? {
        val text = String(ex.requestBody.readNBytes(8192), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, NoticeBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    private fun param(ex: HttpExchange, name: String): String? {
        val raw = ex.requestURI.rawQuery ?: return null
        for (pair in raw.split("&")) {
            val i = pair.indexOf('=')
            if (i > 0 && pair.substring(0, i) == name) {
                return java.net.URLDecoder.decode(pair.substring(i + 1), "UTF-8")
            }
        }
        return null
    }

    private fun replyBytes(ex: HttpExchange, code: Int, contentType: String, bytes: ByteArray) {
        ex.responseHeaders.add("Content-Type", contentType)
        ex.responseHeaders.add("Cache-Control", "private, max-age=86400")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    // ---------------------------------------------------------------- retention

    /**
     * Patch 502: the 90 days are real, in the database and not only in the query.
     *
     * A notice already stops being served the moment it expires, because every read asks for expires_at > now(). What was
     * missing is the other half: the row, its recording and who read it stayed for ever, so the policy's 90 days described
     * what players could see and not what was kept.
     *
     * No timer. The events table has pruned itself since patch 194 on a one-in-a-hundred chance from the request that reads
     * it (Social.events), and this follows that rather than inventing a scheduler: the free instance sleeps between requests,
     * so a thread of its own would mostly not be running when it mattered, and the sweep costs three indexed deletes on the
     * rare occasion it fires. Children first: nothing here is tied to notices by a foreign key, so deleting the notice alone
     * would leave its recording and its read marks behind with nothing pointing at them.
     */
    private fun pruneExpired(c: java.sql.Connection) {
        c.prepareStatement(
            "delete from notice_audio where notice_id in (select id from notices where expires_at <= now())"
        ).use { st -> st.executeUpdate() }
        c.prepareStatement(
            "delete from notice_reads where notice_id in (select id from notices where expires_at <= now())"
        ).use { st -> st.executeUpdate() }
        c.prepareStatement("delete from notices where expires_at <= now()").use { st -> st.executeUpdate() }
    }

    // ---------------------------------------------------------------- the player's side

    /** GET /api/notices, POST /api/notices/read, /read-all, /hide, and GET /api/notices/audio. */
    fun handle(ex: HttpExchange): Boolean {
        val path = ex.requestURI.path
        val method = ex.requestMethod.uppercase()
        val me = Api.currentUser(ex)
        if (me == null) {
            fail(ex, 401, "not_signed_in", "Sign in first, then the notices are here.")
            return true
        }
        when {
            path == "/api/notices" && method == "GET" -> list(ex, me)
            path == "/api/notices/read" && method == "POST" -> markOne(ex, me)
            path == "/api/notices/read-all" && method == "POST" -> markAll(ex, me)
            path == "/api/notices/hide" && method == "POST" -> hide(ex, me)
            path == "/api/notices/audio" && method == "GET" -> audio(ex, me)
            else -> return false
        }
        return true
    }

    /** Everything this account can see: sent to everybody, or to them, still in date, not hidden by them. */
    private fun list(ex: HttpExchange, me: SessionUser) {
        val rows = ArrayList<Map<String, Any?>>()
        var unread = 0
        var failed = false
        try {
            Db.use { c ->
                // Patch 502: the same one-in-a-hundred sweep the events table uses, on the read that is already open here.
                // A tidy-up that fails must never take the read down with it, so it has its own catch and the list still goes
                // out; the next read tries again.
                if (Math.random() < 0.01) {
                    try {
                        pruneExpired(c)
                    } catch (e: Exception) {
                        // Nothing to do: the notices below are still readable, and whatever was due to go goes next time.
                    }
                }
                c.prepareStatement(
                    "select n.id, n.author_name, n.kind, n.body, n.audio_seconds, n.created_at, " +
                        "(n.audio_path <> '') as has_audio, " +
                        "coalesce(r.read_at is not null, false) as is_read " +
                        "from notices n left join notice_reads r on r.notice_id = n.id and r.user_id = ? " +
                        "where n.expires_at > now() and coalesce(r.hidden, false) = false " +
                        "and (n.audience = 'all' or n.audience_user = ?) " +
                        "order by n.id desc limit 100"
                ).use { st ->
                    st.setLong(1, me.id)
                    st.setLong(2, me.id)
                    st.executeQuery().use { rs ->
                        while (rs.next()) {
                            val read = rs.getBoolean(8)
                            if (!read) unread++
                            rows.add(
                                mapOf<String, Any?>(
                                    "id" to rs.getLong(1),
                                    "from" to rs.getString(2),
                                    "kind" to rs.getString(3),
                                    "body" to rs.getString(4),
                                    "audioSeconds" to rs.getInt(5),
                                    "at" to rs.getTimestamp(6)?.toInstant()?.toString(),
                                    "hasAudio" to rs.getBoolean(7),
                                    "read" to read
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            failed = true
        }
        if (failed) { fail(ex, 503, "database_unavailable", "The server could not read the notices right now."); return }
        reply(ex, 200, mapOf("ok" to true, "notices" to rows, "unread" to unread))
    }

    private fun markOne(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        val id = body?.id
        if (id == null) { fail(ex, 400, "bad_notice", "Which notice?"); return }
        try {
            Db.use { c ->
                c.prepareStatement(
                    "insert into notice_reads (notice_id, user_id, read_at) values (?, ?, now()) " +
                        "on conflict (notice_id, user_id) do update set read_at = now()"
                ).use { st ->
                    st.setLong(1, id)
                    st.setLong(2, me.id)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The server could not do that right now.")
            return
        }
        reply(ex, 200, mapOf("ok" to true))
    }

    private fun markAll(ex: HttpExchange, me: SessionUser) {
        try {
            Db.use { c ->
                c.prepareStatement(
                    "insert into notice_reads (notice_id, user_id, read_at) " +
                        "select n.id, ?, now() from notices n where n.expires_at > now() " +
                        "and (n.audience = 'all' or n.audience_user = ?) " +
                        "on conflict (notice_id, user_id) do update set read_at = now()"
                ).use { st ->
                    st.setLong(1, me.id)
                    st.setLong(2, me.id)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The server could not do that right now.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "message" to "Every notice is marked as read."))
    }

    /** A player takes one off their own list. The notice itself, and who has read it, are untouched. */
    private fun hide(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        val id = body?.id
        if (id == null) { fail(ex, 400, "bad_notice", "Which notice?"); return }
        try {
            Db.use { c ->
                c.prepareStatement(
                    "insert into notice_reads (notice_id, user_id, read_at, hidden) values (?, ?, now(), true) " +
                        "on conflict (notice_id, user_id) do update set hidden = true, read_at = now()"
                ).use { st ->
                    st.setLong(1, id)
                    st.setLong(2, me.id)
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The server could not do that right now.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "message" to "That notice is off your list. Nobody else is affected."))
    }

    private fun audio(ex: HttpExchange, me: SessionUser) {
        val id = param(ex, "id")?.toLongOrNull()
        if (id == null) { fail(ex, 400, "bad_notice", "Which notice?"); return }
        var bytes: ByteArray? = null
        var type = "audio/mp4"
        try {
            Db.use { c ->
                c.prepareStatement(
                    "select a.bytes, a.content_type from notice_audio a join notices n on n.id = a.notice_id " +
                        "where a.notice_id = ? and n.expires_at > now() and (n.audience = 'all' or n.audience_user = ?)"
                ).use { st ->
                    st.setLong(1, id)
                    st.setLong(2, me.id)
                    st.executeQuery().use { rs ->
                        if (rs.next()) {
                            bytes = rs.getBytes(1)
                            type = rs.getString(2) ?: type
                        }
                    }
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The server could not read that recording right now.")
            return
        }
        val data = bytes
        if (data == null) { fail(ex, 404, "no_such_notice", "That notice is not there any more."); return }
        replyBytes(ex, 200, type, data)
    }

    // ---------------------------------------------------------------- the admin's side

    /** True when this caller may send notices. Everything under here asks it first. */
    private fun maySend(ex: HttpExchange, me: SessionUser): Boolean {
        if (Admin.hasPower(me.id, Powers.NOTICES)) return true
        fail(ex, 403, "no_power", "Your account has not been given that. The owner of the server decides what each admin can do.")
        return false
    }

    fun adminHandle(ex: HttpExchange): Boolean {
        val path = ex.requestURI.path
        val method = ex.requestMethod.uppercase()
        val me = Api.currentUser(ex)
        if (me == null) {
            fail(ex, 401, "not_signed_in", "Sign in first.")
            return true
        }
        if (!Admin.isAdmin(me.id)) return false
        if (!maySend(ex, me)) return true
        when {
            path == "/api/admin/notices" && method == "GET" -> sent(ex)
            path == "/api/admin/notice" && method == "POST" -> sendText(ex, me)
            path == "/api/admin/notice/voice" && method == "POST" -> sendVoice(ex, me)
            path == "/api/admin/notice/delete" && method == "POST" -> delete(ex, me)
            else -> return false
        }
        return true
    }

    /** What was sent, inside the same 90 days a player is shown: an expired notice is gone from here too. */
    private fun sent(ex: HttpExchange) {
        val rows = ArrayList<Map<String, Any?>>()
        var failed = false
        try {
            Db.use { c ->
                c.createStatement().use { st ->
                    st.executeQuery(
                        "select n.id, n.author_name, n.kind, n.body, n.audio_seconds, n.audience, n.audience_user, n.created_at, " +
                            "(select count(*) from notice_reads r where r.notice_id = n.id and r.read_at is not null) " +
                            "from notices n where n.expires_at > now() order by n.id desc limit 100"
                    ).use { rs ->
                        while (rs.next()) {
                            rows.add(
                                mapOf<String, Any?>(
                                    "id" to rs.getLong(1),
                                    "from" to rs.getString(2),
                                    "kind" to rs.getString(3),
                                    "body" to rs.getString(4),
                                    "audioSeconds" to rs.getInt(5),
                                    "audience" to rs.getString(6),
                                    "toUser" to rs.getObject(7),
                                    "at" to rs.getTimestamp(8)?.toInstant()?.toString(),
                                    "readBy" to rs.getLong(9)
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            failed = true
        }
        if (failed) { fail(ex, 503, "database_unavailable", "The server could not read the notices right now."); return }
        reply(ex, 200, mapOf("ok" to true, "notices" to rows))
    }

    /** Who a notice is for: everybody, or one account by name. Returns null when that account does not exist. */
    private fun audienceOf(body: NoticeBody): Pair<String, Long?>? {
        val audience = (body.audience ?: "all").trim().lowercase()
        if (audience != "one") return "all" to null
        val name = (body.to ?: "").trim()
        if (name.isEmpty()) return null
        val id = try {
            Db.use { c ->
                c.prepareStatement("select id from users where username_lower = ?").use { st ->
                    st.setString(1, name.lowercase())
                    st.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
                }
            }
        } catch (e: Exception) {
            null
        }
        return if (id == null) null else "one" to id
    }

    private fun sendText(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        if (body == null) { fail(ex, 400, "bad_body", "That request had nothing in it."); return }
        val text = (body.body ?: "").trim()
        if (text.isEmpty()) { fail(ex, 400, "no_text", "There is nothing to send. Type the notice first."); return }
        val audience = audienceOf(body)
        if (audience == null) { fail(ex, 404, "no_such_account", "There is no account with that name."); return }
        if (audience.first == "all" && !same(body.confirm, "SEND")) {
            fail(ex, 400, "not_confirmed", "Type SEND to confirm this goes to everybody.")
            return
        }
        val id = insert(me, "notice", text.take(MAX_BODY), "", 0, audience.first, audience.second)
        if (id == null) { fail(ex, 503, "database_unavailable", "The server could not save that right now."); return }
        reply(ex, 200, mapOf("ok" to true, "id" to id, "message" to sentWords(audience.first)))
    }

    private fun sendVoice(ex: HttpExchange, me: SessionUser) {
        val bytes = ex.requestBody.readNBytes(MAX_AUDIO + 1)
        if (bytes.isEmpty()) { fail(ex, 400, "no_audio", "There was no recording in that request."); return }
        if (bytes.size > MAX_AUDIO) { fail(ex, 413, "too_big", "That recording is too long to send. Keep it under a minute."); return }
        val seconds = (param(ex, "seconds")?.toIntOrNull() ?: 0).coerceIn(0, MAX_SECONDS)
        val audienceName = param(ex, "audience") ?: "all"
        val to = param(ex, "to")
        val confirm = param(ex, "confirm")
        val audience = audienceOf(NoticeBody(audience = audienceName, to = to))
        if (audience == null) { fail(ex, 404, "no_such_account", "There is no account with that name."); return }
        if (audience.first == "all" && !same(confirm, "SEND")) {
            fail(ex, 400, "not_confirmed", "Type SEND to confirm this goes to everybody.")
            return
        }
        val type = ex.requestHeaders.getFirst("Content-Type") ?: "audio/mp4"
        val id = insert(me, "notice", "", "db", seconds, audience.first, audience.second)
        if (id == null) { fail(ex, 503, "database_unavailable", "The server could not save that right now."); return }
        try {
            Db.use { c ->
                c.prepareStatement("insert into notice_audio (notice_id, bytes, content_type) values (?, ?, ?)").use { st ->
                    st.setLong(1, id)
                    st.setBytes(2, bytes)
                    st.setString(3, type.take(60))
                    st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The notice was saved but its recording was not. Delete it and try again.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "id" to id, "message" to sentWords(audience.first)))
    }

    private fun sentWords(audience: String): String =
        if (audience == "all") "Sent to everybody. It is in the notifications of every account that signs in."
        else "Sent to the account it was meant for."

    private fun insert(me: SessionUser, kind: String, body: String, audioPath: String, seconds: Int, audience: String, toUser: Long?): Long? = try {
        Db.use { c ->
            c.prepareStatement(
                "insert into notices (author_id, author_name, kind, body, audio_path, audio_seconds, audience, audience_user, expires_at) " +
                    "values (?, ?, ?, ?, ?, ?, ?, ?, now() + interval '" + KEEP_DAYS + " days') returning id"
            ).use { st ->
                st.setLong(1, me.id)
                st.setString(2, me.username)
                st.setString(3, kind)
                st.setString(4, body)
                st.setString(5, audioPath)
                st.setInt(6, seconds)
                st.setString(7, audience)
                if (toUser == null) st.setNull(8, java.sql.Types.BIGINT) else st.setLong(8, toUser)
                st.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun delete(ex: HttpExchange, me: SessionUser) {
        val body = readBody(ex)
        val id = body?.id
        if (id == null) { fail(ex, 400, "bad_notice", "Which notice?"); return }
        try {
            Db.use { c ->
                c.prepareStatement("delete from notice_audio where notice_id = ?").use { st ->
                    st.setLong(1, id); st.executeUpdate()
                }
                c.prepareStatement("delete from notice_reads where notice_id = ?").use { st ->
                    st.setLong(1, id); st.executeUpdate()
                }
                c.prepareStatement("delete from notices where id = ?").use { st ->
                    st.setLong(1, id); st.executeUpdate()
                }
            }
        } catch (e: Exception) {
            fail(ex, 503, "database_unavailable", "The server could not delete that right now.")
            return
        }
        Admin.audit(me.id, "notice_delete", "notice " + id, "")
        reply(ex, 200, mapOf("ok" to true, "message" to "That notice is gone from every list."))
    }
}
