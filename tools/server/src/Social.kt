package com.cricketsim.server

import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets
import java.sql.Connection

/** What a phone sends to the friends calls. */
class SocialBody(val username: String? = null)

private class Person(val id: Long, val username: String, val displayName: String)

/**
 * Friends, blocking and notification events (patch 194). Every call needs a signed-in player (Authorization: Bearer <token>). Answers are JSON like the account calls.
 *   GET  /api/friends                     friends (with online or not), incoming requests, outgoing requests
 *   POST /api/friends/request {username}  ask someone to be friends (if they already asked you, you become friends at once)
 *   POST /api/friends/accept  {username}  accept a request they sent you
 *   POST /api/friends/decline {username}  turn down a request they sent you
 *   POST /api/friends/cancel  {username}  take back a request you sent
 *   POST /api/friends/remove  {username}  stop being friends
 *   POST /api/block / /api/unblock {username};  GET /api/blocks      people you blocked (they cannot find you, ask you, or challenge you)
 *   GET  /api/users/search?q=abc          up to 10 players whose username starts with abc (2 letters at least), with your relation to each
 *   GET  /api/events?after=N              what happened for you since event N (a friend request, an accepted request, later match challenges); after=-1 only tells
 *                                         you the latest number. The phone keeps the last number it saw, polls every few seconds while the Online screens are open,
 *                                         and speaks and plays a sound for each new event.
 */
object Social {
    private fun fail(ex: HttpExchange, code: Int, error: String, message: String) {
        reply(ex, code, mapOf("ok" to false, "error" to error, "message" to message))
    }

    private fun readBody(ex: HttpExchange): SocialBody? {
        val text = String(ex.requestBody.readNBytes(4096), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, SocialBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    fun handle(ex: HttpExchange) {
        val me = Api.currentUser(ex)
        if (me == null) {
            fail(ex, 401, "not_signed_in", "You are not signed in.")
            return
        }
        if (!RateLimit.allow("social:${me.id}", 120, 60_000L)) {
            fail(ex, 429, "too_many_requests", "Too many requests. Wait a moment.")
            return
        }
        val path = ex.requestURI.path
        val method = ex.requestMethod
        when {
            path == "/api/friends" && method == "GET" -> list(ex, me)
            path == "/api/friends/request" && method == "POST" -> request(ex, me)
            path == "/api/friends/accept" && method == "POST" -> accept(ex, me)
            path == "/api/friends/decline" && method == "POST" -> decline(ex, me)
            path == "/api/friends/cancel" && method == "POST" -> cancel(ex, me)
            path == "/api/friends/remove" && method == "POST" -> remove(ex, me)
            path == "/api/block" && method == "POST" -> block(ex, me)
            path == "/api/unblock" && method == "POST" -> unblock(ex, me)
            path == "/api/blocks" && method == "GET" -> blocks(ex, me)
            path == "/api/users/search" && method == "GET" -> search(ex, me)
            path == "/api/events" && method == "GET" -> events(ex, me)
            else -> fail(ex, 404, "not_found", "Unknown request.")
        }
    }

    // ------------------------------------------------------------ helpers

    private fun person(c: Connection, name: String): Person? =
        c.prepareStatement("select id, username, display_name from users where username_lower = ? and banned = false").use { st ->
            st.setString(1, name.trim().lowercase())
            st.executeQuery().use { rs -> if (rs.next()) Person(rs.getLong(1), rs.getString(2), rs.getString(3)) else null }
        }

    private fun low(a: Long, b: Long): Long = if (a < b) a else b
    private fun high(a: Long, b: Long): Long = if (a < b) b else a

    private fun eitherBlocked(c: Connection, a: Long, b: Long): Boolean =
        c.prepareStatement("select 1 from blocks where (blocker = ? and blocked = ?) or (blocker = ? and blocked = ?)").use { st ->
            st.setLong(1, a); st.setLong(2, b); st.setLong(3, b); st.setLong(4, a)
            st.executeQuery().use { rs -> rs.next() }
        }

    /** The friendship row between two players: Pair(status, requestedBy), or null if there is none. */
    private fun friendship(c: Connection, a: Long, b: Long): Pair<String, Long>? =
        c.prepareStatement("select status, requested_by from friendships where user_a = ? and user_b = ?").use { st ->
            st.setLong(1, low(a, b)); st.setLong(2, high(a, b))
            st.executeQuery().use { rs -> if (rs.next()) Pair(rs.getString(1), rs.getLong(2)) else null }
        }

    /** Leaves a notification for [userId]; the phone speaks it and plays a sound when it next asks for events. */
    fun addEvent(c: Connection, userId: Long, kind: String, fromId: Long, fromName: String, extra: Map<String, Any> = emptyMap()) {
        // Patch 195: [extra] carries what an event needs besides who it is from (a match id, a challenge id, a result).
        val data: Map<String, Any> = mapOf<String, Any>("fromId" to fromId, "fromName" to fromName) + extra
        c.prepareStatement("insert into events (user_id, kind, data) values (?, ?, ?)").use { st ->
            st.setLong(1, userId)
            st.setString(2, kind)
            st.setString(3, gson.toJson(data))
            st.executeUpdate()
        }
    }

    private fun targetOrFail(ex: HttpExchange, c: Connection, me: SessionUser): Person? {
        val name = (readBody(ex)?.username ?: "").trim()
        val target = if (name.isEmpty()) null else person(c, name)
        if (target == null) {
            fail(ex, 404, "user_not_found", "No player has that username.")
            return null
        }
        if (target.id == me.id) {
            fail(ex, 400, "that_is_you", "That is your own account.")
            return null
        }
        return target
    }

    // ------------------------------------------------------------ friends

    private fun list(ex: HttpExchange, me: SessionUser) {
        val friends = ArrayList<Map<String, Any>>()
        val incoming = ArrayList<Map<String, Any>>()
        val outgoing = ArrayList<Map<String, Any>>()
        Db.use { c ->
            c.prepareStatement(
                "select u.id, u.username, u.display_name, (u.last_seen is not null and u.last_seen > now() - interval '2 minutes') as online, f.status, f.requested_by " +
                    "from friendships f join users u on u.id = (case when f.user_a = ? then f.user_b else f.user_a end) " +
                    "where (f.user_a = ? or f.user_b = ?) and u.banned = false order by u.username_lower"
            ).use { st ->
                st.setLong(1, me.id); st.setLong(2, me.id); st.setLong(3, me.id)
                st.executeQuery().use { rs ->
                    while (rs.next()) {
                        // Patch 531: whether this friend is playing a match right now, so the list can say so and the friend's own menu can offer to watch it.
                        // A live match lives in this server's memory (Matches), not in the database, so it is asked for here rather than in the query above.
                        val friendId = rs.getLong(1)
                        val live = Matches.activeMatchOf(friendId)
                        val entry = LinkedHashMap<String, Any>()
                        entry["id"] = friendId
                        entry["username"] = rs.getString(2)
                        entry["displayName"] = rs.getString(3)
                        entry["online"] = rs.getBoolean(4)
                        entry["playing"] = live != null
                        if (live != null) entry["matchId"] = live.id
                        val status = rs.getString(5)
                        val requestedBy = rs.getLong(6)
                        if (status == "accepted") friends.add(entry) else if (requestedBy == me.id) outgoing.add(entry) else incoming.add(entry)
                    }
                }
            }
        }
        reply(ex, 200, mapOf("ok" to true, "friends" to friends, "incoming" to incoming, "outgoing" to outgoing))
    }

    private fun request(ex: HttpExchange, me: SessionUser) {
        if (!RateLimit.allow("freq:${me.id}", 20, 3_600_000L)) {
            fail(ex, 429, "too_many_requests", "You have sent many friend requests. Try again later.")
            return
        }
        Db.use { c ->
            val target = targetOrFail(ex, c, me) ?: return@use
            if (eitherBlocked(c, me.id, target.id)) {
                fail(ex, 403, "cannot_request", "You cannot send a request to this player.")
                return@use
            }
            val existing = friendship(c, me.id, target.id)
            if (existing != null && existing.first == "accepted") {
                fail(ex, 409, "already_friends", "You are already friends with ${target.username}.")
                return@use
            }
            if (existing != null && existing.second == me.id) {
                fail(ex, 409, "already_requested", "You already sent ${target.username} a request.")
                return@use
            }
            if (existing != null) {
                // They had already asked you: asking back makes you friends at once.
                c.prepareStatement("update friendships set status = 'accepted' where user_a = ? and user_b = ?").use { st ->
                    st.setLong(1, low(me.id, target.id)); st.setLong(2, high(me.id, target.id)); st.executeUpdate()
                }
                addEvent(c, target.id, "request_accepted", me.id, me.username)
                reply(ex, 200, mapOf("ok" to true, "result" to "accepted", "message" to "You and ${target.username} are now friends."))
                return@use
            }
            c.prepareStatement("insert into friendships (user_a, user_b, status, requested_by) values (?, ?, 'pending', ?) on conflict do nothing").use { st ->
                st.setLong(1, low(me.id, target.id)); st.setLong(2, high(me.id, target.id)); st.setLong(3, me.id); st.executeUpdate()
            }
            addEvent(c, target.id, "friend_request", me.id, me.username)
            reply(ex, 200, mapOf("ok" to true, "result" to "requested", "message" to "Friend request sent to ${target.username}."))
        }
    }

    private fun accept(ex: HttpExchange, me: SessionUser) {
        Db.use { c ->
            val target = targetOrFail(ex, c, me) ?: return@use
            val existing = friendship(c, me.id, target.id)
            if (existing == null || existing.first != "pending" || existing.second != target.id) {
                fail(ex, 404, "no_request", "${target.username} has not sent you a request.")
                return@use
            }
            c.prepareStatement("update friendships set status = 'accepted' where user_a = ? and user_b = ?").use { st ->
                st.setLong(1, low(me.id, target.id)); st.setLong(2, high(me.id, target.id)); st.executeUpdate()
            }
            addEvent(c, target.id, "request_accepted", me.id, me.username)
            reply(ex, 200, mapOf("ok" to true, "message" to "You and ${target.username} are now friends."))
        }
    }

    /** decline (their request to you) and cancel (your request to them) both just remove the pending row. */
    private fun removePending(ex: HttpExchange, me: SessionUser, theirs: Boolean) {
        Db.use { c ->
            val target = targetOrFail(ex, c, me) ?: return@use
            val existing = friendship(c, me.id, target.id)
            val sentBy = if (theirs) target.id else me.id
            if (existing == null || existing.first != "pending" || existing.second != sentBy) {
                fail(ex, 404, "no_request", "There is no such request.")
                return@use
            }
            c.prepareStatement("delete from friendships where user_a = ? and user_b = ?").use { st ->
                st.setLong(1, low(me.id, target.id)); st.setLong(2, high(me.id, target.id)); st.executeUpdate()
            }
            reply(ex, 200, mapOf("ok" to true, "message" to (if (theirs) "Request from ${target.username} declined." else "Request to ${target.username} cancelled.")))
        }
    }

    private fun decline(ex: HttpExchange, me: SessionUser) = removePending(ex, me, true)
    private fun cancel(ex: HttpExchange, me: SessionUser) = removePending(ex, me, false)

    private fun remove(ex: HttpExchange, me: SessionUser) {
        Db.use { c ->
            val target = targetOrFail(ex, c, me) ?: return@use
            val existing = friendship(c, me.id, target.id)
            if (existing == null || existing.first != "accepted") {
                fail(ex, 404, "not_friends", "You are not friends with ${target.username}.")
                return@use
            }
            c.prepareStatement("delete from friendships where user_a = ? and user_b = ?").use { st ->
                st.setLong(1, low(me.id, target.id)); st.setLong(2, high(me.id, target.id)); st.executeUpdate()
            }
            reply(ex, 200, mapOf("ok" to true, "message" to "${target.username} is no longer your friend."))
        }
    }

    // ------------------------------------------------------------ blocking

    private fun block(ex: HttpExchange, me: SessionUser) {
        Db.use { c ->
            val target = targetOrFail(ex, c, me) ?: return@use
            c.prepareStatement("insert into blocks (blocker, blocked) values (?, ?) on conflict do nothing").use { st ->
                st.setLong(1, me.id); st.setLong(2, target.id); st.executeUpdate()
            }
            c.prepareStatement("delete from friendships where user_a = ? and user_b = ?").use { st ->
                st.setLong(1, low(me.id, target.id)); st.setLong(2, high(me.id, target.id)); st.executeUpdate()
            }
            reply(ex, 200, mapOf("ok" to true, "message" to "${target.username} is blocked."))
        }
    }

    private fun unblock(ex: HttpExchange, me: SessionUser) {
        Db.use { c ->
            val target = targetOrFail(ex, c, me) ?: return@use
            c.prepareStatement("delete from blocks where blocker = ? and blocked = ?").use { st ->
                st.setLong(1, me.id); st.setLong(2, target.id); st.executeUpdate()
            }
            reply(ex, 200, mapOf("ok" to true, "message" to "${target.username} is no longer blocked."))
        }
    }

    private fun blocks(ex: HttpExchange, me: SessionUser) {
        val names = ArrayList<String>()
        Db.use { c ->
            c.prepareStatement("select u.username from blocks b join users u on u.id = b.blocked where b.blocker = ? order by u.username_lower").use { st ->
                st.setLong(1, me.id)
                st.executeQuery().use { rs -> while (rs.next()) names.add(rs.getString(1)) }
            }
        }
        reply(ex, 200, mapOf("ok" to true, "blocked" to names))
    }

    // ------------------------------------------------------------ search

    private fun search(ex: HttpExchange, me: SessionUser) {
        val raw = java.net.URLDecoder.decode(query(ex)["q"] ?: "", "UTF-8").trim().lowercase()
        if (raw.length < 2) {
            fail(ex, 400, "search_too_short", "Type at least two letters to search.")
            return
        }
        val prefix = raw.take(20).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val found = ArrayList<Map<String, Any>>()
        Db.use { c ->
            c.prepareStatement(
                "select u.username, u.display_name, f.status, f.requested_by from users u " +
                    "left join friendships f on f.user_a = least(u.id, ?) and f.user_b = greatest(u.id, ?) " +
                    "where u.username_lower like ? escape '\\' and u.id <> ? and u.banned = false " +
                    "and not exists (select 1 from blocks b where b.blocker = u.id and b.blocked = ?) " +
                    "order by u.username_lower limit 10"
            ).use { st ->
                st.setLong(1, me.id); st.setLong(2, me.id); st.setString(3, prefix); st.setLong(4, me.id); st.setLong(5, me.id)
                st.executeQuery().use { rs ->
                    while (rs.next()) {
                        val status: String? = rs.getString(3)
                        val requestedBy = rs.getLong(4)
                        val relation = when {
                            status == null -> "none"
                            status == "accepted" -> "friend"
                            requestedBy == me.id -> "requested"
                            else -> "incoming"
                        }
                        found.add(mapOf("username" to rs.getString(1), "displayName" to rs.getString(2), "relation" to relation))
                    }
                }
            }
        }
        reply(ex, 200, mapOf("ok" to true, "players" to found))
    }

    // ------------------------------------------------------------ events

    private fun events(ex: HttpExchange, me: SessionUser) {
        val after = query(ex)["after"]?.toLongOrNull() ?: 0L
        val list = ArrayList<Map<String, Any>>()
        var lastId = 0L
        Db.use { c ->
            if (Math.random() < 0.01) {
                c.prepareStatement("delete from events where created_at < now() - interval '14 days'").use { st -> st.executeUpdate() }
            }
            if (after < 0) {
                c.prepareStatement("select coalesce(max(id), 0) from events where user_id = ?").use { st ->
                    st.setLong(1, me.id)
                    st.executeQuery().use { rs -> rs.next(); lastId = rs.getLong(1) }
                }
            } else {
                c.prepareStatement("select id, kind, data, created_at from events where user_id = ? and id > ? order by id limit 50").use { st ->
                    st.setLong(1, me.id); st.setLong(2, after)
                    st.executeQuery().use { rs ->
                        while (rs.next()) {
                            val id = rs.getLong(1)
                            lastId = id
                            @Suppress("UNCHECKED_CAST")
                            val data = try { gson.fromJson(rs.getString(3), Map::class.java) as Map<String, Any?> } catch (e: Exception) { emptyMap<String, Any?>() }
                            val fromName = (data["fromName"] as? String) ?: ""
                            list.add(mapOf("id" to id, "kind" to rs.getString(2), "from" to fromName, "createdAt" to rs.getTimestamp(4).toInstant().toString(), "data" to data))
                        }
                    }
                }
                if (lastId == 0L) lastId = after
            }
            Unit
        }
        reply(ex, 200, mapOf("ok" to true, "lastId" to lastId, "events" to list))
    }
}
