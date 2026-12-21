package com.cricketsim.server

import com.sun.net.httpserver.HttpExchange

/**
 * The admin side, part two (patch 364): the reads.
 *
 * Everything here is read only. It answers the admin's own account and nobody else: a stranger, or a signed-in player who
 * is not the admin, gets exactly the answer an unknown path gets, so the section never advertises itself. Every call is
 * written to the trail before the answer, reads included, because the trail is the only record of what the admin looked at
 * and did.
 *
 * Where a number cannot be had, it comes back as -1 rather than as zero, so a screen can say "the database could not say"
 * instead of telling him there are no accounts.
 */
object AdminRead {

    /** Is the caller the server's admin? A signed-in account whose row says so. */
    fun isAdminRequest(ex: HttpExchange): Boolean {
        val me = Api.currentUser(ex) ?: return false
        return Admin.isAdmin(me.id)
    }

    /** Every /api/admin request arrives here, the claim included. */
    fun handle(ex: HttpExchange) {
        val path = ex.requestURI.path
        val method = ex.requestMethod
        if (path == "/api/admin/claim" && method == "POST") {
            Admin.claim(ex)
            return
        }
        val me = Api.currentUser(ex)
        if (me == null || !Admin.isAdmin(me.id)) {
            notFound(ex)
            return
        }
        // Patch 377: the section is entered by any admin, but each thing inside it asks for its own power. The overview and
        // the account list are open to every admin, because without them an admin cannot see what he is being asked to do.
        when {
            path == "/api/admin/overview" && method == "GET" -> overview(ex, me)
            path == "/api/admin/accounts" && method == "GET" -> accounts(ex, me)
            path == "/api/admin/trail" && method == "GET" -> if (may(ex, me, Powers.READ)) trail(ex, me)
            path == "/api/admin/matches" && method == "GET" -> liveAndRecent(ex, me)
            path == "/api/admin/flags" && method == "GET" -> if (may(ex, me, Powers.READ)) flags(ex, me)
            // Patch 536: the reports players and watchers send, and marking one dealt with. Both under the read power, so
            // no new power has to be granted for the owner to see what has been reported to him.
            path == "/api/admin/reports" && method == "GET" -> if (may(ex, me, Powers.READ)) Reports.adminList(ex, me)
            path == "/api/admin/reports/handled" && method == "POST" -> if (may(ex, me, Powers.READ)) Reports.adminHandled(ex, me)
            path == "/api/admin/ban" && method == "POST" -> if (may(ex, me, Powers.BAN)) AdminAct.ban(ex, me)
            path == "/api/admin/match/end" && method == "POST" -> if (may(ex, me, Powers.END_MATCH)) AdminAct.endMatch(ex, me)
            path == "/api/admin/queue/clear" && method == "POST" -> if (may(ex, me, Powers.CLEAR_QUEUE)) AdminAct.clearQueue(ex, me)
            path == "/api/admin/maintenance" && method == "POST" -> if (may(ex, me, Powers.MAINTENANCE)) AdminAct.maintenance(ex, me)
            path == "/api/admin/role" && method == "POST" -> if (may(ex, me, Powers.MAKE_ADMIN)) AdminAct.role(ex, me)
            path == "/api/admin/owner" && method == "POST" -> if (may(ex, me, "owner_only")) AdminAct.handOver(ex, me)
            // Patch 392: sending a notice, the list of what was sent, and taking one back. Notices checks the notices power
            // itself, so an admin without it is refused in words there rather than 404'd here.
            path.startsWith("/api/admin/notice") -> if (!Notices.adminHandle(ex)) notFound(ex)
            else -> notFound(ex)
        }
    }

    /**
     * Patch 377: may this admin do this one thing? Every endpoint that changes something asks here, and the answer comes
     * from the account's row, read on this request. A refusal is a sentence, because the man reading it is blind and a
     * status code is nothing he can act on.
     */
    private fun may(ex: HttpExchange, me: SessionUser, power: String): Boolean {
        if (power == "owner_only") {
            if (Admin.isOwner(me.id)) return true
            deny(ex, 403, "owner_only", "Only the owner of the server can do that. That is the account that entered the code first, or the one it was handed to.")
            return false
        }
        if (Admin.hasPower(me.id, power)) return true
        deny(ex, 403, "no_power", "Your account has not been given that. The owner of the server decides what each admin can do.")
        return false
    }

    private fun deny(ex: HttpExchange, code: Int, error: String, message: String) =
        reply(ex, code, mapOf("ok" to false, "error" to error, "message" to message))

    /** GET /api/admin/overview: is the server alive, how much memory, is the database there, and how many accounts there are. */
    private fun overview(ex: HttpExchange, me: SessionUser) {
        var accounts = -1L
        var banned = -1L
        var admins = -1L
        try {
            Db.use { c ->
                c.createStatement().use { st ->
                    st.executeQuery(
                        "select count(*) as all_accounts, " +
                            "count(*) filter (where banned) as banned_accounts, " +
                            "count(*) filter (where is_admin) as admin_accounts from users"
                    ).use { rs ->
                        if (rs.next()) {
                            accounts = rs.getLong(1)
                            banned = rs.getLong(2)
                            admins = rs.getLong(3)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // Left at -1: the database could not say.
        }
        Admin.audit(me.id, "overview", "", "")
        reply(
            ex, 200,
            mapOf(
                "ok" to true,
                "health" to health(),
                "accounts" to accounts,
                "banned" to banned,
                "admins" to admins,
                "liveMatches" to Matches.liveMatchCount(),
                // Patch 373: the two things the admin screens have to read out before he can type anything to confirm
                // them. Clearing the queue needs the number waiting typed, and maintenance cannot be turned off from a
                // screen that does not know whether it is on.
                "queue" to Matches.queueSize(),
                "maintenance" to Maintenance.json()
            )
        )
    }

    /** GET /api/admin/accounts?q=&limit=: the accounts, newest names first, filtered by a piece of a name. */
    private fun accounts(ex: HttpExchange, me: SessionUser) {
        val q = (query(ex)["q"] ?: "").trim().lowercase()
        val limit = (query(ex)["limit"]?.toIntOrNull() ?: 25).coerceIn(1, 100)
        val rows = ArrayList<Map<String, Any?>>()
        var failed = false
        try {
            Db.use { c ->
                val sql = "select id, username, rating, matches_played, banned, is_admin, last_seen, is_admin_owner, admin_powers from users " +
                    (if (q.isEmpty()) "" else "where username_lower like ? ") +
                    "order by username_lower limit ?"
                c.prepareStatement(sql).use { st ->
                    var i = 1
                    if (q.isNotEmpty()) {
                        st.setString(i, "%" + q + "%")
                        i++
                    }
                    st.setInt(i, limit)
                    st.executeQuery().use { rs ->
                        while (rs.next()) {
                            rows.add(
                                mapOf<String, Any?>(
                                    "id" to rs.getLong(1),
                                    "username" to rs.getString(2),
                                    "rating" to rs.getInt(3),
                                    "matches" to rs.getInt(4),
                                    "banned" to rs.getBoolean(5),
                                    "isAdmin" to rs.getBoolean(6),
                                    "lastSeen" to rs.getTimestamp(7)?.toInstant()?.toString(),
                                    // Patch 377: what the account is, so the phone can say it and offer the right things.
                                    "isOwner" to rs.getBoolean(8),
                                    "powers" to rs.getString(9)
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            failed = true
        }
        Admin.audit(me.id, "accounts", q, "limit " + limit)
        if (failed) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "query" to q, "accounts" to rows))
    }

    /** GET /api/admin/trail?limit=: what the admin has done, newest first, the reads included. */
    private fun trail(ex: HttpExchange, me: SessionUser) {
        val limit = (query(ex)["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 200)
        val rows = ArrayList<Map<String, Any?>>()
        var failed = false
        try {
            Db.use { c ->
                c.prepareStatement(
                    "select a.id, a.actor_id, u.username, a.action, a.target, a.detail, a.created_at " +
                        "from admin_actions a left join users u on u.id = a.actor_id order by a.id desc limit ?"
                ).use { st ->
                    st.setInt(1, limit)
                    st.executeQuery().use { rs ->
                        while (rs.next()) {
                            rows.add(
                                mapOf<String, Any?>(
                                    "id" to rs.getLong(1),
                                    "actorId" to rs.getLong(2),
                                    "actor" to rs.getString(3),
                                    "action" to rs.getString(4),
                                    "target" to rs.getString(5),
                                    "detail" to rs.getString(6),
                                    "at" to rs.getTimestamp(7)?.toInstant()?.toString()
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            failed = true
        }
        Admin.audit(me.id, "trail", "", "limit " + limit)
        if (failed) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "actions" to rows))
    }

    /**
     * GET /api/admin/matches: the matches running now, and the last few that finished.
     *
     * A live match is read through its own view, which is the same thing the players' phones are shown, so nothing new can
     * disagree with it. If a match will not give a view, it is listed with what is known and no more, rather than left out.
     */
    private fun liveAndRecent(ex: HttpExchange, me: SessionUser) {
        val live = ArrayList<Map<String, Any?>>()
        for (m in Matches.allMatches()) {
            if (m.phase == Phase.FINISHED) continue
            val view = try { m.view(m.seatA) } catch (e: Exception) { emptyMap<String, Any?>() }
            live.add(
                mapOf<String, Any?>(
                    "id" to m.id,
                    "format" to m.formatKey,
                    "a" to m.seatA.username,
                    "b" to m.seatB.username,
                    "phase" to view["phase"],
                    "ball" to view["ballNo"],
                    "score" to view["score"]
                )
            )
        }
        val recent = ArrayList<Map<String, Any?>>()
        var failed = false
        try {
            Db.use { c ->
                c.prepareStatement(
                    "select id, name_a, name_b, result, finished_at from matches " +
                        "where finished_at is not null order by finished_at desc limit 10"
                ).use { st ->
                    st.executeQuery().use { rs ->
                        while (rs.next()) {
                            recent.add(
                                mapOf<String, Any?>(
                                    "id" to rs.getString(1),
                                    "a" to rs.getString(2),
                                    "b" to rs.getString(3),
                                    "result" to rs.getString(4),
                                    "at" to rs.getTimestamp(5)?.toInstant()?.toString()
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            failed = true
        }
        Admin.audit(me.id, "matches", "", "")
        if (failed) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "live" to live, "recent" to recent))
    }

    /** GET /api/admin/flags?limit=: the cheat-detection notes the server has been writing since it was built, read at last. */
    private fun flags(ex: HttpExchange, me: SessionUser) {
        val limit = (query(ex)["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 200)
        val rows = ArrayList<Map<String, Any?>>()
        var failed = false
        try {
            Db.use { c ->
                c.prepareStatement(
                    "select f.id, f.user_id, u.username, f.match_id, f.reason, f.created_at " +
                        "from flags f left join users u on u.id = f.user_id order by f.id desc limit ?"
                ).use { st ->
                    st.setInt(1, limit)
                    st.executeQuery().use { rs ->
                        while (rs.next()) {
                            rows.add(
                                mapOf<String, Any?>(
                                    "id" to rs.getLong(1),
                                    "userId" to rs.getLong(2),
                                    "username" to rs.getString(3),
                                    "matchId" to rs.getString(4),
                                    "reason" to rs.getString(5),
                                    "at" to rs.getTimestamp(6)?.toInstant()?.toString()
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            failed = true
        }
        Admin.audit(me.id, "flags", "", "limit " + limit)
        if (failed) {
            deny(ex, 503, "database_unavailable", "The database is not reachable right now.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "flags" to rows))
    }
}
