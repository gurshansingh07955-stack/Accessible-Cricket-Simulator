package com.cricketsim.server

import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets
import java.util.concurrent.Semaphore

/** What a phone sends to the watching calls. Every field is optional, so a missing one is a clean refusal rather than a crash. */
class WatchBody(
    val id: String? = null,
    val username: String? = null,
    val text: String? = null
)

/**
 * Patch 531: watching a friend's match.
 *
 * He asked on 21 December for a player to be able to watch a friend's live match: to see it, to hear it, and to talk to the other people watching it, without
 * being heard by the players and without being able to touch the match in any way.
 *
 * WHY THIS IS SAFE WITHOUT A NEW PERMISSION CHECK. A watcher is given no [Seat]. Every action on a match - the toss, the bowler, the ball, the shot, the appeal,
 * the review, the run page, the field - resolves the caller through OnlineMatch.seatOfUser and refuses anyone who is not one of the two players. So there is
 * nothing to add here and nothing to get wrong: the endpoints below are the only things a watcher can reach, and every one of them reads, or writes a line in the
 * watchers' own room.
 *
 * HOW A WATCHER KEEPS UP. Not by a second mechanism. The match already answers each player with GET /api/match/state, a question the server holds open until the
 * match's own change signal fires (OnlineMatch.bump, awaitChange). Watching hangs off the same signal with its own number and its own held-question budget, so a
 * watcher sees a ball at the moment the players' phones do and the match itself does not change at all.
 *
 * HOW MANY WATCHERS THE FREE BOX HOLDS. The numbers are in WATCH_WAITERS and MAX_WATCHERS_TOTAL below, with the arithmetic that chose them.
 *
 *   POST /api/watch/join    {id} or {username}   start watching a friend's match; answers with the first view
 *   POST /api/watch/leave   {id}                 stop watching, and the room is told
 *   GET  /api/watch/state?id=..&seq=..&wait=..   what a watcher sees now (changed:false if nothing has moved since seq)
 *   GET  /api/watch/who?id=..                    who is watching
 *   GET  /api/watch/card?id=..                   the scorecard, the same page and the same figures a player's is
 *   GET  /api/watch/info?id=..                   match info, the same page a player's is
 *   GET  /api/watch/chat?id=..                   everything said in the watchers' room, oldest first
 *   POST /api/watch/chat    {id, text}           a line in the watchers' room
 *   POST /api/watch/chat/voice?id=..&seconds=    a voice message to the watchers' room, as the body of the request
 *   GET  /api/watch/chat-audio?id=..&msg=..      a recording from the watchers' room, kept three minutes
 */
object WatchApi {
    /**
     * Patch 531: how long a watcher's question may be held open, and how many watchers' questions may be held at once.
     *
     * Twelve seconds is the same hold a player's phone gets, for the same reasons (MatchApi.MAX_STATE_HOLD_MS). The budget is separate on purpose: the players'
     * forty held questions (MatchApi.STATE_WAITERS) are what keeps a match responsive, and a crowd of watchers must never be able to take one of them.
     *
     * Patch 533 redoes the arithmetic for ten watchers a match and eighty on the server. Thirty-two held questions beside the players' forty is seventy-two of the
     * server's one hundred and twenty-eight threads (Server.kt, raised from ninety-six by the same patch), which leaves fifty-six free for players acting and for the
     * match clock - exactly the headroom the players have today with no watchers at all, because a held question is a sleeping thread and costs no processor time.
     *
     * Past thirty-two, a watcher is answered at once and asks again, and the phone's own fallback is one question every two seconds rather than the twice a second a
     * player's phone falls back to (WatchScreen's poll): the other forty-eight watchers on the fallback then cost about twenty-four requests a second. With thirty-two
     * held at about 0.16 a second each, the whole watching side adds about twenty-nine a second, on top of the forty-three forty live matches cost. That is about
     * seventy-two against the measured floor of a hundred and fifteen, with memory flat, so ten a match does not put a player's place at risk on this box.
     */
    private const val MAX_STATE_HOLD_MS = 12_000L
    private val WATCH_WAITERS = Semaphore(32)

    /**
     * Patch 531: eighty people watching anything on the server at once, and (patch 533, his call) ten watching any one match. Ten is eight matches each with a full
     * room before the server-wide cap is what refuses, which is the shape he described: a group of friends round one match, several such matches at once. A watcher
     * is a name, an id and a time in memory, so the count itself costs nothing; what it costs is a question, and that is what WATCH_WAITERS above is for.
     */
    private const val MAX_WATCHERS_TOTAL = 80

    private fun fail(ex: HttpExchange, code: Int, error: String, message: String) {
        reply(ex, code, mapOf("ok" to false, "error" to error, "message" to message))
    }

    private fun readBody(ex: HttpExchange): WatchBody? {
        val text = String(ex.requestBody.readNBytes(4096), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, WatchBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    fun handle(ex: HttpExchange): Boolean {
        val me = Api.currentUser(ex)
        if (me == null) {
            fail(ex, 401, "not_signed_in", "You are not signed in.")
            return true
        }
        if (!RateLimit.allow("watch:${me.id}", 240, 60_000L)) {
            fail(ex, 429, "too_many_requests", "Too many requests. Wait a moment.")
            return true
        }
        val path = ex.requestURI.path
        val method = ex.requestMethod
        when {
            path == "/api/watch/join" && method == "POST" -> join(ex, me)
            path == "/api/watch/leave" && method == "POST" -> leave(ex, me)
            path == "/api/watch/state" && method == "GET" -> state(ex, me)
            path == "/api/watch/who" && method == "GET" -> who(ex, me)
            path == "/api/watch/card" && method == "GET" -> card(ex, me)
            path == "/api/watch/info" && method == "GET" -> info(ex, me)
            path == "/api/watch/chat" && method == "GET" -> chatHistory(ex, me)
            path == "/api/watch/chat" && method == "POST" -> say(ex, me)
            path == "/api/watch/chat/voice" && method == "POST" -> sayVoice(ex, me)
            path == "/api/watch/chat-audio" && method == "GET" -> chatAudio(ex, me)
            else -> return false
        }
        return true
    }

    // ------------------------------------------------------------ joining and leaving

    /** The account a username belongs to, or null. Watchers are found by name because that is what a friend's menu has. */
    private fun userIdOf(name: String): Long? = Db.use { c ->
        c.prepareStatement("select id from users where username_lower = ? and banned = false").use { st ->
            st.setString(1, name.trim().lowercase())
            st.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
        }
    }

    /** True when the match has a player this caller is friends with. */
    private fun friendsWithAPlayer(m: OnlineMatch, me: SessionUser): Boolean =
        listOf(m.seatA, m.seatB).any { !it.bot && it.userId != me.id && Matches.areFriends(me.id, it.userId) }

    /** True when a player in the match has blocked the caller, which ends the matter whichever way it was asked. */
    private fun blockedFrom(m: OnlineMatch, me: SessionUser): Boolean =
        listOf(m.seatA, m.seatB).any { !it.bot && it.userId != me.id && Matches.blockedBetween(me.id, it.userId) }

    /**
     * Patch 531: start watching. The match can be named directly (the friend list sends the id it was given) or by the friend's username (the friend's own menu
     * has only the name).
     *
     * Refused: your own match, a match you are playing in of your own, a match you are not a friend of either player in, a match a player has blocked you from, a
     * match that has finished, and the forty-first person watching matches on this server. Each is refused in words the phone can read out.
     */
    private fun join(ex: HttpExchange, me: SessionUser) {
        if (!RateLimit.allow("watchjoin:${me.id}", 30, 60_000L)) {
            fail(ex, 429, "too_many_requests", "Too many attempts. Wait a moment.")
            return
        }
        val b = readBody(ex)
        val asked = (b?.username ?: "").trim()
        var m = Matches.matchOf(b?.id)
        if (m == null && asked.isNotEmpty()) {
            val friendId = userIdOf(asked)
            if (friendId == null) {
                fail(ex, 404, "user_not_found", "No player has that username.")
                return
            }
            m = Matches.activeMatchOf(friendId)
            if (m == null) {
                fail(ex, 404, "not_playing", "$asked is not in a match right now, so there is nothing to watch.")
                return
            }
        }
        if (m == null) {
            fail(ex, 400, "no_match", "Which match?")
            return
        }
        if (m.seatOfUser(me.id) != null) {
            fail(ex, 409, "your_own_match", "You are playing in this match, so there is nothing to watch.")
            return
        }
        if (Matches.activeMatchOf(me.id) != null) {
            fail(ex, 409, "you_are_playing", "You are in a match of your own, so you cannot watch another one.")
            return
        }
        if (blockedFrom(m, me)) {
            fail(ex, 403, "cannot_watch", "You cannot watch this match.")
            return
        }
        if (!friendsWithAPlayer(m, me)) {
            fail(ex, 403, "not_friends", "You can only watch a match one of your friends is playing.")
            return
        }
        if (!m.isWatching(me.id) && Matches.watcherTotal() >= MAX_WATCHERS_TOTAL) {
            fail(ex, 503, "watch_full", "There are already $MAX_WATCHERS_TOTAL people watching matches on this server. Try again in a few minutes.")
            return
        }
        val result = m.addWatcher(me.id, me.username)
        if (!result.ok) {
            fail(ex, 409, result.error, result.message)
            return
        }
        reply(ex, 200, m.watchView(me.username, me.id))
    }

    private fun leave(ex: HttpExchange, me: SessionUser) {
        val b = readBody(ex)
        val m = Matches.matchOf(b?.id ?: query(ex)["id"])
        if (m == null) {
            // The match is gone, which is the same thing to a watcher as having left it.
            reply(ex, 200, mapOf("ok" to true))
            return
        }
        m.removeWatcher(me.id, true)
        reply(ex, 200, mapOf("ok" to true))
    }

    // ------------------------------------------------------------ reading

    /** The match this caller is watching, or null after the refusal has been sent. */
    private fun watching(ex: HttpExchange, me: SessionUser, id: String?): OnlineMatch? {
        val m = Matches.matchOf(id)
        if (m == null) {
            fail(ex, 404, "no_match", "That match has finished.")
            return null
        }
        if (!m.isWatching(me.id)) {
            fail(ex, 403, "not_watching", "You are not watching this match.")
            return null
        }
        m.watchingSeen(me.id)
        return m
    }

    /**
     * Patch 531: what a watcher sees, asked the same way a player's phone asks about its match. The question is held open while nothing has moved, so a ball reaches
     * a watcher's phone when it happens rather than at the next tick of its own clock.
     */
    private fun state(ex: HttpExchange, me: SessionUser) {
        val m = watching(ex, me, query(ex)["id"]) ?: return
        val clientSeq = query(ex)["seq"]?.toLongOrNull()
        val askedWait = (query(ex)["wait"]?.toLongOrNull() ?: 0L).coerceIn(0L, MAX_STATE_HOLD_MS)
        if (clientSeq != null && clientSeq == m.watchSeq && m.phase != Phase.FINISHED) {
            var held = false
            if (askedWait > 0L && WATCH_WAITERS.tryAcquire()) {
                try {
                    held = true
                    m.awaitWatchChange(clientSeq, askedWait)
                } finally {
                    WATCH_WAITERS.release()
                }
            }
            if (clientSeq == m.watchSeq) {
                reply(ex, 200, mapOf("ok" to true, "changed" to false, "seq" to m.watchSeq, "held" to held))
                return
            }
        }
        reply(ex, 200, m.watchView(me.username, me.id))
    }

    /** Patch 531: who is in the room, so a watcher can be told and can ask again. */
    private fun who(ex: HttpExchange, me: SessionUser) {
        val m = watching(ex, me, query(ex)["id"]) ?: return
        reply(ex, 200, mapOf("ok" to true, "watchers" to m.watcherNames()))
    }

    /** Patch 531: the scorecard, built from the same facts and worded by the same phone code as a player's. */
    private fun card(ex: HttpExchange, me: SessionUser) {
        val m = watching(ex, me, query(ex)["id"]) ?: return
        reply(ex, 200, m.card(null))
    }

    /** Patch 531: Match info, the same page a player's Match info is. */
    private fun info(ex: HttpExchange, me: SessionUser) {
        val m = watching(ex, me, query(ex)["id"]) ?: return
        reply(ex, 200, m.info(null))
    }

    private fun chatHistory(ex: HttpExchange, me: SessionUser) {
        val m = watching(ex, me, query(ex)["id"]) ?: return
        reply(ex, 200, m.watchChatAll(me.id))
    }

    // ------------------------------------------------------------ the watchers' room

    private fun say(ex: HttpExchange, me: SessionUser) {
        val b = readBody(ex)
        val m = watching(ex, me, b?.id) ?: return
        // Patch 616: a line from somebody a watcher in this room has blocked is dropped here, and the sender is told what a delivered one is told.
        if (Matches.blockedAmong(me.id, m.watcherAudience(me.id))) {
            reply(ex, 200, mapOf("ok" to true, "seq" to m.watchSeq, "chatId" to 0L))
            return
        }
        val result = m.sayToWatchers(me.id, me.username, b?.text ?: "")
        if (!result.ok) {
            fail(ex, 409, result.error, result.message)
            return
        }
        val body = LinkedHashMap<String, Any?>()
        body["ok"] = true
        body["seq"] = m.watchSeq
        body.putAll(result.data)
        reply(ex, 200, body)
    }

    /** Patch 531: a voice message to the room, sent as the body of the request - the same shape the players' own voice messages use. */
    private fun sayVoice(ex: HttpExchange, me: SessionUser) {
        val m = watching(ex, me, query(ex)["id"]) ?: return
        val seconds = (query(ex)["seconds"]?.toIntOrNull() ?: 0).coerceIn(1, OnlineMatch.MAX_CHAT_SECONDS)
        val bytes = ex.requestBody.readNBytes(OnlineMatch.MAX_CHAT_AUDIO + 1)
        if (bytes.size > OnlineMatch.MAX_CHAT_AUDIO) {
            fail(ex, 413, "too_big", "That recording is too long. Keep it under half a minute.")
            return
        }
        val type = (ex.requestHeaders.getFirst("Content-Type") ?: "audio/mp4").take(60)
        // Patch 616: the same for a recording.
        if (Matches.blockedAmong(me.id, m.watcherAudience(me.id))) {
            reply(ex, 200, mapOf("ok" to true, "seq" to m.watchSeq, "chatId" to 0L))
            return
        }
        val result = m.sayVoiceToWatchers(me.id, me.username, bytes, type, seconds)
        if (!result.ok) {
            fail(ex, 409, result.error, result.message)
            return
        }
        val body = LinkedHashMap<String, Any?>()
        body["ok"] = true
        body["seq"] = m.watchSeq
        body.putAll(result.data)
        reply(ex, 200, body)
    }

    private fun chatAudio(ex: HttpExchange, me: SessionUser) {
        val m = watching(ex, me, query(ex)["id"]) ?: return
        val id = query(ex)["msg"]?.toLongOrNull()
        if (id == null) {
            fail(ex, 400, "bad_message", "Which voice message?")
            return
        }
        val taken = m.takeWatchAudio(me.id, id)
        if (taken == null) {
            fail(ex, 404, "no_audio", "That voice message is not there any more.")
            return
        }
        ex.responseHeaders.add("Content-Type", taken.second)
        ex.responseHeaders.add("Cache-Control", "no-store")
        ex.sendResponseHeaders(200, taken.first.size.toLong())
        ex.responseBody.use { it.write(taken.first) }
    }
}
