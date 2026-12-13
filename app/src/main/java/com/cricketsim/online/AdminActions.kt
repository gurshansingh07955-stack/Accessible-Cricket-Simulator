package com.cricketsim.online

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/**
 * Patch 374: the admin screens that change something, and the two lists that only report.
 *
 * The three actions each need something typed that only makes sense if he was looking at that exact thing: a player's name
 * to end a match, the number of players waiting to clear the queue, and the word MAINTENANCE to stop the server. The server
 * checks each of those again on its side, so a wrong screen cannot do damage on its own.
 *
 * Nothing here is timed and nothing needs a gesture. Every list is a row of text, and every action is one button whose
 * words say what it will do before it is pressed.
 */

/** One match running now. */
private class AdminLive(val id: String, val a: String, val b: String, val format: String, val ball: Int, val runs: Int, val wickets: Int, val overs: Int)

/** Reads the score out of one live match, in the words a person would use. */
private fun scoreWords(m: AdminLive): String =
    "The batting side has " + m.runs + " for " + m.wickets + " after " + m.overs + " overs. Ball " + m.ball + "."

@Composable
internal fun AdminMatchesPage(onBack: () -> Unit) {
    var live by remember { mutableStateOf(listOf<AdminLive>()) }
    var recent by remember { mutableStateOf(listOf<String>()) }
    var problem by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    var ending by remember { mutableStateOf<AdminLive?>(null) }

    LaunchedEffect(tick) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/matches")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            live = listOf()
            recent = listOf()
            return@LaunchedEffect
        }
        val rows = ArrayList<AdminLive>()
        for (item in json.arr("live").objects()) {
            val score = item.obj("score")
            rows.add(
                AdminLive(
                    id = item.str("id") ?: "",
                    a = item.str("a") ?: "one player",
                    b = item.str("b") ?: "the other",
                    format = item.str("format") ?: "",
                    ball = item.int("ball") ?: 0,
                    runs = score?.int("runs") ?: 0,
                    wickets = score?.int("wickets") ?: 0,
                    overs = score?.int("overs") ?: 0
                )
            )
        }
        val done = ArrayList<String>()
        for (item in json.arr("recent").objects()) {
            val a = item.str("a") ?: "one player"
            val b = item.str("b") ?: "the other"
            val result = item.str("result") ?: ""
            done.add(a + " against " + b + ". " + result)
        }
        live = rows
        recent = done
    }

    val target = ending
    if (target != null) {
        AdminEndMatchPage(match = target, onBack = { ending = null; tick++ })
        return
    }

    AdminFrame("Matches", onBack) {
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (live.isEmpty() && problem.isEmpty()) Notice("No match is being played right now.")
        else if (live.isNotEmpty()) Text("Matches being played now: " + live.size + ".", style = MaterialTheme.typography.bodyLarge)
        for (m in live) {
            ActionButton(m.a + " against " + m.b + ". " + scoreWords(m)) { ending = m }
        }
        Gap()
        if (recent.isNotEmpty()) {
            Text("The last matches that finished:", style = MaterialTheme.typography.bodyLarge)
            for (line in recent) Text(line, style = MaterialTheme.typography.bodyLarge)
        }
        Gap()
        ActionButton("Read it again", onClick = { tick++ })
    }
}

/** Ending one match. The server will not act until one of its two players' names is typed here. */
@Composable
private fun AdminEndMatchPage(match: AdminLive, onBack: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ready = typed.trim().equals(match.a, ignoreCase = true) || typed.trim().equals(match.b, ignoreCase = true)
    val submit: () -> Unit = {
        if (ready && !busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call(
                    "POST", "/api/admin/match/end",
                    mapOf("matchId" to match.id, "confirm" to typed.trim())
                )
                message = r.message
                busy = false
            }
        }
    }
    AdminFrame("End " + match.a + " against " + match.b, onBack) {
        Text(
            "This ends the match now. It is not counted, no rating changes, and both phones are told. " +
                "Type " + match.a + " or " + match.b + " to confirm.",
            style = MaterialTheme.typography.bodyLarge
        )
        Gap()
        TextEntry("A player's name", typed, { typed = it }, last = true, onDone = submit)
        Gap()
        if (message.isNotEmpty()) Notice(message, error = false)
        ActionButton(
            text = if (busy) "Working" else "End this match",
            emphasised = true,
            enabled = ready && !busy,
            onClick = submit
        )
    }
}

/** Clearing the queue. The server will not act until the number of players waiting is typed here. */
@Composable
internal fun AdminQueuePage(onBack: () -> Unit) {
    var waiting by remember { mutableStateOf(-1) }
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(tick) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/overview")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            waiting = -1
            return@LaunchedEffect
        }
        waiting = json.long("queue")?.toInt() ?: 0
    }

    val ready = waiting > 0 && typed.trim() == waiting.toString()
    val submit: () -> Unit = {
        if (ready && !busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call("POST", "/api/admin/queue/clear", mapOf("confirm" to typed.trim()))
                message = r.message
                busy = false
                typed = ""
                tick++
            }
        }
    }

    AdminFrame("The queue", onBack) {
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (waiting < 0) Text("The server could not say how many are waiting.", style = MaterialTheme.typography.bodyLarge)
        else if (waiting == 0) Text("Nobody is waiting in the queue.", style = MaterialTheme.typography.bodyLarge)
        else Text("Players waiting: " + waiting + ".", style = MaterialTheme.typography.bodyLarge)
        Gap()
        if (message.isNotEmpty()) Notice(message, error = false)
        if (waiting > 0) {
            Text("Clearing the queue takes everyone out of it and tells them. Type the number waiting to confirm.", style = MaterialTheme.typography.bodyLarge)
            Gap()
            TextEntry("How many are waiting", typed, { typed = it }, last = true, onDone = submit)
            Gap()
            ActionButton(
                text = if (busy) "Working" else "Clear the queue",
                emphasised = true,
                enabled = ready && !busy,
                onClick = submit
            )
        }
        Gap()
        ActionButton("Read it again", onClick = { tick++ })
    }
}

/** Turning maintenance on and off. It lives in the server's database with a deadline, so a forgotten switch ends on its own. */
@Composable
internal fun AdminMaintenancePage(onBack: () -> Unit) {
    var on by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf("") }
    var left by remember { mutableStateOf(0) }
    var span by remember { mutableStateOf(0) }
    var words by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(tick) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/overview")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            return@LaunchedEffect
        }
        val state = json.obj("maintenance")
        on = state?.bool("on") == true
        current = state?.str("message") ?: ""
        left = state?.int("minutesLeft") ?: 0
        span = state?.int("defaultMinutes") ?: 0
    }

    // Patch 382: the length of a turn-on comes from the server, so it is described from what the server said rather than
    // from a number written here.
    val spanWords = if (span > 0) span.toString() + " minutes" else "a while"
    val ready = typed.trim().equals("MAINTENANCE", ignoreCase = true)
    val turnOn: () -> Unit = {
        if (ready && !busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call(
                    "POST", "/api/admin/maintenance",
                    // Patch 382: no minutes sent. The server decides how long a turn-on lasts, and the screen says what it says.
                    mapOf("on" to true, "message" to words.trim(), "confirm" to typed.trim())
                )
                message = r.message
                busy = false
                typed = ""
                tick++
            }
        }
    }
    val renew: () -> Unit = {
        if (!busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call(
                    "POST", "/api/admin/maintenance",
                    mapOf("on" to true, "message" to current)
                )
                message = r.message
                busy = false
                tick++
            }
        }
    }
    val turnOff: () -> Unit = {
        if (!busy) {
            busy = true
            scope.launch {
                val r = OnlineApi.call("POST", "/api/admin/maintenance", mapOf("on" to false))
                message = r.message
                busy = false
                tick++
            }
        }
    }

    AdminFrame("Maintenance", onBack) {
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (on) {
            Text(
                "The server is in maintenance for another " + left + " minutes. Everyone who is not an admin is stopped, and " +
                    "live matches are frozen, not ended. When the time is up it serves everyone again on its own.",
                style = MaterialTheme.typography.bodyLarge
            )
            if (current.isNotEmpty()) Text("They are being told: " + current, style = MaterialTheme.typography.bodyLarge)
            Gap()
            if (message.isNotEmpty()) Notice(message, error = false)
            ActionButton(
                text = if (busy) "Working" else "Serve everyone again",
                emphasised = true,
                enabled = !busy,
                onClick = turnOff
            )
            ActionButton(
                text = if (busy) "Working" else if (span > 0) "Keep it on for another " + span + " minutes" else "Keep it on longer",
                enabled = !busy,
                onClick = renew
            )
        } else {
            Text(
                "The server is serving everyone. Turning maintenance on stops every player who is not an admin for " + spanWords + ", " +
                    "then it ends on its own. You can end it sooner, or keep it on longer.",
                style = MaterialTheme.typography.bodyLarge
            )
            Gap()
            TextEntry("What to tell them", words, { words = it })
            TextEntry("Type MAINTENANCE", typed, { typed = it }, last = true, onDone = turnOn)
            Gap()
            if (message.isNotEmpty()) Notice(message, error = false)
            ActionButton(
                text = if (busy) "Working" else "Stop the server for maintenance",
                emphasised = true,
                enabled = ready && !busy,
                onClick = turnOn
            )
        }
        Gap()
        ActionButton("Read it again", onClick = { tick++ })
    }
}
/** The cheat-detection notes the server has been writing since it was built. Read only. */
@Composable
internal fun AdminFlagsPage(onBack: () -> Unit) {
    var lines by remember { mutableStateOf(listOf<String>()) }
    var problem by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }

    LaunchedEffect(tick) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/flags?limit=50")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            lines = listOf()
            return@LaunchedEffect
        }
        val out = ArrayList<String>()
        for (item in json.arr("flags").objects()) {
            val who = item.str("username") ?: "an account since removed"
            val reason = item.str("reason") ?: "no reason written"
            out.add(who + ": " + reason)
        }
        lines = out
    }

    AdminFrame("Flags", onBack) {
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (lines.isEmpty() && problem.isEmpty()) Notice("Nothing has been flagged.")
        else if (lines.isNotEmpty()) Text("The newest notes first, up to fifty:", style = MaterialTheme.typography.bodyLarge)
        for (line in lines) Text(line, style = MaterialTheme.typography.bodyLarge)
        Gap()
        ActionButton("Read it again", onClick = { tick++ })
    }
}

/** Everything the admin has done, newest first. Read only, and written by the server whether or not anybody looks. */
@Composable
internal fun AdminTrailPage(onBack: () -> Unit) {
    var lines by remember { mutableStateOf(listOf<String>()) }
    var problem by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }

    LaunchedEffect(tick) {
        problem = ""
        val r = OnlineApi.call("GET", "/api/admin/trail?limit=50")
        val json = r.json
        if (!r.ok || json == null) {
            problem = r.message
            lines = listOf()
            return@LaunchedEffect
        }
        val out = ArrayList<String>()
        for (item in json.arr("actions").objects()) {
            val who = item.str("actor") ?: "the admin"
            val action = item.str("action") ?: ""
            val target = item.str("target") ?: ""
            val detail = item.str("detail") ?: ""
            var line = who + " did " + action.replace("_", " ")
            if (target.isNotEmpty()) line = line + " to " + target
            if (detail.isNotEmpty()) line = line + ": " + detail
            out.add(line)
        }
        lines = out
    }

    AdminFrame("What has been done", onBack) {
        if (problem.isNotEmpty()) Notice(problem, error = true)
        if (lines.isEmpty() && problem.isEmpty()) Notice("Nothing has been done from here yet.")
        else if (lines.isNotEmpty()) Text("The newest first, up to fifty:", style = MaterialTheme.typography.bodyLarge)
        for (line in lines) Text(line, style = MaterialTheme.typography.bodyLarge)
        Gap()
        ActionButton("Read it again", onClick = { tick++ })
    }
}
