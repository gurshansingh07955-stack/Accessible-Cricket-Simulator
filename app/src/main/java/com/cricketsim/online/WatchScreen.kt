package com.cricketsim.online

import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.cricketsim.audio.LocalGameServices
import com.cricketsim.ui.custom.BackButton
import com.cricketsim.ui.custom.PageColumn
import com.cricketsim.ui.custom.PageHeading
import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Patch 531: watching a friend's match.
 *
 * He asked on 21 December for a player to be able to watch a friend who is playing: to see the match, to hear its commentary, and to talk to the other people
 * watching it, without being heard by the players and without being able to touch the match.
 *
 * This screen is the watching half. It asks the server to let it in (POST /api/watch/join), then keeps one question open against /api/watch/state, which is the
 * same question a player's phone asks about its own match and the same change signal behind it - so a ball reaches this screen when it reaches the players'
 * phones. The sound and the commentary are the match's own: the view the server sends carries the ball's outcome in the shape OnlineMatchAudio already reads, so
 * a watcher hears what a player hears, from the same code.
 *
 * Nothing here acts on the match. There is no control that sends anything but a line to the watchers' room, because a watcher has no seat in the match and the
 * server would refuse anything else.
 *
 * What it says out loud, and when: the two sides and who is playing them when it opens; each ball as it happens, in the match's own words; the innings break, a
 * milestone and the result; every line the room says, including who has started or stopped watching; and the umpires' reviews as the third umpire gives them.
 */

/** Patch 531: the same hold a player's phone asks for, and the same room for a slow answer (OnlineMatchScreen's STATE_HOLD_MS / STATE_ASK_MS). */
private const val WATCH_HOLD_MS = 12_000L
private const val WATCH_ASK_MS = 25_000
/**
 * Patch 531: how long a watcher's phone waits between questions when the server cannot hold one for it. Two seconds, not the half second a player's phone falls
 * back to: a watcher has no clock and nothing to answer, so the only thing a faster question would buy is a server doing more work for the same picture.
 */
private const val WATCH_POLL_MS = 2_000L

/**
 * Patch 533: the sentence a watcher hears and reads about being seen. His call on 21 December was that the players should see who is watching, so the person watching
 * is told so plainly, on the screen and out loud before anything else: a name the players can read is not something to find out later.
 */
internal const val VISIBLE_LINE = "The players can see that you are watching, and your name. They cannot hear you."

/** "India (Yashwant) versus Australia (Sanjeev).", from the sides the server sends. */
private fun sidesLine(v: JsonObject): String {
    val sides = v.arr("sides").objects()
    if (sides.isEmpty()) return ""
    val parts = sides.map { s ->
        val team = s.str("team") ?: "A team"
        val who = s.str("player") ?: "somebody"
        "$team ($who)"
    }
    return parts.joinToString(" versus ") + "."
}

/** "Watching now: Asha, Ravi.", or the line for a room of one. */
private fun watchersLine(v: JsonObject, me: String): String {
    val others = v.arr("watchers")?.mapNotNull { runCatching { it.asString }.getOrNull() } ?: emptyList()
    val rest = others.filter { it != me }
    return when {
        rest.isEmpty() -> "You are the only one watching."
        rest.size == 1 -> rest[0] + " is watching too."
        else -> rest.joinToString(", ") + " are watching too."
    }
}

@Composable
internal fun WatchScreen(matchId: String, onLeave: () -> Unit) {
    val services = LocalGameServices.current
    val scope = rememberCoroutineScope()
    // The match's own sound: the crowd bed, the ball, the umpire and the commentary lines, from the same code a player's match screen uses.
    val audio = remember(services, matchId) { services?.let { OnlineMatchAudio(it) } }
    val soundOn = services?.settings?.soundEffects != false
    DisposableEffect(audio, soundOn) {
        if (soundOn) audio?.start() else audio?.stop()
        onDispose { audio?.stop() }
    }
    var view by remember(matchId) { mutableStateOf<JsonObject?>(null) }
    var problem by remember(matchId) { mutableStateOf("") }
    var gone by remember(matchId) { mutableStateOf(false) }
    var page by remember(matchId) { mutableStateOf("") }
    var spokenBall by remember(matchId) { mutableStateOf(-1) }
    var seenBall by remember(matchId) { mutableStateOf(false) }
    var spokenReview by remember(matchId) { mutableStateOf("") }
    var spokenResult by remember(matchId) { mutableStateOf(false) }
    var opened by remember(matchId) { mutableStateOf(false) }
    var chatSeen by remember(matchId) { mutableStateOf(emptySet<Long>()) }
    var chatSeeded by remember(matchId) { mutableStateOf(false) }
    var voiceCopies by remember(matchId) { mutableStateOf(mapOf<Long, ByteArray>()) }

    // Joining, and then the one question this screen keeps open. The join is inside the same effect because a screen that could not join has nothing to ask about.
    LaunchedEffect(matchId) {
        val joined = OnlineApi.call("POST", "/api/watch/join", mapOf("id" to matchId), 20_000)
        val first = joined.json
        if (!joined.ok || first == null) {
            problem = joined.message
            gone = true
            return@LaunchedEffect
        }
        problem = ""
        view = first
        audio?.onView(first)
        var seq = first.long("seq") ?: 0L
        var failures = 0
        var badHolds = 0
        var holdMs = WATCH_HOLD_MS
        while (true) {
            val ask = "/api/watch/state?id=$matchId&seq=$seq" + if (holdMs > 0L) "&wait=$holdMs" else ""
            val res = OnlineApi.call("GET", ask, null, if (holdMs > 0L) WATCH_ASK_MS else 20_000)
            if (res.ok) {
                failures = 0
                badHolds = 0
            } else {
                failures++
                if (holdMs > 0L && ++badHolds >= 2) holdMs = 0L
            }
            val json = res.json
            if (res.ok && json != null) {
                if (json.bool("changed") != false) {
                    problem = ""
                    view = json
                    seq = json.long("seq") ?: seq
                    audio?.onView(json)
                }
            } else if (failures >= 3 || res.error == "no_match" || res.error == "not_watching") {
                problem = if (res.error == "no_match") "That match has finished." else res.message
                gone = true
            }
            if (gone) break
            val changedNow = res.ok && json?.bool("changed") != false
            val heldNothing = res.ok && json?.bool("changed") == false && json?.bool("held") == true
            delay(
                when {
                    heldNothing -> 200L
                    holdMs > 0L && changedNow -> 300L
                    else -> WATCH_POLL_MS
                }
            )
        }
    }

    val v = view
    val phase = v?.str("phase") ?: ""
    val ballNo = v?.int("ballNo") ?: 0
    val lastBall = v?.str("lastBall") ?: ""
    val hold = v?.obj("hold")
    val review = v?.obj("review")

    // Patch 533: the first thing said on this screen, because the players can now see who is watching and a person should hear that before he says anything in the room.
    LaunchedEffect(v != null) {
        if (v == null || opened) return@LaunchedEffect
        opened = true
        val sides = sidesLine(v)
        val who = watchersLine(v, v.str("you") ?: "")
        services?.announceSpoken(
            (if (sides.isEmpty()) "You are watching a match." else "You are watching " + sides) + " " + who + " " + VISIBLE_LINE
        )
    }

    // Each ball, once, in the match's own words - and never over the top of a pop-up, which says the ball itself.
    LaunchedEffect(lastBall, ballNo, v != null) {
        if (v == null) return@LaunchedEffect
        if (!seenBall) {
            // Opening the screen on a match already under way: the last ball is there to read, not to be spoken over the top of the arrival.
            seenBall = true
            spokenBall = ballNo
            return@LaunchedEffect
        }
        if (lastBall.isNotEmpty() && ballNo > 0 && spokenBall != ballNo && hold == null) {
            spokenBall = ballNo
            services?.announceSpoken(lastBall)
        }
    }

    // The innings break, a milestone or the drinks: the words both players read.
    val holdKey = hold?.toString() ?: ""
    LaunchedEffect(holdKey) {
        if (hold == null) return@LaunchedEffect
        val title = hold.str("title") ?: ""
        val lines = hold.arr("lines")?.strings() ?: emptyList()
        services?.announceSpoken((listOf(title) + lines).filter { it.isNotEmpty() }.joinToString(" "))
    }

    // A review, as the side that is only watching is told it: the question, then the third umpire's own words.
    val reviewKey = review?.toString() ?: ""
    LaunchedEffect(reviewKey) {
        if (review == null) return@LaunchedEffect
        if (spokenReview == reviewKey) return@LaunchedEffect
        spokenReview = reviewKey
        val batter = review.str("batterName") ?: "The batter"
        val headline = review.str("headline")
        val explanation = review.str("explanation") ?: ""
        val said = if (headline == null) {
            "$batter is out and the third umpire is looking at it."
        } else {
            "The third umpire: $headline $explanation"
        }
        services?.announceSpoken(said)
    }

    // The result, once, in the match's own words.
    val resultText = v?.obj("result")?.str("text") ?: ""
    LaunchedEffect(resultText) {
        if (resultText.isEmpty() || spokenResult) return@LaunchedEffect
        spokenResult = true
        services?.announceSpoken(resultText)
    }

    // The room: every new line said once, including who has started or stopped watching. The lines already there when the screen opens are not read out.
    val chat = chatLinesOf(v)
    val newestChat = chat.lastOrNull()?.id ?: 0L
    LaunchedEffect(newestChat) {
        if (chat.isEmpty()) return@LaunchedEffect
        if (!chatSeeded) {
            chatSeeded = true
            chatSeen = chat.map { it.id }.toSet()
            return@LaunchedEffect
        }
        val fresh = chat.filter { it.id !in chatSeen }
        if (fresh.isEmpty()) return@LaunchedEffect
        chatSeen = chatSeen + fresh.map { it.id }
        for (line in fresh) services?.announceSpoken(chatLineWords(line))
    }

    // The room's own pages. They are the match's own pages at the watching address, so a watcher reads the scorecard, Match info and the chat exactly as a
    // player does, and nothing here draws a second version of them.
    if (page == "scorecard") {
        OnlineScorecardPage(matchId, onBack = { page = "" }, base = "/api/watch")
        return
    }
    if (page == "info") {
        OnlineMatchInfoPage(matchId, onBack = { page = "" }, base = "/api/watch")
        return
    }
    if (page == "chat") {
        OnlineChatPage(
            matchId = matchId,
            view = v,
            copies = voiceCopies,
            onFetched = { id, bytes -> voiceCopies = voiceCopies + (id to bytes) },
            onBack = { page = "" },
            onChanged = { },
            base = "/api/watch",
            room = "watchers",
            title = "Watchers' chat",
            blurb = "Everything said by the people watching, oldest first. The players cannot hear any of it: this room is not their chat. " +
                "Text and voice are kept only while the match is on, and a voice message can be played again for three minutes."
        )
        return
    }
    if (page == "record") {
        OnlineVoiceRecordPage(matchId, onBack = { page = "" }, onChanged = { }, base = "/api/watch", room = true)
        return
    }

    val stop: () -> Unit = {
        scope.launch {
            OnlineApi.call("POST", "/api/watch/leave", mapOf("id" to matchId), 15_000)
            audio?.stop()
            onLeave()
        }
    }
    BackHandler { stop() }

    val heading = v?.let { "Watching " + sidesLine(it).removeSuffix(".") } ?: "Watching"
    PageColumn {
        BackButton(stop)
        PageHeading(heading)
        Notice(problem, error = true)
        if (v == null && problem.isEmpty()) Notice("Joining the match.")
        if (v == null) return@PageColumn

        // Whose match this is, first, because that is what he came for.
        val sides = sidesLine(v)
        if (sides.isNotEmpty()) Text(sides, style = MaterialTheme.typography.bodyLarge)
        Gap(6)
        Text(watchersLine(v, v.str("you") ?: ""), style = MaterialTheme.typography.bodyLarge)
        Text(VISIBLE_LINE, style = MaterialTheme.typography.bodyLarge)

        if (resultText.isNotEmpty()) {
            SectionTitle("The result")
            Text(resultText, style = MaterialTheme.typography.bodyLarge)
            v.obj("result")?.obj("playerOfTheMatch")?.str("name")?.let {
                Text("Player of the match: $it.", style = MaterialTheme.typography.bodyLarge)
            }
            Gap(6)
        }

        // The score, in the words an ordinary match uses (the same lines the match screen speaks), one sentence per swipe stop.
        SectionTitle("The match")
        val score = scoreLine(v)
        if (score != null) Text(score, style = MaterialTheme.typography.bodyLarge)
        listOfNotNull(targetLine(v), runsNeededLine(v), runRateLine(v), requiredRunRateLine(v)).forEach {
            Text(it, style = MaterialTheme.typography.bodyLarge)
        }
        battersLines(v).forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
        if (lastBall.isNotEmpty()) Text("Latest: $lastBall", style = MaterialTheme.typography.bodyLarge)
        // Patch 630: "Earlier this innings", the same list, the same heading and the same order as the ordinary match screen and
        // the online match screen. The server has always sent it; this screen was the one that never drew it.
        val earlier = (v?.arr("recent")?.strings() ?: emptyList()).let { if (it.isEmpty()) it else it.dropLast(1) }.reversed()
        if (earlier.isNotEmpty()) {
            SectionTitle("Earlier this innings")
            earlier.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
        }
        v.str("note")?.let { if (it.isNotEmpty()) Text(it, style = MaterialTheme.typography.bodyLarge) }
        if (phase == "finished") Text("This match is over. You can stop watching whenever you like.", style = MaterialTheme.typography.bodyLarge)
        Gap(6)

        ActionButton("Hear the situation", emphasised = true) {
            val situation = listOfNotNull(
                scoreLine(v), targetLine(v), runsNeededLine(v), runRateLine(v), requiredRunRateLine(v), winProbabilityLine(v), projectedScoreLine(v)
            ).joinToString(" ")
            val batters = battersLines(v).joinToString(" ")
            val said = listOf(situation.ifEmpty { "The first ball has not been bowled yet." }, batters).filter { it.isNotEmpty() }.joinToString(" ")
            services?.announceSpoken(said)
        }
        ActionButton("Scorecard") { page = "scorecard" }
        ActionButton("Match info") { page = "info" }
        ActionButton("Watchers' chat") { page = "chat" }
        ActionButton("Record a voice message for the watchers") { page = "record" }
        ActionButton("Stop watching") { stop() }
    }
}
