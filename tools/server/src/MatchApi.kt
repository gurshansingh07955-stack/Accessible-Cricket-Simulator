package com.cricketsim.server

import com.cricketsim.logic.CatchOutcome
import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.CoinSide
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.StadiumData
import com.google.gson.JsonSyntaxException
import com.sun.net.httpserver.HttpExchange
import java.nio.charset.StandardCharsets

/**
 * The online match calls (patch 195). Every call needs a signed-in player (Authorization: Bearer <token>). Answers are JSON like the account calls.
 *
 *   GET  /api/match/teams                     the teams and formats a player can pick
 *   GET  /api/match/active                    the match the player is in right now (so the app can go back to it), if any
 *   POST /api/match/practice  {format, teamId, opponentTeamId?, difficulty?}   a match against the computer, at once, no rating
 *   POST /api/match/queue     {format, teamId}                    join random matchmaking;  GET /api/match/queue  says waiting or matched;  POST /api/match/queue/cancel
 *   POST /api/match/challenge {username, format, teamId}          challenge a friend;  GET /api/match/challenges  lists them
 *   POST /api/match/challenge/accept {challengeId, teamId} | /decline {challengeId} | /cancel {challengeId}
 *   GET  /api/match/state?id=..&seq=..         what this player sees now (changed:false if nothing has changed since seq)
 *   POST /api/match/call   {id, call: "heads"|"tails"}            the caller calls the coin (patch 201); the coin decides who won the toss
 *   POST /api/match/toss   {id, decision: "bat"|"bowl"}           the toss winner chooses
 *   POST /api/match/bowler {id, bowlerId?}                        at the start of an over: keep the bowler (leave bowlerId out) or choose another
 *   POST /api/match/bowl   {id, angle, line, variation, speedKmh, lengthFraction, maxLengthFraction, curveFraction}
 *   POST /api/match/shot   {id, footwork, shot, intent?, screenReader?}   answer: leadInMs, intervalMs, pulses: start your buzz timer when this arrives
 *   POST /api/match/tap    {id, tapMs} or {id, missed: true}      tapMs counted from when the shot answer arrived
 *   POST /api/match/forfeit {id}
 *   GET  /api/match/card?id=..                 the scorecard: both innings' batting and bowling figures (patch 201)
 *   GET  /api/match/info?id=..                 Match info: the elevens, the ground, the toss and the weather (patch 201)
 *   GET  /api/match/field?id=..                the field for the bowling side, and the eleven that can be placed (patches 202 and 203)
 *   POST /api/match/appeal {id, appealed}      the fielding side's answer to an appeal (patch 203); the umpire's answer is withheld from that phone until it
 *                                              has answered (patch 494), and  POST /api/match/appeal-played {id}  says the umpire's line has been played out
 *   POST /api/match/review {id, review}        the batting side's answer to a review (patch 203)
 *   POST /api/match/field  {id, placements:[{playerId, sector, depth, variant?}]}   the fielding side sets its own field (patch 203)
 *   POST /api/match/fielding {id, mode}         this player's fielding setting: AUTOMATIC, HALF_MANUAL or FULL_MANUAL (patch 204)
 *   POST /api/match/fielding-answer {id, outcome}   his answer to a fielding chance: TAKEN, DROPPED or COMPUTER (patch 204)
 *   POST /api/match/field-review {id, review}  the fielding side's answer to a review of a not out (patch 205)
 *   POST /api/match/run {id, attempt, byButtons}  the batter on the run page: true is going for the next run, false is staying. The server makes the throw
 *                                              itself, so the phone sends no verdict (patch 493);  POST /api/match/run-played {id}  the run page's last line has
 *                                              been played out, so the ball behind it is counted now (patch 493)
 *   POST /api/match/chat   {id, text}          a message to the other player (patch 519);  GET /api/match/chat?id=..  the whole conversation
 *   POST /api/match/chat/voice?id=..&seconds=  a voice message, as the body of the request;  GET /api/match/chat-audio?id=..&msg=..  the other player's
 *                                              recording, kept for three minutes and then deleted (patch 520)
 *   GET  /api/leaderboard?limit=20             the top ratings;   GET /api/profile?username=..   one player's rating, record and rank (no username = your own)
 */
object MatchApi {
    /**
     * Patch 237: how long a phone's question about its match may be kept open, and how many may be open at once. Twelve seconds is well inside the phone's own wait for an
     * answer and well inside any proxy's idle limit. A held question is a sleeping thread: it costs no processor time at all.
     * Patch 240: forty at once, not sixteen, with ninety-six threads behind them (Server.kt). Two players in a match hold one question each, so forty held questions put
     * twenty matches on the held path instead of eight. Measured on the live server, a match whose questions are held costs about 0.16 requests a second and a match that has
     * fallen back to polling costs about two, so this is what keeps a full server quiet. Fifty-six threads are still free for the match clock and for players acting, and a
     * held thread is asleep, so the extra threads cost no processor time. Past forty, a phone is answered at once and simply asks again, which is exactly how it worked
     * before patch 237.
     */
    private const val MAX_STATE_HOLD_MS = 12_000L
    private val STATE_WAITERS = java.util.concurrent.Semaphore(40)

    private fun fail(ex: HttpExchange, code: Int, error: String, message: String, extra: Map<String, Any?> = emptyMap()) {
        val body = LinkedHashMap<String, Any?>()
        body["ok"] = false
        body["error"] = error
        body["message"] = message
        body.putAll(extra)
        reply(ex, code, body)
    }

    private fun readBody(ex: HttpExchange): MatchBody? {
        val text = String(ex.requestBody.readNBytes(4096), StandardCharsets.UTF_8)
        return try { gson.fromJson(text, MatchBody::class.java) } catch (e: JsonSyntaxException) { null }
    }

    fun handle(ex: HttpExchange) {
        val me = Api.currentUser(ex)
        if (me == null) {
            fail(ex, 401, "not_signed_in", "You are not signed in.")
            return
        }
        if (!RateLimit.allow("match:${me.id}", 400, 60_000L)) {
            fail(ex, 429, "too_many_requests", "Too many requests. Wait a moment.")
            return
        }
        val path = ex.requestURI.path
        val method = ex.requestMethod
        when {
            path == "/api/leaderboard" && method == "GET" -> leaderboard(ex)
            path == "/api/profile" && method == "GET" -> profile(ex, me)
            path == "/api/match/teams" && method == "GET" -> teams(ex)
            path == "/api/match/active" && method == "GET" -> active(ex, me)
            path == "/api/match/practice" && method == "POST" -> practice(ex, me)
            path == "/api/match/queue" && method == "POST" -> joinQueue(ex, me)
            path == "/api/match/queue" && method == "GET" -> queueStatus(ex, me)
            path == "/api/match/queue/cancel" && method == "POST" -> cancelQueue(ex, me)
            path == "/api/match/challenge" && method == "POST" -> challenge(ex, me)
            path == "/api/match/challenges" && method == "GET" -> challenges(ex, me)
            path == "/api/match/challenge/accept" && method == "POST" -> acceptChallenge(ex, me)
            path == "/api/match/challenge/decline" && method == "POST" -> endChallenge(ex, me, true)
            path == "/api/match/challenge/cancel" && method == "POST" -> endChallenge(ex, me, false)
            path == "/api/match/state" && method == "GET" -> state(ex, me)
            // Patch 539: joining a side of a match that has not started. It is not an action on a match the caller is in, because he is not in it
            // until this answer, so it is answered before the match's own actions are looked at.
            path == "/api/match/join" && method == "POST" -> joinMatch(ex, me)
            // Patch 519: the whole chat of this match, for the page that shows every message rather than the newest few.
            path == "/api/match/chat" && method == "GET" -> chatHistory(ex, me)
            path == "/api/match/card" && method == "GET" -> card(ex, me)
            path == "/api/match/info" && method == "GET" -> info(ex, me)
            path == "/api/match/field" && method == "GET" -> field(ex, me)
            // Patch 520: a voice message goes up as the body of the request and comes down as bytes, so both of these are handled before the match's
            // ordinary JSON actions and are deliberately not routed through them.
            path == "/api/match/chat/voice" && method == "POST" -> chatVoice(ex, me)
            path == "/api/match/chat-audio" && method == "GET" -> chatAudio(ex, me)
            path.startsWith("/api/match/") && method == "POST" -> act(ex, me, path.removePrefix("/api/match/"))
            else -> fail(ex, 404, "not_found", "Unknown request.")
        }
    }

    // ------------------------------------------------------------ lists

    private fun teams(ex: HttpExchange) {
        val teamList = Matches.rosterTeams.sortedBy { it.name }.map { mapOf("id" to it.id, "name" to it.name) }
        val formats = Matches.FORMAT_NAMES.map { mapOf("key" to it.key, "name" to it.value) }
        reply(ex, 200, mapOf("ok" to true, "teams" to teamList, "formats" to formats))
    }

    private fun active(ex: HttpExchange, me: SessionUser) {
        val m = Matches.activeMatchOf(me.id)
        reply(ex, 200, mapOf("ok" to true, "matchId" to m?.id))
    }

    // ------------------------------------------------------------ starting a match

    private class Picked(val formatKey: String, val team: com.cricketsim.logic.Team)

    /** Checks the format and team in a request; sends the error and returns null if they are wrong. */
    private fun pick(ex: HttpExchange, b: MatchBody?): Picked? {
        val formatKey = (b?.format ?: "").trim().uppercase()
        if (!Matches.FORMATS.containsKey(formatKey)) {
            fail(ex, 400, "bad_format", "Choose a format: T20, T10, FIVE_OVERS, ONE_OVER or ODI.")
            return null
        }
        val team = Matches.teamById(b?.teamId)
        if (team == null) {
            fail(ex, 400, "bad_team", "Choose a team.")
            return null
        }
        return Picked(formatKey, team)
    }

    /**
     * Patch 662: what a player picked for himself on the ordinary pre-match screens: the eleven he wants his side to play, and the ground he wants to host the
     * match. Either can be null, which is what a phone on an older build sends and what the server used to do by itself.
     */
    private class Chosen(val xi: CricketData.AutoXIResult?, val ground: Stadium?)

    /**
     * Patch 663: what a request's eleven came to: the side's eleven, or the words to refuse it with. Exactly one of the two is set, and both are null when the
     * request carried no eleven at all - which is what a phone on an older build sends, and what the server has always done by itself.
     */
    class XIRead(val xi: CricketData.AutoXIResult?, val refusal: String?)

    /** Patch 663: two names are the same player when they read the same, whatever a phone did with spaces and capitals. */
    private fun sameName(a: String, b: String): Boolean = a.trim().equals(b.trim(), ignoreCase = true)

    /** Patch 663: "A", "A and B", "A, B and C" - the words for a list of players, so a refusal names them the way a person says them. */
    private fun spokenList(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        2 -> names[0] + " and " + names[1]
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    /**
     * Patch 663: reads an eleven out of the names a phone sent for it, and says in words why it cannot be played when it cannot.
     *
     * The eleven travels as players' NAMES rather than their ids, and that is the whole of this patch. A player's id is a fresh UUID made when a process builds
     * the squads (CricketData.createPlayer), so the ids a phone holds have never been seen by the server and never can be: patch 662 sent those ids, not one of
     * them was found in the server's own copy of the squad, and every ordinary eleven was refused as not being eleven different players. A name is the one thing
     * both sides hold for the same player: a game team's players cannot be renamed (Customisation.saveEdit changes the role, the ratings, the batting hand and
     * the bowling style, and keys the edit by the player's name), so the names that arrive here are the names the server holds.
     *
     * What is still refused is what genuinely cannot be played online: a player the person added to his own squad on the phone, whose name the game's squad does
     * not have, the same player twice, or a number of players that is not eleven. A refusal names the players it is about, because "pick your eleven again"
     * tells a person to do the thing he has just done.
     *
     * The three jobs are optional: with none named, the automatic pick's jobs are used where they are in his eleven, so a side always has a captain and a
     * wicketkeeper. The eleven comes back in the order it was sent, which is already its batting order.
     */
    fun readXI(
        team: com.cricketsim.logic.Team,
        names: List<String>,
        captain: String?,
        viceCaptain: String?,
        wicketkeeper: String?
    ): XIRead {
        if (names.isEmpty()) return XIRead(null, null)
        if (names.size != 11) {
            return XIRead(null, "Your eleven has " + names.size + " players in it. An online match is played with eleven, so pick your eleven again.")
        }
        val players = ArrayList<com.cricketsim.logic.Player>(11)
        val notInSquad = ArrayList<String>()
        for (name in names) {
            val player = team.players.firstOrNull { sameName(it.name, name) }
            if (player == null) notInSquad.add(name) else players.add(player)
        }
        if (notInSquad.isNotEmpty()) {
            val who = spokenList(notInSquad)
            val words = if (notInSquad.size == 1) {
                who + " is not in " + team.name + "'s squad in the game, so an online match cannot play him. Pick your eleven without him."
            } else {
                who + " are not in " + team.name + "'s squad in the game, so an online match cannot play them. Pick your eleven without them."
            }
            return XIRead(null, words)
        }
        val twice = players.groupBy { it.id }.filter { it.value.size > 1 }.keys.map { id -> players.first { it.id == id }.name }
        if (twice.isNotEmpty()) {
            return XIRead(null, "Your eleven has " + spokenList(twice) + " in it more than once, so it is not eleven different players. Pick your eleven again.")
        }
        val auto = CricketData.autoSelectPlayingXI(team)
        fun autoName(id: String?): String? = id?.let { wanted -> team.players.firstOrNull { it.id == wanted }?.name }
        fun named(said: String?, fallback: String?): String {
            val his = said?.trim()?.takeIf { it.isNotEmpty() }?.let { one -> players.firstOrNull { sameName(it.name, one) }?.name }
            if (his != null) return his
            val automatic = autoName(fallback)?.let { one -> players.firstOrNull { sameName(it.name, one) }?.name }
            return automatic ?: players.first().name
        }
        fun playerNamed(name: String) = players.first { sameName(it.name, name) }
        val captainName = named(captain, auto.captainId)
        val viceName = named(viceCaptain, auto.viceCaptainId).takeIf { !sameName(it, captainName) }
            ?: players.first { !sameName(it.name, captainName) }.name
        val keeperName = named(wicketkeeper, auto.wicketkeeperId)
        return XIRead(
            CricketData.AutoXIResult(players, playerNamed(captainName).id, playerNamed(viceName).id, playerNamed(keeperName).id),
            null
        )
    }

    /**
     * Patch 662: reads and checks the eleven and the ground out of a request. Sends the refusal and returns null when either is wrong, the same way [pick] does,
     * so the caller only has to `?: return`.
     *
     * The eleven itself is read and checked by [readXI]. The ground has to be one of the game's grounds, for the same reason: a match on a ground the game does
     * not have is not a match anybody can play.
     */
    private fun chosen(ex: HttpExchange, b: MatchBody?, team: com.cricketsim.logic.Team): Chosen? {
        val names = b?.xiNames?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val read = readXI(team, names, b?.captainName, b?.viceCaptainName, b?.wicketkeeperName)
        val refusal = read.refusal
        if (refusal != null) {
            fail(ex, 400, "bad_xi", refusal)
            return null
        }
        val xi = read.xi
        val wanted = b?.stadiumId?.trim()?.takeIf { it.isNotEmpty() }
        var ground: Stadium? = null
        if (wanted != null) {
            ground = StadiumData.getAllStadiums().firstOrNull { it.id == wanted }
            if (ground == null) {
                fail(ex, 400, "bad_ground", "That ground is not one of the game's grounds. Choose your ground again.")
                return null
            }
        }
        return Chosen(xi, ground)
    }

    /** True (after sending the error) if this player is already in an unfinished match. */
    private fun alreadyInMatch(ex: HttpExchange, userId: Long): Boolean {
        val m = Matches.activeMatchOf(userId) ?: return false
        fail(ex, 409, "already_in_match", "You are already in a match.", mapOf("matchId" to m.id))
        return true
    }

    private fun practice(ex: HttpExchange, me: SessionUser) {
        val b = readBody(ex)
        val picked = pick(ex, b) ?: return
        if (alreadyInMatch(ex, me.id)) return
        val opponentTeam = Matches.teamById(b?.opponentTeamId)?.takeIf { it.id != picked.team.id }
            ?: Matches.rosterTeams.filter { it.id != picked.team.id }.random()
        // Patch 238: a practice match takes a place like any other, and when there are none left he is told so in words instead of being left on a screen that does nothing.
        // Patch 263: the difficulty the person set on his own phone, sent with the request. Missing or unknown means MEDIUM, which is what every practice match played before this.
        val difficulty = when ((b?.difficulty ?: "").trim().uppercase()) {
            "EASY" -> Difficulty.EASY
            "HARD" -> Difficulty.HARD
            "HARDEST" -> Difficulty.HARDEST
            else -> Difficulty.MEDIUM
        }
        // Patch 662: his eleven and his ground. A practice match has no opponent to pick a ground, so his is the ground it is played on.
        val choice = chosen(ex, b, picked.team) ?: return
        val m = Matches.createMatch(
            Matches.seatFor(me.id, me.username, picked.team, choice.xi, choice.ground),
            Matches.botSeat(opponentTeam), picked.formatKey, false, difficulty
        )
        if (m == null) {
            fail(ex, 503, "server_full", Matches.fullMessage(), mapOf("matchesInPlay" to Matches.liveMatchCount(), "limit" to Matches.MAX_LIVE_MATCHES))
            return
        }
        reply(ex, 200, mapOf("ok" to true, "matchId" to m.id))
    }

    private fun joinQueue(ex: HttpExchange, me: SessionUser) {
        val b = readBody(ex)
        val picked = pick(ex, b) ?: return
        if (alreadyInMatch(ex, me.id)) return
        // Patch 662: his eleven and his ground wait in the queue with him, because the opponent who joins him is not known yet.
        val choice = chosen(ex, b, picked.team) ?: return
        Matches.joinQueue(me.id, me.username, picked.team, picked.formatKey, choice.xi, choice.ground)
        val entry = Matches.queueEntryOf(me.id)
        reply(ex, 200, mapOf("ok" to true, "matchId" to entry?.matchId, "waiting" to (entry?.matchId == null)))
    }

    private fun queueStatus(ex: HttpExchange, me: SessionUser) {
        val entry = Matches.queueEntryOf(me.id)
        if (entry == null) {
            val m = Matches.activeMatchOf(me.id)
            reply(ex, 200, mapOf("ok" to true, "inQueue" to false, "matchId" to m?.id))
            return
        }
        val matchId = entry.matchId
        if (matchId != null) Matches.clearMatchedEntry(me.id)
        // Patch 238: a player who is waiting is told where he stands and, when the server is full, why nobody has joined him yet. The phone says this out loud.
        val position = if (matchId == null) Matches.queuePositionOf(me.id) else 0
        val inPlay = Matches.liveMatchCount()
        val note = Matches.queueNote(position, inPlay)
        reply(
            ex, 200,
            mapOf(
                "ok" to true, "inQueue" to (matchId == null), "waiting" to (matchId == null), "matchId" to matchId,
                "waitedSeconds" to (System.currentTimeMillis() - entry.sinceMs) / 1000,
                "position" to position, "matchesInPlay" to inPlay, "limit" to Matches.MAX_LIVE_MATCHES, "note" to note
            )
        )
    }

    private fun cancelQueue(ex: HttpExchange, me: SessionUser) {
        Matches.leaveQueue(me.id)
        reply(ex, 200, mapOf("ok" to true))
    }

    // ------------------------------------------------------------ challenges

    private fun challenge(ex: HttpExchange, me: SessionUser) {
        val b = readBody(ex)
        val picked = pick(ex, b) ?: return
        if (alreadyInMatch(ex, me.id)) return
        if (!RateLimit.allow("challenge:${me.id}", 10, 3_600_000L)) {
            fail(ex, 429, "too_many_requests", "You have sent many challenges. Try again later.")
            return
        }
        val name = (b?.username ?: "").trim().lowercase()
        val target: Pair<Long, String>? = Db.use { c ->
            c.prepareStatement("select id, username from users where username_lower = ? and banned = false").use { st ->
                st.setString(1, name)
                st.executeQuery().use { rs -> if (rs.next()) Pair(rs.getLong(1), rs.getString(2)) else null }
            }
        }
        if (target == null || target.first == me.id) {
            fail(ex, 404, "user_not_found", "No other player has that username.")
            return
        }
        if (!Matches.areFriends(me.id, target.first)) {
            fail(ex, 403, "not_friends", "You can only challenge your friends.")
            return
        }
        if (Matches.blockedBetween(me.id, target.first)) {
            fail(ex, 403, "cannot_challenge", "You cannot challenge this player.")
            return
        }
        if (Matches.hasPendingChallenge(me.id, target.first)) {
            fail(ex, 409, "already_challenged", "You already challenged ${target.second}. Wait for an answer.")
            return
        }
        // Patch 662: his eleven and his ground wait on the challenge, because the match is not made until his friend accepts it.
        val choice = chosen(ex, b, picked.team) ?: return
        val c = Matches.newChallenge(me.id, me.username, target.first, target.second, picked.formatKey, picked.team, choice.xi, choice.ground)
        Db.use { conn ->
            Social.addEvent(conn, target.first, "match_challenge", me.id, me.username, mapOf("challengeId" to c.id, "format" to picked.formatKey))
        }
        reply(ex, 200, mapOf("ok" to true, "challengeId" to c.id, "message" to "Challenge sent to ${target.second}. It lasts 3 minutes."))
    }

    private fun challenges(ex: HttpExchange, me: SessionUser) {
        val incoming = ArrayList<Map<String, Any?>>()
        val outgoing = ArrayList<Map<String, Any?>>()
        for (c in Matches.challengesFor(me.id)) {
            val entry = mapOf<String, Any?>(
                "challengeId" to c.id, "from" to c.fromName, "to" to c.toName, "format" to c.formatKey, "status" to c.status, "matchId" to c.matchId
            )
            if (c.toId == me.id) {
                if (c.status == "pending") incoming.add(entry)
            } else {
                outgoing.add(entry)
            }
        }
        reply(ex, 200, mapOf("ok" to true, "incoming" to incoming, "outgoing" to outgoing))
    }

    private fun acceptChallenge(ex: HttpExchange, me: SessionUser) {
        val b = readBody(ex)
        val c = Matches.challengeById(b?.challengeId)
        if (c == null || c.toId != me.id || c.status != "pending") {
            fail(ex, 404, "no_challenge", "That challenge is no longer there.")
            return
        }
        val team = Matches.teamById(b?.teamId)
        if (team == null) {
            fail(ex, 400, "bad_team", "Choose a team.")
            return
        }
        if (team.id == c.fromTeam.id) {
            fail(ex, 400, "same_team", "${c.fromName} is playing as ${c.fromTeam.name}. Choose a different team.")
            return
        }
        if (alreadyInMatch(ex, me.id)) return
        if (Matches.activeMatchOf(c.fromId) != null) {
            fail(ex, 409, "opponent_busy", "${c.fromName} is in another match right now.")
            return
        }
        // Patch 238: accepting a challenge needs a place like anything else. When there is none the challenge stays open, so he can accept it again once a match ends.
        // Patch 539: a match between friends opens in the lobby, so each of them can bring his own people before a ball is bowled.
        // Patch 662: each captain's own eleven and ground. The challenger's came with the challenge; these came with the answer. Both sides play the eleven
        // their captain picked, and the coin between the two grounds is tossed on the server when the match is made.
        val choice = chosen(ex, b, team) ?: return
        val m = Matches.createMatch(
            Matches.seatFor(c.fromId, c.fromName, c.fromTeam, c.fromXI, c.fromStadium),
            Matches.seatFor(me.id, me.username, team, choice.xi, choice.ground), c.formatKey, true, teamLobby = true
        )
        if (m == null) {
            fail(ex, 503, "server_full", Matches.fullMessage(), mapOf("matchesInPlay" to Matches.liveMatchCount(), "limit" to Matches.MAX_LIVE_MATCHES))
            return
        }
        c.status = "accepted"
        c.matchId = m.id
        Db.use { conn -> Social.addEvent(conn, c.fromId, "match_found", me.id, me.username, mapOf("matchId" to m.id)) }
        reply(ex, 200, mapOf("ok" to true, "matchId" to m.id))
    }

    private fun endChallenge(ex: HttpExchange, me: SessionUser, decline: Boolean) {
        val c = Matches.challengeById(readBody(ex)?.challengeId)
        val mine = c != null && (if (decline) c.toId == me.id else c.fromId == me.id)
        if (c == null || !mine || c.status != "pending") {
            fail(ex, 404, "no_challenge", "That challenge is no longer there.")
            return
        }
        c.status = if (decline) "declined" else "cancelled"
        if (decline) {
            Db.use { conn -> Social.addEvent(conn, c.fromId, "challenge_declined", me.id, me.username, mapOf("challengeId" to c.id)) }
        }
        reply(ex, 200, mapOf("ok" to true))
    }

    // ------------------------------------------------------------ playing

    private fun state(ex: HttpExchange, me: SessionUser) {
        val m = Matches.matchOf(query(ex)["id"])
        val seat = m?.seatOfUser(me.id)
        // Patch 538: a side has several people, and the view says whose turn it is, so it is built for the person asking.
        val person = m?.memberOfUser(me.id)
        if (m == null || seat == null || person == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        m.touch(seat, me.id)
        val clientSeq = query(ex)["seq"]?.toLongOrNull()
        // Patch 237: `wait` asks the server to keep the question open until something moves. A phone that does not send it is answered at once, as before, so an older
        // phone is unaffected; and a phone that is answered at once because every hold is taken just asks again, which is the polling this replaces.
        val askedWait = (query(ex)["wait"]?.toLongOrNull() ?: 0L).coerceIn(0L, MAX_STATE_HOLD_MS)
        if (clientSeq != null && clientSeq == m.seq && m.phase != Phase.FINISHED) {
            var held = false
            if (askedWait > 0L && STATE_WAITERS.tryAcquire()) {
                try {
                    held = true
                    m.awaitChange(clientSeq, askedWait)
                } finally {
                    STATE_WAITERS.release()
                }
            }
            if (clientSeq == m.seq) {
                reply(ex, 200, mapOf("ok" to true, "changed" to false, "seq" to m.seq, "held" to held))
                return
            }
        }
        reply(ex, 200, m.view(seat, person))
    }

    /**
     * Patch 539: somebody who was asked to play joins the side that asked him. He is in the match from this answer, so his phone can ask for the view and
     * his account is marked as being in a match like the two captains'.
     */
    private fun joinMatch(ex: HttpExchange, me: SessionUser) {
        val m = Matches.matchOf(readBody(ex)?.id)
        if (m == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        val result = m.joinLobby(me.id, me.username)
        if (!result.ok) {
            fail(ex, 409, result.error, result.message)
            return
        }
        Matches.joinActive(me.id, m.id)
        reply(ex, 200, mapOf("ok" to true, "matchId" to m.id, "seq" to m.seq))
    }

    /** Patch 539: a player by username, for a captain asking somebody to play. */
    private fun playerByName(name: String): Pair<Long, String>? = Db.use { c ->
        c.prepareStatement("select id, username from users where username_lower = ? and banned = false").use { st ->
            st.setString(1, name.trim().lowercase())
            st.executeQuery().use { rs -> if (rs.next()) Pair(rs.getLong(1), rs.getString(2)) else null }
        }
    }

    /** The scorecard (patch 201): both innings' figures, as plain data the phone words itself. */
    private fun card(ex: HttpExchange, me: SessionUser) {
        val m = Matches.matchOf(query(ex)["id"])
        val seat = m?.seatOfUser(me.id)
        if (m == null || seat == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        reply(ex, 200, m.card(seat))
    }

    /** Match info (patch 201): the two elevens, the ground and its pitch, the toss and the weather this match was given. */
    private fun info(ex: HttpExchange, me: SessionUser) {
        val m = Matches.matchOf(query(ex)["id"])
        val seat = m?.seatOfUser(me.id)
        if (m == null || seat == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        reply(ex, 200, m.info(seat))
    }

    /** The field (patch 202): the captain's arrangement for the bowling side, as a view. */
    private fun field(ex: HttpExchange, me: SessionUser) {
        val m = Matches.matchOf(query(ex)["id"])
        val seat = m?.seatOfUser(me.id)
        if (m == null || seat == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        reply(ex, 200, m.field(seat))
    }

    /**
     * Patch 520: a voice message, sent as the body of the request rather than as JSON - the same shape a notice's recording uses (Notices.sendVoice), because
     * a recording is not JSON and should not be made into it.
     */
    private fun chatVoice(ex: HttpExchange, me: SessionUser) {
        val m = Matches.matchOf(query(ex)["id"])
        val seat = m?.seatOfUser(me.id)
        if (m == null || seat == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        val seconds = (query(ex)["seconds"]?.toIntOrNull() ?: 0).coerceIn(1, OnlineMatch.MAX_CHAT_SECONDS)
        val bytes = ex.requestBody.readNBytes(OnlineMatch.MAX_CHAT_AUDIO + 1)
        if (bytes.size > OnlineMatch.MAX_CHAT_AUDIO) {
            fail(ex, 413, "too_big", "That recording is too long. Keep it under half a minute.")
            return
        }
        val type = (ex.requestHeaders.getFirst("Content-Type") ?: "audio/mp4").take(60)
        // Patch 616: a recording from somebody a person in that room has blocked is dropped here, and the sender is told what a delivered one is told.
        if (mutedInRoom(m, seat, query(ex)["room"], me.id)) {
            reply(ex, 200, mapOf("ok" to true, "seq" to m.seq, "chatId" to 0L))
            return
        }
        // Patch 543: which room the recording was meant for.
        val result = m.sayVoice(seat, bytes, type, seconds, query(ex)["room"], me.id)
        if (!result.ok) {
            fail(ex, 409, result.error, result.message)
            return
        }
        val body = LinkedHashMap<String, Any?>()
        body["ok"] = true
        body["seq"] = m.seq
        body.putAll(result.data)
        reply(ex, 200, body)
    }

    /**
     * Patch 616: a line from somebody a person in that room has blocked is dropped where it is written. A block has to stop the words arriving, and it must not
     * become a way to find out that you were blocked, so the sender is told exactly what a delivered line tells them.
     */
    private fun mutedInRoom(m: OnlineMatch, seat: Seat, room: String?, by: Long): Boolean =
        Matches.blockedAmong(by, m.audienceOf(seat, room, by))

    /** Patch 616: the answer a dropped line gets. It reads as a line that was said. */
    private fun droppedChat(): ActionResult = ActionResult(true, data = mapOf("chatId" to 0L))

    /** Patch 520: the recording itself, for as long as the three minutes last, so a message can be played again from the panel. */
    private fun chatAudio(ex: HttpExchange, me: SessionUser) {
        val m = Matches.matchOf(query(ex)["id"])
        val seat = m?.seatOfUser(me.id)
        if (m == null || seat == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        val id = query(ex)["msg"]?.toLongOrNull()
        if (id == null) {
            fail(ex, 400, "bad_message", "Which voice message?")
            return
        }
        val taken = m.takeChatAudio(seat, id, me.id)
        if (taken == null) {
            fail(ex, 404, "no_audio", "That voice message is not there any more.")
            return
        }
        ex.responseHeaders.add("Content-Type", taken.second)
        ex.responseHeaders.add("Cache-Control", "no-store")
        ex.sendResponseHeaders(200, taken.first.size.toLong())
        ex.responseBody.use { it.write(taken.first) }
    }

    /** Patch 519: the whole conversation this match still holds, oldest first, for the chat page. */
    private fun chatHistory(ex: HttpExchange, me: SessionUser) {
        val m = Matches.matchOf(query(ex)["id"])
        val seat = m?.seatOfUser(me.id)
        if (m == null || seat == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        reply(ex, 200, m.chatAll(seat, m.memberOfUser(me.id) ?: seat.captain))
    }

    private fun act(ex: HttpExchange, me: SessionUser, action: String) {
        val b = readBody(ex)
        val m = Matches.matchOf(b?.id)
        val seat = m?.seatOfUser(me.id)
        if (m == null || seat == null) {
            fail(ex, 404, "no_match", "That match was not found.")
            return
        }
        // Patch 538: every action is sent as the person behind the phone, not as his side, because a side has several people and only one of them is
        // owed any particular ball. A side of one person sends the same thing it always did.
        val by = me.id
        val result = when (action) {
            "toss" -> {
                val d = (b?.decision ?: "").trim().lowercase()
                if (d != "bat" && d != "bowl") ActionResult(false, "bad_toss", "Choose bat or bowl.") else m.chooseToss(seat, d == "bat", by)
            }
            "call" -> {
                val c = (b?.call ?: "").trim().lowercase()
                val side = when (c) {
                    "heads" -> CoinSide.HEADS
                    "tails" -> CoinSide.TAILS
                    else -> null
                }
                if (side == null) ActionResult(false, "bad_call", "Call heads or tails.") else m.callCoin(seat, side, by)
            }
            // Patch 354: the other captain flips the coin after the call, which is the second person an ordinary match's toss has.
            "flip-coin" -> m.flipCoin(seat, by)
            "bowler" -> m.chooseBowler(seat, b?.bowlerId, by)
            "bowl" -> m.bowl(seat, b ?: MatchBody(), by)
            "shot" -> m.shot(seat, b ?: MatchBody(), by)
            "tap" -> m.tap(seat, b?.signedErrorMs, b?.missed == true, by)
            // Patch 203: the appeal, the review, and the field the bowling side sets itself.
            "appeal" -> m.appeal(seat, b?.appealed == true, by)
            // Patch 494: the phone has played the umpire's answer out, so the appeal is applied now.
            "appeal-played" -> m.appealPlayed(seat, by)
            "review" -> m.review(seat, b?.review == true, by)
            // Patch 352: the phone has played the third umpire's report out, so the review ends when the phones are done rather than when a clock says.
            "review-played" -> m.reviewPlayed(seat, by)
            "field" -> m.setField(seat, b ?: MatchBody(), by)
            // Patch 204: this player's fielding setting, and his answer to a fielding chance.
            "fielding" -> m.setFielding(seat, b?.fieldingMode, by)
            "field-review" -> m.fieldReview(seat, b?.review == true, by)
            // Patch 355: the phone has played the fielding side's report out, so that review ends when the phones are done too.
            "field-review-played" -> m.fieldReviewPlayed(seat, by)
            "fielding-answer" -> {
                val o = (b?.outcome ?: "").trim().uppercase()
                val outcome = CatchOutcome.values().firstOrNull { it.name == o }
                if (outcome == null) ActionResult(false, "bad_outcome", "Say what happened to the ball.") else m.fieldingAnswer(seat, outcome, by)
            }
            // Patch 215: the innings break or a milestone pop-up has been read.
            "continue" -> m.continueAfterHold(seat, by)
            // Patch 229: the pitch report before the toss has been read; the toss starts once both players have read it.
            "ready" -> m.pitchReportRead(seat, by)
            // Patch 234: the batting side's own openers, and the batter in after a wicket.
            "openers" -> m.pickOpeners(seat, b?.strikerId, b?.nonStrikerId, by)
            "batsman" -> m.pickBatsman(seat, b?.batsmanId, by)
            // Patch 222: a side's three Super Over batters, in batting order, and its one bowler.
            "nominate" -> m.nominate(seat, b ?: MatchBody(), by)
            // Patch 224: this player's running setting, and his verdict from the run page.
            "running" -> m.setRunning(seat, b?.runningMode, by)
            // Patch 275: this player's own difficulty, so a match between two people is played at each man's own level.
            "difficulty" -> m.setDifficulty(seat, b?.difficulty, by)
            "run" -> {
                // Patch 493: the phone says only what he decided. A phone that sends its own verdict instead is on an older build, and the verdict cannot be
                // believed, so it is refused with the reason and the run page gives it no run - the same answer the clock would give.
                val attempt = b?.attempt
                if (attempt == null) {
                    ActionResult(false, "old_phone", "This phone is on an older build of the game. Install the new build to play the run page.")
                } else {
                    m.runAttempt(seat, attempt, b?.byButtons == true, by)
                }
            }
            // Patch 493: the phone has played the run page's last line out, so the ball behind the page is counted now.
            "run-played" -> m.runPlayed(seat, by)
            // Patch 539: the lobby. A captain asks his friends, hands out the parts, and says when his side is ready.
            "invite" -> {
                val name = (b?.username ?: "").trim()
                val target = playerByName(name)
                when {
                    target == null -> ActionResult(false, "user_not_found", "No player has that username.")
                    target.first == me.id -> ActionResult(false, "that_is_you", "That is your own account.")
                    !Matches.areFriends(me.id, target.first) -> ActionResult(false, "not_friends", "You can only ask your friends to play.")
                    Matches.blockedBetween(me.id, target.first) -> ActionResult(false, "cannot_invite", "You cannot ask this player.")
                    else -> {
                        val asked = m.invite(seat, by, target.first, target.second)
                        if (asked.ok) {
                            Db.use { conn ->
                                Social.addEvent(conn, target.first, "team_invite", me.id, me.username, mapOf("matchId" to m.id, "format" to m.formatKey))
                            }
                        }
                        asked
                    }
                }
            }
            "leave-lobby" -> m.leaveLobby(seat, by)
            "start" -> m.startLobby(seat, by)
            "part" -> m.setPart(seat, by, b?.username, b?.players, b?.preset)
            "kick" -> m.kick(seat, by, b?.username ?: "")
            // Patch 539: somebody whose players were handed to the computer takes them back.
            "back" -> m.back(seat, by)
            // Patch 519: a message to the other player.
            // Patch 616: unless somebody in that room has a block with the person saying it.
            "chat" -> if (mutedInRoom(m, seat, b?.room, by)) droppedChat() else m.say(seat, b ?: MatchBody(), by)
            "forfeit" -> m.forfeit(seat, by)
            else -> ActionResult(false, "not_found", "Unknown request.")
        }
        if (!result.ok) {
            // Patch 273: a refused action leaves a trace. A phone acting on a phase it has not heard about yet used to vanish silently
            // here, which is why a stuck ball could not be explained afterwards. One line per refusal: match, seat, action, phase and ball.
            System.err.println(
                "Refused action=${action} match=${m.id} seat=${seat.username} phase=${m.phase} ball=${m.ballNumber()} code=${result.error} said=${result.message}"
            )
            val code = if (result.error == "not_found") 404 else 409
            fail(ex, code, result.error, result.message)
            return
        }
        val body = LinkedHashMap<String, Any?>()
        body["ok"] = true
        body["seq"] = m.seq
        body.putAll(result.data)
        reply(ex, 200, body)
    }

    // ------------------------------------------------------------ ratings

    private fun leaderboard(ex: HttpExchange) {
        val limit = (query(ex)["limit"]?.toIntOrNull() ?: 20).coerceIn(1, 100)
        val rows = ArrayList<Map<String, Any>>()
        Db.use { c ->
            c.prepareStatement(
                "select username, display_name, rating, wins, losses, ties, matches_played from users " +
                    "where banned = false and matches_played >= 1 order by rating desc, matches_played desc, username_lower limit ?"
            ).use { st ->
                st.setInt(1, limit)
                st.executeQuery().use { rs ->
                    var rank = 0
                    while (rs.next()) {
                        rank++
                        rows.add(
                            mapOf(
                                "rank" to rank, "username" to rs.getString(1), "displayName" to rs.getString(2), "rating" to rs.getInt(3),
                                "wins" to rs.getInt(4), "losses" to rs.getInt(5), "ties" to rs.getInt(6), "matches" to rs.getInt(7)
                            )
                        )
                    }
                }
            }
            Unit
        }
        reply(ex, 200, mapOf("ok" to true, "players" to rows))
    }

    private fun profile(ex: HttpExchange, me: SessionUser) {
        val asked = (query(ex)["username"] ?: "").trim().lowercase()
        val lower = if (asked.isEmpty()) me.username.lowercase() else asked
        var found: Map<String, Any>? = null
        Db.use { c ->
            c.prepareStatement(
                "select u.id, u.username, u.display_name, u.rating, u.wins, u.losses, u.ties, u.matches_played, " +
                    "(select count(*) + 1 from users o where o.banned = false and o.matches_played >= 1 and o.rating > u.rating) as user_rank " +
                    "from users u where u.username_lower = ? and u.banned = false"
            ).use { st ->
                st.setString(1, lower)
                st.executeQuery().use { rs ->
                    if (rs.next()) {
                        val played = rs.getInt(8)
                        found = mapOf(
                            "username" to rs.getString(2), "displayName" to rs.getString(3), "rating" to rs.getInt(4), "wins" to rs.getInt(5),
                            "losses" to rs.getInt(6), "ties" to rs.getInt(7), "matches" to played, "rank" to (if (played >= 1) rs.getInt(9) else 0)
                        )
                    }
                }
            }
            Unit
        }
        val result = found
        if (result == null) {
            fail(ex, 404, "user_not_found", "No player has that username.")
            return
        }
        reply(ex, 200, mapOf("ok" to true, "profile" to result))
    }
}
