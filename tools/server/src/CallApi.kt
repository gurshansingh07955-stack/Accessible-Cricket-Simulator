package com.cricketsim.server

import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Patch 524: the voice call between two players.
 *
 * WHAT CARRIES THE VOICE, AND WHY IT IS NOT WEBRTC. The online server is a plain JDK web server with no socket of any kind: everything online is a
 * request and an answer, and the match view is a question the server keeps open for twelve seconds (MatchApi.MAX_STATE_HOLD_MS). A call rides the
 * same road rather than adding a second one - the same server, the same bearer token, the same held request - because a second road means a second
 * thing to pay for, to secure and to explain. So: one POST per chunk of compressed voice going up, and one held GET coming down, answered the
 * moment there is something to hand over. No relay, no TURN, no card, and it gets through any network the game itself already gets through.
 *
 * WHAT IT COSTS. A chunk is 250 milliseconds of voice, compressed four to one on the phone (Adpcm.kt, in the app), so about 8 KB/s each way and
 * four requests a second each way per player. Nothing here touches the database per chunk: the session is cached in memory for a minute
 * (Api.currentUser), so a call costs the free server about what a match does.
 *
 * NOTHING IS KEPT. A chunk waits in one listener's queue and is gone when it is handed over, and a queue that fills drops its oldest chunk. A lost
 * chunk is a lost syllable, which is what a live call should do; there is no store of anybody's voice and nothing to delete afterwards.
 *
 * THE RING IS EXACT, NOT A GUESS. The friends list's "online" is a two minute guess (users.last_seen) and it is too coarse to ring on: a player who
 * closed the app ninety seconds ago still looks online, and the call would ring into nothing. Instead the phone of a signed-in player holds
 * GET /api/call/ring open, and the server rings only whoever is holding one right now. Nobody holding it means the caller is told at once that the
 * other player is not in the app - which is his own rule (20 December), with no push service and no Firebase.
 *
 * TEAM AGAINST TEAM (patch 544). [Call.participants] is a list, not a pair, and a call of more than two people is mixed on the server (CallMix):
 * whatever each speaker sent in a quarter of a second is added together and handed to each listener as one chunk, so every phone still plays one
 * voice at a time and the phone's audio path is unchanged. A call of two keeps the plain relay it has always had, so nothing about a two person
 * call moves. What a side call still needs is the phone half: the page that shows the side, who has answered, and who has hung up.
 *
 *   POST /api/call/start   {to}                  ring a friend: {callId, to}, or a refusal saying why not
 *   GET  /api/call/ring                          held up to twelve seconds; {call:{callId, from}} or {call:null}
 *   POST /api/call/answer  {callId}              the called player picks it up
 *   POST /api/call/decline {callId}              the called player turns it down
 *   POST /api/call/reply   {callId, text}        turn it down with a short message instead, the way a phone does
 *   POST /api/call/end     {callId}              either player hangs up (or the caller gives up while it rings)
 *   GET  /api/call/status?callId=                where the call stands: ringing, connected, ended and why
 *   POST /api/call/say?callId=                   one chunk of voice, as the body of the request
 *   GET  /api/call/hear?callId=                  the next chunk, held up to three seconds; 204 when there is none
 *
 *   POST /api/call/start-side {matchId}          patch 544: ring every other person on your side of that match
 */
object CallApi {
    /** How long a ring question is held open. The phone's own wait is longer (OnlineCall). */
    private const val RING_HOLD_MS = 12_000L
    /** How long a voice question is held open before it answers "nothing yet". */
    private const val HEAR_HOLD_MS = 3_000L
    /** A phone that has not asked for its rings within this long is not in the app. The hold is twelve seconds, so a live phone always beats it. */
    private const val RING_LIVE_MS = 15_000L
    /** How long a call may ring before it is over by itself, which is what a phone does too. */
    private const val NO_ANSWER_MS = 45_000L
    /** How long an ended call is still remembered, so both phones can read how it ended. */
    private const val KEEP_ENDED_MS = 60_000L
    /** The most one chunk may be. Four times what 250 ms of 16 kHz four-bit voice needs, so a wrong header cannot fill the heap. */
    private const val MAX_CHUNK_BYTES = 16_384
    /** How many chunks may wait for one listener: six seconds of voice. Past that the oldest goes, which is the right thing for live speech. */
    private const val MAX_QUEUE = 24
    /** Held requests of each kind, kept well under the match's own forty so a call can never starve a match (Server.kt has ninety-six threads). */
    private const val MAX_RING_WAITERS = 24
    private const val MAX_AUDIO_WAITERS = 24
    /** Patch 544: one tick of the side call's mixer, which is the length of a chunk of voice. */
    private const val SLOT_MS = 250L
    /** A "cannot talk now" message is a line, not a letter. */
    private const val MAX_REPLY_TEXT = 200

    private val ringWaiters = Semaphore(MAX_RING_WAITERS)
    private val audioWaiters = Semaphore(MAX_AUDIO_WAITERS)
    private val ids = AtomicLong(0)

    /** One chunk of somebody's voice, and who it came from. */
    private class Chunk(val from: Long, val bytes: ByteArray)

    /** What one listener is owed: chunks in the order they were spoken, and nothing kept. */
    private class Line {
        private val queue = LinkedBlockingDeque<Chunk>(MAX_QUEUE)

        fun push(chunk: Chunk) {
            if (!queue.offerLast(chunk)) {
                queue.pollFirst()
                queue.offerLast(chunk)
            }
        }

        fun take(waitMs: Long): Chunk? = try {
            queue.pollFirst(waitMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            null
        }
    }

    /**
     * Patch 544: the side call's mixing desk. One thread per call, ticking a quarter of a second at a time: whatever each speaker deposited in that
     * tick is added into every other listener's chunk and handed to the queue the phone already reads. A tick with nothing in it sends nothing, so a
     * quiet side costs nothing at all.
     */
    private class Mixer(private val call: Call) {
        private val deposits = ConcurrentHashMap<Long, ShortArray>()

        @Volatile private var running = true

        /** One speaker's chunk, opened and held until the next tick. A later chunk from the same speaker in the same tick replaces it. */
        fun deposit(from: Long, bytes: ByteArray) {
            val pcm = ShortArray(CallMix.SAMPLES)
            val n = CallMix.decode(bytes, pcm)
            if (n > 0) deposits[from] = pcm
        }

        fun stop() {
            running = false
        }

        fun start() {
            val thread = Thread({
                while (running && call.state == "connected") {
                    try {
                        Thread.sleep(SLOT_MS)
                    } catch (e: InterruptedException) {
                        break
                    }
                    tick()
                }
            }, "call-mix-" + call.id)
            thread.isDaemon = true
            thread.start()
        }

        private fun tick() {
            if (deposits.isEmpty()) return
            val spoken = HashMap(deposits)
            deposits.clear()
            for (listener in call.participants) {
                val heard = ArrayList<ShortArray>()
                for ((speaker, pcm) in spoken) if (speaker != listener) heard.add(pcm)
                if (heard.isEmpty()) continue
                call.lineFor(listener).push(Chunk(0L, CallMix.mix(heard)))
            }
        }
    }

    /** A ring waiting for one player's phone. */
    private class Ring(val callId: String, val from: String)

    /** One call. Its participants are a list so a team call is the same object later. */
    private class Call(
        val id: String,
        val starter: Long,
        val participants: List<Long>,
        val names: Map<Long, String>
    ) {
        /** ringing, connected or ended. */
        @Volatile var state = "ringing"
        /** Why it ended, in words a phone can say: declined, replied, hung_up, cancelled, no_answer, gone. */
        @Volatile var reason = ""
        /** Who ended it, by username, so the other phone can say so. Empty when nobody did. */
        @Volatile var endedBy = ""
        /** The "cannot talk now" line, when the call was turned down with a message. */
        @Volatile var replyText = ""
        @Volatile var startedAt = System.currentTimeMillis()
        @Volatile var endedAt = 0L
        // Patch 544: the mixing desk, for a call of more than two people. Null for a two person call, which needs none.
        @Volatile var mixer: Mixer? = null
        private val lines = ConcurrentHashMap<Long, Line>()

        fun isParticipant(user: Long): Boolean = participants.contains(user)

        /** The other side's name, for a two person call. A team call's page will want the list instead. */
        fun otherName(user: Long): String =
            participants.firstOrNull { it != user }?.let { names[it] } ?: ""

        fun lineFor(user: Long): Line = lines.getOrPut(user) { Line() }

        /** One chunk of [from]'s voice, owed to everybody else in the call. In a side call it goes to the mixer instead. */
        fun push(from: Long, bytes: ByteArray) {
            val desk = mixer
            if (desk != null) {
                desk.deposit(from, bytes)
                return
            }
            for (p in participants) if (p != from) lineFor(p).push(Chunk(from, bytes))
        }
    }

    private val calls = ConcurrentHashMap<String, Call>()
    /** Who is in a call right now, so a second call is refused rather than half made. */
    private val inCall = ConcurrentHashMap<Long, String>()
    /** The last time each player's phone asked for its rings, which is what "in the app" means here. */
    private val ringPolls = ConcurrentHashMap<Long, Long>()
    /** Rings waiting for each player's phone. */
    private val ringBoxes = ConcurrentHashMap<Long, LinkedBlockingDeque<Ring>>()

    /** What a call request sends. */
    class CallBody(val to: String? = null, val callId: String? = null, val text: String? = null, val matchId: String? = null)

    // ------------------------------------------------------------ plumbing

    private fun fail(ex: HttpExchange, code: Int, error: String, message: String, extra: Map<String, Any?> = emptyMap()) {
        val body = LinkedHashMap<String, Any?>()
        body["ok"] = false
        body["error"] = error
        body["message"] = message
        body.putAll(extra)
        reply(ex, code, body)
    }

    private fun readBody(ex: HttpExchange): CallBody? {
        val text = String(ex.requestBody.readNBytes(4096), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, CallBody::class.java) } catch (e: Exception) { null }
    }

    /** Writes raw bytes back, which is what a chunk of voice is. */
    private fun sendBytes(ex: HttpExchange, code: Int, bytes: ByteArray, from: Long) {
        ex.responseHeaders.set("Content-Type", "application/octet-stream")
        ex.responseHeaders.set("Cache-Control", "no-store")
        ex.responseHeaders.set("X-Call-From", from.toString())
        ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1L else bytes.size.toLong())
        if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
        ex.close()
    }

    fun handle(ex: HttpExchange) {
        val me = Api.currentUser(ex)
        if (me == null) {
            fail(ex, 401, "not_signed_in", "You are not signed in.")
            return
        }
        reap()
        val path = ex.requestURI.path
        val method = ex.requestMethod
        when {
            path == "/api/call/start" && method == "POST" -> start(ex, me)
            // Patch 544: a call across a whole side.
            path == "/api/call/start-side" && method == "POST" -> startSide(ex, me)
            path == "/api/call/ring" && method == "GET" -> ring(ex, me)
            path == "/api/call/answer" && method == "POST" -> answer(ex, me)
            path == "/api/call/decline" && method == "POST" -> turnDown(ex, me, false)
            path == "/api/call/reply" && method == "POST" -> turnDown(ex, me, true)
            path == "/api/call/end" && method == "POST" -> end(ex, me)
            path == "/api/call/status" && method == "GET" -> status(ex, me)
            path == "/api/call/say" && method == "POST" -> say(ex, me)
            path == "/api/call/hear" && method == "GET" -> hear(ex, me)
            else -> fail(ex, 404, "not_found", "Unknown request.")
        }
    }

    /** Ends calls that have run out of time, and forgets ended ones once both phones have had their chance to read them. */
    private fun reap() {
        val now = System.currentTimeMillis()
        for (call in calls.values) {
            if (call.state == "ringing" && now - call.startedAt > NO_ANSWER_MS) {
                finish(call, "no_answer", "")
            } else if (call.state == "ended" && call.endedAt > 0 && now - call.endedAt > KEEP_ENDED_MS) {
                calls.remove(call.id)
            }
        }
    }

    /** Ends a call and lets everybody go, once. */
    private fun finish(call: Call, reason: String, by: String) {
        synchronized(call) {
            if (call.state == "ended") return
            call.state = "ended"
            call.reason = reason
            call.endedBy = by
            call.endedAt = System.currentTimeMillis()
        }
        call.mixer?.stop()
        for (p in call.participants) inCall.remove(p, call.id)
        for (p in call.participants) ringBoxes[p]?.clear()
    }

    /** The call named in the request, or null after answering the phone with why there is none. */
    private fun callOrFail(ex: HttpExchange, me: SessionUser, fromBody: String? = null): Call? {
        val id = query(ex)["callId"]?.trim().orEmpty().ifEmpty { fromBody?.trim().orEmpty() }
        if (id.isEmpty()) {
            fail(ex, 400, "bad_call", "Which call?")
            return null
        }
        val call = calls[id]
        if (call == null || !call.isParticipant(me.id)) {
            fail(ex, 404, "no_call", "That call is over.")
            return null
        }
        return call
    }

    /** A player by username, or null. */
    private class Person(val id: Long, val username: String)

    private fun person(username: String): Person? = Db.use { c ->
        c.prepareStatement("select id, username from users where username_lower = ? and banned = false").use { st ->
            st.setString(1, username.trim().lowercase())
            st.executeQuery().use { rs -> if (rs.next()) Person(rs.getLong(1), rs.getString(2)) else null }
        }
    }

    /** True when these two are friends and neither has blocked the other. A call is a friend's thing, like a challenge. */
    private fun mayCall(a: Long, b: Long): String {
        val low = if (a < b) a else b
        val high = if (a < b) b else a
        return Db.use { c ->
            val blocked = c.prepareStatement("select 1 from blocks where (blocker = ? and blocked = ?) or (blocker = ? and blocked = ?)").use { st ->
                st.setLong(1, a); st.setLong(2, b); st.setLong(3, b); st.setLong(4, a)
                st.executeQuery().use { rs -> rs.next() }
            }
            val status = c.prepareStatement("select status from friendships where user_a = ? and user_b = ?").use { st ->
                st.setLong(1, low); st.setLong(2, high)
                st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
            }
            when {
                blocked -> "blocked"
                status != "accepted" -> "not_friends"
                else -> ""
            }
        }
    }

    // ------------------------------------------------------------ ringing

    private fun start(ex: HttpExchange, me: SessionUser) {
        if (!RateLimit.allow("callstart:${me.id}", 20, 3_600_000L)) {
            fail(ex, 429, "too_many_requests", "You have started a lot of calls. Try again later.")
            return
        }
        val name = (readBody(ex)?.to ?: "").trim()
        if (name.isEmpty()) {
            fail(ex, 400, "bad_player", "Who do you want to call?")
            return
        }
        val target = person(name)
        if (target == null) {
            fail(ex, 404, "user_not_found", "No player has that username.")
            return
        }
        if (target.id == me.id) {
            fail(ex, 400, "that_is_you", "That is your own account.")
            return
        }
        when (mayCall(me.id, target.id)) {
            "blocked" -> {
                fail(ex, 409, "blocked", "You cannot call " + target.username + ".")
                return
            }
            "not_friends" -> {
                fail(ex, 409, "not_friends", "You are not friends with " + target.username + ".")
                return
            }
        }
        if (inCall.containsKey(me.id)) {
            fail(ex, 409, "already_in_call", "You are already on a call.")
            return
        }
        if (inCall.containsKey(target.id)) {
            fail(ex, 409, "busy", target.username + " is on another call right now.")
            return
        }
        // The one exact test of "in the app": their phone is holding a ring question open right now. See the class comment.
        val lastPoll = ringPolls[target.id] ?: 0L
        if (System.currentTimeMillis() - lastPoll > RING_LIVE_MS) {
            fail(
                ex, 409, "not_in_app",
                target.username + " is not in the app right now, so the call cannot ring. A call only works while you both have the game open."
            )
            return
        }
        val call = Call(
            "call-" + ids.incrementAndGet() + "-" + (System.currentTimeMillis() % 100_000L),
            me.id,
            listOf(me.id, target.id),
            mapOf(me.id to me.username, target.id to target.username)
        )
        calls[call.id] = call
        inCall[me.id] = call.id
        inCall[target.id] = call.id
        val box = ringBoxes.getOrPut(target.id) { LinkedBlockingDeque(4) }
        box.offerLast(Ring(call.id, me.username))
        reply(ex, 200, mapOf("ok" to true, "callId" to call.id, "to" to target.username))
    }

    /** Patch 544: starts the mixing desk for a call, once. */
    private fun startMixer(call: Call) {
        synchronized(call) {
            if (call.mixer != null) return
            val desk = Mixer(call)
            call.mixer = desk
            desk.start()
        }
    }

    /**
     * Patch 544: a call across a whole side, which is what makes team against team a team.
     *
     * The side is the match's own list of people, so nobody is called who is not on it, and nobody who has handed his players to the computer (away) is
     * rung - he is not there to answer. It is not a friendship test: being on a side together is the consent, which is the same reason the side room
     * needs no second invitation. A person whose phone is not in the app is left out rather than making the whole call fail, and if that leaves nobody
     * the caller is told so in words.
     */
    private fun startSide(ex: HttpExchange, me: SessionUser) {
        if (!RateLimit.allow("callstart:${me.id}", 20, 3_600_000L)) {
            fail(ex, 429, "too_many_requests", "You have started a lot of calls. Try again later.")
            return
        }
        val matchId = (readBody(ex)?.matchId ?: "").trim()
        if (matchId.isEmpty()) {
            fail(ex, 400, "bad_match", "Which match?")
            return
        }
        val match = Matches.matchOf(matchId)
        if (match == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        val seat = match.seatOfUser(me.id)
        if (seat == null) {
            fail(ex, 409, "not_playing", "You are not playing in that match.")
            return
        }
        if (seat.members.size < 2) {
            fail(ex, 409, "nobody_on_side", "You are on your own on this side, so there is nobody to call.")
            return
        }
        if (inCall.containsKey(me.id)) {
            fail(ex, 409, "already_in_call", "You are already on a call.")
            return
        }
        val now = System.currentTimeMillis()
        val targets = seat.members.filter {
            it.userId != me.id && !it.away && !inCall.containsKey(it.userId) && now - (ringPolls[it.userId] ?: 0L) <= RING_LIVE_MS
        }
        if (targets.isEmpty()) {
            fail(ex, 409, "not_in_app", "Nobody else on your side has the game open right now, so the call cannot ring.")
            return
        }
        val people = ArrayList<Long>()
        people.add(me.id)
        for (t in targets) people.add(t.userId)
        val names = LinkedHashMap<Long, String>()
        names[me.id] = me.username
        for (t in targets) names[t.userId] = t.username
        val call = Call("call-" + ids.incrementAndGet() + "-" + (now % 100_000L), me.id, people, names)
        calls[call.id] = call
        for (p in people) inCall[p] = call.id
        for (t in targets) ringBoxes.getOrPut(t.userId) { LinkedBlockingDeque(4) }.offerLast(Ring(call.id, me.username))
        reply(ex, 200, mapOf("ok" to true, "callId" to call.id, "participants" to people.map { names[it] ?: "" }))
    }

    private fun ring(ex: HttpExchange, me: SessionUser) {
        if (!ringWaiters.tryAcquire()) {
            // No held request to spare: answer at once and let the phone ask again, exactly as a held match question does past forty.
            reply(ex, 200, mapOf("ok" to true, "call" to null))
            return
        }
        try {
            ringPolls[me.id] = System.currentTimeMillis()
            val box = ringBoxes.getOrPut(me.id) { LinkedBlockingDeque(4) }
            val taken = try {
                box.pollFirst(RING_HOLD_MS, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                null
            } finally {
                // A phone that is asking for its rings is in the app, whether or not one came.
                ringPolls[me.id] = System.currentTimeMillis()
            }
            val call = if (taken == null) null else calls[taken.callId]
            if (taken == null || call == null || call.state == "ended") {
                reply(ex, 200, mapOf("ok" to true, "call" to null))
                return
            }
            reply(
                ex, 200,
                mapOf(
                    "ok" to true,
                    "call" to mapOf(
                        "callId" to call.id,
                        "from" to taken.from,
                        "participants" to call.participants.map { call.names[it] ?: "" }
                    )
                )
            )
        } finally {
            ringWaiters.release()
        }
    }

    // ------------------------------------------------------------ answering

    private fun answer(ex: HttpExchange, me: SessionUser) {
        val call = callOrFail(ex, me, readBody(ex)?.callId) ?: return
        synchronized(call) {
            if (call.state == "ended") {
                fail(ex, 409, "call_over", "That call is over.")
                return
            }
            if (call.starter == me.id) {
                fail(ex, 409, "not_yours_to_answer", "That call is yours; you are waiting for them to answer.")
                return
            }
            if (call.state != "ringing") {
                reply(ex, 200, mapOf("ok" to true, "state" to call.state, "peer" to call.otherName(me.id)))
                return
            }
            call.state = "connected"
        }
        for (p in call.participants) ringBoxes[p]?.clear()
        // Patch 544: a side call is mixed from the moment somebody answers. A two person call is not mixed at all.
        if (call.participants.size > 2) startMixer(call)
        reply(
            ex, 200,
            mapOf(
                "ok" to true, "state" to "connected", "peer" to call.otherName(me.id),
                "participants" to call.participants.map { call.names[it] ?: "" }
            )
        )
    }

    /** Turns a call down, either plainly or with a line the caller hears. */
    private fun turnDown(ex: HttpExchange, me: SessionUser, withText: Boolean) {
        val body = readBody(ex)
        val call = callOrFail(ex, me, body?.callId) ?: return
        if (withText) {
            val text = (body?.text ?: "").trim().take(MAX_REPLY_TEXT)
            if (text.isEmpty()) {
                fail(ex, 400, "bad_text", "Type the message you want to send.")
                return
            }
            call.replyText = text
        }
        if (call.state == "connected") {
            // Already talking: this is an ordinary hang up, and the other phone says who did it.
            finish(call, "hung_up", me.username)
        } else {
            finish(call, if (withText) "replied" else "declined", me.username)
        }
        reply(ex, 200, mapOf("ok" to true))
    }

    private fun end(ex: HttpExchange, me: SessionUser) {
        val call = callOrFail(ex, me, readBody(ex)?.callId) ?: return
        val reason = if (call.state == "ringing") {
            if (call.starter == me.id) "cancelled" else "declined"
        } else {
            "hung_up"
        }
        finish(call, reason, me.username)
        reply(ex, 200, mapOf("ok" to true))
    }

    private fun status(ex: HttpExchange, me: SessionUser) {
        val call = callOrFail(ex, me) ?: return
        reply(
            ex, 200,
            mapOf(
                "ok" to true,
                "state" to call.state,
                "reason" to call.reason,
                "endedBy" to call.endedBy,
                "reply" to call.replyText,
                "peer" to call.otherName(me.id),
                "participants" to call.participants.map { call.names[it] ?: "" },
                "seconds" to ((if (call.endedAt > 0) call.endedAt else System.currentTimeMillis()) - call.startedAt) / 1000
            )
        )
    }

    // ------------------------------------------------------------ the voice itself

    private fun say(ex: HttpExchange, me: SessionUser) {
        if (!RateLimit.allow("callsay:${me.id}", 1_200, 60_000L)) {
            fail(ex, 429, "too_many_requests", "Too many voice chunks. Wait a moment.")
            return
        }
        val call = callOrFail(ex, me) ?: return
        if (call.state != "connected") {
            fail(ex, 409, "not_connected", "That call is not connected.")
            return
        }
        val bytes = ex.requestBody.readNBytes(MAX_CHUNK_BYTES + 1)
        if (bytes.isEmpty()) {
            fail(ex, 400, "empty_chunk", "There was no voice in that chunk.")
            return
        }
        if (bytes.size > MAX_CHUNK_BYTES) {
            fail(ex, 413, "too_big", "That chunk was too big.")
            return
        }
        call.push(me.id, bytes)
        reply(ex, 200, mapOf("ok" to true))
    }

    private fun hear(ex: HttpExchange, me: SessionUser) {
        if (!RateLimit.allow("callhear:${me.id}", 1_800, 60_000L)) {
            fail(ex, 429, "too_many_requests", "Too many voice questions. Wait a moment.")
            return
        }
        val call = callOrFail(ex, me) ?: return
        if (!audioWaiters.tryAcquire()) {
            sendBytes(ex, 204, ByteArray(0), 0L)
            return
        }
        try {
            val chunk = call.lineFor(me.id).take(HEAR_HOLD_MS)
            if (chunk == null) sendBytes(ex, 204, ByteArray(0), 0L) else sendBytes(ex, 200, chunk.bytes, chunk.from)
        } finally {
            audioWaiters.release()
        }
    }
}
