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
        when {
            path == "/api/admin/overview" && method == "GET" -> overview(ex, me)
            path == "/api/admin/accounts" && method == "GET" -> accounts(ex, me)
            path == "/api/admin/trail" && method == "GET" -> trail(ex, me)
            path == "/api/admin/ban" && method == "POST" -> AdminAct.ban(ex, me)
            path == "/api/admin/match/end" && method == "POST" -> AdminAct.endMatch(ex, me)
            path == "/api/admin/queue/clear" && method == "POST" -> AdminAct.clearQueue(ex, me)
            path == "/api/admin/maintenance" && method == "POST" -> AdminAct.maintenance(ex, me)
            else -> notFound(ex)
        }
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
                "liveMatches" to Matches.liveMatchCount()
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
                val sql = "select id, username, rating, matches_played, banned, is_admin, last_seen from users " +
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
                                    "lastSeen" to rs.getTimestamp(7)?.toInstant()?.toString()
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
}
