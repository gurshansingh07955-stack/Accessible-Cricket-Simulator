package com.cricketsim.server

import com.cricketsim.logic.CricketData
import com.cricketsim.logic.Difficulty
import com.cricketsim.logic.MatchFormat
import com.cricketsim.logic.Stadium
import com.cricketsim.logic.StadiumData
import com.cricketsim.logic.Team
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.random.Random
import kotlin.math.sqrt

/**
 * A player waiting in the random matchmaking queue.
 *
 * Patch 662: he picks his eleven and his ground before he joins the queue, because his opponent is not known yet, so both wait here with him and the match he is
 * paired into is made from them.
 */
class QueueEntry(
    val userId: Long,
    val username: String,
    val team: Team,
    val formatKey: String,
    val rating: Int,
    val sinceMs: Long,
    val chosenXI: CricketData.AutoXIResult? = null,
    val chosenStadium: Stadium? = null
) {
    @Volatile var matchId: String? = null
}

/**
 * A friend's challenge to a match.
 *
 * Patch 662: the challenger picks his eleven and his ground when he sends the challenge, because the match is not made until his friend accepts, so both wait on
 * the challenge and the match is made from them.
 */
class Challenge(
    val id: String, val fromId: Long, val fromName: String, val toId: Long, val toName: String,
    val formatKey: String, val fromTeam: Team, val createdMs: Long,
    val fromXI: CricketData.AutoXIResult? = null, val fromStadium: Stadium? = null
) {
    /** pending, accepted, declined, cancelled or expired */
    @Volatile var status: String = "pending"
    @Volatile var matchId: String? = null
}

/**
 * Everything about online matches that is not one match: the list of matches, random matchmaking, friends' challenges, practice against the computer, the clock that
 * enforces deadlines, and what happens when a match ends (ratings, the record, notifications, and a quiet check of how honest the timing looked).
 */
object Matches {
    // Patch 262: ODI is one of the six formats an ordinary match offers, and it is the one the online list was missing. The engine already plays it (logic/MatchFormat.kt,
    // logic/MatchEngine.kt), so this is the whole of the server side: the format a player can ask for, and the name the phone shows for it.
    val FORMATS: Map<String, MatchFormat> = linkedMapOf(
        "T20" to MatchFormat.T20, "T10" to MatchFormat.T10, "FIVE_OVERS" to MatchFormat.FIVE_OVERS, "ONE_OVER" to MatchFormat.ONE_OVER, "ODI" to MatchFormat.ODI
    )
    val FORMAT_NAMES: Map<String, String> = linkedMapOf(
        "T20" to "T20, 20 overs a side", "T10" to "T10, 10 overs a side", "FIVE_OVERS" to "Five overs a side", "ONE_OVER" to "One over a side, for a quick try",
        "ODI" to "One Day International, 50 overs a side"
    )

    /** The teams a player can pick: every team in the game with a full squad. */
    val rosterTeams: List<Team> by lazy { CricketData.getAllTeams().filter { it.players.size >= 11 } }
    fun teamById(id: String?): Team? = rosterTeams.firstOrNull { it.id == id }

    private val matches = ConcurrentHashMap<String, OnlineMatch>()
    private val activeByUser = ConcurrentHashMap<Long, String>()
    private val queueLock = Any()
    private val queue = LinkedHashMap<Long, QueueEntry>()
    private val challenges = ConcurrentHashMap<String, Challenge>()

    private const val CHALLENGE_MS = 3 * 60_000L
    private const val RATED_PER_PAIR_PER_DAY = 5
    private const val ELO_K = 32.0

    /**
     * Patch 238: the most matches the server will run at once. A new match past the line is refused in words the player hears, and a player waiting for a random opponent is
     * told where he stands, so going over it can never quietly slow the matches already being played.
     * Patch 241: forty, measured rather than guessed. On the live server a match whose questions are held costs about 0.16 requests a second and a match that has fallen back to
     * polling about two; the box served 115 requests a second for ten seconds with no error, memory flat at 8 MB and no restart, and that is a floor because the measuring client
     * was the bottleneck, not the server. At forty matches with the forty-question hold budget of patch 240 that is about 43 requests a second, a third of the measured floor. The
     * engine is not the limit either: a whole T20 match simulated at once costs 145 ms of server processor, so a live match spends well under a millisecond on each ball. And an
     * abandoned match frees its place, because three missed turns forfeit it.
     */
    const val MAX_LIVE_MATCHES = 40

    private val admissionLock = Any()

    /**
     * Patch 238: how many matches are in play now. A match that has finished is not one: its place is free the moment the last ball is bowled, even though the match itself is
     * kept for fifteen minutes so its card can still be read.
     */
    fun liveMatchCount(): Int = matches.values.count { it.phase != Phase.FINISHED }

    /** Patch 371: every match in memory, finished ones included, for the admin screen. Read only. */
    fun allMatches(): List<OnlineMatch> = matches.values.toList()

    /** Patch 531: everybody watching anything on this server, for the forty-watcher cap. */
    fun watcherTotal(): Int = matches.values.sumOf { it.watcherCount() }

    /** Patch 365: how many players are waiting, for the admin screen. */
    fun queueSize(): Int = synchronized(queueLock) { queue.size }

    /** Patch 365: the admin clears the queue. Returns the names that were waiting, so the trail says who was dropped. */
    fun clearQueue(): List<String> = synchronized(queueLock) {
        val names = queue.values.map { it.username }
        queue.clear()
        names
    }

    /** Patch 238: what a player is told when every match the server can run is already being played. */
    fun fullMessage(): String =
        "The server is full. All $MAX_LIVE_MATCHES matches it can run at once are being played, and a place frees up the moment one of them ends. Try again in a few minutes."

    /** Patch 238: where a waiting player stands among the players waiting, first being one; zero if he is not waiting at all. */
    fun queuePositionOf(userId: Long): Int = synchronized(queueLock) {
        val waiting = queue.values.filter { it.matchId == null }.sortedBy { it.sinceMs }
        waiting.indexOfFirst { it.userId == userId } + 1
    }

    /** Patch 238: what a player waiting for a random opponent is told about where he stands, in the game's own words, so the phone can say it aloud. */
    fun queueNote(position: Int, inPlay: Int): String {
        if (position <= 0) return ""
        val full = inPlay >= MAX_LIVE_MATCHES
        val ahead = if (position == 2) "is 1 player" else "are ${position - 1} players"
        return when {
            position == 1 && full ->
                "You are first in the queue. All $MAX_LIVE_MATCHES matches the server can run at once are being played, so you start as soon as one of them ends."
            position == 1 -> "You are first in the queue. You start as soon as another player joins the queue."
            full ->
                "There $ahead waiting ahead of you, and all $MAX_LIVE_MATCHES matches the server can run at once are being played. You start as soon as one of them ends."
            else -> "There $ahead waiting ahead of you. You start as soon as another player joins the queue."
        }
    }

    fun matchOf(id: String?): OnlineMatch? = if (id == null) null else matches[id]

    /** The unfinished match this player is in, if any. */
    fun activeMatchOf(userId: Long): OnlineMatch? {
        val id = activeByUser[userId] ?: return null
        val m = matches[id]
        if (m == null || m.phase == Phase.FINISHED) {
            activeByUser.remove(userId, id)
            return null
        }
        return m
    }

    // ------------------------------------------------------------ database helpers

    fun ratingOf(userId: Long): Int = Db.use { c ->
        c.prepareStatement("select rating from users where id = ?").use { st ->
            st.setLong(1, userId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 1000 }
        }
    }

    fun blockedBetween(userA: Long, userB: Long): Boolean = Db.use { c ->
        c.prepareStatement("select 1 from blocks where (blocker = ? and blocked = ?) or (blocker = ? and blocked = ?)").use { st ->
            st.setLong(1, userA); st.setLong(2, userB); st.setLong(3, userB); st.setLong(4, userA)
            st.executeQuery().use { rs -> rs.next() }
        }
    }

    /**
     * Patch 616: whether a block runs either way between this person and anybody else in the list. One query for a whole room, because a side can be eleven
     * people and a chat message must not cost twenty two round trips to the database.
     */
    fun blockedAmong(userId: Long, others: Collection<Long>): Boolean {
        val ids = others.filter { it > 0L && it != userId }.distinct()
        if (ids.isEmpty()) return false
        return Db.use { c ->
            val marks = ids.joinToString(",") { "?" }
            c.prepareStatement(
                "select 1 from blocks where (blocker = ? and blocked in (" + marks + ")) or (blocked = ? and blocker in (" + marks + ")) limit 1"
            ).use { st ->
                var i = 1
                st.setLong(i++, userId)
                for (id in ids) st.setLong(i++, id)
                st.setLong(i++, userId)
                for (id in ids) st.setLong(i++, id)
                st.executeQuery().use { rs -> rs.next() }
            }
        }
    }

    fun areFriends(userA: Long, userB: Long): Boolean = Db.use { c ->
        c.prepareStatement("select 1 from friendships where user_a = ? and user_b = ? and status = 'accepted'").use { st ->
            st.setLong(1, minOf(userA, userB)); st.setLong(2, maxOf(userA, userB))
            st.executeQuery().use { rs -> rs.next() }
        }
    }

    /** Rated matches between the same two players are limited per day, so ratings cannot be farmed by two friends. */
    private fun ratedAllowed(userA: Long, userB: Long): Boolean = Db.use { c ->
        c.prepareStatement(
            "select count(*) from matches where rated = true and finished_at > now() - interval '24 hours' " +
                "and ((player_a = ? and player_b = ?) or (player_a = ? and player_b = ?))"
        ).use { st ->
            st.setLong(1, userA); st.setLong(2, userB); st.setLong(3, userB); st.setLong(4, userA)
            st.executeQuery().use { rs -> rs.next(); rs.getInt(1) < RATED_PER_PAIR_PER_DAY }
        }
    }

    // ------------------------------------------------------------ making matches

    /**
     * Patch 238: a new match, or null when every match the server can run is already in play. The counting and the adding are done under one lock, so two players asking at
     * the same instant cannot both take the last place; the database work, which is the slow part, is done before the lock is taken.
     */
    /**
     * Patch 539: the server's limit counts phones now, not matches, because a match is no longer always two people. Eighty phones is what forty two-phone
     * matches came to, and it is the number the box was measured at.
     */
    const val MAX_LIVE_PHONES = 80

    fun livePhoneCount(): Int = matches.values.filter { it.phase != Phase.FINISHED }.sumOf { it.phoneCount() }

    /** Patch 539: somebody joined a match that was already made, so he is in it like the two who started it. */
    fun joinActive(userId: Long, matchId: String) {
        activeByUser[userId] = matchId
    }

    fun createMatch(a: Seat, b: Seat, formatKey: String, wantRated: Boolean, difficulty: Difficulty = Difficulty.MEDIUM, teamLobby: Boolean = false): OnlineMatch? {
        val format = FORMATS.getValue(formatKey)
        // Patch 662: where the match is played, and whose ground it is, decided here on the server so both phones are told the same one.
        val (stadium, stadiumHost) = groundFor(a, b)
        var rated = wantRated && !a.bot && !b.bot
        var note = ""
        if (rated && !ratedAllowed(a.userId, b.userId)) {
            rated = false
            note = "You two have already played $RATED_PER_PAIR_PER_DAY rated matches today, so this one does not change ratings."
        }
        val m = OnlineMatch(
            UUID.randomUUID().toString().take(8), formatKey, format, a, b, rated, stadium, difficulty,
            teamLobby = teamLobby, stadiumHostName = stadiumHost
        )
        m.ratedNote = note
        synchronized(admissionLock) {
            if (liveMatchCount() >= MAX_LIVE_MATCHES) return null
            // Patch 539: and the phones. A team match takes a place per two phones it holds, which is the same budget the box was measured against.
            if (livePhoneCount() + m.phoneCount() > MAX_LIVE_PHONES) return null
            matches[m.id] = m
            if (!a.bot) activeByUser[a.userId] = m.id
            if (!b.bot) activeByUser[b.userId] = m.id
        }
        m.start()
        return m
    }

    /**
     * Patch 662: the ground the match is played on, and whose ground it is.
     *
     * Both players pick a ground on the ordinary pre-match screen before their match is made, and this is where one of the two is chosen: on the server, with an
     * even chance, the same way the toss is decided once and told to both phones. Neither phone chooses, so the two phones cannot end up on different grounds and
     * neither player's choice quietly wins.
     *
     * A practice match, or a player who never picked, has one ground at most, and that one hosts. When nobody picked, the server draws a ground itself, which is
     * what every match did before this patch. It is public so the phase tests can ask it for the coin directly rather than infer it from a finished match.
     */
    fun groundFor(a: Seat, b: Seat): Pair<Stadium, String?> {
        val groundA = a.chosenStadium
        val groundB = b.chosenStadium
        return when {
            // The same ground picked by both is both players' ground: there is nothing for a coin to decide and nobody to name, and naming one of them would be a
            // small untruth about whose choice won.
            groundA != null && groundB != null ->
                if (groundA.id == groundB.id) Pair(groundA, null) else if (Random.nextBoolean()) Pair(groundA, a.username) else Pair(groundB, b.username)
            groundA != null -> Pair(groundA, a.username)
            groundB != null -> Pair(groundB, b.username)
            else -> Pair(StadiumData.getAllStadiums().random(), null)
        }
    }

    fun seatFor(
        userId: Long,
        username: String,
        team: Team,
        chosenXI: CricketData.AutoXIResult? = null,
        chosenStadium: Stadium? = null
    ): Seat {
        val seat = Seat(userId, username, team, false, chosenXI, chosenStadium)
        seat.rating = ratingOf(userId)
        return seat
    }

    fun botSeat(team: Team): Seat = Seat(0L, "Computer", team, true)

    // ------------------------------------------------------------ random matchmaking

    fun joinQueue(
        userId: Long,
        username: String,
        team: Team,
        formatKey: String,
        chosenXI: CricketData.AutoXIResult? = null,
        chosenStadium: Stadium? = null
    ) {
        val entry = QueueEntry(userId, username, team, formatKey, ratingOf(userId), System.currentTimeMillis(), chosenXI, chosenStadium)
        synchronized(queueLock) { queue[userId] = entry }
        tryPair()
    }

    fun leaveQueue(userId: Long) {
        synchronized(queueLock) { queue.remove(userId) }
    }

    fun queueEntryOf(userId: Long): QueueEntry? = synchronized(queueLock) { queue[userId] }

    /** Takes a matched player out of the queue once they have been told. */
    fun clearMatchedEntry(userId: Long) {
        synchronized(queueLock) {
            val e = queue[userId]
            if (e != null && e.matchId != null) queue.remove(userId)
        }
    }

    /** Pairs the players who have waited, nearest in rating first; the rating window widens with the wait (150 plus 20 a second). */
    fun tryPair() {
        val pairs = ArrayList<Pair<QueueEntry, QueueEntry>>()
        synchronized(queueLock) {
            val now = System.currentTimeMillis()
            val waiting = queue.values.filter { it.matchId == null }.sortedBy { it.sinceMs }
            val used = HashSet<Long>()
            for (i in waiting.indices) {
                val x = waiting[i]
                if (x.userId in used) continue
                for (j in i + 1 until waiting.size) {
                    val y = waiting[j]
                    if (y.userId in used) continue
                    if (x.formatKey != y.formatKey || x.team.id == y.team.id) continue
                    val window = 150 + ((now - x.sinceMs) / 1000) * 20
                    if (abs(x.rating - y.rating) > window) continue
                    if (blockedBetween(x.userId, y.userId)) continue
                    used.add(x.userId)
                    used.add(y.userId)
                    pairs.add(Pair(x, y))
                    break
                }
            }
        }
        for (pair in pairs) {
            val x = pair.first
            val y = pair.second
            try {
                // Patch 238: with every place taken the pair simply stays in the queue and the next tick tries again, so nobody is dropped and nobody is left guessing.
                val m = createMatch(
                    seatFor(x.userId, x.username, x.team, x.chosenXI, x.chosenStadium),
                    seatFor(y.userId, y.username, y.team, y.chosenXI, y.chosenStadium),
                    x.formatKey, true
                ) ?: break
                x.matchId = m.id
                y.matchId = m.id
                Db.use { c ->
                    Social.addEvent(c, x.userId, "match_found", y.userId, y.username, mapOf("matchId" to m.id))
                    Social.addEvent(c, y.userId, "match_found", x.userId, x.username, mapOf("matchId" to m.id))
                }
            } catch (e: Exception) {
                System.err.println("Could not start a queued match: ${e.javaClass.simpleName}: ${e.message}")
                synchronized(queueLock) { queue.remove(x.userId); queue.remove(y.userId) }
            }
        }
    }

    // ------------------------------------------------------------ challenges

    fun newChallenge(
        fromId: Long, fromName: String, toId: Long, toName: String, formatKey: String, fromTeam: Team,
        fromXI: CricketData.AutoXIResult? = null, fromStadium: Stadium? = null
    ): Challenge {
        val c = Challenge(
            UUID.randomUUID().toString().take(8), fromId, fromName, toId, toName, formatKey, fromTeam, System.currentTimeMillis(),
            fromXI, fromStadium
        )
        challenges[c.id] = c
        return c
    }

    fun challengeById(id: String?): Challenge? = if (id == null) null else challenges[id]

    fun challengesFor(userId: Long): List<Challenge> = challenges.values.filter { it.toId == userId || it.fromId == userId }.sortedByDescending { it.createdMs }

    fun hasPendingChallenge(fromId: Long, toId: Long): Boolean =
        challenges.values.any { it.fromId == fromId && it.toId == toId && it.status == "pending" }

    // ------------------------------------------------------------ the clock

    fun startScheduler() {
        val executor = Executors.newSingleThreadScheduledExecutor { r ->
            val t = Thread(r, "match-clock")
            t.isDaemon = true
            t
        }
        executor.scheduleWithFixedDelay({
            try {
                tickAll()
            } catch (e: Throwable) {
                System.err.println("Match clock error: ${e.javaClass.simpleName}: ${e.message}")
            }
        }, 3, 1, TimeUnit.SECONDS)
    }

    private fun tickAll() {
        val now = System.currentTimeMillis()
        for (m in matches.values) {
            m.tick(now)
            // Patch 531: a watcher whose phone stopped asking is no longer in the room, so a phone left face down cannot hold a place for ever.
            m.pruneWatchers(now)
            if (m.phase == Phase.FINISHED && now - m.finishedAtMs > 15 * 60_000L) matches.remove(m.id)
        }
        synchronized(queueLock) {
            val entries = queue.values.iterator()
            while (entries.hasNext()) {
                val e = entries.next()
                if (now - e.sinceMs > 10 * 60_000L) entries.remove()
            }
        }
        tryPair()
        for (c in challenges.values) {
            if (c.status == "pending" && now - c.createdMs > CHALLENGE_MS) c.status = "expired"
            if (c.status != "pending" && now - c.createdMs > 15 * 60_000L) challenges.remove(c.id)
        }
    }

    // ------------------------------------------------------------ the end of a match

    private fun spread(sum: Double, sumSq: Double, n: Int): Double {
        val mean = sum / n
        return sqrt(maxOf(0.0, sumSq / n - mean * mean))
    }

    /** Ratings, the record, notifications and the honesty check. Called once, when a match finishes. */
    fun recordResult(m: OnlineMatch) {
        // Patch 538: a side is a group, so every person on it stops being in a match, not just its captain.
        for (seat in listOf(m.seatA, m.seatB)) {
            if (seat.bot) continue
            for (person in seat.members) activeByUser.remove(person.userId, m.id)
        }
        try {
            Db.use { c ->
                val humans = !m.seatA.bot && !m.seatB.bot
                var deltaA = 0
                if (m.rated && humans) {
                    val ra = ratingIn(c, m.seatA.userId)
                    val rb = ratingIn(c, m.seatB.userId)
                    val expectedA = 1.0 / (1.0 + Math.pow(10.0, (rb - ra) / 400.0))
                    val scoreA = when {
                        m.winnerSeat === m.seatA -> 1.0
                        m.winnerSeat === m.seatB -> 0.0
                        else -> 0.5
                    }
                    deltaA = Math.round(ELO_K * (scoreA - expectedA)).toInt()
                    applyRating(c, m.seatA.userId, deltaA, m.winnerSeat === m.seatA, m.winnerSeat === m.seatB, m.winnerSeat == null)
                    applyRating(c, m.seatB.userId, -deltaA, m.winnerSeat === m.seatB, m.winnerSeat === m.seatA, m.winnerSeat == null)
                    m.ratingDelta[m.seatA.userId] = deltaA
                    m.ratingDelta[m.seatB.userId] = -deltaA
                }
                c.prepareStatement(
                    "insert into matches (id, format, rated, player_a, player_b, name_a, name_b, team_a, team_b, winner_id, result, forfeit, delta_a, delta_b, finished_at) " +
                        "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now()) on conflict do nothing"
                ).use { st ->
                    st.setString(1, m.id)
                    st.setString(2, m.formatKey)
                    st.setBoolean(3, m.rated && humans)
                    if (m.seatA.bot) st.setNull(4, java.sql.Types.BIGINT) else st.setLong(4, m.seatA.userId)
                    if (m.seatB.bot) st.setNull(5, java.sql.Types.BIGINT) else st.setLong(5, m.seatB.userId)
                    st.setString(6, m.seatA.username)
                    st.setString(7, m.seatB.username)
                    st.setString(8, m.seatA.team.name)
                    st.setString(9, m.seatB.team.name)
                    val w = m.winnerSeat
                    if (w == null || w.bot) st.setNull(10, java.sql.Types.BIGINT) else st.setLong(10, w.userId)
                    st.setString(11, m.resultText)
                    st.setBoolean(12, m.forfeited)
                    st.setInt(13, deltaA)
                    st.setInt(14, -deltaA)
                    st.executeUpdate()
                }
                for (seat in listOf(m.seatA, m.seatB)) {
                    if (seat.bot) continue
                    val opp = m.other(seat)
                    Social.addEvent(c, seat.userId, "match_result", if (opp.bot) 0L else opp.userId, opp.username, mapOf(
                        "matchId" to m.id,
                        "text" to m.resultText,
                        "winner" to (m.winnerSeat?.username ?: ""),
                        "matchup" to "${m.seatA.matchTeam.name} (${if (m.seatA.bot) "the computer" else m.seatA.username}) vs " +
                            "${m.seatB.matchTeam.name} (${if (m.seatB.bot) "the computer" else m.seatB.username})"
                    ))
                    flagIfSuspicious(c, m, seat)
                }
            }
        } catch (e: Exception) {
            System.err.println("Could not record match ${m.id}: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun ratingIn(c: Connection, userId: Long): Int =
        c.prepareStatement("select rating from users where id = ?").use { st ->
            st.setLong(1, userId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 1000 }
        }

    private fun applyRating(c: Connection, userId: Long, delta: Int, won: Boolean, lost: Boolean, tied: Boolean) {
        c.prepareStatement(
            "update users set rating = greatest(100, rating + ?), wins = wins + ?, losses = losses + ?, ties = ties + ?, matches_played = matches_played + 1 where id = ?"
        ).use { st ->
            st.setInt(1, delta)
            st.setInt(2, if (won) 1 else 0)
            st.setInt(3, if (lost) 1 else 0)
            st.setInt(4, if (tied) 1 else 0)
            st.setLong(5, userId)
            st.executeUpdate()
        }
    }

    /**
     * A quiet check, nothing is blocked: a batter whose reported tap times do not fit the real network delay (an uneven difference over many balls), a batter whose timing is
     * perfect almost every time, or a bowler whose length gesture is perfect almost every ball. Written to the flags table for a person to look at.
     */
    private fun flagIfSuspicious(c: Connection, m: OnlineMatch, seat: Seat) {
        // Patch 538: the taps and the deliveries belong to the person who made them, so the check judges each of them rather than the side.
        for (person in seat.members) {
            val reasons = ArrayList<String>()
            if (person.timingSamples >= 15) {
                // An honest phone's reported taps differ from the server's count only by network noise; a faked report differs by the whole of the player's real timing error.
                val meanAbs = person.timingAbsSum / person.timingSamples
                if (meanAbs > 150.0) reasons.add("timing_mismatch: reported taps differ from arrival by ${Math.round(meanAbs)} ms on average over ${person.timingSamples} taps")
            }
            if (person.implausibleTaps >= 5) reasons.add("timing_implausible: ${person.implausibleTaps} taps did not fit the network delay")
            if (person.taps >= 20 && person.perfectTaps * 10 > person.taps * 9) reasons.add("timing_too_perfect: ${person.perfectTaps} of ${person.taps} taps")
            if (person.bowls >= 24 && person.perfectBowls * 10 > person.bowls * 9) reasons.add("bowling_too_perfect: ${person.perfectBowls} of ${person.bowls} balls")
            for (reason in reasons) {
                c.prepareStatement("insert into flags (user_id, match_id, reason) values (?, ?, ?)").use { st ->
                    st.setLong(1, person.userId)
                    st.setString(2, m.id)
                    st.setString(3, reason)
                    st.executeUpdate()
                }
            }
        }
    }
}
